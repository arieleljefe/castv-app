package com.castv.app

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * [ENCENDER-TV-1] Enciende la TV elegida cuando se le manda algo y está apagada. Límite real: Android no manda HDMI-CEC ni infrarrojo,
 * así que solo hay dos caminos por red: el Roku por ECP (tecla «Encender») y Wake-on-LAN con la MAC de la TV ([WakeOnLan.send], el
 * mismo de Mis equipos). Chromecast y Google TV despiertan la TV solos por HDMI-CEC al recibir el envío; Fire TV, navegador y AirPlay
 * no tienen encendido desde aquí y se dice claro.
 *
 * Solo actúa si la TV no contesta o si el Roku dice estar en espera; si contesta, el envío queda idéntico a hoy y sin retraso.
 * Todo envío pasa por [TvController.setUriAndPlay], que llama a [antesDeEnviar] (R15). La espera dura hasta [ESPERA_MS] y se puede
 * cancelar con el botón de la notificación o con Detener. Las MAC y el interruptor de cada TV viven en `castv_tvwake`, fuera del respaldo.
 */
object TvEncender {

    private const val PREF = "castv_tvwake"
    private const val CHANNEL = "castv_tvwake"
    private const val NOTIF_ID = 4208

    /** Acción del botón «Cancelar» del aviso; la recibe [LinkJobReceiver] (ya declarado en el manifest). */
    const val ACT_CANCEL = "com.castv.app.TVWAKE_CANCEL"

    /** Lo máximo que se espera a que la TV encienda. */
    const val ESPERA_MS = 40_000L

    /** Margen tras responder la red: la TV acaba de arrancar y su receptor puede tardar un poco más. */
    private const val AJUSTE_MS = 2_500L

    /** Cada cuánto se repite el paquete mágico mientras se espera. */
    private const val REPETIR_MS = 8_000L

    /** Si la TV contestó hace menos de esto, no se vuelve a preguntar (una presentación de fotos manda decenas de envíos). */
    private const val FRESCA_MS = 60_000L

    enum class Camino { ROKU, WOL, CEC, NINGUNO }

    @Volatile private var cancelado = false
    @Volatile private var despertoIp = ""
    @Volatile private var despertoMs = 0L

    /** Lo pone el botón «Cancelar» del aviso o Detener: corta la espera en curso. */
    fun cancelar() { cancelado = true }

    // ------------------------------------------------------------------ lógica pura (con prueba)

    internal fun caminoDe(via: TvLista.Via): Camino = when (via) {
        TvLista.Via.ROKU -> Camino.ROKU
        TvLista.Via.DLNA, TvLista.Via.LG, TvLista.Via.SAMSUNG -> Camino.WOL
        TvLista.Via.CAST -> Camino.CEC
        else -> Camino.NINGUNO
    }

    /** El Roku está en espera (no mostrando imagen): se le puede mandar «Encender». */
    internal fun rokuDormido(energia: String): Boolean {
        val e = energia.trim().lowercase()
        return e == "ready" || e == "displayoff"
    }

    /** Lee una o varias MAC escritas por la persona (separadas por coma o punto y coma). Vacío = sin MAC; null = alguna no es válida. */
    internal fun leerMacs(texto: String): List<String>? {
        val partes = texto.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        for (p in partes) {
            val m = WakeOnLan.format(p)
            if (m.isEmpty()) return null
            if (!out.contains(m)) out.add(m)
        }
        return out
    }

    /** Línea de estado para la fila de «Elegir TV», la ficha y «Probar esta TV». */
    internal fun estadoDe(camino: Camino, tieneMac: Boolean, activo: Boolean): String = when (camino) {
        Camino.ROKU -> if (!activo) "⏻ Encender al enviar: apagado para esta TV"
            else if (tieneMac) "⏻ Se enciende sola al enviar (Roku por red; con su MAC también del todo apagado)"
            else "⏻ Se enciende sola si el Roku sigue en espera por red; falta su MAC para encenderlo del todo apagado"
        Camino.WOL -> if (!activo) "⏻ Encender al enviar: apagado para esta TV"
            else if (tieneMac) "⏻ Se enciende sola al enviar (Wake-on-LAN)"
            else "⏻ No se enciende sola: falta su MAC (mantén pulsada la TV › Encender al enviar…)"
        Camino.CEC -> "⏻ Chromecast / Google TV: la TV se despierta sola por HDMI-CEC al enviar; CASTV no hace nada"
        Camino.NINGUNO -> "⏻ Sin encendido desde aquí: este camino (navegador, Fire TV o AirPlay) no se puede encender por red; enciende la TV tú"
    }

    // ------------------------------------------------------------------ datos guardados

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun activo(ctx: Context, ip: String): Boolean = prefs(ctx).getBoolean("on_$ip", true)

