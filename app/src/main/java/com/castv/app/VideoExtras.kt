package com.castv.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.net.Uri
import android.text.InputFilter
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.TextureOverlay
import com.google.common.collect.ImmutableList
import java.nio.ByteBuffer

/**
 * [VID-3] [VID-4] Texto sobre el video y fundidos de entrada y salida para el Editor de video (VideoEdit).
 * Todo es propio y sin guardar nada: [VideoExtras] solo vive mientras el Editor está abierto.
 *  - Texto: una línea (hasta 40 letras) con contorno, arriba / centro / abajo, 3 tamaños, 4 colores, y «cuándo»
 *    (todo el video, primeros 3 s, primeros 5 s o últimos 5 s del resultado). Se dibuja en un bitmap del tamaño exacto del cuadro y se
 *    pone con OverlayEffect; fuera de su momento el bitmap se pinta con alfa 0.
 *  - Fundidos: entrada y salida de 1, 2 o 3 s. El video se oscurece con un RgbMatrix (matriz diagonal que cambia con el tiempo) y el sonido
 *    baja o sube con un AudioProcessor propio (PCM de 16 bits; si el audio viene en otro formato se deja pasar sin fundido).
 * [VID-7] Hasta 4 textos, cada uno con su posición, tamaño, color y momento (el primero vive en los campos de siempre y los demás en [more]).
 * [VID-6] Logo o marca de agua: una imagen elegida por la persona, en una esquina, con tamaño y transparencia; se dibuja en un bitmap del tamaño
 * del cuadro como el texto. La imagen se reduce al elegirla y no se guarda en ningún sitio.
 * Los tiempos de los efectos se miden desde el primer cuadro que llega (así no importa si Media3 empieza en 0 o en el inicio del tramo) y los
 * efectos van ANTES del de velocidad, es decir, en tiempo del video original: por eso los segundos del resultado se multiplican por la velocidad.
 */
/** [VID-7] Un texto sobre el video con su aspecto y su momento. */
data class TextItem(
    val text: String,
    val pos: Int = 2,
    val size: Int = 1,
    val color: Int = 0,
    val whenIdx: Int = 0
)

