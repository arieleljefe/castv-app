package com.castv.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog

/** [ERRORES-1] Cuando un envío a la TV no se confirma: dice qué hacer y ofrece la salida. */
object ErrorEnvio {
    private var abierto: AlertDialog? = null

    fun mostrar(act: MainActivity, tvContesta: Boolean, reintentar: () -> Unit) = mostrarEnlace(act, tvContesta, reintentar)

    /** [ERRORES-2] Igual, para enlaces enviados desde cualquier pantalla. «Revisar o elegir TV» solo sale desde la pantalla principal. */
    fun mostrarEnlace(act: Activity, tvContesta: Boolean, reintentar: () -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        try { abierto?.dismiss() } catch (e: Exception) { }   // no se apilan recuadros
        val consejo =
            if (tvContesta) "La TV contesta, pero no confirmó el archivo. Puede ser el formato o que tarde en responder."
            else "La TV no contesta. Revisa que esté encendida y en el mismo Wi-Fi que el teléfono."
        val b = AlertDialog.Builder(act)
            .setTitle("No pude confirmar el envío")
            .setMessage("$consejo\n\nSi ya se ve en la TV, toca Cerrar.")
            .setPositiveButton("Reintentar") { _, _ -> reintentar() }
            .setNegativeButton("Cerrar", null)
        if (act is MainActivity) b.setNeutralButton("Revisar o elegir TV") { _, _ -> TvDoctor.open(act) { reintentar() } }
        abierto = b.show()
    }
}