    fun macs(ctx: Context, ip: String): List<String> =
        (prefs(ctx).getString("mac_$ip", "") ?: "").split(',').filter { it.isNotEmpty() }

    private fun macManual(ctx: Context, ip: String): Boolean = prefs(ctx).getBoolean("man_$ip", false)

    private fun guardarMacs(ctx: Context, ip: String, lista: List<String>, manual: Boolean) {
        prefs(ctx).edit().putString("mac_$ip", lista.joinToString(",")).putBoolean("man_$ip", manual).apply()
    }

    /** Al olvidar una TV se olvida también lo suyo. */
    fun olvidar(ctx: Context, ip: String) {
        prefs(ctx).edit().remove("mac_$ip").remove("man_$ip").remove("on_$ip").apply()
    }

    private fun tvDe(ip: String, port: Int, name: String, path: String) = TvController.Tv(name, ip, port, path)

    /** Texto de estado de esta TV (rápido: solo lee preferencias). */
    fun linea(ctx: Context, tv: TvController.Tv): String {
        val camino = try { caminoDe(TvLista.via(ctx, tv)) } catch (e: Exception) { Camino.NINGUNO }
        return estadoDe(camino, macs(ctx, tv.ip).isNotEmpty(), activo(ctx, tv.ip))
    }

