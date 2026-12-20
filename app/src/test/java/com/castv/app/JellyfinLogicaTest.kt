package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinLogicaTest {

    private val L = JellyfinLogica

    @Test fun elTipoSeArmaYSeLee() {
        val t = L.tipo(true, false, "jellyfin/")
        assertEquals("jf|s|j|/jellyfin", t)
        assertTrue(L.esJf(t))
        assertTrue(L.https(t))
        assertFalse(L.esEmby(t))
        assertEquals("/jellyfin", L.ruta(t))
        val e = L.tipo(false, true, "")
        assertEquals("jf|p|e|", e)
        assertTrue(L.esEmby(e))
        assertFalse(L.https(e))
        assertEquals("", L.ruta(e))
        assertFalse(L.esJf("smb"))
        assertFalse(L.esJf("ftp"))
        assertFalse(L.esJf("dav|s|/x"))
    }

    @Test fun laDireccionBaseLlevaEmbyAparte() {
        assertEquals("http://192.168.1.5:8096", L.baseUrl("192.168.1.5", 8096, L.tipo(false, false, "")))
        assertEquals("http://192.168.1.5:8096/emby", L.baseUrl("192.168.1.5", 8096, L.tipo(false, true, "")))
        assertEquals("https://casa.net:443/jf", L.baseUrl("casa.net", 443, L.tipo(true, false, "/jf")))
        assertEquals("https://casa.net:443/jf/emby", L.baseUrl("casa.net", 443, L.tipo(true, true, "/jf")))
    }

    @Test fun laCabeceraLlevaElTokenSoloConSesion() {
        assertTrue(L.cabecera(null).startsWith("MediaBrowser Client=\"CASTV\""))
        assertFalse(L.cabecera(null).contains("Token"))
        assertTrue(L.cabecera("abc").endsWith(", Token=\"abc\""))
    }

    @Test fun losNombresSeArmanPorTipo() {
        assertEquals("03 · La cena", L.nombre("Episode", "La cena", 3, null))
        assertEquals("La cena", L.nombre("Episode", "La cena", null, null))
        assertEquals("Dune (2021)", L.nombre("Movie", "Dune", null, 2021))
        assertEquals("Dune", L.nombre("Movie", "Dune", null, null))
        assertEquals("AC-DC", L.nombre("Audio", "AC/DC", 5, 1980))
        assertEquals("Sin nombre", L.nombre("Movie", "  ", null, null))
    }

    @Test fun laExtensionSaleDelContenedor() {
        assertEquals("mkv", L.extDe("matroska,webm", false))
        assertEquals("mp4", L.extDe("MP4", false))
        assertEquals("ts", L.extDe("mpegts", false))
        assertEquals("mkv", L.extDe(null, false))
        assertEquals("mkv", L.extDe("wmv", false))
        assertEquals("mp3", L.extDe("", true))
        assertEquals("flac", L.extDe("flac", true))
        assertTrue(EquipoShare.esMedio("a." + L.extDe("loquesea", false)))
    }

    @Test fun losNombresRepetidosSeDiferencian() {
        assertEquals(listOf("A.mkv", "B.mkv", "a (2).mkv", "A (3).mkv"), L.unicos(listOf("A.mkv", "B.mkv", "a.mkv", "A.mkv")))
        assertEquals(listOf("Temporada 1", "Temporada 1 (2)"), L.unicos(listOf("Temporada 1", "Temporada 1")))
    }

    @Test fun quePuedeVerseYQueSeAbre() {
        assertTrue(L.esCarpeta("Series", false))
        assertTrue(L.esCarpeta("Algo", true))
        assertFalse(L.esCarpeta("Movie", false))
        assertTrue(L.esReproducible("Episode"))
        assertTrue(L.esReproducible("Audio"))
        assertFalse(L.esReproducible("Photo"))
        assertEquals("IndexNumber,SortName", L.orden("Series"))
        assertEquals("IndexNumber,SortName", L.orden("Season"))
        assertEquals("SortName", L.orden("CollectionFolder"))
    }

    @Test fun laRutaDelFlujoPideElOriginal() {
        assertEquals("/Videos/abc/stream?static=true&MediaSourceId=xyz", L.rutaFlujo("abc", "xyz", false))
        assertEquals("/Audio/abc/stream?static=true&MediaSourceId=abc", L.rutaFlujo("abc", "abc", true))
    }

    @Test fun laMemoriaRecuerdaLasRutas() {
        L.vaciar()
        assertNull(L.buscar("http://h:1/Cine/a.mkv"))
        L.recordar("http://h:1/Cine/a.mkv", JellyfinLogica.Ref("id1", "src1", 99L, false, "Movie"))
        val r = L.buscar("http://h:1/Cine/a.mkv")
        assertNotNull(r)
        assertEquals("id1", r!!.id)
        assertEquals("src1", r.fuente)
        assertEquals(99L, r.size)
        assertNull(L.buscar("http://h:1/Cine/b.mkv"))
        L.vaciar()
        assertNull(L.buscar("http://h:1/Cine/a.mkv"))
    }

    @Test fun laSumaDeLaClaveEsEstable() {
        assertEquals(L.sha256("clave"), L.sha256("clave"))
        assertFalse(L.sha256("clave") == L.sha256("Clave"))
        assertEquals(64, L.sha256("x").length)
    }
}
