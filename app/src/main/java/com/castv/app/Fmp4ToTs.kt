package com.castv.app

import java.io.ByteArrayOutputStream

/** [NAV-TV-3b] Convierte fragmentos HLS en fMP4 (los que traen #EXT-X-MAP: partes moof y mdat) a MPEG-TS, que es
 *  lo que el TV acepta en /live. Solo H.264 (avc1 o avc3) y AAC; todo lo demás lanza [Unsupported] y el canal
 *  queda como antes (aviso al enviar). Todo en memoria, un fragmento a la vez; sin red ni Android.
 *
 *  Uso: [parseInit] una vez con el archivo de inicialización (el del EXT-X-MAP) y [convert] con cada fragmento.
 *  Cada fragmento sale con su PAT y su PMT delante, con los flujos que trae: video en el PID 0x100 y audio en el
 *  0x101. Si el video y el audio vienen en listas aparte, cada una se convierte con su propia instancia y luego
 *  `MediaServer.TsMux.join` las une igual que con los TS de siempre. Los contadores de continuidad pasan de un
 *  fragmento al siguiente dentro de la misma instancia. */
internal class Fmp4ToTs {

    class Unsupported(msg: String) : Exception(msg)

    class Track(val id: Int, val kind: Int, val timescale: Long) {
        var nalLen = 4
        var sps: List<ByteArray> = emptyList()
        var pps: List<ByteArray> = emptyList()
        var aot = 2
        var freq = 4
        var chan = 2
        var defDur = 0L
        var defSize = 0L
        var defFlags = 0L
    }

    class Init(val tracks: Map<Int, Track>)

    internal class Box(val type: String, val cs: Int, val ce: Int, val bs: Int)

    internal class PesUnit(
        val key: Long, val pid: Int, val sid: Int, val payload: ByteArray,
        val pts: Long, val dts: Long, val pcr: Long, val rai: Boolean
    )

    internal class Bits(private val a: ByteArray) {
        private var pos = 0
        fun read(n: Int): Int {
            var v = 0
            for (i in 0 until n) {
                val byte = a[pos shr 3].toInt() and 0xff
                val bit = (byte shr (7 - (pos and 7))) and 1
                v = (v shl 1) or bit
                pos++
            }
            return v
        }
    }

    private val cc = HashMap<Int, Int>()
    private val nextDts = HashMap<Int, Long>()
    private var patCc = 0
    private var pmtCc = 0

    companion object {
        const val VPID = 0x100
        const val APID = 0x101
        const val PMT_PID = 0x1000
        // Desplazamiento de 1 s para que ninguna marca de tiempo salga negativa (igual para video y audio)
        const val OFFSET = 90000L
        const val SPS_NAL_TYPE = 7
        const val PPS_NAL_TYPE = 8

        private fun u8(b: ByteArray, o: Int): Int = b[o].toInt() and 0xff
        private fun u16(b: ByteArray, o: Int): Int = (u8(b, o) shl 8) or u8(b, o + 1)
        private fun u32(b: ByteArray, o: Int): Long =
            (u8(b, o).toLong() shl 24) or (u8(b, o + 1).toLong() shl 16) or (u8(b, o + 2).toLong() shl 8) or u8(b, o + 3).toLong()
        private fun s32(b: ByteArray, o: Int): Int =
            (u8(b, o) shl 24) or (u8(b, o + 1) shl 16) or (u8(b, o + 2) shl 8) or u8(b, o + 3)
        private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

        private fun boxList(b: ByteArray, start: Int, end: Int): List<Box> {
            val out = ArrayList<Box>()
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
                if (size < hdr || p + size > end) break
                val type = String(b, p + 4, 4, Charsets.ISO_8859_1)
                out.add(Box(type, p + hdr, (p + size).toInt(), p))
                p += size.toInt()
            }
            return out
        }

        private fun find(b: ByteArray, start: Int, end: Int, type: String): Box? {
            for (x in boxList(b, start, end)) if (x.type == type) return x
            return null
        }

