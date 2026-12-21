package com.castv.app

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * [MODO-SEGURO-1] Pantalla mínima que sale cuando CASTV se cerró dos veces seguidas. No carga biblioteca, temas ni TV.
 * «Reparar» solo borra archivos temporales y hace que se abra en la lista: no toca favoritos, listas, historial ni ajustes.
 */
class SafeModeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(pad, pad, pad, pad)
        box.addView(TextView(this).apply {
            text = "CASTV se cerró dos veces seguidas"
            textSize = 22f
        })
        box.addView(TextView(this).apply {
            text = "Elige qué hacer. «Reparar» borra solo archivos temporales: tus favoritos, listas y ajustes quedan como están."
            textSize = 16f
            setPadding(0, pad / 2, 0, pad)
        })
        fun button(label: String, onClick: () -> Unit) {
            box.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener { onClick() }
            })
        }
        button("Reparar y abrir") { repair() }
        button("Abrir sin reparar") { openApp() }
        button("Buscar actualización") { update() }
        button("Compartir diagnóstico") { share() }   // [DIAGNOSTICO-1]
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(box)
        })
    }

    private fun repair() {
        try { cacheDir.listFiles()?.forEach { it.deleteRecursively() } } catch (e: Exception) { DebugLog.err("SEGURO temporales", e) }
        getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("home_open", false).apply()
        openApp()
    }

    private fun openApp() {
        CrashLog.markStable(this)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun update() {
        try {
            Store.init(this)
            startActivity(Intent(this, SettingsActivity::class.java).putExtra("autoUpdate", true))
        } catch (e: Exception) { CastvToast.makeText(this, "No se pudo abrir la búsqueda", Toast.LENGTH_LONG).show() }
    }

    private fun share() {
        // [DIAGNOSTICO-1] informe completo (red, TVs, cierres y registro); si algo falla sin la app arrancada, queda el de cierres
        val full = try { DevReport.build(this) } catch (e: Throwable) { null }
        val text = if (full != null) "CASTV: diagnóstico completo\n\n" + full else "CASTV: informe de cierres\n\n" + CrashLog.report(this)
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir informe"))
        } catch (e: Exception) { CastvToast.makeText(this, "No hay una app para compartirlo", Toast.LENGTH_LONG).show() }
    }
}
