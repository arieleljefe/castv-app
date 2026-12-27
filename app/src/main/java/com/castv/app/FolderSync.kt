package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * [SYNC-1] Sincronizar una carpeta del teléfono con una carpeta de un equipo de «Mis equipos» (FTP, Windows o WebDAV [WEBDAV-2]).
 * - Solo SUBE lo nuevo: nunca borra ni reemplaza (si el nombre ya existe en el equipo, lo deja y lo anota como hecho).
 * - Los archivos de la carpeta elegida y, si la sincronización lo tiene activado ([Par.sub], SYNC-2), los de sus subcarpetas
 *   (hasta [MAX_NIVEL] niveles y [MAX_LOCALES] archivos; se saltan las carpetas que empiezan con punto): en el equipo se crean
 *   carpetas con el mismo nombre. Las sincronizaciones de antes (SYNC-1) siguen sin subcarpetas hasta que se activen.
 * - Corre solo con WorkManager (cada 30 min, con Wi-Fi sin límite de datos y batería no baja) y el equipo debe contestar;
 *   «Sincronizar ahora» lo lanza en el momento. Máximo [POR_VEZ] archivos por vez. No usa [TransferService]: Android no deja
 *   arrancar un servicio en primer plano desde el fondo, así que el trabajo va en el propio worker y avisa al terminar.
 * - Los datos viven en `castv_sync` (carpetas, permiso de lectura y lo ya enviado). NO van en el respaldo: el permiso a la carpeta
 *   es de este teléfono. La clave del equipo no se copia: se lee de `castv_devices` en cada vuelta (si la cambias, se sigue).
 * - En el aviso y en la pantalla solo salen el nombre del equipo y las cuentas, nunca rutas completas ni claves (R9).
 */
object FolderSync {
    private const val FILE = "castv_sync"
    private const val PERIODICO = "castv_sync_periodico"
    private const val AHORA = "castv_sync_ahora"
    private const val CANAL = "castv_sync"
    private const val ID_AVISO = 7130
    const val MAX_PARES = 5
    private const val POR_VEZ = 50
    private const val MAX_HECHOS = 5000   // [SYNC-2] antes 3000: con subcarpetas hay más archivos
    private const val MAX_NIVEL = 6       // [SYNC-2] niveles de subcarpetas
    private const val MAX_LOCALES = 5000  // [SYNC-2] tope de archivos que se miran por vuelta
    private const val RECIEN = 60_000L   // un archivo tocado hace menos de un minuto se espera: puede estar escribiéndose

    class Par(
        val id: String,
        val equipo: String,
        val tipo: String,
        val host: String,
        val port: Int,
        val carpeta: String,
        val arbol: String,
        val local: String,
        var activo: Boolean,
        var ultimo: String,
        var sub: Boolean = false   // [SYNC-2] incluir subcarpetas
    )

    /** [dir] = subcarpeta relativa a la elegida («» = la propia, «2024/Viaje» = dentro de ella) [SYNC-2]. */
    class Local(val docId: String, val name: String, val size: Long, val mod: Long, val dir: String = "")

    @Volatile private var corriendo = false

    /** [SUBIDAS-LARGAS-1] Lo pone [SyncWorker] mientras corre: texto y porcentaje del aviso de avance. */
    @Volatile var alAvanzar: ((String, Int) -> Unit)? = null

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun nuevoId(): String = java.util.UUID.randomUUID().toString().take(8)

