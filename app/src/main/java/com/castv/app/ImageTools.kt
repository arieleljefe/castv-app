package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

/**
 * [IMG-4] Reducir fotos: una o varias fotos del teléfono se guardan en Descargas como «nombre (reducida).jpg» con el lado mayor y la
 * calidad que se elijan (se respeta el giro de la foto; si tenía transparencia queda sobre blanco). El original no se toca.
 * [IMG-5] Fotos a PDF: varias fotos, en el orden que se elija (flechas arriba y abajo), a un solo PDF en Descargas como
 * «nombre (fotos).pdf», con páginas A4 con márgenes o del tamaño de cada foto.
 * Mismo candado (Mp3Converter.running) que el resto de conversiones y descargas. No guarda ni escribe en el /log nombres ni enlaces (R9).
 */
object ImageTools {
    const val MAX_FILES = 40
    private const val SUF_REDUCED = " (reducida)"
    private const val SUF_PDF = " (fotos)"
    private val sides = intArrayOf(0, 3000, 2048, 1600, 1280, 1024, 800)   // 0 = sin cambiar el tamaño
    private val qualities = intArrayOf(90, 80, 65)

    @Volatile private var cancelFlag = false
    private val main = Handler(Looper.getMainLooper())

    private class Pic(val uri: Uri, val name: String, val bytes: Long)

