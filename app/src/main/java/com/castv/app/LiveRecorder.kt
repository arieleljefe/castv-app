package com.castv.app

import android.content.Context
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * [REC-1] Graba un canal en vivo a un archivo .ts en Descargas. Un solo trabajo a la vez. Baja el canal con su propio
 * flujo (MediaServer.recordLive), aparte del que va al TV. Avance y «Cancelar» (que aquí PARA y GUARDA lo grabado)
 * en la notificación de LinkJobNotifier. Se detiene solo al cumplirse el tiempo, al quedar poco espacio o si el canal
 * ya no se puede recuperar. No guarda ni anota el enlace (R9).
 */
object LiveRecorder {
    /** Espacio libre mínimo para empezar y para seguir (bytes). */
    private const val MIN_START = 300L * 1024 * 1024
    private const val MIN_KEEP = 100L * 1024 * 1024
    /** Tope de «hasta que yo pare». */
    private const val MAX_MIN = 8 * 60

    @Volatile var running = false
        private set
    @Volatile var name = ""
        private set
    @Volatile private var stopReq = false
    @Volatile private var lowSpace = false
    @Volatile private var lastSpaceCheck = 0L

    /** [RADIOGRAB-21] Enlaces que son de radio (se anotan junto a las programadas, fuera del respaldo). */
    private fun recPrefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv_recsched", Context.MODE_PRIVATE)
    private fun isRadio(ctx: Context, url: String): Boolean = recPrefs(ctx).getStringSet("radios", null)?.contains(url) == true
    fun markRadio(ctx: Context, url: String) {
        val set = HashSet(recPrefs(ctx).getStringSet("radios", null) ?: emptySet<String>())
        if (set.add(url)) recPrefs(ctx).edit().putStringSet("radios", set).apply()
    }

    /** Pide parar y guardar lo grabado hasta ahora. */
    fun stop() { stopReq = true }

    private fun freeBytes(): Long = try {
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    } catch (e: Exception) { Long.MAX_VALUE }

