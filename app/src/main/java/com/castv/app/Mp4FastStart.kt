package com.castv.app

import java.io.InputStream

/** [NAV-TV-3h] Entrega un MP4 cuyo índice (moov) va al final como si lo llevara al principio, sin descargarlo ni recodificarlo.
 *  El archivo «virtual» mide lo mismo que el original: lo que va antes del mdat, el moov con las posiciones de los trozos
 *  (stco y co64) corridas, el mdat y lo que sobre. Sin red ni Android. */
internal object Mp4FastStart {

    /** Un índice pequeño no da problemas (con 17 KB la TV reproduce): solo se mueve a partir de este tamaño. */
    const val MIN_MOOV = 256 * 1024
    private const val MAX_MOOV = 12 * 1024 * 1024

    /** Un tramo seguido: sale del índice en memoria (fromMoov) o del archivo original, desde [offset]. */
    class Part(val fromMoov: Boolean, val offset: Long, val length: Long)

    class Plan(val fileLen: Long, val moovAt: Long, val mdatAt: Long, val moov: ByteArray) {
        /** Tramos que forman los bytes [from]..[to] (ambos incluidos) del archivo virtual. */
        fun parts(from: Long, to: Long): List<Part> {
            val m = moov.size.toLong()
            val out = ArrayList<Part>(4)
            var v = 0L
            fun add(fromMoov: Boolean, start: Long, len: Long) {
                val a = maxOf(from, v)
                val b = minOf(to, v + len - 1)
                if (a <= b) out.add(Part(fromMoov, start + (a - v), b - a + 1))
                v += len
            }
            add(false, 0L, mdatAt)                              // ftyp, free…
            add(true, 0L, m)                                    // el índice
            add(false, mdatAt, moovAt - mdatAt)                 // los datos
            add(false, moovAt + m, fileLen - moovAt - m)        // lo que hubiera detrás del índice
            return out
        }
    }

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
            ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)

    private fun put32(b: ByteArray, o: Int, v: Long) {
        b[o] = (v ushr 24).toByte()
        b[o + 1] = (v ushr 16).toByte()
        b[o + 2] = (v ushr 8).toByte()
        b[o + 3] = v.toByte()
    }

    private fun type(b: ByteArray, o: Int): String = String(b, o + 4, 4, Charsets.ISO_8859_1)

    /** Byte donde empieza el mdat, mirando solo el inicio del archivo; -1 si no hay mdat o el moov ya va delante. */
    fun mdatStart(head: ByteArray, n: Int): Long {
        var p = 0L
        while (p + 8 <= n) {
            val i = p.toInt()
            val t = type(head, i)
            if (t == "mdat") return p
            if (t == "moov" || t == "moof") return -1L
            var size = u32(head, i)
            if (size == 1L) {
                if (p + 16 > n) return -1L
                size = (u32(head, i + 8) shl 32) or u32(head, i + 12)
            }
            if (size < 8L) return -1L
            p += size
        }
        return -1L
    }

    /** [tail] son los bytes del original desde [moovAt] (justo detrás del mdat) hasta el final. Null si no se puede mover. */
    fun plan(fileLen: Long, mdatAt: Long, moovAt: Long, tail: ByteArray, minMoov: Int = MIN_MOOV): Plan? {
        if (mdatAt <= 0L || moovAt <= mdatAt || tail.size < 16 || type(tail, 0) != "moov") return null
        val size = u32(tail, 0)
        if (size < minMoov || size > MAX_MOOV || size > tail.size || moovAt + size > fileLen) return null
        val moov = tail.copyOf(size.toInt())
        return if (shift(moov, 8, moov.size, mdatAt, moovAt, size)) Plan(fileLen, moovAt, mdatAt, moov) else null
    }

    /** Suma [delta] a cada posición que caiga entre [lo] y [hi]. False si el índice no se entiende o no cabe en 32 bits. */
    private fun shift(b: ByteArray, start: Int, end: Int, lo: Long, hi: Long, delta: Long): Boolean {
        var p = start
        while (p + 8 <= end) {
            val size = u32(b, p)
            if (size < 8L || p + size > end) return false
            val next = p + size.toInt()
            when (type(b, p)) {
                "trak", "mdia", "minf", "stbl" -> if (!shift(b, p + 8, next, lo, hi, delta)) return false
                "cmov" -> return false
                "stco" -> {
                    if (size < 16L) return false
                    val count = u32(b, p + 12)
                    if (16L + count * 4 > size) return false
                    for (i in 0 until count.toInt()) {
                        val o = p + 16 + i * 4
                        val v = u32(b, o)
                        if (v >= lo && v < hi) {
                            if (v + delta > 0xffffffffL) return false
                            put32(b, o, v + delta)
                        }
                    }
                }
                "co64" -> {
                    if (size < 16L) return false
                    val count = u32(b, p + 12)
                    if (16L + count * 8 > size) return false
                    for (i in 0 until count.toInt()) {
                        val o = p + 16 + i * 8
                        val v = (u32(b, o) shl 32) or u32(b, o + 4)
                        if (v >= lo && v < hi) {
                            put32(b, o, (v + delta) ushr 32)
                            put32(b, o + 4, (v + delta) and 0xffffffffL)
                        }
                    }
                }
            }
            p = next
        }
        return true
    }

    /** Lee los tramos uno tras otro. [open] abre el original desde un byte hasta otro (incluidos). */
    class Stream(
        private val moov: ByteArray,
        private val parts: List<Part>,
        private val open: (Long, Long) -> InputStream
    ) : InputStream() {
        private var idx = 0
        private var left = 0L
        private var pos = 0
        private var src: InputStream? = null

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == 1) one[0].toInt() and 0xff else -1
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len <= 0) return 0
            if (left == 0L) {
                closeSrc()
                if (idx >= parts.size) return -1
                val p = parts[idx++]
                left = p.length
                if (p.fromMoov) pos = p.offset.toInt()
                else src = open(p.offset, p.offset + p.length - 1)
            }
            val want = minOf(len.toLong(), left).toInt()
            val s = src
            val n = if (s == null) {
                System.arraycopy(moov, pos, b, off, want)
                pos += want
                want
            } else {
                s.read(b, off, want)
            }
            if (n < 0) return -1          // el origen se quedó corto
            left -= n
            return n
        }

        private fun closeSrc() {
            try { src?.close() } catch (_: Exception) {}
            src = null
        }

        override fun close() {
            closeSrc()
            idx = parts.size
            left = 0L
        }
    }
}
