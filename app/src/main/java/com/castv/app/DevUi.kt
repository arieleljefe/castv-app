package com.castv.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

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

    /** Nombre de la TV sin la IP repetida entre paréntesis. */
    fun nombre(name: String, ip: String): String = name.replace("($ip)", "").trim().ifEmpty { ip }
}