    /** Las fotos elegidas en el selector de archivos de Android (una o varias). */
    fun urisFrom(data: Intent): List<Uri> {
        val got = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (k in 0 until clip.itemCount) got.add(clip.getItemAt(k).uri)
        } else {
            data.data?.let { got.add(it) }
        }
        return got
    }

    private fun busy(): Boolean = Mp3Converter.running.get() || LinkDownload.running.get()

    private fun picsOf(ctx: Context, uris: List<Uri>): ArrayList<Pic> {
        val out = ArrayList<Pic>()
        for (u in uris.take(MAX_FILES)) {
            var nm = "foto"
            var sz = 0L
            try {
                ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        nm = c.getString(0) ?: "foto"
                        if (!c.isNull(1)) sz = c.getLong(1)
                    }
                }
            } catch (e: Exception) { }
            out.add(Pic(u, nm, sz))
        }
        return out
    }

    /** Foto ya derecha (según su EXIF) y con el lado mayor como máximo [maxSide]; 0 = sin cambiar el tamaño. null si no se pudo leer. */
    private fun load(ctx: Context, u: Uri, maxSide: Int): Bitmap? {
        val cr = ctx.contentResolver
        val opt = BitmapFactory.Options()
        opt.inJustDecodeBounds = true
        cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opt) }
        if (opt.outWidth <= 0 || opt.outHeight <= 0) return null
        val cap = if (maxSide > 0) maxSide else Int.MAX_VALUE
        var sample = 1
        while (maxOf(opt.outWidth, opt.outHeight) / (sample * 2) >= cap) sample *= 2
        val dec = BitmapFactory.Options()
        dec.inSampleSize = sample
        var bmp = cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, dec) } ?: return null
        var deg = 0
        try {
            cr.openInputStream(u)?.use { s ->
                val o = android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
                if (o == 6) deg = 90 else if (o == 3) deg = 180 else if (o == 8) deg = 270
            }
        } catch (e: Exception) { }
        val longSide = maxOf(bmp.width, bmp.height)
        val k = if (longSide > cap) cap.toFloat() / longSide.toFloat() else 1f
        if (deg != 0 || k < 1f) {
            val mx = Matrix()
            if (k < 1f) mx.postScale(k, k)
            if (deg != 0) mx.postRotate(deg.toFloat())
            val nb = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
            if (nb !== bmp) bmp.recycle()
            bmp = nb
        }
        return bmp
    }

    /** Un JPG no tiene transparencia: si la foto la tiene, se pone sobre blanco. */
    private fun flat(b: Bitmap): Bitmap {
        if (!b.hasAlpha()) return b
        val o = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(o)
        c.drawColor(Color.WHITE)
        c.drawBitmap(b, 0f, 0f, null)
        b.recycle()
        return o
    }

    private fun mb(bytes: Long): String {
        val v = bytes / 1048576.0
        return String.format(java.util.Locale.getDefault(), if (v < 10.0) "%.1f MB" else "%.0f MB", v)
    }

    private fun progressDialog(act: Activity, title: String, text: String): AlertDialog {
        cancelFlag = false
        val d = AlertDialog.Builder(act)
            .setTitle(title)
            .setMessage(text)
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancelFlag = true
            d.setMessage("Cancelando…")
        }
        return d
    }

    private fun say(act: Activity, d: AlertDialog, text: String) {
        main.post {
            if (!act.isFinishing && !act.isDestroyed && d.isShowing && !cancelFlag) d.setMessage(text)
        }
    }

    private fun spinnerRow(act: Activity, label: String, options: Array<String>, sel: Int): Pair<LinearLayout, Spinner> {
        val dens = act.resources.displayMetrics.density
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val tv = TextView(act)
        tv.text = label
        tv.textSize = 16f
        val spn = Spinner(act)
        spn.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, options)
        spn.setSelection(sel)
        row.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        row.addView(spn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = (12 * dens).toInt() })
        return Pair(row, spn)
    }

    // ------------------------------------------------------------ IMG-4 Reducir fotos

    fun reduce(act: Activity, uris: List<Uri>) {
        if (act.isFinishing || act.isDestroyed || uris.isEmpty()) return
        if (busy()) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        if (uris.size > MAX_FILES) Toast.makeText(act.applicationContext, "Máximo $MAX_FILES fotos a la vez: se toman las primeras", Toast.LENGTH_LONG).show()
        val pics = picsOf(act.applicationContext, uris)
        val dens = act.resources.displayMetrics.density
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding((20 * dens).toInt(), (8 * dens).toInt(), (20 * dens).toInt(), (4 * dens).toInt())
        val head = TextView(act)
        head.text = (if (pics.size == 1) "1 foto" else pics.size.toString() + " fotos") + ". Se guarda una copia más pequeña; la original no se toca."
        head.textSize = 14f
        box.addView(head, LinearLayout.LayoutParams(match, wrap))
        val sizeRow = spinnerRow(act, "Lado mayor", arrayOf("Original", "3000 px", "2048 px", "1600 px · ideal", "1280 px", "1024 px", "800 px"), 3)
        val qualRow = spinnerRow(act, "Calidad", arrayOf("Alta", "Media · ideal", "Baja · pesa menos"), 1)
        box.addView(sizeRow.first, LinearLayout.LayoutParams(match, wrap).apply { topMargin = (12 * dens).toInt() })
        box.addView(qualRow.first, LinearLayout.LayoutParams(match, wrap))
        val note = TextView(act)
        note.text = "Se guarda como .jpg. Una foto pequeña no se agranda."
        note.textSize = 13f
        note.setPadding(0, (12 * dens).toInt(), 0, 0)
        box.addView(note, LinearLayout.LayoutParams(match, wrap))

        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(match, wrap))
        val dlg = AlertDialog.Builder(act)
            .setTitle("Reducir fotos")
            .setView(scroll)
            .setPositiveButton("Reducir", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val side = sides[sizeRow.second.selectedItemPosition.coerceIn(0, sides.size - 1)]
            val q = qualities[qualRow.second.selectedItemPosition.coerceIn(0, qualities.size - 1)]
            dlg.dismiss()
            runReduce(act, pics, side, q)
        }
    }

    private fun runReduce(act: Activity, pics: List<Pic>, side: Int, quality: Int) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "Reducir fotos"
        val dlg = progressDialog(act, title, "Preparando… 1 de " + pics.size)
        thread {
            var ok = 0
            var fail = 0
            var inBytes = 0L
            var outBytes = 0L
            var lastName = ""
            var lastUri: Uri? = null
            var cancelled = false
            for ((i, p) in pics.withIndex()) {
                if (cancelFlag) { cancelled = true; break }
                say(act, dlg, "Reduciendo " + (i + 1) + " de " + pics.size + "…")
                var sink: Mp3Converter.Sink? = null
                try {
                    val raw = load(app, p.uri, side) ?: throw IllegalStateException("no se pudo leer")
                    val bmp = flat(raw)
                    val bos = ByteArrayOutputStream()
                    bmp.compress(Bitmap.CompressFormat.JPEG, quality, bos)
                    bmp.recycle()
                    val bytes = bos.toByteArray()
                    val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(p.name) + SUF_REDUCED + ".jpg", "image/jpeg")
                    sink = s
                    s.stream.write(bytes)
                    s.stream.flush()
                    lastName = s.commit()
                    lastUri = s.savedUri()
                    sink = null
                    ok++
                    inBytes += p.bytes
                    outBytes += bytes.size.toLong()
                } catch (e: Throwable) {
                    fail++
                    try { sink?.abort() } catch (x: Exception) { }
                }
            }
            val total = pics.size
            val name = lastName
            val uri = lastUri
            main.post {
                Mp3Converter.running.set(false)
                try { dlg.dismiss() } catch (e: Exception) { }
                if (act.isFinishing || act.isDestroyed) {
                    Toast.makeText(app, if (ok > 0) "Fotos reducidas y guardadas en Descargas" else "No se pudo reducir", Toast.LENGTH_LONG).show()
                } else if (cancelled) {
                    Toast.makeText(app, "Cancelado" + (if (ok > 0) " ($ok ya guardadas en Descargas)" else ""), Toast.LENGTH_LONG).show()
                } else if (ok == 0) {
                    Toast.makeText(app, "No se pudo reducir: revisa que sean fotos y que haya espacio libre", Toast.LENGTH_LONG).show()
                } else if (total == 1) {
                    SavedFile.offer(act, "📐", name, uri)
                } else {
                    val text = ok.toString() + " de " + total + " fotos reducidas y guardadas en Descargas" +
                        (if (inBytes > 0L) "\n" + mb(inBytes) + " → " + mb(outBytes) else "") +
                        (if (fail > 0) "\n" + fail + " no se pudieron reducir" else "")
                    AlertDialog.Builder(act)
                        .setTitle("Fotos reducidas")
                        .setMessage(text)
                        .setPositiveButton("Listo", null)
                        .setNeutralButton("📂 Ubicación") { _, _ ->
                            if (!SavedFile.openFolder(act)) Toast.makeText(app, "No hay una app de archivos para abrir Descargas", Toast.LENGTH_SHORT).show()
                        }
                        .show()
                }
            }
        }
    }

    // ------------------------------------------------------------ IMG-5 Fotos a PDF

    fun toPdf(act: Activity, uris: List<Uri>) {
        if (act.isFinishing || act.isDestroyed || uris.isEmpty()) return
        if (busy()) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        if (uris.size > MAX_FILES) Toast.makeText(act.applicationContext, "Máximo $MAX_FILES fotos a la vez: se toman las primeras", Toast.LENGTH_LONG).show()
        val list = picsOf(act.applicationContext, uris)
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))
        val head = TextView(act)
        head.textSize = 14f
        head.text = (if (list.size == 1) "1 foto" else list.size.toString() + " fotos") + ". Cada foto es una página; cambia el orden con las flechas."
        box.addView(head, LinearLayout.LayoutParams(match, wrap))
        val pageRow = spinnerRow(act, "Página", arrayOf("A4 con márgenes", "Sin márgenes"), 0)
        box.addView(pageRow.first, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        val listBox = LinearLayout(act)
        listBox.orientation = LinearLayout.VERTICAL
        box.addView(listBox, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })

        fun fill() {
            listBox.removeAllViews()
            for (i in list.indices) {
                val row = LinearLayout(act)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                val tv = TextView(act)
                tv.text = (i + 1).toString() + ". " + list[i].name
                tv.textSize = 15f
                tv.maxLines = 1
                tv.ellipsize = TextUtils.TruncateAt.END
                val up = TextView(act)
                up.text = "▲"
                up.textSize = 16f
                up.setPadding(dp(14), dp(8), dp(14), dp(8))
                up.contentDescription = "Subir"
                up.isClickable = true
                up.alpha = if (i > 0) 1f else 0.25f
                up.setOnClickListener {
                    if (i > 0) { val t = list[i]; list[i] = list[i - 1]; list[i - 1] = t; fill() }
                }
                val down = TextView(act)
                down.text = "▼"
                down.textSize = 16f
                down.setPadding(dp(14), dp(8), dp(14), dp(8))
                down.contentDescription = "Bajar"
                down.isClickable = true
                down.alpha = if (i < list.size - 1) 1f else 0.25f
                down.setOnClickListener {
                    if (i < list.size - 1) { val t = list[i]; list[i] = list[i + 1]; list[i + 1] = t; fill() }
                }
                row.addView(tv, LinearLayout.LayoutParams(0, wrap, 1f))
                row.addView(up, LinearLayout.LayoutParams(wrap, wrap))
                row.addView(down, LinearLayout.LayoutParams(wrap, wrap))
                listBox.addView(row, LinearLayout.LayoutParams(match, wrap))
            }
        }
        fill()

        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(match, wrap))
        val dlg = AlertDialog.Builder(act)
            .setTitle("Fotos a PDF")
            .setView(scroll)
            .setPositiveButton("Crear PDF", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val a4 = pageRow.second.selectedItemPosition == 0
            dlg.dismiss()
            runPdf(act, ArrayList(list), a4)
        }
    }

    private fun runPdf(act: Activity, pics: List<Pic>, a4: Boolean) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            Toast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val dlg = progressDialog(act, "Fotos a PDF", "Preparando… 1 de " + pics.size)
        thread {
            var pages = 0
            var fail = 0
            var cancelled = false
            var savedAs = ""
            var savedUri: Uri? = null
            var error = ""
            val tmp = File(app.cacheDir, "castv_fotos.pdf")
            try { tmp.delete() } catch (e: Exception) { }
            val doc = PdfDocument()
            var sink: Mp3Converter.Sink? = null
            try {
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                for ((i, p) in pics.withIndex()) {
                    if (cancelFlag) { cancelled = true; break }
                    say(act, dlg, "Página " + (i + 1) + " de " + pics.size + "…")
                    val bmp = try { load(app, p.uri, if (a4) 1600 else 2400) } catch (e: Throwable) { null }
                    if (bmp == null) { fail++; continue }
                    val bw = bmp.width
                    val bh = bmp.height
                    val pw: Int
                    val ph: Int
                    if (a4) {
                        if (bw > bh) { pw = 842; ph = 595 } else { pw = 595; ph = 842 }
                    } else {
                        val kk = 842f / maxOf(bw, bh).toFloat()
                        pw = maxOf(1, (bw * kk).toInt())
                        ph = maxOf(1, (bh * kk).toInt())
                    }
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, pages + 1).create())
                    val c = page.canvas
                    c.drawColor(Color.WHITE)
                    val m = if (a4) 24f else 0f
                    val k = minOf((pw - 2f * m) / bw.toFloat(), (ph - 2f * m) / bh.toFloat())
                    val dw = bw * k
                    val dh = bh * k
                    val l = (pw - dw) / 2f
                    val t = (ph - dh) / 2f
                    c.drawBitmap(bmp, null, RectF(l, t, l + dw, t + dh), paint)
                    doc.finishPage(page)
                    bmp.recycle()
                    pages++
                }
                if (!cancelled && pages > 0) {
                    say(act, dlg, "Guardando el PDF…")
                    FileOutputStream(tmp).use { out -> doc.writeTo(out) }
                    val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(pics[0].name) + SUF_PDF + ".pdf", "application/pdf")
                    sink = s
                    FileInputStream(tmp).use { input ->
                        val b = ByteArray(256 * 1024)
                        while (true) {
                            val n = input.read(b)
                            if (n < 0) break
                            s.stream.write(b, 0, n)
                        }
                    }
                    s.stream.flush()
                    savedAs = s.commit()
                    savedUri = s.savedUri()
                    sink = null
                }
            } catch (e: Throwable) {
                error = "Error: " + e.javaClass.simpleName
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { doc.close() } catch (e: Exception) { }
                try { tmp.delete() } catch (e: Exception) { }
            }
            val name = savedAs
            val uri = savedUri
            main.post {
                Mp3Converter.running.set(false)
                try { dlg.dismiss() } catch (e: Exception) { }
                if (cancelled) {
                    Toast.makeText(app, "Cancelado", Toast.LENGTH_SHORT).show()
                } else if (name.isEmpty()) {
                    Toast.makeText(app, "No se pudo crear el PDF" + (if (error.isNotEmpty()) " ($error)" else ": revisa que sean fotos y que haya espacio libre"), Toast.LENGTH_LONG).show()
                } else if (act.isFinishing || act.isDestroyed) {
                    Toast.makeText(app, "PDF guardado en Descargas", Toast.LENGTH_LONG).show()
                } else {
                    if (fail > 0) Toast.makeText(app, fail.toString() + " foto(s) no se pudieron leer y quedaron fuera", Toast.LENGTH_LONG).show()
                    SavedFile.offer(act, "📄", name, uri)
                }
            }
        }
    }
}
