package com.castv.app

import android.content.Context

/**
 * [CAMARAS-4] Guarda el motivo de un cierre inesperado mientras se usan las cámaras (el registro en memoria se pierde al
 * cerrarse la app). Se instala al abrir Cámaras o el directo; el texto pasa por `DebugLog.redact` (sin usuario ni clave)
 * y se muestra en Más › Cámaras la próxima vez, con «Copiar».
 */
object CamCrash {
    private const val PREFS = "castv_cams_crash"

    private class CrashHandler(
        private val app: Context,
        private val prev: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                val txt = DebugLog.redact(("hilo " + t.name + "\n" + sw.toString()).take(3500))
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", txt).commit()
            } catch (x: Throwable) { /* no estorbar al cierre */ }
            prev?.uncaughtException(t, e)
        }
    }

    fun install(ctx: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is CrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(CrashHandler(ctx.applicationContext, prev))
    }

    fun last(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("last", null)

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("last").apply()
    }
}
