package com.castv.app

import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.URL

/** [SEMAFORO-1] Antes de enviar un MP4 por enlace, mira su índice y dice qué podría no reproducir un TV. Solo avisa:
 *  los límites son los que casi cualquier TV cumple, no los de una marca. Ante cualquier duda o fallo de red devuelve null
 *  (no se avisa). Sin Android. */
internal object Semaforo {

    /** [clave] identifica el motivo (para poder callarlo en una TV); [texto] es lo que lee la persona. */
    class Aviso(val clave: String, val texto: String)

    private const val HEAD = 65536
    private const val MAX_MOOV = 8 * 1024 * 1024L

    /** Juzga las pistas. Null = nada que advertir. */
    fun juzgar(pistas: List<Mp4Diag.Track>): Aviso? {
        val claves = ArrayList<String>()
        val textos = ArrayList<String>()
        fun add(clave: String, texto: String) {
            if (clave !in claves) { claves.add(clave); textos.add(texto) }
        }
        val v = pistas.firstOrNull { it.video }
        if (v != null) {
            when (v.codec) {
                "hvc1", "hev1", "dvh1", "dvhe" -> add("hevc", "El video es H.265 (HEVC): muchos TV anteriores a 2017 no lo reproducen.")
                "av01" -> add("av1", "El video es AV1: solo lo reproducen TV muy recientes.")
                "vp09" -> add("vp9", "El video es VP9: muchos TV no lo aceptan dentro de un MP4.")
                "avc1", "avc3" -> {
                    if (v.profile == 110 || v.profile == 122 || v.profile == 244) add("h264-10", "El video es H.264 de 10 bits o color 4:2:2: casi ningún TV lo reproduce.")
                    if (v.level > 42) add("h264-nivel", "El video es H.264 nivel " + (v.level / 10) + "." + (v.level % 10) + ", más alto de lo que admiten muchos TV.")
                }
            }
            // [ROKU-RECEPTOR-3] un video a 120 fps (HEVC) dio «formato no soportado» en un Roku; casi ningún TV pasa de 60
            if (v.fps > 60) add("fps", "Va a " + v.fps + " fotogramas por segundo: casi ningún TV pasa de 60 y puede rechazarlo. Convertirlo aquí no baja los fotogramas por ahora.")
            // se compara por lado largo y lado corto: un video vertical 720x1280 no es más grande que 1080p
            if (maxOf(v.w, v.h) > 1920 || minOf(v.w, v.h) > 1088) add("tam", "Es de " + v.w + "x" + v.h + ", más que Full HD: un TV que no sea 4K puede rechazarlo.")
        }
        val sonidos = pistas.filter { !it.video }
        // si alguna pista de audio es común, el TV tiene con qué sonar
        if (sonidos.isNotEmpty() && sonidos.none { it.codec == "mp4a" || it.codec == ".mp3" }) {
            val c = sonidos[0].codec
            val nombre = when (c) {
                "ac-3" -> "Dolby AC-3"
                "ec-3" -> "Dolby E-AC-3"
                "Opus" -> "Opus"
                "fLaC" -> "FLAC"
                else -> if (c.startsWith("dts")) "DTS" else null
            }
            if (nombre != null) add("audio-$nombre", "El audio es $nombre: puede que se vea pero no suene.")
        }
        return if (claves.isEmpty()) null else Aviso(claves.joinToString("+"), textos.joinToString("\n\n"))
    }

    /** [TV-UNIVERSAL-1b] Avisa si la TV elegida declara que no puede con este tipo de contenido («video», «foto», «vivo»). Sin datos (null) no avisa. */
    fun porCapacidades(tipo: String, caps: TvLista.Caps?): Aviso? {
        val c = caps ?: return null
        return when (tipo) {
            "video" -> if (!c.video) Aviso("cap-video", "Esta TV no declara que reproduzca video por el camino que usa CASTV. Puede que no se vea nada.") else null
            "foto" -> if (!c.foto) Aviso("cap-foto", "Esta TV no declara que muestre fotos por el camino que usa CASTV.") else null
            "vivo" -> if (!c.vivo) Aviso("cap-vivo", "Esta TV no declara que reproduzca canales en vivo por el camino que usa CASTV.") else null
            else -> null
        }
    }

    /** [TV-UNIVERSAL-2b] Contenedores que el receptor de Google no siempre acepta (el MP4 H.264 sí). Null si [ext] es de los normales. */
    fun contenedorCast(ext: String): Aviso? {
        val e = ext.lowercase()
        return if (e in CAST_RAROS) Aviso("cast-" + e, "Es un archivo .$e: el Chromecast asegura MP4 y WebM, y estos formatos solo los acepta según el modelo. Convertirlo a MP4 lo arregla.") else null
    }

    private val CAST_RAROS = setOf("mkv", "avi", "mov", "wmv", "flv", "ts", "m2ts", "mpg", "mpeg")

    /** [TV-UNIVERSAL-4b] Contenedores que el navegador de una TV no siempre abre (el MP4 H.264 con AAC sí). Null si [ext] es de los normales. */
    fun contenedorWeb(ext: String): Aviso? {
        val e = ext.lowercase()
        return if (e in WEB_RAROS) Aviso("web-" + e, "Es un archivo .$e: el navegador de la TV asegura MP4 (H.264 con AAC) y HLS, y estos formatos solo los abre según el modelo. Convertirlo a MP4 lo arregla.") else null
    }

    private val WEB_RAROS = setOf("mkv", "avi", "mov", "wmv", "flv", "ts", "m2ts", "mpg", "mpeg")

