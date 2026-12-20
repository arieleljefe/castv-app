package com.castv.app

import com.castv.app.EtiquetasLogica.Elem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ETIQ-SUELTAS-1] Limpieza, altas, bajas y topes de las etiquetas sueltas. */
class EtiquetasLogicaTest {
    @Test fun limpiaLaEtiqueta() {
        assertEquals("familia", EtiquetasLogica.limpiar("  #familia \n"))
        assertEquals("a b", EtiquetasLogica.limpiar("a\"b".replace("\"", " ")))
        assertEquals(EtiquetasLogica.MAX_TAG, EtiquetasLogica.limpiar("x".repeat(100)).length)
        assertEquals("", EtiquetasLogica.limpiar(" # "))
    }

    @Test fun ponerCreaCambiaYQuita() {
        val l = ArrayList<Elem>()
        assertEquals(0, EtiquetasLogica.poner(l, 'v', "v|peli|1", "Peli", listOf("familia", "viaje")))
        assertEquals(listOf("familia", "viaje"), EtiquetasLogica.de(l, 'v', "v|peli|1"))
        assertEquals(0, EtiquetasLogica.poner(l, 'v', "v|peli|1", "Peli", listOf("viaje")))
        assertEquals(listOf("viaje"), EtiquetasLogica.de(l, 'v', "v|peli|1"))
        assertEquals(0, EtiquetasLogica.poner(l, 'v', "v|peli|1", "Peli", emptyList()))
        assertTrue(l.isEmpty())
    }

    @Test fun sinMayusculasNiRepetidas() {
        val l = ArrayList<Elem>()
        EtiquetasLogica.poner(l, 'a', "a|c1|1", "Cancion", listOf("Rock"))
        EtiquetasLogica.poner(l, 'a', "a|c2|1", "Otra", listOf("rock", "ROCK", "Pop"))
        assertEquals(listOf("Rock", "Pop"), EtiquetasLogica.de(l, 'a', "a|c2|1"))
        assertEquals(listOf("Pop", "Rock"), EtiquetasLogica.distintas(l))
        assertEquals(2, EtiquetasLogica.cuenta(l, "rock"))
    }

    @Test fun topes() {
        val l = ArrayList<Elem>()
        val trece = (1..13).map { "e$it" }
        assertEquals(2, EtiquetasLogica.poner(l, 'v', "v|a|1", "A", trece))
        assertTrue(l.isEmpty())
        for (i in 0 until EtiquetasLogica.MAX_ELEM) l.add(Elem('l', "http://x/$i", "t", arrayListOf("t")))
        assertEquals(3, EtiquetasLogica.poner(l, 'v', "v|nuevo|1", "N", listOf("t")))
        assertEquals(0, EtiquetasLogica.poner(l, 'l', "http://x/0", "t", listOf("t", "otra")))
    }

    @Test fun demasiadasDistintas() {
        val l = ArrayList<Elem>()
        for (i in 0 until EtiquetasLogica.MAX_DISTINTAS) assertEquals(0, EtiquetasLogica.poner(l, 'f', "f|$i", "f", listOf("e$i")))
        assertEquals(4, EtiquetasLogica.poner(l, 'f', "f|extra", "f", listOf("una nueva")))
        assertEquals(0, EtiquetasLogica.poner(l, 'f', "f|extra", "f", listOf("e1")))
    }

    @Test fun quitarUnaEtiquetaDeTodo() {
        val l = ArrayList<Elem>()
        EtiquetasLogica.poner(l, 'v', "v|1", "Uno", listOf("x", "y"))
        EtiquetasLogica.poner(l, 'c', "http://c", "Canal", listOf("X"))
        assertEquals(2, EtiquetasLogica.quitarEtiqueta(l, "x"))
        assertEquals(1, l.size)
        assertEquals(listOf("y"), EtiquetasLogica.de(l, 'v', "v|1"))
        assertEquals(0, EtiquetasLogica.quitarEtiqueta(l, "nada"))
    }

    @Test fun quitarDeUnElemento() {
        val l = ArrayList<Elem>()
        EtiquetasLogica.poner(l, 'v', "v|1", "Uno", listOf("x"))
        EtiquetasLogica.poner(l, 'a', "a|1", "Dos", listOf("x"))
        assertTrue(EtiquetasLogica.quitarDe(l, 'v', "v|1", "X"))
        assertFalse(EtiquetasLogica.quitarDe(l, 'v', "v|1", "x"))
        assertEquals(1, EtiquetasLogica.con(l, "x").size)
    }
}
