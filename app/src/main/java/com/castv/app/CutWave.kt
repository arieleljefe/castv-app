package com.castv.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import java.nio.ByteOrder

/**
 * [CORTAR-3] Onda de audio y «Subir volumen» del cortador (Taller › Cortar audio).
 * - [analyze]: decodifica el audio una vez (en un hilo aparte) y saca la altura de unas 400 barras para dibujar la onda.
 * - [peakOf]: mide el pico más alto del tramo elegido; [gainFor] calcula cuánto se puede subir sin distorsionar
 *   (hasta -1 dB, tope +18 dB como «Volumen parejo» del Convertidor).
 * No guarda nada, no crea archivos y no escribe nombres en el /log (R9).
 */
object CutWave {

    /** Onda medida: [peaks] de 0 a 1 (uno por trozo igual del archivo) y duración total. */
    class Wave(val peaks: FloatArray, val durationUs: Long)

    private const val BARS = 400
    private const val TARGET = 0.89f    // -1 dB: deja margen para el codificador MP3
    private const val MAX_GAIN = 7.94f  // +18 dB

    /**
     * Decodifica el audio de [src] (entre [startUs] y [endUs]; endUs <= 0 = hasta el final) y llama a [onBuf] con el
     * inicio, el fin y el pico (0..32768) de cada bloque. Devuelve false si no hay audio, no hay decodificador o se cancela.
     */
    private fun scan(
        context: Context,
        src: Uri,
        startUs: Long,
        endUs: Long,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit,
        onBuf: (Long, Long, Int) -> Unit
    ): Boolean {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, src, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return false
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return false
            ex.selectTrack(track)
            if (startUs > 0L) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val totalUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var srcHz = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            if (ch < 1) ch = 1
            if (srcHz < 1) srcHz = 44100
            var pcmFloat = false

            val dec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                return false
            }
            codec = dec
            dec.configure(fmt, null, null, 0)
            dec.start()

            val rangeEnd = if (endUs > 0L) endUs else totalUs
            val span = rangeEnd - startUs
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var idle = 0
            var lastPct = -1

            while (!outDone) {
                if (isCancelled()) return false

                if (!inDone) {
                    val ii = dec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val ib = dec.getInputBuffer(ii)
                        val n = if (ib != null) ex.readSampleData(ib, 0) else -1
                        if (n < 0 || (endUs > 0L && ex.sampleTime > endUs)) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            val t = ex.sampleTime
                            dec.queueInputBuffer(ii, 0, n, if (t < 0) 0 else t, 0)
                            if (span > 0L && t >= 0) {
                                val pct = (((t - startUs) * 100L) / span).toInt().coerceIn(0, 100)
                                if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                            }
                            ex.advance()
                        }
                    }
                }

                val oi = dec.dequeueOutputBuffer(info, 10000)
                if (oi >= 0) {
                    idle = 0
                    val ob = dec.getOutputBuffer(oi)
                    var reached = false
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.LITTLE_ENDIAN)
                        val bps = if (pcmFloat) 4 else 2
                        val pts = info.presentationTimeUs
                        var fi = 0L
                        var peak = 0
                        var firstUs = -1L
                        var lastUs = pts
                        while (ob.remaining() >= bps * ch) {
                            val ft = pts + (fi * 1000000L) / srcHz
                            fi++
                            var m = 0
                            for (c in 0 until ch) {
                                val v: Int = if (pcmFloat) (ob.getFloat() * 32767f).toInt() else ob.getShort().toInt()
                                val a = if (v < 0) -v else v
                                if (a > m) m = a
                            }
                            if (ft < startUs) continue
                            if (endUs > 0L && ft >= endUs) { reached = true; break }
                            if (firstUs < 0L) firstUs = ft
                            lastUs = ft
                            if (m > peak) peak = m
                        }
                        if (firstUs >= 0L) onBuf(firstUs, lastUs, if (peak > 32768) 32768 else peak)
                    }
                    dec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || reached) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = dec.outputFormat
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) srcHz = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (ch < 1) ch = 1
                    if (srcHz < 1) srcHz = 44100
                    pcmFloat = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone) {
                    idle++
                    if (idle > 500) return false
                }
            }
            return true
        } catch (e: Throwable) {
            return false
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
        }
    }

    /** Onda de todo el archivo (unas 400 barras). null si no se pudo o se canceló. Llamar fuera del hilo principal. */
    fun analyze(context: Context, src: Uri, durationMs: Long, isCancelled: () -> Boolean): Wave? {
        val durUs = durationMs * 1000L
        if (durUs <= 0L) return null
        val pk = FloatArray(BARS)
        val ok = scan(context, src, 0L, -1L, isCancelled, { _ -> }) { a, b, p ->
            val i0 = ((a * BARS) / durUs).toInt().coerceIn(0, BARS - 1)
            val i1 = ((b * BARS) / durUs).toInt().coerceIn(0, BARS - 1)
            val v = p / 32768f
            for (i in i0..i1) if (v > pk[i]) pk[i] = v
        }
        return if (ok) Wave(pk, durUs) else null
    }

    /** Pico más alto (0..32768) del tramo [startUs]..[endUs]; -1 si no se pudo medir o se canceló. Llamar fuera del hilo principal. */
    fun peakOf(context: Context, src: Uri, startUs: Long, endUs: Long, isCancelled: () -> Boolean, onProgress: (Int) -> Unit): Int {
        var best = 0
        val ok = scan(context, src, startUs, endUs, isCancelled, onProgress) { _, _, p -> if (p > best) best = p }
        return if (ok) best else -1
    }

    /** Cuánto multiplicar el volumen para que el pico llegue a -1 dB (nunca baja el volumen; tope +18 dB). */
    fun gainFor(peak: Int): Float {
        if (peak <= 0) return 1f
        val g = (TARGET * 32767f) / peak.toFloat()
        return g.coerceIn(1f, MAX_GAIN)
    }
}

