package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ENCENDER-TV-1] La parte pura de encender la TV al enviar: qué camino tiene cada TV, cuándo un Roku está dormido, leer las MAC y el texto de estado. */
class TvEncenderTest {

    @Test fun caminoPorTv() {
        assertEquals(TvEncender.Camino.ROKU, TvEncender.caminoDe(TvLista.Via.ROKU))
        assertEquals(TvEncender.Camino.WOL, TvEncender.caminoDe(TvLista.Via.DLNA))
        assertEquals(TvEncender.Camino.WOL, TvEncender.caminoDe(TvLista.Via.LG))
        assertEquals(TvEncender.Camino.WOL, TvEncender.caminoDe(TvLista.Via.SAMSUNG))
        assertEquals(TvEncender.Camino.CEC, TvEncender.caminoDe(TvLista.Via.CAST))
        assertEquals(TvEncender.Camino.NINGUNO, TvEncender.caminoDe(TvLista.Via.WEB))
        assertEquals(TvEncender.Camino.NINGUNO, TvEncender.caminoDe(TvLista.Via.AIRPLAY))
    }

    @Test fun rokuDormido() {
        assertTrue(TvEncender.rokuDormido("Ready"))
        assertTrue(TvEncender.rokuDormido(" DisplayOff "))
        assertFalse(TvEncender.rokuDormido("PowerOn"))
        assertFalse(TvEncender.rokuDormido(""))
    }

    @Test fun leeVariasMac() {
        assertEquals(listOf("aa:bb:cc:dd:ee:ff", "11:22:33:44:55:66"), TvEncender.leerMacs("AA:BB:CC:DD:EE:FF, 11-22-33-44-55-66"))
        assertEquals(listOf("aa:bb:cc:dd:ee:ff"), TvEncender.leerMacs("aabbccddeeff; AA:BB:CC:DD:EE:FF"))
        assertEquals(emptyList<String>(), TvEncender.leerMacs("  "))
        assertNull(TvEncender.leerMacs("AA:BB:CC:DD:EE:FF, nada"))
        assertNull(TvEncender.leerMacs("12:34"))
    }

    @Test fun textoDeEstado() {
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.WOL, true, true).contains("Se enciende sola"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.WOL, false, true).contains("falta su MAC"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.WOL, true, false).contains("apagado"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.ROKU, false, true).contains("falta su MAC"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.ROKU, true, true).contains("Se enciende sola"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.CEC, false, true).contains("HDMI-CEC"))
        assertTrue(TvEncender.estadoDe(TvEncender.Camino.NINGUNO, false, true).contains("Sin encendido"))
    }
}
