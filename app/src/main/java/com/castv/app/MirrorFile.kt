package com.castv.app

import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** [ESPEJO-4] La pantalla duplicada como un «archivo» con posiciones fijas, para TV de perfil clásico (Hisense/Vidaa).
 *  Esas TV piden el video por Range y saltan de una posición a otra (lo vimos en el `/log` con ESPEJO-2): si en cada posición
 *  se entrega lo que se está emitiendo «ahora», los trozos no encajan. Aquí todo lo emitido se guarda en un buffer circular
 *  con su posición absoluta (como `LiveHub` en los canales en vivo) y cada Range recibe exactamente los bytes de esa posición.
 *  La posición 0 es el primer fotograma clave (lleva PAT y PMT) que llegue después de la primera petición de la TV.
 *  Lo que cae fuera del buffer se rellena con paquetes TS nulos. */
internal object MirrorFile {
    private const val CAP = 12 * 1024 * 1024      // bytes que se conservan atrás
    private const val LOOK = 4L * 1024 * 1024     // cuánto se adelanta a lo emitido (se espera a que llegue)

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private var ring: ByteArray? = null
    private var head = 0L          // bytes emitidos hasta ahora
    private var started = false    // ya pasó el primer fotograma clave
    private var ended = false

    /** Enciende el buffer (la primera petición de la TV en modo archivo) y pide un fotograma clave. */
    fun enable() {
        lock.lock()
        try {
            if (ring == null) { ring = ByteArray(CAP); head = 0L; started = false; ended = false }
        } finally { lock.unlock() }
        ScreenMirror.requestKeyFrame()
    }

    /** Lo llama [MirrorService] con cada trozo empaquetado; no hace nada si el buffer no está encendido. */
    fun append(chunk: ByteArray, key: Boolean) {
        lock.lock()
        try {
            val r = ring ?: return
            if (!started) { if (!key) return; started = true }
            var o = 0
            while (o < chunk.size) {
                val p = ((head + o) % CAP).toInt()
                val c = minOf(chunk.size - o, CAP - p)
                System.arraycopy(chunk, o, r, p, c)
                o += c
            }
            head += chunk.size
            cond.signalAll()
        } finally { lock.unlock() }
    }

    /** Al detener la duplicación: se vacía y se avisa a las conexiones que esperan datos. */
    fun reset() {
        lock.lock()
        try {
            ring = null; head = 0L; started = false; ended = true
            cond.signalAll()
        } finally { lock.unlock() }
    }

    fun window(): String {
        lock.lock()
        try { return "${maxOf(0L, head - CAP)}-$head" } finally { lock.unlock() }
    }

    /** Copia hasta [len] bytes de la posición [pos]. Devuelve los bytes copiados, -1 si terminó o -2 si [pos] está fuera del buffer. */
    fun readAt(pos: Long, b: ByteArray, off: Int, len: Int): Int {
        lock.lock()
        try {
            var waited = 0
            while (waited < 30) {                    // 30 x 0,5 s = 15 s sin datos nuevos: se cierra esta conexión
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

/** [ESPEJO-4] Lo que lee el servidor para un Range del espejo en modo archivo: bytes reales del buffer o, fuera de él, paquetes TS nulos. */
internal class MirrorFileStream(private var pos: Long, private var remaining: Long) : InputStream() {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (remaining <= 0 || !ScreenMirror.active) return -1
        val want = minOf(len.toLong(), remaining).toInt()
        var n = MirrorFile.readAt(pos, b, off, want)
        if (n == -2) {
            n = want                                   // fuera del buffer: relleno de paquetes nulos (PID 0x1FFF)
            for (i in 0 until n) {
                val v = when (((pos + i) % 188).toInt()) { 0 -> 0x47; 1 -> 0x1F; 3 -> 0x10; else -> 0xFF }
                b[off + i] = v.toByte()
            }
        }
        if (n <= 0) return -1
        pos += n
        remaining -= n
        return n
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n <= 0) -1 else (one[0].toInt() and 0xff)
    }
}
