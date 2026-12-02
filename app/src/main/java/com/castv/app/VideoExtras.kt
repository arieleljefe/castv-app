package com.castv.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputFilter
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer

/**
 * [VID-3] [VID-4] Texto sobre el video y fundidos de entrada y salida para el Editor de video (VideoEdit).
 * Todo es propio y sin guardar nada: [VideoExtras] solo vive mientras el Editor está abierto.
 *  - Texto: una línea (hasta 40 letras) con contorno, arriba / centro / abajo, 3 tamaños, 4 colores, y «cuándo»
 *    (todo el video, primeros 3 s, primeros 5 s o últimos 5 s del resultado). Se dibuja en un bitmap del tamaño exacto del cuadro y se
 *    pone con OverlayEffect; fuera de su momento el bitmap se pinta con alfa 0.
 *  - Fundidos: entrada y salida de 1, 2 o 3 s. El video se oscurece con un RgbMatrix (matriz diagonal que cambia con el tiempo) y el sonido
 *    baja o sube con un AudioProcessor propio (PCM de 16 bits; si el audio viene en otro formato se deja pasar sin fundido).
 * Los tiempos de los efectos se miden desde el primer cuadro que llega (así no importa si Media3 empieza en 0 o en el inicio del tramo) y los
 * efectos van ANTES del de velocidad, es decir, en tiempo del video original: por eso los segundos del resultado se multiplican por la velocidad.
 */
