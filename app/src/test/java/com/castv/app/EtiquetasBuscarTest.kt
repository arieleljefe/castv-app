package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [FILTRO-BUSCAR-1] Las claves y el mapa de etiquetas que usa «Buscar en todo» (sin Android). */
class EtiquetasBuscarTest {
    @Test fun claveUneTipoYReferencia() {
        assertEquals("v|abc", EtiquetasLogica.clave('v', "abc"))
        assertEquals("c|http://x/y", EtiquetasLogica.clave('c', "http://x/y"))
    }

    @Test fun mapaDeVacioEsVacio() {
        assertTrue(EtiquetasLogica.mapa(emptyList()).isEmpty())
    }

    @Test fun mapaGuardaLasEtiquetasDeCadaElemento() {
        val es = ArrayList<EtiquetasLogica.Elem>()
        assertEquals(0, EtiquetasLogica.poner(es, 'v', "uno", "Uno", listOf("familia", "viaje")))
        assertEquals(0, EtiquetasLogica.poner(es, 'a', "dos", "Dos", listOf("Familia")))
        val m = EtiquetasLogica.mapa(es)
        assertEquals(2, m.size)
        assertEquals(listOf("familia", "viaje"), m["v|uno"])
        assertEquals(listOf("familia"), m["a|dos"])
    }

    @Test fun mismaReferenciaDeOtroTipoNoSeMezcla() {
        val es = ArrayList<EtiquetasLogica.Elem>()
        EtiquetasLogica.poner(es, 'v', "x", "V", listOf("a"))
        EtiquetasLogica.poner(es, 'a', "x", "A", listOf("b"))
        val m = EtiquetasLogica.mapa(es)
        assertEquals(listOf("a"), m["v|x"])
        assertEquals(listOf("b"), m["a|x"])
        assertNull(m["c|x"])
    }

    @Test fun mapaYaNoTieneLoQuePerdioTodasSusEtiquetas() {
        val es = ArrayList<EtiquetasLogica.Elem>()
        EtiquetasLogica.poner(es, 'v', "uno", "Uno", listOf("familia"))
        EtiquetasLogica.quitarEtiqueta(es, "familia")
        assertNull(EtiquetasLogica.mapa(es)["v|uno"])
    }
}