    /** Para «Probar esta TV» (corre fuera del hilo principal). Sin la MAC ni la IP en el texto. */
    fun informe(ctx: Context, tv: TvController.Tv): String {
        val camino = try { caminoDe(TvLista.via(ctx, tv)) } catch (e: Exception) { Camino.NINGUNO }
        val sb = StringBuilder(linea(ctx, tv).removePrefix("⏻ "))
        if (camino == Camino.ROKU) {
            val inf = try { RokuEcp.info(tv.ip) } catch (e: Exception) { null }
            sb.append(" · energía del Roku: ").append(if (inf == null) "no contesta" else inf.energia.ifEmpty { "?" })
        }
        if (camino == Camino.ROKU || camino == Camino.WOL) {
            sb.append(" · MAC guardada: ")
            sb.append(if (macs(ctx, tv.ip).isEmpty()) "no" else if (macManual(ctx, tv.ip)) "sí (escrita por ti)" else "sí (leída de la red)")
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ aprender la MAC al elegir la TV

    /** Lee la MAC de la TV recién elegida (ECP en el Roku, tabla ARP en las demás). Android 10+ suele bloquear la tabla ARP: entonces se pide una vez. */
    fun aprender(ctx: Context, tv: TvController.Tv) {
        val camino = caminoDe(TvLista.via(ctx, tv))
        if (camino != Camino.ROKU && camino != Camino.WOL) return
        if (macManual(ctx, tv.ip)) return
        val nuevas = LinkedHashSet<String>()
        if (camino == Camino.ROKU) nuevas.addAll(RokuEcp.macs(tv.ip))
        val arp = WakeOnLan.fromArp(tv.ip)
        if (arp.isNotEmpty()) nuevas.add(arp)
        if (nuevas.isEmpty()) { DebugLog.add("ENCENDER-TV-1: no se pudo leer la MAC de la TV elegida (se puede escribir a mano)"); return }
        if (nuevas.toList() != macs(ctx, tv.ip)) guardarMacs(ctx, tv.ip, nuevas.toList(), false)
        DebugLog.add("ENCENDER-TV-1: MAC de la TV elegida guardada (" + nuevas.size + ")")
    }

    // ------------------------------------------------------------------ al enviar

    /**
     * Llamar justo antes de mandar algo a la TV elegida (fuera del hilo principal). Devuelve true para seguir con el envío normal
     * y false si se esperó a que encendiera y no encendió (o se canceló): el envío falla con el mensaje de siempre.
     */
    fun antesDeEnviar(): Boolean {
        val ctx = MediaServer.appContext() ?: return true
        val ip = TvController.tvIp ?: return true
        val tv = tvDe(ip, TvController.tvPort, TvController.tvName, TvController.controlPath)
        return try {
            val camino = caminoDe(TvLista.via(ctx, tv))
            if (camino != Camino.ROKU && camino != Camino.WOL) return true
            if (!activo(ctx, ip)) return true
            if (despertoIp == ip && SystemClock.elapsedRealtime() - despertoMs < FRESCA_MS) return true
            encender(ctx, tv, camino)
        } catch (e: Exception) {
            DebugLog.err("ENCENDER-TV-1", e)
            true
        }
    }

    private fun encender(ctx: Context, tv: TvController.Tv, camino: Camino): Boolean {
        cancelado = false
        var rokuTecla = false
        if (camino == Camino.ROKU) {
            val inf = RokuEcp.info(tv.ip)
            if (inf != null) {
                if (!rokuDormido(inf.energia)) { marcarDespierta(tv.ip); return true }
                rokuTecla = true
            }
        } else if (TvLista.contesta(ctx, tv)) {
            marcarDespierta(tv.ip)
            return true
        }
        val destinos = macs(ctx, tv.ip).mapNotNull { WakeOnLan.parse(it) }
        if (!rokuTecla && destinos.isEmpty()) {
            DebugLog.add("ENCENDER-TV-1: la TV no contesta y no hay camino para encenderla (falta su MAC)")
            aviso(ctx, "La TV no contesta y CASTV no tiene su MAC para encenderla. Enciéndela tú o guarda la MAC: Elegir TV › mantener pulsada › Encender al enviar…")
            return true
        }
        DebugLog.add("ENCENDER-TV-1: encendiendo la TV (" + (if (rokuTecla) "Roku, tecla Encender" else "Wake-on-LAN") + ")")
        avisoInicio(ctx)
        try {
            val t0 = SystemClock.elapsedRealtime()
            var teclaOk = false
            if (rokuTecla) {
                val r = RokuEcp.tecla(tv.ip, "PowerOn")
                teclaOk = r.code in 200..299
                DebugLog.add("ENCENDER-TV-1: Roku PowerOn -> código " + r.code)
                if (!teclaOk && destinos.isEmpty()) {
                    aviso(ctx, "No se pudo encender el Roku: " + RokuEcp.motivo(r) + ".")
                    return true
                }
            }
            var ultimoPaquete = 0L
            while (SystemClock.elapsedRealtime() - t0 < ESPERA_MS) {
                if (cancelado) return cancelada(ctx)
                val ahora = SystemClock.elapsedRealtime()
                val usarWol = destinos.isNotEmpty() && (!teclaOk || ahora - t0 >= 10_000L)   // con la tecla del Roku, el paquete solo si en 10 s no despertó
                if (usarWol && (ultimoPaquete == 0L || ahora - ultimoPaquete >= REPETIR_MS)) {
                    ultimoPaquete = ahora
                    for (m in destinos) try { WakeOnLan.send(tv.ip, m) } catch (e: Exception) { DebugLog.err("ENCENDER-TV-1 WOL", e) }
                }
                if (!esperar(1000)) return cancelada(ctx)
                if (despierta(ctx, tv, camino)) {
                    DebugLog.add("ENCENDER-TV-1: la TV contestó a los " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s")
                    if (!esperar(AJUSTE_MS)) return cancelada(ctx)
                    marcarDespierta(tv.ip)
                    aviso(ctx, "La TV ya está encendida.")
                    return true
                }
            }
            DebugLog.add("ENCENDER-TV-1: la TV no encendió en " + ESPERA_MS / 1000 + " s")
            aviso(ctx, "La TV no encendió en " + ESPERA_MS / 1000 + " s. Si tiene «Network standby» o «Encender por Wi-Fi», actívalo en sus ajustes; algunas TV solo despiertan por cable. Enciéndela tú y vuelve a enviar.")
            return false
        } finally {
            quitarAviso(ctx)
        }
    }

    private fun despierta(ctx: Context, tv: TvController.Tv, camino: Camino): Boolean {
        if (camino == Camino.ROKU) {
            val inf = RokuEcp.info(tv.ip) ?: return false
            return !rokuDormido(inf.energia)
        }
        return TvLista.contesta(ctx, tv)
    }

    private fun marcarDespierta(ip: String) { despertoIp = ip; despertoMs = SystemClock.elapsedRealtime() }

    private fun cancelada(ctx: Context): Boolean {
        DebugLog.add("ENCENDER-TV-1: encendido cancelado")
        aviso(ctx, "Encendido de la TV cancelado.")
        return false
    }

    /** Espera [ms] en pasos cortos; false si se canceló. */
    private fun esperar(ms: Long): Boolean {
        var t = 0L
        while (t < ms) {
            if (cancelado) return false
            try { Thread.sleep(250) } catch (e: InterruptedException) { return false }
            t += 250
        }
        return !cancelado
    }

    // ------------------------------------------------------------------ avisos

    private fun aviso(ctx: Context, msg: String) {
        Handler(Looper.getMainLooper()).post {
            try { CastvToast.makeText(ctx, msg, Toast.LENGTH_LONG).show() } catch (e: Exception) { }
        }
    }

    private fun avisoInicio(ctx: Context) {
        val conNotif = LinkJobNotifier.enabled(ctx)
        aviso(ctx, "⏻ Encendiendo la TV… (hasta " + ESPERA_MS / 1000 + " s)" + (if (conNotif) "" else " Para cancelar, toca Detener."))
        if (!conNotif) return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL) == null) {
                    nm.createNotificationChannel(NotificationChannel(CHANNEL, "Encender la TV", NotificationManager.IMPORTANCE_LOW))
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val cancelPi = PendingIntent.getBroadcast(ctx, NOTIF_ID, Intent(ctx, LinkJobReceiver::class.java).setAction(ACT_CANCEL), flags)
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_power_off)
                .setContentTitle("Encendiendo la TV…")
                .setContentText("CASTV espera a que encienda para enviarle lo que elegiste")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(ESPERA_MS + 10_000L)   // red de seguridad: si algo muere, el aviso no queda para siempre
                .setProgress(0, 0, true)
                .addAction(0, "Cancelar", cancelPi)
                .build()
            NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n)
        } catch (e: Exception) { }
    }

    private fun quitarAviso(ctx: Context) {
        try { NotificationManagerCompat.from(ctx).cancel(NOTIF_ID) } catch (e: Exception) { }
    }

    // ------------------------------------------------------------------ pantalla «Encender al enviar…»

    /** Mantener pulsada una TV de «Elegir TV» › «Encender al enviar…»: interruptor por TV y su MAC (por si Android no deja leerla). */
    fun dialogo(act: Activity, tv: TvController.Tv) {
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val camino = try { caminoDe(TvLista.via(act, tv)) } catch (e: Exception) { Camino.NINGUNO }
        val puede = camino == Camino.ROKU || camino == Camino.WOL
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(8), dp(20), 0)
        val info = TextView(act)
        info.text = linea(act, tv).removePrefix("⏻ ") + "\n\n" + limites(camino)
        col.addView(info)
        var cb: CheckBox? = null
        var et: EditText? = null
        if (puede) {
            cb = CheckBox(act)
            cb.text = "Encender la TV sola al enviar"
            cb.isChecked = activo(act, tv.ip)
            col.addView(cb)
            et = EditText(act)
            et.hint = "MAC de la TV (AA:BB:CC:DD:EE:FF)"
            et.setSingleLine(true)
            et.setText(macs(act, tv.ip).joinToString(", "))
            col.addView(et)
        }
        val b = HojaAlerta(act)
            .setTitle("Encender al enviar: " + DevUi.nombre(tv.name, tv.ip))
            .setView(col)
        if (!puede) {
            b.setPositiveButton("Entendido", null).show()
            return
        }
        b.setPositiveButton("Guardar", null)
            .setNeutralButton("Leer la MAC de la red", null)
            .setNegativeButton("Cancelar", null)
        val dialog = b.create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val lista = leerMacs(et!!.text.toString())
            if (lista == null) {
                CastvToast.makeText(act, "Esa MAC no es válida: son 12 dígitos, por ejemplo AA:BB:CC:DD:EE:FF", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs(act).edit().putBoolean("on_" + tv.ip, cb!!.isChecked).apply()
            if (lista.isEmpty()) prefs(act).edit().remove("mac_" + tv.ip).remove("man_" + tv.ip).apply()
            else guardarMacs(act, tv.ip, lista, true)
            CastvToast.makeText(act, "Guardado", Toast.LENGTH_SHORT).show()
            dialog.dismiss()
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            CastvToast.makeText(act, "Leyendo…", Toast.LENGTH_SHORT).show()
            Thread {
                val antes = macs(act, tv.ip)
                try { prefs(act).edit().remove("man_" + tv.ip).apply(); aprender(act, tv) } catch (e: Exception) { DebugLog.err("ENCENDER-TV-1 leer", e) }
                val ahora = macs(act, tv.ip)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    if (ahora.isEmpty()) {
                        CastvToast.makeText(act, "Android no dejó leerla. Escríbela: en la TV, Ajustes › Red › Estado (o en el router).", Toast.LENGTH_LONG).show()
                    } else {
                        et!!.setText(ahora.joinToString(", "))
                        if (ahora == antes) CastvToast.makeText(act, "Esa MAC ya estaba guardada", Toast.LENGTH_SHORT).show()
                    }
                }
            }.apply { isDaemon = true }.start()
        }
    }

    private fun limites(camino: Camino): String {
        val base = "Android no manda HDMI-CEC ni infrarrojo: CASTV solo puede encender por red. "
        return when (camino) {
            Camino.ROKU -> base + "Roku: la tecla «Encender» existe en Roku TV; si el Roku está del todo apagado y sin red, solo queda Wake-on-LAN con su MAC. Se espera hasta " + ESPERA_MS / 1000 + " s."
            Camino.WOL -> base + "Wake-on-LAN suele exigir «Network standby» o «Encender por Wi-Fi» en la TV y a veces solo funciona con la TV por cable. Si no enciende, es un límite de la TV. Se espera hasta " + ESPERA_MS / 1000 + " s."
            Camino.CEC -> base + "Al recibir el envío, el Chromecast despierta la TV por HDMI-CEC si ese ajuste está activo en la TV."
            Camino.NINGUNO -> base + "Este camino no tiene encendido: enciende la TV tú y luego envía."
        }
    }
}
