package com.castv.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import android.provider.OpenableColumns

/**
 * [REC-PC-1] Al terminar una grabación, la sube sola a una carpeta de un equipo de «Mis equipos» (FTP o carpetas de Windows),
 * con la misma conexión de SHARE-1 ([EquipoShare.Origen]). Nunca reemplaza un archivo que ya exista en el equipo (añade « (2)»),
 * salvo el resto de una subida suya que se cortó [REC-PC-3]: se recuerda la ruta elegida y la marca de [FolderSync.marca] (SYNC-3);
 * si al reintentar lo que hay en el equipo es más chico que la grabación, se sube encima en vez de crear « (2)».
 * Solo borra la grabación del teléfono si Ariel lo eligió Y el equipo confirma el mismo peso (o no lo dice y la subida no dio error).
 * Si el equipo no responde (otra Wi-Fi, apagado), la grabación queda en la lista de espera y se reintenta con [reintentar].
 * El destino se elige en Más › Mis equipos › entrar a una carpeta › «📼 Guardar mis grabaciones aquí».
 */
object RecUpload {

    private const val P = "castv_recupload"
    private const val MAX_ESPERA = 30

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
        e.remove("dest").remove("espera").apply()
    }

    /** [REC-PC-3] Ruta del equipo elegida para esa grabación (se guarda antes de subir y se olvida al terminar). */
    private fun rutaGuardada(ctx: Context, u: String): String? = prefs(ctx).getString("ruta|$u", null)

    private fun guardarRuta(ctx: Context, u: String, ruta: String) { prefs(ctx).edit().putString("ruta|$u", ruta).apply() }

    private fun olvidarRuta(ctx: Context, u: String) { prefs(ctx).edit().remove("ruta|$u").apply() }

    /** [REC-PC-3] Peso de la grabación en el teléfono, o -1 si Android no lo dice. */
    private fun pesoDe(ctx: Context, uri: Uri): Long {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { q ->
                if (q.moveToFirst() && !q.isNull(0)) return q.getLong(0)
            }
        } catch (x: Exception) { DebugLog.err("RECUP peso", x) }
        return -1L
    }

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

    /** Lo llama [Recordings.noteDuration] cuando LiveRecorder guarda una grabación. No hace nada si no hay destino elegido. */
    fun alTerminarGrabacion(ctx: Context, uri: Uri?) {
        if (uri == null || destino(ctx) == null) return
        val l = enEspera(ctx).toMutableList()
        if (!l.contains(uri.toString())) l.add(uri.toString())
        guardarEspera(ctx, l)
        reintentar(ctx)
    }

    private fun nombreDe(ctx: Context, uri: Uri): String {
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

    /** Sube lo que esté en espera, de una en una y en un hilo aparte. Seguro llamarlo varias veces (p. ej. al abrir Mis grabaciones). */
    fun reintentar(ctx: Context) {
        val app = ctx.applicationContext
        val d = destino(app) ?: return
        if (enEspera(app).isEmpty() || corriendo) return
        corriendo = true
        Thread {
            try {
                val pend = enEspera(app)
                val hechas = ArrayList<String>()
                var aviso: String? = null
                try {
                    EquipoShare.Origen(d.tipo, d.host, d.port, d.user, d.sellada).conectar().use { r ->
                        for (u in pend) {
                            val uri = Uri.parse(u)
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
                                        if (d.borrar) {
                                            try { app.contentResolver.delete(uri, null, null) } catch (x: Exception) { DebugLog.err("RECUP borrar", x) }
                                        }
                                        hechas.add(u)
                                        aviso = "Grabación enviada a " + d.nombre + ": " + nombre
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
                            src.use { s2 -> r.upload(destinoRuta, s2) { x -> local = x } }
                            FolderSync.desmarcar(app, m)
                            olvidarRuta(app, u)
                            val remoto = try { r.size(destinoRuta) } catch (x: Exception) { -1L }
                            val completa = tam <= 0L || local == tam   // [REC-PC-3] se leyó la grabación entera
                            if (d.borrar && local > 0L && completa && (remoto == local || remoto < 0L)) {
                                try { app.contentResolver.delete(uri, null, null) } catch (x: Exception) { DebugLog.err("RECUP borrar", x) }
                            }
                            hechas.add(u)
                            aviso = "Grabación enviada a " + d.nombre + ": " + nombre
                        }
                    }
                } catch (x: Exception) {
                    DebugLog.err("RECUP subir", x)   // sin red o equipo apagado: queda en espera
                }
                guardarEspera(app, enEspera(app).filter { !hechas.contains(it) })
                val msg = aviso
                if (msg != null) Handler(Looper.getMainLooper()).post { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
            } finally {
                corriendo = false
            }
        }.start()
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