data class VideoExtras(
    val text: String = "",
    val pos: Int = 2,        // 0 arriba, 1 centro, 2 abajo
    val size: Int = 1,       // 0 pequeño, 1 mediano, 2 grande
    val color: Int = 0,      // 0 blanco, 1 amarillo, 2 celeste, 3 negro
    val whenIdx: Int = 0,    // 0 todo, 1 primeros 3 s, 2 primeros 5 s, 3 últimos 5 s
    val fadeIn: Int = 0,     // segundos: 0, 1, 2 o 3
    val fadeOut: Int = 0
) {
    val hasText: Boolean get() = text.isNotBlank()
    val hasFade: Boolean get() = fadeIn > 0 || fadeOut > 0
    val any: Boolean get() = hasText || hasFade

    companion object {
        val POS = arrayOf("Arriba", "Centro", "Abajo")
        val SIZE = arrayOf("Pequeño", "Mediano", "Grande")
        val COLOR = arrayOf("Blanco", "Amarillo", "Celeste", "Negro")
        val WHEN = arrayOf("Todo el video", "Primeros 3 s", "Primeros 5 s", "Últimos 5 s")
        val FADE = arrayOf("Sin fundido", "1 segundo", "2 segundos", "3 segundos")
        private val COLORS = intArrayOf(Color.WHITE, Color.rgb(255, 214, 10), Color.rgb(100, 210, 255), Color.BLACK)
        private val SIZES = floatArrayOf(0.05f, 0.075f, 0.11f)   // alto del texto respecto al lado corto del cuadro

        // ------------------------------------------------------------ Diálogos

        private fun spinner(act: Activity, items: Array<String>, sel: Int): Spinner {
            val sp = Spinner(act)
            sp.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, items)
            sp.setSelection(sel)
            return sp
        }

        private fun labelled(act: Activity, label: String, sp: Spinner, box: LinearLayout) {
            val dp = act.resources.displayMetrics.density
            val t = TextView(act)
            t.text = label
            t.textSize = 14f
            box.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (10 * dp).toInt() })
            box.addView(sp, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        /** [VID-3] Pide el texto y cómo se ve; entrega el resultado (con texto vacío = sin texto). Cancelar no cambia nada. */
        fun askText(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val et = EditText(act)
            et.setText(cur.text)
            et.setSingleLine(true)
            et.hint = "Texto (hasta 40 letras)"
            et.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(40))
            et.setSelection(et.text.length)
            box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val sPos = spinner(act, POS, cur.pos)
            val sSize = spinner(act, SIZE, cur.size)
            val sCol = spinner(act, COLOR, cur.color)
            val sWhen = spinner(act, WHEN, cur.whenIdx)
            labelled(act, "Posición", sPos, box)
            labelled(act, "Tamaño", sSize, box)
            labelled(act, "Color", sCol, box)
            labelled(act, "Cuándo se ve", sWhen, box)
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val b = AlertDialog.Builder(act)
                .setTitle("Texto sobre el video")
                .setView(sc)
                .setPositiveButton("Poner") { _, _ ->
                    done(cur.copy(text = et.text.toString().trim(), pos = sPos.selectedItemPosition, size = sSize.selectedItemPosition,
                        color = sCol.selectedItemPosition, whenIdx = sWhen.selectedItemPosition))
                }
                .setNegativeButton("Cancelar", null)
            if (cur.hasText) b.setNeutralButton("Quitar texto") { _, _ -> done(cur.copy(text = "")) }
            val dlg = b.create()
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            et.requestFocus()
        }

        /** [VID-4] Pide el fundido de entrada y el de salida. Cancelar no cambia nada. */
        fun askFade(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val sIn = spinner(act, FADE, cur.fadeIn.coerceIn(0, 3))
            val sOut = spinner(act, FADE, cur.fadeOut.coerceIn(0, 3))
            labelled(act, "Al empezar (de negro y sin sonido a normal)", sIn, box)
            labelled(act, "Al terminar (a negro y sin sonido)", sOut, box)
            AlertDialog.Builder(act)
                .setTitle("Fundidos")
                .setView(box)
                .setPositiveButton("Listo") { _, _ ->
                    done(cur.copy(fadeIn = sIn.selectedItemPosition, fadeOut = sOut.selectedItemPosition))
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        // ------------------------------------------------------------ Efectos para Media3

        /** Dibuja el texto en un bitmap transparente del tamaño del cuadro final (ancho × alto ya con el giro). */
        private fun renderText(ex: VideoExtras, w: Int, h: Int): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            fill.color = COLORS[ex.color.coerceIn(0, 3)]
            fill.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fill.textAlign = Paint.Align.CENTER
            var px = minOf(w, h) * SIZES[ex.size.coerceIn(0, 2)]
            fill.textSize = px
            val maxW = w * 0.9f
            val tw = fill.measureText(ex.text)
            if (tw > maxW) { px = px * maxW / tw; fill.textSize = px }   // nunca se sale del cuadro
            val line = Paint(fill)
            line.style = Paint.Style.STROKE
            line.strokeWidth = maxOf(2f, px * 0.14f)
            line.strokeJoin = Paint.Join.ROUND
            line.color = if (ex.color == 3) Color.WHITE else Color.BLACK
            val cx = w / 2f
            val fm = fill.fontMetrics
            val textH = fm.descent - fm.ascent
            val margin = h * 0.06f
            val top = when (ex.pos) {
                0 -> margin
                1 -> (h - textH) / 2f
                else -> h - margin - textH
            }
            val baseline = top - fm.ascent
            c.drawText(ex.text, cx, baseline, line)
            c.drawText(ex.text, cx, baseline, fill)
            return bmp
        }

        private fun clampFade(sec: Int, outMs: Long): Long = minOf(sec * 1000L, outMs / 2L).coerceAtLeast(0L)

        /**
         * Efectos de video: texto y fundido, en este orden, para ponerlos después del giro y antes del cambio de velocidad.
         * [w] × [h] es el tamaño del cuadro ya girado; [outMs] la duración del resultado; [speed] la velocidad elegida.
         */
        fun videoEffects(ex: VideoExtras, w: Int, h: Int, outMs: Long, speed: Float): List<Effect> {
            val list = ArrayList<Effect>()
            if (ex.hasText) {
                val fromOut = when (ex.whenIdx) {
                    3 -> maxOf(0L, outMs - 5000L)
                    else -> 0L
                }
                val toUs = when (ex.whenIdx) {
                    1 -> (3000f * speed * 1000f).toLong()
                    2 -> (5000f * speed * 1000f).toLong()
                    else -> Long.MAX_VALUE
                }
                val fromUs = (fromOut * speed * 1000f).toLong()
                val overlay = TextTimed(renderText(ex, w, h), fromUs, toUs)
                list.add(OverlayEffect(ImmutableList.of<TextureOverlay>(overlay)))
            }
            if (ex.hasFade) {
                val inUs = (clampFade(ex.fadeIn, outMs) * speed * 1000f).toLong()
                val outUs = (clampFade(ex.fadeOut, outMs) * speed * 1000f).toLong()
                val totalUs = (outMs * speed * 1000f).toLong()
                list.add(FadeMatrix(inUs, outUs, totalUs))
            }
            return list
        }

        /** Efectos de audio: el fundido (va antes del de velocidad). Vacío si no hay fundido. */
        fun audioEffects(ex: VideoExtras, outMs: Long, speed: Float): List<AudioProcessor> {
            val list = ArrayList<AudioProcessor>()
            if (ex.hasFade) {
                val inMs = (clampFade(ex.fadeIn, outMs) * speed).toLong()
                val outF = (clampFade(ex.fadeOut, outMs) * speed).toLong()
                val total = (outMs * speed).toLong()
                list.add(FadeAudio(inMs, outF, total))
            }
            return list
        }
    }
}

