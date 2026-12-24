package com.castv.app

import android.content.Context
import org.libtorrent4j.AlertListener
import org.libtorrent4j.alerts.AddTorrentAlert
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [MAGNET-53] Un torrent a la vez: se baja el video elegido y el servidor lo entrega mientras llega. */
object TorrentStream {
    class Video(val indice: Int, val nombre: String, val bytes: Long)

    class Archivo(val clave: String, val nombre: String, val mime: String, val total: Long,
                  val inicio: Long, val largoPieza: Int, val fichero: File, val mango: TorrentHandle) {
        @Volatile var vivo = true

        fun piezaDe(pos: Long): Int = TorrentLogica.pieza(inicio, pos, largoPieza)

        fun tiene(pos: Long): Boolean = synchronized(TorrentStream) { vivo && mango.havePiece(piezaDe(pos)) }

        /** Pide con prisa las piezas desde [pos] (unos 8 MB, al menos 3). */
        fun pedir(pos: Long): Unit = synchronized(TorrentStream) {
            if (!vivo) return
            val primera = piezaDe(pos)
            val ultima = piezaDe(total - 1)
            val cuantas = maxOf(3, 8 * 1024 * 1024 / largoPieza)
            for (i in 0 until cuantas) if (primera + i <= ultima) mango.setPieceDeadline(primera + i, 1000 + i * 500)
        }
    }

    private var sesion: SessionManager? = null
    private var info: TorrentInfo? = null
    @Volatile var actual: Archivo? = null
        private set

    private fun carpeta(c: Context) = File(c.cacheDir, "torrent")

    /** Busca los datos del magnet (tarda; llamar fuera del hilo de la pantalla). Devuelve sus videos. */
    fun abrir(c: Context, magnet: String): List<Video> {
        parar(c)
        val s = SessionManager()
        synchronized(this) { sesion = s }
        s.start()
        val tmp = File(carpeta(c), "meta").apply { mkdirs() }
        val datos = s.fetchMagnet(magnet, 90, tmp) ?: throw IOException("Sin respuesta: puede que nadie lo comparta ahora")
        val ti = TorrentInfo.bdecode(datos)
        synchronized(this) { if (sesion !== s) throw IOException("Cancelado"); info = ti }
        val archivos = ti.files()
        return (0 until archivos.numFiles())
            .map { Video(it, archivos.fileName(it), archivos.fileSize(it)) }
            .filter { TorrentLogica.mime(it.nombre) != null && it.bytes > 0 }
            .sortedByDescending { it.bytes }
    }

    /** Empieza a bajar solo el video elegido. */
    fun empezar(c: Context, v: Video): Archivo {
        val s = synchronized(this) { sesion } ?: throw IOException("Cancelado")
        val ti = synchronized(this) { info } ?: throw IOException("Cancelado")
        val destino = File(carpeta(c), "datos").apply { mkdirs() }
        if (destino.usableSpace < v.bytes + 300L * 1024 * 1024) throw IOException("No hay espacio libre suficiente en el teléfono")
        val prioridades = Array(ti.numFiles()) { if (it == v.indice) Priority.DEFAULT else Priority.IGNORE }
        // El mango llega en el aviso «torrent añadido»: así no hay que buscarlo por su huella
        val llegada = CountDownLatch(1)
        var mango: TorrentHandle? = null
        val oyente = object : AlertListener {
            override fun types(): IntArray? = null
            override fun alert(alert: Alert<*>) {
                if (alert is AddTorrentAlert) {
                    mango = alert.handle()
                    llegada.countDown()
                }
            }
        }
        s.addListener(oyente)
        try {
            s.download(ti, destino, null, prioridades, null, org.libtorrent4j.swig.torrent_flags_t())
            llegada.await(10, TimeUnit.SECONDS)
        } finally { s.removeListener(oyente) }
        val m = mango ?: throw IOException("No se pudo empezar la descarga")
        m.resume()
        val archivos = ti.files()
        val a = Archivo(UUID.randomUUID().toString().replace("-", ""), v.nombre, TorrentLogica.mime(v.nombre)!!, v.bytes,
            archivos.fileOffset(v.indice), ti.pieceLength(), File(archivos.filePath(v.indice, destino.absolutePath)), m)
        a.pedir(0)
        a.pedir(maxOf(0L, a.total - 2 * 1024 * 1024))   // en muchos MP4 el índice está al final
        synchronized(this) { actual = a }
        return a
    }

    /** Porcentaje del arranque (primeros 8 MB y últimos 2 MB) y velocidad en KB/s. */
    fun arranque(a: Archivo): Pair<Int, Long> {
        val puntos = LinkedHashSet<Long>()
        var p = 0L
        while (p < minOf(a.total, 8L * 1024 * 1024)) { puntos.add(p); p += a.largoPieza }
        puntos.add(maxOf(0L, a.total - 2 * 1024 * 1024))
        puntos.add(a.total - 1)
        val listas = puntos.count { a.tiene(it) }
        val kbs = (synchronized(this) { sesion }?.downloadRate() ?: 0L) / 1024
        return listas * 100 / puntos.size to kbs
    }

    /** Lee [desde]..[hasta] esperando a que llegue cada pieza. */
    fun flujo(a: Archivo, desde: Long, hasta: Long): InputStream = object : InputStream() {
        private var pos = desde
        private var lector: RandomAccessFile? = null
        private var pedida = -1

        override fun read(): Int {
            val b = ByteArray(1)
            return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos > hasta) return -1
            val pieza = a.piezaDe(pos)
            if (pieza != pedida) { a.pedir(pos); pedida = pieza }
            var vueltas = 0
            while (!a.tiene(pos) || !a.fichero.exists()) {
                if (!a.vivo) throw IOException("Torrent detenido")
                if (++vueltas > 600) throw IOException("La pieza no llega")   // 2 minutos
                Thread.sleep(200)
            }
            val r = lector ?: RandomAccessFile(a.fichero, "r").also { lector = it }
            r.seek(pos)
            val max = minOf(len.toLong(), hasta - pos + 1,
                TorrentLogica.hastaFinDePieza(a.inicio, pos, a.largoPieza).toLong()).toInt()
            val n = r.read(b, off, max)
            if (n > 0) pos += n
            return n
        }

        override fun close() { lector?.close() }
    }

    /** Detiene la descarga y lo compartido, y borra lo bajado. */
    fun parar(c: Context) {
        val s: SessionManager?
        synchronized(this) {
            actual?.vivo = false
            actual = null
            info = null
            s = sesion
            sesion = null
        }
        val dir = carpeta(c.applicationContext)
        try { s?.stop() } catch (e: Exception) { DebugLog.err("MAGNET-53 parar", e) }
        dir.deleteRecursively()
    }
}
