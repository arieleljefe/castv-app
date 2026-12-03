package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [FTP-4] Que un equipo ajeno no pueda mandar un nombre que escape de la carpeta de bajadas. */
class RutasRemotasTest {

    @Test fun limpiaSeparadoresYPuntos() {
        assertEquals("_x", RutasRemotas.limpio("../x"))
        assertEquals("a_b_c", RutasRemotas.limpio("a/b\\c"))
        assertEquals("archivo", RutasRemotas.limpio(".."))
        assertEquals("carpeta", RutasRemotas.limpio("...", "carpeta"))
        assertEquals("foto.jpg", RutasRemotas.limpio("foto.jpg"))
    }

    @Test fun partesDeLaRuta() {
        assertEquals(listOf("Fotos", "2026", "a.jpg"), RutasRemotas.partir("Fotos/2026/a.jpg"))
        assertEquals(emptyList<String>(), RutasRemotas.partir(""))
        assertEquals(listOf("a"), RutasRemotas.partir("/a/"))
    }
}
