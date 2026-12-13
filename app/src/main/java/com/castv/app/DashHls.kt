package com.castv.app

import org.w3c.dom.Element
import java.net.URL
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * [DASH-2b] Traduce una lista DASH (.mpd) a listas HLS en memoria, para que /live la convierta a MPEG-TS con lo que
 * ya hace con el HLS en fMP4 (Fmp4ToTs y la unión de audio y video). La maestra lleva una sola calidad: el mejor
 * H.264 hasta 1080p; video y audio se piden como la misma dirección .mpd con #castv-v o #castv-a al final.
 * Solo sin DRM, no en vivo, un periodo y SegmentTemplate. Sin red ni Android (se prueba con JUnit).
 */
object DashHls {
    class Unsupported(msg: String) : Exception(msg)

    private const val VIDEO = "#castv-v"
    private const val AUDIO = "#castv-a"
    private const val MAX_SEGMENTS = 6000
    private const val MAX_DRIFT = 3.0   // segundos: audio y video se emparejan por número de fragmento

    private class Seg(val url: String, val start: Double, val dur: Double)
    private class Rep(val el: Element, val set: Element, val codecs: String, val height: Int, val bw: Long)

    private fun name(e: Element) = e.nodeName.substringAfter(':')

    private fun kids(e: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        val n = e.childNodes
        for (i in 0 until n.length) {
            val c = n.item(i)
            if (c is Element && name(c) == tag) out.add(c)
        }
        return out
    }

    private fun attr(tag: String, vararg chain: Element): String =
        chain.map { it.getAttribute(tag) }.firstOrNull { it.isNotEmpty() } ?: ""

    /** Devuelve la lista HLS que corresponde a [url] (maestra, video o audio). [finalUrl] sirve de base tras redirecciones. */
    fun playlist(url: String, finalUrl: String, mpd: String): String {
        try {
            return build(url, finalUrl, mpd)
        } catch (e: Unsupported) {
            throw e
        } catch (e: Exception) {
            throw Unsupported("lista DASH que no se pudo leer (${e.javaClass.simpleName})")
        }
    }

