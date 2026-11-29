package com.castv.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * [BARRAS-1] Barras que se mueven mientras suena algo (adorno del panel expandido del reproductor).
 * Son simuladas: no leen el audio, así que no piden ningún permiso. Solo se animan si la vista se ve y algo suena;
 * al pausar bajan suavemente y la animación se detiene (no gasta batería con el panel cerrado).
 */
class EqBars @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    var color: Int = 0xFFFFFFFF.toInt()
        set(v) { field = v; paint.color = v; invalidate() }
    var playing: Boolean = false
        set(v) { field = v; sync() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = this@EqBars.color }
    private val rect = RectF()
    private val density = ctx.resources.displayMetrics.density
    private val count = 28
    private var anim: ValueAnimator? = null
    private var amp = 0f      // 0 = barras bajas, 1 = a pleno
    private var clock = 0f    // segundos corridos (solo para el movimiento)

    private fun wanted(): Boolean = isShown && (playing || amp > 0.02f)

    private fun sync() {
        if (wanted()) start() else stop()
    }

    private fun start() {
        if (anim != null) return
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 1000L
        a.repeatCount = ValueAnimator.INFINITE
        a.interpolator = LinearInterpolator()
        var last = System.nanoTime()
        a.addUpdateListener {
            val now = System.nanoTime()
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
            last = now
            clock += dt
            val target = if (playing) 1f else 0f
            amp += (target - amp) * (dt * 6f).coerceAtMost(1f)
            invalidate()
            if (!playing && amp < 0.02f) { amp = 0f; stop() }
        }
        anim = a
        a.start()
    }

    private fun stop() {
        anim?.cancel()
        anim = null
        invalidate()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        sync()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        sync()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        sync()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val slot = w / count
        val bar = slot * 0.6f
        val minH = 3f * density
        val cy = h / 2f
        for (i in 0 until count) {
            // dos ondas con velocidades y desfases distintos por barra: parece música, pero es siempre igual de barata
            val a = sin(2.0 * PI * (clock * (0.9f + (i % 5) * 0.37f) + i * 0.173)).toFloat()
            val b = sin(2.0 * PI * (clock * (1.7f + (i % 3) * 0.51f) + i * 0.311)).toFloat()
            val level = (0.55f * (a * 0.5f + 0.5f) + 0.45f * (b * 0.5f + 0.5f)).coerceIn(0f, 1f)
            val bh = minH + (h - minH) * level * amp
            val x = slot * i + (slot - bar) / 2f
            rect.set(x, cy - bh / 2f, x + bar, cy + bh / 2f)
            canvas.drawRoundRect(rect, bar / 2f, bar / 2f, paint)
        }
    }
}
