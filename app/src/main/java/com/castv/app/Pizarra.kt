package com.castv.app

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

const val REQ_PDF = 4742
private const val W = 1280
private const val H = 720

/** [PIZARRA-1] PDF página a página o pizarra blanca en la TV, con dibujo y puntero. Cada cambio va como una imagen. */
object Pizarra {
    private var pdf: PdfRenderer? = null
    private var page = 0
    private var base: Bitmap? = null
    private val strokes = HashMap<Int, ArrayList<Path>>()   // por página; -1 = pizarra sin documento
    private var point: PointF? = null
    private var pointing = false
    private var view: View? = null
    @Volatile private var pending: Bitmap? = null
    private var sending = false

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 7f; color = Color.RED
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFF1744.toInt() }

    private fun key() = if (pdf == null) -1 else page

    private fun compose(): Bitmap {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val b = base
        if (b == null) c.drawColor(Color.WHITE) else {
            c.drawColor(Color.BLACK)
            c.drawBitmap(b, (W - b.width) / 2f, (H - b.height) / 2f, null)
        }
        strokes[key()]?.forEach { c.drawPath(it, ink) }
        point?.let { c.drawCircle(it.x, it.y, 18f, dot) }
        return out
    }

    /** Repinta el teléfono y manda a la TV; si llegan varios cambios seguidos, solo viaja el último. */
    private fun update(a: MainActivity) {
        view?.invalidate()
        synchronized(this) {
            pending = compose()
            if (sending) return
            sending = true
        }
        val app = a.applicationContext
        thread {
            while (true) {
                val bmp = synchronized(this) {
                    val x = pending
                    pending = null
                    if (x == null) sending = false
                    x
                } ?: break
                val error = try {
                    val os = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, os)
                    FotosTv.mandarJpeg(os.toByteArray(), "Pizarra")
                } catch (e: Exception) { DebugLog.err("PIZARRA enviar", e); "No se pudo enviar a la TV" }
                if (error != null) a.runOnUiThread { CastvToast.makeText(app, error, Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun render() {
        val doc = pdf ?: run { base = null; return }
        val p = doc.openPage(page)
        try {
            val k = minOf(W.toFloat() / p.width, H.toFloat() / p.height)
            val b = Bitmap.createBitmap((p.width * k).toInt().coerceAtLeast(1), (p.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            b.eraseColor(Color.WHITE)
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            base = b
        } finally { p.close() }
    }

    fun abrirPdf(a: MainActivity, uri: Uri) {
        try {
            val fd = a.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("sin archivo")
            val doc = PdfRenderer(fd)
            pdf?.close()
            pdf = doc
            page = 0; point = null; strokes.clear()
            render()
            update(a)
        } catch (e: Exception) {
            DebugLog.err("PIZARRA pdf", e)
            CastvToast.makeText(a, "No pude abrir ese PDF (¿tiene contraseña?)", Toast.LENGTH_LONG).show()
        }
    }

    private class Lienzo(c: Context, val changed: () -> Unit) : View(c) {
        private val area = RectF()
        private var path: Path? = null
        override fun onDraw(canvas: Canvas) {
            val k = minOf(width.toFloat() / W, height.toFloat() / H)
            area.set((width - W * k) / 2f, (height - H * k) / 2f, (width + W * k) / 2f, (height + H * k) / 2f)
            canvas.drawBitmap(compose(), null, area, null)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (area.width() <= 0f) return true
            val x = (e.x - area.left) * W / area.width()
            val y = (e.y - area.top) * H / area.height()
            if (pointing) point = PointF(x, y)
            else when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> path = Path().also {
                    it.moveTo(x, y); it.lineTo(x + 0.5f, y)
                    strokes.getOrPut(key()) { ArrayList() }.add(it)
                }
                MotionEvent.ACTION_MOVE -> path?.lineTo(x, y)
            }
            invalidate()
            if (e.actionMasked == MotionEvent.ACTION_UP) changed()
            return true
        }
    }

    fun abrir(a: MainActivity) {
        if (TvController.tvIp == null) { CastvToast.makeText(a, "Primero elige tu TV (Más › Elegir TV)", Toast.LENGTH_LONG).show(); return }
        if (FotosTv.enMarcha()) { CastvToast.makeText(a, "Termina primero «Fotos a la TV»", Toast.LENGTH_LONG).show(); return }
        a.stopCurrentPlayback()
        val old = a.requestedOrientation
        a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar)
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val lienzo = Lienzo(a) { update(a) }
        view = lienzo
        root.addView(lienzo, LinearLayout.LayoutParams(-1, 0, 1f))
        var row = LinearLayout(a)
        fun boton(t: String, onClick: (Button) -> Unit) {
            val b = Button(a)
            b.text = t
            b.setOnClickListener { onClick(b) }
            row.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        fun pasar(d: Int) {
            val doc = pdf ?: return
            val n = (page + d).coerceIn(0, doc.pageCount - 1)
            if (n == page) return
            page = n; point = null
            render()
            update(a)
        }
        boton("◀") { pasar(-1) }
        boton("✏️ Dibujar") { pointing = !pointing; point = null; it.text = if (pointing) "📍 Puntero" else "✏️ Dibujar"; update(a) }
        boton("▶") { pasar(+1) }
        root.addView(row)
        row = LinearLayout(a)
        boton("Abrir PDF") {
            a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf"), REQ_PDF)
        }
        boton("Deshacer") { strokes[key()]?.let { l -> if (l.isNotEmpty()) l.removeAt(l.size - 1) }; update(a) }
        boton("Borrar") { strokes.remove(key()); point = null; update(a) }
        boton("Salir") { dlg.dismiss() }
        root.addView(row)
        dlg.setContentView(root)
        dlg.setOnDismissListener {
            a.requestedOrientation = old
            view = null; pending = null; base = null; point = null; pointing = false
            strokes.clear()
            pdf?.close(); pdf = null
            FotosTv.soltarJpeg()
        }
        dlg.show()
        dlg.window?.setLayout(-1, -1)
        update(a)
    }
}
