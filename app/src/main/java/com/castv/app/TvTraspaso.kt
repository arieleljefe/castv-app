package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.Toast

/**
 * [TRASPASO-TV-1] Pasar lo que se ve o se oye de una TV a otra sin perder el punto ni la cola de enlaces (una sola TV a la vez).
 * Orden seguro: se guarda la TV vieja completa y el punto, se elige la nueva, se le manda lo mismo con el minuto de arranque
 * y SOLO si la nueva acepta se pausa la vieja (directo a su IP, sin `select`). Si la nueva rechaza, la vieja vuelve a ser la
 * elegida tal como estaba y no se pausa. Todo el envío pasa por `TvController` (R15), así que sirve entre DLNA, Roku, Cast y navegador.
 * La cola de enlaces (`linkQueue`) no se toca: `playLink` con `traspaso = true` no la vacía.
 */
object TvTraspaso {

    /** Lo que suena ahora en la TV, leído en el hilo principal: un archivo del teléfono ([item]) o un enlace/canal ([url]). */
    class Que(val item: MediaItem?, val url: String?, val titulo: String, val envivo: Boolean)

    /** Lo que `TvElegir` necesita de la pantalla principal, sin acoplarlo a ella. [enviar] se llama en el hilo principal. */
    class Plan(
        val que: () -> Que?,
        val enviar: (Que, Int, Int, (Boolean) -> Unit) -> Unit,   // (qué, segundo para saltar, segundo de arranque del Roku, resultado)
        val posVista: () -> Int                                   // último punto que el teléfono vio en la TV (por si la TV no contesta)
    )

    /** Punto útil para retomar: 0 si es en vivo, si no se leyó o si estaba a menos de 5 s del final. */
    internal fun posicionUtil(pos: Int, dur: Int, envivo: Boolean): Int {
        if (envivo || pos <= 0) return 0
        if (dur > 0 && pos >= dur - 5) return 0
        return pos
    }

    private fun nombre(tv: TvController.Tv): String = DevUi.nombre(tv.name, tv.ip)

    private fun avisar(act: Activity, texto: String) {
        act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) CastvToast.makeText(act, texto, Toast.LENGTH_LONG).show() }
    }

    /** Pasa [que] a la TV [nueva]. [alTerminar] corre en el hilo principal cuando la nueva aceptó (igual que el «alElegir» de siempre). */
    fun pasar(act: Activity, nueva: TvController.Tv, que: Que, plan: Plan, alTerminar: () -> Unit) {
        val vieja = TvController.guardar() ?: return
        val prefs = act.getSharedPreferences("castv", Context.MODE_PRIVATE)
        CastvToast.makeText(act, "🔌 " + nueva.name, Toast.LENGTH_SHORT).show()
        Thread {
            // 1) el punto, leído de la TV vieja ANTES de cambiar nada
            var pos = -1
            var dur = 0
            try { TvController.getPositionInfo()?.let { pos = it.first; dur = it.second } } catch (e: Exception) { DebugLog.err("TRASPASO-TV punto", e) }
            if (pos < 0) pos = plan.posVista()
            pos = posicionUtil(pos, dur, que.envivo)
            // 2) elegir la nueva (la vieja ya está guardada completa)
            prefs.edit().putString("tvIp", nueva.ip).apply()
            try {
                TvController.select(nueva)
            } catch (e: Exception) {
                DebugLog.err("TRASPASO-TV elegir", e)
                volver(act, prefs, vieja, nueva, "No se pudo conectar con esa TV.")
                return@Thread
            }
            // 3) Roku de destino: ECP no salta a un punto; el minuto viaja en el lanzamiento y solo lo aplica el receptor CASTV 1.1
            var inicioRoku = 0
            var aviso = ""
            var salto = pos
            if (TvController.esRoku && pos > 0) {
                val instalado = try { RokuReceptor.estado(nueva.ip) == RokuReceptor.Estado.INSTALADO } catch (e: Exception) { false }
                if (instalado) inicioRoku = pos else aviso = "Este Roku no tiene el receptor CASTV: empieza desde el principio."
                salto = 0
            }
            DebugLog.add("TRASPASO-TV: de ${vieja.tv.ip} a ${nueva.ip}, punto ${pos}s" + (if (que.envivo) " (en vivo)" else "") + (if (inicioRoku > 0) ", por el receptor del Roku" else ""))
            val sobreMinuto = pos
            val inicio = inicioRoku
            val saltoFinal = salto
            val avisoFinal = aviso
            // 4) mandar lo mismo a la nueva (hilo principal; el resultado vuelve por la devolución de llamada)
            act.runOnUiThread {
                try {
                    plan.enviar(que, saltoFinal, inicio) { ok ->
                        Thread { terminar(act, prefs, vieja, nueva, ok, que, sobreMinuto, inicio, avisoFinal, alTerminar) }.start()
                    }
                } catch (e: Exception) {
                    DebugLog.err("TRASPASO-TV enviar", e)
                    Thread { volver(act, prefs, vieja, nueva, "No se pudo enviar.") }.start()
                }
            }
        }.start()
    }

    private fun terminar(act: Activity, prefs: android.content.SharedPreferences, vieja: TvController.Guardada, nueva: TvController.Tv,
                         ok: Boolean, que: Que, pos: Int, inicioRoku: Int, aviso: String, alTerminar: () -> Unit) {
        if (!ok) {
            volver(act, prefs, vieja, nueva, "No la aceptó.")
            return
        }
        // la nueva aceptó: ahora sí, la vieja se pausa (directo a su IP, sin tocar la elegida)
        val pausada = try { TvController.pausarEn(vieja) } catch (e: Exception) { DebugLog.err("TRASPASO-TV pausar", e); false }
        val sesionCerrada = vieja.web || vieja.esCast
        var msg = "✅ Pasado a " + nombre(nueva) + when {
            que.envivo -> " (en vivo)"
            pos > 0 && aviso.isEmpty() -> " desde " + CastvText.fmtTime(pos)
            else -> " desde el principio"
        }
        if (aviso.isNotEmpty()) msg += "\n" + aviso
        if (!pausada) msg += if (sesionCerrada) "\nLa TV anterior se detuvo al cambiar." else "\nNo pude pausar la TV anterior: pausa con su mando."
        DebugLog.add("TRASPASO-TV: la nueva aceptó; vieja " + (if (pausada) "pausada" else "no pausada"))
        avisar(act, msg)
        act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) alTerminar() }
        if (inicioRoku > 0) vigilarRoku(act, nueva.ip, inicioRoku)
    }

    /** La nueva rechazó (o falló): la vieja vuelve a ser la elegida, sin pausarla, y se dice. */
    private fun volver(act: Activity, prefs: android.content.SharedPreferences, vieja: TvController.Guardada, nueva: TvController.Tv, motivo: String) {
        TvController.restaurar(vieja)
        prefs.edit().putString("tvIp", vieja.tv.ip).apply()
        var msg = "❌ " + nombre(nueva) + ": " + motivo + " " + nombre(vieja.tv) + " sigue como estaba."
        if (vieja.web || vieja.esCast) msg += "\nSu sesión se cerró al cambiar de TV: vuelve a enviarle lo que veías."
        DebugLog.add("TRASPASO-TV: no se pudo pasar; la TV vieja queda como estaba")
        avisar(act, msg)
    }

    /** Un receptor del Roku anterior al 1.1 no lee el minuto y empieza desde cero: se comprueba a los 7 s y se dice. */
    private fun vigilarRoku(act: Activity, ip: String, inicio: Int) {
        Thread {
            try { Thread.sleep(7000) } catch (e: InterruptedException) { return@Thread }
            val p = try { RokuEcp.reproductor(ip) } catch (e: Exception) { null } ?: return@Thread
            val suena = p.estado == "play" || p.estado == "buffer"
            if (suena && p.posMs / 1000 + 20 < inicio) {
                DebugLog.add("TRASPASO-TV: el Roku empezó desde cero (receptor sin soporte de minuto)")
                avisar(act, "Este Roku empezó desde cero: su receptor CASTV es viejo. Reinstálalo en Desarrollo › Red y TVs, ficha del Roku › «Instalar receptor CASTV».")
            }
        }.start()
    }
}

