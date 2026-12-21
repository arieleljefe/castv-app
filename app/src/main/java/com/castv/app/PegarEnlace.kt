package com.castv.app

import android.content.ClipboardManager
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * [AVISOS-21] INTERFAZ-PRO punto 21: los recuadros que piden un enlace (Reproducir enlace, Enlace → MP3, Añadir podcast) ya no leen el
 * portapapeles solos al abrirse: Android 13 o más nuevo lo anuncia con «Se copió CASTV desde el portapapeles» y la persona no sabe por qué.
 * Ahora hay un botón «Pegar el enlace copiado»: el aviso de Android sale solo cuando se toca y se entiende solo. Nada se guarda ni va al /log (R9).
 */
object PegarEnlace {

    /** La caja del recuadro: el campo, el botón de pegar y una línea que explica el aviso de Android. */
    fun caja(ctx: Context, input: EditText): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(10), dp(20), 0)
        box.addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val pegar = TextView(ctx)
        pegar.text = "Pegar el enlace copiado"
        pegar.textSize = Tipo.SECUNDARIO
        pegar.setTextColor(Themes.accentNow(ctx))
        pegar.setTypeface(null, android.graphics.Typeface.BOLD)
        pegar.gravity = Gravity.CENTER_VERTICAL
        pegar.minHeight = dp(48)
        val sel = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
        pegar.setBackgroundResource(sel.resourceId)
        pegar.setOnClickListener { pegarEn(ctx, input) }
        box.addView(pegar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val nota = TextView(ctx)
        nota.text = "Al pegar, Android puede avisar que CASTV leyó el portapapeles: es normal."
        nota.textSize = Tipo.METADATO
        nota.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_muted))
        box.addView(nota, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return box
    }

    private fun pegarEn(ctx: Context, input: EditText) {
        val c = try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        } catch (e: Exception) { null }
        if (c != null && (c.startsWith("http://", true) || c.startsWith("https://", true))) {
            input.setText(c)
            input.setSelection(input.text.length)
        } else {
            CastvToast.makeText(ctx, "No hay un enlace copiado. Copia uno que empiece con http:// o https://", Toast.LENGTH_SHORT).show()
        }
    }
}
