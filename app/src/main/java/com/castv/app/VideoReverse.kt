package com.castv.app

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * [VID-11] «Al revés»: reproduce un tramo del video hacia atrás. Media3 1.3.1 no tiene un efecto para ir hacia atrás, así que se hace en
 * dos pasos: (1) se sacan los cuadros del tramo (uno cada 100 ms, o sea 10 por segundo, lado largo máximo 1280) a JPG en la caché con
 * MediaMetadataRetriever (como VID-8); (2) se arma un video con esos cuadros en orden inverso, igual que «Unir fotos» (UNIR-6a: un
 * EditedMediaItem de imagen por cuadro, Presentation y Transformer H.264). Límites: tramo de 10 s como máximo, sin sonido y a 10 cuadros
 * por segundo. Guarda «nombre (al revés).mp4» en Descargas. Mismo candado (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto.
 * No guarda ni escribe en el /log el nombre del archivo (R9). Los JPG de la caché se borran al terminar.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object VideoReverse {
    private const val FRAME_MS = 100L
    private const val MAX_MS = 10_000L
    private const val MAX_SIDE = 1280
    private const val DIR = "castv_reves"

    @Volatile private var cancelFlag = false

    private fun even(v: Int): Int = maxOf(2, v - (v % 2))

    /** Pregunta y arranca. [fromMs] y [toMs] acotan el tramo (toMs 0 = hasta el final). */
    fun show(act: Activity, uri: Uri, name: String, fromMs: Long, toMs: Long) {
        if (act.isFinishing || act.isDestroyed) return
        val app = act.applicationContext
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val m = VideoReduce.meta(app, uri)
        if (m == null) {
            CastvToast.makeText(app, "No pude leer este video", Toast.LENGTH_SHORT).show()
            return
        }
        val from = fromMs.coerceIn(0L, maxOf(0L, m.durMs - 500L))
        val to = if (toMs <= 0L || toMs > m.durMs) m.durMs else toMs
        val span = minOf(to - from, MAX_MS)
        if (span < 500L) {
            CastvToast.makeText(app, "El tramo es muy corto", Toast.LENGTH_SHORT).show()
            return
        }
        val tooLong = (to - from) > MAX_MS
        val msg = "Reproduce el tramo hacia atrás: " + CutAudio.fmt(span) +
            (if (tooLong) " (solo los primeros 10 s del tramo)" else "") +
            ". Sale sin sonido, a 10 cuadros por segundo, como «(al revés).mp4»; el original no se toca."
        val dlg = HojaAlerta(act)
            .setTitle("Al revés")
            .setMessage(msg)
            .setPositiveButton("Hacer") { _, _ -> start(act, uri, name, m, from, span) }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        val accent = Themes.accentNow(act)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
    }

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        try { File(app.cacheDir, DIR).deleteRecursively() } catch (e: Exception) { }
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Al revés cancelado", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "⏪", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "⏪ Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "⏪ No se pudo hacer al revés", message, null)
            CastvToast.makeText(app, "No se pudo hacer al revés: $message", Toast.LENGTH_LONG).show()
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
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (al revés).mp4", "video/mp4")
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

    private fun start(act: Activity, uri: Uri, name: String, m: VideoReduce.Meta, fromMs: Long, spanMs: Long) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "⏪ Al revés"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
            .setTitle("Al revés")
            .setMessage("Preparando… No cierres esta pantalla.")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Themes.accentNow(act))
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                cancelFlag = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val main = Handler(Looper.getMainLooper())
        fun say(text: String, pct: Int) {
            main.post {
                if (dlg == null) LinkJobNotifier.progress(app, title, text, pct)
                else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
            }
        }
        thread {   // paso 1: los cuadros del tramo, uno cada 100 ms, a JPG en la caché
            val dir = File(app.cacheDir, DIR)
            try { dir.deleteRecursively() } catch (e: Exception) { }
            dir.mkdirs()
            val total = (spanMs / FRAME_MS).toInt().coerceAtLeast(1)
            val files = ArrayList<File>()
            var ow = 0
            var oh = 0
            var err = ""
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(app, uri)
                for (i in 0 until total) {
                    if (cancelFlag || LinkJobNotifier.cancel) break
                    val raw = mr.getFrameAtTime((fromMs + i * FRAME_MS) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (raw == null) {
                        if (files.isEmpty()) { err = "no pude leer los cuadros"; break }
                        files.add(files[files.size - 1])   // si un cuadro no sale, se repite el anterior
                        continue
                    }
                    var bmp: Bitmap = raw
                    val side = maxOf(bmp.width, bmp.height)
                    if (side > MAX_SIDE) {
                        val k = MAX_SIDE.toFloat() / side
                        val sc = Bitmap.createScaledBitmap(bmp, maxOf(2, (bmp.width * k).toInt()), maxOf(2, (bmp.height * k).toInt()), true)
                        if (sc !== bmp) { bmp.recycle(); bmp = sc }
                    }
                    if (ow == 0) { ow = even(bmp.width); oh = even(bmp.height) }
                    val f = File(dir, "f_$i.jpg")
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                    bmp.recycle()
                    files.add(f)
                    say("Sacando cuadros… " + (i + 1) + " de " + total, (i + 1) * 100 / total)
                }
            } catch (e: Throwable) {
                err = "Error: " + e.javaClass.simpleName
            } finally {
                try { mr.release() } catch (e: Exception) { }
            }
            val cancelled = cancelFlag || LinkJobNotifier.cancel
            val msg = err
            val w = ow
            val h = oh
            main.post {
                if (cancelled) {
                    finish(app, act, dlg, false, true, "", "", null)
                } else if (msg.isNotEmpty() || files.size < 2 || w <= 0 || h <= 0) {
                    finish(app, act, dlg, false, false, if (msg.isEmpty()) "no pude sacar los cuadros" else msg, "", null)
                } else {
                    build(app, act, dlg, name, m, files, w, h)
                }
            }
        }
    }

    /** Paso 2: un video con los cuadros en orden inverso (cada uno dura 100 ms). */
    private fun build(app: Context, act: Activity, dlg: AlertDialog?, name: String, m: VideoReduce.Meta, files: List<File>, ow: Int, oh: Int) {
        val title = "⏪ Al revés"
        val main = Handler(Looper.getMainLooper())
        val tmp = File(app.cacheDir, "castv_reves.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        try {
            val items = ArrayList<EditedMediaItem>()
            for (i in files.indices.reversed()) {
                val effects = ArrayList<Effect>()
                effects.add(Presentation.createForWidthAndHeight(ow, oh, Presentation.LAYOUT_SCALE_TO_FIT))
                val frame = MediaItem.Builder().setUri(Uri.fromFile(files[i])).setMimeType("image/jpeg").build()
                items.add(EditedMediaItem.Builder(frame)
                    .setDurationUs(FRAME_MS * 1000L)
                    .setFrameRate(30)
                    .setEffects(Effects(ArrayList<AudioProcessor>(), effects))
                    .build())
            }
            val composition = Composition.Builder(EditedMediaItemSequence(items)).build()
            // Calidad parecida a la original (entre 1 y 12 Mbps)
            val srcBps = m.sizeBytes * 8L * 1000L / maxOf(1L, m.durMs)
            val vBps = (srcBps * 9L / 10L).coerceIn(1_000_000L, 12_000_000L)
            val encoder = DefaultEncoderFactory.Builder(app)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(vBps.toInt()).build())
                .setEnableFallback(true)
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
                        val text = "Armando el video al revés… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
                    main.postDelayed(this, 500)
                }
            }
            transformer = Transformer.Builder(app)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(encoder)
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
                        finish(app, act, dlg, false, false, "error del codificador (${exportException.errorCodeName})", "", null)
                    }
                })
                .build()
            transformer.start(composition, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }
}
