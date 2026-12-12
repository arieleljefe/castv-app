package com.castv.app

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.SpeedChangeEffect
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
 * [VED-1] Editor de video: recortar un tramo (inicio y fin), girar y voltear, y cambiar la velocidad (0.5× a 2×).
 * Recodifica (H.264 + AAC) con Media3 Transformer, igual que REDUCIR-1: trabaja en un archivo temporal de la caché y al
 * terminar lo copia a Descargas como «… (editado).mp4» (el Taller lo reconoce por el nombre). El original no se toca.
 * [VED-2] La vista previa REPRODUCE el tramo elegido (▶ / pausa, tiempo, vuelve al inicio al llegar al fin) con el giro, el volteo y la
 * velocidad aplicados al momento. [VED-2 paso 2] El tramo se elige en una tira de miniaturas con dos asas (inicio y fin) que se
 * arrastran con el dedo, con una raya que marca por dónde va la reproducción. Si el video no se puede reproducir ahí, queda el fotograma del inicio (VED-1). El giro y el volteo
 * de la vista se ven desde Android 7; el resultado guardado no depende de eso.
 * [VED-2 paso 3] Pantalla grande, velocidad en una sola píldora, Girar/Voltear/Revertir con iconos vectoriales `ic_tl_*` y título sin emoji;
 * los fondos siguen translúcidos (R14). El guardado con Media3 no cambia.
 * [VID-3] [VID-4] Herramientas «Texto» (una línea sobre el video, con posición, tamaño, color y momento) y «Fundidos» (entrada y salida de
 * 1 a 3 s, en imagen y sonido); los efectos están en VideoExtras.kt y van antes del de velocidad.
 * [VID-5] Herramienta «Quitar un tramo»: se elige un tramo del medio (dentro del recorte) y el resultado une lo de antes con lo de después
 * (dos piezas del mismo video en una Composition de Media3; el texto, el logo y los fundidos se ponen sobre el resultado ya unido).
 * Mismo candado (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto. No guarda ni escribe en el /log el nombre del archivo (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object VideoEdit {
    private const val MIN_SPAN_MS = 500L
    private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)

    @Volatile private var cancelFlag = false

    private fun fmt(ms: Long): String {
        val t = ms / 100L                       // décimas
        val m = t / 600L
        val s = (t % 600L) / 10L
        val d = t % 10L
        return m.toString() + ":" + (if (s < 10) "0" else "") + s + "." + d
    }

    private fun speedLabel(v: Float): String = (if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()) + "×"

    /** Fotograma cercano a [us], ya con el giro del archivo aplicado; null si no se puede leer. */
    private fun frameAt(ctx: Context, uri: Uri, us: Long, m: VideoReduce.Meta): Bitmap? {
        val mr = MediaMetadataRetriever()
        return try {
            mr.setDataSource(ctx, uri)
            val k = 480.0 / maxOf(m.w, m.h).toDouble()
            val dw = maxOf(2, (m.w * k).toInt())
            val dh = maxOf(2, (m.h * k).toInt())
            if (Build.VERSION.SDK_INT >= 27) mr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, dw, dh)
            else mr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Throwable) {
            null
        } finally {
            try { mr.release() } catch (e: Exception) { }
        }
    }

    /** [VED-2] Miniaturas repartidas a lo largo del video para la tira; un solo lector, en un hilo. [onThumb] se llama por cada una lista. */
    private fun loadStrip(ctx: Context, uri: Uri, m: VideoReduce.Meta, count: Int, isCancelled: () -> Boolean, onThumb: (Int, Bitmap) -> Unit) {
        val mr = MediaMetadataRetriever()
        try {
            mr.setDataSource(ctx, uri)
            val k = 160.0 / maxOf(m.w, m.h).toDouble()
            val dw = maxOf(2, (m.w * k).toInt())
            val dh = maxOf(2, (m.h * k).toInt())
            for (i in 0 until count) {
                if (isCancelled()) break
                val us = m.durMs * 1000L * (2L * i + 1L) / (2L * count)
                val bmp = try {
                    if (Build.VERSION.SDK_INT >= 27) mr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, dw, dh)
                    else mr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (e: Throwable) {
                    null
                }
                if (bmp != null) onThumb(i, bmp)
            }
        } catch (e: Throwable) {
        } finally {
            try { mr.release() } catch (e: Exception) { }
        }
    }

    // ------------------------------------------------------------ Pantalla

    fun show(act: Activity, uri: Uri, name: String) {
        if (act.isFinishing || act.isDestroyed) return
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val m = VideoReduce.meta(act.applicationContext, uri)
        if (m == null) {
            Toast.makeText(act.applicationContext, "No pude leer este video", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val dm = act.resources.displayMetrics

        // [VED-2 paso 3] Colores e iconos (mismo criterio de color que CastvIcons)
        val accent = Themes.accentNow(act)
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.6) Color.BLACK else Color.WHITE
        val txtColor = TextView(act).currentTextColor
        fun iconTint(base: Int): Int = when (CastvIconStyle.color(act)) {
            1 -> accent
            2 -> (base and 0x00FFFFFF) or (0x99 shl 24)
            else -> base
        }
        fun icon(res: Int, tint: Int, sizeDp: Int): Drawable? {
            val d = ContextCompat.getDrawable(act, res)?.mutate() ?: return null
            d.setTint(tint)
            d.setBounds(0, 0, dp(sizeDp), dp(sizeDp))
            return d
        }
        fun ripple(v: View) {
            val ta = act.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
            v.background = ta.getDrawable(0)
            ta.recycle()
        }
        fun tool(label: String, desc: String): TextView {   // icono arriba, nombre debajo
            val t = TextView(act)
            t.text = label
            t.textSize = Tipo.SECUNDARIO   // [PULIDO-PRO-1b] etiquetas más grandes
            t.gravity = Gravity.CENTER
            t.setPadding(dp(2), dp(10), dp(2), dp(10))
            t.compoundDrawablePadding = dp(4)
            t.contentDescription = desc
            t.isClickable = true
            ripple(t)
            return t
        }
        fun paintTool(t: TextView, res: Int, active: Boolean) {
            t.setCompoundDrawables(null, icon(res, if (active) accent else iconTint(txtColor), 26), null, null)
            t.setTextColor(if (active) accent else txtColor)
        }

        // Estado de la edición
        val n = (m.durMs / 100L).toInt().coerceAtLeast(1)    // posiciones en décimas de segundo
        var rot = 0            // giro en el sentido del reloj: 0, 90, 180, 270
        var flipH = false
        var flipV = false
        var speed = 1f
        var ex = VideoExtras()                        // [VID-3] [VID-4] texto y fundidos
        var crop: FloatArray? = null                  // [VID-10] encuadre: fracción quitada por lado [izq, arriba, der, abajo]; null = sin recorte
        var cuts: List<Pair<Long, Long>> = emptyList()   // [VID-5] [VID-5b] tramos a quitar del medio (ms del video original), en orden y sin cruzarse
        var live = false                              // [VED-2] true cuando el video ya se puede reproducir en la vista previa
        var playing = false
        var player: android.media.MediaPlayer? = null

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))
        // [TALLER-EDITOR-4] En vertical, la vista previa y la tira quedan fijas arriba: el video (VideoView) no se recorta
        // dentro de un ScrollView y se dibujaba encima del título. En horizontal todo sigue con scroll.
        val portrait = dm.heightPixels > dm.widthPixels
        val fixedTop = if (portrait) LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(4))
        } else box

        // [VED-2 paso 3] «Revertir» arriba: deshace tramo, giro, volteo y velocidad (solo se ve si hay algo que deshacer)
        val bReset = TextView(act)
        bReset.text = "Revertir"
        bReset.textSize = Tipo.SECUNDARIO
        bReset.setTextColor(accent)
        bReset.gravity = Gravity.CENTER
        bReset.setPadding(dp(10), dp(6), dp(10), dp(6))
        bReset.compoundDrawablePadding = dp(6)
        bReset.setCompoundDrawables(icon(R.drawable.ic_tl_reset, accent, 18), null, null, null)
        bReset.contentDescription = "Revertir todos los cambios"
        bReset.isClickable = true
        ripple(bReset)
        val topRow = LinearLayout(act)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        topRow.addView(bReset, LinearLayout.LayoutParams(wrap, wrap))
        fixedTop.addView(topRow, LinearLayout.LayoutParams(match, wrap))

        // Vista previa cuadrada y grande: el fotograma cabe entero aunque se gire
        val side = minOf(dm.widthPixels - dp(40), (dm.heightPixels * (if (portrait) 0.28f else 0.42f)).toInt())
        val holder = FrameLayout(act)
        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.FIT_CENTER
        holder.addView(img, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
        val vv = VideoView(act)   // [VED-2] encima del fotograma; si falla se oculta y queda el fotograma
        holder.addView(vv, FrameLayout.LayoutParams(side, side, Gravity.CENTER))
        fixedTop.addView(holder, LinearLayout.LayoutParams(match, side + dp(8)))
        val playRow = LinearLayout(act)   // [VED-2] ▶ y tiempo
        playRow.orientation = LinearLayout.HORIZONTAL
        playRow.gravity = Gravity.CENTER_VERTICAL
        val bPlay = Button(act)
        bPlay.textSize = Tipo.SECUNDARIO
        DevUi.pill(bPlay)
        bPlay.compoundDrawablePadding = dp(6)
        fun playUi(on: Boolean) {   // [VED-2 paso 3] icono vectorial en vez de ▶ ⏸
            bPlay.text = if (on) "Pausa" else "Ver"
            bPlay.setCompoundDrawables(icon(if (on) R.drawable.ic_tl_pause else R.drawable.ic_tl_play, bPlay.currentTextColor, 18), null, null, null)
        }
        playUi(false)
        val timeLb = TextView(act)
        timeLb.textSize = Tipo.SECUNDARIO
        timeLb.setPadding(dp(12), 0, 0, 0)
        playRow.addView(bPlay, LinearLayout.LayoutParams(wrap, wrap))
        playRow.addView(timeLb, LinearLayout.LayoutParams(wrap, wrap))
        fixedTop.addView(playRow, LinearLayout.LayoutParams(match, wrap))

        val startLb = TextView(act)
        startLb.textSize = Tipo.SECUNDARIO
        val startBar = SeekBar(act)
        startBar.max = n
        startBar.progress = 0
        val endLb = TextView(act)
        endLb.textSize = Tipo.SECUNDARIO
        val endBar = SeekBar(act)
        endBar.max = n
        endBar.progress = n
        // [VED-2] las dos barras ya no se ven: solo guardan inicio y fin; el dedo los mueve en la tira de miniaturas
        val strip = TrimStrip(act, n, (MIN_SPAN_MS / 100L).toInt())
        strip.contentDescription = "Tramo del video: arrastra las asas para elegir el inicio y el fin"
        startLb.textSize = Tipo.SECUNDARIO
        endLb.textSize = Tipo.SECUNDARIO
        endLb.gravity = Gravity.END
        val spanRow = LinearLayout(act)
        spanRow.orientation = LinearLayout.HORIZONTAL
        spanRow.addView(startLb, LinearLayout.LayoutParams(0, wrap, 1f))
        spanRow.addView(endLb, LinearLayout.LayoutParams(0, wrap, 1.6f))
        fixedTop.addView(spanRow, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) })
        fixedTop.addView(strip, LinearLayout.LayoutParams(match, dp(56)).apply { topMargin = dp(6) })

        // [VID-5..7] Herramientas en secciones: título pequeño con el color de acento y filas de hasta 4 (icono arriba, nombre debajo)
        fun section(title: String) {
            val t = TextView(act)
            t.text = title.uppercase(java.util.Locale.ROOT)
            t.textSize = Tipo.METADATO
            t.letterSpacing = 0.08f
            t.setTextColor(accent)
            box.addView(t, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(14) })
        }
        fun toolRow(vararg tools: TextView) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            for (t in tools) row.addView(t, LinearLayout.LayoutParams(0, wrap, 1f))
            for (k in tools.size until 4) row.addView(View(act), LinearLayout.LayoutParams(0, wrap, 1f))
            box.addView(row, LinearLayout.LayoutParams(match, wrap))
        }
        val tRot = tool("Girar 90°", "Girar 90 grados")
        val tFh = tool("Voltear ↔", "Voltear de izquierda a derecha")
        val tFv = tool("Voltear ↕", "Voltear de arriba a abajo")
        val tCut = tool("Quitar un\ntramo", "Quitar un tramo del medio del video")   // [VID-5]
        val tCrop = tool("Recortar el\nencuadre", "Quitar bordes o acercar una zona del cuadro")   // [VID-10]
        section("Recortar")
        toolRow(tCut, tCrop)
        section("Girar y voltear")
        toolRow(tRot, tFh, tFv)
        // [VID-3] [VID-4] [VID-6] [VID-7] Textos, logo y fundidos
        val tText = tool("Textos", "Poner textos sobre el video")
        val tLogo = tool("Logo", "Poner un logo o marca de agua")
        val tFade = tool("Fundidos", "Fundido de entrada y de salida")
        val tColor = tool("Color", "Brillo, contraste y saturación")   // [VID-9]
        section("Añadir al video")
        toolRow(tText, tLogo, tFade, tColor)
        val tAudio = tool("Música y\nsonido", "Poner música o cambiar el volumen del sonido")   // [AUD-4]
        toolRow(tAudio)
        // [VID-1] [VID-2] Foto del cuadro de la vista previa y GIF desde el inicio del tramo
        val tPhoto = tool("Foto de\neste momento", "Guardar una foto del cuadro que se ve")
        val tGif = tool("Hacer un\nGIF", "Hacer un GIF desde el inicio del tramo")
        val tFrames = tool("Video a\nfotos", "Sacar fotos del tramo cada cierto tiempo")   // [VID-8]
        val tRev = tool("Al revés", "Reproducir el tramo hacia atrás")   // [VID-11]
        section("Sacar de este video")
        toolRow(tPhoto, tGif, tFrames, tRev)

        // Velocidad: una sola píldora con las seis velocidades
        section("Velocidad")
        val pill = LinearLayout(act)
        pill.orientation = LinearLayout.HORIZONTAL
        val pillBg = GradientDrawable()
        pillBg.setColor(Color.argb(40, 128, 128, 128))   // translúcida a propósito (R14)
        pillBg.setStroke(dp(1), Color.argb(90, 128, 128, 128))
        pillBg.cornerRadius = dp(22).toFloat()
        pill.background = pillBg
        pill.setPadding(dp(3), dp(3), dp(3), dp(3))
        val spBtns = ArrayList<TextView>()
        for (v in SPEEDS) {
            val b = TextView(act)
            b.text = speedLabel(v)
            b.textSize = Tipo.SECUNDARIO
            b.gravity = Gravity.CENTER
            b.setPadding(0, dp(9), 0, dp(9))
            b.contentDescription = "Velocidad " + speedLabel(v)
            b.isClickable = true
            spBtns.add(b)
            pill.addView(b, LinearLayout.LayoutParams(0, wrap, 1f))
        }
        box.addView(pill, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })

        val res = TextView(act)
        res.textSize = Tipo.SECUNDARIO
        box.addView(res, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })

        fun startMs(): Long = startBar.progress * 100L
        fun endMs(): Long = if (endBar.progress >= n) m.durMs else endBar.progress * 100L
        fun changed(): Boolean = startMs() > 0L || endMs() < m.durMs - 100L || rot != 0 || flipH || flipV || speed != 1f || ex.any || ex.hasAudioMix || cuts.isNotEmpty() || crop != null

        fun updateTime() {   // [VED-2] posición dentro del tramo elegido
            val pos = if (live) vv.currentPosition.toLong() else startMs()
            val inSpan = (pos - startMs()).coerceIn(0L, maxOf(0L, endMs() - startMs()))
            timeLb.text = fmt(inSpan) + " / " + fmt(endMs() - startMs())
            strip.playPos = if (live) (pos / 100L).toInt() else -1   // [VED-2] raya de reproducción en la tira
            strip.invalidate()
        }

        fun refresh() {
            val okCuts = cuts.filter { it.first >= startMs() + MIN_SPAN_MS && it.second <= endMs() - MIN_SPAN_MS }   // [VID-5b] los que ya no caben en el recorte se sueltan
            if (okCuts.size != cuts.size) {
                cuts = okCuts
                Toast.makeText(app, "Se soltó un tramo a quitar: quedó fuera del recorte", Toast.LENGTH_SHORT).show()
            }
            strip.cuts = cuts.map { intArrayOf((it.first / 100L).toInt(), (it.second / 100L).toInt()) }   // [VID-5b] se marcan en rojo en la tira
            strip.invalidate()
            startLb.text = "Inicio: " + fmt(startMs())
            endLb.text = "Fin: " + fmt(endMs()) + "  ·  dura " + fmt(endMs() - startMs())
            img.rotation = rot.toFloat()
            img.scaleX = if (flipH) -1f else 1f
            img.scaleY = if (flipV) -1f else 1f
            vv.rotation = rot.toFloat()   // [VED-2]
            vv.scaleX = if (flipH) -1f else 1f
            vv.scaleY = if (flipV) -1f else 1f
            updateTime()
            for (i in spBtns.indices) {   // la velocidad elegida va rellena con el acento
                if (SPEEDS[i] == speed) {
                    val g = GradientDrawable()
                    g.setColor(accent)
                    g.cornerRadius = dp(19).toFloat()
                    spBtns[i].background = g
                    spBtns[i].setTextColor(onAccent)
                } else {
                    spBtns[i].background = null
                    spBtns[i].setTextColor(txtColor)
                }
            }
            paintTool(tRot, R.drawable.ic_tl_rotate, rot != 0)
            paintTool(tCut, R.drawable.ic_tl_cut, cuts.isNotEmpty())   // [VID-5]
            paintTool(tCrop, R.drawable.ic_tl_crop, crop != null)   // [VID-10]
            paintTool(tFh, R.drawable.ic_tl_flip_h, flipH)
            paintTool(tFv, R.drawable.ic_tl_flip_v, flipV)
            paintTool(tPhoto, R.drawable.ic_tl_image, false)   // [VID-1]
            paintTool(tGif, R.drawable.ic_tl_gif, false)   // [VID-2]
            paintTool(tFrames, R.drawable.ic_tl_image, false)   // [VID-8]
            paintTool(tRev, R.drawable.ic_vx_reverse, false)   // [VID-11]
            paintTool(tText, R.drawable.ic_vx_text, ex.hasText)   // [VID-3]
            paintTool(tLogo, R.drawable.ic_vx_logo, ex.hasLogo)   // [VID-6]
            paintTool(tFade, R.drawable.ic_vx_fade, ex.hasFade)   // [VID-4]
            paintTool(tColor, R.drawable.ic_vx_color, ex.hasColor)   // [VID-9]
            paintTool(tAudio, R.drawable.ic_vx_music, ex.hasAudioMix)   // [AUD-4]
            bReset.visibility = if (changed()) View.VISIBLE else View.INVISIBLE
            val kept = (endMs() - startMs()) - cuts.sumOf { it.second - it.first }   // [VID-5] [VID-5b]
            val out = (kept / speed).toLong()
            val parts = ArrayList<String>()
            if (startMs() > 0L || endMs() < m.durMs - 100L) parts.add("recortado")
            if (cuts.size == 1) parts.add("sin lo que va de " + fmt(cuts[0].first) + " a " + fmt(cuts[0].second))   // [VID-5]
            else if (cuts.size > 1) parts.add("sin " + cuts.size + " tramos")   // [VID-5b]
            crop?.let { val sz = cropSize(m, it); parts.add("encuadre " + sz.first + "×" + sz.second) }   // [VID-10]
            if (rot != 0) parts.add("girado $rot°")
            if (flipH) parts.add("volteado ↔")
            if (flipV) parts.add("volteado ↕")
            if (speed != 1f) parts.add("a " + speedLabel(speed))
            if (ex.hasText) parts.add(if (ex.texts().size > 1) "con " + ex.texts().size + " textos" else "con texto")   // [VID-7]
            if (ex.hasLogo) parts.add("con logo")   // [VID-6]
            if (ex.hasFade) parts.add("con fundido")
            if (ex.hasColor) parts.add("con color ajustado")   // [VID-9]
            if (ex.hasMusic) parts.add("con música") else if (ex.origVol != 100) parts.add("sonido al " + ex.origVol + " %")   // [AUD-4]
            res.text = if (!changed()) "Elige el tramo, el giro, la velocidad, textos, un logo o los fundidos. Se vuelve a comprimir (H.264): tarda y se pierde algo de calidad; el original no se toca."
            else "Quedará de " + fmt(out) + " · " + parts.joinToString(", ") + ". Se vuelve a comprimir (H.264): tarda y se pierde algo de calidad."
        }

        // Fotograma de vista previa (con un pequeño retraso para no pedirlo en cada movimiento)
        val main = Handler(Looper.getMainLooper())
        var gen = 0
        var preview: Runnable? = null
        fun loadFrame() {
            preview?.let { main.removeCallbacks(it) }
            val at = startMs() * 1000L
            val r = Runnable {
                val my = ++gen
                thread {
                    val bmp = frameAt(app, uri, at, m)
                    main.post { if (my == gen && bmp != null && !act.isFinishing && !act.isDestroyed) img.setImageBitmap(bmp) }
                }
            }
            preview = r
            main.postDelayed(r, 250)
        }

        var tickRef: Runnable? = null
        fun applySpeed() {   // [VED-2] la velocidad se pone con el video sonando (en algunos teléfonos ponerla en pausa lo arranca)
            if (Build.VERSION.SDK_INT >= 23 && playing) {
                try { player?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } } catch (e: Throwable) { }
            }
        }
        fun pausePlay(backToStart: Boolean) {
            playing = false
            tickRef?.let { main.removeCallbacks(it) }
            try { if (live) vv.pause() } catch (e: Throwable) { }
            playUi(false)
            if (live && backToStart) { try { vv.seekTo(startMs().toInt()) } catch (e: Throwable) { } }
            updateTime()
        }
        val tick = object : Runnable {
            override fun run() {
                if (!playing) return
                if (vv.currentPosition.toLong() >= endMs()) {
                    pausePlay(true)
                    return
                }
                if (cuts.isNotEmpty()) {   // [VID-5] [VID-5b] la vista previa salta los tramos quitados
                    val cp = vv.currentPosition.toLong()
                    val hit = cuts.firstOrNull { cp >= it.first && cp < it.second }
                    if (hit != null) { try { vv.seekTo(hit.second.toInt()) } catch (e: Throwable) { } }
                }
                updateTime()
                main.postDelayed(this, 100)
            }
        }
        tickRef = tick
        fun startPlay() {
            if (!live) return
            val pos = vv.currentPosition.toLong()
            if (pos < startMs() || pos >= endMs() - 50L) vv.seekTo(startMs().toInt())
            vv.start()
            playing = true
            playUi(true)
            applySpeed()
            main.post(tick)
        }
        bPlay.setOnClickListener { if (playing) pausePlay(false) else startPlay() }
        vv.setOnPreparedListener { mp ->
            player = mp
            live = true
            try { vv.seekTo(startMs().toInt()) } catch (e: Throwable) { }
            updateTime()
        }
        vv.setOnCompletionListener { pausePlay(true) }
        vv.setOnErrorListener { _, _, _ ->   // no se puede reproducir aquí: se queda el fotograma del inicio
            live = false
            playing = false
            vv.visibility = View.GONE
            playRow.visibility = View.GONE
            loadFrame()
            true
        }
        try { vv.setVideoURI(uri) } catch (e: Throwable) { vv.visibility = View.GONE; playRow.visibility = View.GONE }

        strip.onStart = { p ->   // [VED-2] el dedo movió el asa de inicio
            startBar.progress = p
            refresh()
            if (live) { try { vv.seekTo(startMs().toInt()) } catch (e: Throwable) { } } else loadFrame()
        }
        strip.onEnd = { p ->   // [VED-2] el dedo movió el asa de fin
            endBar.progress = p
            refresh()
        }
        val stripCount = 8
        strip.thumbs = arrayOfNulls<Bitmap>(stripCount)
        var stripAlive = true
        thread {
            loadStrip(app, uri, m, stripCount, { !stripAlive }) { idx, bmp ->
                main.post { if (stripAlive) { strip.thumbs[idx] = bmp; strip.invalidate() } }
            }
        }
        tCut.setOnClickListener {   // [VID-5]
            if (playing) pausePlay(false)
            val here = if (live) vv.currentPosition.toLong() else startMs()
            askCut(act, startMs(), endMs(), here, cuts) { cuts = it; refresh() }
        }
        tCrop.setOnClickListener {   // [VID-10]
            if (playing) pausePlay(false)
            askCrop(act, uri, m, startMs(), crop) { crop = it; refresh() }
        }
        tRot.setOnClickListener { rot = (rot + 90) % 360; refresh() }
        tFh.setOnClickListener { flipH = !flipH; refresh() }
        tFv.setOnClickListener { flipV = !flipV; refresh() }
        tPhoto.setOnClickListener {   // [VID-1] el cuadro que se ve ahora (o el del inicio del tramo si no se reproduce)
            val at = if (live) vv.currentPosition.toLong() else startMs()
            VideoClips.photo(act, uri, name, at)
        }
        tGif.setOnClickListener {   // [VID-2]
            if (playing) pausePlay(false)
            VideoClips.gif(act, uri, name, startMs())
        }
        tFrames.setOnClickListener {   // [VID-8] fotos del tramo elegido
            if (playing) pausePlay(false)
            VideoFrames.show(act, uri, name, startMs(), endMs())
        }
        tRev.setOnClickListener {   // [VID-11] el tramo elegido, hacia atrás
            if (playing) pausePlay(false)
            VideoReverse.show(act, uri, name, startMs(), endMs())
        }
        tText.setOnClickListener {   // [VID-3] [VID-7]
            if (playing) pausePlay(false)
            VideoExtras.askTexts(act, ex) { ex = it; refresh() }
        }
        tLogo.setOnClickListener {   // [VID-6]
            if (playing) pausePlay(false)
            VideoExtras.askLogo(act, ex) { ex = it; refresh() }
        }
        tAudio.setOnClickListener {   // [AUD-4]
            if (playing) pausePlay(false)
            VideoExtras.askAudio(act, ex) { ex = it; refresh() }
        }
        tColor.setOnClickListener {   // [VID-9]
            if (playing) pausePlay(false)
            VideoExtras.askColor(act, ex) { ex = it; refresh() }
        }
        tFade.setOnClickListener {   // [VID-4]
            if (playing) pausePlay(false)
            VideoExtras.askFade(act, ex) { ex = it; refresh() }
        }
        bReset.setOnClickListener {   // [VED-2 paso 3] vuelve a como estaba el video: tramo completo, sin giro, volteo ni velocidad
            rot = 0; flipH = false; flipV = false; speed = 1f
            cuts = emptyList()   // [VID-5]
            crop = null   // [VID-10]
            ex = VideoExtras()   // [VID-3] [VID-4]
            startBar.progress = 0
            endBar.progress = n
            strip.startPos = 0
            strip.endPos = n
            strip.invalidate()
            if (live) { try { vv.seekTo(0) } catch (e: Throwable) { } } else loadFrame()
            refresh()
            applySpeed()
        }
        for (i in spBtns.indices) spBtns[i].setOnClickListener { speed = SPEEDS[i]; refresh(); applySpeed() }

        refresh()
        loadFrame()   // fotograma del inicio mientras el video aún no está listo (VED-1)

        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(match, wrap))
        val dlg = AlertDialog.Builder(act)
            .setTitle("Editar video")
            .setView(if (portrait) LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(fixedTop, LinearLayout.LayoutParams(match, wrap))
                addView(scroll, LinearLayout.LayoutParams(match, 0, 1f))
            } else scroll)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnDismissListener {
            gen++
            preview?.let { main.removeCallbacks(it) }
            stripAlive = false   // [VED-2] deja de cargar miniaturas
            playing = false   // se detiene la vista previa al cerrar
            tickRef?.let { main.removeCallbacks(it) }
            try { vv.stopPlayback() } catch (e: Throwable) { }
        }
        dlg.show()
        dlg.window?.setLayout(match, match)   // [VED-2 paso 3] pantalla grande (el fondo del diálogo no se toca, R14)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (!changed()) {
                Toast.makeText(app, "No cambiaste nada: elige un tramo, un giro o una velocidad", Toast.LENGTH_SHORT).show()
            } else {
                val s = startMs()
                val e = endMs()
                val r = rot
                val fh = flipH
                val fv = flipV
                val sp = speed
                val xs = ex
                val cs = cuts   // [VID-5] [VID-5b]
                val cr = crop   // [VID-10]
                dlg.dismiss()
                start(act, uri, name, m, s, e, r, fh, fv, sp, xs, cs, cr)
            }
        }
    }

    // ------------------------------------------------------------ [VID-5] Quitar un tramo

    /** Las piezas del mismo video que quedan entre los tramos quitados, cada una con sus efectos propios (los de audio guardan estado y no se comparten). */
    private fun cutComposition(uri: Uri, m: VideoReduce.Meta, startMs: Long, endMs: Long, cutList: List<Pair<Long, Long>>,
                               rotCw: Int, flipH: Boolean, flipV: Boolean, speed: Float, ex: VideoExtras, outMs: Long, crop: FloatArray? = null): Composition {
        fun piece(a: Long, b: Long): EditedMediaItem {
            val v = ArrayList<Effect>()
            if (crop != null) v.add(cropEffect(crop))   // [VID-10] primero: se mide sobre el cuadro original
            if (flipH || flipV) {
                v.add(ScaleAndRotateTransformation.Builder()
                    .setScale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
                    .build())
            }
            if (rotCw != 0) {
                v.add(ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(((360 - rotCw) % 360).toFloat())
                    .build())
            }
            val au = ArrayList<AudioProcessor>()
            au.addAll(VideoExtras.gain(ex.origVol))   // [AUD-4] volumen del sonido original
            if (speed != 1f) {
                v.add(SpeedChangeEffect(speed))
                val sonic = SonicAudioProcessor()
                sonic.setSpeed(speed)
                sonic.setPitch(1f)
                au.add(sonic)
            }
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(a)
                .setEndPositionMs(b)
                .build()
            val mi = MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build()
            val pb = EditedMediaItem.Builder(mi).setEffects(Effects(au, v))
            if (ex.origVol <= 0 && ex.hasMusic) pb.setRemoveAudio(true)   // [AUD-4] sin sonido original: solo suena la música
            return pb.build()
        }
        val items = ArrayList<EditedMediaItem>()
        var from = startMs   // [VID-5b] de cada tramo quitado al siguiente
        for (c in cutList) {
            if (c.first - from >= 100L) items.add(piece(from, c.first))
            from = c.second
        }
        if (endMs - from >= 100L) items.add(piece(from, endMs))
        val cb: Composition.Builder
        if (ex.hasMusic) {   // [AUD-4] segunda secuencia solo de audio: la música, cortada a lo que dura el resultado; Media3 mezcla las dos
            val mclip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(0L)
                .setEndPositionMs(maxOf(1000L, outMs))
                .build()
            val mitem = MediaItem.Builder().setUri(ex.music ?: android.net.Uri.EMPTY).setClippingConfiguration(mclip).build()
            val medited = EditedMediaItem.Builder(mitem)
                .setRemoveVideo(true)
                .setEffects(Effects(ArrayList<AudioProcessor>(VideoExtras.gain(ex.musicVol)), ArrayList<Effect>()))
                .build()
            cb = Composition.Builder(EditedMediaItemSequence(items), EditedMediaItemSequence(listOf(medited)))
        } else {
            cb = Composition.Builder(EditedMediaItemSequence(items))
        }
        if (ex.any) {   // texto, logo y fundidos sobre el resultado ya unido (tiempo de salida: velocidad 1)
            val upright = rotCw % 180 == 0
            val cs = if (crop != null) cropSize(m, crop) else Pair(m.w, m.h)   // [VID-10] el texto y el logo se miden sobre el cuadro ya recortado
            cb.setEffects(Effects(
                VideoExtras.audioEffects(ex, outMs, 1f),
                VideoExtras.videoEffects(ex, if (upright) cs.first else cs.second, if (upright) cs.second else cs.first, outMs, 1f)
            ))
        }
        return cb.build()
    }

    /** Junta el tramo nuevo [a]–[b] con los que ya había: los que se tocan, o dejan menos de 0.3 s entre ellos, pasan a ser uno solo. */
    private fun addCut(old: List<Pair<Long, Long>>, a: Long, b: Long): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        var na = a
        var nb = b
        for (c in old.sortedBy { it.first }) {
            if (c.second + 300L < na || c.first - 300L > nb) out.add(c)
            else { na = minOf(na, c.first); nb = maxOf(nb, c.second) }
        }
        out.add(Pair(na, nb))
        return out.sortedBy { it.first }
    }

    /** Ventana para elegir un tramo a quitar: «desde» y «hasta» dentro del recorte (décimas de segundo, mínimo 0.5 s a cada lado). [cuts] son los que ya había. */
    private fun askCut(act: Activity, startMs: Long, endMs: Long, hereMs: Long, cuts: List<Pair<Long, Long>>, onDone: (List<Pair<Long, Long>>) -> Unit) {
        val tot = ((endMs - startMs) / 100L).toInt()
        val edge = (MIN_SPAN_MS / 100L).toInt()   // lo que queda a cada lado
        val gap = 3                                // lo mínimo que se quita (0.3 s)
        if (tot < edge * 2 + gap) {
            Toast.makeText(act.applicationContext, "El tramo es muy corto para quitar algo del medio", Toast.LENGTH_SHORT).show()
            return
        }
        val accent = Themes.accentNow(act)   // [PULIDO-DIALOGOS-1] barras y botones con el color de acento
        val tint = android.content.res.ColorStateList.valueOf(accent)
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        var a = ((hereMs - startMs) / 100L).toInt().coerceIn(edge, tot - edge - gap)
        var b = minOf(a + 20, tot - edge)
        b = b.coerceIn(a + gap, tot - edge)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(4))
        val info = TextView(act)
        info.textSize = Tipo.SECUNDARIO
        val aLb = TextView(act)
        aLb.textSize = Tipo.SECUNDARIO
        val aBar = SeekBar(act)
        aBar.max = tot
        aBar.progressTintList = tint
        aBar.thumbTintList = tint
        val bLb = TextView(act)
        bLb.textSize = Tipo.SECUNDARIO
        val bBar = SeekBar(act)
        bBar.max = tot
        bBar.progressTintList = tint
        bBar.thumbTintList = tint
        var busy = false
        fun paint() {
            busy = true
            aBar.progress = a
            bBar.progress = b
            busy = false
            aLb.text = "Desde: " + fmt(startMs + a * 100L)
            bLb.text = "Hasta: " + fmt(startMs + b * 100L)
            info.text = "Se quita lo que va de " + fmt(startMs + a * 100L) + " a " + fmt(startMs + b * 100L) + " (" + fmt((b - a) * 100L) + "). Lo de antes y lo de después se unen." +
                (if (cuts.isNotEmpty()) "\nYa hay " + cuts.size + (if (cuts.size == 1) " tramo quitado" else " tramos quitados") + " (en rojo en la tira)." else "")
        }
        aBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (busy || !fromUser) return
                a = p.coerceIn(edge, tot - edge - gap)
                if (b < a + gap) b = a + gap
                paint()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { }
            override fun onStopTrackingTouch(sb: SeekBar?) { }
        })
        bBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (busy || !fromUser) return
                b = p.coerceIn(edge + gap, tot - edge)
                if (a > b - gap) a = maxOf(edge, b - gap)
                paint()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { }
            override fun onStopTrackingTouch(sb: SeekBar?) { }
        })
        box.addView(info, LinearLayout.LayoutParams(match, wrap))
        box.addView(aLb, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(12) })
        box.addView(aBar, LinearLayout.LayoutParams(match, wrap))
        box.addView(bLb, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        box.addView(bBar, LinearLayout.LayoutParams(match, wrap))
        paint()
        val dlgB = AlertDialog.Builder(act)
            .setTitle("Quitar un tramo")
            .setView(box)
            .setPositiveButton("Quitar", null)
            .setNegativeButton("Cancelar", null)
        if (cuts.isNotEmpty()) dlgB.setNeutralButton("Ver los quitados", null)
        val d = dlgB.create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent)
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            d.dismiss()
            onDone(addCut(cuts, startMs + a * 100L, startMs + b * 100L))
        }
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            d.dismiss()
            askCutList(act, cuts, onDone)
        }
    }

    /** [VID-5b] Los tramos ya quitados: tocar uno lo devuelve al video; la primera fila los devuelve todos. */
    private fun askCutList(act: Activity, cuts: List<Pair<Long, Long>>, onDone: (List<Pair<Long, Long>>) -> Unit) {
        val labels = ArrayList<String>()
        labels.add("Devolver todos al video")
        for (c in cuts) labels.add("Devolver " + fmt(c.first) + " a " + fmt(c.second) + " (" + fmt(c.second - c.first) + ")")
        val d = AlertDialog.Builder(act)
            .setTitle("Tramos quitados")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) onDone(emptyList())
                else onDone(cuts.filterIndexed { i, _ -> i != which - 1 })
            }
            .setNegativeButton("Cerrar", null)
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Themes.accentNow(act))
    }

    // ------------------------------------------------------------ Trabajo

    // ------------------------------------------------------------ [VID-10] Recortar el encuadre

    /** Tamaño (par) que queda tras quitar las fracciones [izq, arriba, der, abajo] del cuadro original. */
    private fun cropSize(m: VideoReduce.Meta, c: FloatArray): Pair<Int, Int> {
        val w = (((1f - c[0] - c[2]) * m.w).toInt() / 2 * 2).coerceAtLeast(16)
        val h = (((1f - c[1] - c[3]) * m.h).toInt() / 2 * 2).coerceAtLeast(16)
        return Pair(w, h)
    }

    /** Efecto de Media3 (coordenadas de -1 a 1: izquierda, derecha, abajo, arriba). */
    private fun cropEffect(c: FloatArray): Effect = Crop(-1f + 2f * c[0], 1f - 2f * c[2], -1f + 2f * c[3], 1f - 2f * c[1])

    /** Diálogo del encuadre: fotograma con lo quitado oscurecido, proporciones y cuatro deslizadores (0 a 60 % por lado). */
    private fun askCrop(act: Activity, uri: Uri, m: VideoReduce.Meta, atMs: Long, cur: FloatArray?, onDone: (FloatArray?) -> Unit) {
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val accent = Themes.accentNow(act)
        val c = cur?.copyOf() ?: floatArrayOf(0f, 0f, 0f, 0f)
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))
        val pv = CropPreview(act)
        pv.c = c
        val ph = minOf((act.resources.displayMetrics.heightPixels * 0.34f).toInt(), dp(300))
        box.addView(pv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ph))
        val info = TextView(act)
        info.textSize = Tipo.SECUNDARIO
        box.addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val names = arrayOf("Quitar a la izquierda", "Quitar arriba", "Quitar a la derecha", "Quitar abajo")
        val bars = ArrayList<SeekBar>()
        val labels = ArrayList<TextView>()
        var busy = false
        fun sync() {
            busy = true
            for (i in 0..3) {
                bars[i].progress = Math.round(c[i] * 100f)
                labels[i].text = names[i] + ": " + Math.round(c[i] * 100f) + " %"
            }
            busy = false
            val sz = cropSize(m, c)
            info.text = "Queda de " + sz.first + " × " + sz.second + " px" + (if (c.all { it <= 0.001f }) " (sin recorte)" else "")
            pv.invalidate()
        }
        fun setRatio(rw: Int, rh: Int) {   // centrado, lo más grande que cabe
            val target = rw.toFloat() / rh.toFloat()
            val src = m.w.toFloat() / m.h.toFloat()
            if (target < src) {
                val k = target / src
                c[0] = (1f - k) / 2f; c[2] = (1f - k) / 2f; c[1] = 0f; c[3] = 0f
            } else {
                val k = src / target
                c[1] = (1f - k) / 2f; c[3] = (1f - k) / 2f; c[0] = 0f; c[2] = 0f
            }
            sync()
        }
        val presets = LinearLayout(act)
        presets.orientation = LinearLayout.HORIZONTAL
        fun chip(label: String, onTap: () -> Unit) {
            val t = TextView(act)
            t.text = label
            t.textSize = Tipo.SECUNDARIO
            t.gravity = Gravity.CENTER
            t.setTextColor(accent)
            t.setPadding(0, dp(10), 0, dp(10))
            t.isClickable = true
            t.setOnClickListener { onTap() }
            presets.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        chip("Libre") { for (i in 0..3) c[i] = 0f; sync() }
        chip("1:1") { setRatio(1, 1) }
        chip("16:9") { setRatio(16, 9) }
        chip("9:16") { setRatio(9, 16) }
        chip("4:3") { setRatio(4, 3) }
        box.addView(presets, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        for (i in 0..3) {
            val lb = TextView(act)
            lb.textSize = Tipo.METADATO
            labels.add(lb)
            box.addView(lb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            val sb = SeekBar(act)
            sb.max = 60
            sb.progressTintList = android.content.res.ColorStateList.valueOf(accent)
            sb.thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (busy || !fromUser) return
                    val opp = if (i < 2) i + 2 else i - 2   // izq↔der y arriba↔abajo: siempre queda al menos el 20 %
                    c[i] = minOf(p / 100f, 0.8f - c[opp])
                    sync()
                }
                override fun onStartTrackingTouch(s: SeekBar?) { }
                override fun onStopTrackingTouch(s: SeekBar?) { }
            })
            bars.add(sb)
            box.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        sync()
        thread {   // el fotograma del inicio del tramo, sin girar ni voltear
            val bmp = frameAt(act.applicationContext, uri, atMs * 1000L, m)
            Handler(Looper.getMainLooper()).post { if (bmp != null && !act.isFinishing && !act.isDestroyed) { pv.bmp = bmp; pv.invalidate() } }
        }
        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dlg = AlertDialog.Builder(act)
            .setTitle("Recortar el encuadre")
            .setView(scroll)
            .setPositiveButton("Aplicar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(accent)
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(accent)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            dlg.dismiss()
            onDone(if (c.all { it <= 0.001f }) null else c)
        }
    }

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            Toast.makeText(app, "Edición cancelada", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🎬", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "🎬 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🎬 No se pudo editar", message, null)
            Toast.makeText(app, "No se pudo editar: $message", Toast.LENGTH_LONG).show()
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
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (editado).mp4", "video/mp4")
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

    private fun start(act: Activity, uri: Uri, name: String, m: VideoReduce.Meta, startMs: Long, endMs: Long,
                      rotCw: Int, flipH: Boolean, flipV: Boolean, speed: Float, ex: VideoExtras = VideoExtras(),
                      cuts: List<Pair<Long, Long>> = emptyList(), crop: FloatArray? = null) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🎬 Editar video"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else AlertDialog.Builder(act)
            .setTitle("Editar video")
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
        val tmp = File(app.cacheDir, "castv_editar.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        try {
            // Efectos de video, en este orden: volteo, giro y velocidad
            val videoEffects = ArrayList<Effect>()
            if (crop != null) videoEffects.add(cropEffect(crop))   // [VID-10] primero: se mide sobre el cuadro original
            if (flipH || flipV) {
                videoEffects.add(ScaleAndRotateTransformation.Builder()
                    .setScale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
                    .build())
            }
            if (rotCw != 0) {   // Media3 gira en sentido contrario al reloj
                videoEffects.add(ScaleAndRotateTransformation.Builder()
                    .setRotationDegrees(((360 - rotCw) % 360).toFloat())
                    .build())
            }
            // [VID-3] [VID-4] texto y fundido, ya con el giro puesto y antes de la velocidad (tiempo del video original)
            val upright = rotCw % 180 == 0
            val cutList = cuts.filter { it.first > startMs && it.second > it.first && it.second < endMs }.sortedBy { it.first }   // [VID-5] [VID-5b]
            val hasCut = cutList.isNotEmpty() || ex.hasMusic   // [AUD-4] con música también se usa la Composition (las piezas y la secuencia de música)
            val keptMs = (endMs - startMs) - cutList.sumOf { it.second - it.first }
            val outMs = (keptMs / speed).toLong()
            val csz = if (crop != null) cropSize(m, crop) else Pair(m.w, m.h)   // [VID-10]
            if (!hasCut) videoEffects.addAll(VideoExtras.videoEffects(ex, if (upright) csz.first else csz.second, if (upright) csz.second else csz.first, outMs, speed))
            val audioEffects = ArrayList<AudioProcessor>()
            if (!hasCut) audioEffects.addAll(VideoExtras.gain(ex.origVol))   // [AUD-4]
            if (!hasCut) audioEffects.addAll(VideoExtras.audioEffects(ex, outMs, speed))
            if (speed != 1f) {
                videoEffects.add(SpeedChangeEffect(speed))
                val sonic = SonicAudioProcessor()
                sonic.setSpeed(speed)
                sonic.setPitch(1f)
                audioEffects.add(sonic)
            }
            val clip = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(startMs)
                .setEndPositionMs(endMs)
                .build()
            val item = MediaItem.Builder().setUri(uri).setClippingConfiguration(clip).build()
            val edited = EditedMediaItem.Builder(item)
                .setEffects(Effects(audioEffects, videoEffects))
                .build()
            // [VID-5] con tramo quitado se exporta una Composition de dos piezas (efectos nuevos por pieza)
            val cutComp: Composition? = if (hasCut) cutComposition(uri, m, startMs, endMs, cutList, rotCw, flipH, flipV, speed, ex, outMs, crop) else null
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
                        val text = "Editando… ${holder.progress} %"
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
            if (cutComp != null) transformer.start(cutComp, tmp.absolutePath) else transformer.start(edited, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }
}

/** [VED-2] Tira de miniaturas con dos asas (inicio y fin) para elegir el tramo. Las posiciones van en décimas de segundo. */
private class TrimStrip(ctx: Context, private val n: Int, private val minSpan: Int) : View(ctx) {
    private val dens = ctx.resources.displayMetrics.density
    private val handleW = 18f * dens
    var thumbs: Array<Bitmap?> = arrayOfNulls(0)
    var startPos = 0
    var endPos = n
    var playPos = -1
    var cuts: List<IntArray> = emptyList()   // [VID-5b] tramos quitados, en décimas de segundo (se pintan en rojo)
    var onStart: ((Int) -> Unit)? = null
    var onEnd: ((Int) -> Unit)? = null
    private var drag = 0   // 0 nada, 1 asa de inicio, 2 asa de fin
    private val bg = Paint().apply { color = Color.argb(60, 255, 255, 255) }
    private val dim = Paint().apply { color = Color.argb(150, 0, 0, 0) }
    private val cutPaint = Paint().apply { color = Color.argb(185, 220, 50, 50) }   // [VID-5b]
    private val edge = Paint().apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f * dens; isAntiAlias = true }
    private val fill = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL; isAntiAlias = true }
    private val grip = Paint().apply { color = Color.argb(200, 40, 40, 40); strokeWidth = 2f * dens; isAntiAlias = true }
    private val head = Paint().apply { color = Color.WHITE; strokeWidth = 2f * dens }
    private val srcR = Rect()
    private val dstR = RectF()

    private fun trackW(): Float = maxOf(1f, width - 2f * handleW)
    private fun xOf(p: Int): Float = handleW + trackW() * p / maxOf(1, n).toFloat()
    private fun posOf(x: Float): Int = (((x - handleW) / trackW()) * n).toInt().coerceIn(0, n)

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val tl = handleW
        val tw = trackW()
        c.drawRect(tl, 0f, tl + tw, h, bg)
        val cnt = thumbs.size
        for (i in 0 until cnt) {
            val b = thumbs[i] ?: continue
            val l = tl + tw * i / cnt
            val r = tl + tw * (i + 1) / cnt
            val scale = maxOf((r - l) / b.width, h / b.height)   // recorte centrado
            val sw = (r - l) / scale
            val sh = h / scale
            srcR.set(((b.width - sw) / 2f).toInt(), ((b.height - sh) / 2f).toInt(), ((b.width + sw) / 2f).toInt(), ((b.height + sh) / 2f).toInt())
            dstR.set(l, 0f, r, h)
            c.drawBitmap(b, srcR, dstR, null)
        }
        for (k in cuts) c.drawRect(xOf(k[0]), 0f, xOf(k[1]), h, cutPaint)   // [VID-5b]
        val xs = xOf(startPos)
        val xe = xOf(endPos)
        c.drawRect(tl, 0f, xs, h, dim)
        c.drawRect(xe, 0f, tl + tw, h, dim)
        c.drawRect(xs, 1.5f * dens, xe, h - 1.5f * dens, edge)
        if (playPos in startPos..endPos) {
            val x = xOf(playPos)
            c.drawLine(x, 0f, x, h, head)
        }
        dstR.set(xs - handleW, 0f, xs, h)
        c.drawRoundRect(dstR, 6f * dens, 6f * dens, fill)
        dstR.set(xe, 0f, xe + handleW, h)
        c.drawRoundRect(dstR, 6f * dens, 6f * dens, fill)
        c.drawLine(xs - handleW / 2f, h * 0.3f, xs - handleW / 2f, h * 0.7f, grip)
        c.drawLine(xe + handleW / 2f, h * 0.3f, xe + handleW / 2f, h * 0.7f, grip)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val dS = Math.abs(e.x - (xOf(startPos) - handleW / 2f))
                val dE = Math.abs(e.x - (xOf(endPos) + handleW / 2f))
                val reach = 40f * dens
                drag = if (dS <= dE && dS <= reach) 1 else if (dE <= reach) 2 else 0
                if (drag != 0) parent?.requestDisallowInterceptTouchEvent(true)   // dentro de un ScrollView
                return drag != 0
            }
            MotionEvent.ACTION_MOVE -> {
                if (drag == 1) {
                    val p = minOf(posOf(e.x + handleW / 2f), endPos - minSpan).coerceAtLeast(0)
                    if (p != startPos) { startPos = p; invalidate(); onStart?.invoke(p) }
                } else if (drag == 2) {
                    val p = maxOf(posOf(e.x - handleW / 2f), startPos + minSpan).coerceAtMost(n)
                    if (p != endPos) { endPos = p; invalidate(); onEnd?.invoke(p) }
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                drag = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
}

/** [VID-10] Fotograma con el recuadro del encuadre: lo que se quita queda oscurecido. */
private class CropPreview(ctx: Context) : View(ctx) {
    var bmp: Bitmap? = null
    var c: FloatArray = floatArrayOf(0f, 0f, 0f, 0f)   // izq, arriba, der, abajo (fracciones)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dst = RectF()

    override fun onDraw(cv: Canvas) {
        val b = bmp ?: return
        val s = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * s
        val h = b.height * s
        val x0 = (width - w) / 2f
        val y0 = (height - h) / 2f
        dst.set(x0, y0, x0 + w, y0 + h)
        cv.drawBitmap(b, null, dst, null)
        val l = x0 + c[0] * w
        val t = y0 + c[1] * h
        val r = x0 + w - c[2] * w
        val bt = y0 + h - c[3] * h
        p.style = Paint.Style.FILL
        p.color = Color.argb(150, 0, 0, 0)
        cv.drawRect(x0, y0, x0 + w, t, p)
        cv.drawRect(x0, bt, x0 + w, y0 + h, p)
        cv.drawRect(x0, t, l, bt, p)
        cv.drawRect(r, t, x0 + w, bt, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f * resources.displayMetrics.density
        p.color = Color.WHITE
        cv.drawRect(l, t, r, bt, p)
    }
}
