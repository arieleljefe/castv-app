package com.castv.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.Button

/** [VISUAL-1] Piezas visuales comunes de Desarrollo y del selector de TV. Respeta el fondo y la transparencia del tema. */
object DevUi {

    /** Texto legible sobre el color de acento: oscuro si el acento es claro, blanco si es oscuro. */
    fun onAccent(accent: Int): Int {
        val lum = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
        return if (lum > 150) Color.parseColor("#10151C") else Color.WHITE
    }

    /** Tarjeta con la superficie y el borde del tema. */
    fun card(ctx: Context): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        val g = GradientDrawable()
        g.cornerRadius = 18 * d
        g.setColor(Themes.color(ctx, R.attr.castvSurface))
        g.setStroke(d.toInt().coerceAtLeast(1), Themes.color(ctx, R.attr.castvStroke))
        return g
    }

    /** [TALLER-EDITOR-4] Botón redondeado con la superficie y el borde del tema, en vez del gris de Android. */
    fun pill(b: Button) {
        val d = b.resources.displayMetrics.density
        val accent = Themes.accentNow(b.context)
        val shape = card(b.context)
        shape.cornerRadius = 24 * d
        b.background = RippleDrawable(ColorStateList.valueOf((accent and 0x00FFFFFF) or 0x33000000), shape, null)
        b.setTextColor(accent)
        b.stateListAnimator = null
        b.isAllCaps = false
        b.minHeight = (48 * d).toInt()
        b.minimumHeight = (48 * d).toInt()
        b.setPadding((18 * d).toInt(), 0, (18 * d).toInt(), 0)
    }

    /** [DEV-ICONOS-1] Icono vectorial de Desarrollo, teñido con [color] y de [sizeDp] dp (reemplaza a los emojis). */
    fun icon(ctx: Context, res: Int, color: Int, sizeDp: Int): Drawable? {
        val dr = ContextCompat.getDrawable(ctx, res)?.mutate() ?: return null
        val px = (sizeDp * ctx.resources.displayMetrics.density).toInt()
        dr.setTint(color)
        dr.setBounds(0, 0, px, px)
        return dr
    }

    /** [DETALLES-1] La calidad en vivo con su nombre, no con el número guardado. */
    fun calidad(q: Int): String = when (q) { 1 -> "Media"; 2 -> "Alta"; else -> "Baja" }

    /** Nombre de la TV sin la IP repetida entre paréntesis. */
    fun nombre(name: String, ip: String): String = name.replace("($ip)", "").trim().ifEmpty { ip }
}
