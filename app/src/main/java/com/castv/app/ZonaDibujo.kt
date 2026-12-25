package com.castv.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.nio.ByteBuffer

/**
 * [ZONA-DIBUJO-1] Pide una imagen a la cámara y deja dibujar con el dedo el rectángulo que se vigila.
 * La imagen se obtiene igual que en [CamAlertaService] (mismo flujo ligero y misma proporción), así el dibujo coincide
 * con lo que se compara. No guarda la imagen.
 */
object ZonaDibujo {
    private const val W = 640
    private const val H = 360

    /** Copia un cuadro RGBA de un [ImageReader] a un Bitmap de [ancho] × [alto]. */
    fun aBitmap(buf: ByteBuffer, rowStride: Int, pixelStride: Int, ancho: Int, alto: Int): Bitmap {
        val datos = buf.duplicate()
        datos.rewind()
        val todo = ByteBuffer.allocate(rowStride * alto)
        if (datos.remaining() > todo.capacity()) datos.limit(todo.capacity())
        todo.put(datos)
        todo.rewind()
        val conRelleno = Bitmap.createBitmap(rowStride / pixelStride, alto, Bitmap.Config.ARGB_8888)
        conRelleno.copyPixelsFromBuffer(todo)
        return if (conRelleno.width == ancho) conRelleno else Bitmap.createBitmap(conRelleno, 0, 0, ancho, alto)
    }

    private class Lienzo(ctx: Activity, private val alCambiar: (Boolean) -> Unit) : View(ctx) {
        var foto: Bitmap? = null
            set(v) { field = v; invalidate() }
        /** Rectángulo en % de la imagen (x0, y0, x1, y1), o null si aún no se dibujó. */
        var zona: IntArray? = null
        private val pintura = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val donde = RectF()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(w, w * H / W)
        }

