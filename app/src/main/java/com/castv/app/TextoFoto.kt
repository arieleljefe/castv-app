package com.castv.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/** [OCR-43] Lee el texto de una foto en el teléfono (ML Kit, letras latinas). El texto no se guarda ni se escribe en el /log. */
object TextoFoto {
    private var leyendo = false

    fun leer(a: Activity, uri: Uri) {
        if (leyendo) return
        leyendo = true
        aviso(a, "Leyendo el texto…")
        thread {
            val b = PhotoViewer.decode(a, uri, 3072)
            a.runOnUiThread {
                if (b == null) fin(a, "No se pudo abrir esta foto") else reconocer(a, b)
            }
        }
    }

    private fun reconocer(a: Activity, b: Bitmap) {
        try {
            val lector = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            lector.process(InputImage.fromBitmap(b, 0))
                .addOnSuccessListener { r ->
                    leyendo = false
                    val t = r.text.trim()
                    if (t.isEmpty()) aviso(a, "No encontré texto en esta foto") else mostrar(a, t)
                }
                .addOnFailureListener { e -> DebugLog.add("OCR-43: falló (" + e.javaClass.simpleName + ")"); fin(a, "No se pudo leer el texto") }
                .addOnCompleteListener { lector.close() }
        } catch (e: Exception) {
            DebugLog.err("OCR-43", e)
            fin(a, "No se pudo leer el texto")
        }
    }

    private fun fin(a: Activity, m: String) { leyendo = false; aviso(a, m) }

    private fun aviso(a: Activity, m: String) {
        if (!a.isFinishing) CastvToast.makeText(a, m, Toast.LENGTH_SHORT).show()
    }

    private fun mostrar(a: Activity, texto: String) {
        if (a.isFinishing || a.isDestroyed) return
        val tv = TextView(a)
        tv.text = texto
        tv.textSize = Tipo.PANTALLA
        tv.setTextColor(Color.WHITE)
        tv.setTextIsSelectable(true)
        val p = (20 * a.resources.displayMetrics.density).toInt()
        tv.setPadding(p, p / 2, p, p / 2)
        Hojas.panel(a, "Texto de la foto", view = tv, botones = listOf(
            Hojas.Boton("📋 Copiar todo", false) {
                (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Texto de la foto", texto))
                aviso(a, "Copiado")
            },
            Hojas.Boton("🔎 Buscar en el navegador", false) {
                val url = "https://www.google.com/search?q=" + Uri.encode(texto.replace('\n', ' ').take(200))
                a.startActivity(Intent(a, BrowserActivity::class.java).putExtra("url", url))
            },
            Hojas.Boton("📺 Mostrar grande en la TV", false) { aLaTv(a, texto) },
            Hojas.Boton("Cerrar")))
    }

    private fun aLaTv(a: Activity, texto: String) {
        aviso(a, "Enviando a la TV…")
        thread {
            val motivo = try { FotosTv.mandarJpeg(dibujar(texto), "Texto de la foto") }
            catch (e: Exception) { DebugLog.err("OCR-43 TV", e); "No se pudo enviar a la TV" }
            if (motivo != null) a.runOnUiThread { aviso(a, motivo) }
        }
    }

    /** Imagen 1920×1080: la letra más grande con la que cabe; si ni la menor alcanza, se corta abajo. */
    private fun dibujar(texto: String): ByteArray {
        val pintura = TextPaint(TextPaint.ANTI_ALIAS_FLAG)
        pintura.color = Color.WHITE
        var letra = 120f
        var caja: StaticLayout
        while (true) {
            pintura.textSize = letra
            caja = StaticLayout.Builder.obtain(texto, 0, texto.length, pintura, 1760).build()
            if (caja.height <= 960 || letra <= 34f) break
            letra -= 4f
        }
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        c.translate(80f, maxOf(60f, (1080 - caja.height) / 2f))
        caja.draw(c)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
