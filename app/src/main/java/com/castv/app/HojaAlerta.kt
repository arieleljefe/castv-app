package com.castv.app

import android.content.Context
import android.view.Gravity
import androidx.appcompat.app.AlertDialog

/** [INTERFAZ-1n] Un AlertDialog que sale desde abajo. Ancho y animación: `ThemeOverlay.Castv.Dialog`. */
class HojaAlerta(context: Context) : AlertDialog.Builder(context) {
    override fun create(): AlertDialog {
        val d = super.create()
        d.window?.setGravity(Gravity.BOTTOM)
        return d
    }
}
