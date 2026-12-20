package com.castv.app

/**
 * [PLEX-1] Lógica pura de Plex (sin Android, para probarla): cómo se guarda el tipo de equipo, cómo se arma la dirección,
 * cómo se nombran los elementos de la biblioteca y la memoria que liga cada ruta con el elemento del servidor.
 *
 * El tipo de un equipo Plex es un texto «px|s|/ruta» (s = https, p = http; ruta = la del proxy si hay una). Así viaja tal cual
 * por Mis equipos, el respaldo y «Ver en la TV», que solo lo pasan sin mirarlo. La clave del equipo es el TOKEN de Plex.
 * La biblioteca se ve como carpetas: Biblioteca › Serie › Temporada › Episodio.ext (las rutas son nombres, no identificadores).
 */
object PlexLogica {

    /**
     * [clave] = identificador del elemento (o de la biblioteca), [parte] = ruta del archivo en el servidor (vacía en las carpetas),
     * [size] en bytes (0 = no se sabe), [tipo] del servidor («section», «show», «season», «movie», «episode»…).
     */
    class Ref(
        val clave: String, val parte: String, val size: Long, val audio: Boolean, val tipo: String,
        /** [14c] Lo que el servidor sabe de ti: visto, la ruta de su portada («» = no tiene) y por dónde ibas (ms). */
        val visto: Boolean = false, val imagen: String = "", val avanceMs: Long = 0L
    )

    private const val PREFIJO = "px|"

    fun esPx(tipo: String): Boolean = tipo.startsWith(PREFIJO)

    fun tipo(https: Boolean, ruta: String): String =
        PREFIJO + (if (https) "s" else "p") + "|" + WebDavLogica.rutaBase(ruta)

    fun https(tipo: String): Boolean = tipo.split('|').getOrNull(1) == "s"

    fun ruta(tipo: String): String = tipo.split('|', limit = 3).getOrNull(2) ?: ""

    /** «http://host:puerto/ruta», sin «/» al final. */
    fun baseUrl(host: String, puerto: Int, tipo: String): String =
        (if (https(tipo)) "https://" else "http://") + host + ":" + puerto + ruta(tipo)

    fun nombre(tipo: String, titulo: String, indice: Int?, anio: Int?): String {
        val n = JellyfinLogica.limpio(titulo)
        return when (tipo) {
            "episode", "track" -> if (indice != null && indice > 0) String.format(java.util.Locale.ROOT, "%02d · %s", indice, n) else n
            "movie" -> if (anio != null && anio > 0) "$n ($anio)" else n
            else -> n
        }
    }

    private val CARPETAS = setOf("section", "show", "season", "artist", "album")
    private val REPRODUCIBLES = setOf("movie", "episode", "clip", "track")

    fun esCarpeta(tipo: String): Boolean = tipo in CARPETAS

    fun esReproducible(tipo: String): Boolean = tipo in REPRODUCIBLES

    // La ruta → elemento se recuerda mientras la app vive: la TV pide el archivo por partes y cada pedido abre una conexión nueva.
    private val cache = object : java.util.LinkedHashMap<String, Ref>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Ref>?): Boolean = size > 6000
    }

    @Synchronized fun recordar(clave: String, r: Ref) { cache[clave] = r }

    @Synchronized fun buscar(clave: String): Ref? = cache[clave]

    @Synchronized fun vaciar() { cache.clear() }
}
