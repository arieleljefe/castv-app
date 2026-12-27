package com.castv.app

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.widget.Toast
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [CINE-44a] Ficha de cine y series (TMDB): portada, sinopsis, reparto y año.
 * La clave es de cada persona y se guarda en `castv_cine`, que no entra en el respaldo (R9). Nada va al /log.
 */
internal object CineFicha {
    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build() }
    private fun prefs(a: Context) = a.getSharedPreferences("castv_cine", Context.MODE_PRIVATE)

    fun abrir(a: Activity, archivo: String) {
        val guardada = prefs(a).getString("f:$archivo", null)
        when {
            guardada != null -> mostrar(a, archivo, guardada, prefs(a).getString("p:$archivo", "") ?: "")
            prefs(a).getString("clave", "").isNullOrEmpty() -> pedirClave(a, archivo)
            else -> buscar(a, archivo, CineLogica.leer(archivo))
        }
    }

    private fun pedirClave(a: Activity, archivo: String) {
        Hojas.input(a, "Clave de TMDB", "themoviedb.org › Ajustes › API", "Guardar") { v ->
            if (v.isNotBlank()) {
                prefs(a).edit().putString("clave", v.trim()).apply()
                buscar(a, archivo, CineLogica.leer(archivo))
            }
        }
    }

    private fun otroTitulo(a: Activity, archivo: String) {
        val n = CineLogica.leer(archivo)
        Hojas.input(a, "Buscar otro título", n.titulo, "Buscar") { v ->
            if (v.isNotBlank()) buscar(a, archivo, CineLogica.Nombre(v.trim(), null, n.temporada, n.episodio))
        }
    }

    private fun bytes(url: okhttp3.HttpUrl, token: String?): ByteArray {
        val req = Request.Builder().url(url)
        if (token != null) req.header("Authorization", "Bearer $token")
        http.newCall(req.build()).execute().use { r ->
            if (r.code == 401) throw IllegalStateException("TMDB no aceptó la clave.")
            if (!r.isSuccessful) throw IllegalStateException("TMDB respondió ${r.code}.")
            return r.body!!.bytes()
        }
    }

    /** Admite la «API Key» corta (va en la dirección) o el token largo de lectura (va en la cabecera). */
    private fun api(a: Context, ruta: String, vararg q: Pair<String, String>): String {
        val clave = prefs(a).getString("clave", "") ?: ""
        val token = clave.takeIf { it.startsWith("eyJ") }
        val u = "https://api.themoviedb.org/3/$ruta".toHttpUrl().newBuilder().addQueryParameter("language", "es-MX")
        for ((k, v) in q) u.addQueryParameter(k, v)
        if (token == null) u.addQueryParameter("api_key", clave)
        return String(bytes(u.build(), token), Charsets.UTF_8)
    }

    private fun <T> enFondo(a: Activity, archivo: String, trabajo: () -> T, listo: (T) -> Unit) {
        thread {
            val r = runCatching(trabajo)
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                r.onSuccess(listo).onFailure { e ->
                    val msg = if (e is IllegalStateException) e.message ?: "" else "No se pudo conectar con TMDB. Revisa internet."
                    Hojas.panel(a, "Ficha de cine", msg, botones = listOf(
                        Hojas.Boton("Cambiar clave") { pedirClave(a, archivo) },
                        Hojas.Boton("Cerrar")))
                }
            }
        }
    }

    private fun buscar(a: Activity, archivo: String, n: CineLogica.Nombre) {
        if (n.titulo.isEmpty()) { otroTitulo(a, archivo); return }
        CastvToast.makeText(a, "Buscando «${n.titulo}»…", Toast.LENGTH_SHORT).show()
        val serie = n.episodio != null
        enFondo(a, archivo, {
            CineLogica.hallados(api(a, if (serie) "search/tv" else "search/multi", "query" to n.titulo), serie, n.anio)
        }) { lista ->
            val filas = lista.map { it.titulo + (if (it.anio.isEmpty()) "" else " (${it.anio})") + (if (it.serie) " · serie" else "") } +
                "✏ Buscar otro título"
            Hojas.lista(a, if (lista.isEmpty()) "Sin resultados" else "¿Cuál es?", filas.toTypedArray<CharSequence>()) { i ->
                if (i < lista.size) detalle(a, archivo, lista[i], n) else otroTitulo(a, archivo)
            }
        }
    }

    private fun detalle(a: Activity, archivo: String, h: CineLogica.Hallado, n: CineLogica.Nombre) {
        enFondo(a, archivo, {
            val base = (if (h.serie) "tv/" else "movie/") + h.id
            val d = api(a, base, "append_to_response" to "credits")
            // si el episodio no existe en TMDB, queda la ficha de la serie
            val ep = if (h.serie && n.temporada != null && n.episodio != null)
                runCatching { api(a, "$base/season/${n.temporada}/episode/${n.episodio}") }.getOrNull() else null
            CineLogica.ficha(d, h.serie, ep) to CineLogica.portada(d)
        }) { (texto, portada) ->
            prefs(a).edit().putString("f:$archivo", texto).putString("p:$archivo", portada).apply()
            mostrar(a, archivo, texto, portada)
        }
    }

    private fun mostrar(a: Activity, archivo: String, texto: String, portada: String) {
        val img = ImageView(a).apply {
            adjustViewBounds = true
            maxHeight = Podcasts.dp(a, 260)
            contentDescription = "Portada"
        }
        val pie = "\n\nDatos de TMDB. CASTV usa su API, pero TMDB no la avala ni certifica."
        val cuerpo = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(img)
            addView(Hojas.texto(a, texto + pie))
        }
        Hojas.panel(a, "Ficha", view = cuerpo, botones = listOf(
            Hojas.Boton("✏ Buscar otro título") { otroTitulo(a, archivo) },
            Hojas.Boton("Cambiar clave") { pedirClave(a, archivo) },
            Hojas.Boton("Cerrar")))
        if (portada.isEmpty()) return
        val f = File(a.cacheDir, "cine_" + portada.filter { it.isLetterOrDigit() })
        thread {
            val bmp = runCatching {
                if (!f.exists()) f.writeBytes(bytes("https://image.tmdb.org/t/p/w342$portada".toHttpUrl(), null))
                BitmapFactory.decodeFile(f.path)
            }.getOrNull()
            a.runOnUiThread { if (bmp != null) img.setImageBitmap(bmp) }
        }
    }
}
