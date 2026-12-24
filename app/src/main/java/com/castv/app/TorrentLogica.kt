package com.castv.app

/** [MAGNET-53] Cuentas sin Android ni librería, para poder probarlas. */
object TorrentLogica {
    private val MIMES = mapOf(
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska",
        "webm" to "video/webm", "avi" to "video/x-msvideo", "mov" to "video/quicktime", "ts" to "video/mp2t"
    )

    /** El primer enlace magnet de BitTorrent que haya en [texto], o null. */
    fun magnet(texto: String): String? =
        Regex("magnet:\\?\\S+").findAll(texto).map { it.value }
            .firstOrNull { it.contains("xt=urn:btih:", true) || it.contains("xt=urn:btmh:", true) }

    fun ext(nombre: String): String = nombre.substringAfterLast('.', "").lowercase()

    fun mime(nombre: String): String? = MIMES[ext(nombre)]

    /** Pieza que contiene el byte [pos] de un archivo que empieza en [inicio] dentro del torrent. */
    fun pieza(inicio: Long, pos: Long, largoPieza: Int): Int = ((inicio + pos) / largoPieza).toInt()

    /** Bytes que se pueden leer desde [pos] sin salir de su pieza. */
    fun hastaFinDePieza(inicio: Long, pos: Long, largoPieza: Int): Int = (largoPieza - (inicio + pos) % largoPieza).toInt()

    /** Rango pedido (cabecera Range) sobre un archivo de [total] bytes; null si no se puede cumplir. */
    fun rango(cabecera: String?, total: Long): Pair<Long, Long>? {
        val m = cabecera?.let { Regex("bytes=(\\d*)-(\\d*)").find(it.trim()) }
        val a = m?.groupValues?.get(1)?.toLongOrNull()
        val b = m?.groupValues?.get(2)?.toLongOrNull()
        val desde = a ?: if (b != null) maxOf(0L, total - b) else 0L
        val hasta = if (a != null && b != null) minOf(b, total - 1) else total - 1
        return if (desde > hasta) null else desde to hasta
    }
}