        override fun onDraw(canvas: Canvas) {
            donde.set(0f, 0f, width.toFloat(), height.toFloat())
            val f = foto
            if (f == null) canvas.drawColor(Color.DKGRAY) else canvas.drawBitmap(f, null, donde, pintura)
            val z = zona ?: return
            val r = RectF(z[0] * width / 100f, z[1] * height / 100f, z[2] * width / 100f, z[3] * height / 100f)
            pintura.style = Paint.Style.FILL
            pintura.color = 0x40FFEB3B
            canvas.drawRect(r, pintura)
            pintura.style = Paint.Style.STROKE
            pintura.strokeWidth = 6f
            pintura.color = Color.YELLOW
            canvas.drawRect(r, pintura)
            pintura.style = Paint.Style.FILL
            pintura.color = Color.BLACK   // drawBitmap usa la transparencia de la pintura
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (foto == null || width == 0 || height == 0) return true
            val x = (e.x * 100 / width).toInt().coerceIn(0, 100)
            val y = (e.y * 100 / height).toInt().coerceIn(0, 100)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    zona = intArrayOf(x, y, x, y)
                    alCambiar(false)
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val z = zona ?: return true
                    z[2] = x
                    z[3] = y
                    alCambiar(Math.abs(z[2] - z[0]) >= AlertaReglas.LADO_MINIMO && Math.abs(z[3] - z[1]) >= AlertaReglas.LADO_MINIMO)
                }
            }
            invalidate()
            return true
        }
    }

    fun pedir(a: Activity, cam: Cameras.Cam, listo: (Int) -> Unit) {
        val dp = a.resources.displayMetrics.density
        val ui = Handler(Looper.getMainLooper())
        val dialogo = Dialog(a, android.R.style.Theme_Black_NoTitleBar)
        val root = LinearLayout(a)
        root.orientation = LinearLayout.VERTICAL
        root.gravity = Gravity.CENTER_VERTICAL
        root.setBackgroundColor(Color.BLACK)
        val texto = TextView(a)
        texto.text = "Pidiendo una imagen a la cámara…"
        texto.textSize = 15f
        texto.setTextColor(Color.WHITE)
        texto.setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (12 * dp).toInt())
        root.addView(texto)
        val usar = Button(a)
        usar.text = "Usar esta zona"
        usar.isEnabled = false
        DevUi.pill(usar)
        val lienzo = Lienzo(a) { vale -> usar.isEnabled = vale }
        root.addView(lienzo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(usar)
        val cancelar = Button(a)
        cancelar.text = "Cancelar"
        DevUi.pill(cancelar)
        cancelar.setOnClickListener { dialogo.dismiss() }
        root.addView(cancelar)

        var lib: LibVLC? = null
        var player: MediaPlayer? = null
        var reader: ImageReader? = null
        var hilo: HandlerThread? = null
        var cerrado = false

        fun soltar() {
            try { player?.let { it.stop(); it.vlcVout.detachViews(); it.release() } } catch (e: Throwable) { DebugLog.add("ZONA cerrar: " + e.javaClass.simpleName) }
            player = null
            try { reader?.close() } catch (e: Throwable) { DebugLog.add("ZONA lector: " + e.javaClass.simpleName) }
            reader = null
            hilo?.quitSafely()
            hilo = null
            try { lib?.release() } catch (e: Throwable) { DebugLog.add("ZONA vlc: " + e.javaClass.simpleName) }
            lib = null
        }

        fun abrir(c: Cameras.Cam, r: Cameras.Route) {
            if (cerrado) return
            try {
                val h = HandlerThread("cam-zona").also { it.start() }
                hilo = h
                val rd = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 3)
                reader = rd
                var vistos = 0
                rd.setOnImageAvailableListener({ lector ->
                    var img: android.media.Image? = null
                    try {
                        img = lector.acquireLatestImage()
                        if (img != null && ++vistos == 3) {
                            val p = img.planes[0]
                            val foto = aBitmap(p.buffer, p.rowStride, p.pixelStride, W, H)
                            ui.post {
                                if (!cerrado) {
                                    lienzo.foto = foto
                                    texto.text = "Arrastra el dedo para marcar la zona que se vigila"
                                    soltar()
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        DebugLog.add("ZONA imagen: " + e.javaClass.simpleName)
                    } finally { img?.close() }
                }, Handler(h.looper))
                val l = LibVLC(a.applicationContext, arrayListOf("--rtsp-tcp", "--vout=android-display",
                    "--android-display-chroma", "RV32"))
                lib = l
                val p = MediaPlayer(l)
                player = p
                val vout = p.vlcVout
                vout.setVideoSurface(rd.surface, null)
                vout.setWindowSize(W, H)
                vout.attachViews()
                val m = Media(l, Uri.parse(Cameras.urlFor(c, r)))
                m.setHWDecoderEnabled(false, false)
                m.addOption(":no-audio")
                m.addOption(":network-caching=600")
                if (c.user.isNotEmpty()) {
                    m.addOption(":rtsp-user=" + c.user)
                    m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
                }
                p.media = m
                m.release()
                p.play()
            } catch (e: Throwable) {
                DebugLog.add("ZONA abrir: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
                texto.text = "No se pudo abrir la cámara"
                soltar()
            }
        }

        usar.setOnClickListener {
            val z = lienzo.zona ?: return@setOnClickListener
            dialogo.dismiss()
            listo(AlertaReglas.zonaDibujada(z[0], z[1], z[2], z[3]))
        }
        dialogo.setOnDismissListener {
            cerrado = true
            ui.removeCallbacksAndMessages(null)
            soltar()
        }
        dialogo.setContentView(root)
        dialogo.show()

        val app = a.applicationContext
        Thread {
            val usarCam = if (Cameras.hasSub(cam)) CamRemoto.conCalidad(cam, true) else cam
            val ruta = try { CamRemoto.ruta(app, usarCam, 1500).route } catch (e: Throwable) { Cameras.resolve(usarCam) }
            ui.post { abrir(usarCam, ruta) }
        }.start()
        ui.postDelayed({
            if (!cerrado && lienzo.foto == null) {
                texto.text = "La cámara no dio imagen. Cancela e inténtalo de nuevo."
                soltar()
            }
        }, 20_000L)
    }
}
