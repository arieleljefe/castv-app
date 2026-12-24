package com.castv.app

import android.content.Context
import android.net.wifi.WifiManager
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * [MEDIDOR-RED-1] Medidor de la red local: banda, señal y velocidad del enlace Wi-Fi, y latencia y pérdida (pruebas de
 * conexión TCP cortas) hacia el router y hacia la TV elegida, con un veredicto sencillo.
 * Solo se conecta a la IP del router y a la de la TV que ya conoce `TvController`: sin servicios externos (R9), sin puertas
 * nuevas en el servidor (RED-1 queda intacto) y sin cambiar nada de lo que se manda a la TV. No pide permiso de ubicación.
 */
object NetMeter {
    const val TRIES = 30
    private const val TIMEOUT_MS = 800
    private const val GAP_MS = 100L
    private val ROUTER_PORTS = intArrayOf(80, 443, 53, 8080)
    private const val FRESH_MS = 30 * 60_000L   // [CALIDAD-2] una medida sirve 30 minutos

    /** [CALIDAD-2] Última medida completa (la del Medidor de red o la automática) y cuándo se hizo. */
    @Volatile var last: Result? = null
    @Volatile var lastAt: Long = 0L
    @Volatile private var autoRunning = false

    class Wifi(val freqMhz: Int, val rssi: Int, val linkMbps: Int) {
        val band: String get() = bandOf(freqMhz)
    }

    /** [samples] = milisegundos de cada prueba que obtuvo respuesta; [lost] = pruebas sin respuesta. */
    class Probe(val label: String, val ip: String, val port: Int, val samples: List<Long>, val lost: Int) {
        val sent: Int get() = samples.size + lost
        val lossPct: Int get() = if (sent == 0) 0 else lost * 100 / sent
        val median: Long get() = medianOf(samples)
        val worst: Long get() = samples.maxOrNull() ?: 0L
        fun line(): String =
            if (samples.isEmpty()) "  $sent pruebas · ninguna contestó"
            else "  $sent pruebas · mediana $median ms · peor $worst ms · pérdida $lossPct %"
    }

    class Result(
        val phoneIp: String?, val wifi: Wifi?, val router: Probe?, val tv: Probe?,
        val tvName: String, val noTv: Boolean, val verdict: String, val seconds: Int
    ) {
        fun text(): String {
            val sb = StringBuilder()
            sb.append("Veredicto\n  ").append(verdict).append("\n\n")
            sb.append("Wi-Fi\n")
            if (wifi == null) {
                sb.append("  Datos del Wi-Fi no disponibles (¿zona Wi-Fi del teléfono o sin permiso?)\n")
            } else {
                sb.append("  Banda: ").append(wifi.band).append(" (").append(wifi.freqMhz).append(" MHz)\n")
                sb.append("  Señal: ").append(wifi.rssi).append(" dBm (").append(signalWord(wifi.rssi)).append(")\n")
                sb.append("  Enlace: ").append(if (wifi.linkMbps > 0) wifi.linkMbps.toString() + " Mbps" else "?")
                if (wifi.linkMbps in 1..39) sb.append(" (bajo para video HD)")
                sb.append('\n')
            }
            sb.append("\nRouter")
            if (router == null) sb.append("\n  No se pudo medir (sin Wi-Fi).\n")
            else sb.append(' ').append(router.ip).append(" (puerto ").append(router.port).append(")\n").append(router.line()).append('\n')
            sb.append("\nTV")
            if (noTv) sb.append("\n  No hay TV elegida (Más › Elegir TV).\n")
            else if (tv == null) sb.append("\n  No se pudo medir.\n")
            else sb.append(' ').append(tvName).append(' ').append(tv.ip).append(" (puerto ").append(tv.port).append(")\n").append(tv.line()).append('\n')
            sb.append("\nTeléfono: ").append(phoneIp ?: "sin Wi-Fi").append(" · ").append(seconds).append(" s\n")
            sb.append("Mide solo la red de casa; no mide internet.")
            return sb.toString()
        }
    }

    // ------------------------------------------------------------------ partes puras (sin Android)
    /**
     * [CALIDAD-2] Calidad de los canales en vivo según la red de casa: 0 Baja, 1 Media, 2 Alta. null = la TV no se pudo medir.
     * Baja si la TV pierde 5 % o más de las pruebas, tarda 60 ms o más, no contesta, o el enlace Wi-Fi es de menos de 50 Mbps;
     * Alta solo con casi cero pérdida, 25 ms o menos y un enlace de 150 Mbps o más; el resto, Media.
     */
    internal fun qualityOf(wifi: Wifi?, tv: Probe?): Int? {
        if (tv == null) return null
        if (tv.samples.isEmpty()) return 0
        val link = wifi?.linkMbps ?: 0
        if (tv.lossPct >= 5 || tv.median >= 60 || link in 1..49) return 0
        if (tv.lossPct <= 1 && tv.median <= 25 && link >= 150) return 2
        return 1
    }


