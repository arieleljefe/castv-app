package com.castv.app

/** [NAV-TV-3c] Diagnóstico: lee los primeros o los últimos bytes de un MP4 que el relay le entrega al TV y devuelve una
 *  línea para el /log con las cajas de primer nivel, la marca del archivo y, si el índice (moov) está completo, el códec
 *  de video (avc1, hvc1…), su perfil, nivel y tamaño, y el del audio. Solo sirve para saber por qué un TV no reproduce
 *  un video; no cambia nada de lo que se envía. Sin red ni Android. */
internal object Mp4Diag {

    private class Bx(val type: String, val cs: Int, val ce: Int, val size: Long, val complete: Boolean)

    private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xff
    private fun u16(b: ByteArray, o: Int): Int = (u8(b, o) shl 8) or u8(b, o + 1)
    private fun u32(b: ByteArray, o: Int): Long =
        (u8(b, o).toLong() shl 24) or (u8(b, o + 1).toLong() shl 16) or (u8(b, o + 2).toLong() shl 8) or u8(b, o + 3).toLong()
    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    /** Cajas de [start, end). Una caja que no cabe entera se anota como incompleta y se corta la lista. */
    private fun kids(b: ByteArray, start: Int, end: Int): List<Bx> {
        val out = ArrayList<Bx>()
        var p = start
        while (p + 8 <= end) {
            var size = u32(b, p)
            var hdr = 8
            if (size == 1L) {
                if (p + 16 > end) break
                size = u64(b, p + 8)
                hdr = 16
            } else if (size == 0L) {
                size = (end - p).toLong()
            }
            if (size < hdr) break
            val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
            val complete = p + size <= end
            out.add(Bx(type, p + hdr, if (complete) (p + size).toInt() else end, size, complete))
            if (!complete) break
            p += size.toInt()
        }
        return out
    }

    private fun find(b: ByteArray, start: Int, end: Int, type: String): Bx? {
        for (x in kids(b, start, end)) if (x.type == type) return x
        return null
    }

    /** [NAV-TV-3e] Si la parte que llega empieza en medio del archivo (p. ej. la TV pide el final desde unos KB antes del
     *  índice), las cajas no cuadran desde el byte 0: se busca la marca moov cuyo primer hijo sea mvhd y se lee desde ahí. */
    private fun scanMoov(b: ByteArray, n: Int): Bx? {
        var i = 4
        while (i + 12 <= n) {
            if (u8(b, i) == 0x6d && u8(b, i + 1) == 0x6f && u8(b, i + 2) == 0x6f && u8(b, i + 3) == 0x76 &&
                u8(b, i + 8) == 0x6d && u8(b, i + 9) == 0x76 && u8(b, i + 10) == 0x68 && u8(b, i + 11) == 0x64) {
                val p = i - 4
                val size = u32(b, p)
                if (size >= 16L) {
                    val complete = p + size <= n
                    return Bx("moov", p + 8, if (complete) (p + size).toInt() else n, size, complete)
                }
            }
            i++
        }
        return null
    }

    /** [NAV-TV-3f] Si el inicio del archivo trae un mdat que no cabe entero (el índice moov va al final), devuelve el byte
     *  donde empieza la caja que sigue al mdat (normalmente el moov); si no, -1. Sirve para leer el índice aparte. */
    fun moovOffset(b: ByteArray, n: Int): Long {
        var p = 0L
        while (p + 8 <= n) {
            val i = p.toInt()
            var size = u32(b, i)
            if (size == 1L) {
                if (p + 16 > n) return -1L
                size = u64(b, i + 8)
            } else if (size == 0L) {
                return -1L
            }
            if (size < 8L) return -1L
            val type = String(b, i + 4, 4, Charsets.ISO_8859_1)
            if (type == "moov") return -1L
            if (p + size > n) return if (type == "mdat") p + size else -1L
            p += size
        }
        return -1L
    }

    private fun level(v: Int): String = (v / 10).toString() + "." + (v % 10)

