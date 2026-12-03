package com.castv.app

import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * [WOL-1] Wake-on-LAN: enciende un PC apagado de la misma red mandándole el «paquete mágico»
 * (6 bytes 0xFF y su MAC 16 veces) por UDP, por los puertos 9 y 7.
 * Solo funciona si el PC tiene Wake-on-LAN activo (BIOS y tarjeta de red) y está en la misma red.
 */
object WakeOnLan {

    private fun hex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    /** Lee una MAC escrita como AA:BB:CC:DD:EE:FF, AA-BB-..., AABB.CCDD.EEFF o seguida; null si no son 12 dígitos hexadecimales. */
    internal fun parse(s: String): ByteArray? {
        val t = s.trim()
        if (t.any { !(hex(it) || it == ':' || it == '-' || it == '.' || it == ' ') }) return null
        val h = t.filter { hex(it) }
        if (h.length != 12) return null
        return ByteArray(6) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** MAC en minúsculas y con «:»; vacío si no es válida. */
    internal fun format(s: String): String =
        parse(s)?.joinToString(":") { "%02x".format(it.toInt() and 0xFF) } ?: ""

    /** El paquete mágico: 102 bytes. */
    internal fun packet(mac: ByteArray): ByteArray {
        val p = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) p[i] = 0xFF.toByte()
        for (r in 0 until 16) System.arraycopy(mac, 0, p, 6 + r * 6, 6)
        return p
    }

    /** Dónde mandarlo: difusión de la red /24 del equipo, difusión general y el propio equipo. */
    internal fun targets(host: String): List<String> {
        val out = LinkedHashSet<String>()
        val parts = host.split('.')
        val ok = parts.size == 4 && parts.all { val n = it.toIntOrNull(); n != null && n in 0..255 }
        if (ok) out.add(parts[0] + "." + parts[1] + "." + parts[2] + ".255")
        out.add("255.255.255.255")
        if (host.isNotEmpty()) out.add(host)
        return out.toList()
    }

    /** Busca en la tabla ARP del teléfono la MAC de [ip]. Android 10 o más la suele bloquear: entonces devuelve vacío. */
    internal fun parseArp(lines: List<String>, ip: String): String {
        for (l in lines) {
            val c = l.trim().split(Regex("\\s+"))
            if (c.size >= 4 && c[0] == ip) {
                val m = format(c[3])
                if (m.isNotEmpty() && m != "00:00:00:00:00:00") return m
            }
        }
        return ""
    }

    fun fromArp(ip: String): String = try {
        val f = File("/proc/net/arp")
        if (ip.isEmpty() || !f.canRead()) "" else parseArp(f.readLines(), ip)
    } catch (e: Exception) { "" }

    /** Manda el paquete; true si salió por al menos un destino. Va en un hilo aparte, no en el principal. */
    fun send(host: String, mac: ByteArray): Boolean {
        val data = packet(mac)
        var sent = 0
        DatagramSocket().use { s ->
            s.broadcast = true
            for (t in targets(host)) {
                for (port in intArrayOf(9, 7)) {
                    try {
                        s.send(DatagramPacket(data, data.size, InetAddress.getByName(t), port))
                        sent++
                    } catch (e: Exception) {
                        DebugLog.err("WOL-1 $t:$port", e)
                    }
                }
            }
        }
        return sent > 0
    }
}
