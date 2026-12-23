package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DestacadosLogicaTest {
    private fun audio(n: Int, vararg fuertes: Int) = FloatArray(n) { if (it in fuertes) 0.5f else 0.05f }

    @Test fun encuentraLosDosMomentos() {
        val c = DestacadosLogica.elegir(audio(600, 100, 101, 400, 401), 30, 5)
        assertEquals(2, c.size)
        assertTrue(c[0].inicio <= 100 && c[0].fin > 101)
        assertTrue(c[1].inicio <= 400 && c[1].fin > 401)
    }

    @Test fun volumenParejoNoDaNada() {
        assertEquals(0, DestacadosLogica.elegir(audio(600), 30, 5).size)
    }

    @Test fun noSeSaleDelVideo() {
        val c = DestacadosLogica.elegir(audio(20, 18, 19), 30, 5)
        assertEquals(0, c[0].inicio)
        assertEquals(20, c[0].fin)
    }
}
