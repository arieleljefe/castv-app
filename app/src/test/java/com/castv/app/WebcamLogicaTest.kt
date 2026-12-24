package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WebcamLogicaTest {
    @Test fun rutas() {
        assertEquals(WebcamLogica.Ruta.PAGINA, WebcamLogica.ruta("GET /123456 HTTP/1.1", "123456"))
        assertEquals(WebcamLogica.Ruta.VIDEO, WebcamLogica.ruta("GET /123456/video HTTP/1.1", "123456"))
        assertEquals(WebcamLogica.Ruta.MALA, WebcamLogica.ruta("GET /000000/video HTTP/1.1", "123456"))
        assertEquals(WebcamLogica.Ruta.OTRA, WebcamLogica.ruta("GET /favicon.ico HTTP/1.1", "123456"))
        assertEquals(WebcamLogica.Ruta.OTRA, WebcamLogica.ruta("POST /123456 HTTP/1.1", "123456"))
    }

    @Test fun audioYCabecera() {
        assertEquals(WebcamLogica.Ruta.AUDIO, WebcamLogica.ruta("GET /123456/audio HTTP/1.1", "123456"))
        val c = WebcamLogica.cabeceraWav(44100)
        assertEquals(44, c.size)
        assertEquals("RIFF", String(c, 0, 4))
        assertEquals("data", String(c, 36, 4))
    }

    @Test fun tamanoCercano() {
        val t = listOf(320 to 240, 1280 to 720, 4000 to 3000)
        assertEquals(1, WebcamLogica.tamano(t, 1920, 1080))
        assertEquals(-1, WebcamLogica.tamano(emptyList(), 640, 480))
    }

    @Test fun convierteConRelleno() {
        val y = byteArrayOf(1, 2, 0, 3, 4, 0)
        val salida = ByteArray(6)
        WebcamLogica.nv21(2, 2, y, 3, byteArrayOf(5), byteArrayOf(6), 2, 2, salida)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 6, 5), salida)
    }
}
