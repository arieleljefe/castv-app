package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [SUBS-AUTO-1] */
class SubsAjusteTest {
    @Test
    fun encuentraElRetraso() {
        val r = java.util.Random(7)
        val inicios = ArrayList<Int>()
        val fines = ArrayList<Int>()
        var t = 2000
        while (t < 590_000) {
            val dur = 800 + r.nextInt(30) * 100
            inicios.add(t)
            fines.add(t + dur)
            t += dur + 500 + r.nextInt(55) * 100
        }
        val env = FloatArray(6000) { 1f + r.nextFloat() }
        for (k in inicios.indices) {
            for (i in (inicios[k] + 3700) / 100..(fines[k] + 3700) / 100) if (i < env.size) env[i] += 5f
        }
        val ms = SubsAjuste.buscar(env, inicios.toIntArray(), fines.toIntArray())!!
        assertEquals(3700.0, ms.toDouble(), 100.0)
    }

    @Test
    fun sinSonidoNoCambiaNada() {
        val inicios = IntArray(20) { it * 5000 }
        val fines = IntArray(20) { it * 5000 + 2000 }
        assertNull(SubsAjuste.buscar(FloatArray(2000) { 3f }, inicios, fines))
    }
}
