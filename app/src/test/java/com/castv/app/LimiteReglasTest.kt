package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class LimiteReglasTest {
    @Test fun sinNadaEsLibre() { assertEquals(LimiteReglas.LIBRE, LimiteReglas.motivo(0, 99999, -1, 600)) }
    @Test fun tiempoCumplido() {
        assertEquals(LimiteReglas.LIBRE, LimiteReglas.motivo(30, 1799, -1, 600))
        assertEquals(LimiteReglas.TIEMPO, LimiteReglas.motivo(30, 1800, -1, 600))
    }
    @Test fun dormirCruzaLaMedianoche() {
        assertEquals(LimiteReglas.DORMIR, LimiteReglas.motivo(0, 0, 21 * 60, 23 * 60))
        assertEquals(LimiteReglas.DORMIR, LimiteReglas.motivo(0, 0, 21 * 60, 5 * 60))
        assertEquals(LimiteReglas.LIBRE, LimiteReglas.motivo(0, 0, 21 * 60, 6 * 60))
    }
}