    /** [b] trae [n] bytes útiles. [where] dice de qué parte del archivo son (para el /log). */
    fun report(b: ByteArray, n: Int, where: String): String {
        try {
            val top = kids(b, 0, n)
            val sb = StringBuilder("MP4 ($where): ")
            if (top.isEmpty()) return sb.append("no se reconocen cajas MP4 (¿no es un MP4?)").toString()
            var i = 0
            for (x in top) {
                if (i >= 6) break
                if (i > 0) sb.append(' ')
                sb.append(x.type).append('(').append(x.size).append(')')
                i++
            }
            val ftyp = top.firstOrNull { it.type == "ftyp" }
            if (ftyp != null && ftyp.complete && ftyp.ce - ftyp.cs >= 4) {
                sb.append(" marca=").append(String(b, ftyp.cs, 4, Charsets.ISO_8859_1))
            }
            var moov = top.firstOrNull { it.type == "moov" }
            if (moov == null) {
                moov = scanMoov(b, n)   // [NAV-TV-3e]
                if (moov != null) sb.append(" · moov(").append(moov.size).append(") hallado por búsqueda")
            }
            if (moov == null) return sb.append(" · sin moov en esta parte").toString()
            if (!moov.complete) return sb.append(" · moov incompleto en esta parte").toString()
            for (tr in kids(b, moov.cs, moov.ce)) {
                if (tr.type != "trak") continue
                val d = describe(b, tr)
                if (d != null) sb.append(" | ").append(d)
            }
            return sb.toString()
        } catch (e: Exception) {
            return "MP4 ($where): no se pudo leer (${e.javaClass.simpleName})"
        }
    }

    /** [SEMAFORO-1] Lo que hay en una pista: video (códec, tamaño, perfil, nivel) o audio (códec, canales, frecuencia). */
    class Track(val video: Boolean, val codec: String, val w: Int, val h: Int, val profile: Int, val level: Int,
                val secs: Long, val channels: Int, val rate: Long, val fps: Int = 0)   // [ROKU-RECEPTOR-3] fps: fotogramas por segundo si se conocen (0 = no se sabe)

    /** [SEMAFORO-1] Pistas de una caja moov entera que empieza en el byte 0 de [b]; lista vacía si no se entiende. */
    fun tracks(b: ByteArray, n: Int): List<Track> {
        return try {
            val moov = kids(b, 0, n).firstOrNull { it.type == "moov" && it.complete } ?: return emptyList()
            kids(b, moov.cs, moov.ce).filter { it.type == "trak" }.mapNotNull { track(b, it) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun describe(b: ByteArray, tr: Bx): String? {
        val t = track(b, tr) ?: return null
        if (!t.video) return "audio " + t.codec + " " + t.channels + " canales " + t.rate + " Hz"
        val extra = if (t.profile >= 0) " perfil " + t.profile + " nivel " + level(t.level) else ""
        return "video " + t.codec + " " + t.w + "x" + t.h + extra + " duración " + t.secs + " s"
    }

    private fun track(b: ByteArray, tr: Bx): Track? {
        val mdia = find(b, tr.cs, tr.ce, "mdia") ?: return null
        val hdlr = find(b, mdia.cs, mdia.ce, "hdlr") ?: return null
        val mdhd = find(b, mdia.cs, mdia.ce, "mdhd") ?: return null
        val minf = find(b, mdia.cs, mdia.ce, "minf") ?: return null
        val stbl = find(b, minf.cs, minf.ce, "stbl") ?: return null
        val stsd = find(b, stbl.cs, stbl.ce, "stsd") ?: return null
        val en = kids(b, stsd.cs + 8, stsd.ce).firstOrNull() ?: return null
        val handler = String(b, hdlr.cs + 8, 4, Charsets.ISO_8859_1)
        val v1 = u8(b, mdhd.cs) == 1
        val ts = u32(b, mdhd.cs + (if (v1) 20 else 12))
        val dur = if (v1) u64(b, mdhd.cs + 24) else u32(b, mdhd.cs + 16)
        if (handler == "vide") {
            val w = u16(b, en.cs + 24)
            val h = u16(b, en.cs + 26)
            var profile = -1
            var lvl = 0
            val avc = find(b, en.cs + 78, en.ce, "avcC")
            if (avc != null) { profile = u8(b, avc.cs + 1); lvl = u8(b, avc.cs + 3) }
            val hvc = find(b, en.cs + 78, en.ce, "hvcC")
            if (hvc != null) { profile = u8(b, hvc.cs + 1) and 0x1f; lvl = u8(b, hvc.cs + 12) / 3 }
            val secs = if (ts > 0L) dur / ts else 0L
            return Track(true, en.type, w, h, profile, lvl, secs, 0, 0L)
        }
        if (handler == "soun") {
            return Track(false, en.type, 0, 0, -1, 0, 0L, u16(b, en.cs + 16), u32(b, en.cs + 24) shr 16)
        }
        return null
    }
}
