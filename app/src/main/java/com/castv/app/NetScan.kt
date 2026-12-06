package com.castv.app

import android.content.Context
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * [NETSCAN-1] Barrido de la red local (solo la /24 del teléfono; nada sale a internet): qué equipos hay, con qué puertos
 * abiertos y de qué tipo parecen (TV con DLNA, Chromecast, router…). Solo lee: no cambia nada de la reproducción.
 * Un equipo cuenta como «vivo» si acepta la conexión TCP, la rechaza (ECONNREFUSED) o contesta a la pregunta SSDP directa.
 * Los que no hacen ninguna de las tres (p. ej. un teléfono que descarta todo) no se ven.
 */
object NetScan {

    class Device(
        val ip: String,
        val ports: List<Int>,
        val type: String,
        val name: String,
        val detail: String,
        val dlna: Boolean,
        val dlnaPort: Int,
        val dlnaPath: String,
        val isPhone: Boolean,
        val udn: String = ""   // [TV-MEMORIA-1] identificador único UPnP (reconoce una TV aunque cambie de IP)
    ) {
        val label: String get() = name.ifEmpty { type }
    }

    class Result(val prefix: String, val phoneIp: String, val devices: List<Device>, val seconds: Int)

    private val PORTS = intArrayOf(80, 443, 8008, 8009, 8060, 3000, 3001, 8001, 9197, 55000, 38400, 16502, 16955, 554, 445, 22, 5555)

    private val RE_LOC = Regex("(?im)^LOCATION:\\s*(\\S+)")
    private val RE_ST = Regex("(?im)^ST:\\s*(\\S+)")
    private val RE_SERVER = Regex("(?im)^SERVER:\\s*(.+)$")
    private val RE_URL = Regex("(?i)^http://([^:/\\s]+)(?::(\\d+))?(/\\S*)?")

    /** Hace el barrido. Se llama desde un hilo de fondo. null = sin Wi-Fi o cancelado. [onProgress] da 0 a 99. */
    fun scan(isCancelled: () -> Boolean, onProgress: (Int) -> Unit): Result? {
        val myIp = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
        if (myIp == null) return null
        val phoneIp: String = myIp
        val prefix = phoneIp.substringBeforeLast('.', "")
        if (prefix.isEmpty()) return null
        val t0 = System.currentTimeMillis()

        // --- SSDP directo (unicast) a cada IP: lo que contesta se guarda por IP de origen
        val lock = Any()
        val rendererLoc = HashMap<String, String>()
        val anyLoc = HashMap<String, String>()
        val server = HashMap<String, String>()
        val heard = HashSet<String>()
        val running = booleanArrayOf(true)
        val sock = DatagramSocket()
        sock.soTimeout = 300
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\n" +
            "ST: ssdp:all\r\n\r\n").toByteArray()
        fun sweep() {
            for (i in 1..254) {
                val ip = "$prefix.$i"
                if (ip == phoneIp) continue
                try {
                    sock.send(DatagramPacket(msg, msg.size, InetSocketAddress(InetAddress.getByName(ip), 1900)))
                } catch (e: Exception) { }
            }
        }
        val rx = Thread {
            val buf = ByteArray(4096)
            while (running[0]) {
                val p = DatagramPacket(buf, buf.size)
                try {
                    sock.receive(p)
                } catch (e: SocketTimeoutException) {
                    continue
                } catch (e: Exception) {
                    break
                }
                val ip = p.address?.hostAddress ?: continue
                val text = String(p.data, 0, p.length)
                val loc = RE_LOC.find(text)?.groupValues?.get(1)
                val st = RE_ST.find(text)?.groupValues?.get(1) ?: ""
                val sv = RE_SERVER.find(text)?.groupValues?.get(1)?.trim()
                synchronized(lock) {
                    heard.add(ip)
                    if (loc != null) {
                        if (!anyLoc.containsKey(ip)) anyLoc[ip] = loc
                        if ((st.contains("MediaRenderer", ignoreCase = true) || st.contains("AVTransport", ignoreCase = true)) &&
                            !rendererLoc.containsKey(ip)) rendererLoc[ip] = loc
                    }
                    if (sv != null && !server.containsKey(ip)) server[ip] = sv
                }
            }
        }
        rx.isDaemon = true

