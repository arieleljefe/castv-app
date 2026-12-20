package com.castv.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

/**
 * [GRABAR-LINEA-1] Barra de 24 horas de un día: cada grabación es una franja con el color de acento sobre una pista
 * translúcida (receta de [Tarjeta], R14). Tocar la barra avisa del segundo del día tocado (0 a 86399) por [alTocar].
 */
class LineaTiempoView(ctx: Context) : View(ctx) {
    private var segs: List<Pair<Int, Int>> = emptyList()
    var alTocar: ((Int) -> Unit)? = null

    private val d = ctx.resources.displayMetrics.density
    private val pista = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG)
    private val franja = Paint(Paint.ANTI_ALIAS_FLAG)
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        contentDescription = "Línea de tiempo del día. Toca una hora para ver su grabación"
        pista.style = Paint.Style.FILL
        pista.color = Tarjeta.rellenoColor(ctx)
        borde.style = Paint.Style.STROKE
        borde.strokeWidth = d.coerceAtLeast(1f)
        borde.color = Tarjeta.bordeColor(ctx)
        franja.style = Paint.Style.FILL
        franja.color = Themes.accentNow(ctx) or 0xFF000000.toInt()
        texto.color = ContextCompat.getColor(ctx, R.color.vlc_muted)
        texto.textSize = 11f * d
    }

    /** Pone las franjas del día: (segundo en que empieza, segundo en que acaba). */
    fun datos(nuevos: List<Pair<Int, Int>>) {
        segs = nuevos
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val rotulo = 16f * d
        val alto = h - rotulo - 4f * d
        if (w <= 0f || alto <= 0f) return
        canvas.drawRoundRect(0f, 0f, w, alto, 8f * d, 8f * d, pista)
        for (hh in intArrayOf(6, 12, 18)) {
            val x = w * hh / 24f
            canvas.drawLine(x, 0f, x, alto, borde)
        }
        for ((a, b) in segs) {
            val x0 = w * a / 86400f
            var x1 = w * b / 86400f
            if (x1 - x0 < 2f * d) x1 = x0 + 2f * d
            canvas.drawRect(x0, 4f * d, x1, alto - 4f * d, franja)
        }
        canvas.drawRoundRect(0f, 0f, w, alto, 8f * d, 8f * d, borde)
        for (hh in intArrayOf(0, 6, 12, 18, 24)) {
            val et = String.format(java.util.Locale.ROOT, "%02d:00", hh)
            val x = w * hh / 24f
            texto.textAlign = if (hh == 0) Paint.Align.LEFT else if (hh == 24) Paint.Align.RIGHT else Paint.Align.CENTER
            canvas.drawText(et, x, h - 2f * d, texto)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val ancho = width.coerceAtLeast(1)
            val seg = ((e.x / ancho) * 86400f).toInt().coerceIn(0, 86399)
            performClick()
            alTocar?.invoke(seg)
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
