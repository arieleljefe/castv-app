package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class HuellaAudioTest {
    private fun ruido(semilla: Long, cuadros: Int): FloatArray {
        val r = java.util.Random(semilla)
        return FloatArray(cuadros * 1024) { (r.nextFloat() - 0.5f) * 0.6f }
    }

    @Test
    fun hallaElTramoRepetido() {
        val intro = ruido(1, 320)
        val a = HuellaAudio.huella(ruido(2, 80) + intro + ruido(3, 100))
        val b = HuellaAudio.huella(ruido(4, 200) + intro + ruido(5, 100))
        val t = HuellaAudio.comun(a, b)!!
        assertEquals(5120f, t.desdeA.toFloat(), 1500f)
        assertEquals(25600f, t.hastaA.toFloat(), 1500f)
        assertEquals(12800f, t.desdeB.toFloat(), 1500f)
    }
}
