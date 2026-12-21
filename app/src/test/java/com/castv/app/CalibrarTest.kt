package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrarTest {
    // la TV informa la posición igual a lo que se oye más 700 ms
    private val bordes = (1..5).map { (100_000L + it * 1000 - 700) to it }

    @Test fun mideElAjuste() {
        assertEquals(-700, CalibrarReglas.ajuste(listOf(104_000L, 106_500L, 110_000L), bordes))
    }

    @Test fun sinPitidosNoMide() {
        assertNull(CalibrarReglas.ajuste(listOf(104_000L), bordes))
    }

    @Test fun reconoceElTono() {
        val pcm = CalibrarReglas.prueba()
        val desde = 4000 * CalibrarReglas.RATE / 1000 * 2
        val bloque = ShortArray(CalibrarReglas.BLOQUE) {
            ((pcm[desde + it * 2].toInt() and 0xFF) or (pcm[desde + it * 2 + 1].toInt() shl 8)).toShort()
        }
        assertTrue(CalibrarReglas.esPitido(bloque))
        assertFalse(CalibrarReglas.esPitido(ShortArray(CalibrarReglas.BLOQUE)))
    }
}
