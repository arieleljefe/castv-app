package com.castv.app

import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** [ROKU-RECEPTOR-5] La pantalla duplicada como lista HLS en vivo, para el receptor CASTV del Roku (que no reproduce un TS continuo).
 *  Toma los mismos trozos TS que [MirrorTs] ya entrega a [MirrorHub] y [MirrorFile] y los corta en segmentos: cada segmento empieza
 *  en un fotograma clave (lleva PAT y PMT) y dura cerca de 1 s (el codificador pide un clave por segundo). Se guardan los últimos
 *  segmentos en memoria y la lista es una ventana móvil sin cierre. Solo está encendido mientras alguien pide la lista: si nadie la
 *  pide en 30 s se apaga solo; no toca el camino TS de las demás TV. */
internal object MirrorHls {
    private const val KEEP = 8                 // segmentos que se conservan en memoria
    private const val WINDOW = 5               // segmentos que muestra la lista
    private const val START_SEGS = 3           // segmentos que deben existir antes de dar la lista (el Roku arranca cerca del final)
    private const val MIN_SEG_MS = 700L        // un clave extra antes de este tiempo no corta el segmento
    private const val MAX_SEG_BYTES = 6 * 1024 * 1024
    private const val IDLE_OFF_MS = 30_000L
    private const val WAIT_LIST_MS = 8_000L
    private const val WAIT_SEG_MS = 5_000L

    class Seg(val seq: Long, val data: ByteArray, val durMs: Long, val closedAt: Long)

    private val lock = ReentrantLock()
    private val cond = lock.newCondition()
    private val segs = ArrayList<Seg>()
    private val cur = ByteArrayOutputStream()
    private var on = false
    private var started = false
    private var curStart = 0L
    private var nextSeq = 0L
    private var enabledAt = 0L
    private var lastReq = 0L
    private var lastKeyAsk = 0L
    private var trozosVistos = 0L   // para el /log: cuántos trozos y claves llegaron desde que se encendió
    private var clavesVistas = 0L
    private var listasServidas = 0
    private var segServidos = 0

    private fun now(): Long = System.nanoTime() / 1_000_000L

    private fun limpiarLocked() {
        segs.clear()
        cur.reset()
        started = false
    }

    /** Texto de la lista HLS en vivo para una ventana de segmentos (número, duración en ms). Sin `ENDLIST`: es un directo. */
    internal fun listaTexto(ventana: List<Pair<Long, Long>>): String {
        val mayor = ventana.maxOfOrNull { it.second } ?: 0L
        val objetivo = maxOf(2, Math.ceil(mayor / 1000.0).toInt())
        val sb = StringBuilder()
        sb.append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:").append(objetivo).append('\n')
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(ventana.firstOrNull()?.first ?: 0L).append('\n')
        for ((n, d) in ventana) {
            sb.append("#EXTINF:").append(String.format(Locale.US, "%.3f", d / 1000.0)).append(",\n")
            sb.append("seg/").append(n).append(".ts\n")
        }
        return sb.toString()
    }

    /** Enciende el corte en segmentos (la primera petición de la lista) y pide un fotograma clave. */
    fun enable() {
        var nuevo = false
        lock.lock()
        try {
            lastReq = now()
            if (!on) {
                on = true
                nuevo = true
                limpiarLocked()
                enabledAt = lastReq
                lastKeyAsk = lastReq
                trozosVistos = 0L
                clavesVistas = 0L
                listasServidas = 0
                segServidos = 0
            }
        } finally { lock.unlock() }
        if (nuevo) ScreenMirror.requestKeyFrame()
    }

    /** Anota que alguien sigue pidiendo la lista o un segmento. */
    fun touch() {
        lock.lock()
        try { lastReq = now() } finally { lock.unlock() }
    }

