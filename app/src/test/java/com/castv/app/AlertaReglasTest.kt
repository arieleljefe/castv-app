package com.castv.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertaReglasTest {
    @Test fun horarioCruzaMedianoche() {
        assertTrue(AlertaReglas.enHorario(23 * 60, 19 * 60, 6 * 60))
        assertTrue(AlertaReglas.enHorario(60, 19 * 60, 6 * 60))
        assertFalse(AlertaReglas.enHorario(12 * 60, 19 * 60, 6 * 60))
        assertTrue(AlertaReglas.enHorario(12 * 60, 0, 0))
    }

    @Test fun zonas() {
        assertTrue(AlertaReglas.enZona(1, 0, 0, 64, 36))
        assertFalse(AlertaReglas.enZona(1, 0, 35, 64, 36))
        assertFalse(AlertaReglas.enZona(5, 0, 0, 64, 36))
        assertTrue(AlertaReglas.enZona(5, 32, 18, 64, 36))
    }
}
