package com.castv.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** [GRAFICAS-38] «Tu resumen» con gráficas de barras sobre un panel translúcido (R14). */
object StatsChart {
    data class Chart(val title: String, val bars: List<Pair<String, Int>>)

    private fun themeColor(a: Activity, attr: Int, fallback: Int): Int {
        val v = TypedValue()
        if (attr == 0 || !a.theme.resolveAttribute(attr, v, true)) return fallback
        return if (v.type >= TypedValue.TYPE_FIRST_COLOR_INT && v.type <= TypedValue.TYPE_LAST_COLOR_INT) v.data
        else if (v.resourceId != 0) try { a.getColor(v.resourceId) } catch (e: Exception) { fallback }
        else fallback
    }

    private fun named(a: Activity, name: String, fallback: Int) =
        themeColor(a, a.resources.getIdentifier(name, "attr", a.packageName), fallback)

    fun show(a: Activity, title: CharSequence, charts: List<Chart>, detail: String, onClose: () -> Unit, onTop: () -> Unit) {
        val d = a.resources.displayMetrics.density
        fun dp(n: Int) = (n * d).toInt()
        val fg = themeColor(a, android.R.attr.textColorPrimary, Color.GRAY)
        val accent = themeColor(a, android.R.attr.colorAccent, Color.GRAY)
        val panel = named(a, "castvPanelBg", 0x22888888)
        val base = named(a, "castvSheetBg", themeColor(a, android.R.attr.colorBackground, Color.DKGRAY))
        // Nunca sólido: se baja la opacidad si el tema la trae completa; si ya es translúcido se respeta.
        fun soft(c: Int, max: Int) = (c and 0x00FFFFFF) or (minOf(Color.alpha(c), max) shl 24)
        fun box(color: Int) = GradientDrawable().apply {
            setColor(color)
            cornerRadius = 16 * d
            setStroke(dp(1), 0x33888888)
        }
        fun label(s: CharSequence, size: Float) = TextView(a).apply {
            text = s
            textSize = size
            setTextColor(fg)
        }

        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        for (c in charts) {
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                background = box(soft(panel, 0x99))
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            card.addView(label(c.title, 14f).apply { typeface = Typeface.DEFAULT_BOLD })
            val max = c.bars.maxOfOrNull { it.second } ?: 0
            if (max == 0) card.addView(label("Aún sin datos: se llena con el uso.", 12f))
            else for ((name, n) in c.bars) {
                val row = LinearLayout(a).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, 0)
                }
                row.addView(label(name, 12f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(dp(84), ViewGroup.LayoutParams.WRAP_CONTENT))
                val track = LinearLayout(a).apply { weightSum = max.toFloat() }
                val bar = View(a).apply {
                    background = GradientDrawable().apply { setColor(accent); cornerRadius = 4 * d }
                }
                track.addView(bar, LinearLayout.LayoutParams(0, dp(10), n.toFloat()))
                row.addView(track, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(label(n.toString(), 12f).apply { gravity = Gravity.END },
                    LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
                card.addView(row)
            }
            col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
        col.addView(label(detail, 13f))

        val dialog = Dialog(a)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = box(soft(base, 0xD8))
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        root.addView(label(title, 18f).apply { setPadding(0, 0, 0, dp(10)) })
        root.addView(ScrollView(a).apply { addView(col) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val buttons = LinearLayout(a)
        fun button(s: String, run: () -> Unit) = label(s, 15f).apply {
            setTextColor(accent)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setOnClickListener { dialog.dismiss(); run() }
        }
        buttons.addView(button("Lo más visto", onTop), LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(button("Cerrar", onClose), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(buttons)
        dialog.setContentView(root)
        dialog.setOnCancelListener { onClose() }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val m = a.resources.displayMetrics
            setLayout((m.widthPixels * 0.94f).toInt(), (m.heightPixels * 0.82f).toInt())
        }
    }
}
