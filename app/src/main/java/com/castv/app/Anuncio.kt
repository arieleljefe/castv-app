package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.text.InputType
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.appcompat.app.AlertDialog
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [ANUNCIO-TV-1a] Más › TV › «Anuncio en la TV»: se escribe un mensaje y sale en la TV a pantalla completa, con letra grande
 * y un color a elegir. Es una imagen de 1920×1080 que sale por [FotosTv.mandarJpeg] (el mismo camino que «Fotos a la TV» y el
 * panel de la casa: `/foto/<n>.jpg` y `setUriAndPlay`), así que funciona con cualquier TV que ya reciba fotos (R15).
 * Puede quitarse solo a los 10 s, 30 s o 1 min; si se manda cualquier otra cosa a la TV antes, el quitar solo se cancela
 * ([alEnviar], llamado desde `TvController.setUriAndPlay`) para no parar lo que se acaba de mandar.
 * Privacidad (R9): el texto no se guarda ni va al `/log`; solo se recuerdan el color y el tiempo elegidos.
 */
object Anuncio {
    const val MAX_CHARS = 200
    val COLORES = arrayOf("Azul", "Rojo", "Verde", "Oscuro", "Ámbar")
    val DURACIONES = arrayOf("Hasta que lo quite", "10 segundos", "30 segundos", "1 minuto")
    private val SEGUNDOS = intArrayOf(0, 10, 30, 60)
    private val FONDOS = intArrayOf(0xFF1565C0.toInt(), 0xFFC62828.toInt(), 0xFF2E7D32.toInt(), 0xFF101418.toInt(), 0xFFF9A825.toInt())
    private val TEXTOS = intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFF1B1B1B.toInt())

    private const val W = 1920
    private const val H = 1080
    private const val MARGEN = 140
    private const val ALTO_MAX = 760

    private val ui = Handler(Looper.getMainLooper())
    private val quitarRun = Runnable { quitarYa() }
    @Volatile private var activo = false       // hay un anuncio puesto en la TV
    @Volatile private var enviando = false     // el envío en curso es el propio anuncio

    /** Texto listo para mostrar: sin retornos raros, sin más de dos saltos seguidos, de [MAX_CHARS] como mucho; vacío si no hay nada. */
    fun limpiar(t: String): String =
        t.replace("\r", "").trim().replace(Regex("\n{3,}"), "\n\n").take(MAX_CHARS).trim()

    /** Segundos hasta quitarlo solo; 0 = hasta que lo quites tú (también para un índice fuera de rango). */
    fun segundos(idx: Int): Int = SEGUNDOS.getOrElse(idx) { 0 }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)
    private fun colorIdx(ctx: Context): Int = sp(ctx).getInt("anuncio_color", 0).coerceIn(0, COLORES.size - 1)
    private fun durIdx(ctx: Context): Int = sp(ctx).getInt("anuncio_dur", 2).coerceIn(0, DURACIONES.size - 1)

    /** Imagen JPEG de 1920×1080: el texto centrado, lo más grande que quepa, sobre el color elegido. */
    fun dibujar(texto: String, color: Int, ahora: Long): ByteArray {
        val ci = color.coerceIn(0, COLORES.size - 1)
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            c.drawColor(FONDOS[ci])
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
            tp.color = TEXTOS[ci]; tp.typeface = Typeface.DEFAULT_BOLD
            var size = 300f
            tp.textSize = size
            var lay = StaticLayout(texto, tp, W - 2 * MARGEN, Layout.Alignment.ALIGN_CENTER, 1.05f, 0f, false)
            while (lay.height > ALTO_MAX && size > 56f) {   // se achica de 8 en 8 hasta que quepa
                size -= 8f
                tp.textSize = size
                lay = StaticLayout(texto, tp, W - 2 * MARGEN, Layout.Alignment.ALIGN_CENTER, 1.05f, 0f, false)
            }
            c.save()
            c.translate(MARGEN.toFloat(), (H - lay.height) / 2f)
            lay.draw(c)
            c.restore()
            tp.typeface = Typeface.DEFAULT; tp.alpha = 170
            tp.textSize = 46f; tp.textAlign = Paint.Align.LEFT
            c.drawText("📢 Anuncio", 70f, 100f, tp)
            tp.textAlign = Paint.Align.RIGHT
            c.drawText(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ahora)), (W - 70).toFloat(), (H - 60).toFloat(), tp)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    /** Panel de «Más › Anuncio en la TV»: mensaje, color, tiempo, «Mostrar en la TV» y «Quitar de la TV». */
    fun panel(act: MainActivity, volver: (() -> Unit)?) {
        val dp = act.resources.displayMetrics.density
        val box = android.widget.LinearLayout(act).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, 0)
        }
        val inp = android.widget.EditText(act).apply {
            hint = "Escribe el mensaje (hasta $MAX_CHARS letras)"
            minLines = 3
            gravity = android.view.Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(MAX_CHARS))
        }
        val bColor = android.widget.Button(act)
        val bDur = android.widget.Button(act)
        val bVoz = android.widget.Button(act).apply { text = "🔊 Leer en voz alta en la TV" }   // [ANUNCIO-TV-1c]
        fun refresh() {
            bColor.text = "🎨 Color: " + COLORES[colorIdx(act)]
            bDur.text = "⏱ Se quita: " + DURACIONES[durIdx(act)].replaceFirstChar { it.lowercase() }
        }
        bColor.setOnClickListener {
            Hojas.choice(act, "Color del anuncio", COLORES, colorIdx(act)) { i ->
                sp(act).edit().putInt("anuncio_color", i).apply()
                refresh()
            }
        }
        bDur.setOnClickListener {
            Hojas.choice(act, "Quitar el anuncio", DURACIONES, durIdx(act)) { i ->
                sp(act).edit().putInt("anuncio_dur", i).apply()
                refresh()
            }
        }
        refresh()
        box.addView(inp)
        box.addView(bColor)
        box.addView(bDur)
        box.addView(bVoz)
        val dlg = AlertDialog.Builder(act)
            .setTitle("📢 Anuncio en la TV")
            .setView(box)
            .setPositiveButton("Mostrar en la TV", null)
            .setNeutralButton("Quitar de la TV", null)
            .setNegativeButton("Cancelar") { _, _ -> volver?.invoke() }
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val t = limpiar(inp.text.toString())
            if (t.isEmpty()) { act.toast("Escribe el mensaje"); return@setOnClickListener }
            try { dlg.dismiss() } catch (e: Exception) { }
            mostrar(act, t)
        }
        bVoz.setOnClickListener {   // [ANUNCIO-TV-1c] solo audio: la TV reproduce una cosa a la vez, así que reemplaza al anuncio que hubiera
            val t = limpiar(inp.text.toString())
            if (t.isEmpty()) { act.toast("Escribe el mensaje"); return@setOnClickListener }
            AnuncioVoz.leer(act, t)
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            if (activo) { quitarYa(); act.toast("Anuncio quitado de la TV") } else act.toast("No hay un anuncio puesto")
        }
    }

    private fun mostrar(act: MainActivity, texto: String) {
        val ci = colorIdx(act)
        val seg = segundos(durIdx(act))
        Thread {
            val motivo: String? = try {
                enviando = true
                FotosTv.mandarJpeg(dibujar(texto, ci, System.currentTimeMillis()), "Anuncio")
            } catch (e: Exception) {
                DebugLog.err("ANUNCIO-TV", e)
                "No se pudo preparar el anuncio"
            } finally {
                enviando = false
            }
            if (motivo == null) {
                DebugLog.add("ANUNCIO-TV-1a: mostrado (${texto.length} letras, color ${COLORES[ci]}, " + (if (seg > 0) "se quita a los $seg s" else "hasta que se quite") + ")")
                activo = true
                ui.removeCallbacks(quitarRun)
                if (seg > 0) ui.postDelayed(quitarRun, seg * 1000L)
            }
            ui.post {
                if (act.isFinishing) return@post
                act.toast(if (motivo != null) "⚠️ $motivo" else "📢 Anuncio en la TV" + (if (seg > 0) " · se quita a los $seg s" else ""))
            }
        }.apply { isDaemon = true }.start()
    }

    /** Quita el anuncio de la TV (para la reproducción) y suelta la imagen de la memoria. No hace nada si ya no hay anuncio. */
    fun quitarYa() {
        ui.removeCallbacks(quitarRun)
        if (!activo) return
        activo = false
        Thread {
            try { TvController.stop() } catch (e: Exception) { DebugLog.err("ANUNCIO-TV quitar", e) }
            FotosTv.soltarJpeg()
        }.apply { isDaemon = true }.start()
    }

    /** Lo llama `TvController.setUriAndPlay` en cada envío: si no es el propio anuncio, el quitar solo se cancela. Nunca falla. */
    fun alEnviar(@Suppress("UNUSED_PARAMETER") url: String) {
        try {
            if (enviando) return
            if (activo) {
                activo = false
                ui.removeCallbacks(quitarRun)
            }
        } catch (e: Exception) { }
    }
}
