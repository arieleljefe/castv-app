package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VozReglasTest {
    @Test fun volumen() {
        assertEquals(30, VozReglas.volumen("pon el volumen en 30")?.fijo)
        assertEquals(1, VozReglas.volumen("sube el volumen")?.paso)
        assertEquals(-1, VozReglas.volumen("menos volumen")?.paso)
        assertNull(VozReglas.volumen("pon el canal 5"))
    }

    @Test fun terminar() {
        assertTrue(VozReglas.terminar("deja de escuchar"))
        assertTrue(VozReglas.detener("detener"))
    }
}
