package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TorrentLogicaTest {
    @Test fun magnet() {
        assertEquals("magnet:?xt=urn:btih:abc&dn=x", TorrentLogica.magnet("mira magnet:?xt=urn:btih:abc&dn=x ya"))
        assertNull(TorrentLogica.magnet("https://ejemplo.com/a.torrent"))
    }

    @Test fun piezas() {
        assertEquals(2, TorrentLogica.pieza(150, 60, 100))
        assertEquals(90, TorrentLogica.hastaFinDePieza(150, 60, 100))
    }

    @Test fun rangos() {
        assertEquals(0L to 99L, TorrentLogica.rango(null, 100))
        assertEquals(10L to 99L, TorrentLogica.rango("bytes=10-", 100))
        assertEquals(80L to 99L, TorrentLogica.rango("bytes=-20", 100))
        assertNull(TorrentLogica.rango("bytes=200-", 100))
    }

    @Test fun tipos() {
        assertEquals("video/x-matroska", TorrentLogica.mime("a.MKV"))
        assertNull(TorrentLogica.mime("leeme.txt"))
    }
}