/** [CORTAR-3] Dibuja la onda con el tramo elegido resaltado (fuera del tramo se ve apagada). [CORTAR-4] Tocar o arrastrar mueve el Inicio o el Fin, el que esté más cerca. */
class CutWaveView(ctx: Context, private val barColor: Int, private val hiColor: Int) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var data: CutWave.Wave? = null
    private var maxPk = 0f

    /** Inicio y fin del tramo, de 0 a 1 sobre la duración total. */
    var startFrac = 0f
    var endFrac = 1f

    /** [CORTAR-4] Quien lo usa recibe (true = Inicio, false = Fin) y la posición tocada de 0 a 1. */
    var onMove: ((Boolean, Float) -> Unit)? = null
    private var dragStart = true

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (data == null || width <= 0) return false
        val f = (e.x / width.toFloat()).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragStart = Math.abs(f - startFrac) <= Math.abs(f - endFrac)
                onMove?.invoke(dragStart, f)
            }
            MotionEvent.ACTION_MOVE -> onMove?.invoke(dragStart, f)
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    fun setWave(w: CutWave.Wave?) {
        data = w
        var m = 0f
        if (w != null) for (p in w.peaks) if (p > m) m = p
        maxPk = m
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val wd = width.toFloat()
        val ht = height.toFloat()
        if (wd <= 0f || ht <= 0f) return
        val cy = ht / 2f
        val w = data
        if (w == null || maxPk <= 0f) {
            paint.color = barColor
            paint.alpha = 70
            c.drawRect(0f, cy - 1f, wd, cy + 1f, paint)
            return
        }
        val n = w.peaks.size
        val bw = wd / n
        for (i in 0 until n) {
            val mid = (i + 0.5f) / n
            val inside = mid >= startFrac && mid <= endFrac
            paint.color = if (inside) hiColor else barColor
            paint.alpha = if (inside) 255 else 80
            val h = (w.peaks[i] / maxPk * (ht - 4f)).coerceAtLeast(2f)
            c.drawRect(i * bw, cy - h / 2f, i * bw + bw * 0.75f, cy + h / 2f, paint)
        }
        paint.color = hiColor   // [CORTAR-4] rayas de Inicio y Fin
        paint.alpha = 255
        c.drawRect(startFrac * wd - 1.5f, 0f, startFrac * wd + 1.5f, ht, paint)
        c.drawRect(endFrac * wd - 1.5f, 0f, endFrac * wd + 1.5f, ht, paint)
    }
}
