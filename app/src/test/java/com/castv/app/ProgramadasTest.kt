package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgramadasTest {
    @Test fun ventana() {
        assertEquals(true, NocheReglas.esNoche(23 * 60))
        assertEquals(true, NocheReglas.esNoche(6 * 60 + 59))
        assertEquals(false, NocheReglas.esNoche(7 * 60))
        assertEquals(false, NocheReglas.esNoche(22 * 60 + 59))
    }

    @Test fun esperas() {
        assertEquals(60_000L, NocheReglas.msHastaNoche(22 * 60 + 59))
        assertEquals(0L, NocheReglas.msHastaNoche(2 * 60))
        assertEquals(8 * 60 * 60_000L, NocheReglas.msHastaFin(23 * 60))
        assertEquals(60_000L, NocheReglas.msHastaFin(6 * 60 + 59))
        assertEquals(0L, NocheReglas.msHastaFin(12 * 60))
    }

    @Test fun limite() {
        assertEquals(0L, NocheReglas.espera(1_000_000, 10, 0))
        assertEquals(500L, NocheReglas.espera(1000, 500, 1000))
        assertEquals(0L, NocheReglas.espera(1000, 2000, 1000))
    }
}
