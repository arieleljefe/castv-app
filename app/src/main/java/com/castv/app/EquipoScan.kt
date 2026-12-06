package com.castv.app

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * [FTP-AUTO-1] Busca en la Wi-Fi (solo la /24 del teléfono; nada sale a internet) los equipos a los que «Mis equipos» puede entrar:
 * servidores FTP (puertos 21 y 2121; se confirma con el saludo «220» y se prueba el usuario anónimo) y carpetas de Windows (445).
 * Solo lee: no guarda nada ni cambia nada en los equipos. Se llama desde un hilo de fondo.
 */
object EquipoScan {

    class Hallazgo(val ip: String, val port: Int, val tipo: String, val detalle: String, val abierto: Boolean)

    private val PUERTOS = intArrayOf(21, 2121, 445)

    /** null = sin Wi-Fi o cancelado. */
    fun buscar(cancelado: () -> Boolean): List<Hallazgo>? {
        val miIp: String? = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
        if (miIp == null) return null
        val prefijo = miIp.substringBeforeLast('.', "")
        if (prefijo.isEmpty()) return null
        val halla = ConcurrentLinkedQueue<Hallazgo>()
        val pool = Executors.newFixedThreadPool(96)
        try {
            for (i in 1..254) {
                val ip = "$prefijo.$i"
                if (ip == miIp) continue
                for (puerto in PUERTOS) {
                    pool.execute {
                        if (!cancelado()) {
                            try {
                                val h = probar(ip, puerto)
                                if (h != null) halla.add(h)
                            } catch (e: Exception) { }
                        }
                    }
                }
            }
            pool.shutdown()
            while (!pool.awaitTermination(200, TimeUnit.MILLISECONDS)) {
                if (cancelado()) { pool.shutdownNow(); return null }
            }
        } finally {
            if (!pool.isShutdown) pool.shutdownNow()
        }
        if (cancelado()) return null
        val lista = halla.sortedWith(compareBy({ it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }, { it.port }))
            .distinctBy { it.ip + it.tipo }
        try {
            DebugLog.add("FTP-AUTO-1: ${lista.size} equipos con FTP o carpetas en $prefijo.x: " +
                lista.joinToString(", ") { it.ip.substringAfterLast('.') + " " + it.tipo + ":" + it.port + (if (it.abierto) " abierto" else "") }.take(300))
        } catch (e: Exception) { }
        return lista
    }

    private fun probar(ip: String, puerto: Int): Hallazgo? {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(ip, puerto), 400)
            if (puerto == 445) return Hallazgo(ip, 445, "smb", "", false)
            s.soTimeout = 1500
            val ent = s.getInputStream()
            val sal = s.getOutputStream()
            val saludo = respuesta(ent)
            if (!saludo.startsWith("220")) return null
            var abierto = false
            try {
                sal.write("USER anonymous\r\n".toByteArray()); sal.flush()
                var r = respuesta(ent)
                if (r.startsWith("331")) {
                    sal.write("PASS anonymous@\r\n".toByteArray()); sal.flush()
                    r = respuesta(ent)
                }
                abierto = r.startsWith("230")
                sal.write("QUIT\r\n".toByteArray()); sal.flush()
            } catch (e: Exception) { }
            return Hallazgo(ip, puerto, "ftp", saludo.removePrefix("220").trim().trimStart('-', ' ').take(40), abierto)
        } catch (e: Exception) {
            return null
        } finally {
            try { s.close() } catch (e: Exception) { }
        }
    }

    /** Lee una respuesta FTP (varias líneas si hace falta) y devuelve su última línea. */
    private fun respuesta(ent: InputStream): String {
        var ultima = ""
        for (n in 0 until 20) {
            val sb = StringBuilder()
            while (true) {
                val b = ent.read()
                if (b < 0) { if (sb.isEmpty()) throw java.io.IOException("cerrado"); break }
                if (b == '\n'.code) break
                if (b != '\r'.code && sb.length < 300) sb.append(b.toChar())
            }
            ultima = sb.toString()
            if (ultima.length < 4 || ultima[3] != '-') return ultima
        }
        return ultima
    }
}
