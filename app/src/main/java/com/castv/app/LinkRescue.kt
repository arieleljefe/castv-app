package com.castv.app

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlin.concurrent.thread

/**
 * [COMPAT-1] Cadena de rescate de un enlace que la TV no reproduce: (1) por el teléfono (/relay, con cabeceras),
 * (2) directo, solo si es http, (3) convertir a H.264 + AAC (`TvConvert`), preguntando antes. Cada intento va al /log
 * sin el enlace (R9). Solo avisa si lo anterior falla. Un canal en vivo no se puede convertir.
 */
object LinkRescue {
    @Volatile private var turn = 0

    /**
     * Vigila el envío recién hecho. [alive] dice si el enlace sigue siendo el que toca (no se detuvo ni se cambió);
     * [onSent] se llama en el hilo principal cuando un rescate deja el video puesto en la TV.
     */
    fun watch(act: Activity, url: String, title: String, live: Boolean, sentOk: Boolean, phoneIp: String,
              alive: () -> Boolean, onSent: (String) -> Unit) {
        val mine = ++turn
        fun valid() = mine == turn && !act.isDestroyed
        thread {
            try {
                if (!sentOk && !TvController.isReachable()) return@thread   // TV apagada: ya lo dice el aviso de siempre
                if (sentOk && !failed { valid() && alive() }) return@thread
                if (!valid()) return@thread
                DebugLog.add("RESCATE: paso 1 (por el teléfono) " + if (sentOk) "aceptado pero sin reproducir" else "rechazado")
                if (!live && url.startsWith("http://")) {
                    DebugLog.add("RESCATE: paso 2, directo")
                    val ok = TvController.setUriAndPlay(url, title, "video/mp4", false)
                    if (ok && !failed { valid() }) {
                        act.runOnUiThread { if (valid()) onSent(url) }
                        return@thread
                    }
                    DebugLog.add("RESCATE: paso 2 falló")
                }
                act.runOnUiThread {
                    if (!valid() || act.isFinishing || !act.hasWindowFocus()) {
                        DebugLog.add("RESCATE: falló y la pantalla ya no está a la vista")
                    } else if (live) {
                        DebugLog.add("RESCATE: canal en vivo, no se puede convertir")
                        Toast.makeText(act, "La TV no reproduce este canal en vivo y no se puede convertir", Toast.LENGTH_LONG).show()
                    } else offerConvert(act, url, title, phoneIp, onSent)
                }
            } catch (e: Exception) { DebugLog.err("RESCATE", e) }
        }
    }

    /** true = la TV se quedó parada; false = reproduce, o no se sabe (ante la duda no se molesta). Bloquea hasta 25 s. */
    private fun failed(valid: () -> Boolean): Boolean {
        var stopped = 0
        for (i in 1..25) {
            try { Thread.sleep(1000) } catch (e: InterruptedException) { return false }
            if (!valid()) return false
            val st = TvController.getTransportState()
            if (st == "PLAYING" || st.startsWith("PAUSED")) return false
            stopped = if (st == "STOPPED" || st.startsWith("NO_MEDIA")) stopped + 1 else 0
            if (i >= 12 && stopped >= 4) return true
        }
        return stopped >= 4
    }

    private fun offerConvert(act: Activity, url: String, title: String, phoneIp: String, onSent: (String) -> Unit) {
        val b = act.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = if (b == null) 100 else
            b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val charging = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 1) != 0
        val hot = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) >= 420
        var msg = "La TV no lo reproduce tal como está. CASTV puede convertirlo en el teléfono: " +
            "tarda varios minutos, gasta batería y descarga el video entero."
        if (!charging && level <= 20) msg += "\n\n⚠️ Queda $level % de batería: conecta el cargador."
        if (hot) msg += "\n\n⚠️ El teléfono está caliente: conviene dejarlo enfriar."
        AlertDialog.Builder(act)
            .setTitle("La TV no puede con este video")
            .setMessage(msg)
            .setPositiveButton("Convertir…") { _, _ ->
                DebugLog.add("RESCATE: paso 3, convertir")
                val src = Uri.parse(TvSend.relayUrl(phoneIp, url, false))
                TvConvert.showLink(act, src, title) { n ->
                    thread {
                        val copy = TvSend.convUrl(phoneIp, n)
                        val ok = TvController.setUriAndPlay(copy, title, "video/mp4", false)
                        DebugLog.add("RESCATE: copia convertida " + if (ok) "enviada" else "rechazada")
                        act.runOnUiThread {
                            if (ok) onSent(copy)
                            else Toast.makeText(act, "La TV tampoco aceptó la copia convertida", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
