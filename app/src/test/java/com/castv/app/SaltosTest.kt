package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SaltosTest {
    @Test
    fun agrupaEpisodiosYGuardaTramos() {
        assertEquals("mi serie", Saltos.serie("Mi Serie S01E02.mp4"))
        assertEquals("mi serie", Saltos.serie("Mi serie - 3.mkv"))
        assertNull(Saltos.serie("20261221_1010.mp4"))
        val l = listOf(Salto(1000, 9000, true), Salto(20000, 30000, false))
        assertEquals(l, Saltos.leer(Saltos.escribir(l)))
        assertEquals(l[0], Saltos.en(l, 5000))
        assertNull(Saltos.en(l, 8500))
    }
}
