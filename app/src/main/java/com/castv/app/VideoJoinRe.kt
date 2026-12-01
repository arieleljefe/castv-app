package com.castv.app

import android.app.Activity
import android.content.Context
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
 * [UNIR-3] [UNIR-4] Une videos (y audios) que NO son iguales (otro giro, códec, tamaño o audio) RECODIFICÁNDOLOS con Media3 Transformer
 * (una secuencia de videos: H.264 + AAC). Se usa cuando la unión sin recodificar (VideoJoin, UNIR-1) avisa que no cuadran.
 * Todos se ajustan al tamaño del primero (el lado largo se limita a 1920) conservando la proporción, con bandas negras si hace falta.
 * [UNIR-5] El parámetro orient permite pedir la salida vertical u horizontal en lugar del formato del primero.
 * PIERDE algo de calidad y tarda. Trabaja en un archivo temporal de la caché y al terminar lo copia a Descargas como
 * «… (unido).mp4» (el Taller lo reconoce por el nombre); si falla o se cancela, no queda nada a medias. Mismo candado
 * (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto. Transformer debe usarse desde el hilo principal, por eso el
 * avance se vigila con un Handler y solo la copia final va en un hilo. No guarda ni escribe en el /log los nombres (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object VideoJoinRe {
    private const val MAX_LONG_SIDE = 1920   // [UNIR-4] con video = false une audios de cualquier formato a «… (unido).m4a» (AAC)

    const val ORIENT_FIRST = 0       // [UNIR-5] formato de salida: como el primero (con su proporción)
    const val ORIENT_PORTRAIT = 1    // [UNIR-5] vertical: lado corto de ancho, lado largo de alto
    const val ORIENT_LANDSCAPE = 2   // [UNIR-5] horizontal: lado largo de ancho, lado corto de alto

    @Volatile private var cancelFlag = false

    private fun even(v: Int): Int = maxOf(2, v - (v % 2))

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            Toast.makeText(app, "Unión cancelada", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🔗", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "🔗 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🔗 No se pudo unir", message, null)
            Toast.makeText(app, "No se pudo unir: $message", Toast.LENGTH_LONG).show()
        }
    }

    /** Copia el temporal a Descargas (en un hilo) y avisa en el principal. */
    private fun saveTemp(app: Context, act: Activity, dlg: AlertDialog?, tmp: File, name: String, video: Boolean) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            var msg = "No se pudo guardar en Descargas"
            try {
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + (if (video) " (unido).mp4" else " (unido).m4a"), if (video) "video/mp4" else "audio/mp4")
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

    /** Une [uris] (en ese orden) recodificando. Llamar desde el hilo principal. [names].first() da el nombre del resultado. */
    @Suppress("DEPRECATION")
    fun start(act: Activity, uris: List<Uri>, names: List<String>, video: Boolean = true, orient: Int = ORIENT_FIRST) {
        if (act.isFinishing || act.isDestroyed) return
        if (uris.size < 2) return
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🔗 Unir"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else AlertDialog.Builder(act)
            .setTitle(title)
            .setMessage("Preparando… No cierres esta pantalla.")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                cancelFlag = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            Toast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val tmp = File(app.cacheDir, "castv_unir.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        try {
            // Tamaño de salida: el del primer video (ya con su giro), con el lado largo limitado
            val first = if (video) VideoReduce.meta(app, uris[0]) else null
            if (video && first == null) {
                finish(app, act, dlg, false, false, "no pude leer el primer video", "", null)
                return
            }
            var ow = first?.w ?: 0
            var oh = first?.h ?: 0
            val longSide = maxOf(ow, oh)
            if (video && longSide > MAX_LONG_SIDE) {
                val k = MAX_LONG_SIDE.toDouble() / longSide
                ow = (ow * k).toInt()
                oh = (oh * k).toInt()
            }
            if (video && orient != ORIENT_FIRST) {   // [UNIR-5] vertical u horizontal a elegir; lo que no encaje lleva bandas negras
                val lo = minOf(ow, oh)
                val hi = maxOf(ow, oh)
                if (orient == ORIENT_PORTRAIT) { ow = lo; oh = hi } else { ow = hi; oh = lo }
            }
            ow = even(ow)
            oh = even(oh)
            // Calidad parecida a la media de los originales (entre 1 y 12 Mbps)
            var sumBytes = 0L
            var sumMs = 0L
            for (u in uris) {
                val m = VideoReduce.meta(app, u) ?: continue
                sumBytes += m.sizeBytes
                sumMs += m.durMs
            }
            val srcBps = if (sumMs > 0L) sumBytes * 8L * 1000L / sumMs else 4_000_000L
            val vBps = (srcBps * 9L / 10L).coerceIn(1_000_000L, 12_000_000L)

            val items = ArrayList<EditedMediaItem>()
            for (u in uris) {
                if (video) {
                    val videoEffects = ArrayList<Effect>()
                    videoEffects.add(Presentation.createForWidthAndHeight(ow, oh, Presentation.LAYOUT_SCALE_TO_FIT))
                    items.add(EditedMediaItem.Builder(MediaItem.fromUri(u))
                        .setEffects(Effects(ArrayList<AudioProcessor>(), videoEffects))
                        .build())
                } else {   // [UNIR-4] audios: sin video, todo a AAC
                    items.add(EditedMediaItem.Builder(MediaItem.fromUri(u)).setRemoveVideo(true).build())
                }
            }
            val composition = Composition.Builder(EditedMediaItemSequence(items)).build()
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
                        val text = "Uniendo (recodificando)… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
                    main.postDelayed(this, 500)
                }
            }
            val firstName = names.firstOrNull() ?: "unido"
            transformer = Transformer.Builder(app)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoder)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        if (dlg == null) LinkJobNotifier.progress(app, title, "Guardando en Descargas…", -1)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage("Guardando en Descargas…")
                        saveTemp(app, act, dlg, tmp, firstName, video)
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
            transformer.start(composition, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }
}
