package com.castv.app

import android.content.Context
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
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
        if (listOf(".mp4", ".mkv", ".avi", ".mp3", ".aac", ".m4a", ".flac", ".ogg", ".wav").any { path.endsWith(it) })
            return "Solo se pueden grabar canales en vivo"
        if (freeBytes() < MIN_START) return "Queda poco espacio libre (menos de 300 MB)"
        val ctx = context.applicationContext
        val mins = if (minutes <= 0) MAX_MIN else minutes.coerceAtMost(MAX_MIN)
        val maxMs = mins * 60_000L
        val title = Mp3Converter.cleanTitle(channelName).let { if (it == "audio") "Canal" else it }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.ROOT).format(Date())
        val sink = try {
            Mp3Converter.openSink(ctx, "$title (grabación $stamp).ts", "video/mp2t")
        } catch (e: Exception) { return "No se pudo crear el archivo en Descargas" }
        running = true
        name = channelName
        stopReq = false
        lowSpace = false
        lastSpaceCheck = 0L
        LinkJobNotifier.cancel = false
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
}
