package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SONIDO-UI-1] Los tonos generados: vacío si no suena, cortos, con volumen y sin cortes bruscos. */
class SonidosUiTest {
    @Test fun sinSonidoEsVacio() {
        assertEquals(0, SonidosUi.muestras(0).size)
        assertEquals(0, SonidosUi.muestras(99).size)
    }

    @Test fun cadaEstiloSuenaYEsCorto() {
        for (e in 1 until SonidosUi.nombres.size) {
            val m = SonidosUi.muestras(e)
            assertTrue("estilo $e vacío", m.isNotEmpty())
            assertTrue("estilo $e muy largo", m.size <= SonidosUi.HZ / 5)
            assertTrue("estilo $e sin volumen", m.any { it.toInt() != 0 })
        }
    }

    @Test fun empiezaYTerminaEnSilencio() {
        for (e in 1 until SonidosUi.nombres.size) {
            val m = SonidosUi.muestras(e)
            assertEquals(0, m[0].toInt())
            assertTrue(kotlin.math.abs(m[m.size - 1].toInt()) < 400)
        }
    }
}
