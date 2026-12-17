package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JuegosPcTest {
    @Test
    fun leeNombreYEstado() {
        val xml = "<root><hostname>Sala</hostname><state>SUNSHINE_SERVER_BUSY</state></root>"
        assertEquals(JuegosPc.Pc("Sala", true), JuegosPc.leer(xml))
    }

    @Test
    fun ignoraOtrasRespuestas() {
        assertNull(JuegosPc.leer("<html>router</html>"))
    }
}
