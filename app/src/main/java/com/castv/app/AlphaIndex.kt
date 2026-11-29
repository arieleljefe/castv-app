package com.castv.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/**
 * [INDICE-AZ-1] Tira de letras al borde de la lista (como el desplazamiento rápido de los contactos).
 * Solo dibuja las letras que hay y avisa de la que se toca; quien la usa mueve la lista.
 */
class AlphaIndex(ctx: Context) : View(ctx) {
    var letters: List<String> = emptyList()
        set(v) { field = v; active = -1; invalidate() }
    var accent: Int = 0xFFFFFFFF.toInt()
    var textColor: Int = 0xFF9AA0A6.toInt()
    /** Se llama con el número de la letra elegida y la letra. */
    var onPick: ((Int, String) -> Unit)? = null
    /** Se llama al soltar el dedo. */
    var onRelease: (() -> Unit)? = null

    private var active = -1
    private val density = ctx.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    override fun onDraw(canvas: Canvas) {
        val n = letters.size
        if (n == 0 || height == 0) return
        val cell = height.toFloat() / n
        paint.textSize = minOf(cell * 0.8f, 13f * density)
        for (i in 0 until n) {
            paint.color = if (i == active) accent else textColor
            val y = cell * i + cell / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(letters[i], width / 2f, y, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val n = letters.size
        if (n == 0 || height == 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = (e.y / height * n).toInt().coerceIn(0, n - 1)
                if (i != active) {
                    active = i
                    invalidate()
                    onPick?.invoke(i, letters[i])
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = -1
                invalidate()
                onRelease?.invoke()
            }
        }
        return true
    }
}
