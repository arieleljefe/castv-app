package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecorteLogicaTest {
    @Test fun sinDatosQuedaAlCentro() {
        assertEquals(0.5f, RecorteLogica.camino(listOf(null, null), 0.3f)[1], 0.001f)
    }

    @Test fun noSeSaleDeLaImagen() {
        assertEquals(0.85f, RecorteLogica.camino(listOf(1f), 0.3f)[0], 0.001f)
    }

    @Test fun sigueDespacioEIgnoraTemblores() {
        val c = RecorteLogica.camino(listOf(0.3f, 0.33f, 0.8f, 0.8f), 0.3f)
        assertEquals(c[0], c[1], 0.001f)
        assertEquals(0.4f, c[2], 0.001f)
        assertTrue(c[3] > c[2])
    }

    @Test fun interpola() {
        assertEquals(0.3f, RecorteLogica.en(floatArrayOf(0.2f, 0.4f), 0.25f, 0.5f), 0.001f)
    }
}