/** [VID-3] Bitmap del tamaño del cuadro que se ve solo entre [fromUs] y [toUs] (tiempo del video, desde el primer cuadro). */
@androidx.annotation.OptIn(UnstableApi::class)
private class TextTimed(private val bmp: Bitmap, private val fromUs: Long, private val toUs: Long) : BitmapOverlay() {
    private var base = -1L

    private fun rel(us: Long): Long {
        if (base < 0L) base = us
        return us - base
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        rel(presentationTimeUs)
        return bmp
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val t = rel(presentationTimeUs)
        val on = t >= fromUs && t < toUs
        return OverlaySettings.Builder().setAlphaScale(if (on) 1f else 0f).build()
    }
}

/** [VID-4] Oscurece el cuadro: 0 = negro, 1 = normal. Sube durante [inUs] al empezar y baja durante [outUs] antes de [totalUs]. */
@androidx.annotation.OptIn(UnstableApi::class)
private class FadeMatrix(private val inUs: Long, private val outUs: Long, private val totalUs: Long) : RgbMatrix {
    private var base = -1L

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        if (base < 0L) base = presentationTimeUs
        val t = presentationTimeUs - base
        var g = 1f
        if (inUs > 0L) g = minOf(g, (t.toFloat() / inUs.toFloat()).coerceIn(0f, 1f))
        if (outUs > 0L) g = minOf(g, ((totalUs - t).toFloat() / outUs.toFloat()).coerceIn(0f, 1f))
        return floatArrayOf(
            g, 0f, 0f, 0f,
            0f, g, 0f, 0f,
            0f, 0f, g, 0f,
            0f, 0f, 0f, 1f
        )
    }
}

/** [VID-4] Sube el volumen al empezar y lo baja al terminar (PCM de 16 bits). Las duraciones van en ms de audio ya sin cambio de velocidad. */
@androidx.annotation.OptIn(UnstableApi::class)
private class FadeAudio(private val inMs: Long, private val outMs: Long, private val totalMs: Long) : BaseAudioProcessor() {
    private var pos = 0L        // cuadros de audio ya procesados
    private var inF = 0L
    private var outF = 0L
    private var totF = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET   // otro formato: pasa sin fundido
        val r = inputAudioFormat.sampleRate.toLong()
        inF = inMs * r / 1000L
        outF = outMs * r / 1000L
        totF = totalMs * r / 1000L
        return inputAudioFormat
    }

    override fun onFlush() {
        pos = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val ch = maxOf(1, inputAudioFormat.channelCount)
        val frameBytes = 2 * ch
        val out = replaceOutputBuffer(remaining)
        var n = inputBuffer.position()
        val end = inputBuffer.limit()
        while (n + frameBytes <= end) {
            var g = 1.0
            if (inF > 0L) g = minOf(g, pos.toDouble() / inF.toDouble())
            if (outF > 0L) g = minOf(g, (totF - pos).toDouble() / outF.toDouble())
            if (g < 0.0) g = 0.0
            for (k in 0 until ch) {
                val s = inputBuffer.getShort(n + 2 * k).toInt()
                out.putShort((s * g).toInt().toShort())
            }
            n += frameBytes
            pos++
        }
        inputBuffer.position(end)
        out.flip()
    }
}
