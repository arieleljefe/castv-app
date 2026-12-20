package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbienteTest {
    @Test fun alInicioDelMinutoFaltanSesentaYMedioSegundo() {
        assertEquals(61_500L, Ambiente.msHastaMinuto(120_000L))
    }

    @Test fun alFinalDelMinutoFaltaPoco() {
        assertEquals(1_600L, Ambiente.msHastaMinuto(179_900L))
    }

    @Test fun siempreCaeDespuesDelCambioDeMinuto() {
        for (t in longArrayOf(0L, 1L, 29_999L, 30_000L, 59_999L, 1_700_000_123L)) {
            val ms = Ambiente.msHastaMinuto(t)
            assertTrue(ms > 1_500L && ms <= 61_500L)
            assertEquals(1_500L, (t + ms) % 60_000L)
        }
    }

    @Test fun mananaSoloSiEsOtroDia() {
        val ahora = 1_700_000_000_000L
        assertFalse(Ambiente.esOtroDia(ahora, ahora))
        assertTrue(Ambiente.esOtroDia(ahora + 24L * 3600_000L, ahora))
    }
}