data class VideoExtras(
    val text: String = "",
    val pos: Int = 2,        // 0 arriba, 1 centro, 2 abajo
    val size: Int = 1,       // 0 pequeño, 1 mediano, 2 grande
    val color: Int = 0,      // 0 blanco, 1 amarillo, 2 celeste, 3 negro
    val whenIdx: Int = 0,    // 0 todo, 1 primeros 3 s, 2 primeros 5 s, 3 últimos 5 s
    val fadeIn: Int = 0,     // segundos: 0, 1, 2 o 3
    val fadeOut: Int = 0,
    val more: List<TextItem> = emptyList(),   // [VID-7] textos 2 a 4
    val logo: Bitmap? = null,                 // [VID-6] imagen del logo (ya reducida)
    val logoPos: Int = 3,                     // 0 arriba izq., 1 arriba der., 2 abajo izq., 3 abajo der.
    val logoSize: Int = 1,                    // 0 pequeño, 1 mediano, 2 grande
    val logoAlpha: Int = 0,                   // 0 normal, 1 suave, 2 muy suave
    val bright: Int = 0,                      // [VID-9] brillo, de -100 a 100 (0 = sin cambio)
    val contrast: Int = 0,                    // [VID-9] contraste, de -100 a 100
    val sat: Int = 0,                         // [VID-9] saturación, de -100 a 100
    val music: Uri? = null,                   // [AUD-4] música elegida (audio de otro archivo); no se guarda en ningún sitio
    val musicName: String = "",
    val musicVol: Int = 100,                  // [AUD-4] volumen de la música en %
    val origVol: Int = 100                    // [AUD-4] volumen del sonido original en % (0 = sin sonido)
) {
    val hasMusic: Boolean get() = music != null   // [AUD-4]
    val hasAudioMix: Boolean get() = music != null || origVol != 100   // [AUD-4]
    val hasText: Boolean get() = text.isNotBlank() || more.any { it.text.isNotBlank() }
    val hasFade: Boolean get() = fadeIn > 0 || fadeOut > 0
    val hasLogo: Boolean get() = logo != null
    val hasColor: Boolean get() = bright != 0 || contrast != 0 || sat != 0   // [VID-9]
    val any: Boolean get() = hasText || hasFade || hasLogo || hasColor

    /** [VID-7] Todos los textos con contenido, en orden. */
    fun texts(): List<TextItem> {
        val l = ArrayList<TextItem>()
        if (text.isNotBlank()) l.add(TextItem(text, pos, size, color, whenIdx))
        for (t in more) if (t.text.isNotBlank()) l.add(t)
        return l
    }

    /** [VID-7] Pone esta lista de textos (máx. [MAX_TEXTS]) y deja lo demás como está. */
    fun withTexts(l: List<TextItem>): VideoExtras {
        val c = l.filter { it.text.isNotBlank() }.take(MAX_TEXTS)
        val f = c.firstOrNull() ?: return copy(text = "", more = emptyList())
        return copy(text = f.text, pos = f.pos, size = f.size, color = f.color, whenIdx = f.whenIdx, more = c.drop(1))
    }

    companion object {
        val POS = arrayOf("Arriba", "Centro", "Abajo")
        val SIZE = arrayOf("Pequeño", "Mediano", "Grande")
        val COLOR = arrayOf("Blanco", "Amarillo", "Celeste", "Negro")
        val WHEN = arrayOf("Todo el video", "Primeros 3 s", "Primeros 5 s", "Últimos 5 s")
        val FADE = arrayOf("Sin fundido", "1 segundo", "2 segundos", "3 segundos")
        val LOGO_POS = arrayOf("Arriba a la izquierda", "Arriba a la derecha", "Abajo a la izquierda", "Abajo a la derecha")
        val LOGO_SIZE = arrayOf("Pequeño", "Mediano", "Grande")
        val LOGO_ALPHA = arrayOf("Normal", "Suave", "Muy suave")
        const val MAX_TEXTS = 4
        private val LOGO_SIZES = floatArrayOf(0.14f, 0.22f, 0.32f)   // ancho del logo respecto al lado corto del cuadro
        private val LOGO_ALPHAS = intArrayOf(255, 180, 100)
        private val COLORS = intArrayOf(Color.WHITE, Color.rgb(255, 214, 10), Color.rgb(100, 210, 255), Color.BLACK)
        private val SIZES = floatArrayOf(0.05f, 0.075f, 0.11f)   // alto del texto respecto al lado corto del cuadro

        // ------------------------------------------------------------ Diálogos

        private fun spinner(act: Activity, items: Array<String>, sel: Int): Spinner {
            val sp = Spinner(act)
            sp.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, items)
            sp.setSelection(sel)
            return sp
        }

        private fun labelled(act: Activity, label: String, sp: Spinner, box: LinearLayout) {
            val dp = act.resources.displayMetrics.density
            val t = TextView(act)
            t.text = label
            t.textSize = Tipo.SECUNDARIO
            box.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (10 * dp).toInt() })
            box.addView(sp, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        /** [VID-3] Pide el texto y cómo se ve; entrega el resultado (con texto vacío = sin texto). Cancelar no cambia nada. */
        fun askText(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val et = EditText(act)
            et.setText(cur.text)
            et.setSingleLine(true)
            et.hint = "Texto (hasta 40 letras)"
            et.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(40))
            et.setSelection(et.text.length)
            box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val sPos = spinner(act, POS, cur.pos)
            val sSize = spinner(act, SIZE, cur.size)
            val sCol = spinner(act, COLOR, cur.color)
            val sWhen = spinner(act, WHEN, cur.whenIdx)
            labelled(act, "Posición", sPos, box)
            labelled(act, "Tamaño", sSize, box)
            labelled(act, "Color", sCol, box)
            labelled(act, "Cuándo se ve", sWhen, box)
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val b = AlertDialog.Builder(act)
                .setTitle("Texto sobre el video")
                .setView(sc)
                .setPositiveButton("Poner") { _, _ ->
                    done(cur.copy(text = et.text.toString().trim(), pos = sPos.selectedItemPosition, size = sSize.selectedItemPosition,
                        color = sCol.selectedItemPosition, whenIdx = sWhen.selectedItemPosition))
                }
                .setNegativeButton("Cancelar", null)
            if (cur.hasText) b.setNeutralButton("Quitar texto") { _, _ -> done(cur.copy(text = "")) }
            val dlg = b.create()
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            tintButtons(act, dlg)   // [DIALOGOS-3]
            et.requestFocus()
        }

        /** [VID-7] Un texto: pide el texto y cómo se ve. [done] recibe el texto nuevo, o null si se quitó. Cancelar no llama a [done]. */
        private fun editText(act: Activity, cur: TextItem?, done: (TextItem?) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val et = EditText(act)
            et.setText(cur?.text ?: "")
            et.setSingleLine(true)
            et.hint = "Texto (hasta 40 letras)"
            et.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(40))
            et.setSelection(et.text.length)
            box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val sPos = spinner(act, POS, cur?.pos ?: 2)
            val sSize = spinner(act, SIZE, cur?.size ?: 1)
            val sCol = spinner(act, COLOR, cur?.color ?: 0)
            val sWhen = spinner(act, WHEN, cur?.whenIdx ?: 0)
            labelled(act, "Posición", sPos, box)
            labelled(act, "Tamaño", sSize, box)
            labelled(act, "Color", sCol, box)
            labelled(act, "Cuándo se ve", sWhen, box)
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val b = AlertDialog.Builder(act)
                .setTitle(if (cur == null) "Texto nuevo" else "Editar texto")
                .setView(sc)
                .setPositiveButton("Poner") { _, _ ->
                    val t = et.text.toString().trim()
                    if (t.isEmpty()) done(null)
                    else done(TextItem(t, sPos.selectedItemPosition, sSize.selectedItemPosition, sCol.selectedItemPosition, sWhen.selectedItemPosition))
                }
                .setNegativeButton("Cancelar", null)
            if (cur != null) b.setNeutralButton("Quitar este texto") { _, _ -> done(null) }
            val dlg = b.create()
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            tintButtons(act, dlg)   // [DIALOGOS-3]
            et.requestFocus()
        }

        /** [VID-7] Lista de textos del video (hasta [MAX_TEXTS]): tocar uno lo edita; «Agregar texto» pone otro. «Listo» entrega la lista. */
        fun askTexts(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val work = ArrayList<TextItem>(cur.texts())
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val listBox = LinearLayout(act)
            listBox.orientation = LinearLayout.VERTICAL
            box.addView(listBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val addBtn = Button(act)
            addBtn.text = "＋ Agregar texto"
            DevUi.pill(addBtn)
            box.addView(addBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (8 * dp).toInt() })
            fun rebuild() {
                listBox.removeAllViews()
                if (work.isEmpty()) {
                    val e = TextView(act)
                    e.text = "Aún no hay textos. Puedes poner hasta $MAX_TEXTS, cada uno con su lugar y su momento."
                    e.textSize = Tipo.SECUNDARIO
                    listBox.addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                for (i in work.indices) {
                    val t = work[i]
                    val row = TextView(act)
                    row.text = "«" + t.text + "»\n" + POS[t.pos.coerceIn(0, 2)] + " · " + SIZE[t.size.coerceIn(0, 2)] + " · " +
                        COLOR[t.color.coerceIn(0, 3)] + " · " + WHEN[t.whenIdx.coerceIn(0, 3)]
                    row.textSize = Tipo.SECUNDARIO
                    row.setPadding((12 * dp).toInt(), (10 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
                    val bg = android.graphics.drawable.GradientDrawable()
                    bg.setColor(Color.argb(40, 128, 128, 128))   // translúcido a propósito (R14)
                    bg.cornerRadius = 12 * dp
                    row.background = bg
                    row.isClickable = true
                    row.contentDescription = "Editar el texto " + t.text
                    row.setOnClickListener {
                        editText(act, t) { n ->
                            if (n == null) work.removeAt(i) else work[i] = n
                            rebuild()
                        }
                    }
                    listBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = (6 * dp).toInt() })
                }
                addBtn.visibility = if (work.size >= MAX_TEXTS) android.view.View.GONE else android.view.View.VISIBLE
            }
            addBtn.setOnClickListener {
                editText(act, null) { n ->
                    if (n != null && work.size < MAX_TEXTS) work.add(n)
                    rebuild()
                }
            }
            rebuild()
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            AlertDialog.Builder(act)
                .setTitle("Textos sobre el video")
                .setView(sc)
                .setPositiveButton("Listo") { _, _ -> done(cur.withTexts(work)) }
                .setNegativeButton("Cancelar", null)
                .create().also { it.show(); tintButtons(act, it) }   // [DIALOGOS-3]
        }

        /** [VID-6] Lee la imagen elegida y la reduce (lado mayor de unos 800 px) para que no pese en memoria. null si no se pudo. */
        private fun decodeLogo(act: Activity, uri: Uri): Bitmap? {
            return try {
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                act.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (maxOf(o.outWidth, o.outHeight) / s > 800) s *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = s
                act.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
            } catch (e: Throwable) {
                null
            }
        }

        /** [VID-6] Abre el selector de imágenes del teléfono desde cualquier pantalla (ActivityResultRegistry, sin tocar la pantalla). */
        private fun pickImage(act: Activity, cb: (Bitmap?) -> Unit) {
            val ca = act as? androidx.activity.ComponentActivity
            if (ca == null) {
                cb(null)
                return
            }
            val holder = arrayOfNulls<androidx.activity.result.ActivityResultLauncher<Array<String>>>(1)
            val callback = androidx.activity.result.ActivityResultCallback<Uri?> { uri ->
                try { holder[0]?.unregister() } catch (e: Exception) { }
                if (uri != null) cb(decodeLogo(act, uri))
            }
            try {
                holder[0] = ca.activityResultRegistry.register(
                    "castv_logo_" + System.nanoTime(),
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    callback)
                holder[0]?.launch(arrayOf("image/*"))
            } catch (e: Throwable) {
                cb(null)
            }
        }

        /** [VID-6] Pide el logo (imagen, esquina, tamaño y transparencia). Cancelar no cambia nada. */
        fun askLogo(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val picked = arrayOfNulls<Bitmap>(1)
            picked[0] = cur.logo
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val prev = ImageView(act)
            prev.scaleType = ImageView.ScaleType.FIT_CENTER
            prev.setImageBitmap(picked[0])
            prev.contentDescription = "Vista del logo elegido"
            box.addView(prev, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (96 * dp).toInt()))
            val pick = Button(act)
            DevUi.pill(pick)
            fun pickLabel() { pick.text = if (picked[0] == null) "Elegir imagen…" else "Cambiar imagen…" }
            pickLabel()
            pick.setOnClickListener {
                pickImage(act) { bmp ->
                    if (bmp != null) {
                        picked[0] = bmp
                        prev.setImageBitmap(bmp)
                        pickLabel()
                    } else {
                        Toast.makeText(act.applicationContext, "No pude abrir esa imagen", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            box.addView(pick, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val sPos = spinner(act, LOGO_POS, cur.logoPos.coerceIn(0, 3))
            val sSize = spinner(act, LOGO_SIZE, cur.logoSize.coerceIn(0, 2))
            val sAlpha = spinner(act, LOGO_ALPHA, cur.logoAlpha.coerceIn(0, 2))
            labelled(act, "Esquina", sPos, box)
            labelled(act, "Tamaño", sSize, box)
            labelled(act, "Transparencia", sAlpha, box)
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val b = AlertDialog.Builder(act)
                .setTitle("Logo o marca de agua")
                .setView(sc)
                .setPositiveButton("Poner") { _, _ ->
                    val lg = picked[0]
                    if (lg == null) {
                        Toast.makeText(act.applicationContext, "Elige primero una imagen", Toast.LENGTH_SHORT).show()
                    } else {
                        done(cur.copy(logo = lg, logoPos = sPos.selectedItemPosition, logoSize = sSize.selectedItemPosition,
                            logoAlpha = sAlpha.selectedItemPosition))
                    }
                }
                .setNegativeButton("Cancelar", null)
            if (cur.hasLogo) b.setNeutralButton("Quitar logo") { _, _ -> done(cur.copy(logo = null)) }
            val dlg = b.show()
            tintButtons(act, dlg)   // [DIALOGOS-3]
        }

        /** [DIALOGOS-3] Botones de un diálogo con el color de acento (el estándar de Android no lo sigue). */
        private fun tintButtons(act: Activity, dlg: AlertDialog) {
            val a = Themes.accentNow(act)
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(a)
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(a)
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(a)
        }

        /** [VID-4] Pide el fundido de entrada y el de salida. Cancelar no cambia nada. */
        fun askFade(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val sIn = spinner(act, FADE, cur.fadeIn.coerceIn(0, 3))
            val sOut = spinner(act, FADE, cur.fadeOut.coerceIn(0, 3))
            labelled(act, "Al empezar (de negro y sin sonido a normal)", sIn, box)
            labelled(act, "Al terminar (a negro y sin sonido)", sOut, box)
            AlertDialog.Builder(act)
                .setTitle("Fundidos")
                .setView(box)
                .setPositiveButton("Listo") { _, _ ->
                    done(cur.copy(fadeIn = sIn.selectedItemPosition, fadeOut = sOut.selectedItemPosition))
                }
                .setNegativeButton("Cancelar", null)
                .create().also { it.show(); tintButtons(act, it) }   // [DIALOGOS-3]
        }

        // ------------------------------------------------------------ Efectos para Media3

        /** Dibuja el texto en un bitmap transparente del tamaño del cuadro final (ancho × alto ya con el giro). */
        private fun renderText(ex: TextItem, w: Int, h: Int): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            fill.color = COLORS[ex.color.coerceIn(0, 3)]
            fill.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fill.textAlign = Paint.Align.CENTER
            var px = minOf(w, h) * SIZES[ex.size.coerceIn(0, 2)]
            fill.textSize = px
            val maxW = w * 0.9f
            val tw = fill.measureText(ex.text)
            if (tw > maxW) { px = px * maxW / tw; fill.textSize = px }   // nunca se sale del cuadro
            val line = Paint(fill)
            line.style = Paint.Style.STROKE
            line.strokeWidth = maxOf(2f, px * 0.14f)
            line.strokeJoin = Paint.Join.ROUND
            line.color = if (ex.color == 3) Color.WHITE else Color.BLACK
            val cx = w / 2f
            val fm = fill.fontMetrics
            val textH = fm.descent - fm.ascent
            val margin = h * 0.06f
            val top = when (ex.pos) {
                0 -> margin
                1 -> (h - textH) / 2f
                else -> h - margin - textH
            }
            val baseline = top - fm.ascent
            c.drawText(ex.text, cx, baseline, line)
            c.drawText(ex.text, cx, baseline, fill)
            return bmp
        }

        /** [VID-6] Dibuja el logo en una esquina de un bitmap transparente del tamaño del cuadro final. */
        private fun renderLogo(ex: VideoExtras, logo: Bitmap, w: Int, h: Int): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val side = minOf(w, h).toFloat()
            var k = side * LOGO_SIZES[ex.logoSize.coerceIn(0, 2)] / logo.width.toFloat()
            k = minOf(k, side * 0.4f / logo.height.toFloat())   // nunca más alto que el 40 % del lado corto
            val lw = logo.width * k
            val lh = logo.height * k
            val margin = side * 0.04f
            val left = if (ex.logoPos == 0 || ex.logoPos == 2) margin else w - margin - lw
            val top = if (ex.logoPos == 0 || ex.logoPos == 1) margin else h - margin - lh
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            p.alpha = LOGO_ALPHAS[ex.logoAlpha.coerceIn(0, 2)]
            c.drawBitmap(logo, null, RectF(left, top, left + lw, top + lh), p)
            return bmp
        }

        private fun clampFade(sec: Int, outMs: Long): Long = minOf(sec * 1000L, outMs / 2L).coerceAtLeast(0L)

        /**
         * Efectos de video: texto y fundido, en este orden, para ponerlos después del giro y antes del cambio de velocidad.
         * [w] × [h] es el tamaño del cuadro ya girado; [outMs] la duración del resultado; [speed] la velocidad elegida.
         */
        fun videoEffects(ex: VideoExtras, w: Int, h: Int, outMs: Long, speed: Float): List<Effect> {
            val list = ArrayList<Effect>()
            list.addAll(colorEffects(ex))   // [VID-9] primero el color, para que el texto y el logo no se tiñan
            val overlays = ArrayList<TextureOverlay>()
            for (t in ex.texts()) {   // [VID-7] cada texto con su momento
                val fromOut = when (t.whenIdx) {
                    3 -> maxOf(0L, outMs - 5000L)
                    else -> 0L
                }
                val toUs = when (t.whenIdx) {
                    1 -> (3000f * speed * 1000f).toLong()
                    2 -> (5000f * speed * 1000f).toLong()
                    else -> Long.MAX_VALUE
                }
                val fromUs = (fromOut * speed * 1000f).toLong()
                overlays.add(TextTimed(renderText(t, w, h), fromUs, toUs))
            }
            val lg = ex.logo
            if (lg != null) overlays.add(TextTimed(renderLogo(ex, lg, w, h), 0L, Long.MAX_VALUE))   // [VID-6] todo el video
            if (overlays.isNotEmpty()) list.add(OverlayEffect(ImmutableList.copyOf(overlays)))
            if (ex.hasFade) {
                val inUs = (clampFade(ex.fadeIn, outMs) * speed * 1000f).toLong()
                val outUs = (clampFade(ex.fadeOut, outMs) * speed * 1000f).toLong()
                val totalUs = (outMs * speed * 1000f).toLong()
                list.add(FadeMatrix(inUs, outUs, totalUs))
            }
            return list
        }

        val MUSIC_VOL_LABELS = arrayOf("Muy baja (25 %)", "Baja (50 %)", "Normal (100 %)", "Alta (150 %)")   // [AUD-4]
        val MUSIC_VOL = intArrayOf(25, 50, 100, 150)
        val ORIG_VOL_LABELS = arrayOf("Sin sonido (0 %)", "Bajo (25 %)", "Medio (50 %)", "Normal (100 %)", "Alto (150 %)")
        val ORIG_VOL = intArrayOf(0, 25, 50, 100, 150)

        /** [AUD-4] Procesador que cambia el volumen (PCM de 16 bits) del sonido de un clip. Vacío si es 100 %. */
        fun gain(percent: Int): List<AudioProcessor> {
            val l = ArrayList<AudioProcessor>()
            if (percent != 100 && percent > 0) l.add(GainAudio(percent))
            return l
        }

        private fun nameOf(act: Activity, uri: Uri): String {
            try {
                act.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) return c.getString(0) ?: "Música"
                }
            } catch (e: Exception) { }
            return "Música"
        }

        private fun pickAudio(act: Activity, cb: (Uri?) -> Unit) {
            val ca = act as? androidx.activity.ComponentActivity
            if (ca == null) {
                cb(null)
                return
            }
            val holder = arrayOfNulls<androidx.activity.result.ActivityResultLauncher<Array<String>>>(1)
            val callback = androidx.activity.result.ActivityResultCallback<Uri?> { uri ->
                try { holder[0]?.unregister() } catch (e: Exception) { }
                if (uri != null) cb(uri)
            }
            try {
                holder[0] = ca.activityResultRegistry.register(
                    "castv_music_" + System.nanoTime(),
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    callback)
                holder[0]?.launch(arrayOf("audio/*"))
            } catch (e: Throwable) {
                cb(null)
            }
        }

        /** [AUD-4] «Música y sonido»: elegir una música (opcional) y el volumen de ella y del sonido original. Sin música solo cambia el volumen. */
        fun askAudio(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val accent = Themes.accentNow(act)
            val picked = arrayOfNulls<Uri>(1)
            val pickedName = arrayOf("")
            picked[0] = cur.music
            pickedName[0] = cur.musicName
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val pick = Button(act)
            DevUi.pill(pick)
            fun pickLabel() { pick.text = if (picked[0] == null) "Elegir música…" else "Música: " + pickedName[0] + " (cambiar)" }
            pickLabel()
            pick.setOnClickListener {
                pickAudio(act) { uri ->
                    if (uri != null) {
                        picked[0] = uri
                        pickedName[0] = nameOf(act, uri)
                        pickLabel()
                    } else {
                        Toast.makeText(act.applicationContext, "No pude abrir ese audio", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            box.addView(pick, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val sMusic = spinner(act, MUSIC_VOL_LABELS, MUSIC_VOL.indexOf(cur.musicVol).let { if (it < 0) 2 else it })
            val sOrig = spinner(act, ORIG_VOL_LABELS, ORIG_VOL.indexOf(cur.origVol).let { if (it < 0) 3 else it })
            labelled(act, "Volumen de la música", sMusic, box)
            labelled(act, "Volumen del sonido del video", sOrig, box)
            val note = TextView(act)
            note.text = "La música se corta al terminar el video; si es más corta, el resto queda sin ella. No se oye en la vista previa."
            note.textSize = Tipo.METADATO
            box.addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (10 * dp).toInt() })
            val sc = android.widget.ScrollView(act)
            sc.addView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val b = AlertDialog.Builder(act)
                .setTitle("Música y sonido")
                .setView(sc)
                .setPositiveButton("Listo") { _, _ ->
                    done(cur.copy(music = picked[0], musicName = pickedName[0],
                        musicVol = MUSIC_VOL[sMusic.selectedItemPosition.coerceIn(0, MUSIC_VOL.size - 1)],
                        origVol = ORIG_VOL[sOrig.selectedItemPosition.coerceIn(0, ORIG_VOL.size - 1)]))
                }
                .setNegativeButton("Cancelar", null)
            if (cur.hasAudioMix) b.setNeutralButton("Quitar") { _, _ -> done(cur.copy(music = null, musicName = "", musicVol = 100, origVol = 100)) }
            val dlg = b.show()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent)
        }

        /** [VID-9] Brillo, contraste y saturación con los efectos de Media3 (de -100 a 100; el brillo llega a la mitad de su rango). Vacío si no hay ajuste. */
        fun colorEffects(ex: VideoExtras): List<Effect> {
            val l = ArrayList<Effect>()
            if (ex.bright != 0) l.add(Brightness(ex.bright.coerceIn(-100, 100) / 200f))
            if (ex.contrast != 0) l.add(Contrast(ex.contrast.coerceIn(-100, 100) / 100f))
            if (ex.sat != 0) l.add(HslAdjustment.Builder().adjustSaturation(ex.sat.coerceIn(-100, 100).toFloat()).build())
            return l
        }

        /** [VID-9] «Color»: tres deslizadores de -100 a 100 (brillo, contraste y saturación). La vista previa no muestra el color: se ve en el video guardado. */
        fun askColor(act: Activity, cur: VideoExtras, done: (VideoExtras) -> Unit) {
            if (act.isFinishing || act.isDestroyed) return
            val dp = act.resources.displayMetrics.density
            val accent = Themes.accentNow(act)
            val box = LinearLayout(act)
            box.orientation = LinearLayout.VERTICAL
            box.setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            val note = TextView(act)
            note.text = "La vista previa no muestra el color: se ve en el video guardado."
            note.textSize = Tipo.METADATO
            box.addView(note, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val bars = ArrayList<SeekBar>()
            fun slider(label: String, v: Int) {
                val t = TextView(act)
                t.textSize = Tipo.SECUNDARIO
                fun paint(p: Int) { t.text = label + ": " + (p - 100) }
                paint(v.coerceIn(-100, 100) + 100)
                box.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = (12 * dp).toInt() })
                val sb = SeekBar(act)
                sb.max = 200
                sb.progress = v.coerceIn(-100, 100) + 100
                sb.progressTintList = ColorStateList.valueOf(accent)
                sb.thumbTintList = ColorStateList.valueOf(accent)
                sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { paint(p) }
                    override fun onStartTrackingTouch(s: SeekBar?) { }
                    override fun onStopTrackingTouch(s: SeekBar?) { }
                })
                bars.add(sb)
                box.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            slider("Brillo", cur.bright)
            slider("Contraste", cur.contrast)
            slider("Saturación", cur.sat)
            val b = AlertDialog.Builder(act)
                .setTitle("Color")
                .setView(box)
                .setPositiveButton("Listo") { _, _ ->
                    done(cur.copy(bright = bars[0].progress - 100, contrast = bars[1].progress - 100, sat = bars[2].progress - 100))
                }
                .setNegativeButton("Cancelar", null)
            if (cur.hasColor) b.setNeutralButton("Quitar ajustes") { _, _ -> done(cur.copy(bright = 0, contrast = 0, sat = 0)) }
            val dlg = b.show()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent)
        }

        /** Efectos de audio: el fundido (va antes del de velocidad). Vacío si no hay fundido. */
        fun audioEffects(ex: VideoExtras, outMs: Long, speed: Float): List<AudioProcessor> {
            val list = ArrayList<AudioProcessor>()
            if (ex.hasFade) {
                val inMs = (clampFade(ex.fadeIn, outMs) * speed).toLong()
                val outF = (clampFade(ex.fadeOut, outMs) * speed).toLong()
                val total = (outMs * speed).toLong()
                list.add(FadeAudio(inMs, outF, total))
            }
            return list
        }

        /** [UNIR-7] Fundido a negro de UN clip al unir: sube en [inMs] al empezar y baja en [outMs] antes de [durMs]. Cada clip pide sus propias instancias. Vacío si no hay fundido. */
        fun clipFadeVideo(inMs: Long, outMs: Long, durMs: Long): List<Effect> {
            val l = ArrayList<Effect>()
            if (durMs > 0L && (inMs > 0L || outMs > 0L)) l.add(FadeMatrix(inMs * 1000L, outMs * 1000L, durMs * 1000L))
            return l
        }

        /** [UNIR-7] Lo mismo para el sonido de un clip. */
        fun clipFadeAudio(inMs: Long, outMs: Long, durMs: Long): List<AudioProcessor> {
            val l = ArrayList<AudioProcessor>()
            if (durMs > 0L && (inMs > 0L || outMs > 0L)) l.add(FadeAudio(inMs, outMs, durMs))
            return l
        }
    }
}

