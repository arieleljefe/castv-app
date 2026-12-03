package com.castv.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** [DEV-TABS-1] Pestañas de abajo de «Desarrollo»: Registro · Red y TVs · Servidor · Herramientas. */
object DevTabs {

    fun bar(act: Activity, current: Int): View {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(6), dp(4), dp(6), dp(6))
        row.setBackgroundColor(Themes.color(act, R.attr.castvSurface))
        val names = arrayOf("📜\nRegistro", "📡\nRed y TVs", "🖥\nServidor", "🧰\nHerramientas")
        for (i in names.indices) {
            val t = TextView(act)
            t.text = names[i]
            t.textSize = 12f
            t.gravity = Gravity.CENTER
            t.minHeight = dp(56)
            if (i == current) {
                val g = GradientDrawable()
                g.cornerRadius = dp(16).toFloat()
                g.setColor(Themes.accentNow(act))
                t.background = g
                t.setTextColor(DevUi.onAccent(Themes.accentNow(act)))
                t.setTypeface(null, Typeface.BOLD)
            } else {
                t.setTextColor(androidx.core.content.ContextCompat.getColor(act, R.color.vlc_text))
                t.setOnClickListener { open(act, i) }
            }
            row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun open(act: Activity, tab: Int) {
        val i = when (tab) {
            0 -> Intent(act, DevLogActivity::class.java)
            1 -> Intent(act, NetScanActivity::class.java)
            else -> Intent(act, DevToolsActivity::class.java).putExtra("tab", tab)
        }
        act.startActivity(i)
        act.finish()
        @Suppress("DEPRECATION")
        act.overridePendingTransition(0, 0)
    }
}
