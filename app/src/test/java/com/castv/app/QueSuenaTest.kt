package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QueSuenaTest {
    @Test fun textoDeShazam() {
        assertEquals("Color Esperanza - Diego Torres",
            QueSuenaReglas.limpiar("Usé Shazam para descubrir Color Esperanza de Diego Torres. https://shz.am/t1"))
    }

    @Test fun coincideSinAcentos() {
        assertTrue(QueSuenaReglas.puntos("Corazón - Maná", "01 corazon", "Mana") > 1)
        assertEquals(0, QueSuenaReglas.puntos("Corazón - Maná", "Otra cosa", "Mana"))
    }
}
