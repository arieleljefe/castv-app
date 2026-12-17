package com.castv.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * [SUBS-AUTO-1] Ajusta solo el retraso de los subtítulos: compara dónde hay voz o sonido en el audio con dónde hay
 * frases, probando de −60 a +60 s de 0,1 en 0,1. Todo en el teléfono. Si no está claro, no cambia nada.
 */
object SubsAjuste {

    private const val PASO_MS = 100
    private const val MUESTRAS = 1600          // 0,1 s a 16 kHz
    private const val MAX_PASOS = 600          // ±60 s
    private const val LEJOS = 30               // 3 s: otro pico, no el mismo

    @Volatile var ocupado = false
        private set

    /** [env] es el volumen cada 0,1 s. Devuelve el retraso en ms (positivo = las frases deben salir más tarde) o null. */
    fun buscar(env: FloatArray, inicios: IntArray, fines: IntArray): Int? {
        val n = env.size
        if (n < 300 || inicios.size < 10 || inicios.size != fines.size) return null
        var suma = 0.0
        for (v in env) suma += v
        val media = suma / n
        var var2 = 0.0
        for (v in env) var2 += (v - media) * (v - media)
        if (var2 / n < 1e-6) return null
        val e = FloatArray(n) { (env[it] - media).toFloat() }

        val marca = BooleanArray(n)
        for (k in inicios.indices) {
            var i = maxOf(0, inicios[k] / PASO_MS)
            val f = minOf(n - 1, fines[k] / PASO_MS)
            while (i <= f) { marca[i] = true; i++ }
        }
        val con = (0 until n).filter { marca[it] }.toIntArray()
        if (con.size < 100) return null

        val notas = DoubleArray(2 * MAX_PASOS + 1) { Double.NaN }
        for (l in -MAX_PASOS..MAX_PASOS) {
            var s = 0.0
            var c = 0
            for (i in con) {
                val t = i + l
                if (t in 0 until n) { s += e[t]; c++ }
            }
            if (c >= con.size / 2) notas[l + MAX_PASOS] = s / sqrt(c.toDouble())
        }
        val buenas = notas.indices.filter { !notas[it].isNaN() }
        if (buenas.isEmpty()) return null
        val mejor = buenas.maxByOrNull { notas[it] } ?: return null
        val m = buenas.sumOf { notas[it] } / buenas.size
        val desv = sqrt(buenas.sumOf { (notas[it] - m) * (notas[it] - m) } / buenas.size)
        val alto = notas[mejor] - m
        if (desv <= 0.0 || alto / desv < 3.5) return null
        val otro = buenas.filter { it < mejor - LEJOS || it > mejor + LEJOS }.maxOfOrNull { notas[it] - m } ?: 0.0
        if (otro > alto * 0.85) return null
        return (mejor - MAX_PASOS) * PASO_MS
    }

    /** Volumen (logarítmico) cada 0,1 s de un PCM mono de 16 bits; se quitan los graves para pesar más la voz. */
    private fun envolvente(pcm: File): FloatArray {
        val n = (pcm.length() / 2 / MUESTRAS).toInt()
        val out = FloatArray(n)
        val buf = ByteArray(MUESTRAS * 2)
        var antes = 0
        FileInputStream(pcm).use { ins ->
            for (k in 0 until n) {
                var total = 0
                while (total < buf.size) {
                    val r = ins.read(buf, total, buf.size - total)
                    if (r < 0) break
                    total += r
                }
                var suma = 0.0
                for (i in 0 until total / 2) {
                    val v = (buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)
                    val d = (v - antes).toDouble()
                    antes = v
                    suma += d * d
                }
                out[k] = ln(1.0 + suma / MUESTRAS).toFloat()
            }
        }
        return out
    }

    /** En un hilo de fondo. [listo] recibe el retraso en ms, o null con el motivo. */
    @Synchronized
    fun empezar(ctx: Context, uri: Uri, inicios: IntArray, fines: IntArray, listo: (Int?, String) -> Unit): Boolean {
        if (ocupado) return false
        ocupado = true
        val app = ctx.applicationContext
        Thread {
            val pcm = File(app.cacheDir, "subs_ajuste.pcm")
            var ms: Int? = null
            var motivo = "No está claro: ajusta el retraso a mano"
            try {
                val ex = AudioExtractor.extract(app, uri, pcm, { _ -> }, { false })
                if (ex.ok) ms = buscar(envolvente(pcm), inicios, fines) else motivo = ex.message
            } catch (x: Throwable) {
                DebugLog.add("SUBS-AUTO: " + x.javaClass.simpleName)
                motivo = "No se pudo analizar el audio"
            } finally {
                try { pcm.delete() } catch (x: Exception) { }
                ocupado = false
            }
            listo(ms, motivo)
        }.start()
        return true
    }
}
