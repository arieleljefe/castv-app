package com.castv.app

import java.net.HttpURLConnection
import java.net.URL

/**
 * [TV-SUBS-1] Subtítulos que acompañan al video que se manda a la TV. El teléfono los deja como SRT en memoria y los sirve
 * por /sub/<n>.srt; `TvController` los anuncia en el DIDL junto al video y `MediaServer` los anuncia también en la cabecera
 * `CaptionInfo.sec` si la TV la pide. Un solo subtítulo a la vez, solo para el video al que pertenece y solo unos minutos.
 * Lo que llega de una página es texto no fiable: se limita el tamaño y nunca se anota su contenido en el /log (R9).
 */
object TvSubs {
    class Cue(val start: Int, val end: Int, val text: String)

    private class Pending(val key: String, val n: Int, val srt: ByteArray, val at: Long, val cues: List<Cue>) {
        @Volatile var fetched = false
    }

    @Volatile private var pending: Pending? = null

    /** [TEMAS-TV-1] Las líneas del último subtítulo ofrecido (sin el retraso), sin caducar, para armar los temas mientras el video suena en la TV. */
    private class Guardado(val key: String, val cues: List<Cue>)
    @Volatile private var guardado: Guardado? = null
    private var counter = 0
    private const val TTL_MS = 10 * 60_000L
    private const val MAX_BYTES = 2 * 1024 * 1024

