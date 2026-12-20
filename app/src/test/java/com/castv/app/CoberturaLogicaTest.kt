package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.castv.app.CoberturaLogica.Punto
import com.castv.app.CoberturaLogica.Red

/** [COBERTURA-1] Puntos por cuarto, su gravedad y la carga de los canales (sin Android). */
class CoberturaLogicaTest {
    private fun punto(c: String, rssi: Int, link: Int = 300, ms: Long = 8L, perdida: Int = 0) =
        Punto(c, rssi, link, "5 GHz", ms, perdida, 0L)

    @Test fun canalesPorFrecuencia() {
        assertEquals(1, CoberturaLogica.canalDe(2412))
        assertEquals(6, CoberturaLogica.canalDe(2437))
        assertEquals(11, CoberturaLogica.canalDe(2462))
        assertEquals(14, CoberturaLogica.canalDe(2484))
        assertEquals(36, CoberturaLogica.canalDe(5180))
        assertEquals(149, CoberturaLogica.canalDe(5745))
        assertEquals(0, CoberturaLogica.canalDe(6000))
    }

    @Test fun gravedadPorSenal() {
        assertEquals(0, CoberturaLogica.gravedad(punto("Sala", -50)))
        assertEquals(1, CoberturaLogica.gravedad(punto("Sala", -70)))
        assertEquals(2, CoberturaLogica.gravedad(punto("Sala", -82)))
    }

    @Test fun gravedadPorEnlaceYRouter() {
        assertEquals(2, CoberturaLogica.gravedad(punto("A", -50, link = 20)))
        assertEquals(1, CoberturaLogica.gravedad(punto("A", -50, link = 60)))
        assertEquals(2, CoberturaLogica.gravedad(punto("A", -50, perdida = 12)))
        assertEquals(1, CoberturaLogica.gravedad(punto("A", -50, ms = 40L)))
    }

    @Test fun loQueNoSeMidioNoCuenta() {
        assertEquals(0, CoberturaLogica.gravedad(punto("A", -50, link = 0, ms = -1L, perdida = -1)))
    }

    @Test fun mismoCuartoReemplazaYHayTope() {
        val ps = ArrayList<Punto>()
        assertEquals(0, CoberturaLogica.ponerPunto(ps, punto("Sala", -60)))
        assertEquals(1, CoberturaLogica.ponerPunto(ps, punto("sala", -70)))
        assertEquals(1, ps.size)
        assertEquals(-70, ps[0].rssi)
        for (i in 1 until CoberturaLogica.MAX_PUNTOS) assertEquals(0, CoberturaLogica.ponerPunto(ps, punto("C$i", -60)))
        assertEquals(2, CoberturaLogica.ponerPunto(ps, punto("Extra", -60)))
        assertTrue(CoberturaLogica.quitarPunto(ps, "SALA"))
    }

    @Test fun ordenaDeMejorAPeor() {
        val o = CoberturaLogica.ordenados(listOf(punto("A", -80), punto("B", -50), punto("C", -65)))
        assertEquals(listOf("B", "C", "A"), o.map { it.cuarto })
    }

    @Test fun mejorCanalDe24() {
        val redes = listOf(Red(2412, -50), Red(2437, -50))
        assertEquals(11, CoberturaLogica.mejor(CoberturaLogica.carga24(redes)))
    }

    @Test fun mejorCanalDe5EvitaElOcupado() {
        val redes = listOf(Red(5180, -50))
        assertNotEquals(36, CoberturaLogica.mejor(CoberturaLogica.carga5(redes)))
    }

    @Test fun laRedPropiaNoCuentaContraSuCanal() {
        val redes = listOf(Red(2437, -45), Red(2412, -70))
        val otras = CoberturaLogica.sinPropia(redes, 2437, -47)
        assertEquals(1, otras.size)
        assertEquals(2412, otras[0].freqMhz)
    }

    @Test fun sinRedesDiceQueHacer() {
        assertTrue(CoberturaLogica.textoCanales(emptyList(), 2437, -50).contains("ubicación"))
    }
}
