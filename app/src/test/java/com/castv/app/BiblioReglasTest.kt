package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BiblioReglasTest {
    @Test fun nombre() {
        assertEquals("Queen" to "Bohemian", BiblioReglas.delNombre("03. Queen - Bohemian.mp3"))
        assertNull(BiblioReglas.delNombre("grabacion.mp3"))
    }

    @Test fun carpeta() {
        assertEquals("", BiblioReglas.albumDeCarpeta("Download"))
        assertEquals("Abbey Road", BiblioReglas.albumDeCarpeta("Music/Abbey Road"))
    }

    @Test fun eventos() {
        val h = 3600_000L
        assertEquals(listOf(listOf(1, 0), listOf(2), listOf(3)), BiblioReglas.eventos(listOf(2 * h, h, 100 * h, 0L)))
    }
}
