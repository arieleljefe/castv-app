package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** [DEV-TABS-1] Pestañas «Servidor» y «Herramientas» de Desarrollo. */
class DevToolsActivity : CastvActivity() {

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    private var state: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val tab = intent.getIntExtra("tab", 2)
        val txt = ContextCompat.getColor(this, R.color.vlc_text)

        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        val header = LinearLayout(this)
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(8), dp(8), dp(16), dp(8))
        val back = TextView(this)
        back.text = "←"
        back.textSize = 26f
        back.setTextColor(txt)
        back.contentDescription = "Atrás"
        back.setPadding(dp(12), dp(4), dp(12), dp(4))
        back.setOnClickListener { finish() }
        header.addView(back)
        val title = TextView(this)
        title.text = if (tab == 2) "Desarrollo · servidor" else "Desarrollo · herramientas"
        title.textSize = 20f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(txt)
        header.addView(title)
        root.addView(header)

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(12), dp(4), dp(12), dp(12))

        fun button(label: String, onClick: () -> Unit) {
            val t = TextView(this)
            t.text = label
            t.textSize = 15f
            t.setTextColor(txt)
            t.gravity = Gravity.CENTER_VERTICAL
            t.minHeight = dp(56)
            t.setPadding(dp(18), dp(6), dp(18), dp(6))
            val g = GradientDrawable()
            g.cornerRadius = dp(18).toFloat()
            g.setColor(Themes.color(this, R.attr.castvSurface))
            g.setStroke(dp(1), Themes.color(this, R.attr.castvStroke))
            t.background = g
            t.setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            box.addView(t, lp)
        }

        if (tab == 2) {
            val s = TextView(this)
            s.textSize = 13f
            s.typeface = Typeface.MONOSPACE
            s.setTextColor(txt)
            s.setTextIsSelectable(true)
            s.setPadding(dp(4), dp(4), dp(4), dp(12))
            state = s
            box.addView(s)
            button("🔄 Actualizar") { refresh() }
            button("📺 Elegir TV") { TvElegir.mostrar(this) { refresh() } }
            button("📋 Copiar estos datos") { copy(state?.text?.toString() ?: "") }
        } else {
            button("📋 Copiar informe completo") { copy(DevReport.build(this)) }
            button("📤 Compartir informe completo") { share(DevReport.build(this)) }
            button("🧹 Limpiar registro") {
                AlertDialog.Builder(this)
                    .setTitle("Limpiar registro")
                    .setMessage("Se borrará el registro actual.")
                    .setPositiveButton("Limpiar") { _, _ -> DebugLog.clear(); toast("🧹 Registro limpio") }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            button("🧠 Pruebas de IA") {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("dev_ai", true))
            }
        }

        val scroll = ScrollView(this)
        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(DevTabs.bar(this, tab))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val s = state ?: return
        s.text = try { DevReport.resumen(this) } catch (e: Exception) { "No se pudo leer el estado" }
    }

    private fun copy(text: String) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("CASTV", text))
            toast("📋 Copiado")
        } catch (e: Exception) { toast("No se pudo copiar") }
    }

    private fun share(text: String) {
        try {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir informe"))
        } catch (e: Exception) { toast("No se pudo compartir") }
    }
}