    private fun hora(): String = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date())

    // ------------------------------------------------------------------ Datos

    @Synchronized
    fun pares(ctx: Context): List<Par> {
        val out = ArrayList<Par>()
        try {
            val a = JSONArray(sp(ctx).getString("pares", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty() || o.optString("arbol").isEmpty()) continue
                out.add(Par(id, o.optString("equipo"), o.optString("tipo", "ftp"), o.optString("host"), o.optInt("port"),
                    o.optString("carpeta", "/"), o.optString("arbol"), o.optString("local"), o.optBoolean("activo", true), o.optString("ultimo"),
                    o.optBoolean("sub", false)))
            }
        } catch (e: Exception) { DebugLog.err("SYNC leer", e) }
        return out
    }

    @Synchronized
    private fun escribir(ctx: Context, l: List<Par>) {
        val a = JSONArray()
        for (p in l) {
            a.put(JSONObject().put("id", p.id).put("equipo", p.equipo).put("tipo", p.tipo).put("host", p.host).put("port", p.port)
                .put("carpeta", p.carpeta).put("arbol", p.arbol).put("local", p.local).put("activo", p.activo).put("ultimo", p.ultimo).put("sub", p.sub))
        }
        sp(ctx).edit().putString("pares", a.toString()).apply()
    }

    @Synchronized
    private fun nota(ctx: Context, id: String, texto: String) {
        val l = pares(ctx)
        val p = l.firstOrNull { it.id == id } ?: return
        p.ultimo = texto
        escribir(ctx, l)
    }

    private fun leerHechos(ctx: Context, id: String): LinkedHashSet<String> {
        val s = LinkedHashSet<String>()
        try {
            val a = JSONArray(sp(ctx).getString("hechos_" + id, "[]") ?: "[]")
            for (i in 0 until a.length()) s.add(a.optString(i))
        } catch (e: Exception) { DebugLog.err("SYNC hechos", e) }
        return s
    }

    private fun guardarHechos(ctx: Context, id: String, s: Set<String>) {
        val a = JSONArray()
        for (k in s.toList().takeLast(MAX_HECHOS)) a.put(k)
        sp(ctx).edit().putString("hechos_" + id, a.toString()).apply()
    }

    private fun clave(l: Local): String = l.docId + "|" + l.size + "|" + l.mod

    private fun temporal(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith(".") || n.endsWith(".tmp") || n.endsWith(".part") || n.endsWith(".crdownload") ||
            n.endsWith(".pending") || n.endsWith(".download")
    }

    // ------------------------------------------------------------------ [SYNC-3] Subidas cortadas

    /** Marca de «esta subida la empecé yo»: se pone antes de subir y se quita al terminar. */
    fun marca(tipo: String, host: String, port: Int, ruta: String): String = "parcial_" + tipo + "|" + host + "|" + port + "|" + ruta

    fun marcar(ctx: Context, m: String) { sp(ctx).edit().putBoolean(m, true).apply() }

    fun desmarcar(ctx: Context, m: String) { sp(ctx).edit().remove(m).apply() }

    fun marcada(ctx: Context, m: String): Boolean = sp(ctx).getBoolean(m, false)

    /** true = el archivo del equipo es un resto de una subida nuestra que se cortó (marcado y más chico que el original):
     *  solo en ese caso se vuelve a subir encima. Si no se sabe algún peso, no se toca. */
    fun cortada(ctx: Context, m: String, c: RemoteFs, ruta: String, peso: Long): Boolean {
        if (peso <= 0L || !marcada(ctx, m)) return false
        val remoto = try { c.size(ruta) } catch (e: Exception) { -1L }
        return remoto >= 0L && remoto < peso
    }

    // ------------------------------------------------------------------ Altas y bajas

    /**
     * null = guardada; si no, el motivo. Con [soloNuevo] anota lo que ya hay en la carpeta para no subirlo
     * (puede tardar con carpetas grandes: llamar desde un hilo; lanza SecurityException si no hay permiso).
     */
    fun agregar(ctx: Context, p: Par, soloNuevo: Boolean): String? {
        val cur = pares(ctx)
        if (cur.size >= MAX_PARES) return "Ya hay " + MAX_PARES + " carpetas sincronizadas (es el máximo)"
        if (cur.any { it.host == p.host && it.port == p.port && it.tipo == p.tipo && it.carpeta == p.carpeta && it.arbol == p.arbol }) {
            return "Esa carpeta ya se sincroniza con esa carpeta del equipo"
        }
        if (soloNuevo) {
            val hechos = LinkedHashSet<String>()
            for (l in archivos(ctx, Uri.parse(p.arbol), p.sub)) hechos.add(clave(l))
            guardarHechos(ctx, p.id, hechos)
        }
        synchronized(this) { escribir(ctx, pares(ctx) + p) }
        programar(ctx)
        return null
    }

    fun quitar(ctx: Context, id: String) {
        val p = pares(ctx).firstOrNull { it.id == id }
        synchronized(this) { escribir(ctx, pares(ctx).filter { it.id != id }) }
        sp(ctx).edit().remove("hechos_" + id).apply()
        if (p != null && pares(ctx).none { it.arbol == p.arbol }) {
            try { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(p.arbol), Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }
        }
        programar(ctx)
    }

    /** Al quitar un equipo de «Mis equipos» se detienen sus sincronizaciones. */
    fun quitarDe(ctx: Context, host: String, port: Int, tipo: String) {
        for (p in pares(ctx)) if (p.host == host && p.port == port && p.tipo == tipo) quitar(ctx, p.id)
    }

    /** [SYNC-2] Activa o apaga las subcarpetas de una sincronización. Al activarlas con [soloNuevo] se anota lo que ya hay en ellas
     *  para no subirlo (llamar desde un hilo; lanza SecurityException si falta el permiso de la carpeta). */
    fun subcarpetas(ctx: Context, id: String, on: Boolean, soloNuevo: Boolean) {
        val p = pares(ctx).firstOrNull { it.id == id } ?: return
        if (on && soloNuevo) {
            val hechos = leerHechos(ctx, id)
            for (l in archivos(ctx, Uri.parse(p.arbol), true)) if (l.dir.isNotEmpty()) hechos.add(clave(l))
            guardarHechos(ctx, id, hechos)
        }
        synchronized(this) {
            val l = pares(ctx)
            l.firstOrNull { it.id == id }?.sub = on
            escribir(ctx, l)
        }
    }

    fun activar(ctx: Context, id: String, on: Boolean) {
        synchronized(this) {
            val l = pares(ctx)
            l.firstOrNull { it.id == id }?.activo = on
            escribir(ctx, l)
        }
        programar(ctx)
    }

    // ------------------------------------------------------------------ WorkManager

    /** Deja programado el trabajo periódico si hay alguna carpeta activa; si no, lo cancela. */
    fun programar(ctx: Context) {
        try {
            val wm = WorkManager.getInstance(ctx)
            if (pares(ctx).any { it.activo }) {
                val c = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build()
                val req = PeriodicWorkRequest.Builder(SyncWorker::class.java, 30, TimeUnit.MINUTES).setConstraints(c).build()
                wm.enqueueUniquePeriodicWork(PERIODICO, ExistingPeriodicWorkPolicy.KEEP, req)
            } else wm.cancelUniqueWork(PERIODICO)
        } catch (e: Exception) { DebugLog.err("SYNC programar", e) }
    }

    /** «Sincronizar ahora»: una vuelta ya, con cualquier red. [WEBDAV-2] [soloWifi] = la primera vuelta automática hacia una
     *  nube: espera un Wi-Fi sin límite de datos, en un trabajo aparte para no frenar a «Sincronizar ahora». */
    fun ahora(ctx: Context, id: String, soloWifi: Boolean = false) {
        try {
            val req = OneTimeWorkRequest.Builder(SyncWorker::class.java)
                .setInputData(Data.Builder().putString("id", id).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (soloWifi) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(if (soloWifi) AHORA + "_wifi_" + id else AHORA, ExistingWorkPolicy.KEEP, req)
        } catch (e: Exception) { DebugLog.err("SYNC ahora", e) }
    }

    // ------------------------------------------------------------------ Trabajo

    /** Archivos (no carpetas) de la carpeta elegida con el selector del sistema; con [recursivo] también los de sus subcarpetas [SYNC-2]. */
    fun archivos(ctx: Context, arbol: Uri, recursivo: Boolean = false): List<Local> {
        val out = ArrayList<Local>()
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED)
        fun leer(docId: String, rel: String, nivel: Int) {
            val hijos = DocumentsContract.buildChildDocumentsUriUsingTree(arbol, docId)
            val subs = ArrayList<Pair<String, String>>()
            ctx.contentResolver.query(hijos, cols, null, null, null)?.use { q ->
                while (q.moveToNext()) {
                    val id = q.getString(0) ?: continue
                    val name = q.getString(1) ?: continue
                    if ((q.getString(2) ?: "") == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (recursivo && nivel < MAX_NIVEL && !name.startsWith(".")) subs.add(id to name)   // .thumbnails y parecidas, no
                        continue
                    }
                    if (out.size >= MAX_LOCALES) break
                    out.add(Local(id, name, if (q.isNull(3)) -1L else q.getLong(3), if (q.isNull(4)) 0L else q.getLong(4), rel))
                }
            }
            for ((id, n) in subs) {
                if (out.size >= MAX_LOCALES) break
                leer(id, if (rel.isEmpty()) n else "$rel/$n", nivel + 1)
            }
        }
        leer(DocumentsContract.getTreeDocumentId(arbol), "", 0)
        return out
    }

    private fun alcanzable(host: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), 1500) }
        true
    } catch (e: Exception) { false }

    private fun origenDe(ctx: Context, p: Par): EquipoShare.Origen? {
        try {
            val a = JSONArray(ctx.getSharedPreferences("castv_devices", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("host") == p.host && o.optInt("port", 2121) == p.port && o.optString("tipo", "ftp") == p.tipo) {
                    return EquipoShare.Origen(p.tipo, p.host, p.port, o.optString("user"), o.optString("pass"))
                }
            }
        } catch (e: Exception) { DebugLog.err("SYNC equipo", e) }
        return null
    }

    /** Una vuelta: [soloId] = esa carpeta aunque esté en pausa; null = todas las activas. Devuelve cuántos archivos subió. */
    fun correr(ctx: Context, soloId: String?, parar: () -> Boolean): Int {
        synchronized(this) {
            if (corriendo) return 0
            corriendo = true
        }
        var total = 0
        try {
            val lista = pares(ctx).filter { if (soloId != null) it.id == soloId else it.activo }
            for (p in lista) {
                if (parar()) break
                total += subirPar(ctx, p, soloId != null, parar)
            }
        } finally { corriendo = false }
        return total
    }

    private fun subirPar(ctx: Context, p: Par, manual: Boolean, parar: () -> Boolean): Int {
        val origen = origenDe(ctx, p)
        if (origen == null) { nota(ctx, p.id, "El equipo ya no está en Mis equipos"); return 0 }
        if (!alcanzable(p.host, if (p.tipo == "smb") 445 else p.port)) {
            nota(ctx, p.id, "Sin conexión con el equipo; se reintenta solo")
            return 0
        }
        val arbol = Uri.parse(p.arbol)
        val locales = try { archivos(ctx, arbol, p.sub) } catch (e: SecurityException) {
            activar(ctx, p.id, false)
            nota(ctx, p.id, "Se perdió el permiso de la carpeta: quita esta sincronización y vuelve a elegirla")
            return 0
        } catch (e: Exception) {
            DebugLog.err("SYNC listar", e)
            nota(ctx, p.id, "No se pudo leer la carpeta del teléfono")
            return 0
        }
        val hechos = leerHechos(ctx, p.id)
        val ahora = System.currentTimeMillis()
        val base = p.carpeta.trimEnd('/')
        // [SYNC-3] lo que se cortó antes va al final: un archivo que no termina no debe frenar a los demás
        fun destinoDe(l: Local): String =
            base + l.dir.split('/').filter { it.isNotEmpty() }.joinToString("") { "/" + RutasRemotas.limpio(it) } + "/" + RutasRemotas.limpio(l.name)
        val nuevos = locales
            .filter { !temporal(it.name) && ahora - it.mod > RECIEN && clave(it) !in hechos }
            .sortedWith(compareBy<Local>({ marcada(ctx, marca(p.tipo, p.host, p.port, destinoDe(it))) }, { it.mod }))
            .take(POR_VEZ)
        if (nuevos.isEmpty()) { nota(ctx, p.id, "Al día · " + hora()); return 0 }

        var subidos = 0
        var yaEstaban = 0
        var otroPeso = 0
        var sinCarpeta = 0
        var motivo: String? = null
        val creadas = HashSet<String>()   // [SYNC-2] carpetas del equipo ya comprobadas en esta vuelta
        val malas = HashSet<String>()     // [SYNC-2] carpetas que no se pudieron crear: sus archivos esperan a la próxima vuelta
        try {
            origen.conectar().use { c ->
                for ((i, l) in nuevos.withIndex()) {
                    if (parar()) { motivo = "detenida; sigue la próxima vez"; break }
                    val paso = "Archivo " + (i + 1) + " de " + nuevos.size + " · " + p.equipo   // [SUBIDAS-LARGAS-1]
                    var carpetaDestino = base
                    if (l.dir.isNotEmpty()) {
                        var falla = false
                        for (seg in l.dir.split('/')) {
                            carpetaDestino += "/" + RutasRemotas.limpio(seg)
                            if (carpetaDestino in malas) { falla = true; break }
                            if (carpetaDestino in creadas) continue
                            try { c.mkdir(carpetaDestino); creadas.add(carpetaDestino) }
                            catch (e: Exception) {
                                DebugLog.err("SYNC carpeta", e)
                                malas.add(carpetaDestino)
                                falla = true
                                break
                            }
                        }
                        if (falla) {
                            sinCarpeta++
                            if (malas.size >= 3) throw java.io.IOException("no se pueden crear carpetas")   // casi seguro es la conexión: se corta la vuelta
                            continue
                        }
                    }
                    val destino = carpetaDestino + "/" + RutasRemotas.limpio(l.name)
                    val m = marca(p.tipo, p.host, p.port, destino)
                    if (c.exists(destino) && !cortada(ctx, m, c, destino, l.size)) {
                        desmarcar(ctx, m)
                        hechos.add(clave(l))
                        guardarHechos(ctx, p.id, hechos)
                        yaEstaban++
                        continue
                    }
                    val src = ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(arbol, l.docId))
                        ?: throw java.io.IOException("sin acceso")
                    marcar(ctx, m)   // [SYNC-3] si esto se corta, la próxima vuelta lo completa
                    alAvanzar?.invoke(paso, -1)   // [SUBIDAS-LARGAS-1] el aviso sale solo si de verdad hay algo que subir
                    src.use { s -> c.upload(destino, s) { x ->
                        if (parar()) throw java.io.IOException("detenida")
                        if (l.size > 0L) alAvanzar?.invoke(paso, (x * 100 / l.size).toInt())
                    } }
                    desmarcar(ctx, m)
                    val peso = try { c.size(destino) } catch (e: Exception) { -1L }
                    if (l.size >= 0 && peso >= 0 && peso != l.size) otroPeso++
                    hechos.add(clave(l))
                    guardarHechos(ctx, p.id, hechos)
                    subidos++
                }
            }
        } catch (e: Exception) {
            DebugLog.err("SYNC subir", e)
            motivo = if (parar()) "detenida; sigue la próxima vez" else "No se pudo conectar o subir (revisa el equipo y su clave en Mis equipos)"
        }
        val fallo: String? = motivo
        val txt = (if (subidos > 0) "Subidos " + subidos else "Nada nuevo subido") +
            (if (yaEstaban > 0) " · ya estaban " + yaEstaban else "") +
            (if (otroPeso > 0) " · " + otroPeso + " con otro peso: revísalos" else "") +
            (if (sinCarpeta > 0) " · " + sinCarpeta + " esperan: no se pudo crear su carpeta en el equipo" else "") +
            (if (fallo != null) " · " + fallo else "") + " · " + hora()
        nota(ctx, p.id, txt)
        if (subidos > 0 || (fallo != null && manual)) avisar(ctx, p, subidos, fallo)
        return subidos
    }

    private fun avisar(ctx: Context, p: Par, subidos: Int, fallo: String?) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
                nm.createNotificationChannel(NotificationChannel(CANAL, "Sincronización de carpetas", NotificationManager.IMPORTANCE_LOW))
            }
            val texto = (if (subidos > 0) "Se enviaron " + subidos + (if (subidos == 1) " archivo" else " archivos") + " a " + p.equipo
                else "No se pudo terminar con " + p.equipo) + (if (fallo != null) " · " + fallo else "")
            val abrir = PendingIntent.getActivity(ctx, 3,
                Intent(ctx, DevicesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val b = NotificationCompat.Builder(ctx, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle("CASTV · Sincronización")
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
                .setContentIntent(abrir)
            nm.notify(ID_AVISO, b.build())
        } catch (e: Exception) { }
    }
}

/** [SYNC-1] El trabajo que WorkManager lanza: una vuelta de [FolderSync]. Siempre termina bien: los fallos se reintentan en la próxima vuelta. */
class SyncWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        // [SUBIDAS-LARGAS-1] en primer plano mientras sube; «Cancelar» solo en «Sincronizar ahora» (cancelar la periódica la quitaría)
        val manual = inputData.getString("id") != null
        val pp = WorkPrimerPlano(this, 7132, "castv_sync", "Sincronización de carpetas", "CASTV · Sincronizando", manual)
        FolderSync.alAvanzar = { t, pct -> pp.avance(t, pct) }
        try {
            FolderSync.correr(applicationContext, inputData.getString("id")) { isStopped }
        } catch (e: Exception) { DebugLog.err("SYNC worker", e) }
        finally {
            FolderSync.alAvanzar = null
            pp.terminar()
        }
        return Result.success()
    }
}
