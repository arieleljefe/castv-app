package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class SeparaPlanTest {
    @Test
    fun cortarYPegarReconstruyeTodo() {
        val p = SeparaPlan(trozo = 10, margen = 2)
        val x = FloatArray(23) { it + 1f }
        val y = FloatArray(x.size)
        for (k in 0 until p.veces(x.size)) p.pegar(p.cortar(x, k), k, y)
        assertArrayEquals(x, y, 0f)
    }
}
