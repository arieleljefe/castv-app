package com.castv.app

import android.app.Activity
import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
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
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * [CONV-1] Convertidor del Taller: uno o varios audios o videos del teléfono → MP3 (128 a 320 kbps, con LAME como siempre),
 * M4A/AAC (Media3 Transformer, mismo método que «Reducir peso») o WAV (PCM sin pérdida). Se hacen en cola, uno tras otro,
 * con avance «2 de 5», cancelar y aviso final; cada resultado queda en Descargas con « (convertido)» en el nombre y el
 * Taller lo reconoce. El original no se toca. No guarda ni escribe en el /log nombres ni enlaces (R9).
 * [CONV-3] Solo en MP3 y WAV: «Mono» mezcla izquierdo y derecho, y «Volumen parejo» hace una pasada previa que mide el pico y sube o baja todo el audio hasta el 95 % del máximo (tope +18 dB), sin distorsionar.
 * Usa el mismo candado que el resto (Mp3Converter.running) para no mezclarse con otras conversiones o descargas.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object AudioConvert {
    const val FMT_MP3 = 0
    const val FMT_M4A = 1
    const val FMT_WAV = 2
    const val FMT_MP4 = 3   // [CONV-2] video → MP4 (H.264 + AAC), tamaño y calidad a elegir
    const val MAX_FILES = 30
    const val SUFFIX = " (convertido)"
    private const val TITLE = "🔄 Convertir"
    private const val PEAK_FAIL = -1
    private const val PEAK_CANCEL = -2

    private val kbpsList = intArrayOf(128, 192, 256, 320)
    private val resList = intArrayOf(0, 1080, 720, 480, 360)   // [CONV-2] 0 = tamaño original
    val running = AtomicBoolean(false)
    @Volatile private var cancelFlag = false
    private val main = Handler(Looper.getMainLooper())

    private class Q(
        val act: Activity,
        val app: Context,
        val items: List<Pair<Uri, String>>,
        val fmt: Int,
        val kbps: Int,
        val resH: Int,
        val qual: Int,
        val mono: Boolean,
        val level: Boolean,
        val dlg: AlertDialog?
    ) {
        var idx = 0
        var okN = 0
        var failN = 0
        var lastName = ""
        var lastUri: Uri? = null
        var lastMsg = ""
    }

    private fun busy(): Boolean = running.get() || Mp3Converter.running.get() || LinkDownload.running.get()

    private fun isCancelled(): Boolean = cancelFlag || LinkJobNotifier.cancel

    // ------------------------------------------------------------ Pantalla

    /** Recuadro para elegir el formato; al aceptar, convierte [items] (enlace y nombre) en cola. [onStart] se llama justo antes de empezar. */
    fun show(act: Activity, items: List<Pair<Uri, String>>, hasVideo: Boolean = false, onStart: () -> Unit = {},
             onShown: () -> Unit = {}, onCancel: () -> Unit = {}) {   // [PULIDO-TALLER-1] onShown: ya se ve el recuadro; onCancel: se cerró sin convertir
        if (act.isFinishing || act.isDestroyed || items.isEmpty()) return
        if (busy()) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))

        val head = TextView(act)
        head.text = (if (items.size == 1) "1 archivo" else items.size.toString() + " archivos") + ". Elige el formato de salida; el original no se toca."
        head.textSize = Tipo.SECUNDARIO
        box.addView(head, LinearLayout.LayoutParams(match, wrap))

        val group = RadioGroup(act)
        val muted = androidx.core.content.ContextCompat.getColor(act, R.color.vlc_muted)   // [PULIDO-TALLER-4]
        val labels: Array<CharSequence> = if (hasVideo) arrayOf(   // [PULIDO-TALLER-4] iconos vectoriales en vez de emojis
            CastvIcons.item(act, R.drawable.ic_vp_mp3, "MP3"), CastvIcons.item(act, R.drawable.ic_nav_audio, "M4A (AAC)"),
            CastvIcons.item(act, R.drawable.ic_mas_eq, "WAV (sin pérdida)"), CastvIcons.item(act, R.drawable.ic_tl_video, "MP4 (video)"))
            else arrayOf(CastvIcons.item(act, R.drawable.ic_vp_mp3, "MP3"), CastvIcons.item(act, R.drawable.ic_nav_audio, "M4A (AAC)"),
            CastvIcons.item(act, R.drawable.ic_mas_eq, "WAV (sin pérdida)"))
        for ((i, l) in labels.withIndex()) {
            val rb = RadioButton(act)
            rb.id = 100 + i
            rb.text = l
            rb.textSize = Tipo.FILA
            group.addView(rb)
        }
        group.check(100)
        box.addView(group, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })

        val kbpsRow = LinearLayout(act)
        kbpsRow.orientation = LinearLayout.HORIZONTAL
        kbpsRow.gravity = android.view.Gravity.CENTER_VERTICAL
        val kl = TextView(act)
        kl.text = "Calidad"   // [PULIDO-TALLER-4]
        kl.textSize = Tipo.FILA
        val sp = Spinner(act)
        sp.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item,
            arrayOf("128 kbps", "192 kbps · ideal", "256 kbps", "320 kbps"))   // [PULIDO-TALLER-4] sin texto cortado
        sp.setSelection(1)
        kbpsRow.addView(kl, LinearLayout.LayoutParams(wrap, wrap))
        kbpsRow.addView(sp, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(12) })
        box.addView(kbpsRow, LinearLayout.LayoutParams(match, wrap))

        // [CONV-2] tamaño y calidad del MP4 (solo se ven con esa opción)
        val videoBox = LinearLayout(act)
        videoBox.orientation = LinearLayout.VERTICAL
        fun spinnerRow(label: String, options: Array<String>, sel: Int): Pair<LinearLayout, Spinner> {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = android.view.Gravity.CENTER_VERTICAL
            val tv = TextView(act)
            tv.text = label
            tv.textSize = Tipo.FILA
            val spn = Spinner(act)
            spn.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, options)
            spn.setSelection(sel)
            row.addView(tv, LinearLayout.LayoutParams(wrap, wrap))
            row.addView(spn, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(12) })
            return Pair(row, spn)
        }
        val resPair = spinnerRow("Tamaño", arrayOf("Original", "1080p", "720p", "480p", "360p"), 0)
        val qualPair = spinnerRow("Calidad", arrayOf("Alta", "Media", "Baja · pesa menos"), 1)   // [PULIDO-TALLER-4]
        videoBox.addView(resPair.first, LinearLayout.LayoutParams(match, wrap))
        videoBox.addView(qualPair.first, LinearLayout.LayoutParams(match, wrap))
        box.addView(videoBox, LinearLayout.LayoutParams(match, wrap))

        // [CONV-3] canales y volumen, solo para MP3 y WAV (los formatos cuyo audio procesa la app)
        val audioBox = LinearLayout(act)
        audioBox.orientation = LinearLayout.VERTICAL
        val cbMono = CheckBox(act)   // [PULIDO-TALLER-4] título corto y la explicación en letra pequeña debajo
        cbMono.text = "Mono"
        cbMono.textSize = Tipo.FILA
        val hintMono = TextView(act)
        hintMono.text = "Mezcla izquierdo y derecho en un solo canal"
        hintMono.textSize = Tipo.METADATO
        hintMono.setTextColor(muted)
        hintMono.setPadding(dp(32), 0, 0, dp(4))
        val cbLevel = CheckBox(act)
        cbLevel.text = "Volumen parejo"
        cbLevel.textSize = Tipo.FILA
        val hintLevel = TextView(act)
        hintLevel.text = "Sube o baja hasta el máximo sin distorsionar · tarda el doble"
        hintLevel.textSize = Tipo.METADATO
        hintLevel.setTextColor(muted)
        hintLevel.setPadding(dp(32), 0, 0, dp(4))
        audioBox.addView(cbMono, LinearLayout.LayoutParams(match, wrap))
        audioBox.addView(hintMono, LinearLayout.LayoutParams(match, wrap))
        audioBox.addView(cbLevel, LinearLayout.LayoutParams(match, wrap))
        audioBox.addView(hintLevel, LinearLayout.LayoutParams(match, wrap))
        box.addView(audioBox, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })

        val note = TextView(act)
        note.textSize = Tipo.SECUNDARIO
        note.setTextColor(muted)   // [PULIDO-TALLER-4]
        note.setPadding(0, dp(12), 0, 0)
        box.addView(note, LinearLayout.LayoutParams(match, wrap))

        fun fmtNow(): Int = (group.checkedRadioButtonId - 100).coerceIn(0, 3)
        fun refresh() {
            val f = fmtNow()
            kbpsRow.visibility = if (f == FMT_MP3) android.view.View.VISIBLE else android.view.View.GONE
            videoBox.visibility = if (f == FMT_MP4) android.view.View.VISIBLE else android.view.View.GONE
            audioBox.visibility = if (f == FMT_MP3 || f == FMT_WAV) android.view.View.VISIBLE else android.view.View.GONE
            note.text = when (f) {
                FMT_MP3 -> "Se guarda como .mp3. Si el original tiene menos calidad, no mejora."
                FMT_M4A -> "Se guarda como .m4a (AAC). Si el original ya es AAC, suele copiarse sin recodificar."
                FMT_MP4 -> "Se guarda como .mp4 (H.264 con sonido AAC). Recodifica el video: tarda más que un audio y nunca sube el tamaño del original."
                else -> "Se guarda como .wav, sin pérdida. Pesa unos 10 MB por minuto y pide espacio libre mientras se hace."
            }
        }
        group.setOnCheckedChangeListener { _, _ -> refresh() }
        refresh()

        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(match, wrap))
        val dlg = HojaAlerta(act)
            .setTitle(CastvIcons.item(act, R.drawable.ic_tl_convert, "Convertir"))   // [PULIDO-TALLER-4]
            .setView(scroll)
            .setPositiveButton("Convertir", null)
            .setNegativeButton("Cancelar", null)
            .create()
        var started = false   // [PULIDO-TALLER-1]
        dlg.setOnDismissListener { if (!started) onCancel() }
        dlg.show()
        onShown()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val f = fmtNow()
            val k = kbpsList[sp.selectedItemPosition.coerceIn(0, kbpsList.size - 1)]
            val rh = resList[resPair.second.selectedItemPosition.coerceIn(0, resList.size - 1)]
            val ql = qualPair.second.selectedItemPosition.coerceIn(0, 2)
            started = true
            dlg.dismiss()
            onStart()
            val withAudioOpts = f == FMT_MP3 || f == FMT_WAV
            start(act, items, f, k, rh, ql, cbMono.isChecked && withAudioOpts, cbLevel.isChecked && withAudioOpts)
        }
    }

    // ------------------------------------------------------------ Cola

    private fun start(act: Activity, items: List<Pair<Uri, String>>, fmt: Int, kbps: Int, resH: Int, qual: Int, mono: Boolean, level: Boolean) {
        if (busy() || !running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val n = items.size
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
            .setTitle(TITLE)
            .setMessage("Preparando… 1 de $n")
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
            LinkJobNotifier.progress(app, TITLE, "Preparando… 1 de $n", -1)
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        step(Q(act, app, items, fmt, kbps, resH, qual, mono, level, dlg))
    }

    /** Avance de la cola: [pct] -1 = sin porcentaje. Se puede llamar desde cualquier hilo. */
    private fun report(q: Q, pct: Int) {
        val n = q.items.size
        val text = "Convirtiendo ${q.idx + 1} de $n" + (if (pct >= 0) "… $pct %" else "…")
        if (q.dlg == null) {
            LinkJobNotifier.progress(q.app, TITLE, text, if (pct >= 0) (q.idx * 100 + pct) / n else -1)
        } else {
            main.post {
                if (!q.act.isFinishing && !q.act.isDestroyed && q.dlg.isShowing && !cancelFlag) q.dlg.setMessage(text)
            }
        }
    }

    /** Siguiente archivo de la cola (siempre en el hilo principal: Transformer lo pide). */
    private fun step(q: Q) {
        if (isCancelled()) { finishAll(q, true); return }
        if (q.idx >= q.items.size) { finishAll(q, false); return }
        val uri = q.items[q.idx].first
        val name = q.items[q.idx].second
        report(q, 0)
        if (q.fmt == FMT_M4A) {
            toM4a(q, uri, name)
            return
        }
        if (q.fmt == FMT_MP4) {
            toMp4(q, uri, name)
            return
        }
        thread {
            val r = try {
                var gain = 1f
                var stop = false
                if (q.level) {   // [CONV-3] primera pasada: mide el pico (la mitad del avance)
                    val pk = measurePeak(q.app, uri, { p -> report(q, p / 2) }, { isCancelled() })
                    if (pk == PEAK_CANCEL) stop = true else if (pk > 0) gain = gainFor(pk)
                }
                fun prog(p: Int) {
                    if (q.level) report(q, 50 + p / 2) else report(q, p)
                }
                if (stop) {
                    Mp3Converter.Result(false, "Cancelado", cancelled = true)
                } else if (q.fmt == FMT_MP3) {
                    Mp3Converter.convert(q.app, uri, name, { p -> prog(p) }, { isCancelled() }, suffix = SUFFIX, kbps = q.kbps, forceMono = q.mono, gain = gain)
                } else {
                    toWav(q.app, uri, name, { p -> prog(p) }, { isCancelled() }, q.mono, gain)
                }
            } catch (e: Throwable) {
                Mp3Converter.Result(false, "Error: " + e.javaClass.simpleName)
            }
            main.post { after(q, r.ok, r.cancelled, r.message, r.savedAs, r.uri) }
        }
    }

    private fun after(q: Q, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        if (cancelled) { finishAll(q, true); return }
        if (ok) {
            q.okN++
            q.lastName = savedAs
            q.lastUri = uri
        } else {
            q.failN++
            q.lastMsg = message
        }
        q.idx++
        step(q)
    }

    private fun finishAll(q: Q, cancelled: Boolean) {
        running.set(false)
        val app = q.app
        val act = q.act
        val n = q.items.size
        if (q.dlg != null) { try { q.dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        val popup = q.dlg != null || front
        if (cancelled) {
            if (q.dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Conversión cancelada" + (if (q.okN > 0) " (" + q.okN + " ya guardados en Descargas)" else ""), Toast.LENGTH_LONG).show()
            return
        }
        if (q.okN == 0) {
            if (q.dlg == null) LinkJobNotifier.done(app, "🔄 No se pudo convertir", q.lastMsg, null)
            CastvToast.makeText(app, "No se pudo convertir: " + q.lastMsg, Toast.LENGTH_LONG).show()
            return
        }
        if (n == 1) {
            if (popup) {
                if (q.dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🔄", q.lastName, q.lastUri)
            } else {
                LinkJobNotifier.done(app, "🔄 Guardado en Descargas", q.lastName, q.lastUri)
            }
            return
        }
        val text = q.okN.toString() + " de " + n + " convertidos y guardados en Descargas" +
            (if (q.failN > 0) " (" + q.failN + " no se pudieron convertir)" else "")
        if (popup) {
            if (q.dlg == null) LinkJobNotifier.clear(app)
            HojaAlerta(act)
                .setTitle("🔄 Conversión terminada")
                .setMessage(text)
                .setPositiveButton("Listo", null)
                .setNeutralButton("📂 Ubicación") { _, _ ->
                    if (!SavedFile.openFolder(act)) CastvToast.makeText(app, "No hay una app de archivos para abrir Descargas", Toast.LENGTH_SHORT).show()
                }
                .show()
        } else {
            LinkJobNotifier.done(app, "🔄 Guardado en Descargas", text, null, folder = true)
        }
    }

    // ------------------------------------------------------------ M4A (Media3 Transformer)

    private fun toM4a(q: Q, uri: Uri, name: String) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            after(q, false, false, "Ya hay una conversión en curso", "", null)
            return
        }
        val app = q.app
        val tmp = File(app.cacheDir, "castv_conv.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        try {
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveVideo(true).build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (isCancelled()) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        try { tmp.delete() } catch (e: Exception) { }
                        Mp3Converter.running.set(false)
                        after(q, false, true, "Cancelado", "", null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) report(q, holder.progress)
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
                        report(q, -1)
                        saveTemp(q, tmp, name, ".m4a", "audio/mp4")
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        try { tmp.delete() } catch (e: Exception) { }
                        Mp3Converter.running.set(false)
                        after(q, false, false, "formato no compatible o sin audio (" + exportException.errorCodeName + ")", "", null)
                    }
                })
                .build()
            transformer.start(edited, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            Mp3Converter.running.set(false)
            after(q, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }

    /** Copia el temporal a Descargas con la extensión [ext] (en un hilo) y sigue con la cola en el principal. */
    private fun saveTemp(q: Q, tmp: File, name: String, ext: String, mime: String) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            val msg = "No se pudo guardar en Descargas (¿falta espacio?)"
            try {
                val s = Mp3Converter.openSink(q.app, Mp3Converter.cleanTitle(name) + SUFFIX + ext, mime)
                sink = s
                copyInto(tmp, s)
                savedAs = s.commit()
                uri = s.savedUri()
                ok = true
            } catch (e: Throwable) {
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { tmp.delete() } catch (e: Exception) { }
            }
            main.post {
                Mp3Converter.running.set(false)
                after(q, ok, false, msg, savedAs, uri)
            }
        }
    }

    private fun copyInto(file: File, s: Mp3Converter.Sink) {
        FileInputStream(file).use { input ->
            val b = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(b)
                if (n < 0) break
                s.stream.write(b, 0, n)
            }
        }
        s.stream.flush()
    }

    // ------------------------------------------------------------ MP4 (Media3 Transformer, recodifica el video)

    /** [CONV-2] Tamaño final y bits por segundo según el tamaño de salida y la calidad elegida (Alta 0,10 · Media 0,07 · Baja 0,04 bits por píxel y cuadro, a 30 cuadros). */
    private fun toMp4(q: Q, uri: Uri, name: String) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            after(q, false, false, "Ya hay una conversión en curso", "", null)
            return
        }
        val app = q.app
        val tmp = File(app.cacheDir, "castv_conv_v.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        try {
            var w = 0
            var h = 0
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(app, uri)
                w = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                h = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                val rot = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            } catch (e: Exception) {
            } finally {
                try { mr.release() } catch (e: Exception) { }
            }
            if (w <= 0 || h <= 0) {
                Mp3Converter.running.set(false)
                after(q, false, false, "no es un video que se pueda leer", "", null)
                return
            }
            val outH = if (q.resH > 0 && q.resH < h) q.resH else h
            val outW = (w.toLong() * outH / h).toInt()
            val bpp = if (q.qual == 0) 0.10 else if (q.qual == 1) 0.07 else 0.04
            val bps = (outW.toLong() * outH * 30L * bpp).toLong().coerceIn(300_000L, 20_000_000L).toInt()

            val videoEffects = ArrayList<Effect>()
            if (outH < h) videoEffects.add(Presentation.createForHeight(outH))
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setEffects(Effects(ArrayList<AudioProcessor>(), videoEffects))
                .build()
            val encoder = DefaultEncoderFactory.Builder(app)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bps).build())
                .setEnableFallback(true)
                .build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (isCancelled()) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        try { tmp.delete() } catch (e: Exception) { }
                        Mp3Converter.running.set(false)
                        after(q, false, true, "Cancelado", "", null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) report(q, holder.progress)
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
                        report(q, -1)
                        saveTemp(q, tmp, name, ".mp4", "video/mp4")
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        try { tmp.delete() } catch (e: Exception) { }
                        Mp3Converter.running.set(false)
                        after(q, false, false, "formato no compatible o error del codificador (" + exportException.errorCodeName + ")", "", null)
                    }
                })
                .build()
            transformer.start(edited, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            Mp3Converter.running.set(false)
            after(q, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }

    // ------------------------------------------------------------ WAV (decodifica con MediaCodec y escribe PCM de 16 bits)

    private fun toS16(f: Float): Short {
        var x = (f * 32767f).toInt()
        if (x > 32767) x = 32767 else if (x < -32768) x = -32768
        return x.toShort()
    }

    /** [CONV-3] Aplica la ganancia a una muestra de 16 bits sin pasarse del máximo. */
    private fun amp(v: Short, g: Float): Short {
        var x = (v.toInt() * g).toInt()
        if (x > 32767) x = 32767 else if (x < -32768) x = -32768
        return x.toShort()
    }

    /** [CONV-3] Ganancia para llevar el [peak] (0 a 32768) al 95 % del máximo; tope 8 veces (+18 dB); casi igual o casi silencio = sin cambio. */
    private fun gainFor(peak: Int): Float {
        if (peak < 64) return 1f
        val g = (0.95f * 32767f / peak.toFloat()).coerceAtMost(8f)
        return if (g > 0.97f && g < 1.03f) 1f else g
    }

    /** [CONV-3] Pasada previa de «Volumen parejo»: decodifica todo el audio y devuelve el pico más alto (0 a 32768); PEAK_FAIL si no se pudo, PEAK_CANCEL si se canceló. Se hace en un hilo y no guarda nada. */
    private fun measurePeak(ctx: Context, src: Uri, onProgress: (Int) -> Unit, cancelled: () -> Boolean): Int {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(ctx, src, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return PEAK_FAIL
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return PEAK_FAIL
            ex.selectTrack(track)
            val totalUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            val dec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                return PEAK_FAIL
            }
            codec = dec
            dec.configure(fmt, null, null, 0)
            dec.start()

            var pcmFloat = false
            var peak = 0
            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var idle = 0
            var lastPct = -1
            while (!outDone) {
                if (cancelled()) return PEAK_CANCEL
                if (!inDone) {
                    val ii = dec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val ib = dec.getInputBuffer(ii)
                        val n = if (ib != null) ex.readSampleData(ib, 0) else -1
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            val t = ex.sampleTime
                            dec.queueInputBuffer(ii, 0, n, if (t < 0) 0 else t, 0)
                            if (totalUs > 0L && t >= 0) {
                                val pct = ((t * 100L) / totalUs).toInt().coerceIn(0, 100)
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
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.LITTLE_ENDIAN)
                        if (pcmFloat) {
                            while (ob.remaining() >= 4) {
                                val v = Math.abs(toS16(ob.getFloat()).toInt())
                                if (v > peak) peak = v
                            }
                        } else {
                            while (ob.remaining() >= 2) {
                                val v = Math.abs(ob.getShort().toInt())
                                if (v > peak) peak = v
                            }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = dec.outputFormat
                    pcmFloat = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone) {
                    idle++
                    if (idle > 500) return PEAK_FAIL
                }
            }
            return peak
        } catch (e: Throwable) {
            return PEAK_FAIL
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
        }
    }

    /** Se hace en un hilo. La cabecera WAV necesita el tamaño final, por eso se escribe primero en un temporal de la caché. */
    private fun toWav(ctx: Context, src: Uri, name: String, onProgress: (Int) -> Unit, cancelled: () -> Boolean, forceMono: Boolean = false, gain: Float = 1f): Mp3Converter.Result {
        if (!Mp3Converter.running.compareAndSet(false, true)) return Mp3Converter.Result(false, "Ya hay una conversión en curso")
        val title = Mp3Converter.cleanTitle(name) + SUFFIX
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        var file: RandomAccessFile? = null
        var sink: Mp3Converter.Sink? = null
        val tmp = File(ctx.cacheDir, "castv_conv.wav")
        var success = false
        try {
            try { tmp.delete() } catch (e: Exception) { }
            ex.setDataSource(ctx, src, null)
            var track = -1
            var fmt: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; fmt = f; break }
            }
            if (track < 0 || fmt == null) return Mp3Converter.Result(false, "El archivo no tiene pista de audio")
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: ""
            ex.selectTrack(track)
            val totalUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
            var hz = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100
            var ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            if (ch < 1) ch = 1
            var pcmFloat = false
            if (totalUs > 0L) {
                val need = (totalUs / 1_000_000L) * hz.toLong() * 2L * minOf(ch, 2).toLong()
                if (need > 2_000_000_000L) return Mp3Converter.Result(false, "Es demasiado largo para un WAV (máximo ~2 GB)")
                if (ctx.cacheDir.usableSpace < need + 50_000_000L) return Mp3Converter.Result(false, "No hay espacio libre para un WAV tan largo")
            }

            val dec = try {
                MediaCodec.createDecoderByType(mime)
            } catch (e: Exception) {
                return Mp3Converter.Result(false, "Este teléfono no puede decodificar el audio ($mime)")
            }
            codec = dec
            dec.configure(fmt, null, null, 0)
            dec.start()

            val raf = RandomAccessFile(tmp, "rw")
            file = raf
            raf.setLength(0L)
            raf.write(ByteArray(44))
            val buf = ByteArray(1 shl 16)
            var bl = 0
            var dataLen = 0L
            var outCh = if (ch >= 2 && !forceMono) 2 else 1

            val info = MediaCodec.BufferInfo()
            var inDone = false
            var outDone = false
            var idle = 0
            var lastPct = -1
            while (!outDone) {
                if (cancelled()) return Mp3Converter.Result(false, "Cancelado", cancelled = true)
                if (!inDone) {
                    val ii = dec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val ib = dec.getInputBuffer(ii)
                        val n = if (ib != null) ex.readSampleData(ib, 0) else -1
                        if (n < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            val t = ex.sampleTime
                            dec.queueInputBuffer(ii, 0, n, if (t < 0) 0 else t, 0)
                            if (totalUs > 0L && t >= 0) {
                                val pct = ((t * 100L) / totalUs).toInt().coerceIn(0, 100)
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
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.LITTLE_ENDIAN)
                        val bps = if (pcmFloat) 4 else 2
                        while (ob.remaining() >= bps * ch) {
                            var l: Short = 0
                            var r: Short = 0
                            for (c in 0 until ch) {
                                val v = if (pcmFloat) toS16(ob.getFloat()) else ob.getShort()
                                if (c == 0) l = v else if (c == 1) r = v
                            }
                            if (forceMono && ch >= 2) {
                                val mix = ((l.toInt() + r.toInt()) / 2).toShort()
                                l = mix
                                r = mix
                            }
                            if (gain != 1f) {
                                l = amp(l, gain)
                                r = amp(r, gain)
                            }
                            val samples = if (outCh == 2) 2 else 1
                            if (bl + 4 > buf.size) { raf.write(buf, 0, bl); bl = 0 }
                            buf[bl++] = (l.toInt() and 0xFF).toByte()
                            buf[bl++] = ((l.toInt() shr 8) and 0xFF).toByte()
                            dataLen += 2
                            if (samples == 2) {
                                buf[bl++] = (r.toInt() and 0xFF).toByte()
                                buf[bl++] = ((r.toInt() shr 8) and 0xFF).toByte()
                                dataLen += 2
                            }
                        }
                    }
                    dec.releaseOutputBuffer(oi, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = dec.outputFormat
                    if (nf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) hz = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    if (nf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (ch < 1) ch = 1
                    outCh = if (ch >= 2 && !forceMono) 2 else 1
                    pcmFloat = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                } else if (oi == MediaCodec.INFO_TRY_AGAIN_LATER && inDone) {
                    idle++
                    if (idle > 500) return Mp3Converter.Result(false, "El decodificador de audio no responde")
                }
            }
            if (bl > 0) raf.write(buf, 0, bl)
            if (dataLen <= 0L) return Mp3Converter.Result(false, "No se obtuvo audio del archivo")
            if (dataLen > 2_000_000_000L) return Mp3Converter.Result(false, "Es demasiado largo para un WAV (máximo ~2 GB)")

            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray(Charsets.US_ASCII))
            h.putInt((36L + dataLen).toInt())
            h.put("WAVE".toByteArray(Charsets.US_ASCII))
            h.put("fmt ".toByteArray(Charsets.US_ASCII))
            h.putInt(16)
            h.putShort(1.toShort())
            h.putShort(outCh.toShort())
            h.putInt(hz)
            h.putInt(hz * outCh * 2)
            h.putShort((outCh * 2).toShort())
            h.putShort(16.toShort())
            h.put("data".toByteArray(Charsets.US_ASCII))
            h.putInt(dataLen.toInt())
            raf.seek(0L)
            raf.write(h.array())
            raf.close()
            file = null
            onProgress(100)

            val s = Mp3Converter.openSink(ctx, "$title.wav", "audio/x-wav")
            sink = s
            copyInto(tmp, s)
            val savedAs = s.commit()
            success = true
            return Mp3Converter.Result(true, "OK", savedAs, uri = s.savedUri())
        } catch (e: Throwable) {
            return Mp3Converter.Result(false, "Error: ${e.javaClass.simpleName}" +
                (if (src.scheme == "http" || src.scheme == "https") "" else ": ${e.message}"))
        } finally {
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
            try { file?.close() } catch (e: Exception) { }
            try { tmp.delete() } catch (e: Exception) { }
            if (!success) { try { sink?.abort() } catch (e: Exception) { } }
            Mp3Converter.running.set(false)
        }
    }
}
