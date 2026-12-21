package com.castv.app

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** [MAYORES-1] Modo mayores: cuatro botones enormes y nada más. Sigue puesto al volver a abrir la app. */
object Mayores {
    fun sp(c: Context) = c.getSharedPreferences("castv_mayores", Context.MODE_PRIVATE)
    fun isOn(c: Context): Boolean = sp(c).getBoolean("on", false)
}

/** Pide el teléfono de ayuda y el canal, y activa el modo. */
internal fun MainActivity.setupMayores(open: () -> Unit) {
    val sp = Mayores.sp(this)
    val tel = Hojas.campo(this, "Teléfono para «Ayuda»", sp.getString("tel", "") ?: "")
    tel.inputType = InputType.TYPE_CLASS_PHONE
    val canal = Hojas.campo(this, "Enlace de «Mi canal» (opcional)", sp.getString("canal", "") ?: "")
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    box.addView(Hojas.caja(this, tel))
    box.addView(Hojas.caja(this, canal))
    Hojas.panel(this, "Modo mayores", view = box, foco = tel, botones = listOf(
        Hojas.Boton("Activar") {
            sp.edit().putString("tel", tel.text.toString().trim())
                .putString("canal", canal.text.toString().trim()).putBoolean("on", true).apply()
            open()
        },
        Hojas.Boton("Cancelar") {}))
}

internal fun MainActivity.showMayores(canal: (String) -> Unit, musica: () -> Unit, fotos: () -> Unit) {
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar)
    val bg = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.colorBackground, bg, true)
    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val img = BgImage.windowDrawable(this)
    if (img != null) root.background = LayerDrawable(arrayOf(img,
        ColorDrawable(androidx.core.graphics.ColorUtils.setAlphaComponent(bg.data, 0xB0))))
    else root.setBackgroundColor(bg.data)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
        val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
        v.setPadding(dp(12) + b.left, dp(8) + b.top, dp(12) + b.right, dp(12) + b.bottom)
        ins
    }
    fun boton(t: String, size: Float) = TextView(this).apply {
        text = t
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(col(R.color.vlc_text))
        background = Tarjeta.pulsable(this@showMayores)
        isClickable = true
        isFocusable = true
    }
    fun grande(t: String, onClick: () -> Unit) {
        val b = boton(t, 34f)
        b.setOnClickListener { onClick() }
        root.addView(b, LinearLayout.LayoutParams(match, 0, 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
    }
    val sp = Mayores.sp(this)
    grande("📺  Mi canal") { canal(sp.getString("canal", "") ?: "") }
    grande("🎵  Mi música") { musica() }
    grande("🖼  Fotos de la familia") { fotos() }
    grande("📞  Ayuda") {
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(sp.getString("tel", "") ?: "")))) }
        catch (e: Exception) { DebugLog.err("MAYORES llamar", e) }
    }
    val salir = boton("Salir (mantener pulsado)", 16f)
    salir.setOnLongClickListener {
        val fin = { sp.edit().putBoolean("on", false).apply(); dlg.dismiss() }
        if (ParentalPin.isSet(this)) ParentalPin.ask(this, "Salir del modo mayores") { fin() } else fin()
        true
    }
    root.addView(salir, LinearLayout.LayoutParams(match, dp(56)).apply { setMargins(dp(5), dp(5), dp(5), 0) })
    dlg.setContentView(root)
    dlg.setCancelable(false)
    dlg.show()
    dlg.window?.setLayout(match, match)
}
