package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceptorLogicaTest {
    @Test fun leeLaDireccionEscapada() {
        val x = "<u:SetAVTransportURI><CurrentURI>http://a/v.mp4?x=1&amp;y=2</CurrentURI></u:SetAVTransportURI>"
        assertEquals("http://a/v.mp4?x=1&y=2", ReceptorLogica.valor(x, "CurrentURI"))
    }

    @Test fun soloHttp() {
        assertTrue(ReceptorLogica.seguro("http://a/b"))
        assertFalse(ReceptorLogica.seguro("file:///sdcard/a"))
    }

    @Test fun tiempos() {
        assertEquals("1:02:03", ReceptorLogica.reloj(3_723_000))
        assertEquals(3_723_000, ReceptorLogica.milis("01:02:03.500"))
        assertEquals(null, ReceptorLogica.milis("abc"))
    }

    @Test fun descripcionDeServicio() {
        assertTrue(ReceptorLogica.scpd("ConnectionManager").contains("<name>GetProtocolInfo</name>"))
    }
}
