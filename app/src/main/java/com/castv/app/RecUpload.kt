package com.castv.app

import android.content.Context
import android.net.Uri
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import android.provider.OpenableColumns
import java.util.concurrent.TimeUnit

/**
 * [REC-PC-1] Al terminar una grabación, la sube sola a una carpeta de un equipo de «Mis equipos» (FTP o carpetas de Windows),
 * con la misma conexión de SHARE-1 ([EquipoShare.Origen]). Nunca reemplaza un archivo que ya exista en el equipo (añade « (2)»),
 * salvo el resto de una subida suya que se cortó [REC-PC-3]: se recuerda la ruta elegida y la marca de [FolderSync.marca] (SYNC-3);
 * si al reintentar lo que hay en el equipo es más chico que la grabación, se sube encima en vez de crear « (2)».
 * Solo borra la grabación del teléfono si Ariel lo eligió Y el equipo confirma el mismo peso (o no lo dice y la subida no dio error).
 * Si el equipo no responde (otra Wi-Fi, apagado), la grabación queda en la lista de espera y se reintenta con [reintentar].
 * [REC-PC-4] La subida la hace WorkManager ([RecUploadWorker]): sigue aunque se cierre la app, espera a que haya red y reintenta
 * sola (cada vez más espaciado) sin tener que abrir Mis grabaciones; al terminar avisa con una notificación. La clave del equipo
 * se lee de «Mis equipos» en cada intento (si la cambias allí, se sigue); la guardada al elegir el destino queda de reserva.
 * El destino se elige en Más › Mis equipos › entrar a una carpeta › «📼 Guardar mis grabaciones aquí».
 */
object RecUpload {

    private const val P = "castv_recupload"
    private const val MAX_ESPERA = 300   // [GRABAR-PC-1] antes 30; los trozos de cámaras llegan cada 10 min
    private const val TRABAJO = "castv_recupload"   // [REC-PC-4]
    private const val CANAL = "castv_recupload"
    private const val ID_AVISO = 7131

    class Destino(val nombre: String, val tipo: String, val host: String, val port: Int, val user: String, val sellada: String, val carpeta: String, val borrar: Boolean)

    @Volatile private var corriendo = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun destino(ctx: Context): Destino? {
        return try {
            val o = JSONObject(prefs(ctx).getString("dest", null) ?: return null)
            Destino(o.optString("nombre"), o.optString("tipo", "ftp"), o.optString("host"), o.optInt("port", 2121), o.optString("user"),
                o.optString("sellada"), o.optString("carpeta", "/"), o.optBoolean("borrar", false))
        } catch (e: Exception) {
            DebugLog.err("RECUP destino", e)
            null
        }
    }

    fun guardar(ctx: Context, d: Destino) {
        val o = JSONObject().put("nombre", d.nombre).put("tipo", d.tipo).put("host", d.host).put("port", d.port)
            .put("user", d.user).put("sellada", d.sellada).put("carpeta", d.carpeta).put("borrar", d.borrar)
        prefs(ctx).edit().putString("dest", o.toString()).apply()
    }

    fun quitar(ctx: Context) {
        val e = prefs(ctx).edit()
        for (k in prefs(ctx).all.keys) if (k.startsWith("ruta|")) e.remove(k)   // [REC-PC-3]
        e.remove("dest").remove("espera").remove("camaras").apply()   // [GRABAR-PC-1]
    }

    /** [REC-PC-3] Ruta del equipo elegida para esa grabación (se guarda antes de subir y se olvida al terminar). */
    private fun rutaGuardada(ctx: Context, u: String): String? = prefs(ctx).getString("ruta|$u", null)

    private fun guardarRuta(ctx: Context, u: String, ruta: String) { prefs(ctx).edit().putString("ruta|$u", ruta).apply() }

    private fun olvidarRuta(ctx: Context, u: String) { prefs(ctx).edit().remove("ruta|$u").apply() }

