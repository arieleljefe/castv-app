package com.castv.app

import com.castv.app.Fmp4Fixture.AAC
import com.castv.app.Fmp4Fixture.IDR
import com.castv.app.Fmp4Fixture.P
import com.castv.app.Fmp4Fixture.PPS
import com.castv.app.Fmp4Fixture.SPS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** [TESTS-3] Conversión de HLS en fMP4 a MPEG-TS (NAV-TV-3b), con archivos armados a mano; sin red ni Android. */
class Fmp4ToTsTest {
    private val startCode = byteArrayOf(0, 0, 0, 1)

    private fun unsupported(block: () -> Unit): String {
        try {
            block()
        } catch (e: Fmp4ToTs.Unsupported) {
            return e.message ?: ""
        }
        fail("debía lanzar Unsupported")
        return ""
    }

    @Test fun leeLasPistasDelInicio() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init())
        assertEquals(2, init.tracks.size)
        val v = init.tracks[1]!!
        assertEquals(0, v.kind)
        assertEquals(90000L, v.timescale)
        assertEquals(4, v.nalLen)
        assertEquals(1, v.sps.size)
        assertEquals(1, v.pps.size)
        assertTrue(v.sps[0].contentEquals(SPS))
        assertTrue(v.pps[0].contentEquals(PPS))
        assertEquals(3000L, v.defDur)
        val a = init.tracks[2]!!
        assertEquals(1, a.kind)
        assertEquals(44100L, a.timescale)
        assertEquals(2, a.aot)
        assertEquals(4, a.freq)
        assertEquals(2, a.chan)
    }

    @Test fun rechazaLoQueNoSePuedeConvertir() {
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false, videoEntry = Fmp4Fixture.avcEntry("hvc1"))) }.contains("solo H.264"))
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false, videoEntry = Fmp4Fixture.avcEntry("encv"))) }.contains("DRM"))
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.init(video = false, audioEntry = Fmp4Fixture.aacEntry("ec-3"))) }.contains("solo AAC"))
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.init(video = false, audioEntry = Fmp4Fixture.aacEntry("enca"))) }.contains("DRM"))
    }

    @Test fun rechazaArchivosSinInicioOMalFormados() {
        assertTrue(unsupported { Fmp4ToTs.parseInit(ByteArray(0)) }.contains("moov"))
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.box("ftyp", ByteArray(8))) }.contains("moov"))
        assertTrue(unsupported { Fmp4ToTs.parseInit(Fmp4Fixture.box("moov", ByteArray(0))) }.contains("sin pistas"))
    }

    @Test fun convierteElVideoAMpegTs() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val ts = Fmp4ToTs().convert(init, Fmp4Fixture.segment(1, listOf(IDR, P), 3000L))
        assertEquals(0, ts.size % 188)
        for (k in 0 until Fmp4Fixture.packets(ts)) assertEquals(0x47, ts[k * 188].toInt())
        assertEquals(0, Fmp4Fixture.pidOf(ts, 0))
        assertEquals(0x1000, Fmp4Fixture.pidOf(ts, 1))
        assertEquals(setOf(0, 0x1000, 0x100), Fmp4Fixture.pids(ts))
        // PMT: un flujo H.264 (0x1B) en el PID 0x100
        assertEquals(1, Fmp4Fixture.count(ts.copyOfRange(188, 376), byteArrayOf(0x1B, 0xE1.toByte(), 0x00)))
        val es = Fmp4Fixture.payload(ts, 0x100)
        // PES de video: 00 00 01 E0
        assertEquals(2, Fmp4Fixture.count(es, byteArrayOf(0, 0, 1, 0xE0.toByte())))
        // El cuadro clave lleva SPS y PPS delante; el otro no
        assertEquals(1, Fmp4Fixture.count(es, startCode + SPS))
        assertEquals(1, Fmp4Fixture.count(es, startCode + PPS))
        assertEquals(1, Fmp4Fixture.count(es, startCode + IDR.copyOfRange(4, 8)))
        assertEquals(1, Fmp4Fixture.count(es, startCode + P.copyOfRange(4, 8)))
        // Delimitador de acceso (AUD) delante de cada cuadro
        assertEquals(2, Fmp4Fixture.count(es, startCode + byteArrayOf(0x09, 0xF0.toByte())))
    }

    @Test fun lasMarcasDeTiempoPartenDeUnSegundo() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val ts = Fmp4ToTs().convert(init, Fmp4Fixture.segment(1, listOf(IDR), 3000L))
        val es = Fmp4Fixture.payload(ts, 0x100)
        // cabecera PES: 00 00 01 E0 | largo(2) | 0x80 | 0xC0 | 10 | PTS(5) | DTS(5)
        assertEquals(0xC0, es[7].toInt() and 0xff)
        assertEquals(90000L, Fmp4Fixture.ts33(es, 9))
        assertEquals(90000L, Fmp4Fixture.ts33(es, 14))
    }

    @Test fun convierteElAudioAAdts() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(video = false))
        val ts = Fmp4ToTs().convert(init, Fmp4Fixture.segment(2, listOf(AAC, AAC), 1024L))
        assertEquals(setOf(0, 0x1000, 0x101), Fmp4Fixture.pids(ts))
        assertEquals(1, Fmp4Fixture.count(ts.copyOfRange(188, 376), byteArrayOf(0x0F, 0xE1.toByte(), 0x01)))
        val es = Fmp4Fixture.payload(ts, 0x101)
        assertEquals(1, Fmp4Fixture.count(es, byteArrayOf(0, 0, 1, 0xC0.toByte())))
        // Cabecera ADTS de un cuadro de 10 bytes: largo total 17
        val adts = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x50, 0x80.toByte(), 0x02, 0x3F, 0xFC.toByte())
        assertEquals(2, Fmp4Fixture.count(es, adts))
    }

    @Test fun losContadoresDeContinuidadSiguenEntreFragmentos() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val conv = Fmp4ToTs()
        val seg = Fmp4Fixture.segment(1, listOf(IDR), 3000L)
        val a = conv.convert(init, seg)
        val b = conv.convert(init, seg)
        assertEquals(0, a[3].toInt() and 0x0f)
        assertEquals(1, b[3].toInt() and 0x0f)
        // Video: el contador del primer paquete del segundo fragmento sigue al último del primero
        val last = (a[(Fmp4Fixture.packets(a) - 1) * 188 + 3].toInt() and 0x0f)
        val first = (b[2 * 188 + 3].toInt() and 0x0f)
        assertEquals((last + 1) and 0x0f, first)
    }

    @Test fun unFragmentoRotoDaError() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val seg = Fmp4Fixture.segment(1, listOf(IDR, P), 3000L)
        try {
            Fmp4ToTs().convert(init, seg.copyOfRange(0, seg.size - 4))
            fail("debía fallar con un fragmento cortado")
        } catch (e: IllegalStateException) {
            assertTrue((e.message ?: "").contains("incompleto") || (e.message ?: "").contains("sin muestras"))
        }
        try {
            Fmp4ToTs().convert(init, ByteArray(0))
            fail("debía fallar sin muestras")
        } catch (e: IllegalStateException) {
            assertTrue((e.message ?: "").contains("sin muestras"))
        }
    }

    @Test fun unaPistaDesconocidaSeIgnora() {
        val init = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        try {
            Fmp4ToTs().convert(init, Fmp4Fixture.segment(7, listOf(IDR), 3000L))
            fail("sin muestras de ninguna pista conocida debía fallar")
        } catch (e: IllegalStateException) {
            assertTrue((e.message ?: "").contains("sin muestras"))
        }
    }

    @Test fun unePorSeparadoElVideoYElAudio() {
        val vInit = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val aInit = Fmp4ToTs.parseInit(Fmp4Fixture.init(video = false))
        val v = Fmp4ToTs().convert(vInit, Fmp4Fixture.segment(1, listOf(IDR, P), 3000L))
        val a = Fmp4ToTs().convert(aInit, Fmp4Fixture.segment(2, listOf(AAC, AAC), 1024L))
        val out = MediaServer.TsMux().join(v, a)
        assertEquals(0, out.size % 188)
        for (k in 0 until Fmp4Fixture.packets(out)) assertEquals(0x47, out[k * 188].toInt())
        assertEquals(setOf(0, 0x1000, 0x100, 0x101), Fmp4Fixture.pids(out))
        assertEquals(Fmp4Fixture.pidCount(v, 0x100), Fmp4Fixture.pidCount(out, 0x100))
        assertEquals(Fmp4Fixture.pidCount(a, 0x101), Fmp4Fixture.pidCount(out, 0x101))
        assertEquals(0, Fmp4Fixture.pidOf(out, 0))
        assertEquals(0x1000, Fmp4Fixture.pidOf(out, 1))
    }

    @Test fun siElAudioChocaConElVideoSeCambiaDePid() {
        val vInit = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val v = Fmp4ToTs().convert(vInit, Fmp4Fixture.segment(1, listOf(IDR, P), 3000L))
        val out = MediaServer.TsMux().join(v, v)
        assertTrue(Fmp4Fixture.pids(out).contains(0x100))
        assertTrue(Fmp4Fixture.pids(out).contains(0x101))
        assertEquals(Fmp4Fixture.pidCount(v, 0x100), Fmp4Fixture.pidCount(out, 0x100))
        assertEquals(Fmp4Fixture.pidCount(v, 0x100), Fmp4Fixture.pidCount(out, 0x101))
    }

    @Test fun unirUnTsRotoDaError() {
        val vInit = Fmp4ToTs.parseInit(Fmp4Fixture.init(audio = false))
        val v = Fmp4ToTs().convert(vInit, Fmp4Fixture.segment(1, listOf(IDR), 3000L))
        try {
            MediaServer.TsMux().join(v, ByteArray(0))
            fail("un fragmento vacío debía fallar")
        } catch (e: IllegalStateException) {
            assertTrue((e.message ?: "").contains("vacío"))
        }
        val roto = v.copyOf()
        roto[188] = 0
        try {
            MediaServer.TsMux().join(roto, v)
            fail("un TS sin sincronía debía fallar")
        } catch (e: IllegalStateException) {
            assertTrue((e.message ?: "").contains("sincron"))
        }
    }
}
