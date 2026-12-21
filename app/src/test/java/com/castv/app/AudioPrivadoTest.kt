package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioPrivadoTest {
    @Test fun diferenciaPequenaNoSalta() {
        assertNull(AudioPrivadoReglas.salto(10_000, 0, 10_200))
    }

    @Test fun saltaConElAjuste() {
        assertEquals(10_500, AudioPrivadoReglas.salto(10_000, 500, 9_000))
        assertEquals(0, AudioPrivadoReglas.salto(100, -3000, 2_000))
    }
}