    /** Empieza a grabar [url] durante [minutes] minutos (0 = hasta que se pare, máx. 8 h).
     *  Devuelve null si empezó, o el motivo por el que no. */
    fun start(context: Context, channelName: String, url: String, minutes: Int): String? {
        if (running) return "Ya hay una grabación en curso ($name)"
        val path = url.substringBefore('?').lowercase(Locale.ROOT)
        // [RADIOGRAB-21] una radio de flujo continuo se copia tal cual; una radio .m3u8 usa el camino de los canales
        val radio = isRadio(context, url) && !path.endsWith(".m3u8")
        if (!radio && listOf(".mp4", ".mkv", ".avi", ".mp3", ".aac", ".m4a", ".flac", ".ogg", ".wav").any { path.endsWith(it) })
            return "Solo se pueden grabar canales en vivo"
        val libre = freeBytes()   // [ESPACIO-1]
        if (libre < MIN_START) return "Queda poco espacio libre (" + Espacio.texto(libre) + "): para grabar hacen falta al menos " + Espacio.texto(MIN_START)
        val ctx = context.applicationContext
        val mins = if (minutes <= 0) MAX_MIN else minutes.coerceAtMost(MAX_MIN)
        val maxMs = mins * 60_000L
        val title = Mp3Converter.cleanTitle(channelName).let { if (it == "audio") "Canal" else it }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ROOT).format(Date())
        if (radio) {
            begin(channelName)
            recordRadio(ctx, channelName, "$title (grabación $stamp)", url, maxMs)
            return null
        }
        val sink = try {
            Mp3Converter.openSink(ctx, "$title (grabación $stamp).ts", "video/mp2t")
        } catch (e: Exception) { return "No se pudo crear el archivo en Descargas" }
        begin(channelName)
        // misma calidad que los canales al TV (Ajustes › Emisión al TV › Calidad en TV)
        MediaServer.liveQuality = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("tv_quality", 0).let { if (it in 0..2) it else 0 }
        thread(name = "castv-rec") {
            val t0 = System.currentTimeMillis()
            var total = 0L
            var reason = ""
            var wl: PowerManager.WakeLock? = null
            try {
                try {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:rec").apply {
                        setReferenceCounted(false)
                        acquire(maxMs + 120_000L)
                    }
                } catch (e: Exception) { DebugLog.add("REC: no se pudo pedir el bloqueo de CPU: ${e.message}") }
                DebugLog.add("REC inicio: máx. $mins min")
                reason = MediaServer.recordLive(url, sink.stream, maxMs, {
                    if (stopReq || LinkJobNotifier.cancel) true
                    else {
                        val now = System.currentTimeMillis()
                        if (now - lastSpaceCheck > 10_000L) {
                            lastSpaceCheck = now
                            if (freeBytes() < MIN_KEEP) lowSpace = true
                        }
                        lowSpace
                    }
                }, { b ->
                    total = b
                    val sec = (System.currentTimeMillis() - t0) / 1000
                    val clock = String.format(Locale.ROOT, "%d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60)
                    val pct = if (minutes > 0) (sec * 100 / (mins * 60L)).toInt().coerceIn(0, 100) else -1
                    LinkJobNotifier.progress(ctx, "Grabando $channelName",
                        "$clock · ${b / 1048576} MB · «Cancelar» para parar y guardar", pct)
                })
                if (reason.isEmpty() && lowSpace) reason = "Quedó poco espacio libre."
            } catch (e: Exception) {
                reason = "Error al grabar (${e.javaClass.simpleName})."
                DebugLog.err("REC", e)
            }
            try { wl?.release() } catch (e: Exception) { }
            try {
                if (total <= 0L) {
                    sink.abort()
                    LinkJobNotifier.done(ctx, "No se grabó nada", if (reason.isEmpty()) channelName else reason, null)
                } else {
                    val file = sink.commit()
                    val mb = total / 1048576
                    val saved = sink.savedUri()
                    Recordings.noteDuration(ctx, saved, (System.currentTimeMillis() - t0) / 1000)   // [REC-3]
                    LinkJobNotifier.done(ctx, "Grabación terminada", "$file · $mb MB" + (if (reason.isEmpty()) "" else " · $reason"), saved)
                }
            } catch (e: Exception) {
                DebugLog.err("REC cierre", e)
                LinkJobNotifier.clear(ctx)
            }
            LinkJobNotifier.cancel = false
            running = false
        }
        return null
    }

    private fun begin(channelName: String) {
        running = true
        name = channelName
        stopReq = false
        lowSpace = false
        lastSpaceCheck = 0L
        LinkJobNotifier.cancel = false
    }

    // ------------------------------------------------------------ [RADIOGRAB-21] radios de flujo continuo

    private fun openRadio(url: String): HttpURLConnection {
        var u = URL(url)
        for (i in 0 until 5) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "CASTV/1.0")
            val code = c.responseCode
            if (code == 200) return c
            val loc = c.getHeaderField("Location")
            c.disconnect()
            if (code !in 300..399 || loc == null) throw IOException("error $code")
            u = URL(u, loc)
        }
        throw IOException("demasiadas redirecciones")
    }

    /** Extensión y tipo del archivo según lo que dice la emisora; null si no es un audio que se pueda copiar tal cual. */
    private fun audioFormat(type: String?): Pair<String, String>? = when (type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)) {
        "audio/mpeg", "audio/mp3" -> "mp3" to "audio/mpeg"
        "audio/aac", "audio/aacp", "audio/x-aac" -> "aac" to "audio/aac"
        "audio/ogg", "application/ogg", "audio/opus" -> "ogg" to "audio/ogg"
        else -> null
    }

    private fun recordRadio(ctx: Context, station: String, base: String, url: String, maxMs: Long) {
        thread(name = "castv-rec-radio") {
            var wl: PowerManager.WakeLock? = null
            try {
                try {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:rec").apply {
                        setReferenceCounted(false)
                        acquire(maxMs + 120_000L)
                    }
                } catch (e: Exception) { DebugLog.add("REC radio: sin bloqueo de CPU: ${e.message}") }
                var conn: HttpURLConnection? = openRadio(url)
                val format = audioFormat(conn?.contentType)
                if (format == null) {
                    conn?.disconnect()
                    LinkJobNotifier.done(ctx, "No se grabó nada", "$station: la emisora usa un formato que no se puede grabar", null)
                    return@thread
                }
                val sink = Mp3Converter.openSink(ctx, base + "." + format.first, format.second)
                val t0 = System.currentTimeMillis()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                var fails = 0
                var reason = ""
                var lastShown = 0L
                fun ended(): Boolean = stopReq || LinkJobNotifier.cancel || lowSpace || System.currentTimeMillis() - t0 >= maxMs
                while (!ended() && reason.isEmpty()) {
                    var got = 0L
                    try {
                        val c = conn ?: openRadio(url).also { conn = it }
                        if (audioFormat(c.contentType) != format) reason = "La emisora cambió de formato."
                        else c.inputStream.use { ins ->
                            while (!ended()) {
                                val n = ins.read(buf)
                                if (n < 0) break
                                try { sink.stream.write(buf, 0, n) } catch (e: Exception) { reason = "No se pudo escribir el archivo."; break }
                                total += n
                                got += n
                                val now = System.currentTimeMillis()
                                if (now - lastShown >= 1000L) {
                                    lastShown = now
                                    val sec = (now - t0) / 1000
                                    val clock = String.format(Locale.ROOT, "%d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60)
                                    LinkJobNotifier.progress(ctx, "Grabando $station",
                                        "$clock · ${total / 1048576} MB · «Cancelar» para parar y guardar", -1)
                                }
                                if (now - lastSpaceCheck > 10_000L) {
                                    lastSpaceCheck = now
                                    if (freeBytes() < MIN_KEEP) lowSpace = true
                                }
                            }
                        }
                    } catch (e: Exception) { DebugLog.add("REC radio: corte (${e.javaClass.simpleName})") }
                    conn?.disconnect()
                    conn = null
                    if (ended() || reason.isNotEmpty()) break
                    if (got > 256 * 1024) fails = 0
                    if (++fails > 6) reason = "La emisora dejó de responder."
                    else Thread.sleep(fails * 1000L)
                }
                if (lowSpace && reason.isEmpty()) reason = "Quedó poco espacio libre."
                if (total <= 0L) {
                    sink.abort()
                    LinkJobNotifier.done(ctx, "No se grabó nada", if (reason.isEmpty()) station else reason, null)
                } else {
                    val file = sink.commit()
                    val saved = sink.savedUri()
                    Recordings.noteDuration(ctx, saved, (System.currentTimeMillis() - t0) / 1000)
                    LinkJobNotifier.done(ctx, "Grabación terminada", "$file · ${total / 1048576} MB" + (if (reason.isEmpty()) "" else " · $reason"), saved)
                }
            } catch (e: Exception) {
                DebugLog.err("REC radio", e)
                LinkJobNotifier.done(ctx, "No se grabó nada", "$station: no respondió", null)
            } finally {
                try { wl?.release() } catch (e: Exception) { }
                LinkJobNotifier.cancel = false
                running = false
            }
        }
    }
}
