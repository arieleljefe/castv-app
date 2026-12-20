package com.castv.app

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * [JELLYFIN-1] Cliente de Jellyfin y Emby para «Mis equipos»: la biblioteca del servidor se ve como carpetas
 * (Biblioteca › Serie › Temporada › Episodio) y cada película, episodio o canción se baja o se ve en la TV por [RemoteFs], leyendo
 * por partes el archivo ORIGINAL (static=true: el servidor no transcodifica). Solo para ver y bajar: no sube nada.
 * Usuario o clave incorrectos se lanzan como [FtpClient.BadLogin]. El certificado del servidor se comprueba siempre.
 * La sesión (token) se guarda en memoria unas horas para no iniciar sesión en cada pedido de la TV.
 */
class JellyfinClient(private val base: String) : RemoteFs {

    private class Sesion(val token: String, val userId: String, val hasta: Long)

    private class Hijo(val nombre: String, val dir: Boolean, val size: Long, val ref: JellyfinLogica.Ref)

    private var user = ""
    private var pass = ""
    private var sesion: Sesion? = null
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)   // un desvío podría mandar la clave a otro sitio
        .build()

    companion object {
        private val sesiones = HashMap<String, Sesion>()
        private const val VIDA_MS = 6 * 60 * 60 * 1000L
    }

    /** No abre la red todavía: el inicio de sesión se hace en la primera orden. */
    fun connect(user: String, pass: String) {
        this.user = user
        this.pass = pass
    }

    private fun claveSesion() = base + "|" + user + "|" + JellyfinLogica.sha256(pass)

    private fun sesionOk(): Sesion {
        sesion?.let { return it }
        val k = claveSesion()
        synchronized(sesiones) {
            val s = sesiones[k]
            if (s != null && s.hasta > System.currentTimeMillis()) { sesion = s; return s }
        }
        val nueva = autenticar()
        synchronized(sesiones) { sesiones[k] = nueva }
        sesion = nueva
        return nueva
    }

    private fun olvidarSesion() {
        sesion = null
        synchronized(sesiones) { sesiones.remove(claveSesion()) }
    }

    private fun autenticar(): Sesion {
        val cuerpo = JSONObject().put("Username", user).put("Pw", pass).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val rq = Request.Builder().url("$base/Users/AuthenticateByName").post(cuerpo)
            .header("X-Emby-Authorization", JellyfinLogica.cabecera(null))
            .header("Authorization", JellyfinLogica.cabecera(null))
            .build()
        http.newCall(rq).execute().use { r ->
            if (r.code == 400 || r.code == 401 || r.code == 403) throw FtpClient.BadLogin()
            if (r.isRedirect) throw IOException("El servidor desvía la dirección: revisa la ruta y si es https")
            if (r.code == 404) throw IOException("No parece un servidor Jellyfin o Emby: revisa el puerto y la ruta")
            if (r.code !in 200..299) throw IOException("El servidor contestó ${r.code}")
            val j = try { JSONObject(r.body?.string() ?: "") } catch (e: JSONException) { throw IOException("Respuesta inesperada del servidor") }
            val token = j.optString("AccessToken")
            val uid = j.optJSONObject("User")?.optString("Id") ?: ""
            if (token.isEmpty() || uid.isEmpty()) throw IOException("El servidor no dio acceso")
            return Sesion(token, uid, System.currentTimeMillis() + VIDA_MS)
        }
    }

    /** GET autenticado. Con 401 una vez vuelve a iniciar sesión (el token pudo caducar); el que lo llama cierra la respuesta. */
    private fun pedir(rel: String, offset: Long = 0, reintento: Boolean = true): Response {
        val s = sesionOk()
        val b = Request.Builder().url(base + rel).get()
            .header("X-Emby-Token", s.token)
            .header("X-Emby-Authorization", JellyfinLogica.cabecera(s.token))
            .header("Authorization", JellyfinLogica.cabecera(s.token))
        if (offset > 0) b.header("Range", "bytes=$offset-")
        val r = http.newCall(b.build()).execute()
        if (r.code == 401) {
            r.close()
            if (!reintento) throw FtpClient.BadLogin()
            olvidarSesion()
            return pedir(rel, offset, false)
        }
        if (r.isRedirect) { r.close(); throw IOException("El servidor desvía la dirección: revisa la ruta y si es https") }
        return r
    }

    private fun json(rel: String): JSONObject = pedir(rel).use { r ->
        if (r.code != 200) throw IOException(if (r.code == 404) "No existe en el servidor" else "El servidor contestó ${r.code}")
        try { JSONObject(r.body?.string() ?: "") } catch (e: JSONException) { throw IOException("Respuesta inesperada del servidor") }
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** Lo que hay dentro de [padre] (null = las bibliotecas). Deja anotada cada ruta para abrirla después sin recorrer todo. */
    private fun hijos(padre: JellyfinLogica.Ref?, rutaPadre: String): List<Hijo> {
        val uid = sesionOk().userId
        val continuar = padre?.tipo == "continuar"   // [14c] la carpeta «Continuar viendo»
        val j = if (padre == null) json("/Users/$uid/Views")
        else if (continuar) json("/Users/$uid/Items/Resume?Limit=40&MediaTypes=Video&Fields=MediaSources")
        else json("/Users/$uid/Items?ParentId=${enc(padre.id)}&SortBy=${JellyfinLogica.orden(padre.tipo)}&SortOrder=Ascending&Fields=MediaSources&Limit=1500")
        val arr = j.optJSONArray("Items") ?: return emptyList()
        val crudos = ArrayList<Hijo>()
        if (padre == null && hayParaContinuar(uid)) crudos.add(Hijo(MediosExtra.CONTINUAR, true, 0L, JellyfinLogica.Ref("", "", 0L, false, "continuar")))   // [14c]
        for (k in 0 until arr.length()) {
            val o = arr.optJSONObject(k) ?: continue
            val id = o.optString("Id")
            val tipo = o.optString("Type")
            if (id.isEmpty() || o.optString("CollectionType") == "livetv") continue
            val dir = JellyfinLogica.esCarpeta(tipo, o.optBoolean("IsFolder", false))
            if (!dir && !JellyfinLogica.esReproducible(tipo)) continue
            val ms = o.optJSONArray("MediaSources")?.optJSONObject(0)
            val audio = tipo == "Audio"
            val nom0 = JellyfinLogica.nombre(tipo, o.optString("Name"),
                if (o.has("IndexNumber")) o.optInt("IndexNumber") else null,
                if (o.has("ProductionYear")) o.optInt("ProductionYear") else null)
            val nom = if (continuar && tipo == "Episode") MediosExtra.conSerie(o.optString("SeriesName"), nom0) else nom0   // [14c] en «Continuar viendo» el episodio dice de qué serie es
            val nombre = if (dir) nom else nom + "." + JellyfinLogica.extDe(ms?.optString("Container"), audio)
            val peso = if (dir) 0L else (ms?.optLong("Size", 0L) ?: 0L)
            val fuente = ms?.optString("Id")?.ifEmpty { id } ?: id
            val ud = o.optJSONObject("UserData")   // [14c]
            val visto = !dir && (ud?.optBoolean("Played", false) ?: false)
            val avance = if (dir) 0L else MediosExtra.ticksAMs(ud?.optLong("PlaybackPositionTicks", 0L) ?: 0L)
            val conImagen = o.optJSONObject("ImageTags")?.has("Primary") == true
            crudos.add(Hijo(nombre, dir, peso, JellyfinLogica.Ref(id, fuente, peso, audio, tipo, visto, conImagen, avance)))
        }
        val nombres = JellyfinLogica.unicos(crudos.map { it.nombre })
        val out = ArrayList<Hijo>()
        for ((n, h) in crudos.withIndex()) {
            val nuevo = Hijo(nombres[n], h.dir, h.size, h.ref)
            JellyfinLogica.recordar(base + rutaPadre.trimEnd('/') + "/" + nuevo.nombre, h.ref)
            out.add(nuevo)
        }
        return out
    }

    /** [14c] ¿Hay algo a medias para la carpeta «Continuar viendo»? Si falla, simplemente no se muestra la carpeta. */
    private fun hayParaContinuar(uid: String): Boolean = try {
        (json("/Users/$uid/Items/Resume?Limit=1&MediaTypes=Video").optJSONArray("Items")?.length() ?: 0) > 0
    } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { false }

    /** El elemento de una ruta: primero de la memoria; si no está (app reiniciada), baja por las carpetas hasta encontrarlo. */
    private fun resolver(path: String): JellyfinLogica.Ref? {
        val segs = RutasRemotas.partir(path)
        if (segs.isEmpty()) return null
        JellyfinLogica.buscar(base + "/" + segs.joinToString("/"))?.let { return it }
        var actual: JellyfinLogica.Ref? = null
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
            val uid = sesionOk().userId
            val o = json("/Users/$uid/Items/${enc(ref.id)}")
            o.optJSONArray("MediaSources")?.optJSONObject(0)?.optLong("Size", -1L) ?: -1L
        } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { -1L }
    }

    private fun abrirFlujo(path: String, offset: Long): Response {
        val ref = resolver(path) ?: throw IOException("No existe en el servidor")
        if (ref.tipo == "Series" || ref.tipo == "Season" || ref.tipo == "Folder" || ref.tipo == "continuar") throw IOException("Eso es una carpeta, no un archivo")
        return pedir(JellyfinLogica.rutaFlujo(enc(ref.id), enc(ref.fuente), ref.audio), offset)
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

    /** [14c] La portada del elemento (pequeña); null si no tiene o no se pudo bajar. */
    override fun portada(path: String): ByteArray? {
        val ref = try { resolver(path) } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { null } ?: return null
        if (!ref.tieneImagen) return null
        return try {
            pedir("/Items/${enc(ref.id)}/Images/Primary?maxWidth=240&quality=80").use { r ->
                val b = r.body
                if (r.code != 200 || b == null || b.contentLength() > 3_000_000L) null else b.bytes()
            }
        } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { null }
    }

    /** [14c] Marca un archivo como visto o no visto en el servidor (de tu cuenta). */
    override fun marcarVisto(path: String, visto: Boolean) {
        val ref = resolver(path) ?: throw IOException("No existe en el servidor")
        if (JellyfinLogica.esCarpeta(ref.tipo, false) || ref.tipo == "continuar") throw IOException("Solo se marca un archivo, no una carpeta")
        marcar("/Users/${sesionOk().userId}/PlayedItems/${enc(ref.id)}", visto, true)
        val k = base + "/" + RutasRemotas.partir(path).joinToString("/")
        JellyfinLogica.recordar(k, JellyfinLogica.Ref(ref.id, ref.fuente, ref.size, ref.audio, ref.tipo, visto, ref.tieneImagen, if (visto) 0L else ref.avanceMs))
    }

    private fun marcar(rel: String, poner: Boolean, reintento: Boolean) {
        val s = sesionOk()
        val b = Request.Builder().url(base + rel)
            .header("X-Emby-Token", s.token)
            .header("X-Emby-Authorization", JellyfinLogica.cabecera(s.token))
            .header("Authorization", JellyfinLogica.cabecera(s.token))
        if (poner) b.post("".toRequestBody(null)) else b.delete()
        val code = http.newCall(b.build()).execute().use { it.code }
        if (code == 401) {
            if (!reintento) throw FtpClient.BadLogin()
            olvidarSesion()
            marcar(rel, poner, false)
            return
        }
        if (code !in 200..299) throw IOException(if (code == 404) "No existe en el servidor" else "El servidor contestó $code")
    }

    override fun upload(path: String, source: InputStream, progress: (Long) -> Unit) {
        throw IOException("Un servidor Jellyfin o Emby es solo para ver y bajar")
    }

    override fun close() { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
}
