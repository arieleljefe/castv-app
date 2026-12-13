package com.castv.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList

/**
 * [TV-SUBS-2] Pega los subtítulos a la imagen del video (para la copia «Quemar y enviar», ver `TvConvert`). Un solo efecto de
 * superposición: en cada cuadro dibuja la línea que toca, en blanco con contorno negro, abajo y centrada. Usa dos bitmaps del
 * tamaño del cuadro que se alternan (así Media3 sube la textura nueva y no se pide memoria por cada línea).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object SubBurn {
    /** [cues] ya con el retraso aplicado; [w] × [h] es el tamaño del cuadro de salida. */
    fun effect(cues: List<TvSubs.Cue>, w: Int, h: Int): Effect =
        OverlayEffect(ImmutableList.of<TextureOverlay>(CueOverlay(cues.sortedBy { it.start }, w, h)))
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CueOverlay(private val cues: List<TvSubs.Cue>, private val w: Int, private val h: Int) : BitmapOverlay() {
    private var base = -1L
    private var bufs: Array<Bitmap>? = null
    private var cur = 0
    private var shown = -2

    /** Tiempo desde el primer cuadro que llega, en ms (igual que los demás efectos del editor). */
    private fun nowMs(us: Long): Long {
        if (base < 0L) base = us
        return (us - base) / 1000L
    }

    /** Línea que toca en el momento [t]; mira hasta 4 líneas atrás por si se pisan. -1 si ninguna. */
    private fun indexAt(t: Long): Int {
        var lo = 0
        var hi = cues.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].start <= t) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        var k = best
        var steps = 0
        while (k >= 0 && steps < 4) {
            if (t < cues[k].end) return k
            k--
            steps++
        }
        return -1
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        val i = indexAt(nowMs(presentationTimeUs))
        val b = bufs ?: arrayOf(
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888),
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)).also { bufs = it }
        if (i != shown) {
            shown = i
            cur = 1 - cur
            b[cur].eraseColor(Color.TRANSPARENT)
            if (i >= 0) draw(Canvas(b[cur]), cues[i].text)
        }
        return b[cur]
    }

    private fun draw(c: Canvas, text: String) {
        val px = minOf(w, h) * 0.05f
        val maxW = (w * 0.9f).toInt()
        val fill = TextPaint(Paint.ANTI_ALIAS_FLAG)
        fill.color = Color.WHITE
        fill.textSize = px
        fill.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val line = TextPaint(fill)
        line.style = Paint.Style.STROKE
        line.strokeWidth = maxOf(2f, px * 0.14f)
        line.strokeJoin = Paint.Join.ROUND
        line.color = Color.BLACK
        val back = StaticLayout.Builder.obtain(text, 0, text.length, line, maxW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val front = StaticLayout.Builder.obtain(text, 0, text.length, fill, maxW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        val x = (w - maxW) / 2f
        val y = maxOf(0f, h - h * 0.06f - back.height)
        c.save()
        c.translate(x, y)
        back.draw(c)
        front.draw(c)
        c.restore()
    }
}
