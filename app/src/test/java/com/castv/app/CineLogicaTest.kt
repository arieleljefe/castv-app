package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CineLogicaTest {
    @Test fun pelicula() {
        val n = CineLogica.leer("Blade.Runner.2049.2017.1080p.BluRay.mkv")
        assertEquals("Blade Runner 2049", n.titulo)
        assertEquals(2017, n.anio)
    }

    @Test fun episodio() {
        val n = CineLogica.leer("La_Casa_S02E05_720p.mp4")
        assertEquals("La Casa", n.titulo)
        assertEquals(2, n.temporada)
        assertEquals(5, n.episodio)
    }

    @Test fun tituloQueEsUnAnio() {
        assertEquals("1917", CineLogica.leer("1917 (2019).mp4").titulo)
        assertEquals("2012", CineLogica.leer("2012.mp4").titulo)
    }

    @Test fun resultadosConElAnioPrimero() {
        val j = """{"results":[{"media_type":"person","id":1},{"media_type":"movie","id":2,"title":"A","release_date":"1990-01-01"},{"media_type":"movie","id":3,"title":"B","release_date":"2001-01-01"}]}"""
        assertEquals(listOf(3, 2), CineLogica.hallados(j, false, 2001).map { it.id })
    }
}
