package com.castv.app

import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** [WEBCAM-49a] Servidor MJPEG propio: solo red local, con código de 6 cifras; no guarda nada. */
class Webcam(private val codigo: String, private val alBloquear: () -> Unit) {
    private val candado = Object()
    private var cuadro: ByteArray? = null
    private val oyentes = java.util.concurrent.CopyOnWriteArrayList<java.util.concurrent.ArrayBlockingQueue<ByteArray>>()
    private var numero = 0L
    @Volatile private var vivo = true
    @Volatile private var fallos = 0
    private var server: ServerSocket? = null
    private val clientes = java.util.Collections.synchronizedSet(HashSet<Socket>())

    fun iniciar(): Int {
        val s = ServerSocket()
        s.reuseAddress = true
        try { s.bind(InetSocketAddress(PUERTO)) } catch (e: Exception) { s.bind(InetSocketAddress(0)) }
        server = s
        thread(name = "webcam-acepta") {
            while (vivo) {
                val c = try { s.accept() } catch (e: Exception) { break }
                val a = c.inetAddress
                if (!(a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress) || clientes.size >= 4) {
                    runCatching { c.close() }
                    continue
                }
                clientes.add(c)
                thread(name = "webcam-cliente") { atender(c) }
            }
        }
        return s.localPort
    }

    fun publicar(jpeg: ByteArray) {
        synchronized(candado) {
            cuadro = jpeg
            numero++
            candado.notifyAll()
        }
    }

    /** [WEBCAM-49b] Reparte un trozo de sonido; si un oyente va lento se descarta lo más viejo. */
    fun publicarSonido(pcm: ByteArray) {
        for (cola in oyentes) if (!cola.offer(pcm)) { cola.poll(); cola.offer(pcm) }
    }

    fun parar() {
        vivo = false
        runCatching { server?.close() }
        synchronized(clientes) { clientes.forEach { runCatching { it.close() } } }
        synchronized(candado) { candado.notifyAll() }
    }

    private fun atender(c: Socket) {
        try {
            c.soTimeout = 8000
            val linea = c.getInputStream().bufferedReader().readLine() ?: return
            val out = c.getOutputStream()
            when (WebcamLogica.ruta(linea, codigo)) {
                WebcamLogica.Ruta.PAGINA -> pagina(out)
                WebcamLogica.Ruta.VIDEO -> video(out)
                WebcamLogica.Ruta.AUDIO -> audio(out)
                WebcamLogica.Ruta.MALA -> {
                    responder(out, "403 Forbidden", "Código incorrecto")
                    if (++fallos >= WebcamLogica.MAX_FALLOS) { parar(); alBloquear() }
                }
                WebcamLogica.Ruta.OTRA -> responder(out, "404 Not Found", "No existe")
            }
        } catch (e: Exception) {
            // El cliente cerró la conexión: no hay nada que recuperar.
        } finally {
            clientes.remove(c)
            runCatching { c.close() }
        }
    }

    private fun responder(out: OutputStream, estado: String, texto: String, tipo: String = "text/plain") {
        val cuerpo = texto.toByteArray()
        out.write("HTTP/1.1 $estado\r\nContent-Type: $tipo; charset=utf-8\r\nContent-Length: ${cuerpo.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(cuerpo)
        out.flush()
    }

    private fun pagina(out: OutputStream) = responder(
        out, "200 OK",
        "<!doctype html><meta name=viewport content='width=device-width'><body style='margin:0;background:#000'>" +
            "<img src='/$codigo/video' style='width:100vw;height:90vh;object-fit:contain'>" +
            "<audio src='/$codigo/audio' controls preload=none style='width:100%;height:10vh'></audio>",
        "text/html"
    )

    private fun audio(out: OutputStream) {
        out.write("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(WebcamLogica.cabeceraWav(HZ))
        out.flush()
        val cola = java.util.concurrent.ArrayBlockingQueue<ByteArray>(20)
        oyentes.add(cola)
        // Con el micrófono apagado se manda silencio para que el programa de la PC no corte la conexión.
        val silencio = ByteArray(HZ / 5)
        try {
            while (vivo) {
                out.write(cola.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: silencio)
                out.flush()
            }
        } finally {
            oyentes.remove(cola)
        }
    }

    private fun video(out: OutputStream) {
        out.write("HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=castv\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray())
        var visto = 0L
        while (vivo) {
            var jpeg: ByteArray? = null
            synchronized(candado) {
                if (numero == visto) candado.wait(1000)
                if (numero != visto) { visto = numero; jpeg = cuadro }
            }
            val j = jpeg ?: continue
            out.write("--castv\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n".toByteArray())
            out.write(j)
            out.write("\r\n".toByteArray())
            out.flush()
        }
    }

    companion object {
        const val PUERTO = 8593
        const val HZ = 44100

        fun ipLocal(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()
    }
}
