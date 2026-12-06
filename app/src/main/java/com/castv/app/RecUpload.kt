package com.castv.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [REC-PC-1] Al terminar una grabación, la sube sola a una carpeta de un equipo de «Mis equipos» (FTP o carpetas de Windows),
 * con la misma conexión de SHARE-1 ([EquipoShare.Origen]). Nunca reemplaza un archivo que ya exista en el equipo (añade « (2)»).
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
        prefs(ctx).edit().remove("dest").remove("espera").apply()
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

    /** Lo llama quien termina una grabación (el archivo ya está cerrado). No hace nada si no hay destino elegido. */
    fun alTerminarGrabacion(ctx: Context, f: File) {
        if (destino(ctx) == null || !f.isFile || f.length() <= 0L) return
        val l = enEspera(ctx).toMutableList()
        if (!l.contains(f.absolutePath)) l.add(f.absolutePath)
        guardarEspera(ctx, l)
        reintentar(ctx)
    }

    /** Sube lo que esté en espera, de una en una y en un hilo aparte. Seguro llamarlo varias veces (p. ej. al abrir la app). */
    fun reintentar(ctx: Context) {
        val app = ctx.applicationContext
        val d = destino(app) ?: return
        if (enEspera(app).isEmpty() || corriendo) return
        corriendo = true
        Thread {
            try {
                val pend = enEspera(app).toMutableList()
                val hechas = ArrayList<String>()
                var aviso: String? = null
                try {
                    val c = EquipoShare.Origen(d.tipo, d.host, d.port, d.user, d.sellada).conectar()
                    c.use { r ->
                        for (ruta in pend) {
                            val f = File(ruta)
                            if (!f.isFile) { hechas.add(ruta); continue }   // ya no existe: se olvida
                            val destinoRuta = libre(r, d.carpeta, RutasRemotas.limpio(f.name))
                            f.inputStream().use { src -> r.upload(destinoRuta, src) { } }
                            val remoto = try { r.size(destinoRuta) } catch (x: Exception) { -1L }
                            if (d.borrar && (remoto == f.length() || remoto < 0L)) f.delete()
                            hechas.add(ruta)
                            aviso = "Grabación enviada a " + d.nombre + ": " + f.name
                        }
                    }
                } catch (x: Exception) {
                    DebugLog.err("RECUP subir", x)   // sin red o equipo apagado: queda en espera
                }
                val resto = enEspera(app).filter { !hechas.contains(it) }
                guardarEspera(app, resto)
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