/** [VID-3] Bitmap del tamaño del cuadro que se ve solo entre [fromUs] y [toUs] (tiempo del video, desde el primer cuadro). */
@androidx.annotation.OptIn(UnstableApi::class)
private class TextTimed(private val bmp: Bitmap, private val fromUs: Long, private val toUs: Long) : BitmapOverlay() {
    private var base = -1L

    private fun rel(us: Long): Long {
        if (base < 0L) base = us
        return us - base
    }

    override fun getBitmap(presentationTimeUs: Long): Bitmap {
        rel(presentationTimeUs)
        return bmp
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        val t = rel(presentationTimeUs)
        val on = t >= fromUs && t < toUs
        return OverlaySettings.Builder().setAlphaScale(if (on) 1f else 0f).build()
    }
}

/** [AUD-4] Cambia el volumen en [percent] % (PCM de 16 bits; otro formato pasa sin cambio). */
@androidx.annotation.OptIn(UnstableApi::class)
private class GainAudio(private val percent: Int) : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining)
        val g = percent / 100.0
        var n = inputBuffer.position()
        val end = inputBuffer.limit()
        while (n + 2 <= end) {
            val v = (inputBuffer.getShort(n).toInt() * g).toInt().coerceIn(-32768, 32767)
            out.putShort(v.toShort())
            n += 2
        }
        inputBuffer.position(end)
        out.flip()
    }
}