    internal fun bandOf(freqMhz: Int): String = when {
        freqMhz in 2400..2500 -> "2,4 GHz"
        freqMhz in 4900..5924 -> "5 GHz"
        freqMhz in 5925..7125 -> "6 GHz"
        else -> "?"
    }

    internal fun signalWord(rssi: Int): String = when {
        rssi >= -60 -> "buena"
        rssi >= -70 -> "aceptable"
        rssi >= -80 -> "floja"
        else -> "muy floja"
    }

    internal fun medianOf(v: List<Long>): Long {
        if (v.isEmpty()) return 0L
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /** Frase final. Orden: primero lo que impide todo, luego el Wi-Fi, luego la TV. */
    internal fun verdictOf(phoneIp: String?, wifi: Wifi?, router: Probe?, tv: Probe?, noTv: Boolean): String {
        if (phoneIp == null) return "🔴 Sin Wi-Fi: el teléfono no tiene dirección en la red."
        val routerBlocked = router != null && router.samples.isEmpty()
        val routerBad = router != null && !routerBlocked && (router.lossPct >= 10 || router.median > 40)
        val weak = wifi != null && wifi.rssi < -75
        val tvDead = tv != null && tv.samples.isEmpty()
        val tvBad = tv != null && !tvDead && (tv.lossPct >= 10 || tv.median > 60)
        if (routerBad && weak) return "🔴 Señal floja y el router se pierde: acércate al router o usa la banda de 5 GHz. El problema es la red, no el canal."
        if (routerBad) return "🔴 El Wi-Fi está inestable: el router tarda o pierde pruebas. El problema es la red, no el canal."
        if (weak) return "🟠 Señal floja (${wifi!!.rssi} dBm): puede cortarse. Acércate al router."
        if (tvDead) return "🟠 La TV no contesta: ¿está apagada, en espera o en otra red?"
        if (tvBad) return "🟠 La TV tarda en contestar o pierde pruebas: mira el Wi-Fi de la TV (o ponle cable)."
        if (routerBlocked) {
            return if (tv != null) "🟢 La TV contesta bien. El router no responde a estas pruebas (algunos las bloquean), así que no se pudo medir."
            else "ℹ️ El router no responde a estas pruebas (algunos las bloquean): no se pudo medir."
        }
        return if (noTv) "🟢 El Wi-Fi está bien. Elige una TV (Más › Elegir TV) para medirla también."
        else "🟢 Tu red de casa está bien. Si un canal se atasca, el problema viene del canal o de internet, no del Wi-Fi."
    }

    // ------------------------------------------------------------------ medición

    internal fun readWifi(ctx: Context): Wifi? {
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val ci = wm.connectionInfo ?: return null
            val f = ci.frequency
            val r = ci.rssi
            if (f <= 0 || r <= -127) return null
            return Wifi(f, r, ci.linkSpeed)
        } catch (e: Exception) {
            DebugLog.err("MEDIDOR-RED wifi", e)
            return null
        }
    }

