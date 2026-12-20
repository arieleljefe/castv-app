package com.castv.app

import java.security.MessageDigest

/**
 * [JELLYFIN-1] Lógica pura de Jellyfin y Emby (sin Android, para probarla): cómo se guarda el tipo de equipo, cómo se arma
 * la dirección, cómo se nombran los elementos de la biblioteca y la memoria que liga cada ruta con el elemento del servidor.
 *
 * El tipo de un equipo Jellyfin o Emby es un texto «jf|s|j|/ruta» (s = https, p = http; j = Jellyfin, e = Emby; ruta = la del
 * proxy si hay una). Así viaja tal cual por Mis equipos, el respaldo y «Ver en la TV», que solo lo pasan sin mirarlo.
 * La biblioteca se ve como carpetas: Biblioteca › Serie › Temporada › Episodio.ext (las rutas son nombres, no identificadores).
 */
object JellyfinLogica {

    /** [id] del elemento, [fuente] = el archivo que se pide (MediaSourceId), [size] en bytes (0 = no se sabe), [tipo] del servidor. */
    class Ref(
        val id: String, val fuente: String, val size: Long, val audio: Boolean, val tipo: String,
        /** [14c] Lo que el servidor sabe de ti: visto, si tiene portada y por dónde ibas (ms). */
        val visto: Boolean = false, val tieneImagen: Boolean = false, val avanceMs: Long = 0L
    )

    private const val PREFIJO = "jf|"

    fun esJf(tipo: String): Boolean = tipo.startsWith(PREFIJO)

    fun tipo(https: Boolean, emby: Boolean, ruta: String): String =
        PREFIJO + (if (https) "s" else "p") + "|" + (if (emby) "e" else "j") + "|" + WebDavLogica.rutaBase(ruta)

    fun https(tipo: String): Boolean = tipo.split('|').getOrNull(1) == "s"

    fun esEmby(tipo: String): Boolean = tipo.split('|').getOrNull(2) == "e"

    fun ruta(tipo: String): String = tipo.split('|', limit = 4).getOrNull(3) ?: ""

    /** «http://host:puerto/ruta»; Emby cuelga su API de «/emby». Sin «/» al final. */
    fun baseUrl(host: String, puerto: Int, tipo: String): String =
        (if (https(tipo)) "https://" else "http://") + host + ":" + puerto + ruta(tipo) + (if (esEmby(tipo)) "/emby" else "")

    /** Cabecera que piden Jellyfin y Emby para saber quién llama (con [token] cuando ya hay sesión). */
    fun cabecera(token: String?): String =
        "MediaBrowser Client=\"CASTV\", Device=\"Android\", DeviceId=\"castv-android\", Version=\"1.0\"" +
            (if (token != null) ", Token=\"$token\"" else "")

    /** Sin «/» ni «\»: en una ruta separarían carpetas. */
    fun limpio(n: String): String = n.replace('/', '-').replace('\\', '-').trim().ifEmpty { "Sin nombre" }

    fun nombre(tipo: String, nombre: String, indice: Int?, anio: Int?): String {
        val n = limpio(nombre)
        return when (tipo) {
            "Episode" -> if (indice != null && indice > 0) String.format(java.util.Locale.ROOT, "%02d · %s", indice, n) else n
            "Movie" -> if (anio != null && anio > 0) "$n ($anio)" else n
            else -> n
        }
    }

    /** Extensión para el nombre del archivo, según el contenedor que dice el servidor («mkv,webm» → mkv). */
    fun extDe(contenedor: String?, audio: Boolean): String {
        val c = (contenedor ?: "").split(',').firstOrNull()?.trim()?.lowercase() ?: ""
        return when (c) {
            "matroska" -> "mkv"
            "mpegts", "m2ts" -> "ts"
            "mp4", "m4v", "mkv", "ts", "avi", "mov", "webm", "3gp", "mp3", "m4a", "aac", "wav", "flac", "ogg" -> c
            else -> if (audio) "mp3" else "mkv"
        }
    }

    /** Dos elementos con el mismo nombre en una carpeta: el segundo pasa a «nombre (2)» (antes de la extensión). */
    fun unicos(nombres: List<String>): List<String> {
        val vistos = HashMap<String, Int>()
        return nombres.map { n ->
            val k = n.lowercase()
            val c = (vistos[k] ?: 0) + 1
            vistos[k] = c
            if (c == 1) n else {
                val p = n.lastIndexOf('.')
                if (p > 0 && n.length - p <= 6) n.substring(0, p) + " ($c)" + n.substring(p) else "$n ($c)"
            }
        }
    }

    private val CARPETAS = setOf("Series", "Season", "Folder", "CollectionFolder", "BoxSet", "UserView", "MusicAlbum", "MusicArtist", "Playlist")
    private val REPRODUCIBLES = setOf("Movie", "Episode", "Video", "MusicVideo", "Audio", "Trailer")

    fun esCarpeta(tipo: String, esFolder: Boolean): Boolean = tipo in CARPETAS || esFolder

    fun esReproducible(tipo: String): Boolean = tipo in REPRODUCIBLES

    /** Orden con el que se pide el contenido de una carpeta: las series y temporadas por número, lo demás por nombre. */
    fun orden(tipoPadre: String): String = if (tipoPadre == "Series" || tipoPadre == "Season") "IndexNumber,SortName" else "SortName"

    /** Ruta (con «?») para leer el archivo original, sin transcodificar. */
    fun rutaFlujo(id: String, fuente: String, audio: Boolean): String =
        (if (audio) "/Audio/" else "/Videos/") + id + "/stream?static=true&MediaSourceId=" + fuente

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    // La ruta → elemento se recuerda mientras la app vive: la TV pide el archivo por partes y cada pedido abre una conexión nueva.
    private val cache = object : java.util.LinkedHashMap<String, Ref>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Ref>?): Boolean = size > 6000
    }

    @Synchronized fun recordar(clave: String, r: Ref) { cache[clave] = r }

    @Synchronized fun buscar(clave: String): Ref? = cache[clave]

    @Synchronized fun vaciar() { cache.clear() }
}