/** [VID-4] Oscurece el cuadro: 0 = negro, 1 = normal. Sube durante [inUs] al empezar y baja durante [outUs] antes de [totalUs]. */
@androidx.annotation.OptIn(UnstableApi::class)
private class FadeMatrix(private val inUs: Long, private val outUs: Long, private val totalUs: Long) : RgbMatrix {
    private var base = -1L

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        if (base < 0L) base = presentationTimeUs
        val t = presentationTimeUs - base
        var g = 1f
        if (inUs > 0L) g = minOf(g, (t.toFloat() / inUs.toFloat()).coerceIn(0f, 1f))
        if (outUs > 0L) g = minOf(g, ((totalUs - t).toFloat() / outUs.toFloat()).coerceIn(0f, 1f))
        return floatArrayOf(
            g, 0f, 0f, 0f,
            0f, g, 0f, 0f,
            0f, 0f, g, 0f,
            0f, 0f, 0f, 1f
        )
    }
}

/** [VID-4] Sube el volumen al empezar y lo baja al terminar (PCM de 16 bits). Las duraciones van en ms de audio ya sin cambio de velocidad. */
@androidx.annotation.OptIn(UnstableApi::class)
private class FadeAudio(private val inMs: Long, private val outMs: Long, private val totalMs: Long) : BaseAudioProcessor() {
    private var pos = 0L        // cuadros de audio ya procesados
    private var inF = 0L
    private var outF = 0L
    private var totF = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET   // otro formato: pasa sin fundido
        val r = inputAudioFormat.sampleRate.toLong()
        inF = inMs * r / 1000L
        outF = outMs * r / 1000L
        totF = totalMs * r / 1000L
        return inputAudioFormat
    }

    override fun onFlush() {
        pos = 0L
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val ch = maxOf(1, inputAudioFormat.channelCount)
        val frameBytes = 2 * ch
        val out = replaceOutputBuffer(remaining)
        var n = inputBuffer.position()
        val end = inputBuffer.limit()
        while (n + frameBytes <= end) {
            var g = 1.0
            if (inF > 0L) g = minOf(g, pos.toDouble() / inF.toDouble())
            if (outF > 0L) g = minOf(g, (totF - pos).toDouble() / outF.toDouble())
            if (g < 0.0) g = 0.0
            for (k in 0 until ch) {
                val s = inputBuffer.getShort(n + 2 * k).toInt()
                out.putShort((s * g).toInt().toShort())
            }
            n += frameBytes
            pos++
        }
        inputBuffer.position(end)
        out.flip()
    }
}
