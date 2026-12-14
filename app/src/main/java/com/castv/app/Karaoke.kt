package com.castv.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import kotlin.concurrent.thread

/**
 * [KARAOKE-19] Puntuación de karaoke sobre la letra sincronizada. Mide dos cosas: si cantas cuando toca cada línea y si el tono
 * se mantiene estable. No sabe si la melodía es la correcta (no hay pista de voz con la que comparar).
 * El micrófono se analiza en memoria: no se graba, no se guarda ni se envía nada.
 */
class KaraokeScore(private val lines: List<Lrc.Line>) {
    class Result(val score: Int, val sung: Int, val total: Int)

    private class Acc {
        var heard = 0
        var voiced = 0
        var pairs = 0
        var steady = 0
        var last = Float.NaN
    }

    private val accs = Array(lines.size) { Acc() }
    private var quietHeard = 0
    private var quietVoiced = 0

    /** Cuánto dura para cantar la línea [i]: hasta la siguiente, con un tope de 8 s. */
    private fun window(i: Int): Int {
        val next = if (i + 1 < lines.size) lines[i + 1].ms else lines[i].ms + 8000
        return (next - lines[i].ms).coerceIn(0, 8000)
    }

    /** Un instante escuchado: [posMs] de la canción y el tono en semitonos (NaN si no hay voz). */
    @Synchronized
    fun add(posMs: Int, pitch: Float) {
        val p = posMs - 200   // margen: se suele entrar un poco tarde
        var i = -1
        for (k in lines.indices) if (lines[k].ms <= p) i = k else break
        val voiced = !pitch.isNaN()
        if (i < 0 || lines[i].text.isEmpty() || p - lines[i].ms > window(i)) {
            quietHeard++
            if (voiced) quietVoiced++
            return
        }
        val a = accs[i]
        a.heard++
        if (voiced) {
            a.voiced++
            if (!a.last.isNaN()) {
                a.pairs++
                if (kotlin.math.abs(pitch - a.last) < 1f) a.steady++
            }
        }
        a.last = pitch
    }

    /** Nota de 0 a 100 con lo escuchado; null si todavía hay menos de 3 líneas. */
    @Synchronized
    fun result(frameMs: Int): Result? {
        var sum = 0.0
        var sung = 0
        var total = 0
        for (i in lines.indices) {
            val a = accs[i]
            if (lines[i].text.isEmpty() || a.heard == 0 || a.heard * frameMs < window(i) / 2) continue
            val timing = minOf(1.0, a.voiced.toDouble() / a.heard / 0.6)
            val steady = if (a.pairs >= 3) a.steady.toDouble() / a.pairs else 0.0
            sum += 100.0 * timing * (0.7 + 0.3 * steady)
            if (timing >= 0.5) sung++
            total++
        }
        if (total < 3) return null
        // cantar (o dejar ruido) donde no toca resta hasta 20 puntos
        val penalty = if (quietHeard * frameMs >= 3000) 20.0 * quietVoiced / quietHeard else 0.0
        return Result((sum / total - penalty).toInt().coerceIn(0, 100), sung, total)
    }
}

/** [KARAOKE-19] Una sesión: escucha el micrófono y anota en [score] según dónde va la canción ([tick]). */
class KaraokeSession(val songKey: String, lines: List<Lrc.Line>) {
    private val score = KaraokeScore(lines)
    @Volatile private var running = false
    @Volatile private var playing = false
    @Volatile private var anchorPos = 0
    @Volatile private var anchorAt = 0L

    fun result(): KaraokeScore.Result? = score.result(FRAME_MS)

    /** El reproductor avisa dónde va. Devuelve true si la canción volvió a empezar (se da la nota). */
    fun tick(posMs: Int, isPlaying: Boolean): Boolean {
        val restarted = anchorPos - posMs > 5000 && posMs < 3000
        anchorPos = posMs
        anchorAt = SystemClock.elapsedRealtime()
        playing = isPlaying
        return restarted
    }

    fun stop() { running = false }

    /** Abre el micrófono. False si el teléfono no lo deja. Llamar solo con el permiso concedido. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val rec = try {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 4))
        } catch (e: Exception) { DebugLog.err("KARAOKE micro", e); return false }
        try {
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
            rec.startRecording()
        } catch (e: Exception) { DebugLog.err("KARAOKE micro", e); rec.release(); return false }
        running = true
        thread {
            val buf = ShortArray(FRAME)
            try {
                while (running) {
                    var n = 0
                    while (n < FRAME && running) {
                        val r = rec.read(buf, n, FRAME - n)
                        if (r <= 0) { running = false; break }
                        n += r
                    }
                    if (n < FRAME) break
                    if (!playing) continue
                    val late = SystemClock.elapsedRealtime() - anchorAt
                    if (late > 1500) continue   // el reproductor dejó de avisar
                    score.add(anchorPos + late.toInt() - FRAME_MS / 2, pitchOf(buf))
                }
            } catch (e: Exception) {
                DebugLog.err("KARAOKE escucha", e)
            } finally {
                try { rec.stop() } catch (e: Exception) { }
                rec.release()
            }
        }
        return true
    }

    /** Tono en semitonos por autocorrelación (80 a 800 Hz); NaN si es silencio o ruido sin tono. */
    private fun pitchOf(x: ShortArray): Float {
        var energy = 0.0
        for (s in x) energy += s.toDouble() * s
        if (kotlin.math.sqrt(energy / x.size) < 500.0) return Float.NaN
        val minLag = RATE / 800
        val maxLag = RATE / 80
        val corr = DoubleArray(maxLag + 1)
        var best = 0.0
        for (lag in minLag..maxLag) {
            var xy = 0.0
            var xx = 0.0
            var yy = 0.0
            for (i in 0 until x.size - lag) {
                val a = x[i].toDouble()
                val b = x[i + lag].toDouble()
                xy += a * b
                xx += a * a
                yy += b * b
            }
            val c = if (xx > 0 && yy > 0) xy / kotlin.math.sqrt(xx * yy) else 0.0
            corr[lag] = c
            if (c > best) best = c
        }
        if (best < 0.6) return Float.NaN
        for (lag in minLag + 1 until maxLag) {
            if (corr[lag] >= best * 0.9 && corr[lag] >= corr[lag - 1] && corr[lag] >= corr[lag + 1]) {
                return (12.0 * kotlin.math.ln(RATE.toDouble() / lag) / kotlin.math.ln(2.0)).toFloat()
            }
        }
        return Float.NaN
    }

    private companion object {
        const val RATE = 16000
        const val FRAME = 1024
        const val FRAME_MS = 64
    }
}