        /** Lee el archivo de inicialización (moov): pistas de video y audio con lo que hace falta para convertir. */
        fun parseInit(b: ByteArray): Init {
            try {
                val moov = find(b, 0, b.size, "moov") ?: throw Unsupported("fMP4 sin moov")
                val tracks = LinkedHashMap<Int, Track>()
                val trex = HashMap<Int, LongArray>()
                for (x in boxList(b, moov.cs, moov.ce)) {
                    if (x.type == "trak") {
                        val tr = parseTrak(b, x.cs, x.ce)
                        if (tr != null) tracks[tr.id] = tr
                    } else if (x.type == "mvex") {
                        for (y in boxList(b, x.cs, x.ce)) {
                            if (y.type == "trex" && y.ce - y.cs >= 24) {
                                trex[u32(b, y.cs + 4).toInt()] = longArrayOf(u32(b, y.cs + 12), u32(b, y.cs + 16), u32(b, y.cs + 20))
                            }
                        }
                    }
                }
                for ((id, tr) in tracks) {
                    val d = trex[id] ?: continue
                    tr.defDur = d[0]
                    tr.defSize = d[1]
                    tr.defFlags = d[2]
                }
                if (tracks.isEmpty()) throw Unsupported("fMP4 sin pistas de video ni de audio")
                return Init(tracks)
            } catch (e: IndexOutOfBoundsException) {
                throw Unsupported("fMP4 mal formado")
            }
        }

        private fun parseTrak(b: ByteArray, s: Int, e: Int): Track? {
            val tkhd = find(b, s, e, "tkhd") ?: return null
            val mdia = find(b, s, e, "mdia") ?: return null
            val mdhd = find(b, mdia.cs, mdia.ce, "mdhd") ?: return null
            val hdlr = find(b, mdia.cs, mdia.ce, "hdlr") ?: return null
            val minf = find(b, mdia.cs, mdia.ce, "minf") ?: return null
            val tid = u32(b, tkhd.cs + (if (u8(b, tkhd.cs) == 1) 20 else 12)).toInt()
            val ts = u32(b, mdhd.cs + (if (u8(b, mdhd.cs) == 1) 20 else 12))
            val handler = String(b, hdlr.cs + 8, 4, Charsets.ISO_8859_1)
            if (handler != "vide" && handler != "soun") return null
            if (ts <= 0L) throw Unsupported("fMP4 con escala de tiempo 0")
            val stbl = find(b, minf.cs, minf.ce, "stbl") ?: throw Unsupported("fMP4 sin stbl")
            val stsd = find(b, stbl.cs, stbl.ce, "stsd") ?: throw Unsupported("fMP4 sin stsd")
            val entries = boxList(b, stsd.cs + 8, stsd.ce)
            if (entries.isEmpty()) throw Unsupported("fMP4 sin descripción de muestras")
            val en = entries[0]
            val kind = if (handler == "vide") 0 else 1
            val tr = Track(tid, kind, ts)
            if (en.type == "encv" || en.type == "enca") throw Unsupported("el video o el audio está cifrado (DRM)")
            if (kind == 0) {
                if (en.type != "avc1" && en.type != "avc3") throw Unsupported("video ${en.type} (solo H.264)")
                val avcc = find(b, en.cs + 78, en.ce, "avcC") ?: throw Unsupported("fMP4 sin avcC")
                var p = avcc.cs
                tr.nalLen = (u8(b, p + 4) and 3) + 1
                val nSps = u8(b, p + 5) and 0x1f
                p += 6
                val sps = ArrayList<ByteArray>()
                for (i in 0 until nSps) {
                    val l = u16(b, p)
                    sps.add(b.copyOfRange(p + 2, p + 2 + l))
                    p += 2 + l
                }
                val nPps = u8(b, p)
                p += 1
                val pps = ArrayList<ByteArray>()
                for (i in 0 until nPps) {
                    val l = u16(b, p)
                    pps.add(b.copyOfRange(p + 2, p + 2 + l))
                    p += 2 + l
                }
                tr.sps = sps
                tr.pps = pps
            } else {
                if (en.type != "mp4a") throw Unsupported("audio ${en.type} (solo AAC)")
                val esds = find(b, en.cs + 28, en.ce, "esds") ?: throw Unsupported("fMP4 sin esds")
                val asc = parseEsds(b, esds.cs + 4)
                val bits = Bits(asc)
                var aot = bits.read(5)
                if (aot == 31) aot = 32 + bits.read(6)
                val fi = bits.read(4)
                if (fi == 15) throw Unsupported("audio AAC con frecuencia explícita")
                val ch = bits.read(4)
                if (aot == 5 || aot == 29) {
                    val ext = bits.read(4)
                    if (ext == 15) bits.read(24)
                    aot = bits.read(5)
                }
                if (aot < 1 || aot > 4) throw Unsupported("audio AAC tipo $aot")
                if (ch < 1 || ch > 7) throw Unsupported("audio AAC de $ch canales")
                tr.aot = aot
                tr.freq = fi
                tr.chan = ch
            }
            return tr
        }

