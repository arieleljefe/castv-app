package com.castv.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [HLS-OCULTO-1] Reconocer una lista HLS por su comienzo, no por la extensión del enlace. */
class HlsOcultoTest {
    @Test fun lista() {
        assertTrue(MediaServer.esInicioHls("#EXTM3U\n#EXT-X-VERSION:3"))
        assertTrue(MediaServer.esInicioHls("\uFEFF\r\n#EXTM3U"))
    }

    @Test fun noEsLista() {
        assertFalse(MediaServer.esInicioHls(""))
        assertFalse(MediaServer.esInicioHls("\u0000\u0000\u0000\u0018ftypmp42"))
        assertFalse(MediaServer.esInicioHls("<html>"))
    }
}
