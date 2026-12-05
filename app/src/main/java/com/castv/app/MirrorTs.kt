package com.castv.app

import java.io.ByteArrayOutputStream

/** [ESPEJO-1] Empaqueta video H.264 (Annex B, lo que da MediaCodec) en MPEG-TS para mandarlo a la TV como flujo en vivo.
 *  Un solo programa: PAT y PMT (antes de cada fotograma clave) y video en el PID 0x100 con PTS y PCR.
 *  [sink] recibe cada fotograma ya empaquetado (múltiplo de 188 bytes) y si es clave (empieza con PAT y PMT). */
internal class MirrorTs(private val sink: (ByteArray, Boolean) -> Unit) {
    private val videoPid = 0x100
    private val pmtPid = 0x1000
    private var patCc = 0
    private var pmtCc = 0
    private var vidCc = 0
    private var csd: ByteArray? = null
    private var basePtsUs = -1L

    /** SPS y PPS que da el codificador al arrancar; se repiten delante de cada fotograma clave. */
    fun setConfig(data: ByteArray) { csd = data }

    fun writeFrame(data: ByteArray, ptsUs: Long, key: Boolean) {
        if (basePtsUs < 0) basePtsUs = ptsUs
        val pts90 = (ptsUs - basePtsUs) * 9L / 100L + 126_000L   // 1,4 s de margen para que el PCR nunca sea negativo
        val es = ByteArrayOutputStream(data.size + 64)
        es.write(byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte()))   // delimitador de acceso (AUD)
        val c = csd
        if (key && c != null) es.write(c)
        es.write(data)
        val payload = es.toByteArray()
        // PES de video: longitud 0 (sin límite), solo PTS
        val pes = ByteArray(14 + payload.size)
        pes[0] = 0; pes[1] = 0; pes[2] = 1; pes[3] = 0xE0.toByte()
        pes[4] = 0; pes[5] = 0
        pes[6] = 0x80.toByte(); pes[7] = 0x80.toByte(); pes[8] = 5
        putTs(pes, 9, 2, pts90)
        System.arraycopy(payload, 0, pes, 14, payload.size)
        val out = ByteArrayOutputStream(pes.size + pes.size / 180 * 8 + 512)
        if (key) { writePat(out); writePmt(out) }
        writePes(pes, key, pts90 - 18_000L, out)   // PCR 0,2 s antes del PTS
        sink(out.toByteArray(), key)
    }

    private fun putTs(b: ByteArray, p: Int, marker: Int, v: Long) {
        b[p] = (((marker shl 4) or (((v shr 30) and 7L).toInt() shl 1)) or 1).toByte()
        b[p + 1] = ((v shr 22) and 0xff).toInt().toByte()
        b[p + 2] = ((((v shr 15) and 0x7f).toInt() shl 1) or 1).toByte()
        b[p + 3] = ((v shr 7) and 0xff).toInt().toByte()
        b[p + 4] = (((v and 0x7f).toInt() shl 1) or 1).toByte()
    }

    private fun writePes(pes: ByteArray, key: Boolean, pcr: Long, out: ByteArrayOutputStream) {
        var pos = 0
        var first = true
        while (pos < pes.size) {
            val pkt = ByteArray(188)
            pkt[0] = 0x47
            pkt[1] = ((if (first) 0x40 else 0) or (videoPid shr 8)).toByte()
            pkt[2] = (videoPid and 0xff).toByte()
            val cap = 184 - (if (first) 8 else 0)
            val n = minOf(pes.size - pos, cap)
            val af = 184 - n   // bytes de adaptación (con su byte de longitud); 0 = sin campo
            if (af == 0) {
                pkt[3] = (0x10 or vidCc).toByte()
            } else {
                pkt[3] = (0x30 or vidCc).toByte()
                pkt[4] = (af - 1).toByte()
                if (af >= 2) {
                    var flags = 0
                    if (first) flags = flags or 0x10
                    if (first && key) flags = flags or 0x40
                    pkt[5] = flags.toByte()
                    var p = 6
                    if (first) {
                        pkt[p] = ((pcr shr 25) and 0xff).toInt().toByte()
                        pkt[p + 1] = ((pcr shr 17) and 0xff).toInt().toByte()
                        pkt[p + 2] = ((pcr shr 9) and 0xff).toInt().toByte()
                        pkt[p + 3] = ((pcr shr 1) and 0xff).toInt().toByte()
                        pkt[p + 4] = ((((pcr and 1L).toInt()) shl 7) or 0x7E).toByte()
                        pkt[p + 5] = 0
                        p += 6
                    }
                    while (p < 4 + af) { pkt[p] = 0xFF.toByte(); p++ }
                }
            }
            System.arraycopy(pes, pos, pkt, 4 + af, n)
            vidCc = (vidCc + 1) and 0x0f
            out.write(pkt)
            pos += n
            first = false
        }
    }

    private fun writePat(out: ByteArrayOutputStream) {
        val s = byteArrayOf(
            0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            0x00, 0x01, (0xE0 or (pmtPid shr 8)).toByte(), (pmtPid and 0xff).toByte())
        out.write(psiPacket(0, patCc, withCrc(s)))
        patCc = (patCc + 1) and 0x0f
    }

    private fun writePmt(out: ByteArrayOutputStream) {
        val s = byteArrayOf(
            0x02, 0xB0.toByte(), 0x12, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or (videoPid shr 8)).toByte(), (videoPid and 0xff).toByte(), 0xF0.toByte(), 0x00,
            0x1B, (0xE0 or (videoPid shr 8)).toByte(), (videoPid and 0xff).toByte(), 0xF0.toByte(), 0x00)
        out.write(psiPacket(pmtPid, pmtCc, withCrc(s)))
        pmtCc = (pmtCc + 1) and 0x0f
    }

    private fun psiPacket(pid: Int, cc: Int, section: ByteArray): ByteArray {
        val pkt = ByteArray(188) { 0xFF.toByte() }
        pkt[0] = 0x47
        pkt[1] = (0x40 or (pid shr 8)).toByte()
        pkt[2] = (pid and 0xff).toByte()
        pkt[3] = (0x10 or cc).toByte()
        pkt[4] = 0   // pointer_field
        System.arraycopy(section, 0, pkt, 5, section.size)
        return pkt
    }

    private fun withCrc(s: ByteArray): ByteArray {
        var crc = -1   // 0xFFFFFFFF
        for (b in s) {
            crc = crc xor ((b.toInt() and 0xff) shl 24)
            for (i in 0 until 8) crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
        }
        val o = s.copyOf(s.size + 4)
        o[s.size] = (crc ushr 24).toByte()
        o[s.size + 1] = (crc ushr 16).toByte()
        o[s.size + 2] = (crc ushr 8).toByte()
        o[s.size + 3] = crc.toByte()
        return o
    }
}
