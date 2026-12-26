package com.castv.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CasaRemotaTest {
    @Test fun codigoYBloqueo() {
        CasaRemota.encender(0)
        val k = CasaRemota.entrar(CasaRemota.codigoActual(), 1)
        assertNotNull(k)
        assertTrue(CasaRemota.vale(k!!, 1))
        repeat(10) { assertNull(CasaRemota.entrar("x", 1)) }
        assertFalse(CasaRemota.vale(k, 1))
    }

    @Test fun indiceConMusica() {
        val v = MediaItem(1, "a<b.mkv", "", false)
        val m = MediaItem(2, "tema.mp3", "", true, artist = "Ana")
        val h = CasaRemota.indice("abc", listOf(v), listOf(m))
        assertTrue(h.contains("/casa/abc/v/1.mkv"))
        assertTrue(h.contains("a&lt;b.mkv"))
        assertTrue(h.contains("/casa/abc/m/2.mp3"))
        assertTrue(h.contains("tema · Ana"))
        assertFalse(CasaRemota.indice("abc", listOf(v), emptyList()).contains("<audio"))
    }

    @Test fun direcciones() {
        assertTrue(CasaRemota.permitida("100.101.1.2"))
        assertTrue(CasaRemota.permitida("192.168.1.9"))
        assertFalse(CasaRemota.permitida("8.8.8.8"))
    }
}
