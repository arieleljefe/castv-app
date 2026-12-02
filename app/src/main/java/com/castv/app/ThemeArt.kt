package com.castv.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * [FONDO-ARTE-1] Fondos ilustrados propios de los temas de anime, dibujados con Canvas (sin archivos de imagen).
 * Sin personajes, logos ni marcas (R7). La semilla es fija, así que siempre salen igual.
 */
object ThemeArt {
    const val COUNT = 7
    val names = arrayOf("Sakura", "Neo Tokio", "Shonen", "Mecha", "Kawaii", "Samurái", "Bosque")

    fun drawable(id: Int): Drawable = ArtDrawable(id)

    private class ArtDrawable(private val id: Int) : Drawable() {
        private var cache: Bitmap? = null
        private var cw = 0
        private var ch = 0
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (w * h <= 400 * 400) {
                canvas.save()
                canvas.clipRect(b)
                canvas.translate(b.left.toFloat(), b.top.toFloat())
                paintArt(canvas, id, w.toFloat(), h.toFloat())
                canvas.restore()
                return
            }
            var bmp = cache
            if (bmp == null || cw != w || ch != h) {
                val sw = (w / 2).coerceAtLeast(1)
                val sh = (h / 2).coerceAtLeast(1)
                bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.scale(sw.toFloat() / w, sh.toFloat() / h)
                paintArt(c, id, w.toFloat(), h.toFloat())
                cache = bmp
                cw = w
                ch = h
            }
            bmp?.let { canvas.drawBitmap(it, null, Rect(b), paint) }
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    private fun col(rgb: Int, a: Int = 255): Int = (a shl 24) or (rgb and 0xFFFFFF)

    private fun fill(c: Canvas, w: Float, h: Float, top: Int, bottom: Int) {
        val p = Paint()
        p.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
    }

    private fun glow(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(x, y, r, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, p)
    }

    private fun dot(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        c.drawCircle(x, y, r, p)
    }

    private fun petal(c: Canvas, x: Float, y: Float, s: Float, rot: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        c.save()
        c.translate(x, y)
        c.rotate(rot)
        c.drawOval(RectF(-s, -s * 0.55f, s, s * 0.55f), p)
        c.restore()
    }

    private fun blossom(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        for (k in 0 until 5) {
            val a = (k * 2 * PI / 5).toFloat()
            petal(c, x + cos(a) * r * 0.6f, y + sin(a) * r * 0.6f, r * 0.62f, (a * 180f / PI.toFloat()), color)
        }
        dot(c, x, y, r * 0.22f, col(0xFDE68A))
    }

    private fun heart(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        val path = Path()
        path.moveTo(0f, s * 0.35f)
        path.cubicTo(-s * 1.1f, -s * 0.2f, -s * 0.5f, -s * 1.0f, 0f, -s * 0.35f)
        path.cubicTo(s * 0.5f, -s * 1.0f, s * 1.1f, -s * 0.2f, 0f, s * 0.35f)
        path.close()
        c.save()
        c.translate(x, y)
        c.drawPath(path, p)
        c.restore()
    }

    private fun star(c: Canvas, x: Float, y: Float, r: Float, rot: Float, color: Int, spikes: Int = 5, inner: Float = 0.45f) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        val path = Path()
        for (i in 0 until spikes * 2) {
            val rr = if (i % 2 == 0) r else r * inner
            val a = (i * PI / spikes).toFloat() - (PI / 2).toFloat()
            val px = cos(a) * rr
            val py = sin(a) * rr
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        c.save()
        c.translate(x, y)
        c.rotate(rot)
        c.drawPath(path, p)
        c.restore()
    }

    private fun paintArt(c: Canvas, id: Int, w: Float, h: Float) {
        val rnd = Random(1000L + id)
        when (id) {
            1 -> sakura(c, w, h, rnd)
            2 -> tokyo(c, w, h, rnd)
            3 -> shonen(c, w, h, rnd)
            4 -> mecha(c, w, h, rnd)
            5 -> kawaii(c, w, h, rnd)
            6 -> samurai(c, w, h, rnd)
            7 -> forest(c, w, h, rnd)
        }
    }