    /** Lo llama [MirrorService] con cada trozo empaquetado; no hace nada si el corte no está encendido. */
    fun append(chunk: ByteArray, key: Boolean) {
        var pedirClave = false
        lock.lock()
        try {
            if (!on) return
            val t = now()
            if (t - lastReq > IDLE_OFF_MS) {
                on = false
                limpiarLocked()
                DebugLog.add("  ESPEJO-HLS: nadie pidió la lista en 30 s; se apaga el corte en segmentos")
                return
            }
            trozosVistos++
            if (key) {
                clavesVistas++
                if (started && cur.size() > 0 && t - curStart >= MIN_SEG_MS) {
                    segs.add(Seg(nextSeq++, cur.toByteArray(), t - curStart, t))
                    while (segs.size > KEEP) segs.removeAt(0)
                    cur.reset()
                    curStart = t
                    cond.signalAll()
                }
                if (!started) { started = true; curStart = t }
            }
            // [ROKU-RECEPTOR-5b] el codificador cuenta sus claves en fotogramas, no en segundos: con la pantalla casi quieta salían cada 3 s o más y la lista no llegaba a 3 segmentos.
            // Aquí se pide un clave cada ~1 s (el audio sigue llegando aunque el video se detenga), así que los segmentos duran ~1 s
            if (t - lastKeyAsk >= 1000L && (!started || t - curStart >= 1000L)) { lastKeyAsk = t; pedirClave = true }
            if (started) {
                cur.write(chunk)
                if (cur.size() > MAX_SEG_BYTES) {   // sin fotograma clave en mucho tiempo: se descarta y se pide otro
                    cur.reset()
                    started = false
                    pedirClave = true
                }
            }
        } finally { lock.unlock() }
        if (pedirClave) ScreenMirror.requestKeyFrame()
    }

    /** La lista HLS en vivo. Espera hasta 8 s a que haya [START_SEGS] segmentos; null si no llegaron (o si ya no se duplica la pantalla). */
    fun playlist(): String? {
        enable()
        val limite = now() + WAIT_LIST_MS
        lock.lock()
        try {
            var visto = nextSeq
            var cambio = now()
            while (on && ScreenMirror.active && segs.size < START_SEGS && now() < limite && !(segs.size >= 2 && now() - enabledAt > 5000L)) {
                cond.await(500, TimeUnit.MILLISECONDS)
                if (nextSeq != visto) { visto = nextSeq; cambio = now() }
                else if (now() - cambio > 3000) { cambio = now(); ScreenMirror.requestKeyFrame() }
            }
            if (!on || !ScreenMirror.active || segs.size < 2) {   // [ROKU-RECEPTOR-5b] con 5 s y 2 segmentos ya se da la lista
                DebugLog.add("  ESPEJO-HLS: la lista no tuvo segmentos a tiempo (hay ${segs.size}; llegaron $trozosVistos trozos y $clavesVistas claves)")
                return null
            }
            val t = now()
            if (t - segs[segs.size - 1].closedAt > 3000) ScreenMirror.requestKeyFrame()
            val ventana = segs.takeLast(WINDOW).map { Pair(it.seq, it.durMs) }
            listasServidas++
            if (listasServidas == 1) DebugLog.add("  ESPEJO-HLS: primera lista a los ${t - enabledAt} ms de encender, ${segs.size} segmentos")
            return listaTexto(ventana)
        } catch (e: InterruptedException) {
            return null
        } finally { lock.unlock() }
    }

    /** El segmento [seq]. Si todavía no existe espera hasta 5 s; null si ya salió de la ventana o no llegó. En el /log: el retraso de entrega, cada tanto. */
    fun segment(seq: Long): Seg? {
        val limite = now() + WAIT_SEG_MS
        lock.lock()
        try {
            while (on && ScreenMirror.active && seq >= nextSeq && now() < limite) cond.await(300, TimeUnit.MILLISECONDS)
            val s = segs.firstOrNull { it.seq == seq }
            if (s != null) {
                segServidos++
                if (segServidos == 1 || segServidos % 20 == 0) {
                    DebugLog.add("  ESPEJO-HLS: segmento ${s.seq} (${s.data.size / 1024} KB, ${s.durMs} ms) pedido ${now() - s.closedAt} ms después de cerrarse")
                }
            } else {
                DebugLog.add("  ESPEJO-HLS: segmento $seq no disponible (ventana ${segs.firstOrNull()?.seq ?: -1} a ${nextSeq - 1})")
            }
            return s
        } catch (e: InterruptedException) {
            return null
        } finally { lock.unlock() }
    }

    /** Al detener la duplicación: se vacía y se avisa a quien espera. */
    fun reset() {
        lock.lock()
        try {
            on = false
            limpiarLocked()
            cond.signalAll()
        } finally { lock.unlock() }
    }
}
