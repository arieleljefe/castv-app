package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GrabacionesTest {
    @Test fun topeBorraLoMasViejoPrimero() {
        assertEquals(listOf(0, 1), GrabReglas.cuales(listOf(40L, 40L, 40L), 0L, 70L))
        assertEquals(emptyList<Int>(), GrabReglas.cuales(listOf(40L, 40L), 0L, 100L))
        assertEquals(listOf(0), GrabReglas.cuales(listOf(40L, 40L), 20L, 90L))
    }

    @Test fun topeConLoQueSeGrabaNoBorraDeMas() {
        assertEquals(listOf(0, 1, 2), GrabReglas.cuales(listOf(10L, 10L, 10L), 100L, 50L))
        assertEquals(emptyList<Int>(), GrabReglas.cuales(emptyList(), 10L, 5L))
    }

    @Test fun pausaPorBateriaYCalor() {
        assertNull(GrabReglas.motivoPausa(80, false, 30, false, false))
        assertEquals("batería baja", GrabReglas.motivoPausa(20, false, 30, false, false))
        assertNull(GrabReglas.motivoPausa(15, true, 30, false, false))
        assertEquals("teléfono caliente", GrabReglas.motivoPausa(80, true, 42, false, false))
        assertEquals("teléfono caliente", GrabReglas.motivoPausa(80, true, 30, true, false))
    }

    @Test fun pausaTieneMargenParaVolver() {
        assertEquals("batería baja", GrabReglas.motivoPausa(21, false, 30, false, true))
        assertNull(GrabReglas.motivoPausa(23, false, 30, false, true))
        assertNull(GrabReglas.motivoPausa(21, false, 30, false, false))
    }

    @Test fun espacioLibre() {
        assertTrue(GrabReglas.faltaEspacio(500_000_000L, false))
        assertFalse(GrabReglas.faltaEspacio(1_100_000_000L, false))
        assertTrue(GrabReglas.faltaEspacio(1_100_000_000L, true))
    }

    @Test fun tamanosEnPalabras() {
        assertEquals("5 MB", GrabReglas.tamano(5_000_000L))
        assertEquals("1,4 GB", GrabReglas.tamano(1_450_000_000L))
        assertEquals("0 MB", GrabReglas.tamano(10L))
    }
}
