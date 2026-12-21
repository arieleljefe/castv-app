package com.castv.app

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/** [PAUSA-VIVO-40a] Búfer circular del canal en vivo: en memoria (16 MB) o en un archivo temporal. */
class Anillo(val cap: Int, private val archivo: File?, val esperaMs: Long) {
    private val mem = if (archivo == null) ByteArray(cap) else null
    private var disco = archivo?.let { RandomAccessFile(it, "rw") }

    @Synchronized fun put(p: Int, de: ByteArray, off: Int, n: Int) {
        if (mem != null) System.arraycopy(de, off, mem, p, n)
        else disco?.let { it.seek(p.toLong()); it.write(de, off, n) }
    }

    operator fun set(p: Int, v: Byte) = put(p, byteArrayOf(v), 0, 1)

    @Synchronized fun get(p: Int, a: ByteArray, off: Int, n: Int) {
        val d = disco
        if (mem != null) System.arraycopy(mem, p, a, off, n)
        else if (d != null) { d.seek(p.toLong()); d.readFully(a, off, n) }
        else a.fill(-1, off, off + n)
    }

    @Synchronized fun cerrar() {
        try { disco?.close() } catch (_: Exception) {}
        disco = null
        archivo?.delete()
    }

    companion object {
        private const val MEMORIA = 16 * 1024 * 1024
        val OPCIONES = listOf(0, 5, 10, 30)
        @Volatile private var carpeta: File? = null
        @Volatile private var minutos = 0

        private fun prefs(c: Context) = c.getSharedPreferences("castv", Context.MODE_PRIVATE)
        fun elegidos(c: Context) = prefs(c).getInt("vivo_min", 0)
        fun elegir(c: Context, m: Int) = prefs(c).edit().putInt("vivo_min", m).apply()

        fun preparar(c: Context) {
            minutos = elegidos(c)
            carpeta = File(c.cacheDir, "vivo").apply { mkdirs() }
            // restos de una sesión cerrada de golpe
            carpeta?.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000L }?.forEach { it.delete() }
        }

        /** Unos 30 MB por minuto (4 Mbit/s). Sin espacio de sobra, se queda en memoria. */
        fun nuevo(): Anillo {
            val dir = carpeta
            val bytes = minutos * 30 * 1024 * 1024
            if (dir != null && bytes > 0 && dir.usableSpace > bytes + 500L * 1024 * 1024) {
                try {
                    return Anillo(bytes, File.createTempFile("vivo", ".ts", dir), minutos * 60_000L)
                } catch (e: Exception) { DebugLog.add("  LIVE2 sin búfer en disco: ${e.javaClass.simpleName}") }
            }
            return Anillo(MEMORIA, null, 180_000L)
        }
    }
}