        /** Devuelve [etiqueta, inicio de datos, largo] de un descriptor de esds. */
        private fun desc(b: ByteArray, start: Int): IntArray {
            var p = start
            val tag = u8(b, p)
            p++
            var len = 0
            for (i in 0 until 4) {
                val x = u8(b, p)
                p++
                len = (len shl 7) or (x and 0x7f)
                if ((x and 0x80) == 0) break
            }
            return intArrayOf(tag, p, len)
        }

        private fun parseEsds(b: ByteArray, start: Int): ByteArray {
            var d = desc(b, start)
            if (d[0] != 3) throw Unsupported("esds no reconocido")
            var p = d[1] + 2
            val fl = u8(b, p)
            p++
            if ((fl and 0x80) != 0) p += 2
            if ((fl and 0x40) != 0) p += 1 + u8(b, p)
            if ((fl and 0x20) != 0) p += 2
            d = desc(b, p)
            if (d[0] != 4) throw Unsupported("esds sin configuración de decodificador")
            val oti = u8(b, d[1])
            if (oti != 0x40 && oti != 0x66 && oti != 0x67 && oti != 0x68) throw Unsupported("audio que no es AAC (tipo $oti)")
            d = desc(b, d[1] + 13)
            if (d[0] != 5 || d[2] < 2) throw Unsupported("esds sin configuración de audio")
            return b.copyOfRange(d[1], d[1] + d[2])
        }

        private fun crc32(data: ByteArray): Int {
            var crc = -1
            for (x in data) {
                crc = crc xor ((x.toInt() and 0xff) shl 24)
                for (k in 0 until 8) {
                    crc = if ((crc and Int.MIN_VALUE) != 0) (crc shl 1) xor 0x04C11DB7 else (crc shl 1)
                }
            }
            return crc
        }

        private fun withCrc(body: ByteArray): ByteArray {
            val out = ByteArray(body.size + 4)
            System.arraycopy(body, 0, out, 0, body.size)
            val c = crc32(body)
            out[body.size] = (c ushr 24).toByte()
            out[body.size + 1] = (c ushr 16).toByte()
            out[body.size + 2] = (c ushr 8).toByte()
            out[body.size + 3] = c.toByte()
            return out
        }

