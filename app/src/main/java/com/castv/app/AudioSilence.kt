package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * [AUD-3] Copia de un audio (o del audio de un video) SIN los silencios largos: las pausas que duran más que un límite se acortan a ese límite
 * (Suave 0.6 s, Normal 0.35 s, Fuerte 0.15 s); lo que suena no se toca. Recodifica a AAC con Media3 Transformer (solo audio) con un
 * procesador propio ([SilenceTrim]) y guarda «nombre (sin silencios).m4a» en Descargas; el original no se toca. Al terminar dice cuánto
 * silencio se quitó. Mismo candado (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto. No guarda ni escribe en el /log el nombre
 * del archivo (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object AudioSilence {
    private val LABELS = arrayOf(
        "Suave: las pausas largas quedan en 0.6 s",
        "Normal: las pausas largas quedan en 0.35 s",
        "Fuerte: las pausas largas quedan en 0.15 s (si hay ruido de fondo)")
    private val KEEP_MS = intArrayOf(600, 350, 150)
    private val PEAK = intArrayOf(300, 500, 800)   // volumen (de 32768) por debajo del cual se considera silencio

    /** Milisegundos de silencio quitados por el último trabajo; lo escribe [SilenceTrim] y lo lee el aviso final. */
    @Volatile internal var droppedMs = 0L

    @Volatile private var cancelFlag = false

    /** Pregunta cuánto recortar y lanza el trabajo. Cancelar no hace nada. */
    fun show(act: Activity, uri: Uri, name: String) {
        if (act.isFinishing || act.isDestroyed) return
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        HojaAlerta(act)
            .setTitle("Quitar silencios")
            .setItems(LABELS) { _, which -> start(act, uri, name, which) }
            .setNegativeButton("Cancelar", null)
            .show()
            .also { it.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Themes.accentNow(act)) }   // [PULIDO-DIALOGOS-1] botón con el color de acento
    }

    /** Dice cuánto silencio se quitó (o que casi no había). */
    private fun noteDropped(app: Context) {
        val ms = droppedMs
        val msg = if (ms < 500L) "No encontré silencios largos: quedó casi igual" else "Se quitaron " + CutAudio.fmt(ms) + " de silencio"
        CastvToast.makeText(app, msg, Toast.LENGTH_LONG).show()
    }

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Se canceló: no se quitaron silencios", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🔇", savedAs, uri)
                noteDropped(app)
            } else {
                LinkJobNotifier.done(app, "🔇 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🔇 No se pudo quitar los silencios", message, null)
            CastvToast.makeText(app, "No se pudo quitar los silencios: $message", Toast.LENGTH_LONG).show()
        }
    }

    /** Copia el temporal a Descargas (en un hilo) y avisa en el principal. */
    private fun saveTemp(app: Context, act: Activity, dlg: AlertDialog?, tmp: File, name: String) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            var msg = "No se pudo guardar en Descargas"
            try {
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (sin silencios).m4a", "audio/mp4")
                sink = s
                FileInputStream(tmp).use { input ->
                    val b = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        s.stream.write(b, 0, n)
                    }
                }
                s.stream.flush()
                savedAs = s.commit()
                uri = s.savedUri()
                ok = true
            } catch (e: Throwable) {
                msg = "No se pudo guardar en Descargas (¿falta espacio?)"
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { tmp.delete() } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post { finish(app, act, dlg, ok, false, msg, savedAs, uri) }
        }
    }

    private fun start(act: Activity, uri: Uri, name: String, level: Int) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🔇 Quitar silencios"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
            .setTitle("Quitar silencios")
            .setMessage("Preparando… No cierres esta pantalla.")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Themes.accentNow(act))   // [PULIDO-DIALOGOS-1]
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                cancelFlag = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val tmp = File(app.cacheDir, "castv_silencios.m4a")
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        try {
            droppedMs = 0L
            val audioEffects = ArrayList<AudioProcessor>()
            audioEffects.add(SilenceTrim(KEEP_MS[level.coerceIn(0, 2)], PEAK[level.coerceIn(0, 2)]))
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setRemoveVideo(true)
                .setEffects(Effects(audioEffects, ArrayList<Effect>()))
                .build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (cancelFlag || LinkJobNotifier.cancel) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        try { tmp.delete() } catch (e: Exception) { }
                        finish(app, act, dlg, false, true, "Cancelado", "", null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val text = "Quitando silencios… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
                    main.postDelayed(this, 500)
                }
            }
            transformer = Transformer.Builder(app)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        if (dlg == null) LinkJobNotifier.progress(app, title, "Guardando en Descargas…", -1)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage("Guardando en Descargas…")
                        saveTemp(app, act, dlg, tmp, name)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        try { tmp.delete() } catch (e: Exception) { }
                        finish(app, act, dlg, false, false, "formato no compatible o error del codificador (${exportException.errorCodeName})", "", null)
                    }
                })
                .build()
            transformer.start(edited, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }
}

/**
 * [AUD-3] Acorta los silencios largos (PCM de 16 bits). Sigue el volumen con una envolvente (sube al instante, baja en unos 30 ms) y, mientras
 * esa envolvente está por debajo de [peak], deja pasar solo los primeros [keepMs] ms de cada silencio. Si el audio viene en otro formato se deja
 * pasar sin tocar.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class SilenceTrim(private val keepMs: Int, private val peak: Int) : BaseAudioProcessor() {
    private var env = 0.0            // volumen actual (de 0 a 32768)
    private var decay = 0.999        // cuánto baja la envolvente por cuadro
    private var silentRun = 0L       // cuadros seguidos en silencio
    private var keepFrames = 0L
    private var rate = 44100
    private var droppedFrames = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET   // otro formato: pasa sin tocar
        rate = maxOf(8000, inputAudioFormat.sampleRate)
        keepFrames = keepMs.toLong() * rate / 1000L
        decay = Math.exp(-1.0 / (0.03 * rate))
        return inputAudioFormat
    }

    override fun onFlush() {
        env = 0.0
        silentRun = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val ch = maxOf(1, inputAudioFormat.channelCount)
        val frameBytes = 2 * ch
        val out = replaceOutputBuffer(remaining)   // nunca sale más de lo que entra
        var n = inputBuffer.position()
        val end = inputBuffer.limit()
        while (n + frameBytes <= end) {
            var pk = 0
            for (k in 0 until ch) {
                val v = Math.abs(inputBuffer.getShort(n + 2 * k).toInt())
                if (v > pk) pk = v
            }
            env = maxOf(pk.toDouble(), env * decay)
            var keep = true
            if (env < peak) {
                silentRun++
                if (silentRun > keepFrames) keep = false
            } else {
                silentRun = 0L
            }
            if (keep) {
                for (k in 0 until ch) out.putShort(inputBuffer.getShort(n + 2 * k))
            } else {
                droppedFrames++
            }
            n += frameBytes
        }
        inputBuffer.position(end)
        out.flip()
        AudioSilence.droppedMs = droppedFrames * 1000L / rate
    }
}