// ------------------------------------------------- lo que sabe la pantalla principal

/** [TRASPASO-TV-1] Lo que `TvElegir` usa para ofrecer el traspaso. */
internal fun MainActivity.traspasoPlan(): TvTraspaso.Plan = TvTraspaso.Plan(
    que = { traspasoQue() },
    enviar = { q, salto, inicio, alAceptar -> traspasoEnviar(q, salto, inicio, alAceptar) },
    posVista = { lastPos }
)

/** [TRASPASO-TV-1] Qué suena en la TV ahora (hilo principal): un archivo del teléfono, o un enlace o canal. Null si no hay nada que pasar (fotos, pantalla duplicada, cámaras y fiesta solo permiten «Solo cambiar de TV»). */
internal fun MainActivity.traspasoQue(): TvTraspaso.Que? {
    if (outPhone || TvController.tvIp == null || PartyScreen.active) return null
    val item = playingItem
    if (item != null) return TvTraspaso.Que(item, null, prettyTitle(item), false)
    val url = linkUrlNow
    if (linkOnTv && url != null) return TvTraspaso.Que(null, url, linkTitleNow ?: "Enlace", linkIsLive)
    return null
}

/** [TRASPASO-TV-1] Manda [que] a la TV que ya es la elegida, por los mismos caminos de siempre (`startPlayback` y `playLink`), sin vaciar `linkQueue`. */
internal fun MainActivity.traspasoEnviar(que: TvTraspaso.Que, salto: Int, inicioRoku: Int, alAceptar: (Boolean) -> Unit) {
    traspasoSalto = salto > 0
    TvController.inicioSeg = inicioRoku
    val resultado: (Boolean) -> Unit = { ok ->
        if (!ok) { pendingResume = 0; traspasoSalto = false; TvController.inicioSeg = 0 }
        alAceptar(ok)
    }
    val item = que.item
    if (item != null) startPlayback(item, salto, false, 0, true, resultado)   // forzar: lo que ya sonaba no se salta por su formato
    else playLink(que.url ?: "", true, que.titulo, true, salto, true, resultado)
}
