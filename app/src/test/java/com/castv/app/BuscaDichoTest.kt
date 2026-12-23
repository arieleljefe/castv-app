package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class BuscaDichoTest {
    private val f = listOf("¿Dónde está la llave?", "No lo sé, búscala en", "la cocina.", "♪ ♪", "La llave apareció.")

    @Test fun sinAcentosNiSignos() {
        assertEquals(listOf(BuscaDicho.Hallazgo(0, 0)), BuscaDicho.buscar(f, "donde esta"))
    }

    @Test fun variasVeces() {
        assertEquals(listOf(0, 4), BuscaDicho.buscar(f, "LLAVE").map { it.desde })
    }

    @Test fun fraseRepartidaEnDos() {
        assertEquals(listOf(BuscaDicho.Hallazgo(1, 2)), BuscaDicho.buscar(f, "en la cocina"))
    }

    @Test fun vacioOSinResultado() {
        assertEquals(0, BuscaDicho.buscar(f, " ¿? ").size)
        assertEquals(0, BuscaDicho.buscar(f, "ave").size)
    }
}
