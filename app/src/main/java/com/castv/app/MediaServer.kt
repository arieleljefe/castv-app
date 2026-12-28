package com.castv.app

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Servidor HTTP embebido. URLs de la forma /video/123.mp4 o /audio/45.mp3.
 *  Soporta Content-Length, HEAD y Range (206), que los TV (VIDAA/DLNA) exigen.
 *  [Etapa 13-A.2] También /relay/<enlace en base64>.mp4: intermediario que baja un mp4 de internet
 *  (https, redirecciones) y se lo sirve al TV por http desde el teléfono.
 *  [Etapa 13-A.3] /relay/<enlace en base64>.m3u8: lista HLS. Se baja, se reescriben sus enlaces para que
 *  apunten otra vez a /relay (lista maestra, listas hijas, trozos .ts/.m4s y llaves) y así el TV lo pide todo
 *  por http al teléfono. */
class MediaServer(private val context: Context, port: Int) : NanoHTTPD(port) {

    init { instance = this; AvSync.attach(context) }   // [LIVE-FRESCO-1] · [DESFASE-26a]

    companion object {
        /** [LIVE-FRESCO-1] El servidor en marcha (para cerrar flujos de canales desde fuera). */
        @Volatile private var instance: MediaServer? = null

        /** [TV-DIAG-1b] Veces que una TV ha pedido el tono de prueba (/diag/tono.wav): dice si la TV llegó a pedir el archivo. */
        @Volatile var diagHits = 0

        /** [TV-DIAG-1 C] Contexto de la app mientras el servidor está en marcha (para leer las recetas guardadas desde TvController). */
        fun appContext(): Context? = try { instance?.context?.applicationContext } catch (e: Exception) { null }

        /** [PORTAPAPELES-1] Puerto en el que escucha el servidor (o -1 si no está en marcha), para armar la dirección de la página del PC. */
        fun port(): Int = try { instance?.listeningPort ?: -1 } catch (e: Exception) { -1 }

        /** [LIVE-FRESCO-1] Cierra el flujo guardado del canal [url] (si lo hay) para que la TV reciba uno nuevo en directo.
         *  Se llama al mandar un canal al TV; sin flujo abierto no hace nada. */
        fun dropLive(url: String) {
            try { instance?.dropLiveHub(url) } catch (e: Exception) { DebugLog.add("LIVE-FRESCO error: ${e.javaClass.simpleName}: ${e.message}") }
        }

        /** [CALIDAD-1] Calidad de los canales en vivo al TV: 0 = Baja (la de siempre), 1 = Media, 2 = Alta. Se lee de Ajustes al abrir cada canal. */
        @Volatile var liveQuality: Int = 0

        /** [AHORRO-RED-1] Hasta esta hora (ms) los canales en vivo salen en la calidad más baja, aunque Ajustes diga otra. La pone el aviso de Wi-Fi de uso medido («Calidad menor», 5 minutos); 0 = apagado. No cambia el ajuste «Calidad en TV». */
        @Volatile var liveLowUntil: Long = 0L

        /** [AUTO-REENVIO-1] Última vez (ms) que un canal en vivo se atascó o tuvo que reconectar el origen. 0 = nunca. */
        @Volatile var lastLiveStallMs: Long = 0L

        /** [AVISO-HLS] Revisa, antes de mandar un canal HLS al TV, si se puede preparar (misma lectura de lista que
         *  usa /live). Devuelve null si todo va bien, o el motivo en español. No abre fragmentos ni deja nada abierto. */
        fun probeLive(url: String): String? {
            val s = LiveHlsStream(url)
            return try {
                s.prepare()
                if (s.hasSegments()) null
                else "La lista del canal no trae fragmentos ahora mismo (puede estar vacía o fuera de emisión)."
            } catch (e: HttpFail) {
                when (e.code) {
                    401, 403 -> "El servidor rechazó la petición (${e.code}): el canal puede estar bloqueado para tu país o pedir permiso."
                    404, 410 -> "El canal ya no existe en ese enlace (${e.code})."
                    else -> "El servidor del canal respondió con error (${e.code})."
                }
            } catch (e: LiveUnsupported) {
                "Este canal usa un formato que el TV no puede recibir por ahora (${e.message})."
            } catch (e: java.net.SocketTimeoutException) {
                "El servidor del canal tardó demasiado en responder."
            } catch (e: java.net.UnknownHostException) {
                "No se encontró el servidor del canal (¿sin internet o dirección caída?)."
            } catch (e: java.io.IOException) {
                "No se pudo conectar con el servidor del canal (${e.javaClass.simpleName})."
            } catch (e: Exception) {
                "No se pudo leer la lista del canal (${e.javaClass.simpleName}: ${e.message})."
            }
        }

        /** [HLS-OCULTO-1] Enlaces sin «.m3u8» que resultaron ser listas HLS (redirigen a una, o la entregan directa). */
        private val hlsOcultos: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())

        fun esHlsOculto(url: String): Boolean = url in hlsOcultos

        /** [HLS-OCULTO-1] Sigue las redirecciones de [url] y mira el comienzo: si es "#EXTM3U", la anota como HLS.
         *  Usa la red (nunca en el hilo principal). Ante cualquier fallo no cambia nada: el enlace sale como siempre. */
        fun detectarHls(url: String) {
            if (!(url.startsWith("http://") || url.startsWith("https://")) || url in hlsOcultos) return
            if (url.substringBefore('?').lowercase().endsWith(".m3u8") || DashDiag.isDash(url)) return
            try {
                val c = LiveHttp.open(url, 5000, 5000).first
                try {
                    val buf = ByteArray(64)
                    var n = 0
                    c.inputStream.use { ins ->
                        while (n < buf.size) {
                            val r = ins.read(buf, n, buf.size - n)
                            if (r < 0) break
                            n += r
                        }
                    }
                    if (esInicioHls(String(buf, 0, n, Charsets.UTF_8))) {
                        hlsOcultos.add(url)
                        DebugLog.add("HLS-OCULTO-1: el enlace es una lista HLS aunque no termine en .m3u8")
                    }
                } finally {
                    try { c.disconnect() } catch (_: Exception) {}
                }
            } catch (e: Exception) {
                DebugLog.err("HLS-OCULTO-1", e)
            }
        }

        internal fun esInicioHls(texto: String): Boolean =
            texto.trimStart('\uFEFF', ' ', '\r', '\n', '\t').startsWith("#EXTM3U")

        /** [CHECK-1] Comprobación ligera de un canal: ¿responde su servidor? Devuelve null si responde bien, o el motivo
         *  corto en español. En listas .m3u8 lee solo el comienzo y exige "#EXTM3U"; en otros enlaces basta un 200.
         *  No reproduce nada ni deja conexiones abiertas (5 s para conectar y 5 s para leer). */
        fun checkChannel(url: String): String? {
            return try {
                val c = LiveHttp.open(url, 5000, 5000).first
                try {
                    if (url.substringBefore('?').lowercase().endsWith(".m3u8")) {
                        val src: InputStream = if (c.contentEncoding.equals("gzip", ignoreCase = true))
                            java.util.zip.GZIPInputStream(c.inputStream) else c.inputStream
                        val buf = ByteArray(512)
                        var n = 0
                        while (n < buf.size) {
                            val r = src.read(buf, n, buf.size - n)
                            if (r < 0) break
                            n += r
                        }
                        val head = String(buf, 0, n, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
                        if (head.startsWith("#EXTM3U")) null else "La respuesta no es una lista de canal válida"
                    } else null
                } finally {
                    try { c.disconnect() } catch (_: Exception) {}
                }
            } catch (e: HttpFail) {
                when (e.code) {
                    401, 403 -> "Bloqueado o pide permiso (${e.code})"
                    404, 410 -> "Ya no existe (${e.code})"
                    else -> "Error del servidor (${e.code})"
                }
            } catch (e: java.net.SocketTimeoutException) {
                "No respondió a tiempo"
            } catch (e: java.net.UnknownHostException) {
                "Servidor no encontrado"
            } catch (e: Exception) {
                "No se pudo conectar (${e.javaClass.simpleName})"
            }
        }

        /** [REC-1] Baja un canal en vivo y lo escribe en [out] hasta que [shouldStop] diga que sí o pasen [maxMs].
         *  Lista HLS: flujo propio (aparte del que va al TV) que se reabre solo si se corta (hasta 6 intentos seguidos);
         *  si el enlace no es una lista HLS, copia el flujo tal cual. [onBytes] recibe el total escrito.
         *  Devuelve el motivo del final en español ("" = terminó como se pidió). No anota el enlace en el log (R9). */
        fun recordLive(url: String, out: OutputStream, maxMs: Long, shouldStop: () -> Boolean, onBytes: (Long) -> Unit): String {
            val t0 = System.currentTimeMillis()
            val lastData = java.util.concurrent.atomic.AtomicLong(t0)
            val curSrc = java.util.concurrent.atomic.AtomicReference<InputStream?>(null)
            val finished = java.util.concurrent.atomic.AtomicBoolean(false)
            // vigilante: cierra el origen al pedir parar, al acabar el tiempo o si pasan 12 s sin datos (eso desbloquea la lectura)
            val watch = Thread {
                while (!finished.get()) {
                    try { Thread.sleep(1000) } catch (_: InterruptedException) {}
                    val now = System.currentTimeMillis()
                    val over = shouldStop() || now - t0 >= maxMs
                    val netMs = (curSrc.get() as? LiveHlsStream)?.netMs ?: 0L   // [LIVE-ATASCO-PLUTO-1] bajar cuenta como actividad
                    val stalled = now - maxOf(lastData.get(), netMs) > 12_000L
                    if (over || stalled) {
                        if (stalled && !over) { lastData.set(now); DebugLog.add("  REC atasco: sin datos 12 s, se reabre") }
                        try { curSrc.get()?.close() } catch (_: Exception) {}
                    }
                }
            }
            watch.isDaemon = true
            watch.name = "castv-rec-watch"
            watch.start()
            var total = 0L
            var attempts = 0
            var goodSince = 0L
            var plain = false
            var reason = ""
            val buf = ByteArray(32768)
            try {
                while (!shouldStop() && System.currentTimeMillis() - t0 < maxMs) {
                    var hls: LiveHlsStream? = null
                    var conn: HttpURLConnection? = null
                    var src: InputStream? = null
                    try {
                        if (!plain) {
                            val s = LiveHlsStream(url)
                            try {
                                s.prepare()
                                hls = s
                            } catch (e: LiveUnsupported) {
                                s.close()
                                if (total == 0L && e.message == "no es una lista HLS") plain = true else throw e
                            } catch (e: Exception) {
                                s.close()
                                throw e
                            }
                        }
                        if (plain) {
                            val o = LiveHttp.open(url, 15000)
                            conn = o.first
                            src = conn.inputStream
                        } else src = hls
                    } catch (e: Exception) {
                        try { conn?.disconnect() } catch (_: Exception) {}
                        if (total == 0L && e is HttpFail && (e.code == 401 || e.code == 403)) { reason = "El servidor rechazó la petición (${e.code}): el canal puede estar bloqueado."; break }
                        if (total == 0L && e is HttpFail && (e.code == 404 || e.code == 410)) { reason = "El canal ya no existe en ese enlace (${e.code})."; break }
                        if (total == 0L && e is LiveUnsupported) { reason = "Este canal usa un formato que no se puede grabar (${e.message})."; break }
                        attempts++
                        DebugLog.add("  REC no se pudo abrir ($attempts/6): ${e.javaClass.simpleName}")
                        if (attempts >= 6) { reason = "No se pudo conectar con el canal."; break }
                        var slept = 0L
                        val wait = minOf(8000L, 1000L shl minOf(attempts - 1, 3))
                        while (slept < wait && !shouldStop()) { try { Thread.sleep(250) } catch (_: InterruptedException) {}; slept += 250 }
                        continue
                    }
                    val input = src ?: continue
                    curSrc.set(input)
                    lastData.set(System.currentTimeMillis())
                    var fatal = false
                    try {
                        while (true) {
                            val n = input.read(buf, 0, buf.size)
                            if (n < 0) break
                            if (n == 0) continue
                            try { out.write(buf, 0, n) } catch (e: java.io.IOException) {
                                reason = "No se pudo escribir el archivo (¿sin espacio?)."
                                fatal = true
                                break
                            }
                            total += n
                            val now = System.currentTimeMillis()
                            lastData.set(now)
                            onBytes(total)
                            if (attempts > 0) {
                                if (goodSince == 0L) goodSince = now
                                else if (now - goodSince > 30_000L) { attempts = 0; goodSince = 0L }
                            }
                        }
                    } catch (_: Exception) {
                        // lectura cortada (origen caído o cerrado por el vigilante): se decide abajo
                    }
                    curSrc.set(null)
                    try { input.close() } catch (_: Exception) {}
                    try { conn?.disconnect() } catch (_: Exception) {}
                    if (fatal) break
                    if (shouldStop() || System.currentTimeMillis() - t0 >= maxMs) break
                    if (hls != null && hls.isFinished()) { reason = "La emisión terminó."; break }
                    if (plain) { reason = "El canal cortó la transmisión."; break }
                    // se cortó a mitad de un paquete TS: se completa con 0xFF para no perder el ritmo de 188 bytes
                    val rest = (total % 188L).toInt()
                    if (rest != 0) {
                        try { out.write(ByteArray(188 - rest) { 0xFF.toByte() }); total += (188 - rest) } catch (_: java.io.IOException) { reason = "No se pudo escribir el archivo (¿sin espacio?)."; break }
                    }
                    attempts++
                    goodSince = 0L
                    DebugLog.add("  REC reconectando ($attempts/6)")
                    if (attempts >= 6) { reason = "El canal se cortó y no se pudo recuperar."; break }
                    var slept = 0L
                    val wait = minOf(8000L, 1000L shl minOf(attempts - 1, 3))
                    while (slept < wait && !shouldStop()) { try { Thread.sleep(250) } catch (_: InterruptedException) {}; slept += 250 }
                }
            } catch (e: Exception) {
                reason = "Error al grabar (${e.javaClass.simpleName})."
                DebugLog.err("REC", e)
            } finally {
                finished.set(true)
                try { curSrc.get()?.close() } catch (_: Exception) {}
            }
            DebugLog.add("  REC fin: ${total / 1024} KB en ${(System.currentTimeMillis() - t0) / 1000} s" + (if (reason.isEmpty()) "" else " ($reason)"))
            return reason
        }
    }

    /** Lee solo [length] bytes de un archivo y cierra el descriptor al terminar. */
    private class BoundedStream(
        private val pfd: ParcelFileDescriptor,
        private val input: FileInputStream,
        private var remaining: Long
    ) : InputStream() {
        override fun read(): Int {
            if (remaining <= 0) return -1
            val b = input.read()
            if (b >= 0) remaining--
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0) return -1
            val n = input.read(b, off, minOf(len.toLong(), remaining).toInt())
            if (n > 0) remaining -= n
            return n
        }

        override fun available(): Int = minOf(remaining, Int.MAX_VALUE.toLong()).toInt()

