package com.castv.app

import android.content.Context
import android.widget.Toast

/** [INTERFAZ-1o] Misma forma que `Toast.makeText(...).show()`: usa el aviso propio de la pantalla a la vista; si no hay, el de Android. */
object CastvToast {
    internal var pantalla: java.lang.ref.WeakReference<CastvActivity>? = null

    class Aviso(private val ctx: Context, private val msg: CharSequence, private val largo: Int) {
        fun show() {
            val a = pantalla?.get()
            if (a != null) a.castvAviso(msg.toString()) else Toast.makeText(ctx.applicationContext, msg, largo).show()
        }
    }

    fun makeText(ctx: Context, msg: CharSequence, largo: Int) = Aviso(ctx, msg, largo)
    fun makeText(ctx: Context, id: Int, largo: Int) = Aviso(ctx, ctx.getText(id), largo)
}
