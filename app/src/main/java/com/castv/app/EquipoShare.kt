package com.castv.app

import java.io.FilterInputStream
import java.io.InputStream
import java.security.SecureRandom

/**
 * [FTP-6] Archivos de «Mis equipos» que la TV puede ver sin copiarlos: el servidor del teléfono los lee del otro equipo
 * mientras la TV los pide (/equipo/<clave>.<ext>). El registro vive solo en memoria y la clave del equipo no va en el enlace.
 */
object EquipoShare {

    private const val MAX = 20
    private const val VIDA = 12 * 60 * 60 * 1000L

    /** [sellada] es la clave tal como la guarda [CamVault], cifrada. */
    class Origen(val tipo: String, val host: String, val port: Int, val user: String, val sellada: String) {
        fun conectar(): RemoteFs {
            if (PlexLogica.esPx(tipo)) {   // [PLEX-1]
                val p = PlexClient(PlexLogica.baseUrl(host, port, tipo))
                p.connect(user, CamVault.open(sellada))
                return p
            }
            if (JellyfinLogica.esJf(tipo)) {   // [JELLYFIN-1]
                val j = JellyfinClient(JellyfinLogica.baseUrl(host, port, tipo))
                j.connect(user, CamVault.open(sellada))
                return j
            }
            if (WebDavLogica.esDav(tipo)) {   // [WEBDAV-1]
                val w = WebDavClient(WebDavLogica.baseUrl(host, port, tipo))
                w.connect(user, CamVault.open(sellada))
                return w
            }
            if (tipo == "smb") {
                val s = SmbClient(host)
                s.connect(user, CamVault.open(sellada))
                return s
            }
            val c = FtpClient(host, port)
            try {
                c.connect(user, CamVault.open(sellada))
            } catch (e: Exception) {
                c.close()
                throw e
            }
            return c
        }
    }

    class Item(val origen: Origen, val ruta: String, val size: Long, val mime: String) {
        @Volatile var usado = System.currentTimeMillis()

        /** Conexión nueva por cada pedido; al cerrar lo que se devuelve se cierra también la conexión. */
        fun abrir(offset: Long): InputStream {
            val c = origen.conectar()
            try {
                return object : FilterInputStream(c.open(ruta, offset)) {
                    override fun close() {
                        try { super.close() } finally { c.close() }
                    }
                }
            } catch (e: Exception) {
                c.close()
                throw e
            }
        }
    }

    private val items = LinkedHashMap<String, Item>()

    private val VIDEOS = setOf("mp4", "m4v", "mkv", "ts", "avi", "mov", "webm", "3gp")
    private val AUDIOS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg")

    internal fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()
    fun esMedio(name: String): Boolean = ext(name) in VIDEOS || ext(name) in AUDIOS
    fun esAudio(name: String): Boolean = ext(name) in AUDIOS
    fun mime(name: String): String = if (ext(name) == "ts") "video/mp2t" else MediaScanner.mimeFor(name, esAudio(name))

    /** Registra el archivo y devuelve la parte final del enlace («<clave>.<ext>»). */
    @Synchronized
    fun registrar(item: Item, name: String): String {
        val ahora = System.currentTimeMillis()
        items.entries.removeAll { ahora - it.value.usado > VIDA }
        while (items.size >= MAX) items.remove(items.keys.first())
        val b = ByteArray(16)
        SecureRandom().nextBytes(b)
        val clave = b.joinToString("") { "%02x".format(it) }
        items[clave] = item
        return clave + "." + ext(name)
    }

    @Synchronized
    fun buscar(clave: String): Item? {
        val i = items[clave] ?: return null
        val ahora = System.currentTimeMillis()
        if (ahora - i.usado > VIDA) {
            items.remove(clave)
            return null
        }
        i.usado = ahora
        return i
    }

    /** Cabecera Range → (inicio, fin) incluidos. Sin cabecera o ilegible: todo el archivo y parcial = false. null = fuera del archivo (416). */
    internal fun rango(header: String?, total: Long): Triple<Long, Long, Boolean>? {
        val todo = Triple(0L, total - 1, false)
        if (header == null || !header.startsWith("bytes=")) return todo
        val spec = header.removePrefix("bytes=").substringBefore(",").trim()
        val s = spec.substringBefore("-")
        val e = spec.substringAfter("-", "")
        val start: Long
        var end = total - 1
        if (s.isEmpty()) {
            val n = e.toLongOrNull() ?: return todo
            start = maxOf(0L, total - n)
        } else {
            start = s.toLongOrNull() ?: return todo
            if (e.isNotEmpty()) end = minOf(e.toLongOrNull() ?: return todo, total - 1)
        }
        return if (start >= total || start > end) null else Triple(start, end, true)
    }
}
