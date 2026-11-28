package com.castv.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.pow

/**
 * [VOLUMEN-2] Mide cuán fuerte suena una pista (nivel medio, RMS, en dBFS) para igualarla con las demás.
 * Solo lee ~20 s del archivo, desde el primer tercio, y no lo cambia. Debe llamarse fuera del hilo principal.
 */
object LoudMeter {
    /** Nivel al que se quiere dejar cada pista (dBFS, RMS). Casi toda la música sale más fuerte que esto: se atenúa. */
    const val TARGET_DB = -16f

    private const val SAMPLE_US = 20_000_000L
    private const val MAX_MS = 6000L

    /** Cuánto cambiar una pista: [vol] (0–1, para bajarla) o [boostMb] (milibelios, para subirla; máx. +6 dB). */
    class Comp(val vol: Float, val boostMb: Int)

    fun compensation(db: Float): Comp {
        val d = (TARGET_DB - db).coerceIn(-18f, 6f)
        return if (d < 0f) Comp(10.0.pow((d / 20f).toDouble()).toFloat(), 0) else Comp(1f, (d * 100f).toInt())
    }

    /** Nivel medio de la pista en dBFS (p. ej. -12.5), o null si no se pudo medir. */
    fun measureDb(ctx: Context, uriString: String): Float? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, Uri.parse(uriString), null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return null
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return null
            ex.selectTrack(track)
            val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durUs > SAMPLE_US * 2) ex.seekTo(durUs / 3, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val t0 = ex.sampleTime
            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(fmt, null, null, 0)
            c.start()
            val info = MediaCodec.BufferInfo()
            var enc = 2   // 2 = PCM de 16 bits (lo normal), 4 = PCM decimal
            var sum = 0.0
            var n = 0L
            var inDone = false
            var outDone = false
            val deadline = System.currentTimeMillis() + MAX_MS
            while (!outDone && System.currentTimeMillis() < deadline) {
                if (!inDone) {
                    val ii = c.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val buf = c.getInputBuffer(ii)
                        val sz = if (buf != null) ex.readSampleData(buf, 0) else -1
                        val st = ex.sampleTime
                        if (sz < 0 || st < 0 || (t0 >= 0 && st - t0 > SAMPLE_US)) {
                            c.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            c.queueInputBuffer(ii, 0, sz, st, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = c.dequeueOutputBuffer(info, 10_000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = c.outputFormat
                    enc = if (of.containsKey("pcm-encoding")) of.getInteger("pcm-encoding") else 2
                } else if (oi >= 0) {
                    val ob = c.getOutputBuffer(oi)
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        if (enc == 4) {
                            val fb = ob.asFloatBuffer()
                            while (fb.hasRemaining()) { val x = fb.get().toDouble(); sum += x * x; n++ }
                        } else if (enc == 2) {
                            val sb = ob.asShortBuffer()
                            while (sb.hasRemaining()) { val x = sb.get() / 32768.0; sum += x * x; n++ }
                        } else return null
                    }
                    c.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                }
            }
            if (n < 44_100L || sum <= 0.0) return null
            val db = (10.0 * log10(sum / n)).toFloat()
            return if (db.isNaN() || db < -80f || db > 0f) null else db
        } catch (e: Exception) {
            return null
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
        }
    }
}