        val open: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val alive: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
        val pool = Executors.newFixedThreadPool(160)
        try {
            rx.start()
            sweep()

            // --- TCP a los puertos más comunes de cada IP
            var total = 0
            val done = AtomicInteger(0)
            for (i in 1..254) {
                val ip = "$prefix.$i"
                if (ip == phoneIp) continue
                for (port in PORTS) {
                    total++
                    pool.execute {
                        try {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(ip, port), 300)
                                open.add("$ip:$port")
                                alive.add(ip)
                            }
                        } catch (e: ConnectException) {
                            if ((e.message ?: "").contains("refused", ignoreCase = true)) alive.add(ip)
                        } catch (e: Exception) {
                        }
                        done.incrementAndGet()
                    }
                }
            }
            pool.shutdown()
            var sweep2 = false
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) {
                if (isCancelled()) { pool.shutdownNow(); return null }
                val pct = if (total == 0) 0 else done.get() * 100 / total
                onProgress(pct.coerceAtMost(99))
                if (!sweep2 && pct >= 50) { sweep2 = true; sweep() }
            }
            if (!sweep2) sweep()
            try { Thread.sleep(900) } catch (e: InterruptedException) { }
        } finally {
            running[0] = false
            try { rx.join(800) } catch (e: InterruptedException) { }
            try { sock.close() } catch (e: Exception) { }
            if (!pool.isShutdown) pool.shutdownNow()
        }
        if (isCancelled()) return null

        // --- Nombre y modelo de los que publicaron una descripción UPnP (una descarga por equipo, a la vez)
        val locs = HashMap<String, String>()
        synchronized(lock) {
            for (ip in anyLoc.keys) locs[ip] = rendererLoc[ip] ?: anyLoc[ip] ?: ""
        }
        val names = ConcurrentHashMap<String, String>()
        val manus = ConcurrentHashMap<String, String>()
        val models = ConcurrentHashMap<String, String>()
        val udns = ConcurrentHashMap<String, String>()   // [TV-MEMORIA-1]
        val threads = ArrayList<Thread>()
        for ((ip, loc) in locs) {
            val m = RE_URL.find(loc) ?: continue
            if (m.groupValues[1] != ip) continue   // solo se pide la descripción a la misma IP que contestó
            val t = Thread {
                val xml = fetch(loc)
                if (xml != null) {
                    tag(xml, "friendlyName")?.let { names[ip] = it }
                    tag(xml, "manufacturer")?.let { manus[ip] = it }
                    tag(xml, "modelName")?.let { models[ip] = it }
                    tag(xml, "UDN")?.let { udns[ip] = it }
                }
            }
            t.isDaemon = true
            t.start()
            threads.add(t)
        }
        for (t in threads) { try { t.join(3000L) } catch (e: InterruptedException) { } }

        // --- Armar la lista
        val devices = ArrayList<Device>()
        for (i in 1..254) {
            val ip = "$prefix.$i"
            val isPhone = ip == phoneIp
            val ports = PORTS.filter { open.contains("$ip:$it") }
            val didHear = synchronized(lock) { heard.contains(ip) }
            if (!isPhone && !alive.contains(ip) && !didHear) continue
            val rl = synchronized(lock) { rendererLoc[ip] }
            val dlna = rl != null
            var dPort = 0
            var dPath = "/"
            if (rl != null) {
                val m = RE_URL.find(rl)
                if (m != null) {
                    dPort = m.groupValues[2].toIntOrNull() ?: 80
                    dPath = m.groupValues[3].ifEmpty { "/" }
                }
            }
            val manu = manus[ip] ?: ""
            val model = models[ip] ?: ""
            val sv = synchronized(lock) { server[ip] } ?: ""
            val detail = listOf(manu, model).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { sv.take(40) }
            val type = classify(ip, isPhone, ports, dlna)
            devices.add(Device(ip, ports, type, names[ip] ?: "", detail, dlna, dPort, dPath, isPhone, udns[ip] ?: ""))
        }
        val secs = ((System.currentTimeMillis() - t0) / 1000L).toInt()
        val shown = devices.filter { !it.isPhone }
        try {
            DebugLog.add("BARRIDO: ${shown.size} equipos en $prefix.x (${secs} s): " +
                shown.joinToString(", ") { it.ip.substringAfterLast('.') + " " + it.label.take(24) }.take(500))
        } catch (e: Exception) { }
        return Result(prefix, phoneIp, devices, secs)
    }

    private fun classify(ip: String, isPhone: Boolean, ports: List<Int>, dlna: Boolean): String = when {
        isPhone -> "Este teléfono"
        dlna -> "TV o reproductor DLNA (CASTV lo puede usar)"
        8008 in ports || 8009 in ports -> "Chromecast / Google TV (solo Cast)"
        8060 in ports -> "Roku"
        (3000 in ports || 3001 in ports) && 80 !in ports -> "LG webOS (probable)"
        8001 in ports || 9197 in ports || 55000 in ports -> "Samsung Smart TV (probable)"
        38400 in ports || 16502 in ports || 16955 in ports -> "TV con DLNA (no contestó al SSDP)"
        554 in ports -> "Cámara o grabador (RTSP)"
        5555 in ports -> "Android con ADB abierto"
        445 in ports -> "PC o NAS (archivos compartidos)"
        ip.endsWith(".1") && (80 in ports || 443 in ports) -> "Router (probable)"
        80 in ports || 443 in ports -> "Equipo con página web (repetidor, cámara, impresora…)"
        22 in ports -> "Equipo con SSH"
        else -> "Responde, sin puertos conocidos (teléfono, TV en espera…)"
    }

    private fun fetch(url: String): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 2000
            c.readTimeout = 2000
            val x = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            x
        } catch (e: Exception) {
            null
        }
    }

    private fun tag(xml: String, t: String): String? =
        Regex("<$t>\\s*([^<]*?)\\s*</$t>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    // ------------------------------------------------------------------ barridos anteriores (para comparar)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("castv_netscan", Context.MODE_PRIVATE)

    /** IP → nombre o tipo del barrido anterior (vacío si nunca se barrió). */
    fun lastKnown(ctx: Context): Map<String, String> {
        val raw = prefs(ctx).getString("last", "") ?: ""
        val m = LinkedHashMap<String, String>()
        for (ln in raw.split('\n')) {
            val p = ln.split('\t')
            if (p.size >= 2 && p[0].isNotEmpty()) m[p[0]] = p[1]
        }
        return m
    }

    fun history(ctx: Context): List<String> =
        (prefs(ctx).getString("hist", "") ?: "").split('\n').filter { it.isNotBlank() }

    /** Guarda este barrido como «el anterior» y suma una línea al historial (últimos 8). */
    fun save(ctx: Context, res: Result, newCount: Int, goneCount: Int) {
        val sb = StringBuilder()
        var n = 0
        for (d in res.devices) {
            if (d.isPhone) continue
            n++
            sb.append(d.ip).append('\t').append(d.label.replace('\t', ' ').replace('\n', ' ')).append('\n')
        }
        val hist = history(ctx).toMutableList()
        hist.add(0, SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date()) + " · " + n + " equipos" +
            (if (newCount > 0) " · 🆕 $newCount" else "") + (if (goneCount > 0) " · ✖ $goneCount" else ""))
        while (hist.size > 8) hist.removeAt(hist.size - 1)
        prefs(ctx).edit().putString("last", sb.toString()).putString("hist", hist.joinToString("\n")).apply()
    }
}