    /** IP del router: la que dice el DHCP; si no se puede leer, la «.1» de la red del teléfono. */
    internal fun gateway(ctx: Context, phoneIp: String?): String? {
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val g = wm.dhcpInfo?.gateway ?: 0
            if (g != 0) return "${g and 0xff}.${(g shr 8) and 0xff}.${(g shr 16) and 0xff}.${(g shr 24) and 0xff}"
        } catch (e: Exception) {
            DebugLog.err("MEDIDOR-RED router", e)
        }
        val prefix = phoneIp?.substringBeforeLast('.', "")?.takeIf { it.isNotEmpty() } ?: return null
        return "$prefix.1"
    }

    /** Una conexión TCP corta. Devuelve los ms si el equipo contestó (conectó o rechazó la conexión, que también es una respuesta) o -1. */
    internal fun ping(ip: String, port: Int, timeoutMs: Int): Long {
        val t0 = System.nanoTime()
        val s = Socket()
        var answered = false
        try {
            s.connect(InetSocketAddress(ip, port), timeoutMs)
            answered = true
        } catch (e: java.net.SocketTimeoutException) {
            answered = false
        } catch (e: java.net.ConnectException) {
            val m = (e.message ?: "").lowercase()
            answered = m.contains("refused") || m.contains("econnrefused")
        } catch (e: Exception) {
            answered = false
        } finally {
            try { s.close() } catch (e: Exception) { }
        }
        return if (answered) (System.nanoTime() - t0) / 1_000_000L else -1L
    }

    private fun probe(label: String, ip: String, port: Int, cancelled: () -> Boolean, tick: () -> Unit): Probe {
        val ok = ArrayList<Long>()
        var lost = 0
        for (i in 0 until TRIES) {
            if (cancelled()) break
            val ms = ping(ip, port, TIMEOUT_MS)
            if (ms >= 0) ok.add(ms) else lost++
            tick()
            try { Thread.sleep(GAP_MS) } catch (e: InterruptedException) { break }
        }
        return Probe(label, ip, port, ok, lost)
    }

    /** Mide todo (hay que llamarla fuera del hilo principal; tarda unos 5 s, y hasta ~30 s si hay muchas pérdidas). */
    fun run(ctx: Context, cancelled: () -> Boolean, onProgress: (String) -> Unit): Result {
        val t0 = System.currentTimeMillis()
        val phoneIp = try { CastvNet.localIpAddress(TvController.tvIp) } catch (e: Exception) { null }
        val wifi = readWifi(ctx)
        val tvIp = TvController.tvIp
        val tvPort = TvController.tvPort
        val tvName = DevUi.nombre(TvController.tvName.ifEmpty { tvIp ?: "" }, tvIp ?: "")
        val noTv = tvIp == null
        val gw = if (phoneIp == null) null else gateway(ctx, phoneIp)
        // el router rara vez tiene un puerto fijo abierto: se busca uno que conteste (abierto o rechazado)
        var gwPort = 80
        if (gw != null) {
            for (p in ROUTER_PORTS) {
                if (cancelled()) break
                if (ping(gw, p, 600) >= 0) { gwPort = p; break }
            }
        }
        val total = (if (gw != null) TRIES else 0) + (if (tvIp != null) TRIES else 0)
        val done = AtomicInteger(0)
        val tick = { onProgress("Midiendo… " + done.incrementAndGet() + " de " + total + " pruebas") }
        var router: Probe? = null
        var tv: Probe? = null
        val threads = ArrayList<Thread>()
        if (gw != null) {
            val ip = gw
            threads.add(Thread { router = probe("Router", ip, gwPort, cancelled, tick) }.apply { isDaemon = true })
        }
        if (tvIp != null) {
            threads.add(Thread { tv = probe("TV", tvIp, tvPort, cancelled, tick) }.apply { isDaemon = true })
        }
        for (t in threads) t.start()
        for (t in threads) { try { t.join() } catch (e: InterruptedException) { } }
        val r = router
        val v = tv
        val verdict = verdictOf(phoneIp, wifi, r, v, noTv)
        val secs = ((System.currentTimeMillis() - t0) / 1000L).toInt()
        val res = Result(phoneIp, wifi, r, v, tvName, noTv, verdict, secs)
        last = res
        lastAt = System.currentTimeMillis()
        DebugLog.add("MEDIDOR RED: " + verdict + " | wifi=" + (if (wifi == null) "?" else wifi.band + " " + wifi.rssi + "dBm " + wifi.linkMbps + "Mbps") +
            " | router=" + (r?.let { it.ip + ":" + it.port + " med " + it.median + "ms pérdida " + it.lossPct + "%" } ?: "-") +
            " | tv=" + (v?.let { it.ip + ":" + it.port + " med " + it.median + "ms pérdida " + it.lossPct + "%" } ?: "-"))
        return res
    }

    /** [CALIDAD-2] Calidad que toca ahora con «Automática» y el motivo para el /log. Sin medida reciente: Media. Nunca bloquea. */
    fun autoQuality(): Pair<Int, String> {
        val r = last
        if (r == null || System.currentTimeMillis() - lastAt > FRESH_MS) return Pair(1, "sin medida reciente de la red: Media")
        val q = qualityOf(r.wifi, r.tv) ?: return Pair(1, "la TV no se pudo medir: Media")
        val names = arrayOf("Baja", "Media", "Alta")
        val tv = r.tv
        val why = if (tv == null) "" else " (TV: mediana " + tv.median + " ms, pérdida " + tv.lossPct + " %" +
            (if (r.wifi != null && r.wifi.linkMbps > 0) ", enlace " + r.wifi.linkMbps + " Mbps" else "") + ")"
        return Pair(q, "según la red" + why + ": " + names[q])
    }

    /** [CALIDAD-2] Mide la red en segundo plano si no hay medida reciente de la TV actual (para que la siguiente emisión ya la tenga). */
    fun measureIfStale(ctx: Context) {
        val r = last
        if (r != null && System.currentTimeMillis() - lastAt <= FRESH_MS && r.tv?.ip == TvController.tvIp) return
        if (TvController.tvIp == null || autoRunning) return
        autoRunning = true
        val app = ctx.applicationContext
        thread {
            try { run(app, { false }, { }) } catch (e: Exception) { DebugLog.err("MEDIDOR RED", e) } finally { autoRunning = false }
        }
    }
}
