package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AnuncioTest {
    @Test fun sinTextoQuedaVacio() {
        assertEquals("", Anuncio.limpiar("   \n \r\n "))
    }

    @Test fun quitaEspaciosYRetornosDeCarro() {
        assertEquals("Hola\nmundo", Anuncio.limpiar("  Hola\r\nmundo \n"))
    }

    @Test fun nuncaMasDeDosSaltosSeguidos() {
        assertEquals("Uno\n\nDos", Anuncio.limpiar("Uno\n\n\n\n\nDos"))
    }

    @Test fun cortaEnElMaximo() {
        val largo = "a".repeat(Anuncio.MAX_CHARS + 50)
        assertEquals(Anuncio.MAX_CHARS, Anuncio.limpiar(largo).length)
    }

    @Test fun segundosPorIndice() {
        assertEquals(0, Anuncio.segundos(0))
        assertEquals(10, Anuncio.segundos(1))
        assertEquals(30, Anuncio.segundos(2))
        assertEquals(60, Anuncio.segundos(3))
        assertEquals(0, Anuncio.segundos(9))
        assertEquals(0, Anuncio.segundos(-1))
    }
}
