package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuscaFotosLogicaTest {
    private val f = BuscaFotosLogica.Foto(2, setOf("beach", "dog", "santa claus"))

    @Test fun temaConAcentosYPlural() {
        assertTrue(BuscaFotosLogica.coincide(f, "Playas"))
        assertTrue(BuscaFotosLogica.coincide(f, "navidad"))
        assertFalse(BuscaFotosLogica.coincide(f, "cumpleaños"))
    }

    @Test fun variasPalabrasSeCumplenTodas() {
        assertTrue(BuscaFotosLogica.coincide(f, "perro en la playa"))
        assertFalse(BuscaFotosLogica.coincide(f, "gato en la playa"))
    }

    @Test fun carasYGrupo() {
        assertTrue(BuscaFotosLogica.coincide(f, "personas"))
        assertFalse(BuscaFotosLogica.coincide(f, "grupo"))
    }

    @Test fun desconocidaOVacia() {
        assertEquals(listOf("dragon"), BuscaFotosLogica.desconocidas("dragón en la playa"))
        assertFalse(BuscaFotosLogica.coincide(f, "de la"))
    }
}
