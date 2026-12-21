package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * [REC-2] Pasa una grabación .ts de un canal en vivo a «nombre (convertido).mp4» en Descargas con Media3 Transformer
 * (mismo método y mismos avisos que VideoReduce). Si el video ya es H.264 y el audio AAC (lo normal en canales HLS)
 * Transformer solo cambia de contenedor, sin recodificar ni perder calidad y muy rápido; si no, recodifica a H.264 + AAC.
 * Trabaja en un archivo temporal de la caché; si falla o se cancela no queda nada a medias. El .ts original se conserva
 * salvo que se marque «Borrar la grabación al terminar». No guarda ni anota el nombre del archivo en el /log (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object RecConvert {
    @Volatile private var cancelFlag = false

    private fun sizeOf(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    } catch (e: Exception) { -1L }

    private fun fmtMb(bytes: Long): String = String.format(java.util.Locale.forLanguageTag("es"), "%.0f MB", bytes / 1_000_000.0)

    /** Nombre de salida: «Canal 2026-12-01 21h13 (convertido).mp4» (el Taller lo reconoce por « (convertido)»). */
    fun outName(name: String): String {
        val m = Regex("^(.*) \\(grabación (.*)\\)\\.ts$").find(name)
        val base = if (m != null) Mp3Converter.cleanTitle(m.groupValues[1]) + " " + m.groupValues[2].replace('.', 'h')
                   else Mp3Converter.cleanTitle(name)
        return "$base (convertido).mp4"
    }

    /** Recuadro de confirmación; al aceptar convierte la grabación [uri]. */
    fun show(act: Activity, uri: Uri, name: String) {
        if (act.isFinishing || act.isDestroyed) return
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val size = sizeOf(app, uri)
        if (size <= 0L) { CastvToast.makeText(app, "No pude leer esta grabación", Toast.LENGTH_SHORT).show(); return }
        val need = size * 2 + 100_000_000L
        if (app.cacheDir.usableSpace < need) {
            CastvToast.makeText(app, "Falta espacio: se necesitan unos ${fmtMb(need)} libres para convertir", Toast.LENGTH_LONG).show()
            return
        }
        val dens = act.resources.displayMetrics.density
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * dens).toInt(), (8 * dens).toInt(), (20 * dens).toInt(), (4 * dens).toInt())
        val info = TextView(act)
        info.textSize = Tipo.SECUNDARIO
        info.text = "Peso de la grabación: " + fmtMb(size) + "\nSe guarda como MP4 en Descargas, para abrirla en cualquier app o editarla en el Taller. " +
            "Si el canal usa H.264 y AAC (lo normal) es rápido y sin perder calidad; si no, se recodifica y tarda más."
        box.addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val del = CheckBox(act)
        del.text = "Borrar la grabación (.ts) al terminar"
        box.addView(del, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = (8 * dens).toInt() })
        HojaAlerta(act)
            .setTitle("Convertir a MP4")
            .setView(box)
            .setPositiveButton("Convertir") { _, _ -> start(act, uri, name, del.isChecked) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Conversión cancelada", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🔄", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "🔄 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🔄 No se pudo convertir", message, null)
            CastvToast.makeText(app, "No se pudo convertir: $message", Toast.LENGTH_LONG).show()
        }
    }

    /** Copia el temporal a Descargas (en un hilo) y avisa en el principal. */
    private fun saveTemp(app: Context, act: Activity, dlg: AlertDialog?, tmp: File, out: String, source: Uri, deleteSource: Boolean) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            var msg = "No se pudo guardar en Descargas"
            try {
                val s = Mp3Converter.openSink(app, out, "video/mp4")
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
            if (ok && deleteSource) {
                try { app.contentResolver.delete(source, null, null) } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post { finish(app, act, dlg, ok, false, msg, savedAs, uri) }
        }
    }

    private fun start(act: Activity, uri: Uri, name: String, deleteSource: Boolean) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🔄 Convertir a MP4"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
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
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val tmp = File(app.cacheDir, "castv_grabacion.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        try {
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri)).build()
            val encoder = DefaultEncoderFactory.Builder(app).setEnableFallback(true).build()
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
                    val known = st == Transformer.PROGRESS_STATE_AVAILABLE
                    val text = if (known) "Convirtiendo… ${holder.progress} %" else "Convirtiendo…"
                    if (dlg == null) LinkJobNotifier.progress(app, title, text, if (known) holder.progress else -1)
                    else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    main.postDelayed(this, 500)
                }
            }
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
                        saveTemp(app, act, dlg, tmp, outName(name), uri, deleteSource)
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
