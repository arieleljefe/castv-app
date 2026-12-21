package com.castv.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * [FOTOS-APP-1] Visor de fotos del teléfono, a pantalla completa y sin pantalla nueva (es un cuadro, como «Reproduciendo»).
 * Deslizar de lado = foto anterior o siguiente; pellizcar o doble toque = acercar; un toque = mostrar u ocultar los botones;
 * ▶ = pase de diapositivas (cada 4 s); 📺 = manda a la TV desde esta foto (con `FotosTv`). Lee las fotos con el selector del sistema
 * (solo lo que elijas) y las baja de tamaño al de la pantalla para no llenar la memoria; respeta la rotación de la foto (EXIF).
 */
object PhotoViewer {
    private const val SLIDE_MS = 4000L

    fun show(a: Activity, uris: List<Uri>, alVolver: (() -> Unit)? = null, alColeccion: ((Uri) -> Unit)? = null, toTv: (List<Uri>) -> Unit) {   // [COLECCIONES-2] alColeccion: la foto que se ve
        if (uris.isEmpty()) return
        val dm = a.resources.displayMetrics
        val maxDim = (maxOf(dm.widthPixels, dm.heightPixels) * 1.5f).toInt().coerceIn(1024, 3072)
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val ui = Handler(Looper.getMainLooper())
        val cache = HashMap<Int, Bitmap>()
        var index = 0
        var slide = false
        var barsOn = true

        val root = FrameLayout(a)
        root.setBackgroundColor(0xFF000000.toInt())
        val zoom = ZoomView(a)
        root.addView(zoom, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        fun dp(v: Int): Int = (v * dm.density).toInt()
        fun chip(t: String): TextView = TextView(a).apply {
            text = t
            textSize = Tipo.PANTALLA
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }

        val counter = chip("")
        val close = chip("✕")
        val play = chip("▶")
        val tv = chip("📺")
        val col = chip("📚")   // [COLECCIONES-2]
        val leer = chip("🔤")   // [OCR-43]
        val bar = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(8), dp(28), dp(8), dp(8))
            addView(close)
            addView(counter, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(play)
            if (alColeccion != null) addView(col)   // [COLECCIONES-2]
            addView(leer)
            addView(tv)
        }
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        fun go(i: Int) {
            val n = uris.size
            index = ((i % n) + n) % n
            counter.text = (index + 1).toString() + " / " + n
            val want = index
            val have = cache[want]
            // fuera de la vecindad no se guarda nada (ya no se pinta)
            val iter = cache.keys.iterator()
            while (iter.hasNext()) { val k = iter.next(); if (k < want - 1 || k > want + 1) iter.remove() }
            if (have != null) {
                zoom.setBitmap(have)
            } else {
                thread {
                    val b = decode(a, uris[want], maxDim)
                    ui.post {
                        if (!dlg.isShowing) return@post
                        if (b == null) { if (index == want) CastvToast.makeText(a, "No se pudo abrir esta foto", android.widget.Toast.LENGTH_SHORT).show(); return@post }
                        cache[want] = b
                        if (index == want) zoom.setBitmap(b)
                    }
                }
            }
            // se prepara la siguiente para que el paso sea inmediato
            val nx = (index + 1) % n
            if (n > 1 && cache[nx] == null) {
                thread {
                    val b = decode(a, uris[nx], maxDim)
                    ui.post { if (b != null && dlg.isShowing && cache[nx] == null) cache[nx] = b }   // lo que sobre se descarta en el próximo paso
                }
            }
        }

        val tick = object : Runnable {
            override fun run() {
                if (!slide || !dlg.isShowing) return
                go(index + 1)
                ui.postDelayed(this, SLIDE_MS)
            }
        }
        fun setSlide(on: Boolean) {
            slide = on
            play.text = if (on) "⏸" else "▶"
            ui.removeCallbacks(tick)
            if (on) { ui.postDelayed(tick, SLIDE_MS); if (barsOn) { barsOn = false; bar.visibility = View.GONE } }
        }

        zoom.onSwipe = { dir -> go(index + dir) }
        zoom.onTap = {
            barsOn = !barsOn
            bar.visibility = if (barsOn) View.VISIBLE else View.GONE
        }
        close.setOnClickListener { dlg.cancel() }
        play.setOnClickListener { setSlide(!slide) }
        col.setOnClickListener { setSlide(false); alColeccion?.invoke(uris[index]) }   // [COLECCIONES-2] el diálogo se abre encima del visor
        leer.setOnClickListener { setSlide(false); TextoFoto.leer(a, uris[index]) }   // [OCR-43]
        tv.setOnClickListener {
            val from = index
            dlg.dismiss()
            toTv(uris.subList(from, uris.size) + uris.subList(0, from))
        }
        dlg.setOnDismissListener { slide = false; ui.removeCallbacks(tick); cache.clear() }
        dlg.setOnCancelListener { alVolver?.invoke() }   // [MAS-VOLVER-4] Atrás o ✕ (no al mandar a la TV)
        dlg.setContentView(root)
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        dlg.show()
        go(0)
    }

