package com.castv.app

import android.content.Context
import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.URL

/** JUEGOS-PC-1a: reconoce una PC con Sunshine en la red de la casa. Sin pantalla todavia. */
object JuegosPc {
    const val PUERTO = 47989

    private const val PREF = "castv_juegospc"

    /** Lo máximo que se espera a que la PC encienda y Sunshine conteste. */
    const val ESPERA_MS = 45_000L

    private const val REPETIR_MS = 8_000L

    data class Pc(val nombre: String, val ocupada: Boolean)

    /** Lee la respuesta de /serverinfo. Devuelve null si no es un servidor de juegos. */
    fun leer(xml: String): Pc? {
        val nombre = etiqueta(xml, "hostname") ?: return null
        val estado = etiqueta(xml, "state") ?: return null
        return Pc(nombre, estado.endsWith("_BUSY"))
    }

    private fun etiqueta(xml: String, tag: String): String? =
        Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** MAC guardada de la PC de esta IP (vacío = ninguna). Vive en `castv_juegospc`, fuera del respaldo. */
    fun macGuardada(ctx: Context, ip: String): String = prefs(ctx).getString("mac_$ip", "") ?: ""

    /** Con la PC encendida la tabla ARP la conoce: se guarda su MAC para poder despertarla cuando esté apagada. */
    fun recordarMac(ctx: Context, ip: String) {
        try {
            val m = WakeOnLan.fromArp(ip)
            if (m.isNotEmpty() && m != macGuardada(ctx, ip)) prefs(ctx).edit().putString("mac_$ip", m).apply()
        } catch (e: Exception) { DebugLog.err("JUEGOS-PC-1c mac", e) }
    }

    /**
     * [JUEGOS-PC-1c] Despierta la PC con Wake-on-LAN (el mismo de la TV y de Mis equipos) y espera a que Sunshine conteste.
     * null = no hay MAC guardada; true = contestó; false = no contestó a tiempo. Llamar fuera del hilo principal.
     */
    fun encender(ctx: Context, ip: String): Boolean? {
        val texto = macGuardada(ctx, ip)
        if (texto.isEmpty()) return null
        val mac = WakeOnLan.parse(texto) ?: return null
        DebugLog.add("JUEGOS-PC-1c: encendiendo la PC por Wake-on-LAN")
        val t0 = SystemClock.elapsedRealtime()
        var ultimo = 0L
        while (SystemClock.elapsedRealtime() - t0 < ESPERA_MS) {
            val ahora = SystemClock.elapsedRealtime()
            if (ultimo == 0L || ahora - ultimo >= REPETIR_MS) {
                ultimo = ahora
                try { WakeOnLan.send(ip, mac) } catch (e: Exception) { DebugLog.err("JUEGOS-PC-1c WOL", e) }
            }
            try { Thread.sleep(2000) } catch (e: InterruptedException) { return false }
            if (buscar(ip) != null) {
                DebugLog.add("JUEGOS-PC-1c: Sunshine contestó a los " + (SystemClock.elapsedRealtime() - t0) / 1000 + " s")
                return true
            }
        }
        DebugLog.add("JUEGOS-PC-1c: la PC no contestó en " + ESPERA_MS / 1000 + " s")
        return false
    }

    /** Llamar fuera del hilo principal. */
    fun buscar(ip: String): Pc? {
        var c: HttpURLConnection? = null
        return try {
            c = URL("http://$ip:$PUERTO/serverinfo").openConnection() as HttpURLConnection
            c.connectTimeout = 1500
            c.readTimeout = 1500
            if (c.responseCode != 200) null
            else leer(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}
