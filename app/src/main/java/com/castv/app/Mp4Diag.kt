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
            val moov = top.firstOrNull { it.type == "moov" }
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

    private fun describe(b: ByteArray, tr: Bx): String? {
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
            var extra = ""
            val avc = find(b, en.cs + 78, en.ce, "avcC")
            if (avc != null) extra = " perfil " + u8(b, avc.cs + 1) + " nivel " + level(u8(b, avc.cs + 3))
            val hvc = find(b, en.cs + 78, en.ce, "hvcC")
            if (hvc != null) extra = " perfil " + (u8(b, hvc.cs + 1) and 0x1f) + " nivel " + level(u8(b, hvc.cs + 12) / 3)
            val secs = if (ts > 0L) dur / ts else 0L
            return "video " + en.type + " " + w + "x" + h + extra + " duración " + secs + " s"
        }
        if (handler == "soun") {
            return "audio " + en.type + " " + u16(b, en.cs + 16) + " canales " + (u32(b, en.cs + 24) shr 16) + " Hz"
        }
        return null
    }
}
