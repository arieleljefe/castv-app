package com.castv.app

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * [PLEX-1] Cliente de Plex para «Mis equipos»: la biblioteca del servidor se ve como carpetas (Biblioteca › Serie › Temporada ›
 * Episodio) y cada película, episodio o canción se baja o se ve en la TV por [RemoteFs], leyendo por partes el archivo ORIGINAL
 * (el servidor no transcodifica). Solo para ver y bajar: no sube nada.
 * Se entra con el TOKEN de Plex (va en el campo de la clave; el usuario no se usa). Un token que no sirve se lanza como
 * [FtpClient.BadLogin]. El certificado del servidor se comprueba siempre.
 */
class PlexClient(private val base: String) : RemoteFs {

    private class Hijo(val nombre: String, val dir: Boolean, val size: Long, val ref: PlexLogica.Ref)

    private var token = ""
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)   // un desvío podría mandar el token a otro sitio
        .build()

    /** No abre la red todavía: el token se prueba en la primera orden. El usuario no se usa. */
    fun connect(user: String, pass: String) {
        token = pass.trim()
    }

    /** GET autenticado; el que lo llama cierra la respuesta. */
    private fun pedir(rel: String, offset: Long = 0, quiereJson: Boolean = false): Response {
        if (token.isEmpty()) throw FtpClient.BadLogin()
        val b = Request.Builder().url(base + rel).get()
            .header("X-Plex-Token", token)
            .header("X-Plex-Client-Identifier", "castv-android")
            .header("X-Plex-Product", "CASTV")
        if (quiereJson) b.header("Accept", "application/json")
        if (offset > 0) b.header("Range", "bytes=$offset-")
        val r = http.newCall(b.build()).execute()
        if (r.code == 401 || r.code == 403) { r.close(); throw FtpClient.BadLogin() }
        if (r.isRedirect) { r.close(); throw IOException("El servidor desvía la dirección: revisa la ruta y si es https") }
        return r
    }

    private fun json(rel: String): JSONObject = pedir(rel, 0, true).use { r ->
        if (r.code != 200) throw IOException(if (r.code == 404) "No existe en el servidor" else "El servidor contestó ${r.code}")
        try { JSONObject(r.body?.string() ?: "") } catch (e: JSONException) { throw IOException("Respuesta inesperada del servidor: revisa el puerto (32400) y si es https") }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private val tramo = "X-Plex-Container-Start=0&X-Plex-Container-Size=1500"

    /** Lo que hay dentro de [padre] (null = las bibliotecas). Deja anotada cada ruta para abrirla después sin recorrer todo. */
    private fun hijos(padre: PlexLogica.Ref?, rutaPadre: String): List<Hijo> {
        val continuar = padre?.tipo == "continuar"   // [14c] la carpeta «Continuar viendo»
        val rel = if (padre == null) "/library/sections"
        else if (padre.tipo == "section") "/library/sections/${enc(padre.clave)}/all?$tramo"
        else if (continuar) "/library/onDeck?X-Plex-Container-Start=0&X-Plex-Container-Size=40"
        else "/library/metadata/${enc(padre.clave)}/children?$tramo"
        val mc = json(rel).optJSONObject("MediaContainer") ?: return emptyList()
        val arr = mc.optJSONArray(if (padre == null) "Directory" else "Metadata") ?: return emptyList()
        val crudos = ArrayList<Hijo>()
        if (padre == null && hayParaContinuar()) crudos.add(Hijo(MediosExtra.CONTINUAR, true, 0L, PlexLogica.Ref("continuar", "", 0L, false, "continuar")))   // [14c]
        for (k in 0 until arr.length()) {
            val o = arr.optJSONObject(k) ?: continue
            if (padre == null) {
                val key = o.optString("key")
                if (key.isEmpty() || o.optString("type") == "photo") continue
                crudos.add(Hijo(JellyfinLogica.limpio(o.optString("title")), true, 0L, PlexLogica.Ref(key, "", 0L, false, "section")))
                continue
            }
            val clave = o.optString("ratingKey")
            val tipo = o.optString("type")
            val dir = PlexLogica.esCarpeta(tipo)
            if (clave.isEmpty() || (!dir && !PlexLogica.esReproducible(tipo))) continue
            val media = o.optJSONArray("Media")?.optJSONObject(0)
            val parte = media?.optJSONArray("Part")?.optJSONObject(0)
            val parteKey = parte?.optString("key") ?: ""
            if (!dir && parteKey.isEmpty()) continue
            val audio = tipo == "track"
            val nom0 = PlexLogica.nombre(tipo, o.optString("title"),
                if (o.has("index")) o.optInt("index") else null,
                if (o.has("year")) o.optInt("year") else null)
            val nom = if (continuar && tipo == "episode") MediosExtra.conSerie(o.optString("grandparentTitle"), nom0) else nom0   // [14c]
            var cont = parte?.optString("container") ?: ""
            if (cont.isEmpty()) cont = media?.optString("container") ?: ""
            val nombre = if (dir) nom else nom + "." + JellyfinLogica.extDe(cont, audio)
            val peso = if (dir) 0L else (parte?.optLong("size", 0L) ?: 0L)
            val visto = !dir && o.optInt("viewCount", 0) > 0   // [14c]
            val avance = if (dir) 0L else o.optLong("viewOffset", 0L)
            crudos.add(Hijo(nombre, dir, peso, PlexLogica.Ref(clave, if (dir) "" else parteKey, peso, audio, tipo, visto, o.optString("thumb"), avance)))
        }
        val nombres = JellyfinLogica.unicos(crudos.map { it.nombre })
        val out = ArrayList<Hijo>()
        for ((n, h) in crudos.withIndex()) {
            val nuevo = Hijo(nombres[n], h.dir, h.size, h.ref)
            PlexLogica.recordar(base + rutaPadre.trimEnd('/') + "/" + nuevo.nombre, h.ref)
            out.add(nuevo)
        }
        return out
    }

    /** [14c] ¿Hay algo a medias para la carpeta «Continuar viendo»? Si falla, simplemente no se muestra la carpeta. */
    private fun hayParaContinuar(): Boolean = try {
        (json("/library/onDeck?X-Plex-Container-Start=0&X-Plex-Container-Size=1").optJSONObject("MediaContainer")?.optJSONArray("Metadata")?.length() ?: 0) > 0
    } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { false }

    /** El elemento de una ruta: primero de la memoria; si no está (app reiniciada), baja por las carpetas hasta encontrarlo. */
    private fun resolver(path: String): PlexLogica.Ref? {
        val segs = RutasRemotas.partir(path)
        if (segs.isEmpty()) return null
        PlexLogica.buscar(base + "/" + segs.joinToString("/"))?.let { return it }
        var actual: PlexLogica.Ref? = null
        var ruta = ""
        for (s in segs) {
            val h = hijos(actual, ruta).firstOrNull { it.nombre == s } ?: return null
            actual = h.ref
            ruta += "/$s"
        }
        return actual
    }

    override fun list(path: String): List<FtpClient.Entry> {
        val segs = RutasRemotas.partir(path)
        val lista = if (segs.isEmpty()) hijos(null, "")
        else hijos(resolver(path) ?: throw IOException("No existe en el servidor"), "/" + segs.joinToString("/"))
        return lista.map { FtpClient.Entry(it.nombre, it.dir, it.size) }
    }

    override fun exists(path: String): Boolean = try { RutasRemotas.partir(path).isEmpty() || resolver(path) != null } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { false }

    override fun size(path: String): Long {
        val ref = try { resolver(path) } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { null } ?: return -1L
        if (ref.size > 0) return ref.size
        return try {
            val mc = json("/library/metadata/${enc(ref.clave)}").optJSONObject("MediaContainer")
            val o = mc?.optJSONArray("Metadata")?.optJSONObject(0)
            o?.optJSONArray("Media")?.optJSONObject(0)?.optJSONArray("Part")?.optJSONObject(0)?.optLong("size", -1L) ?: -1L
        } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { -1L }
    }

    private fun abrirFlujo(path: String, offset: Long): Response {
        val ref = resolver(path) ?: throw IOException("No existe en el servidor")
        if (ref.parte.isEmpty()) throw IOException("Eso es una carpeta, no un archivo")
        return pedir(ref.parte.replace(" ", "%20"), offset)
    }

    override fun download(path: String, out: OutputStream, progress: (Long) -> Unit) {
        abrirFlujo(path, 0).use { r ->
            if (r.code != 200) throw IOException(if (r.code == 404) "No existe en el servidor" else "El servidor contestó ${r.code}")
            val ent = r.body?.byteStream() ?: throw IOException("Respuesta vacía")
            val buf = ByteArray(65536)
            var total = 0L
            while (true) {
                val n = ent.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                total += n
                progress(total)
            }
        }
    }

    /** Lee desde [offset]; si el servidor no admite rangos y manda todo, se salta lo que sobra. Cerrar lo devuelto cierra la conexión. */
    override fun open(path: String, offset: Long): InputStream {
        val r = abrirFlujo(path, offset)
        try {
            if (r.code != 200 && r.code != 206) throw IOException(if (r.code == 404) "No existe en el servidor" else "El servidor contestó ${r.code}")
            val ent = r.body?.byteStream() ?: throw IOException("Respuesta vacía")
            if (offset > 0 && r.code == 200) {
                var falta = offset
                while (falta > 0) {
                    val n = ent.skip(falta)
                    if (n <= 0) { if (ent.read() < 0) break else falta-- } else falta -= n
                }
            }
            return object : java.io.FilterInputStream(ent) {
                override fun close() { try { super.close() } finally { r.close() } }
            }
        } catch (e: Exception) {
            r.close()
            throw e
        }
    }

    /** [14c] La portada del elemento; null si no tiene o no se pudo bajar. */
    override fun portada(path: String): ByteArray? {
        val ref = try { resolver(path) } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { null } ?: return null
        if (ref.imagen.isEmpty()) return null
        return try {
            pedir(ref.imagen.replace(" ", "%20")).use { r ->
                val b = r.body
                if (r.code != 200 || b == null || b.contentLength() > 3_000_000L) null else b.bytes()
            }
        } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { null }
    }

    /** [14c] Marca un archivo como visto o no visto en el servidor (de tu cuenta). */
    override fun marcarVisto(path: String, visto: Boolean) {
        val ref = resolver(path) ?: throw IOException("No existe en el servidor")
        if (ref.parte.isEmpty()) throw IOException("Solo se marca un archivo, no una carpeta")
        val orden = if (visto) "scrobble" else "unscrobble"
        pedir("/:/$orden?identifier=com.plexapp.plugins.library&key=${enc(ref.clave)}").use { r ->
            if (r.code !in 200..299) throw IOException(if (r.code == 404) "No existe en el servidor" else "El servidor contestó ${r.code}")
        }
        val k = base + "/" + RutasRemotas.partir(path).joinToString("/")
        PlexLogica.recordar(k, PlexLogica.Ref(ref.clave, ref.parte, ref.size, ref.audio, ref.tipo, visto, ref.imagen, if (visto) 0L else ref.avanceMs))
    }

    override fun upload(path: String, source: InputStream, progress: (Long) -> Unit) {
        throw IOException("Un servidor Plex es solo para ver y bajar")
    }

    override fun close() { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
}
