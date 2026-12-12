package com.castv.app

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AlertDialog

/** [SEMAFORO-1] El aviso en pantalla. «No avisar en esta TV» recuerda ese motivo solo para la TV elegida (por su IP). */
internal object SemaforoAviso {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv_semaforo", Context.MODE_PRIVATE)

    /** Revisa [url] (fuera del hilo principal). Null = enviar sin preguntar. */
    fun revisar(ctx: Context, url: String): Semaforo.Aviso? {
        val a = Semaforo.revisar(url) { c, u -> NavHeaders.apply(c, u) } ?: return null
        DebugLog.add("SEMAFORO: " + a.clave)
        return if (prefs(ctx).getBoolean("${TvController.tvIp}|${a.clave}", false)) null else a
    }

    /** Llamar en el hilo principal. [enviar] corre si la persona decide mandarlo igual. */
    fun mostrar(act: Activity, a: Semaforo.Aviso, enviar: () -> Unit) {
        AlertDialog.Builder(act)
            .setTitle("🟡 Puede que tu TV no lo reproduzca")
            .setMessage(a.texto)
            .setPositiveButton("Enviar igual") { _, _ -> enviar() }
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("No avisar en esta TV") { _, _ ->
                prefs(act).edit().putBoolean("${TvController.tvIp}|${a.clave}", true).apply()
                enviar()
            }
            .show()
    }
}