        override fun close() {
            try { input.close() } catch (_: Exception) {}
            try { pfd.close() } catch (_: Exception) {}
        }
    }

    /** [Etapa 13-A.2] Cierra también la conexión al origen cuando el TV deja de leer. */
    private class RelayStream(private val conn: HttpURLConnection) : FilterInputStream(conn.inputStream) {
        override fun close() {
            try { super.close() } catch (_: Exception) {}
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    /** [NAV-TV-3g] Cuenta cuántos bytes de un MP4 llegó a leer el TV y, si cierra antes del final, lo anota en el /log (cuánto
     *  alcanzó a bajar de una lectura que dejó a medias). No cambia lo que lee el TV. */
    private class CutLog(inner: InputStream, private val expected: Long, private val tag: String) : FilterInputStream(inner) {
        private var sent = 0L

        override fun read(): Int {
            val v = super.read()
            if (v >= 0) sent++
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = super.read(b, off, len)
            if (r > 0) sent += r
            return r
        }

        override fun close() {
            try { super.close() } catch (_: Exception) {}
            if (expected > 0L && sent < expected) DebugLog.add("  RELAY: el TV cerró tras $sent de $expected bytes ($tag)")
        }
    }

    /** [TV-SUBS-1] Igual que antes; si la TV pide `getCaptionInfo.sec` y ese video tiene subtítulo, se lo anuncia en la respuesta. */
    override fun serve(session: IHTTPSession): Response {
        val r = if (session.method == Method.OPTIONS && corsOk(session)) corsPreflight(session) else serveInner(session)
        try {   // [TV-UNIVERSAL-2] el receptor web de Chromecast pide listas HLS y trozos con «Origin»: se le permite leerlos
            if (corsOk(session)) {
                r.addHeader("Access-Control-Allow-Origin", "*")
                r.addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
                r.addHeader("Access-Control-Allow-Headers", "Range, Origin, Accept, Content-Type")
                r.addHeader("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
                r.addHeader("Access-Control-Max-Age", "600")
            }
        } catch (e: Exception) { }
        try {
            if (session.headers["getcaptioninfo.sec"] != null) {
                val n = TvSubs.numberFor(session.uri)
                val host = session.headers["host"]
                if (n != null && !host.isNullOrEmpty()) {
                    r.addHeader("CaptionInfo.sec", "http://$host/sub/$n.srt")
                    DebugLog.add("  -> SUBS anunciados en CaptionInfo.sec")
                }
            }
        } catch (e: Exception) { }
        return r
    }

    /** [TV-UNIVERSAL-2] Solo las rutas de contenido (no el mando, ni Ver juntos, ni QR) y solo si la petición trae «Origin» (un navegador o el receptor web de Cast). Las TV DLNA y el Roku no lo mandan: nada cambia para ellos. */
    private fun corsOk(session: IHTTPSession): Boolean {
        if (session.headers["origin"] == null) return false
        val p = session.uri.trim('/').substringBefore('/')
        return p == "relay" || p == "live" || p == "grab" || p == "mirror" || p == "foto" || p == "video" || p == "audio" || p == "sub" || p == "conv" || p == "art"
    }

    /** [TV-UNIVERSAL-2] Respuesta a la pregunta previa («OPTIONS») del receptor web; pasa por la misma puerta RED-1. Las cabeceras las pone [serve]. */
    private fun corsPreflight(session: IHTTPSession): Response {
        if (!NetGuard.allow(context, session.headers["remote-addr"] ?: "", session.uri)) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        }
        return newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", "")
    }

    private fun serveInner(session: IHTTPSession): Response {
        // [QR-1] puerta temporal para recibir una lista desde otro dispositivo; va ANTES del registro de abajo para que la clave no quede en el /log
        if (session.uri == "/qr" || session.uri.startsWith("/qr/")) return serveQr(session)
        // [QR-2a] puerta temporal para ENVIAR una lista a otro dispositivo; también antes del registro (la clave no queda en el /log)
        if (session.uri == "/send" || session.uri.startsWith("/send/")) return serveSend(session)
        // [JUNTOS-25] puerta de «Ver juntos»: solo /juntos, /juntos/api/... y el video que se comparte, y solo con «Ver juntos» encendido (si no, 404 sin pistas). Antes del registro: ni la clave ni el token quedan en el /log
        if (session.uri == "/juntos" || session.uri.startsWith("/juntos/")) return serveJuntos(session)
        // [ENVIAR-QR-32] antes del registro y de NetGuard: la clave no queda en el /log; sin clave vigente, 404
        if (session.uri.startsWith("/archivos/")) return EnviarQr.serve(context, session)
        // [MANDO-WEB-1] puerta del mando web: solo /mando y /mando/api/..., y solo con el mando encendido (si no, 404 sin pistas). Va antes del registro y de NetGuard; el resto de rutas sigue protegido
        if (session.uri == "/mando" || session.uri.startsWith("/mando/")) return serveMando(session)
        // [AYUDA-REMOTA-1] solo /ayuda, apagada por defecto y solo desde casa o VPN. Antes del registro: ni el código ni los mensajes quedan en el /log
        if (session.uri == "/ayuda" || session.uri.startsWith("/ayuda/")) return serveAyuda(session)
        // [PORTAPAPELES-1] puerta del portapapeles de la casa: solo /portapapeles y /portapapeles/api/..., apagada por defecto y solo desde la red de la casa (si no, 404 sin pistas). Antes del registro: ni el código ni los textos quedan en el /log
        if (session.uri == "/portapapeles" || session.uri.startsWith("/portapapeles/")) return servePortapapeles(session)
        // [TRIVIA-1] los teléfonos de los jugadores entran con el código de la partida; sin partida, 404
        if (session.uri == "/juego" || session.uri.startsWith("/juego/")) {
            val r = Trivia.atender(session.uri) { session.parameters[it]?.firstOrNull() }
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
            return newFixedLengthResponse(Response.Status.OK, r.first, r.second).also { it.addHeader("Cache-Control", "no-store") }
        }
        // [REMOTO-54] /casa: videos y canales de este equipo para el dueño, por la VPN. Con su propio código; antes del registro (R9)
        if (session.uri == "/casa" || session.uri.startsWith("/casa/")) return serveCasa(session)
        // [RED-1] solo este telefono y la TV elegida pueden pedir videos, canales y el /log. Se apaga en Ajustes > Emision al TV
        if (!NetGuard.allow(context, session.headers["remote-addr"] ?: "", session.uri)) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        }
        if (session.uri == "/log") {
            if (session.parameters.containsKey("clear")) DebugLog.clear()
            return newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8", DebugLog.dump())
        }
        // [FTP-6] /equipo/<clave>.<ext>: archivo de «Mis equipos» leído al vuelo; va antes del registro para que la clave no quede en el /log
        if (session.uri.startsWith("/equipo/")) return serveEquipo(session)
        // [MAGNET-53] /torrent/<clave>.<ext>: el video que se está bajando. Antes del registro: la clave no queda en el /log
        if (session.uri.startsWith("/torrent/")) return serveTorrent(session)
        // [PUENTE-1b] /grab/<clave>.ts: un trozo de grabación de cámara para la TV. Antes del registro: la clave no queda en el /log (R9)
        if (session.uri.startsWith("/grab/")) return serveGrab(session)
        // [TV-UNIVERSAL-4] /tv y /tv/api/state: el reproductor web de la TV. Ya pasó la puerta RED-1 (solo la TV elegida); va antes del registro para no llenar el /log con una línea por segundo
        if (session.uri == "/tv" || session.uri.startsWith("/tv/")) return serveTv(session)
        // [DLNA-1a] /dlna/...: la biblioteca del teléfono para la TV que la navega con su propio control. Apagada por defecto; solo TV elegidas (ver DlnaServer). Registra por su cuenta, sin nombres de archivo
        if (session.uri.startsWith("/dlna/")) return DlnaServer.serve(context, session)
        // [ROKU-RECEPTOR-5] /mirror/pantalla.m3u8 y /mirror/seg/<n>.ts: la pantalla duplicada como HLS en vivo para el receptor del Roku. Ya pasó la puerta RED-1; va antes del registro para no llenar el /log con un renglón por segmento (MirrorHls anota lo justo)
        if (session.uri == "/mirror/pantalla.m3u8" || session.uri.startsWith("/mirror/seg/")) return serveMirrorHls(session)
        DebugLog.add("TV pide ${session.method} ${session.uri} range=${session.headers["range"] ?: "-"} " +
                "de ${session.headers["remote-addr"] ?: "?"} ua=${session.headers["user-agent"] ?: "-"}")
        try {
            val parts = session.uri.trim('/').split("/")
            // [TV-DIAG-1b] /diag/tono.wav: tono de prueba generado en el teléfono (para «Probar esta TV»)
            if (parts.size == 2 && parts[0] == "diag" && parts[1] == "tono.wav") return serveTono(session)
            // [USB-1] /usb/<clave>.<ext>: archivo de la memoria USB, leído al vuelo
            if (parts.size == 2 && parts[0] == "usb") UsbShare.get(parts[1].substringBeforeLast('.'))?.let { return serveFile(session, it.first, it.second) }
            // [ADIVINA-1] /adivina/<clave>.mp3: la canción de la ronda, sin su etiqueta ID3
            if (parts.size == 2 && parts[0] == "adivina") return serveAdivina(session, parts[1].substringBeforeLast('.'))
            // [ANUNCIO-TV-1b] /voz/<n>.wav: el mensaje de voz grabado en el teléfono (solo vale el último envío)
            if (parts.size == 2 && parts[0] == "voz") return serveVoz(session, parts[1].substringBeforeLast('.').toIntOrNull())
            // [Etapa 13-A.2] /relay/<base64 del enlace>.mp4
            // [Etapa 13-A.3] la extensión dice qué se pide: mp4, m3u8 (lista HLS), ts/m4s (trozos), key…
            if (parts.size == 2 && parts[0] == "relay") return serveRelay(session,
                parts[1].substringBeforeLast('.'), parts[1].substringAfterLast('.', "").lowercase())
            // [LIVE-1] /live/<base64 del enlace .m3u8>.ts: canal HLS entregado como un solo flujo TS continuo
            if (parts.size == 2 && parts[0] == "live") return serveLive(session, parts[1].substringBeforeLast('.'))
            // [ESPEJO-1] /mirror/pantalla.ts: la pantalla del teléfono como flujo TS en vivo
            if (parts.size == 2 && parts[0] == "mirror") return serveMirror(session)
            // [CAMARAS-TV-1] /camara/<n>.ts: una cámara RTSP en la TV
            if (parts.size == 2 && parts[0] == "camara") return serveCamara(session)
            // [FOTOS-TV-1a] /foto/<n>.jpg: la foto que se mostró último en «Fotos a la TV»
            if (parts.size == 2 && parts[0] == "foto") return serveFoto(session, parts[1].substringBeforeLast('.'))
            // [TV-SUBS-1] /sub/<n>.srt: el subtítulo del video que se mandó a la TV
            if (parts.size == 2 && parts[0] == "sub") return serveSub(session, parts[1].substringBeforeLast('.').toIntOrNull(), parts[1].endsWith(".vtt"))
            // [TV-UNIVERSAL-2c] /art/<n>.jpg: la carátula de la canción que se mandó a un Chromecast
            if (parts.size == 2 && parts[0] == "art") return serveArt(parts[1].substringBeforeLast('.').toIntOrNull())
            // [SEMAFORO-3] /conv/<n>.mp4: la copia convertida para la TV
            if (parts.size == 2 && parts[0] == "conv") return serveConv(session, parts[1].substringBeforeLast('.').toIntOrNull())
            if (parts.size == 2) {
                val kind = parts[0]
                val id = parts[1].substringBeforeLast('.').toLongOrNull()
                if (id != null && (kind == "video" || kind == "audio")) {
                    val mime = MediaScanner.mimeFor(parts[1], kind == "audio")
                    val contentUri = if (kind == "video")
                        Uri.parse("content://media/external/video/media/$id")
                    else
                        Uri.parse("content://media/external/audio/media/$id")
                    return serveFile(session, contentUri, mime)
                }
            }
        } catch (e: Exception) {
            DebugLog.add("ERROR sirviendo ${session.uri}: ${e.javaClass.simpleName}: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message}")
        }
        DebugLog.add("404 ${session.uri}")
        return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
    }

    /** [MAGNET-53] Con Range; cada lectura espera a que llegue su pieza. */
    private fun serveTorrent(session: IHTTPSession): Response {
        val a = TorrentStream.actual
        if (a == null || session.uri.removePrefix("/torrent/").substringBeforeLast('.') != a.clave)
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        val cabecera = session.headers["range"]
        val rango = TorrentLogica.rango(cabecera, a.total)
        if (rango == null) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */${a.total}")
            return r
        }
        val (desde, hasta) = rango
        val largo = hasta - desde + 1
        val estado = if (cabecera != null) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        DebugLog.add("MAGNET-53: la TV pide ${session.method} range=${cabecera ?: "-"}")
        val r = if (session.method == Method.HEAD) {
            newFixedLengthResponse(estado, a.mime, "").also { it.addHeader("Content-Length", largo.toString()) }
        } else {
            newFixedLengthResponse(estado, a.mime, TorrentStream.flujo(a, desde, hasta), largo)
        }
        r.addHeader("Accept-Ranges", "bytes")
        if (cabecera != null) r.addHeader("Content-Range", "bytes $desde-$hasta/${a.total}")
        r.addHeader("transferMode.dlna.org", "Streaming")
        r.addHeader("contentFeatures.dlna.org", "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return r
    }

    /** [REMOTO-54] /casa?c=código → lista; /casa/<clave>/v/<id>.mp4, /casa/<clave>/m/<id>.mp3 y /casa/<clave>/canales.m3u. */
    private fun serveCasa(session: IHTTPSession): Response {
        val nada = newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        if (!CasaRemota.encendida() || Guest.isOn(context) || !CasaRemota.permitida(session.headers["remote-addr"] ?: "")) return nada
        fun html(s: String) = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", s)
            .also { it.addHeader("Cache-Control", "no-store") }
        return try {
            val partes = session.uri.trim('/').split("/")
            if (partes.size == 1) {
                val intento = session.parameters["c"]?.firstOrNull() ?: return html(CasaRemota.formulario())
                val k = CasaRemota.entrar(intento) ?: return html(CasaRemota.formulario())
                html(CasaRemota.indice(k, CasaRemota.videos(context), CasaRemota.musica(context), CasaFotos.hayCarpeta(context)))
            } else if (!CasaRemota.vale(partes[1])) {
                nada
            } else if (partes.size == 3 && partes[2] == "canales.m3u") {
                newFixedLengthResponse(Response.Status.OK, "audio/x-mpegurl; charset=utf-8", CasaRemota.m3u(Store.chFavChannels()))
                    .also { it.addHeader("Content-Disposition", "attachment; filename=\"canales-casa.m3u\"") }
            } else if (partes.size == 4 && partes[2] == "v") {
                val id = partes[3].substringBeforeLast('.').toLongOrNull()
                val v = CasaRemota.videos(context).firstOrNull { it.id == id } ?: return nada
                serveFile(session, Uri.parse(v.uriString), MediaScanner.mimeFor(v.name, false))
            } else if (partes.size == 3 && partes[2] == "fotos") {   // [CASA-FOTOS-1]
                val n = session.parameters["p"]?.firstOrNull()?.toIntOrNull() ?: 0
                html(CasaRemota.paginaFotos(partes[1], CasaFotos.listar(context).map { it.clave }, n))
            } else if (partes.size == 4 && (partes[2] == "t" || partes[2] == "f")) {
                val lado = if (partes[2] == "t") 240 else 2048
                val b = CasaFotos.jpeg(context, partes[3].substringBeforeLast('.'), lado) ?: return nada
                newFixedLengthResponse(Response.Status.OK, "image/jpeg", java.io.ByteArrayInputStream(b), b.size.toLong())
                    .also { it.addHeader("Cache-Control", "private, max-age=3600") }
            } else if (partes.size == 4 && partes[2] == "m") {   // [CASA-MUSICA-1]
                val id = partes[3].substringBeforeLast('.').toLongOrNull()
                val m = CasaRemota.musica(context).firstOrNull { it.id == id } ?: return nada
                serveFile(session, Uri.parse(m.uriString), MediaScanner.mimeFor(m.name, true))
            } else nada
        } catch (e: Exception) {
            DebugLog.err("REMOTO-54", e)
            nada
        }
    }

    /** [PUENTE-1b] Entrega un trozo de grabación (video/mp2t, con Range) por su clave al azar. Ya pasó la puerta RED-1. Sin claves ni nombres en el /log (R9). */
    private fun serveGrab(session: IHTTPSession): Response {
        val nada = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        return try {
            val clave = session.uri.removePrefix("/grab/").substringBeforeLast('.')
            val f = GrabEnvio.buscar(Grabaciones.raiz(context), clave)
            if (f == null) {
                DebugLog.add("GRABAR: la TV pidió un trozo que ya no está")
                nada()
            } else {
                DebugLog.add("GRABAR: la TV pide un trozo ${session.method} range=${session.headers["range"] ?: "-"}")
                serveFile(session, Uri.fromFile(f), "video/mp2t")
            }
        } catch (e: Exception) {
            DebugLog.err("GRABAR servir", e)
            nada()
        }
    }

    /** [JUNTOS-25] /juntos (página), /juntos/api/... (login y estado) y /juntos/media/<token>/<n> (el video que se comparte, con Range). Sin claves ni tokens en el /log (R9). */
    private fun serveJuntos(session: IHTTPSession): Response {
        val notFound = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        val ip = session.headers["remote-addr"] ?: ""
        if (session.uri.startsWith("/juntos/media/")) {
            if (session.method != Method.GET && session.method != Method.HEAD) return notFound()
            val p = session.uri.removePrefix("/juntos/media/").split("/")
            val ver = p.getOrNull(1)?.toIntOrNull() ?: return notFound()
            val src = Juntos.mediaFor(p[0], ver, ip) ?: return notFound()
            return try {
                val r = serveFile(session, Uri.parse("content://media/external/video/media/${src.first}"), src.second)
                r.addHeader("Cache-Control", "no-store")
                r.addHeader("Referrer-Policy", "no-referrer")
                r
            } catch (e: Exception) { DebugLog.err("JUNTOS", e); notFound() }
        }
        var reply: MandoWeb.Reply? = null
        try {
            reply = Juntos.handle(session.method.name, session.uri, ip, header = { name -> session.headers[name] })
        } catch (e: Exception) { DebugLog.err("JUNTOS", e) }
        val r = reply ?: return notFound()
        val status = when (r.status) {
            200 -> Response.Status.OK
            401 -> Response.Status.UNAUTHORIZED
            500 -> Response.Status.INTERNAL_ERROR
            else -> Response.Status.BAD_REQUEST   // 409 y 429: la página lee el aviso del cuerpo JSON
        }
        val out = newFixedLengthResponse(status, r.mime, r.body)
        out.addHeader("Cache-Control", "no-store")
        out.addHeader("Referrer-Policy", "no-referrer")
        out.addHeader("X-Content-Type-Options", "nosniff")
        if (r.mime.startsWith("text/html")) {
            out.addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; media-src 'self'; base-uri 'none'; form-action 'none'")
        }
        return out
    }

    /** [TV-UNIVERSAL-4] /tv (página) y /tv/api/state (estado y órdenes). Sin enlaces ni IP en el /log (R9). */
    private fun serveTv(session: IHTTPSession): Response {
        var reply: MandoWeb.Reply? = null
        try {
            reply = WebPlayer.handle(session.method.name, session.uri) { name -> session.parameters[name]?.firstOrNull() }
        } catch (e: Exception) { DebugLog.err("WEB TV", e) }
        val r = reply ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        val out = newFixedLengthResponse(if (r.status == 200) Response.Status.OK else Response.Status.BAD_REQUEST, r.mime, r.body)
        out.addHeader("Cache-Control", "no-store")
        out.addHeader("Referrer-Policy", "no-referrer")
        out.addHeader("X-Content-Type-Options", "nosniff")
        if (r.mime.startsWith("text/html")) {
            out.addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; media-src 'self' blob:; img-src 'self' data:; base-uri 'none'; form-action 'none'")
        }
        return out
    }

    /** [MANDO-WEB-1] /mando (página) y /mando/api/... (login, estado, órdenes). Sin registro de la clave ni de los enlaces en el /log (R9). */
    private fun serveAyuda(session: IHTTPSession): Response {
        val r = try {
            AyudaRemota.handle(session.method.name, session.uri, session.headers["remote-addr"] ?: "",
                { name -> session.headers[name] }, { name -> session.parameters[name]?.firstOrNull() })
        } catch (e: Exception) { DebugLog.err("AYUDA-REMOTA", e); null }
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado")
        val status = when (r.status) {
            200 -> Response.Status.OK
            401 -> Response.Status.UNAUTHORIZED
            else -> Response.Status.BAD_REQUEST
        }
        val out = newFixedLengthResponse(status, r.mime, r.body)
        out.addHeader("Cache-Control", "no-store")
        out.addHeader("X-Content-Type-Options", "nosniff")
        return out
    }

    private fun serveMando(session: IHTTPSession): Response {
        val notFound = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        var reply: MandoWeb.Reply? = null
        try {
            reply = MandoWeb.handle(
                session.method.name, session.uri, session.headers["remote-addr"] ?: "",
                { name -> session.headers[name] },
                { name -> session.parameters[name]?.firstOrNull() })
        } catch (e: Exception) { DebugLog.err("MANDO", e) }
        val r = reply ?: return notFound()
        val status = when (r.status) {
            200 -> Response.Status.OK
            401 -> Response.Status.UNAUTHORIZED
            500 -> Response.Status.INTERNAL_ERROR
            else -> Response.Status.BAD_REQUEST   // 409, 429 y 503: la página lee el aviso del cuerpo JSON
        }
        val out = newFixedLengthResponse(status, r.mime, r.body)
        out.addHeader("Cache-Control", "no-store")
        out.addHeader("Referrer-Policy", "no-referrer")
        out.addHeader("X-Content-Type-Options", "nosniff")
        if (r.mime.startsWith("text/html")) {
            out.addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'")
        }
        return out
    }

    /** [PORTAPAPELES-1] /portapapeles (página) y /portapapeles/api/... (código, lista, guardar, borrar, vaciar). Sin registro de textos ni códigos en el /log (R9). */
    private fun servePortapapeles(session: IHTTPSession): Response {
        val notFound = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        if (session.method == Method.POST) {
            try {
                val len = session.headers["content-length"]?.toIntOrNull() ?: 0
                if (len > 20000) return newFixedLengthResponse(Response.Status.BAD_REQUEST, "application/json; charset=utf-8", "{\"e\":\"Demasiado grande\"}")
                session.parseBody(HashMap<String, String>())
            } catch (e: Exception) { return notFound() }
        }
        var reply: Portapapeles.Reply? = null
        try {
            reply = Portapapeles.handle(context, session.method.name, session.uri, session.headers["remote-addr"] ?: "",
                { name -> session.headers[name] },
                { name -> session.parameters[name]?.firstOrNull() })
        } catch (e: Exception) { DebugLog.err("PORTAPAPELES", e) }
        val r = reply ?: return notFound()
        val status = when (r.status) {
            200 -> Response.Status.OK
            401 -> Response.Status.UNAUTHORIZED
            else -> Response.Status.BAD_REQUEST   // 400 y 429: la página lee el aviso del cuerpo JSON
        }
        val out = newFixedLengthResponse(status, r.mime, r.body)
        out.addHeader("Cache-Control", "no-store")
        out.addHeader("Referrer-Policy", "no-referrer")
        out.addHeader("X-Content-Type-Options", "nosniff")
        if (r.mime.startsWith("text/html")) {
            out.addHeader("Content-Security-Policy", "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'")
        }
        return out
    }

    /** [QR-2a] GET /send/<clave>: botón «Recibir lista» (o «Descargar respaldo», [QR-2b]); con ?go=1 entrega la lista o el archivo del respaldo (una sola vez). Cualquier otra cosa: 404 (sin pistas). */
    private fun serveSend(session: IHTTPSession): Response {
        fun html(body: String): Response {
            val r = newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", body)
            r.addHeader("Cache-Control", "no-store")
            r.addHeader("Referrer-Policy", "no-referrer")
            return r
        }
        val notFound = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        if (session.method != Method.GET) return notFound()
        val tok = session.uri.removePrefix("/send").trim('/')
        if (!QrSend.accept(tok, session.headers["remote-addr"] ?: "")) return notFound()
        val backup = QrSend.isBackup()   // [QR-2b]
        if (session.parameters["go"] == null) return html(QrSend.askHtml(tok, backup))
        if (backup) {
            val txt = QrSend.takeBackup(tok) ?: return notFound()
            val r = newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", txt)
            r.addHeader("Content-Disposition", "attachment; filename=\"castv-respaldo.json\"")
            r.addHeader("Cache-Control", "no-store")
            r.addHeader("Referrer-Policy", "no-referrer")
            return r
        }
        val p = QrSend.take(tok) ?: return notFound()
        return html(QrSend.listHtml(p.first, p.second))
    }

    /** [QR-1] GET /qr/<clave>: formulario; con ?n=nombre&u=enlace recibe la lista. Cualquier otra cosa: 404 (sin pistas). */
    private fun serveQr(session: IHTTPSession): Response {
        fun html(status: Response.Status, body: String): Response {
            val r = newFixedLengthResponse(status, "text/html; charset=utf-8", body)
            r.addHeader("Cache-Control", "no-store")
            r.addHeader("Referrer-Policy", "no-referrer")
            return r
        }
        val notFound = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No encontrado") }
        if (session.method != Method.GET) return notFound()
        val tok = session.uri.removePrefix("/qr").trim('/')
        if (!QrAdd.accept(tok, session.headers["remote-addr"] ?: "")) return notFound()
        val u = session.parameters["u"]?.firstOrNull()
        if (u == null) return html(Response.Status.OK, QrAdd.page(tok, null))
        val err = QrAdd.submit(tok, session.parameters["n"]?.firstOrNull() ?: "", u)
        return if (err == null) html(Response.Status.OK, QrAdd.doneHtml()) else html(Response.Status.OK, QrAdd.page(tok, err))
    }

    /** [Etapa 13-A.2] Baja el mp4 del enlace original y se lo pasa al TV. Sigue redirecciones
     *  (incluido http -> https) y reenvía la cabecera Range para que el TV pueda adelantar. */
    private fun serveRelay(session: IHTTPSession, token: String, ext: String): Response {
        val target = try {
            String(android.util.Base64.decode(token,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)
        } catch (e: Exception) { null }
        if (target == null || !(target.startsWith("http://") || target.startsWith("https://"))) {
            DebugLog.add("  RELAY: enlace no válido")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Enlace no válido")
        }
        // [Etapa 13-A.3] a una lista .m3u8 no se le reenvía Range (se baja entera para reescribirla)
        val range = if (ext == "m3u8") null else session.headers["range"]
        // [NAV-TV-3h] MP4 con un índice grande al final: se entrega con el índice al principio
        if (ext == "mp4") {
            val fs = fastStartFor(target)
            if (fs != null) return serveFastStart(session, fs)
        }
        var conn: HttpURLConnection? = null
        try {
            var current = target
            var hops = 0
            while (true) {
                val c = URL(current).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.requestMethod = "GET"
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CASTV")
                c.setRequestProperty("Accept", "*/*")
                NavHeaders.apply(c, current)   // [NAV-TV-2] Referer, cookies y User-Agent del navegador (solo del mismo sitio)
                if (range != null) c.setRequestProperty("Range", range)
                val code = c.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    hops++
                    if (loc == null || hops > 8) {
                        DebugLog.add("  RELAY: demasiadas redirecciones o sin Location")
                        return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Redirección inválida")
                    }
                    current = URL(URL(current), loc).toString()
                    DebugLog.add("  RELAY redirige ($code) -> $current")
                    continue
                }
                conn = c
                break
            }
            val c = conn ?: return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Sin respuesta del origen")
            val code = c.responseCode
            if (code != 200 && code != 206) {
                DebugLog.add("  RELAY: el origen respondió $code")
                c.disconnect()
                return newFixedLengthResponse(
                    when (code) {
                        404 -> Response.Status.NOT_FOUND
                        416 -> Response.Status.RANGE_NOT_SATISFIABLE
                        else -> Response.Status.INTERNAL_ERROR
                    }, "text/plain", "El origen respondió $code")
            }
            val upMime = c.contentType?.substringBefore(';')?.trim()?.lowercase()
            // [Etapa 13-A.3] lista HLS: se reescribe y se sirve como lista, no como video
            // [ROKU-RECEPTOR-4b] Pluto manda la clave AES (16 bytes) con tipo «mpegurl»: por la extensión se sabe que NO es una lista
            val noEsLista = ext in setOf("key", "ts", "m4s", "aac", "m4a", "mp4", "vtt", "webvtt", "cmfv", "cmfa")
            if (ext == "m3u8" || (upMime != null && upMime.contains("mpegurl") && !noEsLista)) {
                return serveHlsPlaylist(session, c, URL(current))
            }
            val mime = when {
                upMime != null && (upMime.startsWith("video/") || upMime.startsWith("audio/")) -> upMime
                ext == "ts" -> "video/mp2t"            // [Etapa 13-A.3] trozos HLS
                ext == "aac" -> "audio/aac"
                ext == "key" -> "application/octet-stream"
                ext == "vtt" || ext == "webvtt" -> "text/vtt"   // [ROKU-RECEPTOR-4b] subtítulos de Pluto: antes salían como video/mp4
                else -> "video/mp4"
            }
            val len = c.contentLengthLong            // -1 si el origen no dice el tamaño
            val contentRange = c.getHeaderField("Content-Range")
            val acceptRanges = if (code == 206 || c.getHeaderField("Accept-Ranges")?.contains("bytes") == true) "bytes" else "none"
            val status = if (code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK
            // [NAV-ANIME-1] algunos sitios esconden el fragmento de video detrás de una cabecera PNG
            var inicio: ByteArray? = null
            if (ext == "ts" && code == 200 && session.method != Method.HEAD) {
                val cab = ByteArray(8)
                var n = 0
                while (n < cab.size) {
                    val r = c.inputStream.read(cab, n, cab.size - n)
                    if (r < 0) break
                    n += r
                }
                if (n == 8 && cab[0] == 0x89.toByte() && cab[1] == 'P'.code.toByte() && cab[2] == 'N'.code.toByte() && cab[3] == 'G'.code.toByte()) {
                    return serveDisfrazado(c, cab)
                }
                inicio = cab.copyOf(n)
            }
            DebugLog.add("  -> RELAY $code $mime longitud=$len ${if (contentRange != null) "range=$contentRange" else ""}")

            val response: Response
            if (session.method == Method.HEAD) {
                c.disconnect()
                response = newFixedLengthResponse(status, mime, "")
                if (len >= 0) response.addHeader("Content-Length", len.toString())
            } else {
                // [NAV-TV-3c] [ROKU-RELAY-DIAG-1] el diagnóstico del MP4 solo va en enlaces .mp4; los trozos .m4s/.ts de una lista HLS no lo repiten en el /log
                val crudo: InputStream = (if (ext == "mp4") relayDiag(c, mime, token, contentRange, len) else null) ?: RelayStream(c)
                val leido = inicio   // [NAV-ANIME-1] lo ya leído para mirar la cabecera vuelve delante
                val base: InputStream = if (leido != null) java.io.SequenceInputStream(ByteArrayInputStream(leido), crudo) else crudo
                val stream: InputStream = if (mime == "video/mp4" && len > 0L) CutLog(base, len, contentRange ?: "sin rango") else base   // [NAV-TV-3g]
                response = if (len >= 0) newFixedLengthResponse(status, mime, stream, len)
                           else newChunkedResponse(status, mime, stream)
            }
            response.addHeader("Accept-Ranges", acceptRanges)
            if (contentRange != null) response.addHeader("Content-Range", contentRange)
            response.addHeader("transferMode.dlna.org", "Streaming")
            response.addHeader("contentFeatures.dlna.org",
                "DLNA.ORG_OP=${if (acceptRanges == "bytes") "01" else "00"};DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
            return response
        } catch (e: Exception) {
            try { conn?.disconnect() } catch (_: Exception) {}
            DebugLog.add("  RELAY ERROR: ${e.javaClass.simpleName}: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message}")
        }
    }

    /** [NAV-ANIME-1] Fragmento con cabecera PNG delante: se entrega solo el MPEG-TS que viene detrás. */
    private fun serveDisfrazado(c: HttpURLConnection, cab: ByteArray): Response {
        val out = ByteArrayOutputStream()
        out.write(cab)
        try {
            val buf = ByteArray(64 * 1024)
            val ins = c.inputStream
            while (out.size() <= 20_000_000) {
                val r = ins.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
            }
        } finally {
            try { c.disconnect() } catch (_: Exception) {}
        }
        var b = out.toByteArray()
        var desde = -1
        var i = 8
        while (i + 752 < b.size) {   // 5 paquetes seguidos con sincronía 0x47
            if ((0..4).all { b[i + it * 188] == 0x47.toByte() }) { desde = i; break }
            i++
        }
        if (desde < 0) {
            if (b.size > 1000) {
                DebugLog.add("  RELAY ANIME: imagen de ${b.size} bytes sin video dentro")
                return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Sin video")
            }
            // imagen de relleno: un paquete TS vacío para que la TV siga
            b = ByteArray(188) { 0xFF.toByte() }
            b[0] = 0x47; b[1] = 0x1F; b[3] = 0x10
            desde = 0
        }
        val largo = b.size - desde
        DebugLog.add("  -> RELAY ANIME: quitados $desde bytes de disfraz, $largo de video")
        val r = newFixedLengthResponse(Response.Status.OK, "video/mp2t", ByteArrayInputStream(b, desde, largo), largo.toLong())
        r.addHeader("transferMode.dlna.org", "Streaming")
        return r
    }

    /** [NAV-TV-3h] Lo averiguado de cada enlace MP4. Se recuerda también el «no» para que todas las peticiones de la TV
     *  sobre un mismo enlace vean el mismo archivo. */
    private class FastStart(val url: String, val plan: Mp4FastStart.Plan?, val at: Long)
    private val fastStarts = HashMap<String, FastStart>()

    private fun fastStartFor(target: String): FastStart? {
        synchronized(fastStarts) {
            val now = System.currentTimeMillis()
            var f = fastStarts[target]
            if (f == null || now - f.at > 30 * 60_000L) {
                if (fastStarts.size > 20) fastStarts.clear()
                f = probeFastStart(target)
                fastStarts[target] = f
            }
            return if (f.plan != null) f else null
        }
    }

    /** Pide solo el inicio y, si el índice va detrás de los datos, el final del archivo. */
    private fun probeFastStart(target: String): FastStart {
        var url = target
        try {
            val head = ByteArray(65536)
            var n = 0
            var total = -1L
            val first = openRange(target, 0L, head.size - 1L)
            url = first.url.toString()
            try {
                total = first.getHeaderField("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
                val ins = first.inputStream
                while (n < head.size) {
                    val r = ins.read(head, n, head.size - n)
                    if (r < 0) break
                    n += r
                }
            } finally {
                first.disconnect()
            }
            val mdatAt = Mp4FastStart.mdatStart(head, n)
            val moovAt = Mp4Diag.moovOffset(head, n)
            val tailLen = total - moovAt
            if (mdatAt <= 0L || moovAt <= 0L || tailLen < Mp4FastStart.MIN_MOOV || tailLen > 16_000_000L) {
                return FastStart(url, null, System.currentTimeMillis())
            }
            val tail = ByteArray(tailLen.toInt())
            val last = openRange(url, moovAt, total - 1)
            try {
                java.io.DataInputStream(last.inputStream).readFully(tail)
            } finally {
                last.disconnect()
            }
            val plan = Mp4FastStart.plan(total, mdatAt, moovAt, tail)
            DebugLog.add(if (plan != null) "  MP4 FASTSTART: índice de ${plan.moov.size} bytes movido del final al principio"
                         else "  MP4 FASTSTART: índice al final sin mover (se entrega como está)")
            return FastStart(url, plan, System.currentTimeMillis())
        } catch (e: Exception) {
            DebugLog.add("  MP4 FASTSTART: no se pudo preparar (${e.javaClass.simpleName}); se entrega como está")
            return FastStart(url, null, System.currentTimeMillis())
        }
    }

    /** Pide al origen los bytes [from]..[to]; sigue redirecciones y exige respuesta parcial (206). */
    private fun openRange(start: String, from: Long, to: Long): HttpURLConnection {
        var current = start
        for (hop in 0..8) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 10000
            c.readTimeout = 30000
            c.requestMethod = "GET"
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CASTV")
            c.setRequestProperty("Accept", "*/*")
            c.setRequestProperty("Accept-Encoding", "identity")
            NavHeaders.apply(c, current)
            c.setRequestProperty("Range", "bytes=$from-$to")
            val code = c.responseCode
            if (code == 206) return c
            val loc = c.getHeaderField("Location")
            c.disconnect()
            if (loc == null || (code !in 301..303 && code != 307 && code != 308)) throw java.io.IOException("origen $code")
            current = URL(URL(current), loc).toString()
        }
        throw java.io.IOException("demasiadas redirecciones")
    }

    private fun serveFastStart(session: IHTTPSession, fs: FastStart): Response =
        serveRanged(session, fs.plan!!.fileLen, fs.plan, "RELAY") { a, b -> RelayStream(openRange(fs.url, a, b)) }

    /** [SEMAFORO-3] La copia de la caché; su índice va al final, así que se adelanta igual que en los enlaces (3h). */
    private var convPlan: Pair<String, Mp4FastStart.Plan?>? = null

    private fun serveConv(session: IHTTPSession, n: Int?): Response {
        val f = if (n == null) null else TvConvert.file(context, n)
        if (f == null || !f.isFile || f.length() <= 0L) return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        val plan = synchronized(this) {
            val key = f.name + ":" + f.length()
            val c = convPlan
            if (c != null && c.first == key) c.second else localPlan(f).also { convPlan = key to it }
        }
        return serveRanged(session, f.length(), plan, "CONVERTIDO") { a, _ -> FileInputStream(f).also { it.channel.position(a) } }
    }

    private fun localPlan(f: java.io.File): Mp4FastStart.Plan? = try {
        java.io.RandomAccessFile(f, "r").use { r ->
            val total = r.length()
            val head = ByteArray(minOf(total, 65536L).toInt())
            r.readFully(head)
            val mdatAt = Mp4FastStart.mdatStart(head, head.size)
            val moovAt = Mp4Diag.moovOffset(head, head.size)
            val tailLen = total - moovAt
            if (mdatAt <= 0L || moovAt <= 0L || tailLen < Mp4FastStart.MIN_MOOV || tailLen > 16_000_000L) null
            else {
                val tail = ByteArray(tailLen.toInt())
                r.seek(moovAt)
                r.readFully(tail)
                Mp4FastStart.plan(total, mdatAt, moovAt, tail)
            }
        }
    } catch (e: Exception) {
        DebugLog.err("CONVERTIDO índice", e)
        null
    }

    /** Sirve un video de [total] bytes con rangos; con [plan] se entrega con el índice al inicio. [open] abre el original desde un byte. */
    private fun serveRanged(session: IHTTPSession, total: Long, plan: Mp4FastStart.Plan?, label: String,
                            open: (Long, Long) -> InputStream): Response {
        val range = session.headers["range"]
        var from = 0L
        var to = total - 1
        val m = if (range == null) null else Regex("bytes=(\\d*)-(\\d*)").matchEntire(range.trim())
        if (m != null) {
            val a = m.groupValues[1].toLongOrNull()
            val b = m.groupValues[2].toLongOrNull()
            if (a != null) {
                from = a
                if (b != null) to = minOf(b, to)
            } else if (b != null) {
                from = maxOf(0L, total - b)
            }
        }
        if (from > to) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "Rango no válido")
            r.addHeader("Content-Range", "bytes */$total")
            return r
        }
        val len = to - from + 1
        val status = if (m != null) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val contentRange = if (m != null) "bytes $from-$to/$total" else null
        DebugLog.add("  -> $label ${if (m != null) 206 else 200} video/mp4 longitud=$len ${contentRange ?: ""}" + (if (plan != null) " (índice al inicio)" else ""))
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(status, "video/mp4", "")
            response.addHeader("Content-Length", len.toString())
        } else {
            val tramos = plan?.parts(from, to) ?: listOf(Mp4FastStart.Part(false, from, len))
            val body = Mp4FastStart.Stream(plan?.moov ?: ByteArray(0), tramos, open)
            response = newFixedLengthResponse(status, "video/mp4", CutLog(body, len, contentRange ?: "sin rango"), len)
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (contentRange != null) response.addHeader("Content-Range", contentRange)
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org", "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }

    /** [NAV-TV-3c] Un MP4 por enlace se revisa una sola vez por parte (inicio y final): el /log dice qué códec trae. */
    private val diagSeen = HashSet<String>()

    private fun relayDiag(c: HttpURLConnection, mime: String, token: String, contentRange: String?, len: Long): InputStream? {
        if (mime != "video/mp4") return null
        val start = contentRange?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: 0L
        val head = start == 0L
        if (!head && (len <= 0L || len > 16_000_000L)) return null
        val key = token + (if (head) "|h" else "|t")
        val fresh = synchronized(diagSeen) {
            if (diagSeen.size > 40) diagSeen.clear()
            diagSeen.add(key)
        }
        if (!fresh) return null
        val limit = if (head) 2_000_000 else minOf(len, 4_000_000L).toInt()
        val where = if (head) "inicio del archivo" else "final del archivo, desde el byte $start"
        val url = c.url.toString()   // [NAV-TV-3f] ya sin redirecciones
        return DiagStream(c, limit) { b, n ->
            DebugLog.add("  " + Mp4Diag.report(b, n, where))
            if (head) {
                val off = Mp4Diag.moovOffset(b, n)
                if (off > 0L) probeMoov(url, off)
            }
        }
    }

    /** [NAV-TV-3f] El TV a veces corta la lectura del índice (moov) antes de acabar y el diagnóstico queda incompleto. Cuando el
     *  inicio del MP4 dice que el índice va al final, CASTV lo pide aparte (solo desde su byte, máx. 6 MB) y escribe en el /log
     *  el códec, perfil y tamaño. No toca lo que se manda al TV; una sola vez por enlace; si el origen no contesta 206, lo anota. */
    private fun probeMoov(url: String, off: Long) {
        val t = Thread {
            var c: HttpURLConnection? = null
            try {
                c = URL(url).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 10000
                c.readTimeout = 20000
                c.requestMethod = "GET"
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CASTV")
                c.setRequestProperty("Accept", "*/*")
                NavHeaders.apply(c, url)
                c.setRequestProperty("Range", "bytes=$off-")
                val code = c.responseCode
                if (code == 206) {
                    val buf = ByteArray(6_000_000)
                    var n = 0
                    val ins = c.inputStream
                    while (n < buf.size) {
                        val r = ins.read(buf, n, buf.size - n)
                        if (r < 0) break
                        n += r
                    }
                    DebugLog.add("  " + Mp4Diag.report(buf, n, "índice al final, leído aparte desde el byte $off"))
                } else {
                    DebugLog.add("  MP4 (índice al final): lectura aparte desde el byte $off, el origen respondió $code")
                }
            } catch (e: Exception) {
                DebugLog.add("  MP4 (índice al final): lectura aparte falló (${e.javaClass.simpleName})")
            } finally {
                try { c?.disconnect() } catch (_: Exception) {}
            }
        }
        t.isDaemon = true
        t.start()
    }

    /** [NAV-TV-3c] Como RelayStream, pero guarda una copia de los primeros [limit] bytes y avisa una sola vez (al llenarse,
     *  al terminar o al cerrar) para revisarlos. No cambia lo que lee el TV. */
    private class DiagStream(
        private val conn: HttpURLConnection,
        private val limit: Int,
        private val onDone: (ByteArray, Int) -> Unit
    ) : FilterInputStream(conn.inputStream) {
        private val buf = ByteArray(limit)
        private var n = 0
        private var fired = false

        private fun fire() {
            if (fired) return
            fired = true
            try { onDone(buf, n) } catch (_: Exception) {}
        }

        private fun take(b: ByteArray, off: Int, k: Int) {
            val c = minOf(k, limit - n)
            if (c > 0) {
                System.arraycopy(b, off, buf, n, c)
                n += c
                if (n >= limit) fire()
            }
        }

        override fun read(): Int {
            val v = super.read()
            if (v >= 0) take(byteArrayOf(v.toByte()), 0, 1) else fire()
            return v
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = super.read(b, off, len)
            if (r > 0) take(b, off, r) else if (r < 0) fire()
            return r
        }

        override fun close() {
            fire()
            try { super.close() } catch (_: Exception) {}
            try { conn.disconnect() } catch (_: Exception) {}
        }
    }

    /** [Etapa 13-A.3] Baja la lista HLS (.m3u8), reescribe cada enlace para que pase por /relay y se la
     *  sirve al TV. [base] es la URL final (tras redirecciones) para resolver enlaces relativos. */
    private fun serveHlsPlaylist(session: IHTTPSession, c: HttpURLConnection, base: URL): Response {
        val raw = try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 2_000_000) break
                }
            }
            out.toByteArray()
        } finally {
            try { c.disconnect() } catch (_: Exception) {}
        }
        val text = String(raw, Charsets.UTF_8)
        if (raw.size > 2_000_000 || !text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) {
            DebugLog.add("  RELAY HLS: no parece una lista .m3u8 válida (${raw.size} bytes)")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "No es una lista HLS válida")
        }
        val host = session.headers["host"]      // ip:puerto con el que el TV llegó al teléfono
        val out = rewriteM3u8(text, base, host)
        val links = out.lines().count { it.isNotBlank() && !it.startsWith("#") }
        DebugLog.add("  -> RELAY HLS lista: $links enlaces reescritos (host=${host ?: "relativo"})")
        val bytes = out.toByteArray(Charsets.UTF_8)
        val response = newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl",
            ByteArrayInputStream(bytes), bytes.size.toLong())
        response.addHeader("Cache-Control", "no-cache")
        response.addHeader("transferMode.dlna.org", "Streaming")
        return response
    }

    /** [Etapa 13-A.3] Cambia cada enlace de la lista (líneas sueltas y URI="…" de #EXT-X-KEY, #EXT-X-MAP,
     *  #EXT-X-MEDIA…) por http://host/relay/<base64>.<ext>. Los relativos se resuelven contra [base]. */
    private fun rewriteM3u8(text: String, base: URL, host: String?): String {
        val prefix = if (host != null) "http://$host" else ""
        fun proxy(ref: String): String {
            val abs = try { URL(base, ref).toString() } catch (e: Exception) { return ref }
            if (!(abs.startsWith("http://") || abs.startsWith("https://"))) return ref
            val tok = android.util.Base64.encodeToString(abs.toByteArray(Charsets.UTF_8),
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
            val ext = abs.substringBefore('#').substringBefore('?')
                .substringAfterLast('/', "").substringAfterLast('.', "").lowercase()
            val e = if (ext in setOf("image", "png", "jpg", "jpeg")) "ts"   // [NAV-ANIME-1] en una lista HLS son fragmentos disfrazados
                else if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else "ts"
            return "$prefix/relay/$tok.$e"
        }
        val uriAttr = Regex("URI=\"([^\"]*)\"")
        val sb = StringBuilder()
        for (line in text.split("\n")) {
            val l = line.trimEnd('\r')
            when {
                l.isBlank() -> sb.append(l)
                l.startsWith("#") -> sb.append(uriAttr.replace(l) { m -> "URI=\"" + proxy(m.groupValues[1]) + "\"" })
                else -> sb.append(proxy(l.trim()))
            }
            sb.append("\n")
        }
        return sb.toString()
    }

    // ===================== [LIVE-1] Canal HLS como un solo flujo TS continuo =====================

    private class HttpFail(val code: Int) : Exception("HTTP $code")
    private class LiveUnsupported(msg: String) : Exception(msg)

    private object LiveHttp {
        /** Abre [url] siguiendo redirecciones (igual que serveRelay). Devuelve la conexión y la URL final. */
        fun open(url: String, readTimeout: Int, connectTimeout: Int = 10000): Pair<HttpURLConnection, String> {
            var current = url
            var hops = 0
            while (true) {
                val c = URL(current).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = connectTimeout
                c.readTimeout = readTimeout
                c.requestMethod = "GET"
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) CASTV")
                c.setRequestProperty("Accept", "*/*")
                // [GZIP-1] sin compresión: evita el error "ISIZE ... 0xffffffff" del GZIP automático de Android
                c.setRequestProperty("Accept-Encoding", "identity")
                NavHeaders.apply(c, current)   // [NAV-TV-2]
                val code = c.responseCode
                if (code in 301..303 || code == 307 || code == 308) {
                    val loc = c.getHeaderField("Location")
                    c.disconnect()
                    hops++
                    if (loc == null || hops > 8) throw HttpFail(code)
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code != 200) {
                    c.disconnect()
                    throw HttpFail(code)
                }
                return Pair(c, current)
            }
        }

        /** Baja una lista de texto (máx. 2 MB). Devuelve el texto y la URL final. */
        fun text(url: String): Pair<String, String> {
            val opened = open(url, 15000)
            val c = opened.first
            try {
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                // [GZIP-1] si el servidor comprime aunque se pidió identity, se descomprime a mano
                val src: InputStream = if (c.contentEncoding.equals("gzip", ignoreCase = true))
                    java.util.zip.GZIPInputStream(c.inputStream) else c.inputStream
                src.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 2_000_000) break
                    }
                }
                val body = String(out.toByteArray(), Charsets.UTF_8)
                if (!DashDiag.isDash(url)) return Pair(body, opened.second)
                // [DASH-2b] la lista DASH se entrega al resto de /live como si fuera HLS
                if (!url.contains('#')) DebugLog.add("DASH: " + DashDiag.summary(body).replace("\n", " | "))
                val hls = try { DashHls.playlist(url, opened.second, body) } catch (e: DashHls.Unsupported) {
                    DebugLog.add("DASH: no se puede enviar: ${e.message}")
                    throw LiveUnsupported(e.message ?: "DASH")
                }
                return Pair(hls, url)
            } finally {
                try { c.disconnect() } catch (_: Exception) {}
            }
        }
    }

    /** InputStream que va bajando los fragmentos .ts de una lista HLS, uno tras otro, y los entrega
     *  como un solo flujo continuo. Si la lista es maestra elige la variante de menor BANDWIDTH. */
    private class LiveHlsStream(private val startUrl: String) : InputStream() {
        private var mediaUrl: String? = null
        private val sent = LinkedHashSet<String>()
        private val pending = ArrayDeque<String>()
        private var first = true
        private var endList = false
        private var targetMs = 6000L
        @Volatile private var cur: InputStream? = null   // [RECUP-1] @Volatile: lo cierra el vigilante del hub
        @Volatile private var curConn: HttpURLConnection? = null
        @Volatile private var closed = false
        private var count = 0
        private var keyLogged = false
        private var total = 0L            // [LIVE-1e] bytes entregados al TV
        private var segFirst = false      // [LIVE-1e] falta mirar el primer byte del fragmento actual
        @Volatile var qUsed = -1          // [APRENDE-27] calidad (0 a 2) con que se eligió la variante
        private var curBw = 0L            // [LIVE-VELOCIDAD-1] BANDWIDTH declarado de la variante elegida (0 = no se sabe)
        private var segBytes = 0L         // [LIVE-VELOCIDAD-1] bytes bajados del fragmento actual
        private val lentitud = CanalLento()   // [CANAL-LENTO-1]
        private var segReadNs = 0L        // [LIVE-VELOCIDAD-1] tiempo dentro de la lectura de red (sin esperar al TV)
        // [LIVE-1d] cifrado AES-128: por fragmento -> (URL de la clave, IV en hexadecimal o null, número de secuencia)
        private val segKey = HashMap<String, Triple<String, String?, Long>>()
        private val keyCache = HashMap<String, ByteArray>()
        // [MUS-1] audio en una lista aparte (#EXT-X-MEDIA:TYPE=AUDIO): se baja y se une al video fragmento a fragmento
        @Volatile private var audioListUrl: String? = null   // [LIVE-3] @Volatile: lo toca también el hilo del audio
        private val audioBySeq = LinkedHashMap<Long, String>()   // número de secuencia -> URL del fragmento de audio
        private val audioKeyBySeq = HashMap<Long, Pair<String, String?>>()   // [LIVE-AUDIO-1] secuencia -> (URL de la clave AES-128, IV en hexadecimal o null)
        private val segSeq = HashMap<String, Long>()             // URL del fragmento de video -> número de secuencia
        private val tsMux = TsMux()
        // [NAV-TV-3b] HLS en fMP4 (#EXT-X-MAP): cada fragmento se convierte a MPEG-TS en el teléfono (Fmp4ToTs)
        private val segMap = HashMap<String, String>()        // URL del fragmento de video -> URL de su archivo de inicio
        private val audioMapBySeq = HashMap<Long, String>()   // secuencia de audio -> URL de su archivo de inicio
        private val initCache = HashMap<String, Fmp4ToTs.Init>()
        private val vConv = Fmp4ToTs()
        private val aConv = Fmp4ToTs()
        private var firstMap: String? = null
        private var mapLogged = false
        private val audioLock = java.util.concurrent.locks.ReentrantLock()   // [LIVE-3] un solo hilo toca la lista de audio a la vez
        private var muxLogged = 0
        private var audioKeyLogged = false   // [LIVE-AUDIO-1] avisar una sola vez en el /log
        private var muxFails = 0
        @Volatile var netMs = 0L              // [LIVE-ATASCO-PLUTO-1] última vez que llegaron bytes de un fragmento por la red
            private set
        @Volatile var aheadBytes = 0L         // [LIVE-ATASCO-PLUTO-1b] colchón del hub: bytes producidos que la TV aún no pidió
        private var lastOutBytes = 0          // tamaño del último fragmento entregado (para pasar el colchón a ms)
        private val jobs = java.util.concurrent.ConcurrentHashMap<Long, AudioJob>()   // audio en marcha o ya precargado, por secuencia
        private var sumN = 0; private var sumOk = 0; private var sumPub = 0; private var sumSlow = 0
        private var sumPre = 0; private var sumWait = 0L
        private var refreshFails = 0     // [RECUP-1] lecturas seguidas de la lista que fallaron
        private var skipFails = 0        // [RECUP-1] fragmentos seguidos que no se pudieron abrir

        /** Primera lectura de la lista (antes de contestarle al TV): lanza LiveUnsupported si no se puede. */
        fun prepare() {
            refresh()
            // [LIVE-ATASCO-PLUTO-1c] marca en el registro: confirma qué APK generó el /log
            if (audioListUrl != null) DebugLog.add("  LIVE audio aparte: diagnóstico 1c activo")
            // [NAV-TV-3b] con fMP4 se baja y revisa ya el archivo de inicio, para avisar antes de enviar si no es H.264 con AAC
            val fm = firstMap
            if (fm != null) initFor(fm)
        }

        /** [AVISO-HLS] true si, tras la primera lectura, hay al menos un fragmento por entregar. */
        fun hasSegments(): Boolean = pending.isNotEmpty()

        /** [RECUP-1] true si la lista terminó de verdad (#EXT-X-ENDLIST) y no queda nada: fin normal, no se reabre. */
        fun isFinished(): Boolean = endList && pending.isEmpty()

        /** [RECUP-1] Espera [ms] en pasos cortos, saliendo en cuanto se cierra el flujo. */
        private fun sleepOr(ms: Long) {
            var slept = 0L
            while (slept < ms && !closed) {
                try { Thread.sleep(250) } catch (_: InterruptedException) {}
                slept += 250
            }
        }

        /** [CALIDAD-1] Elige la variante según Ajustes › Emisión al TV › Calidad en TV. */
        private fun pickByQuality(pool: List<Triple<Long, String, Boolean>>): Triple<Long, String, Boolean> {
            val sorted = pool.sortedBy { it.first }
            val known = sorted.filter { it.first < Long.MAX_VALUE - 1 }.ifEmpty { sorted }
            var q = MediaServer.liveQuality
            if (System.currentTimeMillis() < MediaServer.liveLowUntil) {   // [AHORRO-RED-1] el aviso de red medida pidió la calidad más baja
                q = 0
                DebugLog.add("  LIVE calidad baja pedida por el aviso de Wi-Fi de uso medido")
            } else if (q == 3) {   // [CALIDAD-2] automática: según la última medida de la red
                val auto = NetMeter.autoQuality()
                q = auto.first
                DebugLog.add("  LIVE calidad automática " + auto.second)
                val learned = NetLearn.adjust(q)   // [APRENDE-27] baja un escalón si a esta hora esta TV se atascó antes
                if (learned.first != q) DebugLog.add("  LIVE calidad automática " + learned.second + " → " + learned.first)
                q = learned.first
            }
            qUsed = q.coerceIn(0, 2)   // [APRENDE-27]
            return when (q) {
                2 -> known.last()
                1 -> known[(known.size - 1) / 2]
                else -> sorted.first()
            }
        }

        private fun resolveMedia() {
            val (text, base) = LiveHttp.text(startUrl)
            if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) throw LiveUnsupported("no es una lista HLS")
            if (!text.contains("#EXT-X-STREAM-INF")) { mediaUrl = base; return }
            val lines = text.lines().map { it.trim() }
            // candidatos: (bandwidth, url, esVideoAvc)
            val cands = ArrayList<Triple<Long, String, Boolean>>()
            val audioGroups = HashMap<String, String>()   // [MUS-1] URL de la variante -> AUDIO="grupo"
            var i = 0
            while (i < lines.size) {
                val l = lines[i]
                if (l.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = Regex("BANDWIDTH=(\\d+)").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: (Long.MAX_VALUE - 1)
                    val codecs = Regex("CODECS=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                    val videoOk = codecs == null || codecs.contains("avc1")
                    var j = i + 1
                    while (j < lines.size && (lines[j].isBlank() || lines[j].startsWith("#"))) j++
                    if (j < lines.size) {
                        val vurl = URL(URL(base), lines[j]).toString()
                        cands.add(Triple(bw, vurl, videoOk))
                        val ag = Regex("AUDIO=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                        if (ag != null) audioGroups[vurl] = ag
                    }
                    i = j
                }
                i++
            }
            if (cands.isEmpty()) throw LiveUnsupported("lista maestra sin variantes")
            val pool = cands.filter { it.third }.ifEmpty { cands }
            val best = pickByQuality(pool)   // [CALIDAD-1] (Baja = la de menor BANDWIDTH, igual que antes)
            mediaUrl = best.second
            curBw = if (best.first >= Long.MAX_VALUE - 1) 0L else best.first   // [LIVE-VELOCIDAD-1]
            // [MUS-1] si el audio va en una lista aparte, se anota para unirlo al video
            audioListUrl = null
            val grp = audioGroups[best.second]
            if (grp != null) {
                var chosen: String? = null
                for (ml in lines) {
                    if (!ml.startsWith("#EXT-X-MEDIA") || !ml.contains("TYPE=AUDIO")) continue
                    if (Regex("GROUP-ID=\"([^\"]*)\"").find(ml)?.groupValues?.get(1) != grp) continue
                    val uri = Regex("URI=\"([^\"]*)\"").find(ml)?.groupValues?.get(1) ?: continue
                    val abs = URL(URL(base), uri).toString()
                    if (ml.contains("DEFAULT=YES")) { chosen = abs; break }
                    if (chosen == null) chosen = abs
                }
                audioListUrl = chosen
                if (chosen != null) DebugLog.add("  LIVE audio aparte (grupo $grp): $chosen")
            }
            DebugLog.add("  LIVE variante elegida (calidad ${MediaServer.liveQuality}) BANDWIDTH=${if (best.first >= Long.MAX_VALUE - 1) "?" else best.first.toString()} -> ${best.second}")
        }

        /** Lee la lista hija y agrega a [pending] los fragmentos nuevos. */
        private fun refresh() {
            var retried = false
            while (true) {
                try {
                    if (mediaUrl == null) resolveMedia()
                    val mu = mediaUrl ?: throw LiveUnsupported("no se pudo resolver la lista hija")
                    val (text, base) = LiveHttp.text(mu)
                    parse(text, base)
                    return
                } catch (e: HttpFail) {
                    if (!retried && (e.code == 403 || e.code == 404 || e.code == 410)) {
                        retried = true
                        mediaUrl = null
                        DebugLog.add("  LIVE la lista dio ${e.code}: se vuelve a resolver desde el enlace original")
                        continue
                    }
                    throw e
                }
            }
        }

        private fun parse(text: String, base: String) {
            if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) throw LiveUnsupported("la lista hija no es válida")
            val segs = ArrayList<String>()
            var sawEnd = false
            var mediaSeq = 0L
            var curKey: String? = null
            var curIv: String? = null
            var curMap: String? = null   // [NAV-TV-3b]
            for (raw in text.lines()) {
                val l = raw.trim()
                if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    mediaSeq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                } else if (l.startsWith("#EXT-X-KEY")) {
                    val method = Regex("METHOD=([A-Z0-9-]+)").find(l)?.groupValues?.get(1) ?: "?"
                    if (method == "NONE") { curKey = null; curIv = null }
                    else if (method == "AES-128") {
                        val uri = Regex("URI=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                            ?: throw LiveUnsupported("AES-128 sin URI de clave")
                        curKey = URL(URL(base), uri).toString()
                        curIv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(l)?.groupValues?.get(1)
                        if (!keyLogged) { keyLogged = true; DebugLog.add("  LIVE cifrado AES-128 (se descifra en el teléfono)") }
                    } else throw LiveUnsupported("cifrado $method (solo se soporta AES-128)")
                } else if (l.startsWith("#EXT-X-MAP")) {
                    // [NAV-TV-3b] fMP4: archivo de inicio; los fragmentos se convierten a TS (Fmp4ToTs)
                    if (l.contains("BYTERANGE")) throw LiveUnsupported("fMP4 con rangos de bytes")
                    val muri = Regex("URI=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                        ?: throw LiveUnsupported("EXT-X-MAP sin URI")
                    curMap = URL(URL(base), muri).toString()
                    if (firstMap == null) firstMap = curMap
                } else if (l.startsWith("#EXT-X-BYTERANGE") && curMap != null) {
                    throw LiveUnsupported("fMP4 con rangos de bytes")
                } else if (l.startsWith("#EXT-X-TARGETDURATION:")) {
                    targetMs = (l.substringAfter(':').trim().toLongOrNull() ?: 6L) * 1000L
                } else if (l.startsWith("#EXT-X-ENDLIST")) {
                    sawEnd = true
                } else if (l.isNotBlank() && !l.startsWith("#")) {
                    val abs = URL(URL(base), l).toString()
                    val ext = abs.substringBefore('#').substringBefore('?').substringAfterLast('.', "").lowercase()
                    if (curMap == null && (ext == "m4s" || ext == "mp4" || ext == "cmfv" || ext == "cmfa")) throw LiveUnsupported("fragmentos .$ext")
                    if (curKey != null) segKey[abs] = Triple(curKey, curIv, mediaSeq + segs.size)
                    if (abs !in sent) {
                        segSeq[abs] = mediaSeq + segs.size   // [MUS-1]
                        val cm = curMap
                        if (cm != null) segMap[abs] = cm   // [NAV-TV-3b]
                    }
                    segs.add(abs)
                }
            }
            endList = sawEnd
            var fresh = segs.filter { it !in sent }
            if (first) {
                first = false
                // en vivo se arranca cerca del final de la lista; en una lista cerrada, desde el principio
                if (!sawEnd && fresh.size > 3) fresh = fresh.takeLast(3)
                // [MUS-1] los viejos que no se entregan se marcan como ya vistos (antes salían como "nuevos" en la
                // lectura siguiente y se entregaban fuera de orden)
                val keep = fresh.toHashSet()
                for (s in segs) if (s !in keep) { sent.add(s); segSeq.remove(s); segMap.remove(s) }
                DebugLog.add("  LIVE lista: ${segs.size} fragmentos, empieza con ${fresh.size}, fin=${sawEnd}, duracion objetivo=${targetMs / 1000}s")
            }
            for (u in fresh) { pending.addLast(u); sent.add(u) }
            // [MUS-1] solo hace falta recordar los fragmentos que siguen en la lista (los demás ya no reaparecen)
            if (sent.size > 600) sent.retainAll(segs.toHashSet())
        }

        private fun closeCur() {
            try { cur?.close() } catch (_: Exception) {}
            try { curConn?.disconnect() } catch (_: Exception) {}
            cur = null
            curConn = null
        }

        private fun fetchKey(uri: String): ByteArray {
            val opened = LiveHttp.open(uri, 15000)
            try {
                val k = ByteArray(16)
                var got = 0
                opened.first.inputStream.use { ins ->
                    while (got < 16) { val n = ins.read(k, got, 16 - got); if (n < 0) break; got += n }
                }
                if (got != 16) throw LiveUnsupported("clave AES de $got bytes (se esperaban 16)")
                return k
            } finally { try { opened.first.disconnect() } catch (_: Exception) {} }
        }

        /** [LIVE-AUDIO-1] Clave AES-128 en caché. Con candado: la piden el hilo del video y el del audio. */
        private fun keyFor(uri: String): ByteArray = synchronized(keyCache) { keyCache.getOrPut(uri) { fetchKey(uri) } }

        /** [LIVE-AUDIO-1] Descifra un fragmento de audio AES-128 (CBC). Sin IV en la lista, el IV es el número de secuencia. */
        private fun decryptAudio(data: ByteArray, keyUrl: String, ivHex: String?, seq: Long): ByteArray {
            val iv = ByteArray(16)
            if (ivHex != null) {
                val hex = ivHex.padStart(32, '0').takeLast(32)
                for (b in 0 until 16) iv[b] = hex.substring(b * 2, b * 2 + 2).toInt(16).toByte()
            } else {
                var n = seq
                for (b in 15 downTo 8) { iv[b] = (n and 0xff).toByte(); n = n shr 8 }
            }
            val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(keyFor(keyUrl), "AES"),
                javax.crypto.spec.IvParameterSpec(iv))
            return cipher.doFinal(data)
        }

        /** [NAV-ANIME-2] Si el fragmento trae una cabecera PNG delante, entrega solo el MPEG-TS que viene detrás. */
        private fun sinDisfraz(ins: InputStream): InputStream {
            val p = java.io.PushbackInputStream(ins, 8)
            val cab = ByteArray(8)
            var n = 0
            while (n < cab.size) {
                val r = p.read(cab, n, cab.size - n)
                if (r < 0) break
                n += r
            }
            if (!(n == 8 && cab[0] == 0x89.toByte() && cab[1] == 'P'.code.toByte() && cab[2] == 'N'.code.toByte() && cab[3] == 'G'.code.toByte())) {
                if (n > 0) p.unread(cab, 0, n)
                return p
            }
            val out = ByteArrayOutputStream()
            out.write(cab)
            val buf = ByteArray(64 * 1024)
            while (out.size() <= 20_000_000) {
                val r = p.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
            }
            val b = out.toByteArray()
            var i = 8
            while (i + 752 < b.size) {
                if ((0..4).all { b[i + it * 188] == 0x47.toByte() }) return ByteArrayInputStream(b, i, b.size - i)
                i++
            }
            return ByteArrayInputStream(ByteArray(0))   // imagen de relleno: fragmento vacío
        }

        private fun openSegment(u: String): Boolean {
            for (t in 1..3) {
                if (closed) return false
                try {
                    val opened = LiveHttp.open(u, 20000)
                    curConn = opened.first
                    val ki = segKey.remove(u)
                    cur = if (ki == null) sinDisfraz(opened.first.inputStream) else {   // [NAV-ANIME-2]
                        val key = keyFor(ki.first)   // [LIVE-AUDIO-1]
                        val iv = ByteArray(16)
                        val ivHex = ki.second
                        if (ivHex != null) {
                            val hex = ivHex.padStart(32, '0').takeLast(32)
                            for (b in 0 until 16) iv[b] = hex.substring(b * 2, b * 2 + 2).toInt(16).toByte()
                        } else {
                            var n = ki.third
                            for (b in 15 downTo 8) { iv[b] = (n and 0xff).toByte(); n = n shr 8 }
                        }
                        val cipher = javax.crypto.Cipher.getInstance("AES/CBC/PKCS5Padding")
                        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"),
                            javax.crypto.spec.IvParameterSpec(iv))
                        javax.crypto.CipherInputStream(opened.first.inputStream, cipher)
                    }
                    count++
                    segFirst = true
                    segBytes = 0L; segReadNs = 0L   // [LIVE-VELOCIDAD-1]
                    if (count <= 5 || count % 5 == 0) DebugLog.add("  LIVE fragmento $count" + (if (muxFails > 0) " (sin audio hasta ahora: $muxFails)" else ""))
                    return true
                } catch (e: Exception) {
                    DebugLog.add("  LIVE fragmento falló ($t/3): ${e.javaClass.simpleName}: ${e.message}")
                    // [LIVE-3] un 404/410 es un fragmento que ya salió de la lista del servidor: reintentar no sirve
                    if (e is HttpFail && (e.code == 404 || e.code == 410)) return false
                    try { Thread.sleep(500) } catch (_: InterruptedException) {}
                }
            }
            return false
        }

        /** Deja abierto el siguiente fragmento. false = no hay más (o se cortó). */
        private fun nextSegment(): Boolean {
            var idleMs = 0L
            var failMs = 0L   // [RECUP-1] espera acumulada por fallos al leer la lista
            while (!closed) {
                if (pending.isEmpty()) {
                    if (endList) return false
                    try {
                        refresh()
                        refreshFails = 0
                    } catch (e: LiveUnsupported) {
                        throw e
                    } catch (e: Exception) {
                        // [RECUP-1] un fallo pasajero de la lista ya no mata el canal: se espera y se reintenta
                        refreshFails++
                        val back = minOf(8000L, 1000L shl minOf(refreshFails - 1, 3))
                        DebugLog.add("  LIVE lista falló ($refreshFails): ${e.javaClass.simpleName}: ${e.message}; reintento en ${back / 1000} s")
                        failMs += back
                        if (failMs > 45_000L) {
                            DebugLog.add("  LIVE la lista no responde desde hace 45 s: se corta")
                            return false
                        }
                        sleepOr(back)
                        continue
                    }
                    if (pending.isEmpty()) {
                        if (endList) return false
                        if (idleMs > 90_000L) {
                            DebugLog.add("  LIVE sin fragmentos nuevos por 90 s: se corta")
                            return false
                        }
                        val wait = maxOf(1000L, targetMs / 2)
                        var slept = 0L
                        while (slept < wait && !closed) {
                            try { Thread.sleep(250) } catch (_: InterruptedException) {}
                            slept += 250
                        }
                        idleMs += wait
                        continue
                    }
                }
                // [LIVE-3] en vivo, si la cola creció (se atrasó 3 o más fragmentos), lo viejo ya no existe en el servidor
                // (404): se salta a lo más nuevo y se vuelve al directo, en vez de arrastrar el atraso para siempre
                if (!endList && count > 0 && pending.size > 2) {
                    val drop = pending.size - 2
                    repeat(drop) { val old = pending.removeFirst(); segSeq.remove(old); segKey.remove(old); segMap.remove(old) }
                    DebugLog.add("  LIVE atrasado: se saltan $drop fragmentos para volver al directo")
                }
                val vu = pending.removeFirst()
                if (!openSegment(vu)) {
                    if (closed) return false
                    // [RECUP-1] un fragmento que no abre se salta (en vivo se pierden unos segundos, no el canal)
                    skipFails++
                    DebugLog.add("  LIVE fragmento saltado ($skipFails/5)")
                    if (skipFails >= 5) return false
                    continue
                }
                skipFails = 0
                val mapU = segMap.remove(vu)   // [NAV-TV-3b]
                if (audioListUrl != null) joinAudio(vu, mapU)   // [MUS-1]
                else if (mapU != null) convertCur(mapU)   // [NAV-TV-3b]
                return true
            }
            return false
        }

        /** [NAV-TV-3b] Archivo de inicio (EXT-X-MAP) de un HLS en fMP4, revisado una sola vez y guardado. Con candado: lo piden el hilo del video y el del audio. */
        private fun initFor(mapU: String): Fmp4ToTs.Init = synchronized(initCache) {
            if (initCache.size > 8) initCache.clear()
            initCache.getOrPut(mapU) {
                val opened = LiveHttp.open(mapU, 15000)
                val data = try { readAll(opened.first.inputStream) } finally { try { opened.first.disconnect() } catch (_: Exception) {} }
                if (!mapLogged) { mapLogged = true; DebugLog.add("  LIVE fMP4: se convierte a TS en el teléfono") }
                try { Fmp4ToTs.parseInit(data) } catch (e: Fmp4ToTs.Unsupported) { throw LiveUnsupported(e.message ?: "fMP4") }
            }
        }

        /** [NAV-TV-3b] Convierte un fragmento fMP4 (ya descifrado) a TS. Un formato que no se puede convertir lanza LiveUnsupported. */
        private fun toTs(conv: Fmp4ToTs, mapU: String, data: ByteArray): ByteArray {
            val init = initFor(mapU)
            try {
                return conv.convert(init, data)
            } catch (e: Fmp4ToTs.Unsupported) {
                throw LiveUnsupported(e.message ?: "fMP4")
            }
        }

        /** [NAV-TV-3b] El fragmento de video fMP4 abierto en [cur] (sin audio aparte) se baja entero y pasa a ser TS. Si falla, se salta. */
        private fun convertCur(mapU: String) {
            val src = cur ?: return
            val raw: ByteArray = try { readAll(src) } catch (e: Exception) {
                DebugLog.add("  LIVE error leyendo fragmento $count: ${e.javaClass.simpleName}: ${e.message}")
                closeCur()
                return
            }
            closeCur()
            cur = try { ByteArrayInputStream(toTs(vConv, mapU, raw)) } catch (e: LiveUnsupported) { throw e } catch (e: Exception) {
                DebugLog.add("  LIVE fMP4 falló en el fragmento $count (${e.javaClass.simpleName}: ${e.message}): se salta")
                null
            }
        }

        private fun readAll(s: InputStream, onData: () -> Unit = {}): ByteArray {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16384)
            s.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    netMs = System.currentTimeMillis()
                    onData()
                    out.write(buf, 0, n)
                    if (out.size() > 20_000_000) break
                }
            }
            return out.toByteArray()
        }

        /** [LIVE-ATASCO-PLUTO-1c] Secuencias de audio conocidas ahora mismo (solo números, sin enlaces). */
        private fun audioRange(): String {
            audioLock.lock()
            try {
                val lo = audioBySeq.keys.minOrNull() ?: return "ninguna"
                return "$lo a ${audioBySeq.keys.maxOrNull()}"
            } finally { audioLock.unlock() }
        }

        /** [MUS-1] Lee la lista de audio y apunta sus fragmentos por número de secuencia. */
        private fun refreshAudio() {
            val au = audioListUrl ?: return
            try {
                val (text, base) = LiveHttp.text(au)
                if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) throw LiveUnsupported("la lista de audio no es válida")
                audioLock.lock()   // [LIVE-ATASCO-PLUTO-1b] solo para escribir el mapa; la lista ya está bajada
                try {
                var seq = 0L
                var idx = 0
                var aKey: String? = null   // [LIVE-AUDIO-1]
                var aIv: String? = null
                var aMap: String? = null   // [NAV-TV-3b]
                var ended = false   // [NAV-TV-3d] lista completa (EXT-X-ENDLIST): un video, no un directo
                for (raw in text.lines()) {
                    val l = raw.trim()
                    if (l.startsWith("#EXT-X-ENDLIST")) {
                        ended = true
                    } else if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                        seq = l.substringAfter(':').trim().toLongOrNull() ?: 0L
                    } else if (l.startsWith("#EXT-X-KEY")) {
                        // [LIVE-AUDIO-1] audio con AES-128: se descifra en el teléfono, igual que el video
                        val method = Regex("METHOD=([A-Z0-9-]+)").find(l)?.groupValues?.get(1) ?: "?"
                        if (method == "NONE") { aKey = null; aIv = null }
                        else if (method == "AES-128") {
                            val kuri = Regex("URI=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                                ?: throw LiveUnsupported("audio AES-128 sin URI de clave")
                            aKey = URL(URL(base), kuri).toString()
                            aIv = Regex("IV=0[xX]([0-9a-fA-F]+)").find(l)?.groupValues?.get(1)
                            if (!audioKeyLogged) { audioKeyLogged = true; DebugLog.add("  LIVE audio cifrado AES-128 (se descifra en el teléfono)") }
                        } else throw LiveUnsupported("audio cifrado $method")
                    } else if (l.startsWith("#EXT-X-MAP")) {
                        // [NAV-TV-3b] audio en fMP4: se convierte a TS al bajar cada fragmento
                        if (l.contains("BYTERANGE")) throw LiveUnsupported("audio fMP4 con rangos de bytes")
                        val muri = Regex("URI=\"([^\"]*)\"").find(l)?.groupValues?.get(1)
                            ?: throw LiveUnsupported("audio EXT-X-MAP sin URI")
                        aMap = URL(URL(base), muri).toString()
                    } else if (l.startsWith("#EXT-X-BYTERANGE") && aMap != null) {
                        throw LiveUnsupported("audio fMP4 con rangos de bytes")
                    } else if (l.isNotBlank() && !l.startsWith("#")) {
                        val abs = URL(URL(base), l).toString()
                        val ext = abs.substringBefore('#').substringBefore('?').substringAfterLast('.', "").lowercase()
                        if (aMap == null && ext != "ts") throw LiveUnsupported("audio .$ext")
                        audioBySeq[seq + idx] = abs
                        if (aKey != null) audioKeyBySeq[seq + idx] = Pair(aKey, aIv) else audioKeyBySeq.remove(seq + idx)   // [LIVE-AUDIO-1]
                        val am = aMap
                        if (am != null) audioMapBySeq[seq + idx] = am else audioMapBySeq.remove(seq + idx)   // [NAV-TV-3b]
                        idx++
                    }
                }
                // [NAV-TV-3d] En un directo la lista rueda y se guardan solo los últimos 40 fragmentos. Un video completo (EXT-X-ENDLIST,
                // como Voe) se pide desde el fragmento 0: recortarlo a 40 borraba el audio de todo lo anterior y el video salía sin sonido.
                while (audioBySeq.size > (if (ended) 6000 else 40)) {
                    val iter = audioBySeq.keys.iterator()
                    val old = iter.next()
                    iter.remove()
                    audioKeyBySeq.remove(old)   // [LIVE-AUDIO-1]
                    audioMapBySeq.remove(old)   // [NAV-TV-3b]
                }
                } finally { audioLock.unlock() }
            } catch (e: LiveUnsupported) {
                DebugLog.add("  LIVE audio aparte no soportado (${e.message}): solo video")
                audioListUrl = null
            } catch (e: Exception) {
                DebugLog.add("  LIVE audio: no se pudo leer la lista (${e.javaClass.simpleName}: ${e.message})")
            }
        }

        /** [LIVE-ATASCO-PLUTO-1b] La descarga del audio de una secuencia, en su propio hilo. */
        private class AudioJob(val seq: Long) {
            @Volatile var plain: ByteArray? = null   // ya descifrado; la conversión fMP4 la hace el hilo del hub
            @Volatile var map: String? = null
            @Volatile var error: String? = null
            @Volatile var published = false
            val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
            val conn = java.util.concurrent.atomic.AtomicReference<HttpURLConnection?>(null)
            val lastByte = java.util.concurrent.atomic.AtomicLong(0L)
            var thread: Thread? = null
            fun alive(): Boolean = thread?.isAlive == true
            fun drop() {
                cancel.set(true)
                try { conn.get()?.disconnect() } catch (_: Exception) {}
            }
        }

        private fun startAudio(seq: Long): AudioJob {
            val job = AudioJob(seq)
            val th = Thread {
                try { fetchAudio(job) } catch (e: Exception) { job.error = "${e.javaClass.simpleName}: ${e.message}" }
            }
            th.isDaemon = true
            th.name = "castv-live-audio"
            job.thread = th
            jobs[seq] = job
            th.start()
            return job
        }

        /** [LIVE-3] Baja el audio de [job]. El candado cubre solo el mapa, nunca la red. */
        private fun fetchAudio(job: AudioJob) {
            val seq = job.seq
            var au: String? = null
            var ak: Pair<String, String?>? = null
            var am: String? = null
            val t0 = System.currentTimeMillis()
            var tried = false
            while (au == null && audioListUrl != null && !closed && !job.cancel.get()) {
                audioLock.lock()
                try { au = audioBySeq[seq]; ak = audioKeyBySeq[seq]; am = audioMapBySeq[seq] } finally { audioLock.unlock() }
                if (au == null) {
                    if (tried) {
                        if (System.currentTimeMillis() - t0 > maxOf(12_000L, targetMs * 4)) break
                        try { Thread.sleep(700) } catch (_: InterruptedException) {}
                    }
                    refreshAudio()
                    tried = true
                }
            }
            val url = au ?: throw IllegalStateException("el audio de la secuencia $seq no está publicado")
            job.published = true
            var tries = 0
            while (!closed && !job.cancel.get() && tries < 3) {
                tries++
                try {
                    val opened = LiveHttp.open(url, 10000)
                    job.conn.set(opened.first)
                    try {
                        val raw = readAll(opened.first.inputStream) { job.lastByte.set(System.currentTimeMillis()) }
                        val key = ak
                        val data = if (key == null) raw else decryptAudio(raw, key.first, key.second, seq)
                        if (job.cancel.get()) break
                        job.map = am
                        job.plain = data
                        return
                    } finally { try { opened.first.disconnect() } catch (_: Exception) {} }
                } catch (e: Exception) {
                    DebugLog.add("  LIVE audio falló ($tries/3): ${e.javaClass.simpleName}: ${e.message}")
                    val gone = e is HttpFail && (e.code == 404 || e.code == 410)
                    if (gone && tries >= 2) break
                    try { Thread.sleep(300) } catch (_: InterruptedException) {}
                }
            }
            throw IllegalStateException("no se pudo bajar el audio")
        }

        /** [MUS-1] El fragmento de video [videoUrl] ya está abierto en [cur]: se baja entero (y a la vez, en otro hilo,
         *  el de audio de la misma secuencia: [LIVE-3]) y [cur] pasa a ser un solo TS con los dos. Si algo falla, queda solo el video.
         *  [LIVE-ATASCO-PLUTO-1b] Al terminar se precarga el audio de la secuencia siguiente. */
        private fun joinAudio(videoUrl: String, mapU: String? = null) {
            val seq = segSeq.remove(videoUrl)
            val src = cur ?: return
            var job: AudioJob? = null
            var preloaded = false
            if (seq != null) {
                for ((k, j) in jobs) if (k != seq && k != seq + 1) { j.drop(); jobs.remove(k) }
                val old = jobs[seq]
                preloaded = old?.plain != null
                job = if (old != null && (old.plain != null || old.alive())) old else startAudio(seq)
            }
            val raw: ByteArray = try { readAll(src) } catch (e: Exception) {
                DebugLog.add("  LIVE error leyendo fragmento $count: ${e.javaClass.simpleName}: ${e.message}")
                job?.drop()
                closeCur()
                return
            }
            closeCur()
            var vb = raw
            if (mapU != null) {
                // [NAV-TV-3b] video en fMP4: primero se convierte a TS; si el fragmento está roto se salta (cur queda en null)
                vb = try { toTs(vConv, mapU, raw) } catch (e: LiveUnsupported) { throw e } catch (e: Exception) {
                    DebugLog.add("  LIVE fMP4 falló en el fragmento $count (${e.javaClass.simpleName}: ${e.message}): se salta")
                    return
                }
            }
            // la espera depende de lo que dura el fragmento y del colchón que tiene el hub
            val cushionMs = if (lastOutBytes > 0) aheadBytes * targetMs / lastOutBytes else 0L
            val budget = (targetMs * 3 / 2 + cushionMs).coerceIn(8000L, maxOf(8000L, targetMs * 3))
            val t0 = System.currentTimeMillis()
            if (job != null) {
                while (job.alive() && !closed) {
                    try { job.thread?.join(250) } catch (_: InterruptedException) {}
                    val now = System.currentTimeMillis()
                    if (now - maxOf(t0, job.lastByte.get()) > maxOf(8000L, targetMs) || now - t0 > budget) break
                }
            }
            val waited = System.currentTimeMillis() - t0
            val data = job?.plain
            val why = if (data != null) "" else if (job == null) "sin número de secuencia"
                else if (!job.published) "audio aún no publicado" else if (job.alive()) "descarga lenta" else job.error ?: "sin audio"
            job?.drop()
            if (seq != null) jobs.remove(seq)
            var out = vb
            try {
                var ab = data ?: throw IllegalStateException(why)
                val am = job?.map
                if (am != null) ab = toTs(aConv, am, ab)
                val avOff = AvSync.offsetMs(startUrl)   // [DESFASE-26a]
                out = tsMux.join(vb, ab, avOff)
                sumOk++
                if (muxLogged < 3) {
                    muxLogged++
                    DebugLog.add("  LIVE audio+video: ${videoUrl.substringAfterLast('/')} (video ${vb.size} + audio ${ab.size} -> ${out.size} bytes)" +
                        (if (avOff != 0) "; desfase del audio ${AvSync.fmt(avOff)}" else ""))
                }
            } catch (e: Exception) {
                if (e is LiveUnsupported) audioListUrl = null
                muxFails++
                if (why == "audio aún no publicado") sumPub++ else if (why == "descarga lenta") sumSlow++
                if (muxFails <= 5 || muxFails % 10 == 0) DebugLog.add("  LIVE mezcla falló en el fragmento $count (${e.message}; secuencia ${seq ?: "?"}, audio disponible ${audioRange()}; esperó $waited ms): se entrega solo video (van $muxFails)")
            }
            lastOutBytes = out.size
            cur = ByteArrayInputStream(out)
            sumN++; sumWait += waited
            if (preloaded) sumPre++
            if (sumN >= 20) {
                DebugLog.add("  LIVE resumen audio (últimos $sumN): con audio $sumOk, sin publicar $sumPub, descarga lenta $sumSlow, " +
                    "otros ${sumN - sumOk - sumPub - sumSlow}; espera media ${sumWait / sumN} ms; ya precargados $sumPre; colchón ${cushionMs / 1000} s")
                sumN = 0; sumOk = 0; sumPub = 0; sumSlow = 0; sumPre = 0; sumWait = 0L
            }
            if (seq != null && audioListUrl != null && !closed && !jobs.containsKey(seq + 1)) startAudio(seq + 1)
        }

        /** [LIVE-VELOCIDAD-1] Solo para el registro: a qué velocidad bajó el fragmento que acaba de terminar y si
         *  alcanza para lo que declara la variante. No cambia nada de lo que se entrega al TV. */
        private fun logSpeed() {
            if (audioListUrl != null || segBytes < 50_000L || segReadNs <= 0L) return   // con audio aparte el fragmento ya viene bajado
            val kbs = segBytes * 1_000_000_000L / segReadNs / 1024L
            val needKbs = if (curBw > 0L) curBw / 8L / 1024L else 0L
            val slow = needKbs > 0L && kbs * 100L < needKbs * 70L
            if (needKbs > 0L) lentitud.medir(slow)?.let { Store.recordSlow(startUrl, it) }   // [CANAL-LENTO-1]
            if (count <= 5 || count % 10 == 0 || slow) {
                DebugLog.add("  LIVE velocidad fragmento $count: ${segBytes / 1024} KB a $kbs KB/s" +
                    (if (needKbs > 0L) " (la variante declara ~$needKbs KB/s)" else "") +
                    (if (slow) " · LENTO: baja por debajo de lo declarado, la fuente o la red no alcanzan" else ""))
            }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            try {
                while (!closed) {
                    val s = cur
                    if (s != null) {
                        val t0 = System.nanoTime()   // [LIVE-VELOCIDAD-1]
                        val n = try { s.read(b, off, len) } catch (e: Exception) {
                            DebugLog.add("  LIVE error leyendo fragmento $count: ${e.javaClass.simpleName}: ${e.message}"); -1 }
                        segReadNs += System.nanoTime() - t0
                        if (n > 0) {
                            total += n
                            segBytes += n
                            if (segFirst) {
                                segFirst = false
                                if (count <= 5) DebugLog.add("  LIVE fragmento $count primer byte=0x" +
                                    String.format("%02x", b[off].toInt() and 0xff) + " (TS valido = 0x47)")
                            }
                            return n
                        }
                        logSpeed()   // [LIVE-VELOCIDAD-1]
                        closeCur()
                        continue
                    }
                    if (!nextSegment()) {
                        DebugLog.add("  LIVE fin del flujo ($count fragmentos entregados)")
                        return -1
                    }
                }
            } catch (e: Exception) {
                DebugLog.add("  LIVE ERROR: ${e.javaClass.simpleName}: ${e.message}")
            }
            return -1
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xff)
        }

        override fun close() {
            if (!closed) DebugLog.add("  LIVE cerrado (el TV cortó o terminó): $count fragmentos, $total bytes enviados")
            closed = true
            for (j in jobs.values) j.drop()   // [LIVE-ATASCO-PLUTO-1b]
            closeCur()
        }
    }

    /** [MUS-1] Une un fragmento TS que solo trae video con el de solo audio del mismo momento y devuelve un solo TS
     *  con los dos flujos: PAT y PMT nuevas, el audio cambia de PID si choca con el del video, y los paquetes de los
     *  dos se entrelazan por tiempo (PTS/DTS de las cabeceras PES). Todo en memoria, un fragmento a la vez. */
    internal class TsMux {
        private class Es(val type: Int, val pid: Int, val info: ByteArray)
        private class Psi(val tsid: Int, val program: Int, val pmtPid: Int, val pcrPid: Int, val es: List<Es>)

        private var patCc = 0
        private var pmtCc = 0

        private fun u(b: ByteArray, i: Int): Int = b[i].toInt() and 0xff
        private fun pidOf(b: ByteArray, o: Int): Int = ((u(b, o + 1) and 0x1f) shl 8) or u(b, o + 2)

        /** Posición del contenido del paquete que empieza en [o], o -1 si no trae. */
        private fun payloadPos(b: ByteArray, o: Int): Int {
            val afc = (u(b, o + 3) shr 4) and 3
            val p = when (afc) {
                1 -> o + 4
                3 -> o + 5 + u(b, o + 4)
                else -> return -1
            }
            return if (p < o + 188) p else -1
        }

        private fun syncCheck(b: ByteArray): Int {
            val n = b.size / 188
            if (n == 0) throw IllegalStateException("fragmento TS vacío")
            for (k in 0 until n) {
                if (u(b, k * 188) != 0x47) throw IllegalStateException("fragmento TS sin sincronía (paquete $k)")
            }
            return n
        }

        private fun ts33(b: ByteArray, p: Int): Long =
            ((b[p].toLong() and 0x0e) shl 29) or ((b[p + 1].toLong() and 0xff) shl 22) or
                ((b[p + 2].toLong() and 0xfe) shl 14) or ((b[p + 3].toLong() and 0xff) shl 7) or
                ((b[p + 4].toLong() and 0xff) shr 1)

        /** [DESFASE-26a] Escribe una marca de tiempo de 33 bits en las 5 posiciones del PES, conservando el prefijo y los bits marcador. */
        private fun putTs(b: ByteArray, p: Int, value: Long) {
            val m = 1L shl 33
            val t = ((value % m) + m) % m
            b[p] = ((b[p].toInt() and 0xf0) or (((t shr 30) and 7L).toInt() shl 1) or 1).toByte()
            b[p + 1] = ((t shr 22) and 0xffL).toByte()
            b[p + 2] = (((((t shr 15) and 0x7fL).toInt()) shl 1) or 1).toByte()
            b[p + 3] = ((t shr 7) and 0xffL).toByte()
            b[p + 4] = ((((t and 0x7fL).toInt()) shl 1) or 1).toByte()
        }

        /** [DESFASE-26a] Corre PTS (y DTS, si hay) de un paquete que abre un PES. Sin cabecera completa en el paquete, no toca nada. */
        private fun shiftPes(b: ByteArray, shift: Long) {
            val p = payloadPos(b, 0)
            if (p < 0 || p + 14 > 188 || u(b, p) != 0 || u(b, p + 1) != 0 || u(b, p + 2) != 1) return
            val fl = (u(b, p + 7) shr 6) and 3
            if (fl >= 2) putTs(b, p + 9, ts33(b, p + 9) + shift)
            if (fl == 3 && p + 19 <= 188) putTs(b, p + 14, ts33(b, p + 14) + shift)
        }

        private fun parsePsi(b: ByteArray, n: Int): Psi {
            var tsid = 0
            var program = -1
            var pmtPid = -1
            for (k in 0 until n) {
                val o = k * 188
                if (pidOf(b, o) != 0 || (u(b, o + 1) and 0x40) == 0) continue
                val p = payloadPos(b, o)
                if (p < 0) continue
                val s = p + 1 + u(b, p)
                if (s + 8 > o + 188 || u(b, s) != 0) continue
                val end = s + 3 + (((u(b, s + 1) and 0x0f) shl 8) or u(b, s + 2)) - 4
                if (end > o + 188) throw IllegalStateException("PAT en varios paquetes")
                tsid = (u(b, s + 3) shl 8) or u(b, s + 4)
                var q = s + 8
                while (q + 4 <= end) {
                    val prog = (u(b, q) shl 8) or u(b, q + 1)
                    if (prog != 0) {
                        program = prog
                        pmtPid = ((u(b, q + 2) and 0x1f) shl 8) or u(b, q + 3)
                        break
                    }
                    q += 4
                }
                if (program >= 0) break
            }
            if (program < 0) throw IllegalStateException("sin PAT")
            for (k in 0 until n) {
                val o = k * 188
                if (pidOf(b, o) != pmtPid || (u(b, o + 1) and 0x40) == 0) continue
                val p = payloadPos(b, o)
                if (p < 0) continue
                val s = p + 1 + u(b, p)
                if (s + 12 > o + 188 || u(b, s) != 2) continue
                val end = s + 3 + (((u(b, s + 1) and 0x0f) shl 8) or u(b, s + 2)) - 4
                if (end > o + 188) throw IllegalStateException("PMT en varios paquetes")
                val pcr = ((u(b, s + 8) and 0x1f) shl 8) or u(b, s + 9)
                var q = s + 12 + (((u(b, s + 10) and 0x0f) shl 8) or u(b, s + 11))
                val list = ArrayList<Es>()
                while (q + 5 <= end) {
                    val len = ((u(b, q + 3) and 0x0f) shl 8) or u(b, q + 4)
                    if (q + 5 + len > end) break
                    list.add(Es(u(b, q), ((u(b, q + 1) and 0x1f) shl 8) or u(b, q + 2), b.copyOfRange(q + 5, q + 5 + len)))
                    q += 5 + len
                }
                if (list.isEmpty()) throw IllegalStateException("PMT sin flujos")
                return Psi(tsid, program, pmtPid, pcr, list)
            }
            throw IllegalStateException("sin PMT")
        }

        /** Marca de tiempo (90 kHz) de cada paquete: la del último PES de su PID (DTS si hay, si no PTS). */
        private fun keysOf(b: ByteArray, n: Int): LongArray {
            val keys = LongArray(n) { -1L }
            val last = HashMap<Int, Long>()
            for (k in 0 until n) {
                val o = k * 188
                val pid = pidOf(b, o)
                if ((u(b, o + 1) and 0x40) != 0) {
                    val p = payloadPos(b, o)
                    if (p >= 0 && p + 14 <= o + 188 && u(b, p) == 0 && u(b, p + 1) == 0 && u(b, p + 2) == 1) {
                        val fl = (u(b, p + 7) shr 6) and 3
                        if (fl == 3 && p + 19 <= o + 188) last[pid] = ts33(b, p + 14)
                        else if (fl >= 2) last[pid] = ts33(b, p + 9)
                    }
                }
                keys[k] = last[pid] ?: -1L
            }
            var first = -1L
            for (v in keys) { if (v >= 0) { first = v; break } }
            if (first < 0) throw IllegalStateException("sin marcas de tiempo")
            for (k in 0 until n) { if (keys[k] < 0) keys[k] = first }
            return keys
        }

        /** CRC-32 de MPEG (polinomio 0x04C11DB7, valor inicial 0xFFFFFFFF, sin inversión). */
        internal fun crc32(b: ByteArray, len: Int): Int {
            var crc = -1
            for (i in 0 until len) {
                crc = crc xor (u(b, i) shl 24)
                for (k in 0 until 8) {
                    crc = if ((crc and Int.MIN_VALUE) != 0) (crc shl 1) xor 0x04C11DB7 else (crc shl 1)
                }
            }
            return crc
        }

        internal fun withCrc(body: ByteArray): ByteArray {
            val out = ByteArray(body.size + 4)
            System.arraycopy(body, 0, out, 0, body.size)
            val c = crc32(body, body.size)
            out[body.size] = (c ushr 24).toByte()
            out[body.size + 1] = (c ushr 16).toByte()
            out[body.size + 2] = (c ushr 8).toByte()
            out[body.size + 3] = c.toByte()
            return out
        }

        private fun psiPacket(pid: Int, cc: Int, section: ByteArray): ByteArray {
            if (section.size > 183) throw IllegalStateException("sección PSI demasiado grande")
            val pk = ByteArray(188) { 0xFF.toByte() }
            pk[0] = 0x47
            pk[1] = (0x40 or (pid shr 8)).toByte()
            pk[2] = (pid and 0xff).toByte()
            pk[3] = (0x10 or (cc and 0x0f)).toByte()
            pk[4] = 0
            System.arraycopy(section, 0, pk, 5, section.size)
            return pk
        }

        private fun patSection(psi: Psi): ByteArray {
            val body = byteArrayOf(
                0x00, 0xB0.toByte(), 13,
                (psi.tsid shr 8).toByte(), psi.tsid.toByte(),
                0xC1.toByte(), 0, 0,
                (psi.program shr 8).toByte(), psi.program.toByte(),
                (0xE0 or (psi.pmtPid shr 8)).toByte(), psi.pmtPid.toByte()
            )
            return withCrc(body)
        }

        private fun pmtSection(psi: Psi, streams: List<Es>): ByteArray {
            var esLen = 0
            for (e in streams) esLen += 5 + e.info.size
            val secLen = 9 + esLen + 4
            val out = ByteArrayOutputStream()
            out.write(0x02)
            out.write(0xB0 or (secLen shr 8))
            out.write(secLen and 0xff)
            out.write(psi.program shr 8)
            out.write(psi.program and 0xff)
            out.write(0xC1)
            out.write(0)
            out.write(0)
            out.write(0xE0 or (psi.pcrPid shr 8))
            out.write(psi.pcrPid and 0xff)
            out.write(0xF0)
            out.write(0)
            for (e in streams) {
                out.write(e.type)
                out.write(0xE0 or (e.pid shr 8))
                out.write(e.pid and 0xff)
                out.write(0xF0 or (e.info.size shr 8))
                out.write(e.info.size and 0xff)
                out.write(e.info, 0, e.info.size)
            }
            return withCrc(out.toByteArray())
        }

        fun join(vb: ByteArray, ab: ByteArray, offsetMs: Int = 0): ByteArray {   // [DESFASE-26a] offsetMs > 0 retrasa el audio
            val nv = syncCheck(vb)
            val na = syncCheck(ab)
            val vp = parsePsi(vb, nv)
            val ap = parsePsi(ab, na)
            // PIDs del audio: se conservan salvo que choquen con los del video
            val used = HashSet<Int>()
            used.add(0); used.add(0x1fff); used.add(vp.pmtPid); used.add(vp.pcrPid)
            for (e in vp.es) used.add(e.pid)
            val aPids = HashSet<Int>()
            for (e in ap.es) aPids.add(e.pid)
            val audioMap = HashMap<Int, Int>()
            val audioEs = ArrayList<Es>()
            var free = 0x100
            for (e in ap.es) {
                var np = e.pid
                if (np in used) {
                    while (free in used || free in aPids) free++
                    np = free
                    free++
                }
                used.add(np)
                audioMap[e.pid] = np
                audioEs.add(Es(e.type, np, e.info))
            }
            val kv = keysOf(vb, nv)
            val ka = keysOf(ab, na)
            val shift = offsetMs * 90L   // 90 ticks por milisegundo (reloj de 90 kHz)
            if (shift != 0L) for (k in ka.indices) ka[k] += shift
            val vIdx = ArrayList<Int>()
            for (k in 0 until nv) {
                val pid = pidOf(vb, k * 188)
                if (pid != 0 && pid != vp.pmtPid && pid != 0x1fff) vIdx.add(k)
            }
            val aIdx = ArrayList<Int>()
            for (k in 0 until na) {
                if (audioMap.containsKey(pidOf(ab, k * 188))) aIdx.add(k)
            }
            if (aIdx.isEmpty()) throw IllegalStateException("el fragmento de audio no trae paquetes de audio")

            val out = ByteArrayOutputStream(vb.size + ab.size + 400)
            out.write(psiPacket(0, patCc, patSection(vp)))
            patCc = (patCc + 1) and 0x0f
            out.write(psiPacket(vp.pmtPid, pmtCc, pmtSection(vp, vp.es + audioEs)))
            pmtCc = (pmtCc + 1) and 0x0f

            val tmp = ByteArray(188)
            var i = 0
            var j = 0
            while (i < vIdx.size || j < aIdx.size) {
                val takeVideo = if (i >= vIdx.size) false else if (j >= aIdx.size) true else kv[vIdx[i]] <= ka[aIdx[j]]
                if (takeVideo) {
                    out.write(vb, vIdx[i] * 188, 188)
                    i++
                } else {
                    System.arraycopy(ab, aIdx[j] * 188, tmp, 0, 188)
                    if (shift != 0L && (u(tmp, 1) and 0x40) != 0) shiftPes(tmp, shift)   // [DESFASE-26a]
                    val old = pidOf(tmp, 0)
                    val np = audioMap[old] ?: old
                    if (np != old) {
                        tmp[1] = ((u(tmp, 1) and 0xE0) or (np shr 8)).toByte()
                        tmp[2] = (np and 0xff).toByte()
                    }
                    out.write(tmp, 0, 188)
                    j++
                }
            }
            return out.toByteArray()
        }
    }

    /** [LIVE-1f] Tamaño anunciado al TV para el flujo en vivo (unos 2 GB, cabe en 32 bits con signo). */
    private val LIVE_FAKE_LENGTH = 2000000000L

    private fun addLiveHeaders(r: Response) {
        r.addHeader("Accept-Ranges", "none")
        r.addHeader("Cache-Control", "no-cache")
        r.addHeader("transferMode.dlna.org", "Streaming")
        r.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
    }

    /** [ROKU-RECEPTOR-5] La pantalla duplicada como lista HLS en vivo (`pantalla.m3u8`) y sus segmentos TS (`seg/<n>.ts`), cortados por [MirrorHls]
     *  a partir de los mismos trozos que reciben las TV DLNA. Sin duplicación activa, o sin segmentos a tiempo: 404. */
    private fun serveMirrorHls(session: IHTTPSession): Response {
        val no = { newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "La pantalla no se está duplicando") }
        if (!ScreenMirror.active) {
            DebugLog.add("  ESPEJO-HLS: el Roku pidió la pantalla pero no se está duplicando")
            return no()
        }
        MirrorHls.touch()
        val p = session.uri.trim('/').split("/")
        if (p.size == 2 && p[1] == "pantalla.m3u8") {
            val texto = MirrorHls.playlist() ?: return no()
            val r = newFixedLengthResponse(Response.Status.OK, "application/vnd.apple.mpegurl", texto)
            r.addHeader("Cache-Control", "no-cache")
            return r
        }
        if (p.size == 3 && p[1] == "seg") {
            val n = p[2].substringBeforeLast('.').toLongOrNull() ?: return no()
            val s = MirrorHls.segment(n) ?: return no()
            val r = newFixedLengthResponse(Response.Status.OK, "video/mp2t", ByteArrayInputStream(s.data), s.data.size.toLong())
            r.addHeader("Cache-Control", "no-cache")
            return r
        }
        return no()
    }

    /** [ESPEJO-1] La pantalla del teléfono (ver [MirrorService]) como flujo en vivo de verdad: 200 por partes, sin tamaño ni Range,
     *  `DLNA.ORG_OP=00`. Una conexión nueva empieza en el siguiente fotograma clave. Sin duplicación activa: 404. */
    private fun serveMirror(session: IHTTPSession): Response {
        if (!ScreenMirror.active) {
            DebugLog.add("  ESPEJO: la TV pidió el flujo pero no se está duplicando la pantalla")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "La pantalla no se está duplicando")
        }
        if (!TvProfile.current().liveAsStream) return serveMirrorAsFile(session)   // [ESPEJO-2] la Hisense lo pide como los canales
        if (session.method == Method.HEAD) {
            val r = newFixedLengthResponse(Response.Status.OK, "video/mp2t", "")
            addLiveHeaders(r)
            return r
        }
        val sub = MirrorHub.subscribe()
        DebugLog.add("  -> ESPEJO flujo en vivo para la TV")
        val response = newChunkedResponse(Response.Status.OK, "video/mp2t", MirrorStream(sub))
        addLiveHeaders(response)
        response.addHeader("Connection", "close")
        return response
    }

    /** [ESPEJO-2] Perfil «clásico» (Hisense/Vidaa): la TV rechazaba el espejo como flujo sin tamaño (`STOPPED`, nunca `PLAYING`),
     *  pero reproduce los canales en vivo como un «archivo» de [LIVE_FAKE_LENGTH] bytes pedido por Range (`DLNA.ORG_OP=01`).
     *  Aquí el espejo sale igual: 200 o 206 con tamaño falso; el contenido siempre es la pantalla en directo (la posición pedida
     *  solo se refleja en `Content-Range`). HEAD contesta solo con las cabeceras. */
    private fun serveMirrorAsFile(session: IHTTPSession): Response {
        var start = 0L
        var end = LIVE_FAKE_LENGTH - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) {
                    start = maxOf(0L, LIVE_FAKE_LENGTH - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), LIVE_FAKE_LENGTH - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0L; end = LIVE_FAKE_LENGTH - 1; partial = false
            }
        }
        if (start >= LIVE_FAKE_LENGTH || start > end) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */$LIVE_FAKE_LENGTH")
            return r
        }
        val length = end - start + 1
        val head = session.method == Method.HEAD
        DebugLog.add("  -> ESPEJO2 ${session.method} ${if (partial) "206" else "200"} bytes $start-$end como archivo (perfil clásico, buffer ${MirrorFile.window()})")
        if (!head) MirrorFile.enable()   // [ESPEJO-4] buffer con posiciones fijas: cada Range recibe los bytes de su posición
        val body: InputStream = if (head) ByteArrayInputStream(ByteArray(0)) else MirrorFileStream(start, length)
        val response = newFixedLengthResponse(
            if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, "video/mp2t", body, length)
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Cache-Control", "no-cache")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$LIVE_FAKE_LENGTH")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        response.addHeader("Connection", "close")
        return response
    }

    /** [CAMARAS-TV-1] La cámara que se mandó a la TV. Sin cámara activa: 404. */
    private fun serveCamara(session: IHTTPSession): Response {
        if (!CamRelay.activa()) {
            DebugLog.add("  CAMARA-TV: la TV pidió la cámara pero no hay ninguna enviada")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No hay cámara en la TV")
        }
        CamRelay.tocar()
        if (!TvProfile.current().liveAsStream) return camaraComoArchivo(session)
        if (session.method == Method.HEAD) {
            val r = newFixedLengthResponse(Response.Status.OK, "video/mp2t", "")
            addLiveHeaders(r)
            return r
        }
        DebugLog.add("  -> CAMARA-TV flujo en vivo para la TV")
        val response = newChunkedResponse(Response.Status.OK, "video/mp2t", CamLiveStream())
        addLiveHeaders(response)
        response.addHeader("Connection", "close")
        return response
    }

    /** [CAMARAS-TV-1] Perfil «clásico»: la cámara como archivo de [LIVE_FAKE_LENGTH] bytes pedido por Range (buffer de posiciones fijas, [CamFile]). */
    private fun camaraComoArchivo(session: IHTTPSession): Response {
        var start = 0L
        var end = LIVE_FAKE_LENGTH - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) {
                    start = maxOf(0L, LIVE_FAKE_LENGTH - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), LIVE_FAKE_LENGTH - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0L; end = LIVE_FAKE_LENGTH - 1; partial = false
            }
        }
        if (start >= LIVE_FAKE_LENGTH || start > end) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */$LIVE_FAKE_LENGTH")
            return r
        }
        val length = end - start + 1
        val head = session.method == Method.HEAD
        DebugLog.add("  -> CAMARA-TV ${session.method} ${if (partial) "206" else "200"} bytes $start-$end como archivo (perfil clásico, buffer ${CamFile.window()})")
        if (!head) CamRelay.tocar()
        val body: InputStream = if (head) ByteArrayInputStream(ByteArray(0)) else CamFileStream(start, length)
        val response = newFixedLengthResponse(
            if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, "video/mp2t", body, length)
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Cache-Control", "no-cache")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$LIVE_FAKE_LENGTH")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        response.addHeader("Connection", "close")
        return response
    }

    /** [LIVE-1] Entrega un canal HLS (.m3u8) como un solo flujo video/mp2t. [LIVE-2] Se comporta como un archivo
     *  de [LIVE_FAKE_LENGTH] bytes atendido por Range desde un buffer compartido por canal (ver LiveHub). */
    private fun serveLive(session: IHTTPSession, token: String): Response {
        val target = try {
            String(android.util.Base64.decode(token,
                android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)
        } catch (e: Exception) { null }
        if (target == null || !(target.startsWith("http://") || target.startsWith("https://"))) {
            DebugLog.add("  LIVE: enlace no válido")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Enlace no válido")
        }
        if (session.method == Method.HEAD) {
            val r = newFixedLengthResponse(Response.Status.OK, "video/mp2t", "")
            addLiveHeaders(r)
            return r
        }
        if (TvProfile.current().liveAsStream) return serveLiveStream(token, target)   // [COMPAT-TV-1c]
        // [LIVE-2] la TV trata el flujo como un archivo de LIVE_FAKE_LENGTH bytes y lo pide por Range
        var start = 0L
        var end = LIVE_FAKE_LENGTH - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) { // sufijo: últimos N bytes
                    start = maxOf(0L, LIVE_FAKE_LENGTH - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), LIVE_FAKE_LENGTH - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0L; end = LIVE_FAKE_LENGTH - 1; partial = false
            }
        }
        if (start >= LIVE_FAKE_LENGTH || start > end) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */$LIVE_FAKE_LENGTH")
            return r
        }
        val length = end - start + 1
        val hub = try {
            synchronized(hubs) { findOrCreateHub(token, target, start) }
        } catch (e: LiveUnsupported) {
            DebugLog.add("  LIVE no soportado: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "LIVE no soportado: ${e.message}")
        } catch (e: Exception) {
            DebugLog.add("  LIVE ERROR al preparar: ${e.javaClass.simpleName}: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message}")
        }
        // [FIN-VIDEO-1] video completo ya entregado: se dice dónde acaba, en vez de responder vacío y que la TV insista sin fin
        if (hub != null && hub.isPastEnd(start)) {
            val total = hub.total()
            hub.release()
            if (hub.firstPastEnd()) DebugLog.add("  LIVE2 fin del video ($total bytes): 416 a lo que pida más allá")
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */$total")
            r.addHeader("Connection", "close")
            return r
        }
        // [PAUSA-VIVO-40b] la posición 0 de la TV pasa a ser el punto pedido del búfer
        if (hub != null && start == 0L) hub.base = if (Retroceso.pendiente()) hub.atras(Retroceso.segundos) else 0L
        val desde = start + (hub?.base ?: 0L)
        Retroceso.sirviendoVivo()
        val body: InputStream = if (hub != null && hub.canServe(desde)) HubStream(hub, desde, length)
            else { hub?.release(); NullTsStream(start, length) }
        DebugLog.add("  -> LIVE2 ${if (partial) "206" else "200"} bytes $start-$end " +
                if (body is HubStream) "del buffer (${hub?.window()})" else "relleno de TS nulo (fuera del buffer)")
        val response = newFixedLengthResponse(
            if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, "video/mp2t", body, length)
        response.addHeader("Accept-Ranges", "bytes")
        response.addHeader("Cache-Control", "no-cache")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$LIVE_FAKE_LENGTH")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        response.addHeader("Connection", "close")
        return response
    }

    /** [COMPAT-TV-1c] Perfil «rápido»: el canal sale como un flujo en vivo de verdad (200, por partes, sin tamaño ni Range,
     *  `DLNA.ORG_OP=00`). La TCL trataba los 2 GB falsos como un archivo y se ponía a buscar cada ~250 MB (Range sin fin) sin llegar a reproducir.
     *  Una conexión nueva empieza cerca del final del buffer del canal (ver [LiveHub.liveStart]). */
    private fun serveLiveStream(token: String, target: String): Response {
        val hub = try {
            synchronized(hubs) { findOrCreateHub(token, target, 0L) }
        } catch (e: LiveUnsupported) {
            DebugLog.add("  LIVE no soportado: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "LIVE no soportado: ${e.message}")
        } catch (e: Exception) {
            DebugLog.add("  LIVE ERROR al preparar: ${e.javaClass.simpleName}: ${e.message}")
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Error: ${e.message}")
        }
        if (hub == null) return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Canal no disponible")
        val start = if (Retroceso.pendiente()) hub.atras(Retroceso.segundos) else hub.liveStart(1_000_000L)
        Retroceso.sirviendoVivo()   // [PAUSA-VIVO-40b]
        DebugLog.add("  -> LIVE3 flujo en vivo desde $start (buffer ${hub.window()})")
        val response = newChunkedResponse(Response.Status.OK, "video/mp2t", HubStream(hub, start, Long.MAX_VALUE / 4))
        addLiveHeaders(response)
        response.addHeader("Connection", "close")
        return response
    }

    // ===================== [LIVE-2] Un solo flujo por canal, con buffer, atendido por Range =====================

    /** Canales en marcha, por el token del enlace. Se toca siempre dentro de synchronized(hubs). */
    private val hubs = HashMap<String, LiveHub>()

    /** Hasta dónde (en bytes) se acepta abrir un canal nuevo: los sondeos al final del "archivo" no lo abren. */
    private val LIVE_REACH = 8L * 1024 * 1024

    /** [LIVE-FRESCO-1] Quita y cierra el flujo del canal [url]; el próximo pedido de la TV abre uno nuevo. */
    private fun dropLiveHub(url: String) {
        val token = android.util.Base64.encodeToString(url.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        val h = synchronized(hubs) { hubs.remove(token) }
        if (h != null) {
            h.close()
            DebugLog.add("  LIVE-FRESCO: flujo anterior cerrado")
        }
    }

    /** [GZIP-1] Crea el flujo del canal y lee la primera lista; ante un fallo pasajero reintenta una vez. */
    private fun openLiveStream(target: String): LiveHlsStream {
        liveQuality = context.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("tv_quality", 0).let { if (it in 0..3) it else 0 }   // [CALIDAD-1] 3 = automática [CALIDAD-2]
        if (liveQuality == 3) NetMeter.measureIfStale(context)   // [CALIDAD-2]
        NetLearn.init(context)   // [APRENDE-27]
        var stream = LiveHlsStream(target)
        try {
            stream.prepare()
        } catch (e: LiveUnsupported) {
            stream.close()
            throw e
        } catch (e: Exception) {
            DebugLog.add("  LIVE falló al preparar (${e.javaClass.simpleName}: ${e.message}): se reintenta una vez")
            stream.close()
            try { Thread.sleep(500) } catch (_: InterruptedException) {}
            stream = LiveHlsStream(target)
            try {
                stream.prepare()
            } catch (e2: Exception) {
                stream.close()
                throw e2
            }
        }
        return stream
    }

    /** Devuelve el flujo en marcha del canal (o lo abre). null = pedido lejano sin flujo abierto (se rellena).
     *  Si devuelve un flujo, ya contó un cliente: quien lo use debe llamar a release() al terminar. */
    private fun findOrCreateHub(token: String, target: String, start: Long): LiveHub? {
        val now = System.currentTimeMillis()
        val iter = hubs.entries.iterator()
        while (iter.hasNext()) {
            val h = iter.next().value
            if (h.closed || (h.clients.get() == 0 && now - h.lastUse > h.esperaMs)) { h.close(); iter.remove() }   // [PAUSA-LIVE-1] 3 min (antes 30 s)
        }
        var h = hubs[token]
        // un pedido desde el principio, con el flujo viejo o ya reciclado: se empieza de nuevo (si no, la TV vería lo de hace rato)
        if (h != null && start == 0L && !Retroceso.pendiente() && (!h.hasFrom0() || now - h.lastUse > 10_000L)) {
            DebugLog.add("  LIVE2 se reinicia el canal (el flujo anterior estaba viejo)")
            h.close()
            hubs.remove(token)
            h = null
        }
        if (h == null) {
            if (start > LIVE_REACH) return null
            // [PAUSA-LIVE-1] al abrir otro canal, los demás sin clientes ya no se usan (cada uno guarda 16 MB)
            val others = hubs.entries.iterator()
            while (others.hasNext()) {
                val ent = others.next()
                if (ent.key != token && ent.value.clients.get() == 0) { ent.value.close(); others.remove() }
            }
            Anillo.preparar(context)   // [PAUSA-VIVO-40a]
            val prof = TvProfile.current()   // [COMPAT-TV-1b] cada TV tiene su forma: la clásica (Hisense) queda igual
            DebugLog.add("  LIVE2 perfil de TV: ${prof.id} (${prof.reason})")
            h = if (prof.quickStart) {
                liveQuality = context.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("tv_quality", 0).let { if (it in 0..3) it else 0 }   // [CALIDAD-1] 3 = automática [CALIDAD-2]
                if (liveQuality == 3) NetMeter.measureIfStale(context)   // [CALIDAD-2]
        NetLearn.init(context)   // [APRENDE-27]
                LiveHub(LiveHlsStream(target), true, prof.fillAfterMs) { openLiveStream(target) }
            } else {
                LiveHub(openLiveStream(target), false, prof.fillAfterMs) { openLiveStream(target) }   // [RECUP-1] el 2.º es para reabrir
            }
            h.start()
            hubs[token] = h
            DebugLog.add("  LIVE2 flujo nuevo del canal")
        }
        h.clients.incrementAndGet()
        h.lastUse = now
        return h
    }

    /** Baja el canal (LiveHlsStream) en un hilo propio y guarda los bytes en un buffer circular numerado desde 0,
     *  como si fuera un archivo. Varias conexiones de la TV leen del mismo buffer, cada una desde su posición. */
    private class LiveHub(
        first: LiveHlsStream,
        private val prepareFirst: Boolean,     // [COMPAT-TV-1b] true = la lista se lee en el hilo del hub (la TV recibe respuesta al instante)
        private val fillAfterMs: Long,         // [COMPAT-TV-1b] segundos sin datos antes de rellenar con paquetes nulos (según el perfil de la TV)
        private val opener: () -> LiveHlsStream
    ) {
        @Volatile private var src: LiveHlsStream = first   // [RECUP-1] se cambia al reabrir el origen
        private val ring = Anillo.nuevo()            // [PAUSA-VIVO-40a] memoria o disco
        private val cap = ring.cap                    // bytes que se conservan atrás
        private val look = 6L * 1024 * 1024           // cuánto se adelanta a lo ya entregado a la TV
        private val lock = java.util.concurrent.locks.ReentrantLock()
        private val cond = lock.newCondition()
        private var head = 0L                         // bytes producidos hasta ahora
        private var served = 0L                       // posición más alta entregada a la TV
        @Volatile private var ended = false
        @Volatile var closed = false
            private set
        @Volatile var lastUse = System.currentTimeMillis()
        val clients = java.util.concurrent.atomic.AtomicInteger(0)

        // [RECUP-1] reconexión automática y detector de atascos
        private val maxRetry = 6
        private val stallMs = 12_000L      // [REFUERZO-1] antes 25 s: el origen se reabre antes y el congelamiento dura la mitad
        private val fillMaxMs = 40_000L    // [REFUERZO-1] tope del relleno (también mientras se reconecta); pasado esto ya no se rellena

        // [HUECOS-TS-1] si el origen no da datos, se rellena con paquetes TS nulos para que la TV no cierre la conexión
        // [COMPAT-TV-1b] fillAfterMs ya no es fijo: viene del perfil de la TV (clásico 5 s, rápido 1 s)
        private val firstStallMs = 30_000L  // [COMPAT-TV-1b] perfil rápido: el primer dato puede tardar (lista + primer fragmento); no se reabre antes
        @Volatile private var stalls = 0     // [APRENDE-27] veces que hubo que reabrir el origen
        @Volatile private var recorded = false
        @Volatile private var preparing = false
        @Volatile private var gotData = false
        private val born = System.currentTimeMillis()   // [COMPAT-TV-1c]
        private val fillPackets = 64        // 64 x 188 = 12 032 bytes por segundo de hueco
        private var filling = false         // solo lo toca el vigilante
        private var fillLogged = false      // solo se anota el hueco si pasa de 10 s (los de 5-7 s entre fragmentos normales no)
        private var fillBytes = 0L
        private var fillT0 = 0L
        private var attempts = 0
        private var goodSince = 0L
        private var recovering = false
        @Volatile private var reconnecting = false
        @Volatile private var lastProduce = System.currentTimeMillis()

        // [PAUSA-LIVE-1] 3 min sin clientes (antes 30 s): con la TV en pausa el canal sigue abierto y al reanudar la TV encuentra su posición
        private fun idleTooLong(): Boolean = clients.get() == 0 && System.currentTimeMillis() - lastUse > ring.esperaMs

        val esperaMs get() = ring.esperaMs

        @Volatile var base = 0L

        /** [PAUSA-VIVO-40b] Posición de hace [seg] segundos, según el ritmo medio del canal. */
        fun atras(seg: Int): Long {
            lock.lock()
            val porSegundo = try { head * 1000 / maxOf(1000L, System.currentTimeMillis() - born) } finally { lock.unlock() }
            return liveStart(1_000_000L + porSegundo * seg)
        }

        fun hasFrom0(): Boolean {
            lock.lock()
            try { return head <= cap } finally { lock.unlock() }
        }

        /** true si [start] está en el buffer o a poca distancia por delante (se espera a que llegue). */
        fun canServe(start: Long): Boolean {
            lock.lock()
            try { return start >= maxOf(0L, head - cap) && start <= head + look } finally { lock.unlock() }
        }

        /** [COMPAT-TV-1c] Posición donde empieza una conexión de flujo en vivo: unos [back] bytes antes del final del buffer
         *  (o el principio si hay poco), alineada a paquetes TS de 188 bytes. */
        fun liveStart(back: Long): Long {
            lock.lock()
            try {
                val s = maxOf(maxOf(0L, head - cap), head - back)
                return ((s + 187L) / 188L) * 188L
            } finally { lock.unlock() }
        }

        /** [FIN-VIDEO-1] true si el flujo ya terminó y [start] cae después del último byte. */
        fun isPastEnd(start: Long): Boolean {
            lock.lock()
            try { return ended && head > 0L && start >= head } finally { lock.unlock() }
        }

        fun total(): Long {
            lock.lock()
            try { return head } finally { lock.unlock() }
        }

        private var pastEndLogged = false
        /** true solo la primera vez, para anotarlo una vez en el /log. */
        @Synchronized fun firstPastEnd(): Boolean {
            if (pastEndLogged) return false
            pastEndLogged = true
            return true
        }

        fun window(): String {
            lock.lock()
            try { return "${maxOf(0L, head - cap)}-$head" } finally { lock.unlock() }
        }

        fun release() {
            clients.decrementAndGet()
            lastUse = System.currentTimeMillis()
        }

        /** [RECUP-1] Si el flujo se cortó a mitad de un paquete TS, lo completa con 0xFF para que la TV no pierda el ritmo de 188 bytes. */
        private fun padToPacket() {
            lock.lock()
            try {
                val rest = (head % 188L).toInt()
                if (rest != 0) {
                    var left = 188 - rest
                    while (left > 0) {
                        ring[(head % cap).toInt()] = 0xFF.toByte()
                        head++
                        left--
                    }
                    cond.signalAll()
                }
            } finally { lock.unlock() }
        }

        /** [HUECOS-TS-1] Escribe [packets] paquetes TS nulos (PID 0x1FFF, sin reloj) al final del buffer, para que la TV
         *  reciba bytes durante un hueco del origen. Solo si el buffer termina en un paquete completo; si no, false. */
        private fun fillNulls(packets: Int): Boolean {
            lock.lock()
            try {
                if (closed || head % 188L != 0L) return false
                var left = packets * 188
                while (left > 0) {
                    val v = when ((head % 188L).toInt()) { 0 -> 0x47; 1 -> 0x1F; 3 -> 0x10; else -> 0xFF }
                    ring[(head % cap).toInt()] = v.toByte()
                    head++
                    left--
                }
                cond.signalAll()
                return true
            } finally { lock.unlock() }
        }

        /** [RECUP-1] Reabre el origen con esperas crecientes (1-2-4-8-8-8 s, máx. [maxRetry] intentos).
         *  false = no se pudo o se cerró: el flujo termina como antes. */
        private fun reconnect(): Boolean {
            reconnecting = true
            stalls++   // [APRENDE-27]
            MediaServer.lastLiveStallMs = System.currentTimeMillis()   // [AUTO-REENVIO-1]
            try {
                while (!closed && attempts < maxRetry) {
                    attempts++
                    val wait = minOf(8000L, 1000L shl minOf(attempts - 1, 3))
                    DebugLog.add("  LIVE2 reconectando ($attempts/$maxRetry) en ${wait / 1000} s")
                    var slept = 0L
                    while (slept < wait && !closed) {
                        try { Thread.sleep(250) } catch (_: InterruptedException) {}
                        slept += 250
                    }
                    if (closed || idleTooLong()) return false
                    try { src.close() } catch (_: Exception) {}
                    try {
                        val ns = opener()
                        if (closed) { ns.close(); return false }
                        src = ns
                        recovering = true
                        goodSince = 0L
                        lastProduce = System.currentTimeMillis()
                        return true
                    } catch (e: Exception) {
                        DebugLog.add("  LIVE2 la reconexión falló: ${e.javaClass.simpleName}: ${e.message}")
                    }
                }
                if (!closed) DebugLog.add("  LIVE2 no se pudo recuperar el canal tras $attempts intentos")
                return false
            } finally { reconnecting = false }
        }

        /** [RECUP-1] Vigilante: si la TV está leyendo y llevan [stallMs] sin llegar bytes, cierra el origen
         *  (eso desbloquea la lectura) y el hilo principal lo reabre. El freno por [look] no cuenta como atasco. */
        private fun startWatchdog() {
            val w = Thread {
                try {
                    while (!closed && !ended) {
                        try { Thread.sleep(1000) } catch (_: InterruptedException) {}
                        if (closed || ended) continue
                        if (reconnecting || preparing) {   // [COMPAT-TV-1b] también mientras se prepara la primera lista; [REFUERZO-1] mientras se reconecta el origen también se rellena (antes la TV se quedaba sin bytes y quitaba el canal)
                            val idleR = System.currentTimeMillis() - lastProduce
                            if (clients.get() > 0 && idleR > fillAfterMs && idleR <= fillMaxMs) {
                                if (!filling) { filling = true; fillLogged = false; fillBytes = 0L; fillT0 = System.currentTimeMillis() }
                                if (fillNulls(fillPackets)) fillBytes += fillPackets * 188L
                            }
                            continue
                        }
                        val braked = run {
                            lock.lock()
                            try { head - served >= look } finally { lock.unlock() }
                        }
                        // [HUECOS-TS-1] sin datos del origen: relleno hasta que el atasco ([REFUERZO-1] 12 s) reabre el origen
                        val idle = System.currentTimeMillis() - lastProduce
                        val limit = if (prepareFirst && !gotData) firstStallMs else stallMs   // [COMPAT-TV-1b]
                        // [LIVE-ATASCO-PLUTO-1] si un fragmento se está bajando no es un atasco (tope: 60 s sin entregar nada)
                        val netIdle = System.currentTimeMillis() - maxOf(lastProduce, src.netMs)
                        val stuck = netIdle > limit || idle > 60_000L
                        if (!braked && clients.get() > 0 && idle > fillAfterMs && !stuck && idle <= fillMaxMs) {
                            if (!filling) { filling = true; fillLogged = false; fillBytes = 0L; fillT0 = System.currentTimeMillis() }
                            val ok = fillNulls(fillPackets)
                            if (ok) fillBytes += fillPackets * 188L
                            if (!fillLogged && idle > 10_000L) {
                                fillLogged = true
                                DebugLog.add("  HUECO: sin datos ${idle / 1000} s, " + (if (ok) "se rellena con paquetes nulos" else "no se rellena (paquete a medias)") +
                                    " (conexiones de la TV: ${clients.get()})")
                            }
                        } else if (filling && idle <= fillAfterMs) {
                            filling = false
                            if (fillLogged) DebugLog.add("  HUECO: fin del relleno (${fillBytes / 1000} KB en ${(System.currentTimeMillis() - fillT0) / 1000} s; conexiones de la TV: ${clients.get()})")
                        }
                        if (!braked && clients.get() > 0 && stuck) {
                            MediaServer.lastLiveStallMs = System.currentTimeMillis()   // [AUTO-REENVIO-1]
                            DebugLog.add("  LIVE2 atasco: sin datos ${limit / 1000} s, se reabre el canal")
                            lastProduce = System.currentTimeMillis()
                            src.close()
                        }
                    }
                } catch (e: Exception) { DebugLog.err("LIVE vigilante", e) }
            }
            w.isDaemon = true
            w.name = "castv-live-watch"
            w.start()
        }

        fun start() {
            startWatchdog()
            val t = Thread {
                val tmp = ByteArray(32768)
                try {
                    if (prepareFirst) {   // [COMPAT-TV-1b] la TV ya tiene respuesta; la lista se lee ahora y el vigilante rellena mientras tanto
                        val t0 = System.currentTimeMillis()
                        lastProduce = System.currentTimeMillis()
                        preparing = true
                        try {
                            try {
                                src.prepare()
                            } catch (e: LiveUnsupported) {
                                throw e
                            } catch (e: Exception) {
                                DebugLog.add("  LIVE falló al preparar (${e.javaClass.simpleName}: ${e.message}): se reintenta una vez")
                                try { src.close() } catch (_: Exception) {}
                                try { Thread.sleep(500) } catch (_: InterruptedException) {}
                                src = opener()
                            }
                        } catch (e: Exception) {
                            DebugLog.add("  LIVE no se pudo preparar: ${e.javaClass.simpleName}: ${e.message}")
                            close()
                        } finally { preparing = false }
                        DebugLog.add("  LIVE2 lista del canal lista a los ${(System.currentTimeMillis() - t0) / 1000.0} s")   // [COMPAT-TV-1c] medida del arranque
                    }
                    while (!closed) {
                        if (idleTooLong()) {
                            DebugLog.add("  LIVE2 canal sin clientes por 3 min: se cierra")
                            close()
                            break
                        }
                        // freno: no se adelanta más de [look] bytes a lo que ya recibió la TV
                        lock.lock()
                        try {
                            while (!closed && head - served >= look && !idleTooLong()) {
                                cond.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                            }
                        } finally { lock.unlock() }
                        if (closed) break
                        lastProduce = System.currentTimeMillis()
                        lock.lock()   // [LIVE-ATASCO-PLUTO-1b]
                        try { src.aheadBytes = maxOf(0L, head - served) } finally { lock.unlock() }
                        val n = src.read(tmp, 0, tmp.size)
                        if (n < 0) {
                            if (closed) break
                            if (src.isFinished()) break   // [RECUP-1] lista cerrada de verdad: fin normal
                            padToPacket()
                            if (!reconnect()) break
                            continue
                        }
                        lock.lock()
                        try {
                            var o = 0
                            while (o < n) {
                                val p = (head % cap).toInt()
                                val c = minOf(n - o, cap - p)
                                ring.put(p, tmp, o, c)
                                head += c
                                o += c
                            }
                            cond.signalAll()
                        } finally { lock.unlock() }
                        // [RECUP-1] datos buenos: se anota y, tras 30 s seguidos, se reinicia el contador de intentos
                        val tNow = System.currentTimeMillis()
                        lastProduce = tNow
                        if (!gotData && prepareFirst) DebugLog.add("  LIVE2 primer dato del canal a los ${(tNow - born) / 1000} s del pedido de la TV")   // [COMPAT-TV-1c]
                        gotData = true   // [COMPAT-TV-1b]
                        if (recovering) { recovering = false; DebugLog.add("  LIVE2 recuperado: llegan datos otra vez") }
                        if (attempts > 0) {
                            if (goodSince == 0L) goodSince = tNow
                            else if (tNow - goodSince > 30_000L) { attempts = 0; goodSince = 0L }
                        }
                    }
                } catch (e: Exception) {
                    DebugLog.add("  LIVE2 error del flujo: ${e.javaClass.simpleName}: ${e.message}")
                }
                lock.lock()
                try { ended = true; cond.signalAll() } finally { lock.unlock() }
            }
            t.isDaemon = true
            t.name = "castv-live-hub"
            t.start()
        }

        /** Copia hasta [len] bytes desde la posición [pos]; espera si aún no llegan. -1 = fin; -2 = ya salió del buffer. */
        fun readAt(pos: Long, b: ByteArray, off: Int, len: Int): Int {
            lock.lock()
            try {
                while (true) {
                    if (closed) return -1
                    if (pos < head - cap) return -2
                    if (pos < head) {
                        val n = minOf(len.toLong(), head - pos).toInt()
                        var o = 0
                        while (o < n) {
                            val p = ((pos + o) % cap).toInt()
                            val c = minOf(n - o, cap - p)
                            ring.get(p, b, off + o, c)
                            o += c
                        }
                        if (pos + n > served) {
                            served = pos + n
                            cond.signalAll()
                        }
                        lastUse = System.currentTimeMillis()
                        return n
                    }
                    if (ended) return -1
                    cond.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                    lastUse = System.currentTimeMillis()
                }
            } finally { lock.unlock() }
        }

        fun close() {
            ring.cerrar()   // [PAUSA-VIVO-40a]
            if (closed) return
            closed = true
            if (!recorded && gotData) {   // [APRENDE-27] cómo le fue a esta calidad en esta hora
                recorded = true
                try { NetLearn.record(src.qUsed, stalls, System.currentTimeMillis() - born) } catch (e: Exception) { DebugLog.err("APRENDE-27", e) }
            }
            lock.lock()
            try { cond.signalAll() } finally { lock.unlock() }
            src.close()
        }
    }

    /** Lo que lee una conexión de la TV: [remaining] bytes del buffer del canal a partir de [pos]. */
    private class HubStream(private val hub: LiveHub, private var pos: Long, private var remaining: Long) : InputStream() {
        private var done = false
        private var released = false

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (done || remaining <= 0) return -1
            val n = hub.readAt(pos, b, off, minOf(len.toLong(), remaining).toInt())
            if (n <= 0) { done = true; return -1 }
            pos += n
            remaining -= n
            return n
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xff)
        }

        override fun close() {
            if (!released) { released = true; hub.release() }
        }
    }

    /** Relleno para lo que la TV pide lejos de lo ya bajado (sondeos al final del "archivo"):
     *  paquetes TS nulos (PID 0x1FFF, sin reloj), válidos y sin abrir el origen. */
    private class NullTsStream(private var pos: Long, private var remaining: Long) : InputStream() {
        private var sent = 0L

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining <= 0) return -1
            // [LIVE-ATASCO-PLUTO-1] pasados 2 MB el relleno va frenado (~160 KB/s) para no quitarle Wi-Fi al canal
            var max = len
            if (sent > 2_000_000L) {
                try { Thread.sleep(100) } catch (_: InterruptedException) {}
                max = minOf(len, 16384)
            }
            val n = minOf(max.toLong(), remaining).toInt()
            sent += n
            for (i in 0 until n) {
                val v = when (((pos + i) % 188).toInt()) { 0 -> 0x47; 1 -> 0x1F; 3 -> 0x10; else -> 0xFF }
                b[off + i] = v.toByte()
            }
            pos += n
            remaining -= n
            return n
        }

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xff)
        }
    }

    /** [TV-DIAG-1b] Sirve el tono de prueba (WAV en memoria) con Range y HEAD, como los demás archivos. */
    private fun serveTono(session: IHTTPSession): Response {
        diagHits++
        val data = TvPrueba.tono()
        val total = data.size.toLong()
        var start = 0L
        var end = total - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) {
                    start = maxOf(0L, total - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), total - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0; end = total - 1; partial = false
            }
            if (partial && (start >= total || start > end)) {
                val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r.addHeader("Content-Range", "bytes */$total")
                return r
            }
        }
        val length = end - start + 1
        DebugLog.add("  -> DIAG tono ${if (partial) "206" else "200"} bytes $start-$end de $total")
        val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(status, "audio/wav", "")
            response.addHeader("Content-Length", length.toString())
        } else {
            response = newFixedLengthResponse(status, "audio/wav",
                ByteArrayInputStream(data, start.toInt(), length.toInt()), length)
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$total")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }

    /** [ANUNCIO-TV-1b] Sirve el mensaje de voz (WAV en memoria) con Range y HEAD, como el tono de prueba. No anota nada del contenido (R9). */
    private fun serveVoz(session: IHTTPSession, n: Int?): Response {
        val data = if (n != null) AnuncioVoz.bytesFor(n) else null
        if (data == null) {
            DebugLog.add("404 voz (ya no es la actual)")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        }
        val total = data.size.toLong()
        var start = 0L
        var end = total - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) {
                    start = maxOf(0L, total - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), total - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0; end = total - 1; partial = false
            }
            if (partial && (start >= total || start > end)) {
                val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r.addHeader("Content-Range", "bytes */$total")
                return r
            }
        }
        val length = end - start + 1
        DebugLog.add("  -> voz ${if (partial) "206" else "200"} audio/wav bytes $start-$end de $total")
        val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(status, "audio/wav", "")
            response.addHeader("Content-Length", length.toString())
        } else {
            response = newFixedLengthResponse(status, "audio/wav",
                ByteArrayInputStream(data, start.toInt(), length.toInt()), length)
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$total")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }

    /** [FTP-6] Como [serveFile] (Content-Length, HEAD y Range), pero los bytes vienen del otro equipo por FTP o SMB. */
    private fun serveEquipo(session: IHTTPSession): Response {
        val clave = session.uri.removePrefix("/equipo/").substringBeforeLast('.')
        val item = EquipoShare.buscar(clave)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        val total = item.size
        DebugLog.add("TV pide ${session.method} /equipo range=${session.headers["range"] ?: "-"} de ${session.headers["remote-addr"] ?: "?"}")
        val tramo = EquipoShare.rango(session.headers["range"], total)
        if (tramo == null) {
            val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
            r.addHeader("Content-Range", "bytes */$total")
            return r
        }
        val (start, end, partial) = tramo
        val length = end - start + 1
        val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(status, item.mime, "")
            response.addHeader("Content-Length", length.toString())
        } else {
            val input = try {
                item.abrir(start)
            } catch (e: Exception) {
                DebugLog.err("FTP-6 abrir en el equipo", e)
                return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "El equipo no contesta")
            }
            response = newFixedLengthResponse(status, item.mime, input, length)
        }
        DebugLog.add("  -> EQUIPO ${if (partial) "206" else "200"} ${item.mime} bytes $start-$end de $total")
        response.addHeader("Accept-Ranges", "bytes")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$total")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }

    /** [TV-UNIVERSAL-2c] La carátula en memoria (JPEG, ver [CastArt]). Solo la actual; si ya no es, 404. */
    private fun serveArt(n: Int?): Response {
        val ctx = appContext()
        val data = if (n != null && ctx != null) CastArt.bytesFor(ctx, n) else null
        if (data == null) {
            DebugLog.add("404 carátula (ya no es la actual o no tiene imagen)")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        }
        DebugLog.add("  -> ART 200 image/jpeg " + data.size + " bytes")
        val response = newFixedLengthResponse(Response.Status.OK, "image/jpeg", ByteArrayInputStream(data), data.size.toLong())
        response.addHeader("Cache-Control", "no-store")
        return response
    }

    /** [TV-SUBS-1] El subtítulo en memoria (SRT, ver [TvSubs]) con Content-Length y HEAD. Solo el actual; si ya no es, 404. */
    private fun serveSub(session: IHTTPSession, n: Int?, vtt: Boolean = false): Response {
        val data = if (n != null) (if (vtt) TvSubs.vttFor(n) else TvSubs.bytesFor(n)) else null   // [TV-UNIVERSAL-2b] WebVTT para Chromecast
        val tipo = if (vtt) "text/vtt" else "text/srt"
        if (data == null) {
            DebugLog.add("404 subtítulo (ya no es el actual)")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        }
        DebugLog.add("  -> SUBS 200 " + tipo + " " + data.size + " bytes")
        if (n != null) TvSubs.markFetched(n)
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(Response.Status.OK, tipo, "")
            response.addHeader("Content-Length", data.size.toString())
        } else {
            response = newFixedLengthResponse(Response.Status.OK, tipo, ByteArrayInputStream(data), data.size.toLong())
        }
        response.addHeader("Cache-Control", "no-store")
        response.addHeader("transferMode.dlna.org", "Interactive")
        return response
    }

    /** [FOTOS-TV-1a] Una foto en memoria (JPEG ya reducido, ver [FotosTv]) con Content-Length, HEAD y Range, como los demás archivos. */
    private fun serveFoto(session: IHTTPSession, token: String): Response {
        val n = token.toIntOrNull()
        val data = if (n != null) FotosTv.bytesFor(n) else null
        if (data == null) {
            DebugLog.add("404 foto $token (ya no es la actual)")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        }
        val total = data.size.toLong()
        var start = 0L
        var end = total - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) {
                    start = maxOf(0L, total - e.toLong())
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), total - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0; end = total - 1; partial = false
            }
            if (partial && (start >= total || start > end)) {
                val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r.addHeader("Content-Range", "bytes */$total")
                return r
            }
        }
        val length = end - start + 1
        DebugLog.add("  -> ${if (partial) "206" else "200"} image/jpeg bytes $start-$end de $total")
        val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
        val response: Response
        if (session.method == Method.HEAD) {
            response = newFixedLengthResponse(status, "image/jpeg", "")
            response.addHeader("Content-Length", length.toString())
        } else {
            response = newFixedLengthResponse(status, "image/jpeg",
                ByteArrayInputStream(data, start.toInt(), length.toInt()), length)
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$total")
        response.addHeader("transferMode.dlna.org", "Interactive")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }

    /** [ADIVINA-1] Entrega la canción del juego saltando la etiqueta del principio. Ya pasó la puerta RED-1. */
    private fun serveAdivina(session: IHTTPSession, clave: String): Response {
        val id = Trivia.cancion(clave)
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        val uri = Uri.parse("content://media/external/audio/media/$id")
        val cab = ByteArray(10)
        try {
            context.contentResolver.openInputStream(uri)?.use { java.io.DataInputStream(it).readFully(cab) }
        } catch (e: java.io.IOException) { cab.fill(0) }
        return serveFile(session, uri, "audio/mpeg", Trivia.saltoId3(cab))
    }

    private fun serveFile(session: IHTTPSession, uri: Uri, mime: String, salto: Long = 0L): Response {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "No encontrado")
        val desde = if (salto < pfd.statSize) salto else 0L   // [ADIVINA-1]
        val total = pfd.statSize - desde

        // Range: bytes=start-end
        var start = 0L
        var end = total - 1
        var partial = false
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore(",").trim()
            val s = spec.substringBefore("-")
            val e = spec.substringAfter("-", "")
            try {
                if (s.isEmpty()) { // sufijo: últimos N bytes
                    val n = e.toLong()
                    start = maxOf(0L, total - n)
                } else {
                    start = s.toLong()
                    if (e.isNotEmpty()) end = minOf(e.toLong(), total - 1)
                }
                partial = true
            } catch (_: NumberFormatException) {
                start = 0; end = total - 1; partial = false
            }
            if (partial && (start >= total || start > end)) {
                pfd.close()
                val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r.addHeader("Content-Range", "bytes */$total")
                return r
            }
        }
        val length = end - start + 1
        DebugLog.add("  -> ${if (partial) "206" else "200"} $mime bytes $start-$end de $total")

        val response: Response
        if (session.method == Method.HEAD) {
            pfd.close()
            response = newFixedLengthResponse(
                if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, mime, "")
            response.addHeader("Content-Length", length.toString())
        } else {
            val input = FileInputStream(pfd.fileDescriptor)
            if (desde + start > 0) input.channel.position(desde + start)
            response = newFixedLengthResponse(
                if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK,
                mime, BoundedStream(pfd, input, length), length)
        }
        response.addHeader("Accept-Ranges", "bytes")
        if (partial) response.addHeader("Content-Range", "bytes $start-$end/$total")
        response.addHeader("transferMode.dlna.org", "Streaming")
        response.addHeader("contentFeatures.dlna.org",
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000")
        return response
    }
}
