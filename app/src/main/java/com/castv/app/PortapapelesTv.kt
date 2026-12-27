package com.castv.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream

/**
 * [PORTAPAPELES-TV-1] Un texto del portapapeles de la casa, dibujado en letra grande y enviado a la TV como foto
 * ([FotosTv.mandarJpeg], igual que «Anuncio en la TV»). Si no cabe, se reparte en páginas. El texto no va al `/log` (R9).
 */
object PortapapelesTv {
    private const val W = 1920
    private const val H = 1080
    private const val MARGEN = 120
    private const val ARRIBA = 150
    private const val ALTO = 830
    private val ui = Handler(Looper.getMainLooper())

    private fun armar(texto: String): StaticLayout {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = 0xFFFFFFFF.toInt()
        var size = 96f
        while (true) {
            tp.textSize = size
            val lay = StaticLayout(texto, tp, W - 2 * MARGEN, Layout.Alignment.ALIGN_NORMAL, 1.1f, 0f, false)
            if (lay.height <= ALTO || size <= 48f) return lay
            size -= 8f
        }
    }

    /** Líneas [desde, hasta) de cada página. */
    private fun paginas(lay: StaticLayout): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var desde = 0
        while (desde < lay.lineCount) {
            var hasta = desde + 1
            while (hasta < lay.lineCount && lay.getLineBottom(hasta) - lay.getLineTop(desde) <= ALTO) hasta++
            out.add(desde to hasta)
            desde = hasta
        }
        return out
    }

    private fun dibujar(lay: StaticLayout, lineas: Pair<Int, Int>, pie: String): ByteArray {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            c.drawColor(0xFF101418.toInt())
            val arriba = lay.getLineTop(lineas.first)
            val alto = lay.getLineBottom(lineas.second - 1) - arriba
            c.save()
            c.clipRect(0, ARRIBA, W, ARRIBA + alto)
            c.translate(MARGEN.toFloat(), (ARRIBA - arriba).toFloat())
            lay.draw(c)
            c.restore()
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = 0xAAFFFFFF.toInt()
            p.typeface = Typeface.DEFAULT
            p.textSize = 42f
            c.drawText("📋 Portapapeles de la casa", MARGEN.toFloat(), 90f, p)
            p.textAlign = Paint.Align.RIGHT
            c.drawText(pie, (W - MARGEN).toFloat(), (H - 40).toFloat(), p)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    internal fun mostrar(act: MainActivity, texto: String, volver: () -> Unit, pagina: Int = 0) {
        act.toast("Enviando a la TV…")
        Thread {
            var actual = 0
            var total = 1
            val motivo: String? = try {
                val lay = armar(texto)
                val ps = paginas(lay)
                total = ps.size
                actual = pagina.coerceIn(0, total - 1)
                FotosTv.mandarJpeg(dibujar(lay, ps[actual], "${actual + 1} de $total"), "Portapapeles")
            } catch (e: Exception) {
                DebugLog.err("PORTAPAPELES-TV", e)
                "No se pudo preparar el texto"
            }
            ui.post {
                if (act.isFinishing || act.isDestroyed) return@post
                if (motivo != null) { act.toast("⚠️ $motivo"); volver() }
                else controles(act, texto, volver, actual, total)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun controles(act: MainActivity, texto: String, volver: () -> Unit, pagina: Int, total: Int) {
        val et = ArrayList<String>()
        val ac = ArrayList<() -> Unit>()
        if (pagina < total - 1) { et.add("▶ Página siguiente"); ac.add { mostrar(act, texto, volver, pagina + 1) } }
        if (pagina > 0) { et.add("◀ Página anterior"); ac.add { mostrar(act, texto, volver, pagina - 1) } }
        et.add("✖ Quitar de la TV")
        ac.add {
            Thread {
                try { TvController.stop() } catch (e: Exception) { DebugLog.err("PORTAPAPELES-TV quitar", e) }
                FotosTv.soltarJpeg()
            }.apply { isDaemon = true }.start()
            volver()
        }
        HojaAlerta(act).setTitle("En la TV · página ${pagina + 1} de $total")
            .setItems(et.toTypedArray<CharSequence>()) { _, i -> ac[i]() }
            .setNegativeButton("Dejarlo puesto") { _, _ -> volver() }
            .setOnCancelListener { volver() }
            .show()
    }
}
