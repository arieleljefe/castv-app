package com.castv.app

import com.castv.app.ColeccionesLogica.Col
import com.castv.app.ColeccionesLogica.Entrada
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [COLECCIONES-1] Nombres, límites y altas y bajas de las colecciones. */
class ColeccionesLogicaTest {
    @Test fun nombreLimpioYCorto() {
        assertEquals("Cine en familia", ColeccionesLogica.limpiarNombre("  Cine en familia \n"))
        assertEquals("a b", ColeccionesLogica.limpiarNombre("a\"b".replace("\"", " ")))
        assertEquals(ColeccionesLogica.MAX_NOMBRE, ColeccionesLogica.limpiarNombre("x".repeat(100)).length)
        assertEquals("", ColeccionesLogica.limpiarNombre("  \"\" "))
    }

    @Test fun crearNoRepiteNiPasaDelMaximo() {
        val l = ArrayList<Col>()
        assertTrue(ColeccionesLogica.crearEn(l, "Cine"))
        assertFalse(ColeccionesLogica.crearEn(l, "cine"))
        assertFalse(ColeccionesLogica.crearEn(l, "   "))
        for (i in 1 until ColeccionesLogica.MAX_COL) assertTrue(ColeccionesLogica.crearEn(l, "C$i"))
        assertFalse(ColeccionesLogica.crearEn(l, "Una más"))
    }

    @Test fun anadirYQuitar() {
        val l = ArrayList<Col>()
        ColeccionesLogica.crearEn(l, "Cine")
        val e = Entrada('v', "v|peli.mp4|100", "Peli")
        assertEquals(0, ColeccionesLogica.anadirEn(l, "Cine", e))
        assertEquals(1, ColeccionesLogica.anadirEn(l, "Cine", e))
        assertEquals(3, ColeccionesLogica.anadirEn(l, "No existe", e))
        assertTrue(ColeccionesLogica.contiene(l, "Cine", 'v', "v|peli.mp4|100"))
        assertFalse(ColeccionesLogica.contiene(l, "Cine", 'a', "v|peli.mp4|100"))
        assertTrue(ColeccionesLogica.quitarEn(l, "Cine", 'v', "v|peli.mp4|100"))
        assertFalse(ColeccionesLogica.quitarEn(l, "Cine", 'v', "v|peli.mp4|100"))
    }

    @Test fun coleccionLlena() {
        val l = ArrayList<Col>()
        ColeccionesLogica.crearEn(l, "Todo")
        for (i in 0 until ColeccionesLogica.MAX_ENT) assertEquals(0, ColeccionesLogica.anadirEn(l, "Todo", Entrada('a', "a|$i|1", "t$i")))
        assertEquals(2, ColeccionesLogica.anadirEn(l, "Todo", Entrada('a', "a|extra|1", "x")))
    }

    @Test fun renombrarYBorrar() {
        val l = ArrayList<Col>()
        ColeccionesLogica.crearEn(l, "Uno"); ColeccionesLogica.crearEn(l, "Dos")
        assertFalse(ColeccionesLogica.renombrarEn(l, "Uno", "dos"))
        assertTrue(ColeccionesLogica.renombrarEn(l, "Uno", "UNO"))
        assertTrue(ColeccionesLogica.renombrarEn(l, "UNO", "Tres"))
        assertFalse(ColeccionesLogica.renombrarEn(l, "Nada", "Cuatro"))
        assertTrue(ColeccionesLogica.borrarEn(l, "Tres"))
        assertEquals(1, l.size)
    }

    @Test fun textoDeCuenta() {
        assertEquals("Vacía", ColeccionesLogica.cuentaTexto(0))
        assertEquals("1 elemento", ColeccionesLogica.cuentaTexto(1))
        assertEquals("5 elementos", ColeccionesLogica.cuentaTexto(5))
    }
}