    private fun build(url: String, finalUrl: String, mpd: String): String {
        if (!mpd.contains("<MPD") && !mpd.contains(":MPD")) throw Unsupported("la dirección no devolvió una lista DASH")
        if (mpd.contains("<!DOCTYPE")) throw Unsupported("lista DASH con DOCTYPE")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(mpd.trimStart('\uFEFF', ' ', '\r', '\n').byteInputStream())
        val root = doc.documentElement
        if (root.getAttribute("type") == "dynamic") throw Unsupported("DASH en vivo, todavía no")
        if (doc.getElementsByTagName("ContentProtection").length > 0) throw Unsupported("protegido con DRM")
        val periods = kids(root, "Period")
        if (periods.size != 1) throw Unsupported("DASH con ${periods.size} periodos")
        val period = periods[0]
        val total = seconds(attr("duration", period).ifEmpty { root.getAttribute("mediaPresentationDuration") })

        val videos = ArrayList<Rep>()
        val audios = ArrayList<Rep>()
        var audioSets = 0
        for (set in kids(period, "AdaptationSet")) {
            val reps = kids(set, "Representation")
            val first = reps.firstOrNull() ?: continue
            val type = attr("contentType", set).ifEmpty { attr("mimeType", set, first).substringBefore('/') }
            if (type == "audio") audioSets++
            val main = kids(set, "Role").any { it.getAttribute("value") == "main" }
            for (r in reps) {
                val rep = Rep(r, set, attr("codecs", r, set), attr("height", r, set).toIntOrNull() ?: 0,
                    r.getAttribute("bandwidth").toLongOrNull() ?: 0L)
                if (type == "video" && (rep.codecs.startsWith("avc1") || rep.codecs.startsWith("avc3"))) videos.add(rep)
                // la pista principal va delante
                if (type == "audio" && rep.codecs.startsWith("mp4a.40")) { if (main) audios.add(0, rep) else audios.add(rep) }
            }
        }
        val video = videos.filter { it.height <= 1080 }.maxWithOrNull(compareBy<Rep> { it.height }.thenBy { it.bw })
            ?: throw Unsupported("no trae video H.264 de 1080p o menos")
        if (audioSets > 0 && audios.isEmpty()) throw Unsupported("el audio no es AAC")
        val audio = audios.firstOrNull()?.let { first -> audios.filter { it.set === first.set }.maxByOrNull { it.bw } }

        val clean = url.substringBefore('#')
        if (url.endsWith(VIDEO)) return media(finalUrl, root, period, video, total).second
        if (url.endsWith(AUDIO)) return media(finalUrl, root, period, audio ?: throw Unsupported("sin audio"), total).second

        if (audio != null) {
            val v = media(finalUrl, root, period, video, total).first
            val a = media(finalUrl, root, period, audio, total).first
            for (i in 0 until minOf(v.size, a.size)) {
                if (Math.abs(v[i].start - a[i].start) > MAX_DRIFT) throw Unsupported("fragmentos de audio y video de distinta duración")
            }
        }
        val out = StringBuilder("#EXTM3U\n")
        if (audio != null) out.append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"a\",DEFAULT=YES,URI=\"$clean$AUDIO\"\n")
        out.append("#EXT-X-STREAM-INF:BANDWIDTH=${video.bw + (audio?.bw ?: 0L)},RESOLUTION=${attr("width", video.el, video.set)}x${video.height},CODECS=\"${video.codecs}\"")
        if (audio != null) out.append(",AUDIO=\"a\"")
        out.append("\n$clean$VIDEO\n")
        return out.toString()
    }

    /** Fragmentos de una representación y su lista HLS. */
    private fun media(finalUrl: String, root: Element, period: Element, rep: Rep, total: Double): Pair<List<Seg>, String> {
        var base = URL(finalUrl)
        for (level in listOf(root, period, rep.set, rep.el)) {
            val b = kids(level, "BaseURL").firstOrNull()?.textContent?.trim()
            if (!b.isNullOrEmpty()) base = URL(base, b)
        }
        // SegmentTemplate se hereda: lo de la representación manda sobre el conjunto y el periodo
        val templates = listOf(rep.el, rep.set, period).mapNotNull { kids(it, "SegmentTemplate").firstOrNull() }
        if (templates.isEmpty()) throw Unsupported("DASH sin SegmentTemplate")
        val chain = templates.toTypedArray()
        val pattern = attr("media", *chain)
        val initPattern = attr("initialization", *chain)
        if (pattern.isEmpty() || initPattern.isEmpty()) throw Unsupported("DASH sin archivo de inicio")
        val scale = attr("timescale", *chain).toLongOrNull() ?: 1L
        val start = attr("startNumber", *chain).toLongOrNull() ?: 1L
        val offset = attr("presentationTimeOffset", *chain).toLongOrNull() ?: 0L
        val id = rep.el.getAttribute("id")
        if (scale <= 0L) throw Unsupported("DASH con escala de tiempo 0")

        val times = ArrayList<Pair<Long, Long>>()   // (tiempo, duración)
        val timeline = templates.mapNotNull { kids(it, "SegmentTimeline").firstOrNull() }.firstOrNull()
        if (timeline != null) {
            val items = kids(timeline, "S")
            var t = 0L
            for ((i, s) in items.withIndex()) {
                s.getAttribute("t").toLongOrNull()?.let { t = it }
                val d = s.getAttribute("d").toLongOrNull() ?: 0L
                if (d <= 0L) throw Unsupported("DASH con fragmento sin duración")
                var r = s.getAttribute("r").toLongOrNull() ?: 0L
                if (r < 0L) {
                    val end = items.getOrNull(i + 1)?.getAttribute("t")?.toLongOrNull() ?: (offset + (total * scale).toLong())
                    r = (end - t + d - 1) / d - 1
                }
                for (k in 0..r) {
                    times.add(Pair(t, d))
                    t += d
                    if (times.size > MAX_SEGMENTS) throw Unsupported("video DASH demasiado largo")
                }
            }
        } else {
            val d = attr("duration", *chain).toLongOrNull() ?: 0L
            if (d <= 0L || total <= 0.0) throw Unsupported("DASH sin duración")
            val count = Math.ceil(total * scale / d - 0.001).toLong()
            if (count > MAX_SEGMENTS) throw Unsupported("video DASH demasiado largo")
            for (i in 0 until count) times.add(Pair(offset + i * d, d))
        }
        if (times.isEmpty()) throw Unsupported("DASH sin fragmentos")

        fun fill(p: String, number: Long, time: Long): String =
            Regex("\\$\\$|\\$(RepresentationID|Number|Bandwidth|Time)(%0(\\d+)d)?\\$").replace(p) { m ->
                if (m.value == "$$") "$" else {
                    val v = when (m.groupValues[1]) {
                        "RepresentationID" -> id
                        "Number" -> number.toString()
                        "Bandwidth" -> rep.bw.toString()
                        else -> time.toString()
                    }
                    v.padStart(m.groupValues[3].toIntOrNull() ?: 0, '0')
                }
            }

        val t0 = times[0].first
        val segs = times.mapIndexed { i, (t, d) ->
            Seg(URL(base, fill(pattern, start + i, t)).toString(), (t - t0).toDouble() / scale, d.toDouble() / scale)
        }
        val out = StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:${Math.ceil(segs.maxOf { it.dur }).toLong()}\n#EXT-X-MEDIA-SEQUENCE:0\n")
        out.append("#EXT-X-MAP:URI=\"${URL(base, fill(initPattern, start, t0))}\"\n")
        for (s in segs) out.append(String.format(Locale.US, "#EXTINF:%.3f,\n", s.dur)).append(s.url).append('\n')
        out.append("#EXT-X-ENDLIST\n")
        return Pair(segs, out.toString())
    }

    /** "PT1H2M3.5S" (o con días) a segundos; 0 si no se entiende. */
    private fun seconds(iso: String): Double {
        val m = Regex("P(?:(\\d+)D)?(?:T(?:(\\d+)H)?(?:(\\d+)M)?(?:([\\d.]+)S)?)?").matchEntire(iso) ?: return 0.0
        fun g(i: Int) = m.groupValues[i].toDoubleOrNull() ?: 0.0
        return g(1) * 86400 + g(2) * 3600 + g(3) * 60 + g(4)
    }
}
