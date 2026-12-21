package com.castv.app

import android.app.Activity
import android.app.Dialog
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import kotlin.concurrent.thread

/**
 * [IMG-1] Editor de imágenes del Taller: recortar (libre o por proporción), girar y voltear, brillo, contraste,
 * saturación y texto arrastrable. La foto se elige con el selector de archivos de Android (sin permisos nuevos),
 * se trabaja en memoria (lado mayor de 2560 px como máximo) y el resultado se guarda como «nombre (editado)»
 * en Descargas. El original nunca se toca. Sin enlaces ni nombres en el /log (R9).
 * [IMG-2 paso 1] Motor con historial: giro y volteo pasan a ser parte del estado (el original no se modifica), así que
 * hay deshacer, rehacer y «Revertir» (hasta 40 pasos). Barra superior nueva con botones redondos y «Guardar» en píldora.
 * [IMG-2 paso 2] Pestañas inferiores con icono vectorial (`ic_tl_*`) y una fila de tarjetas con icono por pestaña.
 * [IMG-2 paso 3] Recorte con asas arrastrables sobre la foto entera (esquinas, bordes y mover), proporciones fijas y
 * «Enderezar» con ángulo de -45 a 45 grados (la foto se amplía lo justo para no dejar esquinas vacías).
 * [IMG-2 paso 4] Pestaña «Filtros» con miniaturas (9 filtros e intensidad) y pestaña «Tono» ampliada: exposición, calidez,
 * tinte, nitidez y viñeta, además de brillo, contraste y saturación.
 * [IMG-2 paso 5] Pestaña «Dibujar» (pincel y marcador con el dedo), pestaña «Ocultar» (zonas difuminadas o pixeladas),
 * varios textos (se eligen tocándolos y se arrastran) y un botón para comparar con el original mientras se mantiene pulsado.
 * Los trazos, las zonas y los textos se guardan en fracciones del marco ya recortado.
 * [IMG-3] Pestaña «Formas»: flecha, línea, círculo, rectángulo y emojis (se arrastra sobre la foto; un emoji se pone con un toque).
 */
object ImageEdit {
    private const val MAX_SIDE = 2560

    @Volatile var running = false

    /** Estado de la edición; todo en fracciones o valores simples para que la vista previa, el historial y el guardado usen lo mismo. */
    private class State {
        var rot = 0            // cuartos de vuelta a la derecha (0 a 3)
        var flipH = false
        var flipV = false
        var cl = 0f
        var cr = 0f
        var ct = 0f
        var cb = 0f
        var ang = 0f           // enderezar, en grados (-45 a 45)
        var bright = 100
        var contrast = 100
        var sat = 100
        var filter = 0         // [IMG-2 paso 4] índice en FILTERS (0 = Original)
        var fstr = 100         // intensidad del filtro (0 a 100)
        var expo = 100         // exposición (100 = sin cambio; 2 a 200 = de -1 a +1 EV)
        var warm = 100         // calidez (100 = sin cambio)
        var tint = 100         // tinte (100 = sin cambio; más = magenta, menos = verde)
        var sharp = 0          // nitidez (0 a 100)
        var vig = 0            // viñeta (0 a 100)
        var strokes: List<Stroke> = emptyList()    // [IMG-2 paso 5] trazos a mano (listas que no se modifican: se reemplazan)
        var regions: List<Region> = emptyList()    // zonas difuminadas o pixeladas
        var texts: List<TextItem> = emptyList()    // textos sobre la foto
        var fx = 50                                // intensidad de las zonas (0 a 100)
        var shapes: List<Shape> = emptyList()      // [IMG-3] formas y emojis

        fun set(o: State) {
            rot = o.rot; flipH = o.flipH; flipV = o.flipV
            cl = o.cl; cr = o.cr; ct = o.ct; cb = o.cb; ang = o.ang
            bright = o.bright; contrast = o.contrast; sat = o.sat
            filter = o.filter; fstr = o.fstr; expo = o.expo; warm = o.warm; tint = o.tint; sharp = o.sharp; vig = o.vig
            strokes = o.strokes; regions = o.regions; texts = o.texts; fx = o.fx; shapes = o.shapes
        }

        /** Todo lo que cambia la foto de fondo (sin trazos ni textos): sirve para saber si hay que rehacer la vista con zonas. */
        fun baseKey(): String =
            "$cl|$cr|$ct|$cb|$ang|$bright|$contrast|$sat|$filter|$fstr|$expo|$warm|$tint|$vig|$fx|${regions.hashCode()}"

        fun copy(): State { val o = State(); o.set(this); return o }

        fun same(o: State): Boolean =
            rot == o.rot && flipH == o.flipH && flipV == o.flipV &&
                cl == o.cl && cr == o.cr && ct == o.ct && cb == o.cb && ang == o.ang &&
                bright == o.bright && contrast == o.contrast && sat == o.sat &&
                filter == o.filter && fstr == o.fstr && expo == o.expo && warm == o.warm && tint == o.tint &&
                sharp == o.sharp && vig == o.vig &&
                strokes == o.strokes && regions == o.regions && texts == o.texts && fx == o.fx && shapes == o.shapes
    }

    /** [IMG-2 paso 5] Un trazo: color (con su transparencia), grosor como fracción del lado menor y puntos x,y en fracciones del marco. */
    private class Stroke(val color: Int, val w: Float, val pts: FloatArray)

    /** [IMG-3] Una forma: tipo 0 línea, 1 flecha, 2 círculo, 3 rectángulo, 4 emoji (`label`); dos puntos en fracciones del marco. */
    private class Shape(val kind: Int, val color: Int, val w: Float, val x0: Float, val y0: Float, val x1: Float, val y1: Float, val label: String)

    /** Una zona rectangular (fracciones del marco); modo 0 = difuminar, 1 = pixelar. */
    private class Region(val l: Float, val t: Float, val r: Float, val b: Float, val mode: Int)

    /** Un texto: posición del centro en fracciones del marco; tamaño en porcentaje del lado menor. */
    private data class TextItem(val text: String, val color: Int, val size: Int, val x: Float, val y: Float)

    /** La foto con el giro y el volteo ya aplicados (el original no se modifica). Primero voltea y después gira. */
    private fun turned(src: Bitmap, rot: Int, fh: Boolean, fv: Boolean): Bitmap {
        if (rot % 4 == 0 && !fh && !fv) return src
        val m = Matrix()
        if (fh) m.postScale(-1f, 1f)
        if (fv) m.postScale(1f, -1f)
        if (rot % 4 != 0) m.postRotate((rot % 4) * 90f)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    private fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    private fun colorMatrix(b: Int, c: Int, s: Int): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation(s / 100f)
        val k = c / 100f
        val t = (1f - k) * 128f + (b - 100) * 1.5f
        val cb = ColorMatrix(floatArrayOf(
            k, 0f, 0f, 0f, t,
            0f, k, 0f, 0f, t,
            0f, 0f, k, 0f, t,
            0f, 0f, 0f, 1f, 0f
        ))
        m.postConcat(cb)
        return m
    }

    private val FILTERS = listOf("Original", "Vívido", "Cálido", "Frío", "Sepia", "Mono", "Noir", "Desvaído", "Dorado")

