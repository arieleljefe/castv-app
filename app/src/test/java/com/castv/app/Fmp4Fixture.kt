package com.castv.app

import java.io.ByteArrayOutputStream

/** [TESTS-3] Armador de archivos fMP4 mínimos (inicio y fragmento) para probar [Fmp4ToTs] sin red ni Android. */
internal object Fmp4Fixture {
    val SPS = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1E)
    val PPS = byteArrayOf(0x68, 0xCE.toByte(), 0x06, 0xE2.toByte())
    val IDR = byteArrayOf(0, 0, 0, 4, 0x65, 0x88.toByte(), 0x84.toByte(), 0x00)
    val P = byteArrayOf(0, 0, 0, 4, 0x41, 0x9A.toByte(), 0x00, 0x00)
    val AAC = ByteArray(10) { (it + 1).toByte() }

    fun i32(v: Long): ByteArray = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())

    fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (p in parts) body.write(p, 0, p.size)
        val b = body.toByteArray()
        val out = ByteArrayOutputStream()
        val head = i32((b.size + 8).toLong())
        out.write(head, 0, 4)
        val t = type.toByteArray(Charsets.ISO_8859_1)
        out.write(t, 0, 4)
        out.write(b, 0, b.size)
        return out.toByteArray()
    }

    private fun trak(id: Int, handler: String, timescale: Long, entry: ByteArray): ByteArray {
        val tkhd = box("tkhd", i32(0), i32(0), i32(0), i32(id.toLong()), ByteArray(60))
        val mdhd = box("mdhd", i32(0), i32(0), i32(0), i32(timescale), i32(0), ByteArray(4))
        val hdlr = box("hdlr", i32(0), i32(0), handler.toByteArray(Charsets.ISO_8859_1), ByteArray(12), ByteArray(1))
        val stsd = box("stsd", i32(0), i32(1), entry)
        val stbl = box("stbl", stsd)
        val minf = box("minf", stbl)
        val mdia = box("mdia", mdhd, hdlr, minf)
        return box("trak", tkhd, mdia)
    }

    fun avcEntry(type: String = "avc1"): ByteArray {
        val avcc = box(
            "avcC",
            byteArrayOf(1, 0x42, 0xC0.toByte(), 0x1E, 0xFF.toByte(), 0xE1.toByte(), 0, SPS.size.toByte()), SPS,
            byteArrayOf(1, 0, PPS.size.toByte()), PPS
        )
        return box(type, ByteArray(78), avcc)
    }

    fun aacEntry(type: String = "mp4a"): ByteArray {
        // ES_Descriptor (3) > DecoderConfig (4, tipo 0x40) > DecoderSpecificInfo (5): AAC LC, 44100 Hz, 2 canales = 0x12 0x10
        val dsi = byteArrayOf(5, 2, 0x12, 0x10)
        val dcd = byteArrayOf(4, (13 + dsi.size).toByte(), 0x40, 0x15) + ByteArray(11) + dsi
        val esd = byteArrayOf(3, (3 + dcd.size).toByte(), 0, 1, 0) + dcd
        val esds = box("esds", i32(0), esd)
        return box(type, ByteArray(28), esds)
    }

    private fun trex(id: Int, dur: Long, size: Long, flags: Long): ByteArray =
        box("trex", i32(0), i32(id.toLong()), i32(1), i32(dur), i32(size), i32(flags))

    /** Archivo de inicio con video H.264 (pista 1, escala 90000) y/o audio AAC (pista 2, escala 44100). */
    fun init(video: Boolean = true, audio: Boolean = true, videoEntry: ByteArray = avcEntry(), audioEntry: ByteArray = aacEntry()): ByteArray {
        val parts = ArrayList<ByteArray>()
        val trexes = ArrayList<ByteArray>()
        if (video) { parts.add(trak(1, "vide", 90000L, videoEntry)); trexes.add(trex(1, 3000L, 0L, 0x10000L)) }
        if (audio) { parts.add(trak(2, "soun", 44100L, audioEntry)); trexes.add(trex(2, 1024L, 0L, 0L)) }
        val mvex = box("mvex", *trexes.toTypedArray())
        val moov = box("moov", *(parts.toTypedArray() + mvex))
        return box("ftyp", "isom".toByteArray(Charsets.ISO_8859_1), i32(512)) + moov
    }

    /** Fragmento (moof y mdat) de la pista [id] con las muestras dadas; [dur] es la duración de cada una. */
    fun segment(id: Int, samples: List<ByteArray>, dur: Long, baseTime: Long = 0L): ByteArray {
        val tfhd = box("tfhd", i32(0x020000L), i32(id.toLong()))
        val tfdt = box("tfdt", i32(0), i32(baseTime))
        fun trun(offset: Long): ByteArray {
            val rows = ByteArrayOutputStream()
            for (s in samples) { rows.write(i32(dur), 0, 4); rows.write(i32(s.size.toLong()), 0, 4) }
            return box("trun", i32(0x301L), i32(samples.size.toLong()), i32(offset), rows.toByteArray())
        }
        val mfhd = box("mfhd", i32(0), i32(1))
        val moofSize = box("moof", mfhd, box("traf", tfhd, tfdt, trun(0))).size
        val moof = box("moof", mfhd, box("traf", tfhd, tfdt, trun((moofSize + 8).toLong())))
        val data = ByteArrayOutputStream()
        for (s in samples) data.write(s, 0, s.size)
        return moof + box("mdat", data.toByteArray())
    }

    // ---- lectura de lo que sale ----

    fun pidOf(ts: ByteArray, k: Int): Int = ((ts[k * 188 + 1].toInt() and 0x1f) shl 8) or (ts[k * 188 + 2].toInt() and 0xff)

    fun packets(ts: ByteArray): Int = ts.size / 188

    fun pidCount(ts: ByteArray, pid: Int): Int {
        var n = 0
        for (k in 0 until packets(ts)) if (pidOf(ts, k) == pid) n++
        return n
    }

    fun pids(ts: ByteArray): Set<Int> {
        val s = HashSet<Int>()
        for (k in 0 until packets(ts)) s.add(pidOf(ts, k))
        return s
    }

    /** Une el contenido (sin cabecera ni relleno) de todos los paquetes de un PID. */
    fun payload(ts: ByteArray, pid: Int): ByteArray {
        val out = ByteArrayOutputStream()
        for (k in 0 until packets(ts)) {
            if (pidOf(ts, k) != pid) continue
            val o = k * 188
            val afc = (ts[o + 3].toInt() shr 4) and 3
            if (afc != 1 && afc != 3) continue
            val p = if (afc == 1) o + 4 else o + 5 + (ts[o + 4].toInt() and 0xff)
            out.write(ts, p, o + 188 - p)
        }
        return out.toByteArray()
    }

    fun count(hay: ByteArray, needle: ByteArray): Int {
        var n = 0
        var i = 0
        while (i + needle.size <= hay.size) {
            var ok = true
            for (j in needle.indices) if (hay[i + j] != needle[j]) { ok = false; break }
            if (ok) { n++; i += needle.size } else i++
        }
        return n
    }

    fun ts33(b: ByteArray, p: Int): Long =
        ((b[p].toLong() and 0x0e) shl 29) or ((b[p + 1].toLong() and 0xff) shl 22) or
            ((b[p + 2].toLong() and 0xfe) shl 14) or ((b[p + 3].toLong() and 0xff) shl 7) or
            ((b[p + 4].toLong() and 0xff) shr 1)
}
