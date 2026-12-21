package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioSalaTest {
    @Test fun corrigeConTope() {
        assertArrayEquals(intArrayOf(0, 600, 0, -350), AudioSalaReglas.correccion(listOf(null, 10.0, 30.0, 35.0)))
    }

    @Test fun pocasBandasNoAlcanzan() {
        assertNull(AudioSalaReglas.correccion(listOf(10.0, null, 12.0)))
    }
}
