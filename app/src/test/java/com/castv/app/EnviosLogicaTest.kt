package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [INTERFAZ-3] Textos de las tarjetas de «Últimos envíos a la TV». */
class EnviosLogicaTest {
    private val ahora = 1_000_000_000L

    @Test fun sitioSinWwwNiClave() {
        assertEquals("youtube.com", EnviosLogica.sitio("https://www.youtube.com/watch?v=abc"))
        assertEquals("canal.tv", EnviosLogica.sitio("http://usuario:clave@canal.tv:8080/live.m3u8"))
        assertEquals("", EnviosLogica.sitio("esto no es un enlace"))
    }

    @Test fun detalleDeUnEnlace() {
        val e = SendHistory.Sent(SendHistory.KIND_LINK, "https://www.pluto.tv/live", "Pluto", 0L, ahora - 5 * 60_000L)
        assertEquals("pluto.tv · hace 5 min", EnviosLogica.detalle(e, ahora))
        assertEquals("🌐", EnviosLogica.emoji(e))
    }

    @Test fun detalleDeArchivosDelTelefono() {
        val v = SendHistory.Sent(SendHistory.KIND_VIDEO, "", "Boda", 7L, ahora - 3 * 3_600_000L)
        val m = SendHistory.Sent(SendHistory.KIND_MUSIC, "", "Canción", 8L, ahora - 2 * 86_400_000L)
        assertEquals("Video del teléfono · hace 3 h", EnviosLogica.detalle(v, ahora))
        assertEquals("Música del teléfono · hace 2 d", EnviosLogica.detalle(m, ahora))
        assertEquals("🎬", EnviosLogica.emoji(v))
        assertEquals("🎵", EnviosLogica.emoji(m))
    }

    @Test fun sinFechaSoloElOrigen() {
        val e = SendHistory.Sent(SendHistory.KIND_VIDEO, "", "Viejo", 1L, 0L)
        assertEquals("Video del teléfono", EnviosLogica.detalle(e, ahora))
        val sinSitio = SendHistory.Sent(SendHistory.KIND_LINK, "???", "x", 0L, 0L)
        assertEquals("Enlace", EnviosLogica.detalle(sinSitio, ahora))
    }
}
