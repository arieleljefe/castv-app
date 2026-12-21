package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sin

class SeparaDspTest {
    @Test
    fun idaYVueltaDevuelveElAudio() {
        val d = SeparaDsp(nFft = 384, hop = 64, dimF = 193, dimT = 9)
        val a = FloatArray(d.trozo) { sin(it * 0.11).toFloat() }
        val b = FloatArray(d.trozo) { sin(it * 0.37).toFloat() * 0.5f }
        val (x, y) = d.istft(d.stft(a, b))
        for (i in a.indices) {
            assertEquals(a[i], x[i], 0.001f)
            assertEquals(b[i], y[i], 0.001f)
        }
    }

    @Test
    fun unTonoCaeEnSuFrecuencia() {
        val d = SeparaDsp(nFft = 12, hop = 3, dimF = 7, dimT = 5)
        val re = FloatArray(12) { kotlin.math.cos(2 * Math.PI * 2 * it / 12).toFloat() }
        val oRe = FloatArray(12)
        val oIm = FloatArray(12)
        d.fft(re, FloatArray(12), oRe, oIm)
        for (k in 0 until 12) assertEquals(if (k == 2 || k == 10) 6f else 0f, oRe[k], 0.001f)
    }
}
