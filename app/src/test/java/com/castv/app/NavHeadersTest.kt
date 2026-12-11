package com.castv.app

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [TESTS-3] Cabeceras que el relay repite del navegador (NAV-TV-2): solo al mismo sitio y sin Android. */
class NavHeadersTest {
    private fun conn(url: String): HttpURLConnection = URL(url).openConnection() as HttpURLConnection

    @Test fun sitioSimple() {
        assertEquals("sitio.com", NavHeaders.site("https://sitio.com/x"))
        assertEquals("sitio.com", NavHeaders.site("https://cdn.sitio.com/a.mp4"))
        assertEquals("sitio.com", NavHeaders.site("https://a.b.c.SITIO.com/a.mp4?x=1"))
        assertEquals("localhost", NavHeaders.site("http://localhost:8080/v"))
    }

    @Test fun sitioConDominioDePais() {
        assertEquals("sitio.co.uk", NavHeaders.site("https://www.sitio.co.uk/x"))
        assertEquals("sitio.com.mx", NavHeaders.site("https://cdn.sitio.com.mx/x"))
    }

    @Test fun unaIpSeDejaEntera() {
        assertEquals("192.168.1.5", NavHeaders.site("http://192.168.1.5:8080/video"))
    }

    @Test fun direccionesInvalidasDanNull() {
        assertNull(NavHeaders.site(null))
        assertNull(NavHeaders.site(""))
        assertNull(NavHeaders.site("sitio.com/sin-esquema"))
        assertNull(NavHeaders.site("no es una direccion"))
    }

    @Test fun repiteLasCabecerasSoloAlMismoSitio() {
        val video = "https://cdn.sitio.com/v/1.mp4"
        NavHeaders.noteSeen(video, "https://player.sitio.com/embed/1", "https://player.sitio.com")
        NavHeaders.register(video, "https://sitio.com/ver/1", "UA-Prueba")

        val mismo = conn("https://cdn.sitio.com/v/1.mp4")
        NavHeaders.apply(mismo, "https://cdn.sitio.com/v/1.mp4")
        assertEquals("https://player.sitio.com/embed/1", mismo.getRequestProperty("Referer"))
        // Origin no se comprueba: la JVM de escritorio lo trata como cabecera restringida (Android no)
        assertEquals("UA-Prueba", mismo.getRequestProperty("User-Agent"))

        val hermano = conn("https://otro.sitio.com/trozo.ts")
        NavHeaders.apply(hermano, "https://otro.sitio.com/trozo.ts")
        assertEquals("UA-Prueba", hermano.getRequestProperty("User-Agent"))

        // El reproductor (Referer) también cuenta como el mismo sitio
        val reproductor = conn("https://player.sitio.com/key")
        NavHeaders.apply(reproductor, "https://player.sitio.com/key")
        assertEquals("UA-Prueba", reproductor.getRequestProperty("User-Agent"))

        val ajeno = conn("https://publicidad.ejemplo.net/a.mp4")
        NavHeaders.apply(ajeno, "https://publicidad.ejemplo.net/a.mp4")
        assertNull(ajeno.getRequestProperty("Referer"))
        assertNull(ajeno.getRequestProperty("Origin"))
        assertNull(ajeno.getRequestProperty("User-Agent"))
    }

    @Test fun sinRefererVistoUsaLaPagina() {
        val video = "https://cdn.otrositio.com/v/2.mp4"
        NavHeaders.register(video, "https://otrositio.com/ver/2", null)
        val c = conn(video)
        NavHeaders.apply(c, video)
        assertEquals("https://otrositio.com/ver/2", c.getRequestProperty("Referer"))
        assertNull(c.getRequestProperty("Origin"))
        assertNull(c.getRequestProperty("User-Agent"))
    }

    @Test fun descartaRefererQueNoEsHttp() {
        val video = "https://cdn.tercersitio.com/v/3.mp4"
        NavHeaders.register(video, "about:blank", "   ")
        val c = conn(video)
        NavHeaders.apply(c, video)
        assertNull(c.getRequestProperty("Referer"))
        assertNull(c.getRequestProperty("User-Agent"))
    }

    @Test fun urlNulaNoHaceNada() {
        val c = conn("https://cdn.sitio.com/v/1.mp4")
        NavHeaders.apply(c, null)
        assertNull(c.getRequestProperty("Referer"))
    }
}
