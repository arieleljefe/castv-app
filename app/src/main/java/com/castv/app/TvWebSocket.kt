package com.castv.app

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * [TV-UNIVERSAL-3a] Cliente WebSocket mínimo (RFC 6455) para hablar con una TV de la red local (LG webOS y Samsung Tizen).
 * Sin librerías nuevas: texto, ping/pong y cierre. Solo se abre contra direcciones privadas de la propia red (192.168.x.x,
 * 10.x.x.x, 172.16 a 31); ahí las TV usan certificados propios, por eso el `wss` de la TV no se valida contra una autoridad.
 * No guarda nada ni escribe enlaces, IP ni claves en el /log (R9).
 */
class TvWebSocket private constructor(private val sock: Socket) {

    private val inp: InputStream = sock.getInputStream()
    private val out: OutputStream = sock.getOutputStream()
    private val rnd = SecureRandom()

    /** false cuando la TV cerró la conexión o se rompió. */
    @Volatile var abierto: Boolean = true
        private set

    companion object {
        /** ¿Es una dirección privada de red local? Solo a esas se abre un WebSocket. */
        fun esLan(ip: String): Boolean {
            val p = ip.split('.')
            if (p.size != 4) return false
            val a = p[0].toIntOrNull() ?: return false
            val b = p[1].toIntOrNull() ?: return false
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }

        /** Abre y hace el saludo. null si no conecta o la TV no contesta 101. */
        fun abrir(ip: String, port: Int, seguro: Boolean, ruta: String, timeoutMs: Int): TvWebSocket? {
            if (!esLan(ip)) return null
            var s: Socket? = null
            return try {
                val base = Socket()
                base.connect(InetSocketAddress(ip, port), timeoutMs)
                base.soTimeout = timeoutMs
                s = base
                if (seguro) {
                    val todo = arrayOf<TrustManager>(object : X509TrustManager {
                        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) { }
                        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) { }
                        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                    })
                    val ctx = SSLContext.getInstance("TLS")
                    ctx.init(null, todo, SecureRandom())
                    val ssl = ctx.socketFactory.createSocket(base, ip, port, true) as SSLSocket
                    ssl.soTimeout = timeoutMs
                    ssl.startHandshake()
                    s = ssl
                }
                val ws = TvWebSocket(s)
                if (ws.saludar(ip, port, ruta)) ws else { ws.cerrar(); null }
            } catch (e: Exception) {
                try { s?.close() } catch (x: Exception) { }
                null
            }
        }
    }

    private fun saludar(ip: String, port: Int, ruta: String): Boolean {
        val k = ByteArray(16)
        rnd.nextBytes(k)
        val clave = android.util.Base64.encodeToString(k, android.util.Base64.NO_WRAP)
        val pedido = "GET $ruta HTTP/1.1\r\n" +
            "Host: $ip:$port\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $clave\r\n" +
            "Sec-WebSocket-Version: 13\r\n\r\n"
        out.write(pedido.toByteArray(Charsets.UTF_8))
        out.flush()
        val cab = StringBuilder()
        while (cab.length < 8192 && !cab.endsWith("\r\n\r\n")) {
            val c = inp.read()
            if (c < 0) return false
            cab.append(c.toChar())
        }
        val primera = cab.lineSequence().firstOrNull() ?: return false
        return primera.contains(" 101")
    }

    private fun trama(op: Int, datos: ByteArray): Boolean {
        return try {
            val b = ByteArrayOutputStream()
            b.write(0x80 or op)
            val n = datos.size
            when {
                n < 126 -> b.write(0x80 or n)
                n < 65536 -> { b.write(0x80 or 126); b.write(n shr 8); b.write(n and 0xFF) }
                else -> { b.write(0x80 or 127); for (i in 7 downTo 0) b.write(((n.toLong() shr (8 * i)) and 0xFF).toInt()) }
            }
            val m = ByteArray(4)
            rnd.nextBytes(m)
            b.write(m, 0, 4)
            val x = ByteArray(n)
            for (i in 0 until n) x[i] = (datos[i].toInt() xor m[i % 4].toInt()).toByte()
            b.write(x, 0, n)
            out.write(b.toByteArray())
            out.flush()
            true
        } catch (e: Exception) {
            abierto = false
            false
        }
    }

    fun enviar(texto: String): Boolean = trama(0x1, texto.toByteArray(Charsets.UTF_8))

    private fun exacto(n: Int): ByteArray {
        val b = ByteArray(n)
        var o = 0
        while (o < n) {
            val r = inp.read(b, o, n - o)
            if (r < 0) throw EOFException()
            o += r
        }
        return b
    }

    /** Espera un mensaje de texto hasta [ms]. null = no llegó nada a tiempo (mirar [abierto]) o la TV cerró. */
    fun recibir(ms: Int): String? {
        val acc = StringBuilder()
        try {
            sock.soTimeout = ms
            while (true) {
                val h = exacto(2)
                val fin = (h[0].toInt() and 0x80) != 0
                val op = h[0].toInt() and 0x0F
                var largo = (h[1].toInt() and 0x7F).toLong()
                if (largo == 126L) {
                    val e = exacto(2)
                    largo = (((e[0].toInt() and 0xFF) shl 8) or (e[1].toInt() and 0xFF)).toLong()
                } else if (largo == 127L) {
                    val e = exacto(8)
                    largo = 0L
                    for (x in e) largo = (largo shl 8) or (x.toLong() and 0xFF)
                }
                if (largo < 0L || largo > 1000000L) { abierto = false; return null }
                val mascara = if ((h[1].toInt() and 0x80) != 0) exacto(4) else null
                val p = exacto(largo.toInt())
                if (mascara != null) for (i in p.indices) p[i] = (p[i].toInt() xor mascara[i % 4].toInt()).toByte()
                when (op) {
                    0x8 -> { abierto = false; return null }
                    0x9 -> trama(0xA, p)
                    0xA -> { }
                    else -> {
                        acc.append(String(p, Charsets.UTF_8))
                        if (fin) return acc.toString()
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            return null
        } catch (e: Exception) {
            abierto = false
            return null
        }
    }

    fun cerrar() {
        abierto = false
        try { trama(0x8, ByteArray(0)) } catch (e: Exception) { }
        try { sock.close() } catch (e: Exception) { }
    }
}
