package com.castv.app

import org.junit.Assert.assertTrue
import org.junit.Test

class DashHlsTest {
    private val url = "https://ejemplo.test/v/lista.mpd"

    private fun mpd(extra: String = "") = """<?xml version="1.0"?>
<MPD type="static" mediaPresentationDuration="PT10S"><Period>
<AdaptationSet mimeType="video/mp4">$extra
<SegmentTemplate duration="120" timescale="30" media="${'$'}RepresentationID${'$'}/s_${'$'}Number${'$'}.m4v" initialization="${'$'}RepresentationID${'$'}/i.m4v" startNumber="1"/>
<Representation id="hd" codecs="avc1.640028" width="1920" height="1080" bandwidth="4000"/>
<Representation id="uhd" codecs="avc1.640033" width="3840" height="2160" bandwidth="9000"/>
</AdaptationSet>
<AdaptationSet mimeType="audio/mp4">
<SegmentTemplate duration="192512" timescale="48000" media="a_${'$'}Number%03d${'$'}.m4a" initialization="a_i.m4a"/>
<Representation id="aac" codecs="mp4a.40.5" bandwidth="64"/>
</AdaptationSet></Period></MPD>"""

    @Test
    fun maestraEligeHasta1080() {
        val m = DashHls.playlist(url, url, mpd())
        assertTrue(m.contains("RESOLUTION=1920x1080"))
        assertTrue(m.contains("$url#castv-v"))
        assertTrue(m.contains("$url#castv-a"))
    }

    @Test
    fun listasDeVideoYAudio() {
        val v = DashHls.playlist("$url#castv-v", url, mpd())
        assertTrue(v.contains("https://ejemplo.test/v/hd/s_3.m4v"))
        assertTrue(!v.contains("s_4.m4v"))
        assertTrue(v.contains("#EXT-X-ENDLIST"))
        val a = DashHls.playlist("$url#castv-a", url, mpd())
        assertTrue(a.contains("https://ejemplo.test/v/a_003.m4a"))
    }

    @Test(expected = DashHls.Unsupported::class)
    fun conDrmNoSeEnvia() {
        DashHls.playlist(url, url, mpd("<ContentProtection/>"))
    }
}