    /** [TV-UNIVERSAL-4b] Los contenedores que [contenedorWeb] avisa; los usa quien decide si ofrecer la conversión. */
    fun esRaroWeb(ext: String): Boolean = ext.lowercase() in WEB_RAROS

    /** Los contenedores que [contenedorCast] avisa; los usa quien decide si ofrecer la conversión. */
    fun esRaroCast(ext: String): Boolean = ext.lowercase() in CAST_RAROS

    /** [SEMAFORO-2] Pista de un archivo del teléfono, a partir de lo que da Android (tipo MIME, tamaño y el primer
     *  bloque de configuración del video). Null si no es video ni audio. */
    fun pistaDe(mime: String, w: Int, h: Int, csd: ByteArray?, fps: Int = 0): Mp4Diag.Track? {
        val m = mime.lowercase()
        if (m.startsWith("video/")) {
            val codec = when (m) {
                "video/avc" -> "avc1"
                "video/hevc" -> "hvc1"
                "video/dolby-vision" -> "dvh1"
                "video/av01" -> "av01"
                "video/x-vnd.on2.vp9" -> "vp09"
                else -> m.substringAfter('/')
            }
            var perfil = -1
            var nivel = 0
            if (codec == "avc1" && csd != null) {
                // H.264: tras la marca de inicio (00 00 01) va la cabecera 0x67, el perfil, un byte y el nivel
                for (i in 0..csd.size - 7) {
                    if (csd[i].toInt() == 0 && csd[i + 1].toInt() == 0 && csd[i + 2].toInt() == 1 && (csd[i + 3].toInt() and 0x1f) == 7) {
                        perfil = csd[i + 4].toInt() and 0xff
                        nivel = csd[i + 6].toInt() and 0xff
                        break
                    }
                }
            }
            return Mp4Diag.Track(true, codec, w, h, perfil, nivel, 0L, 0, 0L, fps)
        }
        if (m.startsWith("audio/")) {
            val codec = when {
                m == "audio/mp4a-latm" -> "mp4a"
                m == "audio/mpeg" -> ".mp3"
                m == "audio/ac3" -> "ac-3"
                m.startsWith("audio/eac3") -> "ec-3"
                m == "audio/opus" -> "Opus"
                m == "audio/flac" -> "fLaC"
                m.startsWith("audio/vnd.dts") -> "dtsc"
                else -> m.substringAfter('/')
            }
            return Mp4Diag.Track(false, codec, 0, 0, -1, 0, 0L, 0, 0L)
        }
        return null
    }

    /** Lee solo el índice del MP4 de [url] y lo juzga. Llamar fuera del hilo principal. [preparar] añade cabeceras. */
    fun revisar(url: String, preparar: (HttpURLConnection, String) -> Unit = { _, _ -> }): Aviso? {
        return try {
            val moov = leerIndice(url, preparar) ?: return null
            juzgar(Mp4Diag.tracks(moov, moov.size))
        } catch (e: Exception) {
            null
        }
    }

    private class Trozo(val url: String, val datos: ByteArray, val total: Long)

    /** Pide los bytes [from]..[to] (se recorta al final del archivo). Null si el origen no atiende rangos. */
    private fun pedir(start: String, from: Long, to: Long, preparar: (HttpURLConnection, String) -> Unit): Trozo? {
        var current = start
        for (hop in 0..8) {
            val c = URL(current).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 6000
                c.readTimeout = 8000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CASTV")
                c.setRequestProperty("Accept", "*/*")
                c.setRequestProperty("Accept-Encoding", "identity")
                preparar(c, current)
                c.setRequestProperty("Range", "bytes=$from-$to")
                val code = c.responseCode
                if (code == 206) {
                    val total = c.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: return null
                    val len = minOf(to, total - 1) - from + 1
                    if (len <= 0L) return null
                    val buf = ByteArray(len.toInt())
                    DataInputStream(c.inputStream).readFully(buf)
                    return Trozo(current, buf, total)
                }
                val loc = c.getHeaderField("Location")
                if (loc == null || (code !in 301..303 && code != 307 && code != 308)) return null
                current = URL(URL(current), loc).toString()
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    /** Recorre las cajas de primer nivel hasta el moov, pidiendo solo lo necesario. */
    private fun leerIndice(url: String, preparar: (HttpURLConnection, String) -> Unit): ByteArray? {
        val head = pedir(url, 0L, HEAD - 1L, preparar) ?: return null
        val h = head.datos
        if (h.size < 16 || String(h, 4, 4, Charsets.ISO_8859_1) != "ftyp") return null
        var p = 0L
        for (caja in 0 until 12) {
            if (p + 8 > head.total) return null
            var b = h
            var o = p.toInt()
            if (p + 16 > h.size) {
                b = (pedir(head.url, p, p + 15, preparar) ?: return null).datos
                o = 0
            }
            if (b.size - o < 8) return null
            var size = u32(b, o)
            if (size == 1L) {
                if (b.size - o < 16) return null
                size = (u32(b, o + 8) shl 32) or u32(b, o + 12)
            }
            if (size < 8L) return null
            if (String(b, o + 4, 4, Charsets.ISO_8859_1) == "moov") {
                if (size > MAX_MOOV || p + size > head.total) return null
                if (p + size <= h.size) return h.copyOfRange(p.toInt(), (p + size).toInt())
                return pedir(head.url, p, p + size - 1, preparar)?.datos
            }
            p += size
        }
        return null
    }

    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
            ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)
}
