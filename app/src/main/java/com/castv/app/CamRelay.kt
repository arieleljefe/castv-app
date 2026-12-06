package com.castv.app

import android.content.Context
import android.net.Uri
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * [CAMARAS-TV-1] Una cámara RTSP vista en la TV. libvlc (el mismo del directo) lee la cámara y la saca como TS por un puerto
 * SOLO del teléfono (127.0.0.1); [CamRelay] lo lee y lo guarda en [CamFile], y [MediaServer] lo entrega a la TV en /camara/<n>.ts
 * (misma guardia RED-1 que todo lo demás: solo la TV elegida y este teléfono). Sin sonido (se corta el audio de la cámara).
 * Las TV de perfil clásico (Hisense) lo piden por Range como un archivo: el buffer tiene posiciones fijas, igual que el espejo ([MirrorFile]).
 */
internal object CamFile {
    private const val CAP = 12 * 1024 * 1024
    private const val LOOK = 4L * 1024 * 1024

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private var ring: ByteArray? = null
    private var head = 0L
    private var ended = false

    fun begin() {
        lock.lock()
        try { ring = ByteArray(CAP); head = 0L; ended = false; cond.signalAll() } finally { lock.unlock() }
    }

    fun append(chunk: ByteArray, len: Int) {
        lock.lock()
        try {
            val r = ring ?: return
            var o = 0
            while (o < len) {
                val p = ((head + o) % CAP).toInt()
                val c = minOf(len - o, CAP - p)
                System.arraycopy(chunk, o, r, p, c)
                o += c
            }
            head += len
            cond.signalAll()
        } finally { lock.unlock() }
    }

    fun reset() {
        lock.lock()
        try { ring = null; head = 0L; ended = true; cond.signalAll() } finally { lock.unlock() }
    }

    fun headPos(): Long {
        lock.lock()
        try { return head } finally { lock.unlock() }
    }

    fun window(): String {
        lock.lock()
        try { return "${maxOf(0L, head - CAP)}-$head" } finally { lock.unlock() }
    }

    /** Espera hasta [ms] a que llegue el primer dato. */
    fun waitData(ms: Long): Boolean {
        val fin = System.currentTimeMillis() + ms
        lock.lock()
        try {
            while (head <= 0L && !ended) {
                val resta = fin - System.currentTimeMillis()
                if (resta <= 0L) return false
                cond.await(minOf(resta, 500L), TimeUnit.MILLISECONDS)
            }
            return head > 0L
        } finally { lock.unlock() }
    }

    /** Copia hasta [len] bytes de la posición [pos]. Devuelve los copiados, -1 si terminó o -2 si [pos] está fuera del buffer. */
    fun readAt(pos: Long, b: ByteArray, off: Int, len: Int): Int {
        lock.lock()
        try {
            var waited = 0
            while (waited < 30) {
                val r = ring
                if (ended || r == null) return -1
                if (pos < head - CAP) return -2
                if (pos < head) {
                    val n = minOf(len.toLong(), head - pos).toInt()
                    var o = 0
                    while (o < n) {
                        val p = ((pos + o) % CAP).toInt()
                        val c = minOf(n - o, CAP - p)
                        System.arraycopy(r, p, b, off + o, c)
                        o += c
                    }
                    return n
                }
                if (pos > head + LOOK) return -2
                cond.await(500, TimeUnit.MILLISECONDS)
                waited++
            }
            return -1
        } finally { lock.unlock() }
    }
}

/** Un Range de la cámara en modo archivo: bytes reales del buffer o, fuera de él, paquetes TS nulos. */
internal class CamFileStream(private var pos: Long, private var remaining: Long) : InputStream() {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining <= 0 || !CamRelay.activa()) return -1
        val want = minOf(len.toLong(), remaining).toInt()
        var n = CamFile.readAt(pos, b, off, want)
        if (n == -2) {
            n = want
            for (i in 0 until n) {
                val v = when (((pos + i) % 188).toInt()) { 0 -> 0x47; 1 -> 0x1F; 3 -> 0x10; else -> 0xFF }
                b[off + i] = v.toByte()
            }
        }
        if (n <= 0) return -1
        pos += n
        remaining -= n
        CamRelay.tocar()
        return n
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n <= 0) -1 else (one[0].toInt() and 0xff)
    }
}

/** La cámara como flujo en vivo (TV de perfil «flujo»): empieza en lo que se está emitiendo ahora, alineado a paquetes TS. */
internal class CamLiveStream : InputStream() {
    private var pos = CamFile.headPos() / 188 * 188

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!CamRelay.activa()) return -1
        var n = CamFile.readAt(pos, b, off, len)
        if (n == -2) {                       // se quedó atrás: salta a lo de ahora
            pos = CamFile.headPos() / 188 * 188
            n = CamFile.readAt(pos, b, off, len)
        }
        if (n <= 0) return -1
        pos += n
        CamRelay.tocar()
        return n
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n <= 0) -1 else (one[0].toInt() and 0xff)
    }
}

object CamRelay {
    private const val OCIOSO_MS = 5 * 60 * 1000L   // sin que la TV pida nada: se apaga sola

