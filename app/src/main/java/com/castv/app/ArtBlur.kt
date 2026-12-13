package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable

/**
 * [ARTE-DESENF-1] Fondo desenfocado detrás de la carátula grande del mini reproductor desplegado: en lugar de franjas a los
 * lados, se ve la misma carátula borrosa y oscurecida. Se hace con una copia diminuta de la imagen (al estirarla se ve borrosa),
 * sin librerías ni pedir memoria de más. Se activa en Ajustes › Interfaz › «Carátula con fondo desenfocado» (encendido por defecto).
 */
object ArtBlur {
    fun on(c: Context): Boolean = c.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("art_blur", true)

    /** Fondo para [src]: copia de ~16 px de ancho (en dos pasos, para que salga suave), recortada al centro y oscurecida. */
    fun backdrop(src: Bitmap): Drawable? {
        if (src.width < 8 || src.height < 8) return null
        return try {
            val mid = Bitmap.createScaledBitmap(src, 48, (48 * src.height / src.width).coerceIn(8, 96), true)
            val tiny = Bitmap.createScaledBitmap(mid, 16, (16 * mid.height / mid.width).coerceIn(4, 32), true)
            if (mid !== src) mid.recycle()
            BlurDrawable(tiny)
        } catch (e: Exception) {
            DebugLog.err("ARTE-DESENF", e)
            null
        }
    }

    private class BlurDrawable(private val bmp: Bitmap) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val dim = Paint().apply { color = Color.argb(110, 0, 0, 0) }
        private val from = Rect()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            // recorte centrado con la proporción del espacio
            val boxRatio = b.width().toFloat() / b.height()
            val imgRatio = bmp.width.toFloat() / bmp.height
            if (imgRatio > boxRatio) {
                val w = (bmp.height * boxRatio).toInt().coerceAtLeast(1)
                from.set((bmp.width - w) / 2, 0, (bmp.width + w) / 2, bmp.height)
            } else {
                val h = (bmp.width / boxRatio).toInt().coerceAtLeast(1)
                from.set(0, (bmp.height - h) / 2, bmp.width, (bmp.height + h) / 2)
            }
            canvas.drawBitmap(bmp, from, b, paint)
            canvas.drawRect(b, dim)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
