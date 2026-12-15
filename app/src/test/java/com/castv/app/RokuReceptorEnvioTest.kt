package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [ROKU-RECEPTOR-3] Partes puras del envío al receptor CASTV del Roku y del aviso de fotogramas, sin red ni Android. */
class RokuReceptorEnvioTest {
    @Test fun tipoDeContenido() {
        assertEquals("photo", RokuEcp.tipoReceptor("image/jpeg", false))
        assertEquals("audio", RokuEcp.tipoReceptor("audio/mpeg", true))
        assertEquals("audio", RokuEcp.tipoReceptor("video/mp4", true))
        assertEquals("video", RokuEcp.tipoReceptor("video/mp4", false))
    }

    @Test fun formatoDelReceptor() {
        assertEquals("hls", RokuEcp.formatoReceptor("http://192.168.1.5:8080/a/b.m3u8?t=1", "video/mp4"))
        assertEquals("dash", RokuEcp.formatoReceptor("http://192.168.1.5/x.mpd", ""))
        assertEquals("mkv", RokuEcp.formatoReceptor("http://192.168.1.5/x.mkv", ""))
        assertEquals("mp3", RokuEcp.formatoReceptor("http://192.168.1.5/audio/9.mp3", "audio/mpeg"))
        assertEquals("mp4", RokuEcp.formatoReceptor("http://192.168.1.5/video/9.mp4", "video/mp4"))
        assertEquals("mp4", RokuEcp.formatoReceptor("http://192.168.1.5/relay/abc", "video/mp4"))
        assertEquals("", RokuEcp.formatoReceptor("http://192.168.1.5/foto/3.jpg", "image/jpeg"))
        assertEquals("", RokuEcp.formatoReceptor("http://192.168.1.5/audio/9.wav", "audio/wav"))
    }

    @Test fun rutaDeLanzamiento() {
        val r = RokuEcp.rutaReceptor("http://192.168.1.5:8080/video/9.mp4?a=1&b=2", "video", "Mi video & más", "mp4")
        assertEquals("/launch/dev?contentId=http%3A%2F%2F192.168.1.5%3A8080%2Fvideo%2F9.mp4%3Fa%3D1%26b%3D2" +
            "&mediaType=video&title=Mi%20video%20%26%20m%C3%A1s&format=mp4", r)
        assertEquals("/launch/dev?contentId=http%3A%2F%2F10.0.0.2%2Ff.jpg&mediaType=photo",
            RokuEcp.rutaReceptor("http://10.0.0.2/f.jpg", "photo", "", ""))
    }

    @Test fun rutaConMinuto() {   // [TRASPASO-TV-1]
        val u = "http://192.168.1.5:8080/video/9.mp4"
        val base = RokuEcp.rutaReceptor(u, "video", "Peli", "mp4")
        assertEquals(base + "&start=754", RokuEcp.rutaReceptor(u, "video", "Peli", "mp4", 754))
        assertEquals(base, RokuEcp.rutaReceptor(u, "video", "Peli", "mp4", 0))
        assertEquals(base, RokuEcp.rutaReceptor(u, "video", "Peli", "mp4", -3))
    }

    @Test fun avisaSiPasaDe60Fotogramas() {
        val h120 = Mp4Diag.Track(true, "hvc1", 1920, 1080, -1, 0, 0L, 0, 0L, 120)
        val a = Semaforo.juzgar(listOf(h120))
        assertNotNull(a)
        assertTrue(a!!.clave.split("+").contains("fps"))
        assertNull(Semaforo.juzgar(listOf(Mp4Diag.Track(true, "avc1", 1920, 1080, 100, 41, 0L, 0, 0L, 60))))
        assertNull(Semaforo.juzgar(listOf(Mp4Diag.Track(true, "avc1", 1920, 1080, 100, 41, 0L, 0, 0L))))
    }
}

/** [ROKU-RECEPTOR-4] De /live/…ts a /relay/…m3u8. */
class RokuLiveRelayTest {
    @Test fun canalEnVivoAListaHls() {
        assertEquals("http://192.168.100.43:8000/relay/aHR0cHM6Ly9qbXAyLnVrL3BsdS02NzU5.m3u8",
            RokuEcp.liveARelay("http://192.168.100.43:8000/live/aHR0cHM6Ly9qbXAyLnVrL3BsdS02NzU5.ts"))
        assertEquals("http://10.0.0.2:8001/relay/abc_-9.m3u8", RokuEcp.liveARelay("http://10.0.0.2:8001/live/abc_-9.ts?x=1"))
        assertNull(RokuEcp.liveARelay("http://10.0.0.2:8001/video/9.mp4"))
        assertNull(RokuEcp.liveARelay("http://10.0.0.2:8001/live/.ts"))
        assertNull(RokuEcp.liveARelay("http://10.0.0.2:8001/live/a%2Fb.ts"))
    }
}
