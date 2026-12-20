package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RADAR-BT-1] Señal suavizada, zonas, caliente y frío, y la lista de lo oído (sin Android). */
class RadarBtLogicaTest {
    private fun mapa() = LinkedHashMap<String, RadarBtLogica.Visto>()

    @Test fun suavizaConDosPartesDeLoAnterior() {
        assertEquals(-60, RadarBtLogica.suavizar(null, -60))
        assertEquals(-56, RadarBtLogica.suavizar(-60, -50))
    }

    @Test fun zonasPorSenal() {
        assertEquals(0, RadarBtLogica.zona(-40))
        assertEquals(1, RadarBtLogica.zona(-60))
        assertEquals(2, RadarBtLogica.zona(-80))
        assertEquals(3, RadarBtLogica.zona(-95))
    }

    @Test fun tendenciaNecesitaSeisMuestras() {
        assertEquals(0, RadarBtLogica.tendencia(listOf(-80, -70, -60)))
    }

    @Test fun tendenciaCalienteYFria() {
        assertEquals(1, RadarBtLogica.tendencia(listOf(-80, -80, -80, -70, -70, -70)))
        assertEquals(-1, RadarBtLogica.tendencia(listOf(-60, -60, -60, -72, -72, -72)))
        assertEquals(0, RadarBtLogica.tendencia(listOf(-60, -61, -60, -61, -60, -61)))
    }

    @Test fun ignoraSenalesImposibles() {
        val m = mapa()
        RadarBtLogica.actualizar(m, "a", "X", 0, 1L, false)
        RadarBtLogica.actualizar(m, "a", "X", 127, 1L, false)
        RadarBtLogica.actualizar(m, "a", "X", -200, 1L, false)
        assertTrue(m.isEmpty())
    }

    @Test fun guardaElNombreQueLlegoYNoLoBorra() {
        val m = mapa()
        RadarBtLogica.actualizar(m, "aa:bb:cc:dd:ee:01", "", -60, 1L, false)
        assertEquals("Sin nombre · ee:01", RadarBtLogica.nombreVisible(m["aa:bb:cc:dd:ee:01"]!!))
        RadarBtLogica.actualizar(m, "aa:bb:cc:dd:ee:01", "Audífonos", -58, 2L, true)
        RadarBtLogica.actualizar(m, "aa:bb:cc:dd:ee:01", "", -58, 3L, false)
        val v = m["aa:bb:cc:dd:ee:01"]!!
        assertEquals("Audífonos", v.nombre)
        assertTrue(v.emparejado)
    }

    @Test fun ordenaPorSenalYOlvidaLosViejos() {
        val m = mapa()
        RadarBtLogica.actualizar(m, "lejos", "L", -85, 100_000L, false)
        RadarBtLogica.actualizar(m, "cerca", "C", -50, 100_000L, false)
        RadarBtLogica.actualizar(m, "viejo", "V", -40, 10_000L, false)
        val l = RadarBtLogica.ordenar(m, 100_000L + 1000L)
        assertEquals(listOf("cerca", "lejos"), l.map { it.id })
    }

    @Test fun tieneTopeDeVistos() {
        val m = mapa()
        for (i in 0 until RadarBtLogica.MAX_VISTOS + 5) RadarBtLogica.actualizar(m, "id$i", "", -60, i.toLong(), false)
        assertEquals(RadarBtLogica.MAX_VISTOS, m.size)
        assertTrue(!m.containsKey("id0"))
    }

    @Test fun elHistorialTieneTope() {
        val m = mapa()
        for (i in 0 until 30) RadarBtLogica.actualizar(m, "a", "", -60, i.toLong(), false)
        assertEquals(RadarBtLogica.MAX_HIST, m["a"]!!.hist.size)
    }
}
