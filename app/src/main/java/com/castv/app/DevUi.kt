package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** [VISUAL-1] Piezas visuales comunes de Desarrollo y del selector de TV. Respeta el fondo y la transparencia del tema. */
object DevUi {

    /** [DEV-PRO-1] Colores de estado comunes de Desarrollo (error, aviso y bien). */
    val RED = 0xFFE5484D.toInt()
    val AMBER = 0xFFD98B00.toInt()
    val GREEN = 0xFF22A861.toInt()

    /** [DEV-PRO-1] Encabezado común de las pantallas de Desarrollo: flecha con toque de 48 dp, título y una línea que dice para qué sirve. */
    fun header(act: Activity, title: String, sub: String): View {
        val d = act.resources.displayMetrics.density
        val txt = ContextCompat.getColor(act, R.color.vlc_text)
        val muted = ContextCompat.getColor(act, R.color.vlc_muted)
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding((8 * d).toInt(), (8 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
        row.setBackgroundColor(Themes.color(act, R.attr.castvRowBg))   // [DESARROLLO-TRANSP-1] el título se lee sobre la imagen; sin imagen = igual que el fondo
        val back = TextView(act)
        back.text = "←"
        back.textSize = Tipo.GRANDE
        back.setTextColor(txt)
        back.gravity = Gravity.CENTER
        back.contentDescription = "Atrás"
        back.minWidth = (48 * d).toInt()
        back.minHeight = (48 * d).toInt()
        val sel = TypedValue()
        if (act.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, sel, true)) back.setBackgroundResource(sel.resourceId)
        back.setOnClickListener { act.finish() }
        row.addView(back)
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(act)
        t.text = title
        t.textSize = Tipo.PANTALLA
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(txt)
        col.addView(t)
        val s = TextView(act)
        s.text = sub
        s.textSize = Tipo.METADATO
        s.setTextColor(muted)
        col.addView(s)
        row.addView(col, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** Texto legible sobre el color de acento: oscuro si el acento es claro, blanco si es oscuro. */
    fun onAccent(accent: Int): Int {
        val lum = 0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent)
        return if (lum > 150) Color.parseColor("#10151C") else Color.WHITE
    }

    /**
     * [DESARROLLO-TRANSP-1] Color de panel del tema: con imagen de fondo es el translúcido que eligió Ariel
     * (Ajustes › Interfaz › Transparencia de paneles); sin imagen es la superficie de siempre.
     */
    fun panel(ctx: Context): Int = Themes.color(ctx, R.attr.castvPanelBg)

    /** [DESARROLLO-TRANSP-1] Texto suelto sobre la imagen: franja con el color de fila del tema (sin imagen no se nota). */
    fun onImage(t: TextView): TextView {
        val g = GradientDrawable()
        g.cornerRadius = 10 * t.resources.displayMetrics.density
        g.setColor(Themes.color(t.context, R.attr.castvRowBg))
        t.background = g
        return t
    }

    /** Tarjeta con el panel y el borde del tema. */
    fun card(ctx: Context): GradientDrawable {
        val d = ctx.resources.displayMetrics.density
        val g = GradientDrawable()
        g.cornerRadius = 18 * d
        g.setColor(panel(ctx))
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
