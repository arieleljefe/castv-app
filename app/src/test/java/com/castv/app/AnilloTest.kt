package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.File

class AnilloTest {
    @Test
    fun enDiscoDevuelveLoEscrito() {
        val a = Anillo(64, File.createTempFile("anillo", ".bin"), 0L)
        a.put(60, byteArrayOf(1, 2, 3, 4), 0, 4)
        a[0] = 9
        val r = ByteArray(4)
        a.get(60, r, 0, 4)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), r)
        a.get(0, r, 0, 1)
        assertArrayEquals(byteArrayOf(9, 2, 3, 4), r)
        a.cerrar()
    }
}
