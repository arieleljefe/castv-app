package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ROKU-RECEPTOR-5] Partes puras: la dirección del espejo para el Roku y el texto de la lista HLS en vivo. */
class MirrorHlsTest {
    @Test fun espejoAHls_cambiaSoloLaRuta() {
        assertEquals("http://192.168.1.5:8001/mirror/pantalla.m3u8", RokuEcp.espejoAHls("http://192.168.1.5:8001/mirror/pantalla.ts"))
    }

    @Test fun espejoAHls_noEsEspejo() {
        assertNull(RokuEcp.espejoAHls("http://192.168.1.5:8001/live/abc.ts"))
    }

    @Test fun lista_ventanaYDuraciones() {
        val t = MirrorHls.listaTexto(listOf(Pair(7L, 1000L), Pair(8L, 1040L), Pair(9L, 980L)))
        assertTrue(t.startsWith("#EXTM3U\n#EXT-X-VERSION:3\n"))
        assertTrue(t.contains("#EXT-X-TARGETDURATION:2\n"))
        assertTrue(t.contains("#EXT-X-MEDIA-SEQUENCE:7\n"))
        assertTrue(t.contains("#EXTINF:1.040,\nseg/8.ts\n"))
        assertTrue(!t.contains("ENDLIST"))
    }

    @Test fun lista_objetivoSubeSiUnSegmentoDuraMas() {
        val t = MirrorHls.listaTexto(listOf(Pair(1L, 2600L), Pair(2L, 1000L)))
        assertTrue(t.contains("#EXT-X-TARGETDURATION:3\n"))
    }
}
