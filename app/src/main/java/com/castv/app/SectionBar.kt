package com.castv.app

import android.content.Intent
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat

/**
 * [SECCIONES-2] La barra inferior de CASTV dentro del Navegador y de Canales. Cambiar de sección trae la pantalla
 * que ya existe al frente (sin crearla otra vez ni cerrar la actual), así cada una se queda como estaba.
 */
object SectionBar {
    const val EXTRA = "castv_sec"
    /** [INICIO-1] Inicio («Para ti»), primera de la barra. */
    const val HOME = "home"
    const val VIDEO = "video"
    const val AUDIO = "audio"
    const val CHANNELS = "channels"
    const val BROWSER = "browser"
    const val QUEUE = "queue"
    const val MORE = "more"
    /** [REORDENAR-CASA-1b] */
    const val CASA = "casa"
    /** [SECCIONES-3] Volver a la principal tal como estaba (sin cambiar de Video a Audio). */
    const val BACK = "back"

    /** [SECCIONES-3] Ya hubo pantallas traídas al frente: «Atrás» en la principal no debe cerrarla si tiene otras debajo. */
    var used = false

    /** Cuántas pistas hay en la cola (lo anota la pantalla principal). */
    var queueCount = 0

    private class Entry(val id: String, val label: String, val icon: Int)

    private val entries = listOf(
        Entry(HOME, "Inicio", R.drawable.ic_nav_home),   // [INICIO-1]
        Entry(VIDEO, "Video", R.drawable.ic_nav_video),
        Entry(AUDIO, "Audio", R.drawable.ic_nav_audio),
        Entry(CHANNELS, "Canales", R.drawable.ic_nav_channels),
        Entry(BROWSER, "Navegador", R.drawable.ic_nav_browser),
        Entry(CASA, "Casa", R.drawable.ic_nav_casa),
        Entry(MORE, "Más", R.drawable.ic_nav_more))

    fun create(a: AppCompatActivity, current: String): LinearLayout {
        val bar = LinearLayout(a)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundResource(R.drawable.bg_bottom_nav)
        bar.tag = current
        val d = a.resources.displayMetrics.density
        refresh(a, bar)   // [SECCIONES-ORDEN-1] arma las pestañas visibles en el orden elegido
        bar.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (60 * d).toInt())
        return bar
    }

    /** [SECCIONES-ORDEN-1] Arma las pestañas: las visibles, en el orden de Más › «Barra de secciones»; la pantalla actual siempre se ve. */
    private fun fill(a: AppCompatActivity, bar: LinearLayout) {
        val current = bar.tag as? String
        val d = a.resources.displayMetrics.density
        bar.removeAllViews()
        for (id in SeccionesOrden.visibles(a, current)) {
            val e = entries.firstOrNull { it.id == id } ?: continue
            val t = TextView(a)
            t.tag = e.id
            t.gravity = Gravity.CENTER
            t.maxLines = 1
            t.compoundDrawablePadding = (2 * d).toInt()
            t.setPadding((1 * d).toInt(), (8 * d).toInt(), (1 * d).toInt(), (6 * d).toInt())
            t.setOnClickListener { if (e.id != current) open(a, e.id) }
            bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
    }

    /** Repone textos, iconos y colores (estilo de la barra, acento y número de la cola); si cambió el orden o lo oculto, rehace las pestañas. */
    fun refresh(a: AppCompatActivity, bar: LinearLayout) {
        val esperadas = SeccionesOrden.visibles(a, bar.tag as? String)
        val actuales = (0 until bar.childCount).map { bar.getChildAt(it).tag }   // [SECCIONES-ORDEN-1]
        if (esperadas != actuales) fill(a, bar)
        val style = CastvNavStyle.saved(a)
        val on = Themes.accentNow(a)
        val off = ContextCompat.getColor(a, R.color.vlc_muted)
        for (k in 0 until bar.childCount) {
            val t = bar.getChildAt(k) as? TextView ?: continue
            val e = entries.firstOrNull { it.id == t.tag } ?: continue
            var label = e.label
            if (e.id == QUEUE && queueCount > 0) label = if (style == 1) "$queueCount" else "Cola ($queueCount)"
            t.contentDescription = e.label
            t.text = if (style == 1 && !(e.id == QUEUE && queueCount > 0)) "" else label
            t.setCompoundDrawablesWithIntrinsicBounds(0, if (style == 2) 0 else e.icon, 0, 0)
            val max = (if (style == 2) Tipo.SECUNDARIO else Tipo.METADATO).toInt()
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(t, 9, max, 1, TypedValue.COMPLEX_UNIT_SP)
            val c = if (e.id == bar.tag || (e.id == QUEUE && queueCount > 0)) on else off
            t.setTextColor(c)
            TextViewCompat.setCompoundDrawableTintList(t, ColorStateList.valueOf(c))
        }
    }

    /** Va a la sección [id] sin cerrar la pantalla actual. Canales respeta su PIN. */
    fun open(a: AppCompatActivity, id: String, query: String? = null) {
        val go = {
            used = true
            val cls = when (id) {
                CHANNELS -> M3uActivity::class.java
                BROWSER -> BrowserActivity::class.java
                else -> MainActivity::class.java
            }
            val i = Intent(a, cls).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            if (cls == MainActivity::class.java) i.putExtra(EXTRA, id)
            if (query != null) i.putExtra("q", query)
            a.startActivity(i)
        }
        if (id == CHANNELS && ParentalPin.guardsChannels(a)) ParentalPin.ask(a, "PIN para abrir Canales") { go() } else go()
    }
}
