package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** [FTP-1] Más › «Compartir con PC»: enciende y apaga el servidor FTP del teléfono ([FtpService]). */
class FtpActivity : CastvActivity() {

    private lateinit var estado: TextView
    private lateinit var datos: TextView
    private lateinit var actividad: TextView
    private lateinit var boton: Button
    private lateinit var totalBox: CheckBox
    private lateinit var permiso: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val txt = ContextCompat.getColor(this, R.color.vlc_text)
        val muted = ContextCompat.getColor(this, R.color.vlc_muted)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        root.addView(DevUi.header(this, "Compartir con PC", "Pasa archivos por tu Wi-Fi con FTP"))

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16), dp(8), dp(16), dp(16))
        fun texto(size: Float, color: Int): TextView {
            val t = TextView(this)
            t.textSize = size
            t.setTextColor(color)
            return t
        }
        fun tarjeta(t: TextView) {
            t.background = DevUi.card(this)
            t.setPadding(dp(16), dp(14), dp(16), dp(14))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(10)
            body.addView(t, lp)
        }
        estado = texto(16f, txt)
        tarjeta(estado)
        datos = texto(15f, txt)
        datos.setTextIsSelectable(true)
        tarjeta(datos)

        boton = Button(this)
        DevUi.pill(boton)
        boton.setOnClickListener {
            if (FtpService.encendido) FtpService.apagar(this) else FtpService.encender(this, totalBox.isChecked)
        }
        body.addView(boton)
        val copiar = Button(this)
        copiar.text = "Copiar dirección"
        DevUi.pill(copiar)
        copiar.setOnClickListener {
            if (!FtpService.encendido) aviso("Primero enciende el servidor")
            else try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FTP", FtpService.direccion))
                aviso("Dirección copiada")
            } catch (e: Exception) { aviso("No se pudo copiar") }
        }
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.topMargin = dp(8)
        body.addView(copiar, clp)

        totalBox = CheckBox(this)
        totalBox.text = "Control total: borrar, renombrar, crear carpetas y reemplazar"
        totalBox.setTextColor(txt)
        totalBox.minHeight = dp(48)
        body.addView(totalBox)
        permiso = Button(this)
        permiso.text = "Permitir ver todos los archivos"
        DevUi.pill(permiso)
        permiso.setOnClickListener { pedirTodos() }
        body.addView(permiso)

        val ayuda = texto(13f, muted)
        ayuda.text = "En la PC: escribe la dirección en el Explorador de archivos (o usa FileZilla en modo pasivo).\n" +
            "Sin «Control total» solo se puede subir a «Recibidos» y nada se borra ni se reemplaza.\n" +
            "Sigue encendido al salir (aviso fijo con «Apagar») y se apaga solo a las 4 horas. FTP no cifra: úsalo solo en tu Wi-Fi."
        ayuda.setPadding(0, dp(12), 0, dp(12))
        body.addView(ayuda)
        actividad = texto(12f, muted)
        body.addView(actividad)

        val scroll = ScrollView(this)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        FtpService.alCambiar = { if (!isDestroyed) pintar() }
        pintar()
    }

    override fun onPause() {
        FtpService.alCambiar = null
        super.onPause()
    }

    private fun aviso(m: String) = CastvToast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun pintar() {
        val on = FtpService.encendido
        estado.text = if (on) "● Encendido" + (if (FtpService.control) " · control total" else "") else "○ Apagado"
        datos.text = if (on) "Dirección: " + FtpService.direccion + "\nUsuario: castv\nClave: " + FtpService.clave +
            "\n\nLos archivos que envíes a «Recibidos» llegan a:\n" + FtpService.recibidos
        else FtpService.fallo.ifEmpty { "Al encenderlo verás aquí la dirección, el usuario y la clave." }
        boton.text = if (on) "Apagar" else "Encender"
        totalBox.isEnabled = !on
        if (on) totalBox.isChecked = FtpService.control
        permiso.visibility = if (Build.VERSION.SDK_INT >= 30 && !FtpService.todosLosArchivos() && !on) View.VISIBLE else View.GONE
        actividad.text = FtpService.actividad.joinToString("\n")
    }

    private fun pedirTodos() {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            catch (e2: Exception) { aviso("Ábrelo en Ajustes de Android › Acceso a todos los archivos") }
        }
    }
}
