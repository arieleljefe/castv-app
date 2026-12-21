package com.castv.app

import android.app.Activity
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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
 * [SEMAFORO-3] «Convertir y enviar»: crea en la caché una copia H.264 + AAC (1080p o 720p como mucho) de un video del teléfono
 * que la TV quizá no pueda, para mandarla en su lugar. El original no se toca. Usa el mismo candado y avisos que «Reducir
 * peso». Queda una sola copia: se borra al hacer la siguiente o pasado un día. Transformer se usa desde el hilo principal.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object TvConvert {
    private const val PREFIX = "castv_tv_"
    private const val AUDIO_BPS = 128_000L
    private const val MARGEN_LIBRE = 200_000_000L

    @Volatile private var cancelFlag = false

    fun file(ctx: Context, n: Int): File = File(ctx.cacheDir, "$PREFIX$n.mp4")

    /** Borra copias de más de un día (o todas menos [dejar]). */
    fun limpiar(ctx: Context, dejar: File? = null) {
        try {
            val limite = System.currentTimeMillis() - 24 * 3600_000L
            ctx.cacheDir.listFiles()?.forEach {
                if (it.name.startsWith(PREFIX) && it != dejar && (dejar != null || it.lastModified() < limite)) it.delete()
            }
        } catch (e: Exception) { DebugLog.err("CONVERTIR limpiar", e) }
    }

    /** Alto de salida (0 = no cambiar), bits por segundo de video y peso estimado. */
    private class Plan(val alto: Int, val bps: Long, val bytes: Long, val ow: Int = 0, val oh: Int = 0)

    /** [corto] y [largo] son los lados máximos (1080x1920 o 720x1280); sirve igual para videos verticales. */
    private fun plan(ancho: Int, altura: Int, durMs: Long, corto: Int, largo: Int): Plan {
        val escala = minOf(1.0, corto.toDouble() / minOf(ancho, altura), largo.toDouble() / maxOf(ancho, altura))
        val w = ancho * escala
        val h = altura * escala
        var alto = if (escala < 1.0) h.toInt() else 0
        if (alto % 2 != 0) alto -= 1
        val bps = maxOf(1_200_000L, (6_000_000.0 * minOf(1.0, w * h / (1920.0 * 1080.0))).toLong())
        return Plan(alto, bps, (bps + AUDIO_BPS) * durMs / 8000L, (w.toInt() / 2) * 2, (h.toInt() / 2) * 2)
    }

    private fun peso(bytes: Long): String =
        if (bytes >= 1_000_000_000L) String.format(java.util.Locale.forLanguageTag("es"), "%.1f GB", bytes / 1e9)
        else "" + maxOf(1L, bytes / 1_000_000L) + " MB"

    /** Pregunta la calidad, convierte y llama [listo] (hilo principal) con el número de la copia. */
    fun show(act: Activity, uri: Uri, name: String, listo: (Int) -> Unit) = showWith(act, uri, name, null, listo)

    /** [TV-SUBS-2] Igual que [show], pero la copia lleva los subtítulos [cues] pegados a la imagen. */
    fun showBurn(act: Activity, uri: Uri, name: String, cues: List<TvSubs.Cue>, listo: (Int) -> Unit) = showWith(act, uri, name, cues, listo)

    private fun showWith(act: Activity, uri: Uri, name: String, burn: List<TvSubs.Cue>?, listo: (Int) -> Unit) {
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
        ask(act, uri, name, m.w.toInt(), m.h.toInt(), m.durMs.toLong(), listo, burn)
    }

    /** [COMPAT-1] Lo mismo para un video de internet servido por /relay: el tamaño se lee fuera del hilo principal. */
    fun showLink(act: Activity, uri: Uri, name: String, listo: (Int) -> Unit) = showLinkWith(act, uri, name, null, listo)

    /** [TV-SUBS-3] Igual que [showLink], pero la copia lleva los subtítulos [cues] pegados a la imagen. */
    fun showLinkBurn(act: Activity, uri: Uri, name: String, cues: List<TvSubs.Cue>, listo: (Int) -> Unit) = showLinkWith(act, uri, name, cues, listo)

    private fun showLinkWith(act: Activity, uri: Uri, name: String, burn: List<TvSubs.Cue>?, listo: (Int) -> Unit) {
        val app = act.applicationContext
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        CastvToast.makeText(app, "Leyendo el video…", Toast.LENGTH_SHORT).show()
        thread {
            var w = 0
            var h = 0
            var ms = 0L
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(uri.toString(), HashMap<String, String>())
                w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            } catch (e: Exception) {
                DebugLog.err("RESCATE leer video", e)
            } finally {
                try { r.release() } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post {
                if (act.isFinishing || act.isDestroyed) return@post
                if (w <= 0 || h <= 0 || ms <= 0L) CastvToast.makeText(app, "No pude leer este video: no se puede convertir", Toast.LENGTH_LONG).show()
                else ask(act, uri, name, w, h, ms, listo, burn)
            }
        }
    }

    /** [MKV-1] Video de internet con H.264 en un contenedor que la TV no abre (MKV, WebM): pasa a MP4 sin recodificar
     *  la imagen (el audio solo se convierte si no es AAC). */
    fun remux(act: Activity, uri: Uri, name: String, listo: (Int) -> Unit) {
        start(act, uri, name, Plan(0, 0L, 0L), false, listo, true)
    }

    private fun ask(act: Activity, uri: Uri, name: String, w: Int, h: Int, durMs: Long, listo: (Int) -> Unit, burn: List<TvSubs.Cue>? = null) {
        val app = act.applicationContext
        val alta = plan(w, h, durMs, 1080, 1920)
        val media = plan(w, h, durMs, 720, 1280)
        val opciones = if (media.bps < alta.bps) listOf("1080p" to alta, "720p" to media) else listOf("Misma resolución" to alta)
        val dens = act.resources.displayMetrics.density
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * dens).toInt(), (8 * dens).toInt(), (20 * dens).toInt(), 0)
        val grupo = RadioGroup(act)
        opciones.forEachIndexed { i, o ->
            val r = RadioButton(act)
            r.id = 100 + i
            r.text = o.first + " · unos " + peso(o.second.bytes)
            grupo.addView(r)
        }
        grupo.check(100)
        box.addView(grupo)
        val guardar = CheckBox(act)
        guardar.text = "Guardar también la copia en Descargas"
        box.addView(guardar)
        HojaAlerta(act)
            .setTitle(if (burn != null) "Quemar subtítulos y enviar" else "Convertir y enviar")
            .setView(box)
            .setPositiveButton("Convertir") { _, _ ->
                val p = opciones[(grupo.checkedRadioButtonId - 100).coerceIn(0, opciones.size - 1)].second
                val hace = p.bytes * (if (guardar.isChecked) 2 else 1) + MARGEN_LIBRE
                if (app.cacheDir.usableSpace < hace) {
                    HojaAlerta(act).setTitle("No hay espacio suficiente")
                        .setMessage("Hacen falta unos " + peso(hace) + " libres. Prueba 720p, sin guardar la copia, o libera espacio.")
                        .setPositiveButton("Entendido", null).show()
                } else start(act, uri, name, p, guardar.isChecked, listo, false, burn)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun start(act: Activity, uri: Uri, name: String, p: Plan, guardar: Boolean, listo: (Int) -> Unit, soloContenedor: Boolean = false, burn: List<TvSubs.Cue>? = null) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = if (soloContenedor) "📺 Preparando para la TV" else if (burn != null) "📺 Quemando subtítulos" else "📺 Convirtiendo para la TV"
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
            CastvToast.makeText(app, "Convirtiendo: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val n = (System.currentTimeMillis() / 1000L % 1_000_000L).toInt()
        val out = file(app, n)
        val main = Handler(Looper.getMainLooper())

        // Siempre en el hilo principal. error == null y ok == false significa que se canceló
        fun fin(ok: Boolean, error: String?) {
            Mp3Converter.running.set(false)
            if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
            else LinkJobNotifier.clear(app)
            if (ok) {
                limpiar(app, out)
                if (act.isDestroyed) LinkJobNotifier.done(app, "📺 Copia lista", "Vuelve a elegir el video en CASTV", null)
                else listo(n)
            } else {
                try { out.delete() } catch (e: Exception) { }
                CastvToast.makeText(app, if (error == null) "Conversión cancelada" else "No se pudo convertir: $error", Toast.LENGTH_LONG).show()
                if (error != null && dlg == null) LinkJobNotifier.done(app, "📺 No se pudo convertir", error, null)
            }
        }

        try {
            val videoEffects = ArrayList<Effect>()
            if (p.alto > 0) videoEffects.add(Presentation.createForHeight(p.alto))
            if (burn != null && p.ow > 0 && p.oh > 0) videoEffects.add(SubBurn.effect(burn, p.ow, p.oh))   // [TV-SUBS-2]
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setEffects(Effects(ArrayList<AudioProcessor>(), videoEffects))
                .build()
            // pedir un bitrate obliga a recodificar aunque el original ya sea H.264 (10 bits, nivel alto)
            // [MKV-1] sin pedir bitrate ni efectos, Transformer copia el H.264 tal cual
            val builder = DefaultEncoderFactory.Builder(app)
            if (!soloContenedor) builder.setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(p.bps.toInt()).build())
            val encoder = builder.setEnableFallback(true).build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (cancelFlag || LinkJobNotifier.cancel) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        fin(false, null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val text = "Convirtiendo… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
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
                        if (!guardar) { fin(true, null); return }
                        thread {
                            val guardado = copiarADescargas(app, out, name)
                            main.post {
                                if (!guardado) CastvToast.makeText(app, "No se pudo guardar en Descargas; se envía igual", Toast.LENGTH_LONG).show()
                                fin(true, null)
                            }
                        }
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        fin(false, "este teléfono no pudo con el formato (${exportException.errorCodeName})")
                    }
                })
                .build()
            transformer.start(edited, out.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            fin(false, "Error: " + e.javaClass.simpleName)
        }
    }

    private fun copiarADescargas(app: Context, tmp: File, name: String): Boolean {
        var sink: Mp3Converter.Sink? = null
        return try {
            val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (para TV).mp4", "video/mp4")
            sink = s
            FileInputStream(tmp).use { it.copyTo(s.stream, 256 * 1024) }
            s.stream.flush()
            s.commit()
            true
        } catch (e: Throwable) {
            try { sink?.abort() } catch (x: Exception) { }
            false
        }
    }
}
