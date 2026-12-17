package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemasTest {
    private val gatos = listOf("gatos", "maullido", "bigotes", "felino", "cazar", "ratones", "pelaje", "garras")
    private val volcanes = listOf("volcanes", "magma", "erupcion", "ceniza", "lava", "crater", "tectonicas", "placas")

    /** Frase de 8 palabras del vocabulario, en otro orden en cada línea. */
    private fun linea(i: Int, vocab: List<String>): Temas.Linea {
        val ws = ArrayList<String>()
        for (k in 0 until vocab.size) ws.add(vocab[(i * 3 + k) % vocab.size])
        return Temas.Linea(i * 5_000L, ws.joinToString(" "))
    }

    private fun dosTemas(): List<Temas.Linea> {
        val l = ArrayList<Temas.Linea>()
        for (i in 0 until 240) l.add(linea(i, if (i < 120) gatos else volcanes))
        return l
    }

    @Test fun cortaDondeCambiaElTema() {
        val t = Temas.calcular(dosTemas())
        assertEquals(2, t.size)
        assertEquals(0L, t[0].startMs)
        assertTrue(Math.abs(t[1].startMs - 600_000L) <= 60_000L)
        assertTrue(gatos.any { t[0].titulo.lowercase().contains(it) })
        assertTrue(volcanes.any { t[1].titulo.lowercase().contains(it) })
    }

    @Test fun unSoloTemaSiNoCambia() {
        val l = ArrayList<Temas.Linea>()
        for (i in 0 until 240) l.add(linea(i, gatos))
        val t = Temas.calcular(l)
        assertEquals(1, t.size)
        assertEquals(0L, t[0].startMs)
    }

    @Test fun pocoTextoNoDaTemas() {
        val corto = ArrayList<Temas.Linea>()
        for (i in 0 until 40) corto.add(linea(i, gatos).let { Temas.Linea(i * 4_000L, it.text) })   // 2,6 min
        assertTrue(Temas.calcular(corto).isEmpty())
        val pocas = ArrayList<Temas.Linea>()
        for (i in 0 until 10) pocas.add(Temas.Linea(i * 120_000L, linea(i, gatos).text))
        assertTrue(Temas.calcular(pocas).isEmpty())
        assertTrue(Temas.calcular(emptyList()).isEmpty())
    }

    @Test fun nuncaMasDelTopeYEnOrden() {
        val l = ArrayList<Temas.Linea>()
        for (i in 0 until 504) {
            val tema = i / 36
            val v = ArrayList<String>()
            for (k in 0 until 8) v.add("pal" + ('a' + tema) + ('a' + k) + "zz")
            l.add(linea(i, v))
        }
        val t = Temas.calcular(l)
        assertTrue(t.size >= 2 && t.size <= Temas.MAX_TEMAS)
        for (i in 1 until t.size) assertTrue(t[i].startMs > t[i - 1].startMs)
    }

    @Test fun elResumenSonFrasesDelVideo() {
        val l = dosTemas()
        val originales = l.map { it.text.trim() }.toSet()
        val t = Temas.calcular(l)
        for (tema in t) {
            assertTrue(tema.resumen.size <= 2)
            for (f in tema.resumen) assertTrue(f in originales)
        }
    }

    @Test fun lasLineasDesordenadasDanLoMismo() {
        val a = Temas.calcular(dosTemas())
        val b = Temas.calcular(dosTemas().reversed())
        assertEquals(a.map { it.startMs }, b.map { it.startMs })
    }
}
