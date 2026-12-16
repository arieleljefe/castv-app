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

/** [DEV-TABS-1] Pestañas de abajo de «Desarrollo»: Registro · Servidor · Herramientas. */
object DevTabs {

    fun bar(act: Activity, current: Int): View {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(6), dp(4), dp(6), dp(6))
        row.setBackgroundColor(DevUi.panel(act))   // [DESARROLLO-TRANSP-1]
        val names = arrayOf("Registro", "Red y TVs", "Servidor", "Herramientas")
        val icons = intArrayOf(R.drawable.ic_dev_log, R.drawable.ic_dev_net, R.drawable.ic_dev_server, R.drawable.ic_dev_tools)
        for (i in names.indices) {
            if (i == 1) continue   // [REORDENAR-CASA-1a] el barrido vive en Más › Mi red
            val t = TextView(act)
            t.text = names[i]
            t.textSize = Tipo.METADATO
            t.gravity = Gravity.CENTER
            t.minHeight = dp(56)
            t.compoundDrawablePadding = dp(2)
            if (i == current) {
                val g = GradientDrawable()
                g.cornerRadius = dp(16).toFloat()
                g.setColor(Themes.accentNow(act))
                t.background = g
                t.setTextColor(DevUi.onAccent(Themes.accentNow(act)))
                t.setTypeface(null, Typeface.BOLD)
                t.setCompoundDrawables(null, DevUi.icon(act, icons[i], DevUi.onAccent(Themes.accentNow(act)), 24), null, null)   // [DEV-ICONOS-1]
            } else {
                val c = androidx.core.content.ContextCompat.getColor(act, R.color.vlc_text)
                t.setTextColor(c)
                t.setCompoundDrawables(null, DevUi.icon(act, icons[i], c, 24), null, null)   // [DEV-ICONOS-1]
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
