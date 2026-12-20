package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * [AMBIENTE-1] Modo ambiente de «Fotos a la TV»: cada minuto se manda una foto de la selección con la hora y la fecha grandes
 * y, si hay guía cargada, lo próximo de tus canales ★ favoritos que coincida con las palabras de «Seguir programas».
 * Es puro dibujo y lectura: no toca la red, no guarda nada y no escribe títulos de programas en el `/log` (R9).
 * Lo manda [FotosTv] por el mismo camino de siempre (`/foto/<n>.jpg`, `setUriAndPlay`). Se llama desde un hilo, nunca desde el principal.
 */
object Ambiente {
    private const val W = 1920
    private const val H = 1080
    private const val HORIZONTE_MS = 12L * 3600_000L   // solo lo que empieza en las próximas 12 h
    private const val MAX_LINEAS = 2
    private const val BUSCAR_EN = 40                   // programas por canal que se revisan

    /** Milisegundos hasta 1,5 s después del próximo cambio de minuto (así el reloj ya muestra el minuto nuevo). */
    fun msHastaMinuto(ahora: Long): Long = 60_000L - (ahora % 60_000L) + 1500L

    /** ¿[inicio] cae en otro día que [ahora]? (para decir «mañana»). */
    fun esOtroDia(inicio: Long, ahora: Long): Boolean {
        val a = Calendar.getInstance().apply { timeInMillis = ahora }
        val b = Calendar.getInstance().apply { timeInMillis = inicio }
        return a.get(Calendar.YEAR) != b.get(Calendar.YEAR) || a.get(Calendar.DAY_OF_YEAR) != b.get(Calendar.DAY_OF_YEAR)
    }

    private class Hit(val start: Long, val canal: String, val titulo: String)

    /**
     * Hasta dos líneas «▶ 21:30 · Canal · Programa» con lo próximo (empieza en las próximas 12 h) de los canales ★ cuyo título
     * contiene alguna palabra de «Seguir programas» (sin distinguir mayúsculas ni acentos). Sin palabras o sin guía en memoria: vacío.
     */
    fun luego(ctx: Context, ahora: Long): List<String> {
        val ws = Follow.words(ctx).map { Epg.fold(it.toString()) }.filter { it.isNotEmpty() }
        if (ws.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (c in Store.chFavChannels()) {
            for (p in Epg.upcoming(c, BUSCAR_EN)) {
                if (p.start <= ahora) continue
                if (p.start > ahora + HORIZONTE_MS) break
                val t = Epg.fold(p.title)
                if (ws.any { t.contains(it) }) { hits.add(Hit(p.start, c.name, p.title)); break }
            }
        }
        hits.sortBy { it.start }
        return hits.take(MAX_LINEAS).map {
            "▶ " + (if (esOtroDia(it.start, ahora)) "mañana " else "") + Epg.hhmm(it.start) + " · " + it.canal + " · " + it.titulo
        }
    }

    /**
     * Foto (JPEG ya preparado) + franja con hora, fecha y «luego», en una imagen de 1920×1080 (la foto entera, centrada, sin recortar).
     * Devuelve null si algo falla (por ejemplo falta de memoria): quien llama manda entonces la foto sin reloj.
     */
    fun componer(ctx: Context, foto: ByteArray?, ahora: Long): ByteArray? {
        var bmp: Bitmap? = null
        return try {
            val lineas = try { luego(ctx, ahora) } catch (e: Exception) { DebugLog.err("AMBIENTE-1 guía", e); emptyList() }
            bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            c.drawColor(0xFF101418.toInt())
            if (foto != null) {
                val f = BitmapFactory.decodeByteArray(foto, 0, foto.size)
                if (f != null) {
                    val k = minOf(W.toFloat() / f.width, H.toFloat() / f.height)
                    val w = f.width * k
                    val h = f.height * k
                    c.drawBitmap(f, null, RectF((W - w) / 2f, (H - h) / 2f, (W + w) / 2f, (H + h) / 2f), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                    f.recycle()
                }
            }
            // franja oscura al pie para que se lea sobre cualquier foto
            val franja = Paint()
            franja.shader = LinearGradient(0f, H - 330f, 0f, H.toFloat(), 0x00000000, 0xD9000000.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, H - 330f, W.toFloat(), H.toFloat(), franja)

            val loc = Locale.getDefault()
            val d = Date(ahora)
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
            tp.setShadowLayer(10f, 0f, 2f, 0xFF000000.toInt())
            tp.color = 0xFFFFFFFF.toInt(); tp.typeface = Typeface.DEFAULT_BOLD; tp.textAlign = Paint.Align.RIGHT
            tp.textSize = 170f
            c.drawText(SimpleDateFormat("HH:mm", loc).format(d), (W - 70).toFloat(), (H - 110).toFloat(), tp)
            tp.typeface = Typeface.DEFAULT; tp.color = 0xFFDDE3EA.toInt(); tp.textSize = 42f
            c.drawText(mayuscula(SimpleDateFormat("EEEE d 'de' MMMM", loc).format(d)), (W - 70).toFloat(), (H - 55).toFloat(), tp)

            tp.textAlign = Paint.Align.LEFT; tp.color = 0xFFFFFFFF.toInt(); tp.textSize = 44f
            val ancho = 1050f
            for ((i, l) in lineas.withIndex()) {
                val y = (H - 110 + i * 60 - (lineas.size - 1) * 60).toFloat()
                c.drawText(TextUtils.ellipsize(l, tp, ancho, TextUtils.TruncateAt.END).toString(), 70f, y, tp)
            }

            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            DebugLog.add("AMBIENTE-1: imagen lista, ${lineas.size} línea(s) de «luego», ${out.size() / 1024} KB")
            out.toByteArray()
        } catch (e: OutOfMemoryError) {
            DebugLog.add("AMBIENTE-1: sin memoria, la foto sale sin reloj")
            null
        } catch (e: Exception) {
            DebugLog.err("AMBIENTE-1 componer", e)
            null
        } finally {
            try { bmp?.recycle() } catch (e: Exception) { }
        }
    }

    private fun mayuscula(s: String) = if (s.isEmpty()) s else s.substring(0, 1).uppercase() + s.substring(1)
}
