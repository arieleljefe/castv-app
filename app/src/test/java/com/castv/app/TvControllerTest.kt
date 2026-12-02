package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [PRUEBAS-1] Partes puras de TvController (leer las respuestas UPnP de la TV y escapar XML), sin red ni Android. */
class TvControllerTest {
    @Test fun leeLaHoraDeLaTv() {
        assertEquals(65, TvController.parseTime("0:01:05"))
        assertEquals(3600, TvController.parseTime("1:00:00.500"))
        assertEquals(65, TvController.parseTime(" 0:01:05 "))
        assertEquals(-1, TvController.parseTime("NOT_IMPLEMENTED"))
        assertEquals(-1, TvController.parseTime("0:xx:05"))
        assertEquals(-1, TvController.parseTime(""))
        assertEquals(-1, TvController.parseTime(null))
    }

    @Test fun sacaUnaEtiquetaDeLaRespuesta() {
        val body = "<s:Body><u:GetVolumeResponse><CurrentVolume>25</CurrentVolume></u:GetVolumeResponse></s:Body>"
        assertEquals("25", TvController.tag(body, "CurrentVolume"))
        assertEquals("25", TvController.tag(body, "currentvolume"))
        assertNull(TvController.tag(body, "RelTime"))
        assertEquals("", TvController.tag("<RelTime></RelTime>", "RelTime"))
    }

    @Test fun escapaElXml() {
        assertEquals("a&lt;b&gt;&amp;&quot;&apos;", TvController.xmlEscape("a<b>&\"'"))
        assertEquals("sin cambios", TvController.xmlEscape("sin cambios"))
    }

    @Test fun leeElNombreDeLaTv() {
        assertEquals("Sala TV", TvController.friendlyOf("<root><device><friendlyName>  Sala TV </friendlyName></device></root>"))
        assertNull(TvController.friendlyOf("<friendlyName>   </friendlyName>"))
        assertNull(TvController.friendlyOf("<root></root>"))
    }
}