    /** Lee la foto con el tamaño justo (potencia de 2 sin pasarse de [maxDim]) y la gira según su EXIF. */
    internal fun decode(ctx: Context, u: Uri, maxDim: Int): Bitmap? {
        try {
            val cr = ctx.contentResolver
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) }
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            var ss = 1
            while (o.outWidth / (ss * 2) >= maxDim || o.outHeight / (ss * 2) >= maxDim) ss *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = ss
            val bmp = cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return null
            var deg = 0
            if (Build.VERSION.SDK_INT >= 24) {
                try {
                    cr.openInputStream(u)?.use { s ->
                        deg = when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                            else -> 0
                        }
                    }
                } catch (e: Exception) { }
            }
            if (deg == 0) return bmp
            val m = Matrix()
            m.postRotate(deg.toFloat())
            return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        } catch (e: Throwable) {   // también falta de memoria: esa foto no se muestra, la app sigue
            DebugLog.add("FOTOS-APP: no se pudo leer una foto (" + e.javaClass.simpleName + ")")
            return null
        }
    }

    /** Imagen con zoom (pellizco y doble toque), arrastre al estar acercada y deslizar de lado al estar entera. */
    private class ZoomView(ctx: Context) : ImageView(ctx) {
        var onSwipe: ((Int) -> Unit)? = null
        var onTap: (() -> Unit)? = null
        private val m = Matrix()
        private val v9 = FloatArray(9)
        private var bw = 0
        private var bh = 0
        private var minS = 1f

        private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { zoomTo(scale() * d.scaleFactor, d.focusX, d.focusY); return true }
        })
        private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap?.invoke(); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (scale() > minS * 1.05f) fit() else zoomTo(minS * 2.5f, e.x, e.y)
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (scale() > minS * 1.05f && !scaler.isInProgress) { m.postTranslate(-dx, -dy); clamp(); imageMatrix = m }
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (scale() <= minS * 1.05f && Math.abs(vx) > 800f && Math.abs(vx) > Math.abs(vy) * 1.5f) {
                    onSwipe?.invoke(if (vx < 0f) 1 else -1)
                    return true
                }
                return false
            }
        })

        init { scaleType = ScaleType.MATRIX }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            scaler.onTouchEvent(e)
            taps.onTouchEvent(e)
            return true
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            fit()
        }

        fun setBitmap(b: Bitmap) {
            setImageBitmap(b)
            bw = b.width
            bh = b.height
            fit()
        }

        private fun scale(): Float { m.getValues(v9); return v9[Matrix.MSCALE_X] }

        private fun fit() {
            if (bw == 0 || bh == 0 || width == 0 || height == 0) return
            val s = minOf(width.toFloat() / bw, height.toFloat() / bh)
            minS = s
            m.reset()
            m.postScale(s, s)
            m.postTranslate((width - bw * s) / 2f, (height - bh * s) / 2f)
            imageMatrix = m
        }

        private fun zoomTo(target: Float, fx: Float, fy: Float) {
            val cur = scale()
            if (cur <= 0f) return
            val t = target.coerceIn(minS, minS * 6f)
            val f = t / cur
            m.postScale(f, f, fx, fy)
            clamp()
            imageMatrix = m
        }

        /** Mantiene la foto dentro de la pantalla (centrada si es más chica). */
        private fun clamp() {
            val r = RectF(0f, 0f, bw.toFloat(), bh.toFloat())
            m.mapRect(r)
            var dx = 0f
            var dy = 0f
            if (r.width() <= width) dx = (width - r.width()) / 2f - r.left
            else if (r.left > 0f) dx = -r.left
            else if (r.right < width) dx = width - r.right
            if (r.height() <= height) dy = (height - r.height()) / 2f - r.top
            else if (r.top > 0f) dy = -r.top
            else if (r.bottom < height) dy = height - r.bottom
            m.postTranslate(dx, dy)
        }
    }
}
