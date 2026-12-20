package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavLogicaTest {

    private val W = WebDavLogica

    @Test fun elTipoSeArmaYSeLee() {
        val t = W.tipo(true, "remote.php/dav/files/ana/")
        assertEquals("dav|s|/remote.php/dav/files/ana", t)
        assertTrue(W.esDav(t))
        assertTrue(W.https(t))
        assertEquals("/remote.php/dav/files/ana", W.ruta(t))
        assertFalse(W.esDav("smb"))
        assertFalse(W.esDav("ftp"))
        assertFalse(W.https(W.tipo(false, "")))
        assertEquals("", W.ruta(W.tipo(false, "  / ")))
    }

    @Test fun laDireccionBase() {
        assertEquals("https://nube.casa:443/remote.php/dav/files/ana", W.baseUrl("nube.casa", 443, W.tipo(true, "/remote.php/dav/files/ana")))
        assertEquals("http://192.168.1.5:8080", W.baseUrl("192.168.1.5", 8080, W.tipo(false, "")))
    }

    @Test fun laDireccionDeUnArchivoCodificaCadaTramo() {
        val b = "https://h:443/dav"
        assertEquals("https://h:443/dav/", W.url(b, "/"))
        assertEquals("https://h:443/dav/Fotos/a%20b%C3%B1.jpg", W.url(b, "/Fotos/a bñ.jpg"))
        assertEquals("https://h:443/dav/x/", W.url(b + "/", "/x/"))
        assertEquals("https://h:443/dav/a%23b%3Fc", W.url(b, "/a#b?c"))
    }

    private val respuesta = """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:oc="http://owncloud.org/ns">
 <d:response><d:href>/remote.php/dav/files/ana/Fotos/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Fotos/zeta.txt</d:href>
  <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>120</d:getcontentlength></d:prop></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Fotos/Viaje%20a%C3%B1o/</d:href>
  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
 <d:response><d:href>/remote.php/dav/files/ana/Fotos/a+b.jpg</d:href>
  <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>2048</d:getcontentlength></d:prop></d:propstat></d:response>
</d:multistatus>"""

    @Test fun elListadoQuitaLaCarpetaPropiaYOrdena() {
        val l = W.leerListado(respuesta, "/remote.php/dav/files/ana", "/Fotos")
        assertEquals(listOf("Viaje año", "a+b.jpg", "zeta.txt"), l.map { it.nombre })
        assertTrue(l[0].carpeta)
        assertEquals(0L, l[0].peso)
        assertEquals(2048L, l[1].peso)
        assertEquals(120L, l[2].peso)
    }

    @Test fun elListadoDeLaRaizNoIncluyeLaRaiz() {
        val x = """<d:multistatus xmlns:d="DAV:">
 <d:response><d:href>/dav/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
 <d:response><d:href>/dav/a.txt</d:href><d:propstat><d:prop><d:getcontentlength>5</d:getcontentlength></d:prop></d:propstat></d:response>
</d:multistatus>"""
        val l = W.leerListado(x, "/dav", "/")
        assertEquals(1, l.size)
        assertEquals("a.txt", l[0].nombre)
    }

    @Test fun conUnaDireccionCompletaEnElHref() {
        val x = """<d:multistatus xmlns:d="DAV:">
 <d:response><d:href>https://h/dav/c/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
 <d:response><d:href>https://h/dav/c/f.txt</d:href><d:propstat><d:prop><d:getcontentlength>7</d:getcontentlength></d:prop></d:propstat></d:response>
</d:multistatus>"""
        val l = W.leerListado(x, "/dav", "/c")
        assertEquals(listOf("f.txt"), l.map { it.nombre })
    }

    @Test fun elPesoDeUnArchivo() {
        val x = """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/a</d:href><d:propstat><d:prop><d:getcontentlength> 42 </d:getcontentlength></d:prop></d:propstat></d:response></d:multistatus>"""
        assertEquals(42L, W.leerPeso(x))
        assertEquals(-1L, W.leerPeso("no es xml"))
        assertEquals(-1L, W.leerPeso("<d:multistatus xmlns:d=\"DAV:\"/>"))
    }

    @Test fun unXmlConDoctypeSeRechaza() {
        val malo = "<?xml version=\"1.0\"?><!DOCTYPE x [<!ENTITY e \"a\">]><d:multistatus xmlns:d=\"DAV:\"/>"
        assertEquals(-1L, W.leerPeso(malo))
    }
}
