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

    /** [DESARROLLO-TRANSP-2] Relleno translúcido de la receta, para vistas que no usan [fondo] (chips, campos): misma fuente, mismo color. */
    fun rellenoColor(ctx: Context): Int = (ContextCompat.getColor(ctx, R.color.vlc_muted) and 0x00FFFFFF) or RELLENO

    /** [DESARROLLO-TRANSP-2] Borde translúcido de la receta, para vistas que no usan [fondo]. */
    fun bordeColor(ctx: Context): Int = (ContextCompat.getColor(ctx, R.color.vlc_muted) and 0x00FFFFFF) or BORDE

    /** La misma tarjeta, pulsable: ondulación con el color de acento. */
    fun pulsable(ctx: Context): RippleDrawable {
        val acc = Themes.accentNow(ctx)
        return RippleDrawable(ColorStateList.valueOf((acc and 0x00FFFFFF) or 0x33000000), fondo(ctx), null)
    }

    /** [TARJETA-3c] Tarjeta marcada (reproduciendo, seleccionada o arrastrada): relleno de acento translúcido ([relleno] = alfa 0-255) y borde de acento de 2 dp. Nunca sólido (R14). */
    fun activa(ctx: Context, relleno: Int = 0x33): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        val acc = Themes.accentNow(ctx) and 0x00FFFFFF
        return GradientDrawable().apply {
            cornerRadius = RADIO_DP * d
            setColor((relleno.coerceIn(0, 255) shl 24) or acc)
            setStroke((2 * d).toInt().coerceAtLeast(1), acc or 0xAA000000.toInt())
        }
    }

    /** [MAS-TITULOS-1] Título de sección de «Más»: tinte de acento translúcido, para que no tenga el tono de sus opciones (R14). */
    fun cabecera(ctx: Context): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        val acc = Themes.accentNow(ctx) and 0x00FFFFFF
        return GradientDrawable().apply {
            cornerRadius = RADIO_DP * d
            setColor(acc or 0x38000000)
            setStroke(d.toInt().coerceAtLeast(1), acc or 0x73000000)
        }
    }

    /** [TARJETA-3c] Tarjeta de una fila o cuadrícula: normal o marcada ([marcada]), con la ondulación de acento. */
    fun fila(ctx: Context, marcada: Boolean): RippleDrawable {
        val acc = Themes.accentNow(ctx)
        val base = if (marcada) activa(ctx) else fondo(ctx)
        return RippleDrawable(ColorStateList.valueOf((acc and 0x00FFFFFF) or 0x33000000), base, null)
    }
}