    private val timeRe = Regex(
        """(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
    private val tagRe = Regex("<[^>]*>|\\{[^}]*\\}")
    private val blockRe = Regex("\n[ \t]*\n")

    private fun ms(h: String, m: String, s: String, f: String): Int =
        ((h.ifEmpty { "0" }.toInt() * 60 + m.toInt()) * 60 + s.toInt()) * 1000 + f.padEnd(3, '0').take(3).toInt()

    /** Lee un .srt o .vtt (texto) y devuelve sus líneas con tiempos; vacío si no se entiende. */
    fun parse(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val text = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        for (block in text.split(blockRe)) {
            val lines = block.split('\n')
            var t = -1
            var m: MatchResult? = null
            for (k in lines.indices) {
                val r = timeRe.find(lines[k])
                if (r != null) { t = k; m = r; break }
            }
            if (m == null) continue
            val g = m.groupValues
            val body = lines.drop(t + 1).joinToString("\n") { it.trim() }.replace(tagRe, "").trim()
            if (body.isEmpty()) continue
            out.add(Cue(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), body))
            if (out.size >= 20_000) break
        }
        out.sortBy { it.start }
        return out
    }

    private fun stamp(v: Int): String {
        val t = if (v < 0) 0 else v
        return String.format("%02d:%02d:%02d,%03d", t / 3_600_000, (t / 60_000) % 60, (t / 1000) % 60, t % 1000)
    }

    /** Arma el texto SRT. [offsetMs] positivo = salen más tarde (el mismo retraso del reproductor). */
    fun toSrt(cues: List<Cue>, offsetMs: Int): String {
        val sb = StringBuilder()
        var n = 0
        for (c in cues) {
            val s = c.start + offsetMs
            val e = c.end + offsetMs
            if (e <= 0) continue
            n++
            sb.append(n).append('\n').append(stamp(s)).append(" --> ").append(stamp(e)).append('\n')
                .append(c.text).append("\n\n")
        }
        return sb.toString()
    }

    /** Ruta de una URL sin servidor ni parámetros: `http://ip:8001/video/7.mp4?x` pasa a `/video/7.mp4`. */
    fun pathOf(url: String): String = "/" + url.substringAfter("://").substringAfter("/", "").substringBefore('?')

    /** Deja listo el subtítulo para el video cuya ruta empieza con [key] (por ejemplo `/video/7.`). */
    @Synchronized
    fun offer(key: String, cues: List<Cue>, offsetMs: Int = 0): Boolean {
        if (cues.isEmpty()) return false
        val srt = toSrt(cues, offsetMs).toByteArray(Charsets.UTF_8)
        if (srt.isEmpty() || srt.size > MAX_BYTES) return false
        counter++
        val shifted = cues.map { Cue(it.start + offsetMs, it.end + offsetMs, it.text) }.filter { it.end > 0 }
        pending = Pending(key, counter, srt, System.currentTimeMillis(), shifted)
        guardado = Guardado(key, cues)   // [TEMAS-TV-1]
        DebugLog.add("TV SUBS: subtítulo listo para la TV (" + cues.size + " líneas)")
        return true
    }

    private fun live(): Pending? {
        val p = pending ?: return null
        return if (System.currentTimeMillis() - p.at > TTL_MS) null else p
    }

    /** Dirección /sub/<n>.srt para anunciar a la TV junto con [mediaUrl], o null si ese video no tiene subtítulo. */
    fun urlFor(mediaUrl: String): String? {
        val p = live() ?: return null
        if (!pathOf(mediaUrl).startsWith(p.key)) return null
        val base = mediaUrl.substringBefore("://") + "://" + mediaUrl.substringAfter("://").substringBefore("/")
        return base + "/sub/" + p.n + ".srt"
    }

    /** Número del subtítulo que corresponde a la ruta [path] de un video, o null. */
    fun numberFor(path: String): Int? {
        val p = live() ?: return null
        return if (path.startsWith(p.key)) p.n else null
    }

    /** La TV bajó el subtítulo número [n] (lo anota `MediaServer`). */
    fun markFetched(n: Int) {
        val p = pending
        if (p != null && p.n == n) p.fetched = true
    }

    /** ¿La TV ya bajó el subtítulo del video de ruta [key]? */
    fun wasFetched(key: String): Boolean {
        val p = live() ?: return false
        return p.key == key && p.fetched
    }

    /** Las líneas del subtítulo ofrecido para el video de ruta [key], ya con el retraso aplicado, o null. */
    fun cuesFor(key: String): List<Cue>? {
        val p = live() ?: return null
        return if (p.key == key) p.cues else null
    }

    /** [TEMAS-TV-1] Las líneas (tiempos del video, sin retraso) del último subtítulo ofrecido para el video de ruta [key], o null. No caducan a los 10 min. */
    fun temasCues(key: String): List<Cue>? {
        val g = guardado ?: return null
        return if (g.key == key) g.cues else null
    }

    private fun stampVtt(v: Int): String {
        val t = if (v < 0) 0 else v
        return String.format("%02d:%02d:%02d.%03d", t / 3_600_000, (t / 60_000) % 60, (t / 1000) % 60, t % 1000)
    }

    /** [TV-UNIVERSAL-2b] El mismo subtítulo en WebVTT (lo pide el receptor de Chromecast), con el retraso ya aplicado. */
    fun vttFor(n: Int): ByteArray? {
        val p = live() ?: return null
        if (p.n != n) return null
        val sb = StringBuilder("WEBVTT\n\n")
        for (c in p.cues) {
            if (c.end <= 0) continue
            sb.append(stampVtt(c.start)).append(" --> ").append(stampVtt(c.end)).append('\n').append(c.text).append("\n\n")
        }
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun bytesFor(n: Int): ByteArray? {
        val p = live() ?: return null
        return if (p.n == n) p.srt else null
    }

    /** De las pistas de una página (idioma, dirección) elige español si hay, luego inglés, y si no la primera. */
    fun pickTrack(tracks: List<Pair<String, String>>): String? {
        fun starts(l: String, vararg p: String) = p.any { l.lowercase().startsWith(it) }
        return (tracks.firstOrNull { starts(it.first, "es", "spa") }
            ?: tracks.firstOrNull { starts(it.first, "en", "eng") }
            ?: tracks.firstOrNull())?.second
    }

    /** Baja un subtítulo de internet (hilo aparte). Máximo 2 MB; pide con las mismas cabeceras que el navegador (NavHeaders). */
    fun download(url: String): String? {
        if (!NavStore.isWeb(url)) return null
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 6000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            NavHeaders.apply(c, url)
            if (c.responseCode !in 200..299) return null
            val buf = java.io.ByteArrayOutputStream()
            c.inputStream.use { ins ->
                val tmp = ByteArray(8192)
                while (true) {
                    val r = ins.read(tmp)
                    if (r < 0) break
                    buf.write(tmp, 0, r)
                    if (buf.size() > MAX_BYTES) return null
                }
            }
            val bytes = buf.toByteArray()
            var text = String(bytes, Charsets.UTF_8)
            if (text.contains('\uFFFD')) text = String(bytes, Charsets.ISO_8859_1)
            text
        } catch (e: Exception) {
            null
        } finally {
            try { c?.disconnect() } catch (e: Exception) { }
        }
    }
}
