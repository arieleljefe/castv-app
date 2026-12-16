package com.castv.app

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaExtractor
import android.media.MediaFormat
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
              alive: () -> Boolean, retry: (() -> Unit)? = null, onSent: (String) -> Unit) {   // [ERRORES-2] retry: volver a mandar el mismo enlace
        val mine = ++turn
        fun valid() = mine == turn && !act.isDestroyed
        thread {
            try {
                if (!sentOk && !TvController.isReachable()) {   // TV apagada: además del aviso de siempre, [ERRORES-2] recuadro con Reintentar
                    DebugLog.add("ERRORES-2: la TV no contesta; se muestra el recuadro de error")
                    if (retry != null) act.runOnUiThread {
                        if (valid() && !act.isFinishing && act.hasWindowFocus()) ErrorEnvio.mostrarEnlace(act, false, retry)
                    }
                    return@thread
                }
                if (TvController.esRoku) {   // [ROKU-ERROR-FALSO-1b] el Roku ya esperó y confirmó dentro del envío; su estado ECP no sirve para dar un corte por «detenido» y reenviar
                    if (sentOk) {
                        DebugLog.add("ROKU-ERROR-FALSO-1b: Roku aceptó el envío; no se vigila ni se reenvía")
                        return@thread
                    }
                    val ip = TvController.tvIp
                    val p = if (ip != null) RokuEcp.reproductor(ip) else null
                    val act1 = if (ip != null) RokuEcp.appActiva(ip) else null
                    val suena = p != null && (p.estado == "play" || p.estado == "buffer" || p.estado == "startup" || p.estado == "pause")
                    if (suena || act1 == "dev" || act1 == RokuEcp.APP_PLAY_ON_ROKU) {
                        DebugLog.add("ROKU-ERROR-FALSO-1b: el envío figuraba como fallido pero el Roku está reproduciendo (estado ${p?.estado ?: "?"}); no se reintenta ni se muestra el rescate")
                        act.runOnUiThread { if (valid()) onSent(url) }
                    } else DebugLog.add("ROKU-ERROR-FALSO-1b: fallo real en el Roku; el rescate no reenvía por el mismo camino")
                    return@thread
                }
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
                    } else if (isMatroska(url)) offerRemux(act, url, title, phoneIp, mine, onSent)
                    else offerConvert(act, url, title, phoneIp, onSent)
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

    private fun isMatroska(url: String): Boolean {
        val p = url.substringBefore('?').substringBefore('#').lowercase()
        return p.endsWith(".mkv") || p.endsWith(".webm")
    }

    /** true si dentro hay H.264 de 1080p o menos. Lee por la red: fuera del hilo principal. */
    private fun hasH264(src: String): Boolean {
        val x = MediaExtractor()
        return try {
            x.setDataSource(src, HashMap<String, String>())
            (0 until x.trackCount).map { x.getTrackFormat(it) }.any {
                if (it.getString(MediaFormat.KEY_MIME) != "video/avc") false
                else {
                    val w = if (it.containsKey(MediaFormat.KEY_WIDTH)) it.getInteger(MediaFormat.KEY_WIDTH) else 0
                    val h = if (it.containsKey(MediaFormat.KEY_HEIGHT)) it.getInteger(MediaFormat.KEY_HEIGHT) else 0
                    maxOf(w, h) <= 1920 && minOf(w, h) <= 1088
                }
            }
        } catch (e: Exception) {
            DebugLog.err("RESCATE leer contenedor", e)
            false
        } finally {
            x.release()
        }
    }

    /** [MKV-1] MKV o WebM: si dentro hay H.264 basta cambiar el contenedor; si no, la conversión completa. */
    private fun offerRemux(act: Activity, url: String, title: String, phoneIp: String, mine: Int, onSent: (String) -> Unit) {
        val src = TvSend.relayUrl(phoneIp, url, false)
        thread {
            val h264 = hasH264(src)
            act.runOnUiThread {
                if (mine != turn || act.isFinishing || act.isDestroyed) return@runOnUiThread
                if (!h264) {
                    DebugLog.add("RESCATE: MKV/WebM sin H.264 utilizable, hace falta convertir")
                    offerConvert(act, url, title, phoneIp, onSent)
                    return@runOnUiThread
                }
                AlertDialog.Builder(act)
                    .setTitle("La TV no puede con este video")
                    .setMessage("Dentro trae H.264: CASTV puede pasarlo a MP4 sin recodificar la imagen. " +
                        "Es más rápido, pero descarga el video entero.")
                    .setPositiveButton("Preparar") { _, _ ->
                        DebugLog.add("RESCATE: paso 3, cambiar contenedor")
                        TvConvert.remux(act, Uri.parse(src), title) { n ->
                            thread {
                                val copy = TvSend.convUrl(phoneIp, n)
                                val ok = TvController.setUriAndPlay(copy, title, "video/mp4", false)
                                val stopped = ok && failed { mine == turn && !act.isDestroyed }
                                DebugLog.add("RESCATE: copia MP4 " + if (!ok) "rechazada" else if (stopped) "enviada pero sin reproducir" else "enviada")
                                act.runOnUiThread {
                                    if (mine != turn || act.isFinishing || act.isDestroyed) return@runOnUiThread
                                    if (ok && !stopped) onSent(copy)
                                    else offerConvert(act, url, title, phoneIp, onSent)
                                }
                            }
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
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