    /** [REC-PC-3] Peso de la grabación en el teléfono, o -1 si Android no lo dice. */
    private fun pesoDe(ctx: Context, uri: Uri): Long {
        val ruta = uri.path
        if (esArchivo(uri) && ruta != null) return java.io.File(ruta).length()   // [GRABAR-PC-1]
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { q ->
                if (q.moveToFirst() && !q.isNull(0)) return q.getLong(0)
            }
        } catch (x: Exception) { DebugLog.err("RECUP peso", x) }
        return -1L
    }

    /** [WEBDAV-2] Un equipo de casa no contesta con datos móviles; una nube sí, y las grabaciones pesan. */
    private fun enNube(ctx: Context): Boolean = destino(ctx)?.let { WebDavLogica.esDav(it.tipo) } == true

    fun enEspera(ctx: Context): List<String> {
        val out = ArrayList<String>()
        try {
            val a = JSONArray(prefs(ctx).getString("espera", "[]") ?: "[]")
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (e: Exception) { DebugLog.err("RECUP espera", e) }
        return out
    }

    private fun guardarEspera(ctx: Context, l: List<String>) {
        val a = JSONArray()
        for (s in l.takeLast(MAX_ESPERA)) a.put(s)
        prefs(ctx).edit().putString("espera", a.toString()).apply()
    }

    /** [GRABAR-PC-1] ¿Suben también los trozos de «Grabar en el teléfono» (Cámaras)? Apagado de fábrica: es video de la casa. */
    fun camarasOn(ctx: Context): Boolean = prefs(ctx).getBoolean("camaras", false)

    fun fijarCamaras(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("camaras", on).apply() }

    private fun esArchivo(uri: Uri): Boolean = uri.scheme == "file"

    /** [GRABAR-PC-1] Nombre que lleva en el equipo un trozo de cámara: «Sala 2026-12-16_14.03.00.ts» (sin él, dos cámaras chocarían). */
    internal fun nombreEnLaPc(camara: String, archivo: String): String =
        RutasRemotas.limpio((camara.trim().ifEmpty { "Cámara" }) + " " + archivo, "camara.ts")

    private fun nombreCamara(ctx: Context, f: java.io.File): String {
        val carpeta = f.parentFile?.name ?: ""
        var cam = "Cámara"
        try { for (c in Cameras.all(ctx)) if (Grabaciones.carpetaDe(c.id) == carpeta) { cam = c.name; break } } catch (x: Exception) { DebugLog.err("RECUP cámara", x) }
        return nombreEnLaPc(cam, f.name)
    }

    /** [GRABAR-PC-1] ¿La red activa cobra o limita los datos (datos móviles, zona Wi-Fi de otro teléfono)? Los trozos de cámaras no suben ahí. */
    private fun redMedida(ctx: Context): Boolean = try {
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered
    } catch (x: Exception) { true }

    /**
     * [GRABAR-PC-1] Lo llama [GrabacionService] al cerrar un trozo de cámara. Solo si hay destino y Ariel activó «cámaras».
     * Se COPIA: el trozo nunca se borra del teléfono por esta vía (el tope de espacio ya cuida el sitio).
     */
    fun alTerminarTrozo(ctx: Context, f: java.io.File) {
        try {
            val app = ctx.applicationContext
            if (!camarasOn(app) || destino(app) == null) return
            val u = Uri.fromFile(f).toString()
            val l = enEspera(app).toMutableList()
            if (!l.contains(u)) l.add(u)
            guardarEspera(app, l)
            reintentar(app)
        } catch (x: Exception) { DebugLog.err("RECUP trozo", x) }
    }

    /** Lo llama [Recordings.noteDuration] cuando LiveRecorder guarda una grabación. No hace nada si no hay destino elegido. */
    fun alTerminarGrabacion(ctx: Context, uri: Uri?) {
        if (uri == null || destino(ctx) == null) return
        val l = enEspera(ctx).toMutableList()
        if (!l.contains(uri.toString())) l.add(uri.toString())
        guardarEspera(ctx, l)
        reintentar(ctx)
    }

    private fun nombreDe(ctx: Context, uri: Uri): String {
        val ruta = uri.path
        if (esArchivo(uri) && ruta != null) return nombreCamara(ctx, java.io.File(ruta))   // [GRABAR-PC-1]
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { q ->
                if (q.moveToFirst()) {
                    val i = q.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0) return RutasRemotas.limpio(q.getString(i) ?: "grabacion.ts", "grabacion.ts")
                }
            }
        } catch (x: Exception) { DebugLog.err("RECUP nombre", x) }
        return "grabacion.ts"
    }

    /** Pone a subir lo que esté en espera [REC-PC-4]: con WorkManager, en cuanto haya red. Seguro llamarlo varias veces (p. ej. al abrir Mis grabaciones). */
    fun reintentar(ctx: Context) {
        val app = ctx.applicationContext
        if (destino(app) == null || enEspera(app).isEmpty()) return
        try {
            // [REC-PC-4] si no está subiendo ya, se reemplaza la espera entre intentos para probar en el acto
            val req = OneTimeWorkRequest.Builder(RecUploadWorker::class.java)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (enNube(app)) NetworkType.UNMETERED else NetworkType.CONNECTED).build())   // [WEBDAV-2]
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(app).enqueueUniqueWork(TRABAJO,
                if (corriendo) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE, req)
        } catch (x: Exception) { DebugLog.err("RECUP programar", x) }
    }

    /** [REC-PC-4] Conexión al equipo con la clave que tenga ahora en «Mis equipos»; si ya no está allí, la guardada con el destino. */
    private fun origen(ctx: Context, d: Destino): EquipoShare.Origen {
        try {
            val a = JSONArray(ctx.getSharedPreferences("castv_devices", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("host") == d.host && o.optInt("port", 2121) == d.port && o.optString("tipo", "ftp") == d.tipo) {
                    return EquipoShare.Origen(d.tipo, d.host, d.port, o.optString("user"), o.optString("pass"))
                }
            }
        } catch (x: Exception) { DebugLog.err("RECUP equipo", x) }
        return EquipoShare.Origen(d.tipo, d.host, d.port, d.user, d.sellada)
    }

    /** [REC-PC-4] Sube lo que esté en espera, de una en una (lo llama [RecUploadWorker], fuera del hilo principal).
     *  Devuelve true si quedó algo por subir (sin red, equipo apagado o grabación aún sin cerrar): WorkManager lo reintenta. */
    internal fun subirAhora(ctx: Context, avance: (String, Int) -> Unit = { _, _ -> }, parar: () -> Boolean = { false }): Boolean {
        val app = ctx.applicationContext
        synchronized(this) {
            if (corriendo) return true   // otra vuelta sigue subiendo: este intento se repite más tarde
            corriendo = true
        }
        try {
            val d = destino(app) ?: return false
            val probadas = HashSet<String>()
            var enviadas = 0
            var ultima = ""
            while (true) {
                // las grabaciones que terminen mientras sube se toman en la vuelta siguiente
                val medida = redMedida(app)   // [GRABAR-PC-1] los trozos de cámaras esperan a un Wi-Fi sin límite de datos
                val pend = enEspera(app).filter { it !in probadas && !(medida && (esArchivo(Uri.parse(it)) || WebDavLogica.esDav(d.tipo))) }   // [WEBDAV-2]
                if (pend.isEmpty()) break
                probadas.addAll(pend)
                val hechas = ArrayList<String>()
                var fallo = false
                try {
                    origen(app, d).conectar().use { r ->
                        for (u in pend) {
                            val uri = Uri.parse(u)
                            if (esArchivo(uri)) {   // [GRABAR-PC-1] solo trozos que existan DENTRO de la carpeta de grabaciones (R9)
                                val ruta = uri.path
                                if (ruta == null || !GrabEnvio.valido(Grabaciones.raiz(app), java.io.File(ruta))) { hechas.add(u); olvidarRuta(app, u); continue }
                            }
                            val src = try { app.contentResolver.openInputStream(uri) } catch (x: Exception) { null }
                            if (src == null) {
                                // todavía abriéndose o ya borrada: si no existe se olvida, si no se deja para luego
                                val existe = try { app.contentResolver.query(uri, null, null, null, null)?.use { it.moveToFirst() } ?: false } catch (x: Exception) { false }
                                if (!existe) { hechas.add(u); olvidarRuta(app, u) }
                                continue
                            }
                            val nombre = nombreDe(app, uri)
                            val tam = pesoDe(app, uri)
                            // [REC-PC-3] ¿quedó a medias una subida nuestra de esta grabación?
                            var reusar: String? = null
                            val previa = rutaGuardada(app, u)
                            if (previa != null) {
                                val m0 = FolderSync.marca(d.tipo, d.host, d.port, previa)
                                if (FolderSync.marcada(app, m0)) {
                                    val remoto0 = try { r.size(previa) } catch (x: Exception) { -1L }
                                    if (tam > 0L && remoto0 == tam) {
                                        // ya había terminado (la app se cerró justo antes de anotarlo): no se sube otra vez
                                        src.close()
                                        FolderSync.desmarcar(app, m0)
                                        olvidarRuta(app, u)
                                        if (d.borrar && !esArchivo(uri)) {   // [GRABAR-PC-1] los trozos de cámaras no se borran
                                            try { app.contentResolver.delete(uri, null, null) } catch (x: Exception) { DebugLog.err("RECUP borrar", x) }
                                        }
                                        hechas.add(u)
                                        enviadas++
                                        ultima = nombre
                                        continue
                                    }
                                    if (tam > 0L && remoto0 in 0L until tam) reusar = previa   // resto cortado: se sube encima
                                    else FolderSync.desmarcar(app, m0)   // no se sabe o es otra cosa: no se toca
                                }
                                if (reusar == null) olvidarRuta(app, u)
                            }
                            if (reusar != null) DebugLog.add("RECUP: se completa una subida cortada")
                            val destinoRuta = reusar ?: libre(r, d.carpeta, nombre)
                            val m = FolderSync.marca(d.tipo, d.host, d.port, destinoRuta)
                            guardarRuta(app, u, destinoRuta)
                            FolderSync.marcar(app, m)   // [REC-PC-3] si esto se corta, el próximo intento lo completa
                            var local = 0L
                            val paso = nombre + " · " + d.nombre   // [SUBIDAS-LARGAS-1]
                            avance(paso, -1)
                            src.use { s2 -> r.upload(destinoRuta, s2) { x ->
                                local = x
                                if (parar()) throw java.io.IOException("cancelada")   // la marca queda: REC-PC-3 la completa luego
                                if (tam > 0L) avance(paso, (x * 100 / tam).toInt())
                            } }
                            FolderSync.desmarcar(app, m)
                            olvidarRuta(app, u)
                            val remoto = try { r.size(destinoRuta) } catch (x: Exception) { -1L }
                            val completa = tam <= 0L || local == tam   // [REC-PC-3] se leyó la grabación entera
                            if (d.borrar && !esArchivo(uri) && local > 0L && completa && (remoto == local || (remoto < 0L && !WebDavLogica.esDav(d.tipo)))) {   // [GRABAR-PC-1] [WEBDAV-2] en la nube solo se borra con el peso confirmado
                                try { app.contentResolver.delete(uri, null, null) } catch (x: Exception) { DebugLog.err("RECUP borrar", x) }
                            }
                            hechas.add(u)
                            enviadas++
                            ultima = nombre
                        }
                    }
                } catch (x: Exception) {
                    DebugLog.err("RECUP subir", x)   // sin red o equipo apagado: queda en espera
                    fallo = true
                }
                guardarEspera(app, enEspera(app).filter { !hechas.contains(it) })
                if (fallo) break
            }
            if (enviadas > 0) avisar(app, d, enviadas, ultima)
            return enEspera(app).isNotEmpty()
        } finally {
            corriendo = false
        }
    }

    /** [REC-PC-4] Notificación al terminar (un Toast no se ve con la app cerrada). Solo el nombre del equipo y del archivo (R9). */
    private fun avisar(ctx: Context, d: Destino, n: Int, ultima: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
                nm.createNotificationChannel(NotificationChannel(CANAL, "Grabaciones enviadas a equipos", NotificationManager.IMPORTANCE_LOW))
            }
            val texto = if (n == 1) "Grabación enviada a " + d.nombre + ": " + ultima
                else "Se enviaron " + n + " grabaciones a " + d.nombre
            val b = NotificationCompat.Builder(ctx, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle("CASTV · Mis grabaciones")
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
            val abrir = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            if (abrir != null) b.setContentIntent(PendingIntent.getActivity(ctx, 4, abrir,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            nm.notify(ID_AVISO, b.build())
        } catch (x: Exception) { DebugLog.err("RECUP aviso", x) }
    }

    /** Nombre que no pisa nada: «x.mp4», «x (2).mp4», «x (3).mp4»… */
    private fun libre(c: RemoteFs, carpeta: String, nombre: String): String {
        fun unir(n: String) = if (carpeta.endsWith("/")) carpeta + n else "$carpeta/$n"
        if (!c.exists(unir(nombre))) return unir(nombre)
        val punto = nombre.lastIndexOf('.')
        val base = if (punto > 0) nombre.substring(0, punto) else nombre
        val ext = if (punto > 0) nombre.substring(punto) else ""
        var i = 2
        while (i < 100) {
            val n = "$base ($i)$ext"
            if (!c.exists(unir(n))) return unir(n)
            i++
        }
        return unir(base + " (" + System.currentTimeMillis() + ")" + ext)
    }
}

/** [REC-PC-4] El trabajo que WorkManager lanza para subir las grabaciones en espera. Si queda alguna, se reintenta más tarde
 *  (2 min, 4, 8… hasta 5 h); tras 12 intentos se deja y vuelve a empezar al terminar otra grabación o al abrir Mis grabaciones. */
class RecUploadWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        // [SUBIDAS-LARGAS-1] en primer plano mientras sube, con «Cancelar»; sin primer plano no se corta al parar (como antes)
        val pp = WorkPrimerPlano(this, 7133, "castv_recupload", "Grabaciones enviadas a equipos", "CASTV · Enviando grabación", true)
        val quedan = try {
            RecUpload.subirAhora(applicationContext, { t, pct -> pp.avance(t, pct) }) { isStopped && pp.activo }
        } catch (e: Exception) {
            DebugLog.err("RECUP worker", e)
            true
        } finally { pp.terminar() }
        if (isStopped) return Result.success()   // cancelada: queda en espera hasta la próxima grabación o abrir Mis grabaciones
        return if (quedan && runAttemptCount < 12) Result.retry() else Result.success()
    }
}
