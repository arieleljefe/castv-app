package com.castv.app

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** [ESTADOS-6a] Un solo aspecto para vacío, cargando y error: icono, frase y, si sirve, una acción. */
object Estados {
    private fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun bloque(c: Context, icono: Int, titulo: String, detalle: String = "",
               accion: String? = null, onAccion: (() -> Unit)? = null): LinearLayout {
        val muted = ContextCompat.getColor(c, R.color.vlc_muted)
        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(c, 24), dp(c, 24), dp(c, 24), dp(c, 16))
        val ancho = LinearLayout.LayoutParams.MATCH_PARENT
        val alto = LinearLayout.LayoutParams.WRAP_CONTENT
        box.layoutParams = LinearLayout.LayoutParams(ancho, alto)
        val ic = ImageView(c)
        ic.setImageResource(icono)
        ic.setColorFilter(muted)
        box.addView(ic, LinearLayout.LayoutParams(dp(c, 56), dp(c, 56)))
        val t = TextView(c)
        t.text = titulo
        t.textSize = Tipo.FILA
        t.setTypeface(null, Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.setTextColor(ContextCompat.getColor(c, R.color.vlc_text))
        t.setPadding(0, dp(c, 12), 0, dp(c, 4))
        box.addView(t)
        if (detalle.isNotEmpty()) {
            val d = TextView(c)
            d.text = detalle
            d.textSize = Tipo.SECUNDARIO
            d.gravity = Gravity.CENTER
            d.setTextColor(muted)
            box.addView(d)
        }
        if (accion != null && onAccion != null) {
            val b = TextView(c)
            b.text = accion
            b.textSize = Tipo.SECUNDARIO
            b.setTypeface(null, Typeface.BOLD)
            b.gravity = Gravity.CENTER
            b.minHeight = dp(c, 48)
            b.setTextColor(ContextCompat.getColor(c, R.color.vlc_text))
            b.background = Tarjeta.pulsable(c)
            b.setPadding(dp(c, 24), dp(c, 8), dp(c, 24), dp(c, 8))
            b.setOnClickListener { onAccion() }
            val lp = LinearLayout.LayoutParams(alto, alto)
            lp.topMargin = dp(c, 16)
            box.addView(b, lp)
        }
        return box
    }

    fun cargando(c: Context, frase: String): LinearLayout = bloque(c, R.drawable.ic_mas_refresh, frase)

    fun error(c: Context, frase: String, reintentar: (() -> Unit)? = null): LinearLayout =
        bloque(c, R.drawable.ic_mas_refresh, "No se pudo cargar", frase,
            if (reintentar != null) "Reintentar" else null, reintentar)

    /** Para el TextView de lista vacía: el icono va pegado encima de la frase. */
    fun conIcono(c: Context, icono: Int, frase: String): CharSequence {
        val d = ContextCompat.getDrawable(c, icono)?.mutate() ?: return frase
        d.setTint(ContextCompat.getColor(c, R.color.vlc_muted))
        d.setBounds(0, 0, dp(c, 56), dp(c, 56))
        val s = SpannableStringBuilder("\u2022\n\n")
        s.setSpan(ImageSpan(d), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.append(frase)
        return s
    }
}
