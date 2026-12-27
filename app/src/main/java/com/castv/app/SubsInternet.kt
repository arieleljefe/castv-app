package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.widget.Toast
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [CINE-44b] Buscar y bajar subtítulos de OpenSubtitles.
 * Clave y cuenta quedan en `castv_cine` (fuera del respaldo); la contraseña, cifrada con [CamVault]. Nada va al /log (R9).
 */
internal object SubsInternet {
    private const val AGENTE = "CASTV v1.0"
    private const val HOST = "api.opensubtitles.com"
    private val IDIOMAS = listOf("Español" to "es", "Inglés" to "en", "Portugués" to "pt-br,pt-pt",
        "Francés" to "fr", "Italiano" to "it", "Alemán" to "de")
    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }
    private var token: String? = null
    private var hostSesion = HOST

    private fun prefs(a: Context) = a.getSharedPreferences("castv_cine", Context.MODE_PRIVATE)
    private fun clave(a: Context) = prefs(a).getString("os_clave", "") ?: ""

    /** [video] es el archivo del teléfono; [listo] recibe el .srt ya guardado (en el hilo de la pantalla). */
    fun abrir(a: Activity, video: Uri, nombre: String, listo: (File) -> Unit) {
        if (clave(a).isEmpty()) pedirClave(a) { abrir(a, video, nombre, listo) } else idiomas(a, video, nombre, listo)
    }

    private fun pedirClave(a: Activity, luego: () -> Unit) {
        Hojas.input(a, "Clave de OpenSubtitles", "opensubtitles.com › API consumers", "Guardar") { v ->
            if (v.isNotBlank()) {
                prefs(a).edit().putString("os_clave", v.trim()).apply()
                luego()
            }
        }
    }

    private fun cuenta(a: Activity, luego: () -> Unit) {
        Hojas.input(a, "Usuario de OpenSubtitles", "Usuario (no el correo)", "Siguiente") { u ->
            val campo = Hojas.campo(a, "Contraseña").apply {
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            Hojas.panel(a, "Contraseña", view = Hojas.caja(a, campo), foco = campo, botones = listOf(
                Hojas.Boton("Guardar") {
                    val sellada = CamVault.seal(campo.text.toString())
                    if (u.isBlank() || sellada.isNullOrEmpty()) {
                        CastvToast.makeText(a, "No se guardó la cuenta", Toast.LENGTH_SHORT).show()
                    } else {
                        prefs(a).edit().putString("os_usuario", u.trim()).putString("os_pass", sellada).apply()
                        token = null
                        hostSesion = HOST
                    }
                    luego()
                },
                Hojas.Boton("Cancelar")))
        }
    }

    private fun idiomas(a: Activity, video: Uri, nombre: String, listo: (File) -> Unit) {
        val ultimo = prefs(a).getString("os_idioma", "es")
        val orden = IDIOMAS.sortedBy { if (it.second == ultimo) 0 else 1 }
        val filas = orden.map { it.first } + "👤 Cuenta (más descargas al día)" + "🔑 Cambiar clave"
        Hojas.lista(a, "¿Qué idioma?", filas.toTypedArray<CharSequence>()) { i ->
            when {
                i < orden.size -> {
                    prefs(a).edit().putString("os_idioma", orden[i].second).apply()
                    buscar(a, video, nombre, orden[i].second, listo)
                }
                i == orden.size -> cuenta(a) { idiomas(a, video, nombre, listo) }
                else -> pedirClave(a) { idiomas(a, video, nombre, listo) }
            }
        }
    }

    private fun pedir(a: Context, host: String, ruta: String, q: Map<String, String> = emptyMap(), cuerpo: JSONObject? = null): String {
        val u = "https://$host/api/v1/$ruta".toHttpUrl().newBuilder()
        for ((k, v) in q.toSortedMap()) u.addQueryParameter(k, v)
        val req = Request.Builder().url(u.build())
            .header("Api-Key", clave(a)).header("User-Agent", AGENTE).header("Accept", "application/json")
        token?.let { req.header("Authorization", "Bearer $it") }
        if (cuerpo != null) req.post(cuerpo.toString().toRequestBody("application/json".toMediaType()))
        http.newCall(req.build()).execute().use { r ->
            val texto = r.body?.string() ?: ""
            if (r.code == 401 && token != null) { token = null; hostSesion = HOST }
            if (!r.isSuccessful) throw IllegalStateException(when (r.code) {
                401, 403 -> "OpenSubtitles no aceptó la clave o la cuenta."
                406 -> "Se acabaron las descargas de hoy en OpenSubtitles."
                429 -> "Demasiados pedidos seguidos. Espera un momento."
                else -> "OpenSubtitles respondió ${r.code}."
            })
            return texto
        }
    }

    private fun entrar(a: Context) {
        if (token != null) return
        val usuario = prefs(a).getString("os_usuario", "") ?: ""
        val pass = CamVault.open(prefs(a).getString("os_pass", "") ?: "")
        if (usuario.isEmpty() || pass.isEmpty()) return
        val o = JSONObject(pedir(a, HOST, "login", cuerpo = JSONObject().put("username", usuario).put("password", pass)))
        token = o.optString("token").ifEmpty { null }
        hostSesion = o.optString("base_url").removePrefix("https://").trimEnd('/').ifEmpty { HOST }
    }

    /** Huella del video; null si no se puede leer (entonces se busca solo por el nombre). */
    private fun huella(a: Context, video: Uri): String? = runCatching {
        a.contentResolver.openFileDescriptor(video, "r")!!.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { c ->
                val tam = c.size()
                if (tam < OsLogica.TROZO) return@use null
                fun trozo(desde: Long): ByteArray {
                    val b = ByteBuffer.allocate(OsLogica.TROZO)
                    c.position(desde)
                    while (b.hasRemaining() && c.read(b) >= 0) { }
                    return b.array()
                }
                OsLogica.huella(tam, trozo(0L), trozo(tam - OsLogica.TROZO))
            }
        }
    }.getOrNull()

    private fun <T> enFondo(a: Activity, trabajo: () -> T, listo: (T) -> Unit) {
        thread {
            val r = runCatching(trabajo)
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                r.onSuccess(listo).onFailure { e ->
                    val msg = if (e is IllegalStateException) e.message ?: "" else "No se pudo conectar con OpenSubtitles. Revisa internet."
                    Hojas.aviso(a, "Subtítulos", msg)
                }
            }
        }
    }

    private fun buscar(a: Activity, video: Uri, nombre: String, idioma: String, listo: (File) -> Unit) {
        val n = CineLogica.leer(nombre)
        CastvToast.makeText(a, "Buscando subtítulos…", Toast.LENGTH_SHORT).show()
        enFondo(a, {
            val q = mutableMapOf("languages" to idioma)
            if (n.titulo.isNotEmpty()) q["query"] = n.titulo.lowercase()
            if (n.temporada != null && n.episodio != null) {
                q["season_number"] = n.temporada.toString()
                q["episode_number"] = n.episodio.toString()
            } else if (n.anio != null) q["year"] = n.anio.toString()
            huella(a, video)?.let { q["moviehash"] = it }
            OsLogica.resultados(pedir(a, HOST.takeIf { token == null } ?: hostSesion, "subtitles", q))
        }) { subs ->
            if (subs.isEmpty()) {
                Hojas.aviso(a, "Sin resultados", "No hay subtítulos en ese idioma para «${n.titulo}». Prueba otro idioma o renombra el video.")
                return@enFondo
            }
            val filas = subs.map { (if (it.exacto) "✓ Mismo video · " else "") + it.version + " · " + it.idioma + " · " + it.descargas + " descargas" }
            Hojas.lista(a, "Elige un subtítulo", filas.toTypedArray<CharSequence>()) { i -> bajar(a, video, subs[i], listo) }
        }
    }

    private fun bajar(a: Activity, video: Uri, sub: OsLogica.Sub, listo: (File) -> Unit) {
        CastvToast.makeText(a, "Bajando…", Toast.LENGTH_SHORT).show()
        enFondo(a, {
            entrar(a)
            val o = JSONObject(pedir(a, hostSesion, "download", cuerpo = JSONObject().put("file_id", sub.archivo).put("sub_format", "srt")))
            val bytes = http.newCall(Request.Builder().url(o.getString("link")).header("User-Agent", AGENTE).build()).execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("No se pudo bajar el archivo (${r.code}).")
                r.body!!.bytes()
            }
            val dir = File(a.filesDir, "subs").apply { mkdirs() }
            val f = File(dir, "os_" + Integer.toHexString(video.toString().hashCode()) + ".srt")
            f.writeBytes(bytes)
            f to o.optInt("remaining", -1)
        }) { (f, quedan) ->
            if (quedan >= 0) CastvToast.makeText(a, "Descargas que quedan hoy: $quedan", Toast.LENGTH_LONG).show()
            listo(f)
        }
    }
}