    private fun sakura(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0xFFE4EC), col(0xFFF9FB))
        val br = Paint(Paint.ANTI_ALIAS_FLAG)
        br.style = Paint.Style.STROKE
        br.strokeCap = Paint.Cap.ROUND
        br.color = col(0x7A4B4B)
        br.strokeWidth = w * 0.022f
        val path = Path()
        path.moveTo(w * 1.05f, h * 0.02f)
        path.cubicTo(w * 0.8f, h * 0.06f, w * 0.62f, h * 0.1f, w * 0.4f, h * 0.22f)
        c.drawPath(path, br)
        br.strokeWidth = w * 0.012f
        val p2 = Path()
        p2.moveTo(w * 0.78f, h * 0.07f)
        p2.quadTo(w * 0.7f, h * 0.17f, w * 0.6f, h * 0.2f)
        c.drawPath(p2, br)
        val pinks = intArrayOf(0xF9A8D4, 0xFBCFE8, 0xF472B6, 0xFDA4AF)
        for (i in 0 until 10) {
            val t = i / 9f
            val x = w * (1.0f - 0.62f * t)
            val y = h * (0.03f + 0.19f * t) + (rnd.nextFloat() - 0.5f) * h * 0.03f
            blossom(c, x, y, w * (0.028f + 0.02f * rnd.nextFloat()), col(pinks[rnd.nextInt(pinks.size)], 235))
        }
        for (i in 0 until 40) {
            petal(c, rnd.nextFloat() * w, rnd.nextFloat() * h, w * (0.012f + 0.014f * rnd.nextFloat()),
                rnd.nextFloat() * 360f, col(pinks[rnd.nextInt(pinks.size)], 140 + rnd.nextInt(90)))
        }
    }

    private fun tokyo(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0x070A1F), col(0x24104A))
        for (i in 0 until 45) {
            dot(c, rnd.nextFloat() * w, rnd.nextFloat() * h * 0.55f, w * (0.002f + 0.003f * rnd.nextFloat()), col(0xFFFFFF, 110 + rnd.nextInt(110)))
        }
        glow(c, w * 0.76f, h * 0.15f, w * 0.28f, col(0x7DD3FC, 90))
        dot(c, w * 0.76f, h * 0.15f, w * 0.075f, col(0xE0F2FE))
        val winColors = intArrayOf(0xFDE68A, 0x67E8F9, 0xF9A8D4)
        for (layer in 0..1) {
            var x = -w * 0.02f
            val base = Paint(Paint.ANTI_ALIAS_FLAG)
            base.color = if (layer == 0) col(0x141B4A) else col(0x0A0E2B)
            while (x < w) {
                val bw = w * (0.08f + 0.1f * rnd.nextFloat())
                val bh = h * (if (layer == 0) 0.2f + 0.22f * rnd.nextFloat() else 0.12f + 0.2f * rnd.nextFloat())
                c.drawRect(x, h - bh, x + bw - 1f, h, base)
                val wp = Paint(Paint.ANTI_ALIAS_FLAG)
                val ww = w * 0.012f
                val step = w * 0.028f
                var wy = h - bh + step
                while (wy < h - step) {
                    var wx = x + step * 0.5f
                    while (wx < x + bw - step) {
                        if (rnd.nextFloat() > 0.62f) {
                            wp.color = col(winColors[rnd.nextInt(winColors.size)], if (layer == 0) 90 else 200)
                            c.drawRect(wx, wy, wx + ww, wy + ww * 1.3f, wp)
                        }
                        wx += step
                    }
                    wy += step * 1.15f
                }
                if (layer == 1 && rnd.nextFloat() < 0.35f) {
                    val np = Paint(Paint.ANTI_ALIAS_FLAG)
                    np.color = if (rnd.nextBoolean()) col(0x22D3EE, 230) else col(0xF472B6, 230)
                    c.drawRect(x, h - bh, x + bw - 1f, h - bh + h * 0.004f, np)
                }
                x += bw
            }
        }
    }

    private fun shonen(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0x1A1C22), col(0x101216))
        val cx = w * 0.5f
        val cy = h * 0.36f
        glow(c, cx, cy, w * 0.7f, col(0xFB923C, 90))
        val lp = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 70) {
            val a = (rnd.nextFloat() * 2f * PI).toFloat()
            val r0 = w * (0.1f + 0.25f * rnd.nextFloat())
            val r1 = w + h
            val hw = 0.004f + 0.012f * rnd.nextFloat()
            val path = Path()
            path.moveTo(cx + cos(a) * r0, cy + sin(a) * r0)
            path.lineTo(cx + cos(a - hw) * r1, cy + sin(a - hw) * r1)
            path.lineTo(cx + cos(a + hw) * r1, cy + sin(a + hw) * r1)
            path.close()
            lp.color = if (rnd.nextBoolean()) col(0xFFFFFF, 18 + rnd.nextInt(28)) else col(0xFB923C, 40 + rnd.nextInt(40))
            c.drawPath(path, lp)
        }
        star(c, cx, cy, w * 0.14f, 8f, col(0xFDBA74, 70), 14, 0.5f)
        star(c, cx, cy, w * 0.07f, 0f, col(0xFFEDD5, 90), 10, 0.5f)
    }

    private fun mecha(c: Canvas, w: Float, h: Float, rnd: Random) {
        c.drawColor(col(0x101417))
        val gp = Paint()
        gp.color = col(0x1C262E)
        gp.strokeWidth = 1f
        val step = w / 10f
        var gx = 0f
        while (gx <= w) { c.drawLine(gx, 0f, gx, h, gp); gx += step }
        var gy = 0f
        while (gy <= h) { c.drawLine(0f, gy, w, gy, gp); gy += step }
        val fp = Paint(Paint.ANTI_ALIAS_FLAG)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG)
        sp.style = Paint.Style.STROKE
        sp.strokeWidth = w * 0.004f
        sp.color = col(0x2B3A46)
        fp.color = col(0x151C22)
        for (i in 0 until 7) {
            val pw = w * (0.2f + 0.3f * rnd.nextFloat())
            val ph = h * (0.04f + 0.07f * rnd.nextFloat())
            val px = rnd.nextFloat() * (w - pw)
            val py = h * 0.08f + rnd.nextFloat() * h * 0.78f
            val r = RectF(px, py, px + pw, py + ph)
            c.drawRoundRect(r, w * 0.01f, w * 0.01f, fp)
            c.drawRoundRect(r, w * 0.01f, w * 0.01f, sp)
        }
        for (i in 0 until 14) {
            val x = rnd.nextFloat() * w
            val y = rnd.nextFloat() * h
            glow(c, x, y, w * 0.03f, col(0xEF4444, 90))
            dot(c, x, y, w * 0.007f, col(0xEF4444, 230))
        }
        val lp = Paint()
        lp.color = col(0xEF4444, 200)
        c.drawRect(0f, h * 0.06f, w * 0.4f, h * 0.06f + h * 0.004f, lp)
        val hp = Paint(Paint.ANTI_ALIAS_FLAG)
        hp.color = col(0xEF4444, 150)
        val band = h * 0.035f
        val sw = band * 1.2f
        var sx = -band
        while (sx < w) {
            val path = Path()
            path.moveTo(sx, h)
            path.lineTo(sx + sw * 0.5f, h)
            path.lineTo(sx + sw * 0.5f + band, h - band)
            path.lineTo(sx + band, h - band)
            path.close()
            c.drawPath(path, hp)
            sx += sw
        }
    }

    private fun cloud(c: Canvas, x: Float, y: Float, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = col(0xFFFFFF, 205)
        c.drawCircle(x, y, s * 0.5f, p)
        c.drawCircle(x + s * 0.5f, y - s * 0.2f, s * 0.6f, p)
        c.drawCircle(x + s * 1.1f, y, s * 0.5f, p)
        c.drawRect(x, y, x + s * 1.1f, y + s * 0.5f, p)
    }

    private fun kawaii(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0xF3E8FF), col(0xFFE4F1))
        for (i in 0 until 5) cloud(c, rnd.nextFloat() * w * 0.8f, h * (0.08f + 0.8f * rnd.nextFloat()), w * (0.1f + 0.08f * rnd.nextFloat()))
        val pastel = intArrayOf(0xFDE68A, 0xFBCFE8, 0xDDD6FE, 0xBAE6FD)
        for (i in 0 until 14) {
            star(c, rnd.nextFloat() * w, rnd.nextFloat() * h, w * (0.015f + 0.02f * rnd.nextFloat()),
                rnd.nextFloat() * 70f, col(pastel[rnd.nextInt(pastel.size)], 230))
        }
        val hearts = intArrayOf(0xF9A8D4, 0xC4B5FD, 0xFDA4AF)
        for (i in 0 until 12) {
            heart(c, rnd.nextFloat() * w, rnd.nextFloat() * h, w * (0.018f + 0.022f * rnd.nextFloat()),
                col(hearts[rnd.nextInt(hearts.size)], 170))
        }
    }

    private fun samurai(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0x2B0F1E), col(0x120810))
        glow(c, w * 0.7f, h * 0.22f, w * 0.38f, col(0xDC2626, 110))
        dot(c, w * 0.7f, h * 0.22f, w * 0.13f, col(0xB91C1C))
        val bases = floatArrayOf(0.62f, 0.72f, 0.82f)
        val amps = floatArrayOf(0.1f, 0.09f, 0.07f)
        val cols = intArrayOf(col(0x3A1423), col(0x240C16), col(0x140810))
        for (l in 0..2) {
            val mp = Paint(Paint.ANTI_ALIAS_FLAG)
            mp.color = cols[l]
            val path = Path()
            path.moveTo(0f, h)
            val n = 8
            for (i in 0..n) path.lineTo(w * i / n, h * bases[l] - rnd.nextFloat() * h * amps[l])
            path.lineTo(w, h)
            path.close()
            c.drawPath(path, mp)
        }
        val bp = Paint(Paint.ANTI_ALIAS_FLAG)
        bp.color = col(0x070306)
        bp.strokeCap = Paint.Cap.ROUND
        for (i in 0 until 5) {
            val x = w * (0.04f + 0.07f * i)
            bp.strokeWidth = w * 0.018f
            c.drawLine(x, 0f, x + w * 0.01f * (i % 2), h, bp)
            var ny = h * (0.05f + 0.03f * i)
            while (ny < h) {
                bp.strokeWidth = w * 0.006f
                c.drawLine(x - w * 0.016f, ny, x + w * 0.016f, ny, bp)
                val lf = Path()
                lf.moveTo(x, ny)
                lf.lineTo(x + w * 0.06f, ny - h * 0.012f)
                lf.lineTo(x + w * 0.02f, ny + h * 0.004f)
                lf.close()
                c.drawPath(lf, bp)
                ny += h * 0.13f
            }
        }
    }

    private fun tree(c: Canvas, x: Float, base: Float, tw: Float, th: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        for (t in 0..2) {
            val top = base - th + t * th * 0.26f
            val bottom = base - th * (1f - (t + 1) * 0.3f) + th * 0.05f
            val half = tw * (0.45f + 0.28f * t)
            val path = Path()
            path.moveTo(x, top)
            path.lineTo(x - half, bottom)
            path.lineTo(x + half, bottom)
            path.close()
            c.drawPath(path, p)
        }
        c.drawRect(x - tw * 0.06f, base - th * 0.2f, x + tw * 0.06f, base, p)
    }

    private fun forest(c: Canvas, w: Float, h: Float, rnd: Random) {
        fill(c, w, h, col(0x0A130F), col(0x123226))
        for (layer in 0..1) {
            val color = if (layer == 0) col(0x0D2019) else col(0x060E0A)
            var x = -w * 0.03f
            while (x < w * 1.05f) {
                val tw = w * (0.08f + 0.05f * rnd.nextFloat())
                val th = h * (if (layer == 0) 0.2f + 0.14f * rnd.nextFloat() else 0.26f + 0.2f * rnd.nextFloat())
                tree(c, x, h * (if (layer == 0) 0.9f else 1.02f), tw, th, color)
                x += tw * (if (layer == 0) 0.9f else 1.2f)
            }
        }
        val mist = Paint()
        mist.shader = LinearGradient(0f, h * 0.6f, 0f, h * 0.88f,
            intArrayOf(Color.TRANSPARENT, col(0x6EE7B7, 40), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.6f, w, h * 0.88f, mist)
        for (i in 0 until 26) {
            val x = rnd.nextFloat() * w
            val y = h * (0.15f + 0.75f * rnd.nextFloat())
            val color = if (rnd.nextBoolean()) 0xFDE68A else 0xA7F3D0
            glow(c, x, y, w * 0.03f, col(color, 150))
            dot(c, x, y, w * 0.004f, col(color, 255))
        }
    }
}