    @Volatile var camId: String? = null
        private set
    @Volatile private var ultimo = 0L
    @Volatile private var gen = 0
    private var lib: LibVLC? = null
    private var player: MediaPlayer? = null
    private var envios = 0

    fun activa(): Boolean = camId != null

    fun tocar() { ultimo = System.currentTimeMillis() }

    @Synchronized
    private fun begin(ctx: Context, c: Cameras.Cam): Int {
        soltar()
        val port = ServerSocket(0).use { it.localPort }
        val l = lib ?: LibVLC(ctx.applicationContext, arrayListOf("--rtsp-tcp")).also { lib = it }
        CamFile.begin()
        val p = MediaPlayer(l)
        player = p
        val m = Media(l, Uri.parse(Cameras.safeUrl(c)))
        m.addOption(":network-caching=600")
        if (c.user.isNotEmpty()) {
            m.addOption(":rtsp-user=" + c.user)
            m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
        }
        m.addOption(":no-audio")
        m.addOption(":sout=#std{access=http,mux=ts,dst=127.0.0.1:$port/cam.ts}")
        m.addOption(":sout-keep")
        p.media = m
        m.release()
        p.play()
        gen++
        camId = c.id
        tocar()
        val g = gen
        Thread { leer(port, g) }.apply { isDaemon = true; start() }
        return g
    }

    private fun soltar() {
        val p = player
        player = null
        if (p != null) Thread {
            try { p.stop(); p.release() } catch (e: Exception) { DebugLog.err("CAMARA-TV soltar", e) }
        }.apply { isDaemon = true; start() }
    }

    /** Lee el TS que saca libvlc por 127.0.0.1 y lo pasa al buffer. */
    private fun leer(port: Int, g: Int) {
        var intentos = 0
        var recibido = 0L
        while (g == gen && intentos < 40) {
            try {
                Socket("127.0.0.1", port).use { s ->
                    s.soTimeout = 15000
                    s.getOutputStream().write("GET /cam.ts HTTP/1.0\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
                    val ins = s.getInputStream()
                    var fin = 0                       // cuántos bytes de «\r\n\r\n» van vistos
                    while (fin < 4) {
                        val x = ins.read()
                        if (x < 0) throw java.io.IOException("sin cabecera")
                        fin = if ((x == 13 && (fin == 0 || fin == 2)) || (x == 10 && (fin == 1 || fin == 3))) fin + 1 else if (x == 13) 1 else 0
                    }
                    val buf = ByteArray(32 * 1024)
                    while (g == gen) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            CamFile.append(buf, n)
                            recibido += n
                        }
                        if (System.currentTimeMillis() - ultimo > OCIOSO_MS) {
                            DebugLog.add("CAMARA-TV: la TV dejó de pedir; se apaga")
                            if (g == gen) stopYTv()
                            return
                        }
                    }
                }
                intentos = 40
            } catch (e: Exception) {
                if (recibido > 0L) break            // se cortó con datos: no se reintenta
                intentos++
                try { Thread.sleep(500) } catch (x: InterruptedException) { return }
            }
        }
        if (g == gen && recibido == 0L) DebugLog.add("CAMARA-TV: libvlc no entregó datos por el puerto local")
        else if (g == gen) DebugLog.add("CAMARA-TV: se cortó la señal de la cámara ($recibido bytes)")
        if (g == gen) stop()
    }

    @Synchronized
    fun stop() {
        gen++
        camId = null
        soltar()
        CamFile.reset()
    }

    fun stopYTv() {
        val estaba = camId != null
        stop()
        if (estaba) Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true; start() }
    }

    /** Prepara la cámara y le manda a la TV la dirección (mismo camino que un canal en vivo, R15). [listo] se llama desde un hilo de fondo con el mensaje. */
    fun send(ctx: Context, c: Cameras.Cam, listo: (String) -> Unit) {
        Thread {
            val tv = TvController.tvIp
            val phone = try { CastvNet.localIpAddress(tv) } catch (e: Exception) { null }
            if (tv == null || phone == null) {
                listo("⚠️ No hay TV elegida o no se encontró la IP del teléfono (Más › Elegir TV)")
                return@Thread
            }
            try {
                begin(ctx, c)
            } catch (e: Throwable) {
                DebugLog.add("CAMARA-TV preparar: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
                stop()
                listo("No se pudo preparar la cámara para la TV")
                return@Thread
            }
            if (!CamFile.waitData(15000L)) {
                stop()
                listo("La cámara no entregó imagen. Revisa que responda en el directo y vuelve a probar.")
                return@Thread
            }
            envios++
            val url = TvSend.camUrl(phone, envios)
            DebugLog.add("CAMARA-TV: enviando $url a la TV $tv")
            val ok = TvController.setUriAndPlay(url, c.name, "video/mp2t", false)
            if (ok) {
                tocar()
                listo("📺 Cámara en la TV (puede tardar unos segundos)")
            } else {
                stop()
                listo("❌ La TV no aceptó la cámara. Mira el /log (CAMARA-TV y SOAP).")
            }
        }.apply { isDaemon = true; start() }
    }
}