    /** Matriz de color de cada filtro (el 0 no cambia nada). */
    private fun filterBase(i: Int): ColorMatrix {
        val m = ColorMatrix()
        when (i) {
            1 -> m.set(colorMatrix(100, 112, 145))
            2 -> m.setScale(1.12f, 1f, 0.88f, 1f)
            3 -> m.setScale(0.9f, 1f, 1.12f, 1f)
            4 -> m.set(floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f))
            5 -> m.set(colorMatrix(100, 100, 0))
            6 -> m.set(colorMatrix(95, 140, 0))
            7 -> m.set(colorMatrix(112, 85, 80))
            8 -> {
                m.setScale(1.15f, 1.02f, 0.8f, 1f)
                m.postConcat(colorMatrix(100, 105, 125))
            }
        }
        return m
    }

    /** El filtro mezclado con «sin filtro» según la intensidad (0 a 100). */
    private fun filterMatrix(i: Int, strength: Int): ColorMatrix {
        if (i <= 0 || i >= FILTERS.size) return ColorMatrix()
        val f = filterBase(i).array
        val k = strength.coerceIn(0, 100) / 100f
        if (k >= 1f) return ColorMatrix(f)
        val id = ColorMatrix().array
        val o = FloatArray(20) { id[it] + (f[it] - id[it]) * k }
        return ColorMatrix(o)
    }

    /** Todo el color junto: filtro, brillo, contraste, saturación, exposición, calidez y tinte. */
    private fun fullMatrix(st: State): ColorMatrix {
        val m = filterMatrix(st.filter, st.fstr)
        m.postConcat(colorMatrix(st.bright, st.contrast, st.sat))
        if (st.expo != 100) {
            val k = Math.pow(2.0, (st.expo - 100) / 100.0).toFloat()
            val e = ColorMatrix()
            e.setScale(k, k, k, 1f)
            m.postConcat(e)
        }
        if (st.warm != 100 || st.tint != 100) {
            val w = (st.warm - 100) / 100f * 0.25f
            val t = (st.tint - 100) / 100f * 0.2f
            val wm = ColorMatrix()
            wm.setScale(1f + w, 1f - t, 1f - w, 1f)
            m.postConcat(wm)
        }
        return m
    }

    /** Nitidez: realce de 3x3 (el centro pesa más y los cuatro vecinos restan). `amount` va de 0 a 0.7 aprox. */
    private fun sharpen(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val a = amount
        val cw = 1f + 4f * a
        for (y in 0 until h) {
            for (x in 0 until w) {
                val i = y * w + x
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) { out[i] = px[i]; continue }
                val c = px[i]
                val l = px[i - 1]
                val r = px[i + 1]
                val u = px[i - w]
                val d = px[i + w]
                val rr = (Color.red(c) * cw - a * (Color.red(l) + Color.red(r) + Color.red(u) + Color.red(d))).toInt().coerceIn(0, 255)
                val gg = (Color.green(c) * cw - a * (Color.green(l) + Color.green(r) + Color.green(u) + Color.green(d))).toInt().coerceIn(0, 255)
                val bb = (Color.blue(c) * cw - a * (Color.blue(l) + Color.blue(r) + Color.blue(u) + Color.blue(d))).toInt().coerceIn(0, 255)
                out[i] = Color.argb(Color.alpha(c), rr, gg, bb)
            }
        }
        val res = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        res.setPixels(out, 0, w, 0, 0, w, h)
        return res
    }

    /** Miniatura cuadrada (centro de la foto) para las tarjetas de filtros. */
    private fun thumbOf(b: Bitmap): Bitmap {
        val side = minOf(b.width, b.height).coerceAtLeast(1)
        val x = (b.width - side) / 2
        val y = (b.height - side) / 2
        val t = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        Canvas(t).drawBitmap(b, Rect(x, y, x + side, y + side), Rect(0, 0, 160, 160), Paint(Paint.FILTER_BITMAP_FLAG))
        return t
    }

    private fun cropW(src: Bitmap, st: State): Int = (src.width * (1f - st.cl - st.cr)).toInt().coerceAtLeast(1)
    private fun cropH(src: Bitmap, st: State): Int = (src.height * (1f - st.ct - st.cb)).toInt().coerceAtLeast(1)

    /** Dibuja el resultado (recorte, color, zonas ocultas, trazos y textos) dentro de `dst`. Lo usan el modo recorte y el guardado. */
    private fun paintTo(c: Canvas, src: Bitmap, st: State, dst: RectF) {
        if (st.regions.isEmpty()) {
            paintBase(c, src, st, dst)
        } else {
            val b = renderBase(src, st, dst.width().toInt().coerceAtLeast(1), dst.height().toInt().coerceAtLeast(1))
            c.drawBitmap(b, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        paintOver(c, st, dst)
    }

    /** La foto de fondo ya con las zonas difuminadas o pixeladas, en un bitmap de w por h. */
    private fun renderBase(src: Bitmap, st: State, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        paintBase(Canvas(out), src, st, RectF(0f, 0f, w.toFloat(), h.toFloat()))
        for (r in st.regions) hideRegion(out, r, st.fx)
        return out
    }

    /** Difumina (modo 0) o pixela (modo 1) un rectángulo del bitmap; `level` va de 0 a 100. */
    private fun hideRegion(img: Bitmap, r: Region, level: Int) {
        val w = img.width
        val h = img.height
        val x0 = (r.l * w).toInt().coerceIn(0, w - 1)
        val y0 = (r.t * h).toInt().coerceIn(0, h - 1)
        val x1 = (r.r * w).toInt().coerceIn(x0 + 1, w)
        val y1 = (r.b * h).toInt().coerceIn(y0 + 1, h)
        val rw = x1 - x0
        val rh = y1 - y0
        if (rw < 2 || rh < 2) return
        val block = (minOf(w, h) * (0.012f + level.coerceIn(0, 100) / 100f * 0.05f)).toInt().coerceAtLeast(3)
        val tw = (rw / block).coerceAtLeast(1)
        val th = (rh / block).coerceAtLeast(1)
        val part = Bitmap.createBitmap(img, x0, y0, rw, rh)
        var small = part
        while (small.width / 2 >= tw && small.height / 2 >= th && small.width > 2 && small.height > 2) {
            small = Bitmap.createScaledBitmap(small, small.width / 2, small.height / 2, true)
        }
        small = Bitmap.createScaledBitmap(small, tw, th, true)
        val big = Bitmap.createScaledBitmap(small, rw, rh, r.mode == 0)
        Canvas(img).drawBitmap(big, x0.toFloat(), y0.toFloat(), null)
    }

    /** Trazos y textos, por encima de la foto. */
    private fun paintOver(c: Canvas, st: State, dst: RectF) {
        for (s in st.strokes) drawStroke(c, s, dst)
        for (s in st.shapes) drawShape(c, s, dst)
        for (t in st.texts) drawText(c, t, dst)
    }

    /** Dibuja un trazo (una sola curva, así la transparencia del marcador no se acumula). */
    private fun drawStroke(c: Canvas, s: Stroke, dst: RectF) {
        val n = s.pts.size / 2
        if (n == 0) return
        val wpx = s.w * minOf(dst.width(), dst.height())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = s.color
        if (n == 1) {
            p.style = Paint.Style.FILL
            c.drawCircle(dst.left + s.pts[0] * dst.width(), dst.top + s.pts[1] * dst.height(), wpx / 2f, p)
            return
        }
        p.style = Paint.Style.STROKE
        p.strokeWidth = wpx
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        val path = Path()
        var px = dst.left + s.pts[0] * dst.width()
        var py = dst.top + s.pts[1] * dst.height()
        path.moveTo(px, py)
        for (i in 1 until n) {
            val x = dst.left + s.pts[2 * i] * dst.width()
            val y = dst.top + s.pts[2 * i + 1] * dst.height()
            path.quadTo(px, py, (px + x) / 2f, (py + y) / 2f)
            px = x
            py = y
        }
        path.lineTo(px, py)
        c.drawPath(path, p)
    }

    /** Dibuja una forma (flecha, línea, círculo, rectángulo o emoji). */
    private fun drawShape(c: Canvas, s: Shape, dst: RectF) {
        val x0 = dst.left + s.x0 * dst.width()
        val y0 = dst.top + s.y0 * dst.height()
        val x1 = dst.left + s.x1 * dst.width()
        val y1 = dst.top + s.y1 * dst.height()
        val side = minOf(dst.width(), dst.height())
        if (s.kind == 4) {
            if (s.label.isEmpty()) return
            var size = maxOf(Math.abs(x1 - x0), Math.abs(y1 - y0))
            if (size < side * 0.06f) size = side * 0.14f
            val ep = Paint(Paint.ANTI_ALIAS_FLAG)
            ep.textSize = size
            ep.textAlign = Paint.Align.CENTER
            val fm = ep.fontMetrics
            c.drawText(s.label, (x0 + x1) / 2f, (y0 + y1) / 2f - (fm.ascent + fm.descent) / 2f, ep)
            return
        }
        val wpx = s.w * side
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = s.color
        p.style = Paint.Style.STROKE
        p.strokeWidth = wpx
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        val r = RectF(minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))
        when (s.kind) {
            0 -> c.drawLine(x0, y0, x1, y1, p)
            1 -> {
                c.drawLine(x0, y0, x1, y1, p)
                val len = Math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                if (len > 1f) {
                    val head = minOf(len * 0.5f, wpx * 4f + 10f)
                    val a = Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                    for (d in doubleArrayOf(2.6, -2.6)) {
                        c.drawLine(x1, y1, x1 + (head * Math.cos(a + d)).toFloat(), y1 + (head * Math.sin(a + d)).toFloat(), p)
                    }
                }
            }
            2 -> c.drawOval(r, p)
            3 -> c.drawRoundRect(r, wpx, wpx, p)
        }
    }

    private fun textPaint(t: TextItem, dst: RectF): Paint {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textSize = minOf(dst.width(), dst.height()) * t.size / 100f
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD
        p.color = t.color
        return p
    }

    /** Dibuja un texto con borde de contraste, centrado en su posición. */
    private fun drawText(c: Canvas, t: TextItem, dst: RectF) {
        val txt = t.text.trim()
        if (txt.isEmpty()) return
        val fill = textPaint(t, dst)
        val edge = Paint(fill)
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = fill.textSize * 0.12f
        val lum = Color.red(t.color) * 0.3f + Color.green(t.color) * 0.59f + Color.blue(t.color) * 0.11f
        edge.color = if (lum > 140f) Color.BLACK else Color.WHITE
        val fm = fill.fontMetrics
        val x = dst.left + dst.width() * t.x
        val y = dst.top + dst.height() * t.y - (fm.ascent + fm.descent) / 2f
        c.drawText(txt, x, y, edge)
        c.drawText(txt, x, y, fill)
    }

    /** Rectángulo que ocupa un texto dentro de `dst` (null si está vacío). */
    private fun textBox(t: TextItem, dst: RectF): RectF? {
        val txt = t.text.trim()
        if (txt.isEmpty()) return null
        val p = textPaint(t, dst)
        val half = p.measureText(txt) / 2f
        val fm = p.fontMetrics
        val hh = (fm.descent - fm.ascent) / 2f
        val cx = dst.left + dst.width() * t.x
        val cy = dst.top + dst.height() * t.y
        return RectF(cx - half, cy - hh, cx + half, cy + hh)
    }

    /** Recorte, color y viñeta (sin zonas, trazos ni textos). */
    private fun paintBase(c: Canvas, src: Bitmap, st: State, dst: RectF) {
        val l = (src.width * st.cl).toInt().coerceIn(0, src.width - 1)
        val t = (src.height * st.ct).toInt().coerceIn(0, src.height - 1)
        val r = (l + cropW(src, st)).coerceAtMost(src.width)
        val b = (t + cropH(src, st)).coerceAtMost(src.height)
        val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        p.colorFilter = ColorMatrixColorFilter(fullMatrix(st))
        if (st.ang == 0f) {
            c.drawBitmap(src, Rect(l, t, r, b), dst, p)
        } else {
            // Enderezar: se gira la foto entera sobre su centro y se amplía lo justo para cubrir el marco
            val a = Math.toRadians(Math.abs(st.ang).toDouble())
            val sw = src.width.toFloat()
            val sh = src.height.toFloat()
            val zoom = (Math.cos(a) + Math.sin(a) * maxOf(sw / sh, sh / sw)).toFloat()
            val k = dst.width() / (r - l).toFloat()
            c.save()
            c.clipRect(dst)
            c.translate(dst.left, dst.top)
            c.scale(k, k)
            c.translate(-l.toFloat(), -t.toFloat())
            c.translate(sw / 2f, sh / 2f)
            c.rotate(st.ang)
            c.scale(zoom, zoom)
            c.translate(-sw / 2f, -sh / 2f)
            c.drawBitmap(src, 0f, 0f, p)
            c.restore()
        }
        if (st.vig > 0) {
            // [IMG-2 paso 4] Viñeta: bordes oscuros que crecen con el valor
            val rad = Math.hypot(dst.width() / 2.0, dst.height() / 2.0).toFloat()
            val alpha = (st.vig * 2.2f).toInt().coerceIn(0, 220)
            val vp = Paint(Paint.ANTI_ALIAS_FLAG)
            vp.shader = RadialGradient(dst.centerX(), dst.centerY(), rad,
                intArrayOf(0x00000000, 0x00000000, alpha shl 24), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(dst, vp)
        }
    }

    /** Vista previa: muestra el resultado ya girado, recortado y con color; en modo recorte muestra la foto entera con asas. */
    private class EditView(ctx: Context, val st: State, var bmp: Bitmap, val onDown: () -> Unit, val onChange: () -> Unit, val onUp: () -> Unit) : View(ctx) {
        private var dst = RectF()
        var tool = 0             // pestaña activa: 0 recortar, 1 girar, 2 filtros, 3 tono, 4 dibujar, 5 ocultar, 6 formas, 7 texto
        var sharp: Bitmap? = null   // [IMG-2 paso 4] vista previa con nitidez (reducida), si hay
        var lock = 0f            // proporción fija (ancho entre alto); 0 si es libre
        private var drag = 0     // 0 nada, 1 mover, 2 a 5 esquinas, 6 a 9 bordes
        private var lastX = 0f
        private var lastY = 0f
        private val dn = ctx.resources.displayMetrics.density
        private val minFrac = 0.08f

        // [IMG-2 paso 5]
        var orig: Bitmap? = null         // la foto tal como se abrió, para comparar
        var showOrig = false             // mientras es true se ve el original
        var penColor = 0xFFE53935.toInt()
        var penW = 0.016f                // grosor del pincel (fracción del lado menor)
        var marker = false               // marcador: más ancho y translúcido
        var hideMode = 0                 // 0 difuminar, 1 pixelar
        var shapeKind = 1                // [IMG-3] 0 línea, 1 flecha, 2 círculo, 3 rectángulo, 4 emoji
        var shapeLabel = ""              // el emoji elegido
        var shapeColor = 0xFFE53935.toInt()
        var shapeW = 0.012f
        private var liveShape: Shape? = null
        var sel = -1                     // texto elegido (índice en st.texts), -1 si no hay
        var onSelect: () -> Unit = { }   // avisa a los controles cuando se elige otro texto
        private val live = ArrayList<Float>()      // trazo en curso
        private var liveRect: RectF? = null        // zona en curso (en pantalla)
        private var hx = 0f
        private var hy = 0f
        private var offX = 0f
        private var offY = 0f
        private var fxBmp: Bitmap? = null          // fondo con zonas ocultas, guardado mientras no cambie
        private var fxKey = ""

        private fun fitRect(w: Float, h: Float): RectF {
            val sc = minOf(width / w, height / h)
            val dw = w * sc
            val dh = h * sc
            return RectF((width - dw) / 2f, (height - dh) / 2f, (width + dw) / 2f, (height + dh) / 2f)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (showOrig) { drawOriginal(canvas); return }
            if (tool == 0) { drawCrop(canvas); return }
            dst = fitRect(cropW(bmp, st).toFloat(), cropH(bmp, st).toFloat())
            val src = sharp ?: bmp
            if (st.regions.isEmpty()) {
                fxBmp = null
                paintBase(canvas, src, st, dst)
            } else {
                val pw = dst.width().toInt().coerceAtLeast(1)
                val ph = dst.height().toInt().coerceAtLeast(1)
                val key = st.baseKey() + "|" + System.identityHashCode(src) + "|" + pw + "|" + ph
                var b = fxBmp
                if (b == null || key != fxKey) {
                    b = try { renderBase(src, st, pw, ph) } catch (e: Throwable) { null }
                    fxBmp = b
                    fxKey = key
                }
                if (b != null) canvas.drawBitmap(b, null, dst, Paint(Paint.FILTER_BITMAP_FLAG)) else paintBase(canvas, src, st, dst)
            }
            paintOver(canvas, st, dst)
            if (tool == 4 && live.isNotEmpty()) drawStroke(canvas, Stroke(penColorNow(), penWidthNow(), live.toFloatArray()), dst)
            if (tool == 5) drawLiveRect(canvas)
            if (tool == 6) { val ls = liveShape; if (ls != null) drawShape(canvas, ls, dst) }
            if (tool == 7 && sel in st.texts.indices) {
                val box = textBox(st.texts[sel], dst)
                if (box != null) {
                    val pad = 6f * dn
                    box.inset(-pad, -pad)
                    val o = Paint(Paint.ANTI_ALIAS_FLAG)
                    o.style = Paint.Style.STROKE
                    o.color = Color.WHITE
                    o.strokeWidth = dn * 1.5f
                    o.pathEffect = DashPathEffect(floatArrayOf(8f * dn, 6f * dn), 0f)
                    canvas.drawRoundRect(box, 6f * dn, 6f * dn, o)
                }
            }
        }

        private fun penColorNow(): Int = if (marker) ColorUtils.setAlphaComponent(penColor, 120) else penColor
        private fun penWidthNow(): Float = if (marker) penW * 2.2f else penW

        /** Mientras se mantiene pulsado el botón de comparar: la foto original, entera y sin cambios. */
        private fun drawOriginal(canvas: Canvas) {
            val o = orig ?: return
            val r = fitRect(o.width.toFloat(), o.height.toFloat())
            canvas.drawBitmap(o, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG)
            tp.textSize = 14f * dn
            tp.color = Color.WHITE
            tp.typeface = Typeface.DEFAULT_BOLD
            val label = "Original"
            val pad = 8f * dn
            val fm = tp.fontMetrics
            val x0 = r.left + 10f * dn
            val y0 = r.top + 10f * dn
            val bg = Paint(Paint.ANTI_ALIAS_FLAG)
            bg.color = 0xAA000000.toInt()
            canvas.drawRoundRect(RectF(x0, y0, x0 + tp.measureText(label) + 2f * pad, y0 + (fm.descent - fm.ascent) + 2f * pad), 12f * dn, 12f * dn, bg)
            canvas.drawText(label, x0 + pad, y0 + pad - fm.ascent, tp)
        }

        /** Rectángulo de la zona que se está marcando con el dedo. */
        private fun drawLiveRect(canvas: Canvas) {
            val r = liveRect ?: return
            val f = Paint()
            f.color = 0x33FFFFFF
            canvas.drawRect(r, f)
            val o = Paint(Paint.ANTI_ALIAS_FLAG)
            o.style = Paint.Style.STROKE
            o.color = Color.WHITE
            o.strokeWidth = dn * 1.5f
            o.pathEffect = DashPathEffect(floatArrayOf(8f * dn, 6f * dn), 0f)
            canvas.drawRect(r, o)
        }

        private fun cropRect(): RectF = RectF(
            dst.left + dst.width() * st.cl, dst.top + dst.height() * st.ct,
            dst.right - dst.width() * st.cr, dst.bottom - dst.height() * st.cb)

        private fun drawCrop(canvas: Canvas) {
            dst = fitRect(bmp.width.toFloat(), bmp.height.toFloat())
            val full = st.copy()
            full.cl = 0f; full.cr = 0f; full.ct = 0f; full.cb = 0f
            full.strokes = emptyList()
            full.regions = emptyList()
            full.texts = emptyList()
            paintTo(canvas, bmp, full, dst)
            val r = cropRect()
            val shade = Paint()
            shade.color = 0xAA000000.toInt()
            canvas.drawRect(dst.left, dst.top, dst.right, r.top, shade)
            canvas.drawRect(dst.left, r.bottom, dst.right, dst.bottom, shade)
            canvas.drawRect(dst.left, r.top, r.left, r.bottom, shade)
            canvas.drawRect(r.right, r.top, dst.right, r.bottom, shade)
            val line = Paint(Paint.ANTI_ALIAS_FLAG)
            line.style = Paint.Style.STROKE
            line.color = Color.WHITE
            line.strokeWidth = dn * 1.5f
            canvas.drawRect(r, line)
            line.strokeWidth = dn
            line.alpha = 90
            for (n in 1..2) {
                val x = r.left + r.width() * n / 3f
                val y = r.top + r.height() * n / 3f
                canvas.drawLine(x, r.top, x, r.bottom, line)
                canvas.drawLine(r.left, y, r.right, y, line)
            }
            val hp = Paint(Paint.ANTI_ALIAS_FLAG)
            hp.style = Paint.Style.STROKE
            hp.color = Color.WHITE
            hp.strokeWidth = dn * 4f
            hp.strokeCap = Paint.Cap.ROUND
            val a = dn * 18f
            canvas.drawLine(r.left, r.top, r.left + a, r.top, hp)
            canvas.drawLine(r.left, r.top, r.left, r.top + a, hp)
            canvas.drawLine(r.right, r.top, r.right - a, r.top, hp)
            canvas.drawLine(r.right, r.top, r.right, r.top + a, hp)
            canvas.drawLine(r.left, r.bottom, r.left + a, r.bottom, hp)
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - a, hp)
            canvas.drawLine(r.right, r.bottom, r.right - a, r.bottom, hp)
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - a, hp)
            if (lock == 0f) {
                val cx = r.centerX()
                val cy = r.centerY()
                canvas.drawLine(cx - a / 2f, r.top, cx + a / 2f, r.top, hp)
                canvas.drawLine(cx - a / 2f, r.bottom, cx + a / 2f, r.bottom, hp)
                canvas.drawLine(r.left, cy - a / 2f, r.left, cy + a / 2f, hp)
                canvas.drawLine(r.right, cy - a / 2f, r.right, cy + a / 2f, hp)
            }
        }

        /** Qué asa se toca: 2 a 5 esquinas (arriba izquierda, arriba derecha, abajo izquierda, abajo derecha), 6 a 9 bordes, 1 dentro. */
        private fun hit(x: Float, y: Float): Int {
            val r = cropRect()
            val m = 30f * dn
            val nl = Math.abs(x - r.left) < m
            val nr = Math.abs(x - r.right) < m
            val nt = Math.abs(y - r.top) < m
            val nb = Math.abs(y - r.bottom) < m
            val inY = y > r.top - m && y < r.bottom + m
            val inX = x > r.left - m && x < r.right + m
            if (nl && nt) return 2
            if (nr && nt) return 3
            if (nl && nb) return 4
            if (nr && nb) return 5
            if (lock == 0f) {
                if (nl && inY) return 6
                if (nr && inY) return 7
                if (nt && inX) return 8
                if (nb && inX) return 9
            }
            if (r.contains(x, y)) return 1
            return 0
        }

        private fun cropTouch(e: MotionEvent): Boolean {
            if (dst.width() <= 0f || dst.height() <= 0f) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drag = hit(e.x, e.y)
                    if (drag == 0) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDown()   // un arrastre = un paso del historial
                    lastX = e.x
                    lastY = e.y
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (drag == 0) return false
                    val fx = ((e.x - dst.left) / dst.width()).coerceIn(0f, 1f)
                    val fy = ((e.y - dst.top) / dst.height()).coerceIn(0f, 1f)
                    if (drag == 1) {
                        val mx = st.cl + st.cr
                        val my = st.ct + st.cb
                        val nl = (st.cl + (e.x - lastX) / dst.width()).coerceIn(0f, mx)
                        val nt = (st.ct + (e.y - lastY) / dst.height()).coerceIn(0f, my)
                        st.cl = nl; st.cr = mx - nl
                        st.ct = nt; st.cb = my - nt
                    } else {
                        val left = drag == 2 || drag == 4 || drag == 6
                        val right = drag == 3 || drag == 5 || drag == 7
                        val top = drag == 2 || drag == 3 || drag == 8
                        val bottom = drag == 4 || drag == 5 || drag == 9
                        if (lock > 0f && drag in 2..5) {
                            // esquina con proporción fija: la esquina contraria no se mueve
                            val ox = if (left) 1f - st.cr else st.cl
                            val oy = if (top) 1f - st.cb else st.ct
                            val sx = if (left) -1f else 1f
                            val sy = if (top) -1f else 1f
                            val fa = bmp.width.toFloat() / bmp.height.toFloat()
                            var wf = ((fx - ox) * sx).coerceAtLeast(minFrac)
                            var hf = ((fy - oy) * sy).coerceAtLeast(minFrac)
                            if (wf * fa / hf > lock) wf = lock * hf / fa else hf = wf * fa / lock
                            val maxW = if (sx > 0f) 1f - ox else ox
                            val maxH = if (sy > 0f) 1f - oy else oy
                            val k = minOf(1f, maxW / wf, maxH / hf)
                            wf *= k
                            hf *= k
                            val nx = ox + sx * wf
                            val ny = oy + sy * hf
                            if (left) st.cl = nx.coerceAtLeast(0f) else st.cr = (1f - nx).coerceAtLeast(0f)
                            if (top) st.ct = ny.coerceAtLeast(0f) else st.cb = (1f - ny).coerceAtLeast(0f)
                        } else {
                            if (left) st.cl = fx.coerceIn(0f, 1f - st.cr - minFrac)
                            if (right) st.cr = (1f - fx).coerceIn(0f, 1f - st.cl - minFrac)
                            if (top) st.ct = fy.coerceIn(0f, 1f - st.cb - minFrac)
                            if (bottom) st.cb = (1f - fy).coerceIn(0f, 1f - st.ct - minFrac)
                        }
                    }
                    lastX = e.x
                    lastY = e.y
                    invalidate()
                    onChange()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (drag != 0) {
                        drag = 0
                        onUp()
                        return true
                    }
                    return false
                }
            }
            return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (showOrig) return true
            if (tool == 0) return cropTouch(e)
            if (dst.width() <= 0f || dst.height() <= 0f) return super.onTouchEvent(e)
            if (tool == 4) return penTouch(e)
            if (tool == 5) return hideTouch(e)
            if (tool == 6) return shapeTouch(e)
            if (tool == 7) return textTouch(e)
            return super.onTouchEvent(e)
        }

        private fun fracX(x: Float): Float = ((x - dst.left) / dst.width()).coerceIn(0f, 1f)
        private fun fracY(y: Float): Float = ((y - dst.top) / dst.height()).coerceIn(0f, 1f)

        /** Dibujar: un dedo = un trazo = un paso del historial. */
        private fun penTouch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDown()
                    live.clear()
                    live.add(fracX(e.x))
                    live.add(fracY(e.y))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (live.isEmpty()) return false
                    val nx = fracX(e.x)
                    val ny = fracY(e.y)
                    val dx = (nx - live[live.size - 2]) * dst.width()
                    val dy = (ny - live[live.size - 1]) * dst.height()
                    if (dx * dx + dy * dy >= 4f * dn * dn) {
                        live.add(nx)
                        live.add(ny)
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (live.isEmpty()) return false
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        st.strokes = st.strokes + Stroke(penColorNow(), penWidthNow(), live.toFloatArray())
                    }
                    live.clear()
                    invalidate()
                    onChange()
                    onUp()   // si no cambió nada (gesto cancelado), quita el paso
                    return true
                }
            }
            return true
        }

        /** Ocultar: se arrastra un rectángulo y al soltar queda difuminado o pixelado. */
        private fun hideTouch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDown()
                    hx = e.x.coerceIn(dst.left, dst.right)
                    hy = e.y.coerceIn(dst.top, dst.bottom)
                    liveRect = RectF(hx, hy, hx, hy)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (liveRect == null) return false
                    val x = e.x.coerceIn(dst.left, dst.right)
                    val y = e.y.coerceIn(dst.top, dst.bottom)
                    liveRect = RectF(minOf(hx, x), minOf(hy, y), maxOf(hx, x), maxOf(hy, y))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val r = liveRect ?: return false
                    liveRect = null
                    if (e.actionMasked == MotionEvent.ACTION_UP && r.width() > 16f * dn && r.height() > 16f * dn) {
                        st.regions = st.regions + Region(fracX(r.left), fracY(r.top), fracX(r.right), fracY(r.bottom), hideMode)
                    }
                    invalidate()
                    onChange()
                    onUp()   // si la zona era muy pequeña, quita el paso
                    return true
                }
            }
            return true
        }

        /** Formas: se arrastra de un punto a otro; un emoji también se pone con un toque. */
        private fun shapeTouch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (shapeKind == 4 && shapeLabel.isEmpty()) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDown()
                    val x = fracX(e.x)
                    val y = fracY(e.y)
                    liveShape = Shape(shapeKind, shapeColor, shapeW, x, y, x, y, shapeLabel)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val s = liveShape ?: return false
                    liveShape = Shape(s.kind, s.color, s.w, s.x0, s.y0, fracX(e.x), fracY(e.y), s.label)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val s = liveShape ?: return false
                    liveShape = null
                    if (e.actionMasked == MotionEvent.ACTION_UP) {
                        val dx = (s.x1 - s.x0) * dst.width()
                        val dy = (s.y1 - s.y0) * dst.height()
                        if (s.kind == 4 || Math.hypot(dx.toDouble(), dy.toDouble()) > 12.0 * dn) st.shapes = st.shapes + s
                    }
                    invalidate()
                    onChange()
                    onUp()   // si la forma era muy corta, quita el paso
                    return true
                }
            }
            return true
        }

        /** Qué texto está bajo el dedo (el de más arriba), o -1. */
        private fun hitText(x: Float, y: Float): Int {
            val m = 14f * dn
            for (i in st.texts.indices.reversed()) {
                val b = textBox(st.texts[i], dst) ?: continue
                b.inset(-m, -m)
                if (b.contains(x, y)) return i
            }
            return -1
        }

        /** Texto: tocar uno lo elige y arrastrarlo lo mueve. */
        private fun textTouch(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val i = hitText(e.x, e.y)
                    if (i < 0) return false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    onDown()   // un arrastre = un paso del historial
                    val t = st.texts[i]
                    offX = dst.left + dst.width() * t.x - e.x
                    offY = dst.top + dst.height() * t.y - e.y
                    if (sel != i) { sel = i; onSelect() }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (sel !in st.texts.indices) return false
                    val nx = fracX(e.x + offX)
                    val ny = fracY(e.y + offY)
                    val k = sel
                    st.texts = st.texts.mapIndexed { j, t -> if (j == k) t.copy(x = nx, y = ny) else t }
                    invalidate()
                    onChange()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    onUp()   // si solo se tocó, quita el paso
                    return true
                }
            }
            return true
        }
    }

    /** Nombre visible del archivo elegido. */
    private fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrBlank()) return n
                }
            }
        } catch (e: Exception) { }
        return "imagen"
    }

    /** Lee la foto reducida (lado mayor de 2560 px) y la deja derecha según su orientación EXIF. */
    private fun load(ctx: Context, uri: Uri): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var s = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / s > MAX_SIDE) s *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = s }
            var bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
            var orient = android.media.ExifInterface.ORIENTATION_NORMAL
            if (Build.VERSION.SDK_INT >= 24) {
                try {
                    ctx.contentResolver.openInputStream(uri)?.use {
                        orient = android.media.ExifInterface(it).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
                    }
                } catch (e: Exception) { }
            }
            val m = Matrix()
            when (orient) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
                android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
                android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
                android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            }
            if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            return bmp
        } catch (e: Exception) {
            DebugLog.err("ImageEdit.load", e)
            return null
        } catch (e: OutOfMemoryError) {
            return null
        }
    }

    /** Punto de entrada: carga la foto en segundo plano y abre el editor. */
    fun open(act: Activity, uri: Uri) {
        if (running) { CastvToast.makeText(act.applicationContext, "Ya se está guardando una imagen", Toast.LENGTH_SHORT).show(); return }
        CastvToast.makeText(act.applicationContext, "Abriendo imagen…", Toast.LENGTH_SHORT).show()
        thread {
            val bmp = load(act.applicationContext, uri)
            val name = displayName(act.applicationContext, uri)
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                if (bmp == null) {
                    CastvToast.makeText(act.applicationContext, "No se pudo abrir esa imagen", Toast.LENGTH_LONG).show()
                } else show(act, bmp, name)
            }
        }
    }

    private fun show(act: Activity, first: Bitmap, name: String) {
        val st = State()
        var cur = first                 // la foto con giro y volteo aplicados
        var curKey = "0|false|false"
        val accent = Themes.accentNow(act)
        val onAccent = if (ColorUtils.calculateLuminance(accent) > 0.6) Color.BLACK else Color.WHITE
        lateinit var view: EditView
        lateinit var dlg: Dialog
        val panel = FrameLayout(act)
        val undo = ArrayList<State>()
        val redo = ArrayList<State>()
        var syncing = false
        var typing = false
        var snap: () -> Unit = { }      // guarda el estado actual en el historial (se asigna más abajo)
        var topFn: () -> Unit = { }     // repinta la barra superior (se asigna más abajo)
        var snapCheck: () -> Unit = { } // quita el último paso si el dedo no cambió nada (se asigna más abajo)
        var refreshSharp: () -> Unit = { }   // [IMG-2 paso 4] recalcula la vista previa con nitidez (se asigna más abajo)
        var markFilters: () -> Unit = { }    // marca el filtro elegido (se asigna más abajo)
        var thumbsFn: () -> Unit = { }       // rehace las miniaturas de filtros (se asigna más abajo)
        var sharpKey = ""
        var sharpWant = ""
        var thumb: Bitmap = thumbOf(first)
        var tColor = Color.WHITE        // [IMG-2 paso 5] color y tamaño con que nace el próximo texto
        var tSize = 8
        var markText: (Int) -> Unit = { }   // marca el color del texto elegido (se asigna más abajo)

        fun changed(): Boolean = !st.same(State())

        fun close() {
            if (!changed()) { dlg.dismiss(); return }
            HojaAlerta(act)
                .setTitle("¿Descartar los cambios?")
                .setPositiveButton("Descartar") { _, _ -> dlg.dismiss() }
                .setNegativeButton("Seguir editando", null)
                .show()
        }

        dlg = object : Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onBackPressed() { close() }
        }

        fun label(t: String) = TextView(act).apply {
            text = t
            textSize = Tipo.SECUNDARIO
            setTextColor(Color.WHITE)
            setPadding(0, dp(act, 6), 0, 0)
        }

        fun chip(t: String, onClick: () -> Unit) = Button(act).apply {
            text = t
            isAllCaps = false
            textSize = Tipo.SECUNDARIO
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xFF2A2A2A.toInt())
                cornerRadius = dp(act, 20).toFloat()
            }
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(act, 14), 0, dp(act, 14), 0)
            setOnClickListener { onClick() }
        }

        fun row(vararg v: View): LinearLayout = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (x in v) {
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 40))
                lp.setMargins(0, 0, dp(act, 6), 0)
                addView(x, lp)
            }
        }

        // [IMG-2 paso 2] Tarjetas con icono para las acciones de cada pestaña
        fun ico(res: Int, flipX: Boolean = false): View = ImageView(act).apply {
            setImageResource(res)
            setColorFilter(Color.WHITE)
            if (flipX) scaleX = -1f
        }

        /** Rectángulo con la forma de la proporción (24 dp en su lado mayor). */
        fun box(w: Int, h: Int): View {
            val k = 24f / maxOf(w, h).toFloat()
            val inner = View(act).apply {
                background = GradientDrawable().apply {
                    setStroke(dp(act, 2), Color.WHITE)
                    cornerRadius = dp(act, 3).toFloat()
                }
            }
            return FrameLayout(act).apply {
                addView(inner, FrameLayout.LayoutParams(dp(act, (w * k).toInt()), dp(act, (h * k).toInt()), Gravity.CENTER))
            }
        }

        fun card(glyph: View, t: String, onClick: () -> Unit): View = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0xFF2A2A2A.toInt())
                cornerRadius = dp(act, 14).toFloat()
            }
            setPadding(dp(act, 4), dp(act, 6), dp(act, 4), dp(act, 6))
            addView(glyph, LinearLayout.LayoutParams(dp(act, 26), dp(act, 26)))
            val cap = TextView(act)
            cap.text = t
            cap.textSize = Tipo.METADATO
            cap.setTextColor(Color.WHITE)
            cap.gravity = Gravity.CENTER
            cap.setSingleLine(true)
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.topMargin = dp(act, 4)
            addView(cap, clp)
            setOnClickListener { onClick() }
        }

        /** Marca (con un borde del acento) la tarjeta elegida. */
        fun hl(v: View, on: Boolean) {
            v.background = GradientDrawable().apply {
                setColor(0xFF2A2A2A.toInt())
                cornerRadius = dp(act, 14).toFloat()
                setStroke(dp(act, 2), if (on) accent else Color.TRANSPARENT)
            }
        }

        fun cards(vararg v: View): View = android.widget.HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            val r = LinearLayout(act)
            r.orientation = LinearLayout.HORIZONTAL
            r.setPadding(0, dp(act, 4), 0, dp(act, 6))
            for (x in v) {
                val lp = LinearLayout.LayoutParams(dp(act, 78), dp(act, 64))
                lp.setMargins(0, 0, dp(act, 8), 0)
                r.addView(x, lp)
            }
            addView(r)
        }

        fun scroll(vararg v: View): View = android.widget.ScrollView(act).apply {
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(act, 12), dp(act, 4), dp(act, 12), dp(act, 8))
                for (x in v) addView(x)
            }
            addView(col)
        }

        // Cada vez que el dedo toca un deslizador se guarda un paso del historial (un arrastre = un paso)
        fun bar(max: Int, start: Int, onUser: (Int) -> Unit): SeekBar = SeekBar(act).apply {
            this.max = max
            progress = start
            progressTintList = android.content.res.ColorStateList.valueOf(accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    onUser(p)
                    view.invalidate()
                    topFn()
                }
                override fun onStartTrackingTouch(s: SeekBar?) { snap() }
                override fun onStopTrackingTouch(s: SeekBar?) { snapCheck(); refreshSharp() }
            })
        }

        view = EditView(act, st, cur, { snap() }, { topFn() }, { snapCheck() })
        view.orig = first

        /** Cambia el texto elegido (si hay). */
        fun setSel(f: (TextItem) -> TextItem) {
            val i = view.sel
            if (i < 0 || i >= st.texts.size) return
            st.texts = st.texts.mapIndexed { k, t -> if (k == i) f(t) else t }
        }

        // ---- Controles (se crean primero; el historial los sincroniza)
        val bl = bar(80, 0) { st.cl = it / 100f; if (st.cl + st.cr > 0.9f) st.cl = 0.9f - st.cr }
        val br = bar(80, 0) { st.cr = it / 100f; if (st.cl + st.cr > 0.9f) st.cr = 0.9f - st.cl }
        val bt = bar(80, 0) { st.ct = it / 100f; if (st.ct + st.cb > 0.9f) st.ct = 0.9f - st.cb }
        val bb = bar(80, 0) { st.cb = it / 100f; if (st.ct + st.cb > 0.9f) st.cb = 0.9f - st.ct }
        val angLabel = label("Enderezar: 0°")
        fun angText(): String = "Enderezar: ${Math.round(st.ang * 10f) / 10f}°"
        val bAng = bar(900, 450) {
            val v = (it - 450) / 10f
            st.ang = if (Math.abs(v) < 0.3f) 0f else v
            angLabel.text = angText()
        }
        val bBright = bar(200, 100) { st.bright = it }
        val bContrast = bar(200, 100) { st.contrast = it }
        val bSat = bar(200, 100) { st.sat = it }
        val bExpo = bar(200, 100) { st.expo = it }
        val bWarm = bar(200, 100) { st.warm = it }
        val bTint = bar(200, 100) { st.tint = it }
        val bSharp = bar(100, 0) { st.sharp = it }
        val bVig = bar(100, 0) { st.vig = it }
        val bFstr = bar(100, 100) { st.fstr = it }
        val bFx = bar(100, 50) { st.fx = it }
        val bPen = bar(100, 26) { v -> view.penW = 0.003f + v / 100f * 0.05f }
        val bText = bar(27, tSize - 3) { v -> tSize = v + 3; setSel { t -> t.copy(size = v + 3) } }
        val input = EditText(act).apply {
            hint = "Escribe o añade un texto"
            setHintTextColor(0xFF888888.toInt())
            setTextColor(Color.WHITE)
            setSingleLine(true)
            onFocusChangeListener = View.OnFocusChangeListener { _, f -> if (!f) typing = false }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (syncing) return
                    val v = s?.toString() ?: ""
                    val has = view.sel in st.texts.indices
                    if (!has && v.isBlank()) return
                    if (!typing) { snap(); typing = true }   // escribir seguido = un paso del historial
                    if (has) {
                        setSel { t -> t.copy(text = v) }
                    } else {
                        st.texts = st.texts + TextItem(v, tColor, tSize, 0.5f, 0.5f)   // escribir sin texto elegido crea uno
                        view.sel = st.texts.size - 1
                    }
                    view.invalidate()
                    topFn()
                }
            })
        }

        /** Pone los controles al día con el estado (después de deshacer, rehacer o revertir). */
        fun syncUi() {
            bl.progress = (st.cl * 100f).toInt()
            br.progress = (st.cr * 100f).toInt()
            bt.progress = (st.ct * 100f).toInt()
            bb.progress = (st.cb * 100f).toInt()
            bAng.progress = Math.round(st.ang * 10f) + 450
            angLabel.text = angText()
            bBright.progress = st.bright
            bContrast.progress = st.contrast
            bSat.progress = st.sat
            bExpo.progress = st.expo
            bWarm.progress = st.warm
            bTint.progress = st.tint
            bSharp.progress = st.sharp
            bVig.progress = st.vig
            bFstr.progress = st.fstr
            markFilters()
            bFx.progress = st.fx
            if (view.sel >= st.texts.size) view.sel = st.texts.size - 1
            val selT = st.texts.getOrNull(view.sel)
            bText.progress = (selT?.size ?: tSize) - 3
            markText(selT?.color ?: tColor)
            val want = selT?.text ?: ""
            if (input.text.toString() != want) {
                syncing = true
                input.setText(want)
                syncing = false
                typing = false
            }
        }

        /** Recalcula la foto girada si hace falta y repinta todo. */
        fun applyState() {
            val key = "${st.rot}|${st.flipH}|${st.flipV}"
            if (key != curKey) {
                try {
                    cur = turned(first, st.rot, st.flipH, st.flipV)
                    curKey = key
                    view.sharp = null
                    sharpKey = ""
                    sharpWant = ""
                    thumbsFn()
                } catch (e: Throwable) {   // sin memoria: se vuelve al paso anterior
                    if (undo.isNotEmpty()) st.set(undo.removeAt(undo.size - 1))
                    CastvToast.makeText(act.applicationContext, "No hay memoria para esto; prueba con otra foto", Toast.LENGTH_LONG).show()
                    syncUi()
                    view.invalidate()
                    topFn()
                    return
                }
            }
            view.bmp = cur
            syncUi()
            view.invalidate()
            topFn()
            refreshSharp()
        }

        snap = {
            undo.add(st.copy())
            if (undo.size > 40) undo.removeAt(0)
            redo.clear()
            topFn()
        }

        snapCheck = {
            if (undo.isNotEmpty() && undo[undo.size - 1].same(st)) {
                undo.removeAt(undo.size - 1)
                topFn()
            }
        }

        fun doUndo() {
            if (undo.isEmpty()) return
            redo.add(st.copy())
            st.set(undo.removeAt(undo.size - 1))
            applyState()
        }

        fun doRedo() {
            if (redo.isEmpty()) return
            undo.add(st.copy())
            st.set(redo.removeAt(redo.size - 1))
            applyState()
        }

        fun doRevert() {
            if (!changed()) return
            snap()
            st.set(State())
            applyState()
        }

        fun redraw() { view.invalidate(); topFn() }

        // ---- Recortar
        fun ratio(w: Int, h: Int) {
            snap()
            view.lock = w.toFloat() / h.toFloat()
            st.cl = 0f; st.cr = 0f; st.ct = 0f; st.cb = 0f
            val target = w.toFloat() / h.toFloat()
            val now = cur.width.toFloat() / cur.height.toFloat()
            if (now > target) {
                val keep = target / now
                st.cl = (1f - keep) / 2f
                st.cr = st.cl
            } else {
                val keep = now / target
                st.ct = (1f - keep) / 2f
                st.cb = st.ct
            }
            syncUi()
            redraw()
        }
        val cropPanel = scroll(
            cards(
                card(ico(R.drawable.ic_tl_crop), "Libre") { snap(); view.lock = 0f; st.cl = 0f; st.cr = 0f; st.ct = 0f; st.cb = 0f; syncUi(); redraw() },
                card(box(1, 1), "1:1") { ratio(1, 1) },
                card(box(4, 3), "4:3") { ratio(4, 3) },
                card(box(16, 9), "16:9") { ratio(16, 9) },
                card(box(3, 4), "3:4") { ratio(3, 4) },
                card(box(9, 16), "9:16") { ratio(9, 16) }
            ),
            label("Arrastra las esquinas y los bordes sobre la foto. Con una proporción elegida solo se mueven las esquinas."),
            angLabel, bAng
        )

        // ---- Girar y voltear (parte del estado: se pueden deshacer)
        fun turn(change: () -> Unit) {
            snap()
            change()
            st.cl = 0f; st.cr = 0f; st.ct = 0f; st.cb = 0f; st.ang = 0f
            applyState()
        }
        val turnPanel = scroll(
            cards(
                card(ico(R.drawable.ic_tl_rotate, true), "Izquierda") { turn { st.rot = (st.rot + 3) % 4 } },
                card(ico(R.drawable.ic_tl_rotate), "Derecha") { turn { st.rot = (st.rot + 1) % 4 } },
                card(ico(R.drawable.ic_tl_flip_h), "Horizontal") { turn { if (st.rot % 2 == 0) st.flipH = !st.flipH else st.flipV = !st.flipV } },
                card(ico(R.drawable.ic_tl_flip_v), "Vertical") { turn { if (st.rot % 2 == 0) st.flipV = !st.flipV else st.flipH = !st.flipH } }
            ),
            label("Al girar o voltear, el recorte y el enderezado se reinician.")
        )

        // ---- Filtros (con miniaturas)
        val thumbImgs = ArrayList<ImageView>()
        val filterBoxes = ArrayList<View>()
        fun filterItem(i: Int): View {
            val img = ImageView(act)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            img.setImageBitmap(thumb)
            img.setColorFilter(ColorMatrixColorFilter(filterMatrix(i, 100)))
            val cap = TextView(act)
            cap.text = FILTERS[i]
            cap.textSize = Tipo.METADATO
            cap.setTextColor(Color.WHITE)
            cap.gravity = Gravity.CENTER
            cap.setSingleLine(true)
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.gravity = Gravity.CENTER_HORIZONTAL
            box.setPadding(dp(act, 3), dp(act, 3), dp(act, 3), dp(act, 3))
            box.addView(img, LinearLayout.LayoutParams(dp(act, 64), dp(act, 64)))
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.topMargin = dp(act, 3)
            box.addView(cap, clp)
            box.setOnClickListener {
                if (st.filter != i) {
                    snap()
                    st.filter = i
                    syncUi()
                    redraw()
                }
            }
            thumbImgs.add(img)
            filterBoxes.add(box)
            return box
        }
        val filterRow = android.widget.HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            val r = LinearLayout(act)
            r.orientation = LinearLayout.HORIZONTAL
            r.setPadding(0, dp(act, 4), 0, dp(act, 6))
            for (i in FILTERS.indices) {
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, 0, dp(act, 8), 0)
                r.addView(filterItem(i), lp)
            }
            addView(r)
        }
        markFilters = {
            for ((k, b) in filterBoxes.withIndex()) {
                b.background = GradientDrawable().apply {
                    setColor(0xFF2A2A2A.toInt())
                    cornerRadius = dp(act, 12).toFloat()
                    setStroke(dp(act, 2), if (k == st.filter) accent else Color.TRANSPARENT)
                }
            }
        }
        thumbsFn = {
            try {
                thumb = thumbOf(cur)
                for (im in thumbImgs) im.setImageBitmap(thumb)
            } catch (e: Throwable) { }
        }
        val filterPanel = scroll(
            filterRow,
            label("Intensidad del filtro"), bFstr
        )

        // ---- Tono (exposición, brillo, contraste, saturación, calidez, tinte, nitidez y viñeta)
        refreshSharp = {
            if (st.sharp == 0) {
                if (view.sharp != null) { view.sharp = null; view.invalidate() }
                sharpKey = ""
                sharpWant = ""
            } else {
                val key = "$curKey|${st.sharp}"
                if (key != sharpKey && key != sharpWant) {
                    sharpWant = key
                    val srcBmp = cur
                    val amount = st.sharp / 100f * 0.7f
                    thread {
                        val out: Bitmap? = try {
                            val sc = minOf(1f, 1280f / maxOf(srcBmp.width, srcBmp.height).toFloat())
                            val small = if (sc < 1f) Bitmap.createScaledBitmap(srcBmp, (srcBmp.width * sc).toInt().coerceAtLeast(1), (srcBmp.height * sc).toInt().coerceAtLeast(1), true) else srcBmp
                            sharpen(small, amount)
                        } catch (e: Throwable) { null }
                        act.runOnUiThread {
                            if (!act.isFinishing && !act.isDestroyed && key == sharpWant) {
                                view.sharp = out
                                sharpKey = key
                                view.invalidate()
                            }
                        }
                    }
                }
            }
        }
        val tonePanel = scroll(
            cards(card(ico(R.drawable.ic_tl_reset), "Restablecer") {
                snap()
                st.bright = 100; st.contrast = 100; st.sat = 100
                st.expo = 100; st.warm = 100; st.tint = 100; st.sharp = 0; st.vig = 0
                syncUi()
                redraw()
                refreshSharp()
            }),
            label("Exposición"), bExpo,
            label("Brillo"), bBright,
            label("Contraste"), bContrast,
            label("Saturación (0 = blanco y negro)"), bSat,
            label("Calidez (frío a cálido)"), bWarm,
            label("Tinte (verde a magenta)"), bTint,
            label("Nitidez (se actualiza al soltar)"), bSharp,
            label("Viñeta"), bVig
        )

        // ---- Colores (los comparten Dibujar y Texto): fila de muestras con la elegida marcada
        val palette = intArrayOf(Color.WHITE, Color.BLACK, 0xFFFFD600.toInt(), 0xFFE53935.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), accent)
        fun swatchRow(pick: (Int) -> Unit): Pair<View, (Int) -> Unit> {
            val dots = ArrayList<View>()
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            fun mark(chosen: Int) {
                for ((k, d) in dots.withIndex()) {
                    val c = palette[k]
                    val on = c == chosen
                    val ring = if (on) (if (ColorUtils.calculateLuminance(c) > 0.5) 0xFF555555.toInt() else Color.WHITE) else 0x66FFFFFF
                    d.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(c)
                        setStroke(dp(act, if (on) 3 else 1), ring)
                    }
                    d.scaleX = if (on) 1.15f else 1f
                    d.scaleY = if (on) 1.15f else 1f
                }
            }
            for (c in palette) {
                val d = View(act)
                d.setOnClickListener { pick(c); mark(c) }
                val lp = LinearLayout.LayoutParams(dp(act, 40), dp(act, 40))
                lp.setMargins(0, dp(act, 6), dp(act, 8), 0)
                row.addView(d, lp)
                dots.add(d)
            }
            return Pair(row, { chosen: Int -> mark(chosen) })
        }

        // ---- Dibujar (pincel y marcador con el dedo; cada trazo es un paso del historial)
        var markPen: () -> Unit = { }
        val penCard = card(ico(R.drawable.ic_im_draw), "Pincel") { view.marker = false; markPen() }
        val markerCard = card(ico(R.drawable.ic_im_marker), "Marcador") { view.marker = true; markPen() }
        markPen = { hl(penCard, !view.marker); hl(markerCard, view.marker) }
        val penRow = swatchRow { c -> view.penColor = c }
        val drawPanel = scroll(
            cards(
                penCard,
                markerCard,
                card(ico(R.drawable.ic_tl_reset), "Quitar último") {
                    if (st.strokes.isNotEmpty()) { snap(); st.strokes = st.strokes.dropLast(1); redraw() }
                },
                card(ico(R.drawable.ic_im_trash), "Borrar todo") {
                    if (st.strokes.isNotEmpty()) { snap(); st.strokes = emptyList(); redraw() }
                }
            ),
            label("Color"), penRow.first,
            label("Grosor"), bPen,
            label("Dibuja con el dedo sobre la foto. «Quitar último» borra el último trazo.")
        )

        // ---- Ocultar (zonas difuminadas o pixeladas)
        var markHide: () -> Unit = { }
        val blurCard = card(ico(R.drawable.ic_im_blur), "Difuminar") { view.hideMode = 0; markHide() }
        val pixelCard = card(ico(R.drawable.ic_im_hide), "Pixelar") { view.hideMode = 1; markHide() }
        markHide = { hl(blurCard, view.hideMode == 0); hl(pixelCard, view.hideMode == 1) }
        val hidePanel = scroll(
            cards(
                blurCard,
                pixelCard,
                card(ico(R.drawable.ic_tl_reset), "Quitar última") {
                    if (st.regions.isNotEmpty()) { snap(); st.regions = st.regions.dropLast(1); redraw() }
                },
                card(ico(R.drawable.ic_im_trash), "Quitar todas") {
                    if (st.regions.isNotEmpty()) { snap(); st.regions = emptyList(); redraw() }
                }
            ),
            label("Intensidad (vale para todas las zonas)"), bFx,
            label("Arrastra un rectángulo sobre lo que quieras ocultar: caras, matrículas, datos.")
        )

        // ---- Formas (flecha, línea, círculo, rectángulo y emojis)
        var markShape: () -> Unit = { }
        val kindCards = ArrayList<View>()
        val emojiViews = ArrayList<TextView>()
        fun kindCard(res: Int, name: String, k: Int): View {
            val v = card(ico(res), name) { view.shapeKind = k; markShape() }
            kindCards.add(v)
            return v
        }
        val arrowCard = kindCard(R.drawable.ic_im_arrow, "Flecha", 1)
        val lineCard = kindCard(R.drawable.ic_im_line, "Línea", 0)
        val ovalCard = kindCard(R.drawable.ic_im_oval, "Círculo", 2)
        val rectCard = kindCard(R.drawable.ic_im_rect, "Rectángulo", 3)
        val kindOf = intArrayOf(1, 0, 2, 3)
        markShape = {
            for ((i, v) in kindCards.withIndex()) hl(v, view.shapeKind == kindOf[i])
            for (ev in emojiViews) {
                ev.background = GradientDrawable().apply {
                    setColor(0xFF2A2A2A.toInt())
                    cornerRadius = dp(act, 12).toFloat()
                    setStroke(dp(act, 2), if (view.shapeKind == 4 && ev.text.toString() == view.shapeLabel) accent else Color.TRANSPARENT)
                }
            }
        }
        val emojiRow = android.widget.HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            val r = LinearLayout(act)
            r.orientation = LinearLayout.HORIZONTAL
            r.setPadding(0, dp(act, 6), 0, dp(act, 6))
            for (em in listOf("😀", "😍", "😂", "👍", "❤\uFE0F", "🔥", "⭐", "✅", "❌", "❓", "❗", "👀", "🎉", "💯")) {
                val tv = TextView(act)
                tv.text = em
                tv.textSize = Tipo.GRANDE
                tv.gravity = Gravity.CENTER
                tv.setOnClickListener { view.shapeKind = 4; view.shapeLabel = em; markShape() }
                emojiViews.add(tv)
                val lp = LinearLayout.LayoutParams(dp(act, 46), dp(act, 46))
                lp.setMargins(0, 0, dp(act, 6), 0)
                r.addView(tv, lp)
            }
            addView(r)
        }
        val shapeRow = swatchRow { c -> view.shapeColor = c }
        val bShape = bar(100, 30) { v -> view.shapeW = 0.003f + v / 100f * 0.03f }
        val shapePanel = scroll(
            cards(
                arrowCard,
                lineCard,
                ovalCard,
                rectCard,
                card(ico(R.drawable.ic_tl_reset), "Quitar última") {
                    if (st.shapes.isNotEmpty()) { snap(); st.shapes = st.shapes.dropLast(1); redraw() }
                },
                card(ico(R.drawable.ic_im_trash), "Borrar todas") {
                    if (st.shapes.isNotEmpty()) { snap(); st.shapes = emptyList(); redraw() }
                }
            ),
            label("Emojis (toca uno y luego toca la foto)"), emojiRow,
            label("Color"), shapeRow.first,
            label("Grosor"), bShape,
            label("Arrastra sobre la foto para dibujar la forma. Un emoji se pone con un toque; si arrastras, queda más grande.")
        )

        // ---- Texto (varios; se elige uno tocándolo y se arrastra para moverlo)
        val textRow = swatchRow { c ->
            tColor = c
            if (view.sel in st.texts.indices) { snap(); setSel { t -> t.copy(color = c) }; redraw() }
        }
        markText = textRow.second
        val textPanel = scroll(
            cards(
                card(ico(R.drawable.ic_im_add), "Añadir") {
                    snap()
                    st.texts = st.texts + TextItem("Texto", tColor, tSize, 0.5f, 0.5f)
                    view.sel = st.texts.size - 1
                    syncUi()
                    redraw()
                    input.requestFocus()
                    input.selectAll()
                },
                card(ico(R.drawable.ic_im_trash), "Quitar") {
                    val i = view.sel
                    if (i in st.texts.indices) {
                        snap()
                        st.texts = st.texts.filterIndexed { k, _ -> k != i }
                        view.sel = st.texts.size - 1
                        syncUi()
                        redraw()
                    }
                }
            ),
            input,
            textRow.first,
            label("Tamaño del texto"), bText,
            label("Toca un texto para elegirlo y arrástralo para moverlo.")
        )
        view.onSelect = { syncUi() }
        markPen()
        penRow.second(view.penColor)
        markHide()
        markShape()
        shapeRow.second(view.shapeColor)
        textRow.second(tColor)

        val panels = listOf(cropPanel, turnPanel, filterPanel, tonePanel, drawPanel, hidePanel, shapePanel, textPanel)
        val tabNames = listOf("Recortar", "Girar", "Filtros", "Tono", "Dibujar", "Ocultar", "Formas", "Texto")
        val tabIcons = intArrayOf(R.drawable.ic_tl_crop, R.drawable.ic_tl_rotate, R.drawable.ic_tl_filter, R.drawable.ic_tl_tune,
            R.drawable.ic_im_draw, R.drawable.ic_im_hide, R.drawable.ic_im_shape, R.drawable.ic_tl_text)
        val tabs = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF181818.toInt())
        }
        // Con 7 pestañas ya no caben todas: la fila se desliza y deja ver media pestaña como pista
        val tabW = (act.resources.displayMetrics.widthPixels / 5.5f).toInt()
        val tabsScroll = android.widget.HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(0xFF181818.toInt())
            addView(tabs)
        }
        val tabViews = ArrayList<TextView>()
        val tabImgs = ArrayList<ImageView>()
        fun pick(i: Int) {
            panel.removeAllViews()
            panel.addView(panels[i])
            view.tool = i
            view.invalidate()
            for ((k, t) in tabViews.withIndex()) {
                val on = k == i
                t.setTextColor(if (on) accent else Color.WHITE)
                t.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
                tabImgs[k].setColorFilter(if (on) accent else Color.WHITE)
                tabImgs[k].alpha = if (on) 1f else 0.7f
            }
        }
        for ((i, n) in tabNames.withIndex()) {
            val img = ImageView(act)
            img.setImageResource(tabIcons[i])
            val t = TextView(act)
            t.text = n
            t.textSize = Tipo.METADATO
            t.gravity = Gravity.CENTER
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(0, dp(act, 8), 0, dp(act, 8))
                addView(img, LinearLayout.LayoutParams(dp(act, 24), dp(act, 24)))
                addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                setOnClickListener { pick(i) }
            }
            tabViews.add(t)
            tabImgs.add(img)
            tabs.addView(col, LinearLayout.LayoutParams(tabW, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        // ---- Barra superior: deshacer, rehacer, Revertir y Guardar
        fun circle(res: Int, desc: String, onClick: () -> Unit): ImageView = ImageView(act).apply {
            setImageResource(res)
            setColorFilter(Color.WHITE)
            val pd = dp(act, 10)
            setPadding(pd, pd, pd, pd)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0x33FFFFFF)
            }
            contentDescription = desc
            setOnClickListener { onClick() }
        }
        val bUndo = circle(R.drawable.ic_tl_reset, "Deshacer") { doUndo() }
        val bRedo = circle(R.drawable.ic_tl_redo, "Rehacer") { doRedo() }
        val bRevert = TextView(act).apply {
            text = "Revertir"
            textSize = Tipo.FILA
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10))
            setOnClickListener { doRevert() }
        }
        val save = TextView(act).apply {
            text = "Guardar"
            textSize = Tipo.FILA
            setTextColor(onAccent)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(act, 18), dp(act, 9), dp(act, 18), dp(act, 9))
            background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(act, 20).toFloat()
            }
        }
        topFn = {
            val canUndo = undo.isNotEmpty()
            val canRedo = redo.isNotEmpty()
            bUndo.isEnabled = canUndo
            bUndo.alpha = if (canUndo) 1f else 0.35f
            bRedo.isEnabled = canRedo
            bRedo.alpha = if (canRedo) 1f else 0.35f
            bRevert.isEnabled = changed()
            bRevert.alpha = if (changed()) 1f else 0.35f
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6))
            val big = LinearLayout.LayoutParams(dp(act, 44), dp(act, 44))
            big.setMargins(0, 0, dp(act, 10), 0)
            addView(bUndo, big)
            addView(bRedo, LinearLayout.LayoutParams(dp(act, 44), dp(act, 44)))
            addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
            addView(bRevert)
            addView(save)
        }
        save.setOnClickListener {
            HojaAlerta(act)
                .setTitle("Guardar como")
                .setItems(arrayOf<CharSequence>("JPG (pesa menos)", "PNG (sin pérdida)")) { _, which ->
                    write(act, first, st.copy(), which == 1, name) { ok -> if (ok) dlg.dismiss() }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        // [IMG-2 paso 5] Botón de comparar: mientras se mantiene pulsado se ve la foto original
        val bCompare = circle(R.drawable.ic_im_compare, "Comparar con el original (mantén pulsado)") { }
        bCompare.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x99000000.toInt())
        }
        bCompare.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { view.showOrig = true; view.invalidate(); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { view.showOrig = false; view.invalidate(); true }
                else -> true
            }
        }
        val stage = FrameLayout(act)
        stage.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val cmpLp = FrameLayout.LayoutParams(dp(act, 44), dp(act, 44), Gravity.TOP or Gravity.END)
        cmpLp.setMargins(0, dp(act, 8), dp(act, 8), 0)
        stage.addView(bCompare, cmpLp)

        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF101010.toInt())
            fitsSystemWindows = true
            addView(top)
            addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tabsScroll)
            addView(panel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 210)))
        }
        pick(0)
        topFn()
        markFilters()
        dlg.setContentView(root)
        dlg.show()
        val w = dlg.window   // cubre también la franja de arriba, que dejaba ver la pantalla anterior
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            w.setBackgroundDrawable(ColorDrawable(0xFF101010.toInt()))
            try {
                w.statusBarColor = 0xFF101010.toInt()
                w.navigationBarColor = 0xFF101010.toInt()
            } catch (e: Exception) { }
        }
    }

    /** Guarda el resultado en Descargas (Android 10 o más) como «nombre (editado)». */
    private fun write(act: Activity, orig: Bitmap, st: State, png: Boolean, name: String, done: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 29) {
            CastvToast.makeText(act.applicationContext, "Para guardar la imagen hace falta Android 10 o más", Toast.LENGTH_LONG).show()
            done(false)
            return
        }
        if (running) { done(false); return }
        running = true
        CastvToast.makeText(act.applicationContext, "Guardando imagen…", Toast.LENGTH_SHORT).show()
        thread {
            var uri: Uri? = null
            var fileName = ""
            val ok = try {
                val src = turned(orig, st.rot, st.flipH, st.flipV)
                val w = cropW(src, st)
                val h = cropH(src, st)
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(out)
                if (!png) c.drawColor(Color.WHITE)
                paintTo(c, src, st, RectF(0f, 0f, w.toFloat(), h.toFloat()))
                val sharpOut = if (st.sharp > 0) sharpen(out, st.sharp / 100f * 0.7f) else out
                val base = name.substringBeforeLast('.').ifBlank { "imagen" } + " (editado)"
                fileName = base + if (png) ".png" else ".jpg"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, if (png) "image/png" else "image/jpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, CastvFolders.rel(CastvFolders.FOTOS_EDITADAS))   // [CARPETAS-1]
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val res = act.contentResolver
                val u = res.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                uri = u
                if (u == null) {
                    false
                } else {
                    val wrote = res.openOutputStream(u)?.use {
                        sharpOut.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
                    } ?: false
                    if (wrote) {
                        val fin = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                        res.update(u, fin, null, null)
                    } else {
                        try { res.delete(u, null, null) } catch (e: Exception) { }
                    }
                    wrote
                }
            } catch (e: Exception) {
                DebugLog.err("ImageEdit.write", e)
                try { uri?.let { act.contentResolver.delete(it, null, null) } } catch (x: Exception) { }
                false
            } catch (e: OutOfMemoryError) {
                try { uri?.let { act.contentResolver.delete(it, null, null) } } catch (x: Exception) { }
                false
            }
            running = false
            act.runOnUiThread {
                if (ok) {
                    SavedFile.offer(act, "🖼", fileName, uri)
                } else {
                    CastvToast.makeText(act.applicationContext, "No se pudo guardar la imagen", Toast.LENGTH_LONG).show()
                }
                done(ok)
            }
        }
    }
}
