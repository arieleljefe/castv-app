package com.castv.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.core.content.ContextCompat

/**
 * [TARJETA-1] Una sola tarjeta para toda la app (INTERFAZ-PRO punto 3). Receta única: radio 16 dp, relleno translúcido con
 * el tono secundario del tema (13 %), borde de 1 dp (20 %) y, si es pulsable, ondulación con el acento. El relleno NUNCA es
 * sólido (R14: la transparencia es el estilo de Ariel). Si hay que ajustar el aspecto de todas las tarjetas, se cambia aquí.
 */
object Tarjeta {
    const val RADIO_DP = 16
    private const val RELLENO = 0x22000000
    private const val BORDE = 0x33000000

    /** Fondo de tarjeta con la receta única. */
    fun fondo(ctx: Context): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        val muted = ContextCompat.getColor(ctx, R.color.vlc_muted) and 0x00FFFFFF
        return GradientDrawable().apply {
            cornerRadius = RADIO_DP * d
            setColor(muted or RELLENO)
            setStroke(d.toInt().coerceAtLeast(1), muted or BORDE)
        }
    }

    /** La misma tarjeta, pulsable: ondulación con el color de acento. */
    fun pulsable(ctx: Context): RippleDrawable {
        val acc = Themes.accentNow(ctx)
        return RippleDrawable(ColorStateList.valueOf((acc and 0x00FFFFFF) or 0x33000000), fondo(ctx), null)
    }
}