        private fun ts5(prefix: Int, value: Long): ByteArray {
            val v = value and ((1L shl 33) - 1L)
            return byteArrayOf(
                ((prefix shl 4) or (((v shr 30).toInt() and 7) shl 1) or 1).toByte(),
                ((v shr 22).toInt() and 0xff).toByte(),
                ((((v shr 15).toInt() and 0x7f) shl 1) or 1).toByte(),
                ((v shr 7).toInt() and 0xff).toByte(),
                (((v.toInt() and 0x7f) shl 1) or 1).toByte()
            )
        }
    }

    /** Convierte un fragmento (moof y mdat) a TS. Lanza IllegalStateException si el fragmento está roto o incompleto. */
    fun convert(init: Init, seg: ByteArray): ByteArray {
        val units = ArrayList<PesUnit>()
        for (m in boxList(seg, 0, seg.size)) {
            if (m.type != "moof") continue
            for (t in boxList(seg, m.cs, m.ce)) {
                if (t.type == "traf") traf(init, seg, m.bs, t.cs, t.ce, units)
            }
        }
        if (units.isEmpty()) throw IllegalStateException("fragmento fMP4 sin muestras")
        units.sortBy { it.key }
        var hasVideo = false
        var hasAudio = false
        for (u in units) {
            if (u.pid == VPID) hasVideo = true else hasAudio = true
        }
        val pcrPid = if (hasVideo) VPID else APID
        val out = ByteArrayOutputStream(seg.size + seg.size / 8 + 1024)
        out.write(psiPacket(0, patCc, patSection()))
        patCc = (patCc + 1) and 0x0f
        out.write(psiPacket(PMT_PID, pmtCc, pmtSection(hasVideo, hasAudio, pcrPid)))
        pmtCc = (pmtCc + 1) and 0x0f
        for (u in units) writePes(out, u)
        return out.toByteArray()
    }

    private fun patSection(): ByteArray {
        val body = byteArrayOf(
            0x00, 0xB0.toByte(), 13, 0, 1, 0xC1.toByte(), 0, 0, 0, 1,
            (0xE0 or (PMT_PID shr 8)).toByte(), (PMT_PID and 0xff).toByte()
        )
        return withCrc(body)
    }

    private fun pmtSection(hasVideo: Boolean, hasAudio: Boolean, pcrPid: Int): ByteArray {
        val es = ByteArrayOutputStream()
        if (hasVideo) {
            es.write(0x1B); es.write(0xE0 or (VPID shr 8)); es.write(VPID and 0xff); es.write(0xF0); es.write(0)
        }
        if (hasAudio) {
            es.write(0x0F); es.write(0xE0 or (APID shr 8)); es.write(APID and 0xff); es.write(0xF0); es.write(0)
        }
        val esb = es.toByteArray()
        val secLen = 9 + esb.size + 4
        val out = ByteArrayOutputStream()
        out.write(0x02)
        out.write(0xB0 or (secLen shr 8))
        out.write(secLen and 0xff)
        out.write(0); out.write(1)
        out.write(0xC1); out.write(0); out.write(0)
        out.write(0xE0 or (pcrPid shr 8)); out.write(pcrPid and 0xff)
        out.write(0xF0); out.write(0)
        out.write(esb, 0, esb.size)
        return withCrc(out.toByteArray())
    }

    private fun psiPacket(pid: Int, count: Int, section: ByteArray): ByteArray {
        val pk = ByteArray(188) { 0xFF.toByte() }
        pk[0] = 0x47
        pk[1] = (0x40 or (pid shr 8)).toByte()
        pk[2] = (pid and 0xff).toByte()
        pk[3] = (0x10 or (count and 0x0f)).toByte()
        pk[4] = 0
        System.arraycopy(section, 0, pk, 5, section.size)
        return pk
    }

    private fun traf(init: Init, seg: ByteArray, moofStart: Int, s: Int, e: Int, units: ArrayList<PesUnit>) {
        val tfhd = find(seg, s, e, "tfhd") ?: return
        val fl = u32(seg, tfhd.cs).toInt() and 0xffffff
        val tid = u32(seg, tfhd.cs + 4).toInt()
        val tr = init.tracks[tid] ?: return
        var p = tfhd.cs + 8
        var base = moofStart.toLong()
        if ((fl and 1) != 0) { base = u64(seg, p); p += 8 }
        if ((fl and 2) != 0) p += 4
        var dDur = tr.defDur
        var dSize = tr.defSize
        var dFlags = tr.defFlags
        if ((fl and 8) != 0) { dDur = u32(seg, p); p += 4 }
        if ((fl and 0x10) != 0) { dSize = u32(seg, p); p += 4 }
        if ((fl and 0x20) != 0) { dFlags = u32(seg, p); p += 4 }
        val tfdt = find(seg, s, e, "tfdt")
        var dts = if (tfdt != null) {
            if (u8(seg, tfdt.cs) == 1) u64(seg, tfdt.cs + 4) else u32(seg, tfdt.cs + 4)
        } else (nextDts[tid] ?: 0L)
        var pos = base
        var firstTrun = true
        for (x in boxList(seg, s, e)) {
            if (x.type != "trun") continue
            val f = u32(seg, x.cs).toInt() and 0xffffff
            val n = u32(seg, x.cs + 4).toInt()
            var q = x.cs + 8
            if ((f and 1) != 0) {
                pos = base + s32(seg, q).toLong()
                q += 4
            } else if (firstTrun) {
                pos = base
            }
            var firstFlags = -1L
            if ((f and 4) != 0) { firstFlags = u32(seg, q); q += 4 }
            firstTrun = false
            val samples = ArrayList<Sample>()
            for (i in 0 until n) {
                var dur = dDur
                var size = dSize
                var sf = dFlags
                var cto = 0
                if ((f and 0x100) != 0) { dur = u32(seg, q); q += 4 }
                if ((f and 0x200) != 0) { size = u32(seg, q); q += 4 }
                if ((f and 0x400) != 0) { sf = u32(seg, q); q += 4 }
                if ((f and 0x800) != 0) { cto = s32(seg, q); q += 4 }
                if (i == 0 && firstFlags >= 0L) sf = firstFlags
                if (pos < 0L || pos + size > seg.size.toLong()) throw IllegalStateException("fragmento fMP4 incompleto")
                val a = pos.toInt()
                samples.add(Sample(seg.copyOfRange(a, a + size.toInt()), sf, cto, dts, dur))
                pos += size
                dts += dur
            }
            emit(tr, samples, units)
        }
        nextDts[tid] = dts
    }

    internal class Sample(val data: ByteArray, val flags: Long, val cto: Int, val dts: Long, val dur: Long)

    private fun c90(v: Long, timescale: Long): Long = v * 90000L / timescale + OFFSET

    private fun emit(tr: Track, samples: List<Sample>, units: ArrayList<PesUnit>) {
        if (tr.kind == 0) {
            for (sm in samples) {
                val data = sm.data
                val nals = ArrayList<ByteArray>()
                var p = 0
                while (p + tr.nalLen <= data.size) {
                    var l = 0
                    for (k in 0 until tr.nalLen) l = (l shl 8) or u8(data, p + k)
                    p += tr.nalLen
                    if (l <= 0 || p + l > data.size) break
                    nals.add(data.copyOfRange(p, p + l))
                    p += l
                }
                if (nals.isEmpty()) continue
                var hasSps = false
                var hasPps = false
                var hasIdr = false
                for (x in nals) {
                    when (x[0].toInt() and 0x1f) {
                        SPS_NAL_TYPE -> hasSps = true
                        PPS_NAL_TYPE -> hasPps = true
                        5 -> hasIdr = true
                    }
                }
                val key = (sm.flags and 0x10000L) == 0L || hasIdr
                val es = ByteArrayOutputStream(data.size + 128)
                val startCode = byteArrayOf(0, 0, 0, 1)
                if ((nals[0][0].toInt() and 0x1f) != 9) {
                    es.write(startCode, 0, 4)
                    es.write(0x09)
                    es.write(0xF0)
                }
                if (key && !hasSps) for (x in tr.sps) { es.write(startCode, 0, 4); es.write(x, 0, x.size) }
                if (key && !hasPps) for (x in tr.pps) { es.write(startCode, 0, 4); es.write(x, 0, x.size) }
                for (x in nals) { es.write(startCode, 0, 4); es.write(x, 0, x.size) }
                val d = c90(sm.dts, tr.timescale)
                val pts = c90(sm.dts + sm.cto.toLong(), tr.timescale)
                units.add(PesUnit(d, VPID, 0xE0, es.toByteArray(), pts, d, maxOf(0L, d - 45000L), key))
            }
        } else {
            var i = 0
            while (i < samples.size) {
                val grp = ByteArrayOutputStream()
                val firstDts = samples[i].dts
                var cnt = 0
                while (i < samples.size && cnt < 8 && grp.size() < 1500) {
                    val data = samples[i].data
                    val fl = data.size + 7
                    grp.write(0xFF)
                    grp.write(0xF1)
                    grp.write(((tr.aot - 1) shl 6) or (tr.freq shl 2) or (tr.chan shr 2))
                    grp.write(((tr.chan and 3) shl 6) or (fl shr 11))
                    grp.write((fl shr 3) and 0xff)
                    grp.write(((fl and 7) shl 5) or 0x1F)
                    grp.write(0xFC)
                    grp.write(data, 0, data.size)
                    cnt++
                    i++
                }
                val pts = c90(firstDts, tr.timescale)
                units.add(PesUnit(pts, APID, 0xC0, grp.toByteArray(), pts, -1L, -1L, false))
            }
        }
    }

    private fun nextCc(pid: Int): Int {
        val c = cc[pid] ?: 0
        cc[pid] = (c + 1) and 0x0f
        return c
    }

    private fun writePes(out: ByteArrayOutputStream, u: PesUnit) {
        val both = u.dts >= 0L
        val hl = if (both) 10 else 5
        val plen = if (u.sid == 0xE0) 0 else 3 + hl + u.payload.size
        if (plen > 65535) throw IllegalStateException("PES demasiado grande")
        val hb = ByteArrayOutputStream(u.payload.size + 24)
        hb.write(0); hb.write(0); hb.write(1); hb.write(u.sid)
        hb.write(plen shr 8); hb.write(plen and 0xff)
        hb.write(0x80)
        hb.write(if (both) 0xC0 else 0x80)
        hb.write(hl)
        val pt = ts5(if (both) 3 else 2, u.pts)
        hb.write(pt, 0, pt.size)
        if (both) {
            val dt = ts5(1, u.dts)
            hb.write(dt, 0, dt.size)
        }
        hb.write(u.payload, 0, u.payload.size)
        val data = hb.toByteArray()
        var pos = 0
        var first = true
        while (pos < data.size) {
            val afMin = if (first && (u.pcr >= 0L || u.rai)) 8 else 0
            val n = minOf(data.size - pos, 184 - afMin)
            val afTotal = 184 - n
            val pk = ByteArray(188)
            pk[0] = 0x47
            pk[1] = ((if (first) 0x40 else 0) or (u.pid shr 8)).toByte()
            pk[2] = (u.pid and 0xff).toByte()
            pk[3] = ((if (afTotal > 0) 0x30 else 0x10) or nextCc(u.pid)).toByte()
            var q = 4
            if (afTotal > 0) {
                pk[q] = (afTotal - 1).toByte()
                q++
                if (afTotal > 1) {
                    var flags = 0
                    if (first && u.rai) flags = flags or 0x40
                    if (first && u.pcr >= 0L) flags = flags or 0x10
                    pk[q] = flags.toByte()
                    q++
                    if (first && u.pcr >= 0L) {
                        val b = u.pcr and ((1L shl 33) - 1L)
                        pk[q] = ((b shr 25).toInt() and 0xff).toByte()
                        pk[q + 1] = ((b shr 17).toInt() and 0xff).toByte()
                        pk[q + 2] = ((b shr 9).toInt() and 0xff).toByte()
                        pk[q + 3] = ((b shr 1).toInt() and 0xff).toByte()
                        pk[q + 4] = ((((b and 1L).toInt()) shl 7) or 0x7E).toByte()
                        pk[q + 5] = 0
                        q += 6
                    }
                    while (q < 4 + afTotal) { pk[q] = 0xFF.toByte(); q++ }
                }
            }
            System.arraycopy(data, pos, pk, q, n)
            out.write(pk, 0, 188)
            pos += n
            first = false
        }
    }
}
