package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexLogicaTest {

    private val P = PlexLogica

    @Test fun elTipoSeArmaYSeLee() {
        val t = P.tipo(true, "plex/")
        assertEquals("px|s|/plex", t)
        assertTrue(P.esPx(t))
        assertTrue(P.https(t))
        assertEquals("/plex", P.ruta(t))
        assertFalse(P.https(P.tipo(false, "")))
    }

    @Test fun otrosTiposNoSonPlex() {
        assertFalse(P.esPx("ftp"))
        assertFalse(P.esPx("smb"))
        assertFalse(P.esPx("jf|s|j|"))
        assertFalse(P.esPx("dav|s|/x"))
    }

    @Test fun laDireccionSeArma() {
        assertEquals("http://10.0.0.5:32400", P.baseUrl("10.0.0.5", 32400, "px|p|"))
        assertEquals("https://h:443/plex", P.baseUrl("h", 443, "px|s|/plex"))
    }

    @Test fun losEpisodiosLlevanNumero() {
        assertEquals("03 · Final", P.nombre("episode", "Final", 3, null))
        assertEquals("Final", P.nombre("episode", "Final", null, null))
        assertEquals("Final", P.nombre("episode", "Final", 0, null))
        assertEquals("07 · Tema", P.nombre("track", "Tema", 7, null))
    }

    @Test fun laPeliculaLlevaAnio() {
        assertEquals("Dune (2021)", P.nombre("movie", "Dune", null, 2021))
        assertEquals("Dune", P.nombre("movie", "Dune", null, null))
        assertEquals("A-B (2020)", P.nombre("movie", "A/B", null, 2020))
    }

    @Test fun carpetasYReproducibles() {
        assertTrue(P.esCarpeta("show"))
        assertTrue(P.esCarpeta("season"))
        assertTrue(P.esCarpeta("album"))
        assertFalse(P.esCarpeta("movie"))
        assertTrue(P.esReproducible("movie"))
        assertTrue(P.esReproducible("track"))
        assertFalse(P.esReproducible("photo"))
        assertFalse(P.esReproducible("show"))
    }

    @Test fun laMemoriaLigaRutaYElemento() {
        P.vaciar()
        assertNull(P.buscar("http://h:1/Cine/a.mkv"))
        P.recordar("http://h:1/Cine/a.mkv", PlexLogica.Ref("12", "/library/parts/5/1/file.mkv", 99L, false, "movie"))
        val r = P.buscar("http://h:1/Cine/a.mkv")
        assertNotNull(r)
        assertEquals("/library/parts/5/1/file.mkv", r!!.parte)
        assertEquals(99L, r.size)
        P.vaciar()
        assertNull(P.buscar("http://h:1/Cine/a.mkv"))
    }
}
