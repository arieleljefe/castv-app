package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ANUNCIO-TV-1b] Pruebas del WAV y del volumen del mensaje de voz (sin micrófono ni Android). */
class AnuncioVozTest {
    private fun le32(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
    private fun pcm(vararg v: Int): ByteArray {
        val o = ByteArray(v.size * 2)
        v.forEachIndexed { i, x -> o[2 * i] = x.toByte(); o[2 * i + 1] = (x shr 8).toByte() }
        return o
    }
    private fun muestra(b: ByteArray, i: Int): Int = ((b[2 * i].toInt() and 0xFF) or (b[2 * i + 1].toInt() shl 8)).toShort().toInt()

    @Test fun wavTieneCabeceraDe44BytesYTamanosBuenos() {
        val w = AnuncioVoz.envolverWav(ByteArray(1000))
        assertEquals(1044, w.size)
        assertEquals("RIFF", String(w, 0, 4))
        assertEquals("WAVE", String(w, 8, 4))
        assertEquals("data", String(w, 36, 4))
        assertEquals(1036, le32(w, 4))
        assertEquals(1000, le32(w, 40))
    }

    @Test fun wavDiceMonoDe16BitsA16kHz() {
        val w = AnuncioVoz.envolverWav(ByteArray(10))
        assertEquals(16000, le32(w, 24))
        assertEquals(32000, le32(w, 28))
        assertEquals(1, w[22].toInt())
        assertEquals(16, w[34].toInt())
    }

    @Test fun elAudioSeCopiaTalCualDespuesDeLaCabecera() {
        val a = pcm(1, -2, 300)
        val w = AnuncioVoz.envolverWav(a)
        assertArrayEquals(a, w.copyOfRange(44, w.size))
    }

    @Test fun unAudioFlojoSube() {
        val s = AnuncioVoz.normalizar(pcm(1000, -2000, 500))
        assertEquals(8000, -muestra(s, 1))    // el pico (2000) sube 4 veces, el tope
        assertTrue(muestra(s, 0) > 1000)
    }

    @Test fun unAudioFuerteOSilencioNoSeToca() {
        val fuerte = pcm(30000, -29000)
        assertArrayEquals(fuerte, AnuncioVoz.normalizar(fuerte))
        val silencio = pcm(0, 0, 0)
        assertArrayEquals(silencio, AnuncioVoz.normalizar(silencio))
    }

    @Test fun nuncaSeSaleDelRangoDe16Bits() {
        val s = AnuncioVoz.normalizar(pcm(8000, -8191, 8191))
        for (i in 0 until 3) assertTrue(muestra(s, i) in -32768..32767)
    }

    @Test fun segundosDeUnAudio() {
        assertEquals(1.0, AnuncioVoz.segundos(32000), 0.0001)
        assertEquals(0.5, AnuncioVoz.segundos(16000), 0.0001)
    }
}
