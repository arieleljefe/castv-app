package com.castv.app

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * [WEBDAV-1] Cliente WebDAV (Nextcloud, ownCloud y otros) para «Mis equipos». Lo mismo que FTP y SMB, por [RemoteFs]:
 * explorar, bajar, subir, crear carpetas y leer por partes (para ver en la TV). Todo se llama desde un hilo de fondo.
 * El certificado del servidor se comprueba siempre: con uno propio sin firmar falla y lo dice (no se salta la comprobación).
 * Usuario o clave incorrectos se lanzan como [FtpClient.BadLogin]. En Nextcloud con verificación en dos pasos hay que usar
 * una «contraseña de aplicación».
 */
class WebDavClient(private val base: String) : RemoteFs {

    private var auth: String? = null
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)   // un desvío podría mandar la clave a otro sitio
        .build()

    /** No abre la red todavía: usuario y clave se comprueban en la primera orden. */
    fun connect(user: String, pass: String) {
        auth = Credentials.basic(user, pass, Charsets.UTF_8)
    }

    private fun pedido(path: String, metodo: String, cuerpo: RequestBody?, vararg cab: Pair<String, String>): Request {
        val b = Request.Builder().url(WebDavLogica.url(base, path)).method(metodo, cuerpo)
        auth?.let { b.header("Authorization", it) }
        for ((k, v) in cab) b.header(k, v)
        return b.build()
    }

    private fun revisar(r: Response, vararg bien: Int) {
        if (r.code == 401) { r.close(); throw FtpClient.BadLogin() }
        if (r.isRedirect) { r.close(); throw IOException("El servidor desvía la dirección: revisa la ruta y si es https") }
        if (r.code !in bien) {
            val c = r.code
            r.close()
            throw IOException(if (c == 404) "No existe en el servidor" else "El servidor contestó $c")
        }
    }

    private fun xml(path: String, profundidad: Int): String {
        val cuerpo = WebDavLogica.CUERPO_PROPFIND.toRequestBody("application/xml; charset=utf-8".toMediaType())
        http.newCall(pedido(path, "PROPFIND", cuerpo, "Depth" to profundidad.toString())).execute().use { r ->
            revisar(r, 207)
            return r.body?.string() ?: ""
        }
    }

    override fun list(path: String): List<FtpClient.Entry> {
        val filas = WebDavLogica.leerListado(xml(path, 1), rutaBaseDe(), path)
        return filas.map { FtpClient.Entry(it.nombre, it.carpeta, it.peso) }
    }

    private fun rutaBaseDe(): String = try { java.net.URI(base).path ?: "" } catch (e: Exception) { "" }

    override fun exists(path: String): Boolean {
        http.newCall(pedido(path, "PROPFIND", WebDavLogica.CUERPO_PROPFIND.toRequestBody("application/xml".toMediaType()), "Depth" to "0")).execute().use { r ->
            if (r.code == 404) return false
            revisar(r, 207)
            return true
        }
    }

    override fun size(path: String): Long = try { WebDavLogica.leerPeso(xml(path, 0)) } catch (e: FtpClient.BadLogin) { throw e } catch (e: Exception) { -1L }

    override fun download(path: String, out: OutputStream, progress: (Long) -> Unit) {
        http.newCall(pedido(path, "GET", null)).execute().use { r ->
            revisar(r, 200)
            val ent = r.body?.byteStream() ?: throw IOException("Respuesta vacía")
            copiar(ent, out, progress)
        }
    }

    /** Lee desde [offset]; si el servidor no admite rangos y manda todo, se salta lo que sobra. Cerrar lo devuelto cierra la conexión. */
    override fun open(path: String, offset: Long): InputStream {
        val cab = if (offset > 0) arrayOf("Range" to "bytes=$offset-") else emptyArray()
        val r = http.newCall(pedido(path, "GET", null, *cab)).execute()
        try {
            revisar(r, 200, 206)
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

    /** PUT. Lo que cabe en 8 MB va con su largo; lo más grande va por partes (chunked). */
    override fun upload(path: String, source: InputStream, progress: (Long) -> Unit) {
        val tope = 8 * 1024 * 1024
        val inicio = java.io.ByteArrayOutputStream()
        val buf = ByteArray(65536)
        var fin = false
        while (inicio.size() < tope) {
            val n = source.read(buf, 0, minOf(buf.size, tope - inicio.size()))
            if (n < 0) { fin = true; break }
            inicio.write(buf, 0, n)
        }
        val cabeza = inicio.toByteArray()
        val tipo = "application/octet-stream".toMediaType()
        val cuerpo: RequestBody = if (fin) {
            cabeza.toRequestBody(tipo)
        } else object : RequestBody() {
            override fun contentType() = tipo
            override fun writeTo(sink: BufferedSink) {
                sink.write(cabeza)
                var total = cabeza.size.toLong()
                progress(total)
                while (true) {
                    val n = source.read(buf)
                    if (n < 0) break
                    sink.write(buf, 0, n)
                    total += n
                    progress(total)
                }
            }
        }
        http.newCall(pedido(path, "PUT", cuerpo)).execute().use { r -> revisar(r, 200, 201, 204) }
        if (fin) progress(cabeza.size.toLong())
    }

    /** MKCOL; si ya existe (405) no falla. Las rutas son siempre completas. */
    override fun mkdir(path: String) {
        http.newCall(pedido(path.trimEnd('/') + "/", "MKCOL", null)).execute().use { r ->
            if (r.code == 405) return
            revisar(r, 201)
        }
    }

    private fun copiar(de: InputStream, a: OutputStream, progress: (Long) -> Unit) {
        val buf = ByteArray(65536)
        var total = 0L
        while (true) {
            val n = de.read(buf)
            if (n < 0) break
            a.write(buf, 0, n)
            total += n
            progress(total)
        }
    }

    override fun close() { http.dispatcher.executorService.shutdown(); http.connectionPool.evictAll() }
}
