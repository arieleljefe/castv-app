package com.castv.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/** [SALTAR-39b] Busca el tramo de audio que se repite entre dos videos (PCM mono a 16 kHz). */
object HuellaAudio {
    private const val N = 4096
    private const val PASO = 1024
    private const val VENTANA = 32
    private const val SILENCIO = -1

    class Tramo(val desdeA: Int, val hastaA: Int, val desdeB: Int, val hastaB: Int)

    /** 16 bits por cuadro: cómo cambia la energía entre bandas vecinas de 300 a 3000 Hz. */
    fun huella(x: FloatArray): IntArray {
        if (x.size < N) return IntArray(0)
        val dsp = SeparaDsp(N, PASO, 1, 1)
        val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
        val cortes = IntArray(18) { (77 * 10.0.pow(it / 17.0)).toInt() }
        val re = FloatArray(N)
        val vacio = FloatArray(N)
        val oRe = FloatArray(N)
        val oIm = FloatArray(N)
        var antes = FloatArray(17)
        return IntArray((x.size - N) / PASO + 1) { t ->
            for (i in 0 until N) re[i] = x[t * PASO + i] * win[i]
            dsp.fft(re, vacio, oRe, oIm)
            val e = FloatArray(17) { b ->
                var s = 0f
                for (k in cortes[b] until cortes[b + 1]) s += oRe[k] * oRe[k] + oIm[k] * oIm[k]
                s
            }
            var bits = 0
            for (b in 0 until 16) if (e[b] - e[b + 1] > antes[b] - antes[b + 1]) bits = bits or (1 shl b)
            antes = e
            if (e.sum() < 0.01f) SILENCIO else bits
        }
    }

    /** El tramo parecido más largo, en milisegundos; null si no llega a [minMs]. */
    fun comun(a: IntArray, b: IntArray, minMs: Int = 15_000, maxMs: Int = 180_000): Tramo? {
        var mejor = 0
        var finA = 0
        var salto = 0
        val err = IntArray(VENTANA)
        for (d in -a.size + 1 until b.size) {
            var suma = 0
            var llenos = 0
            var largo = 0
            for (i in maxOf(0, -d) until minOf(a.size, b.size - d)) {
                val x = a[i]
                val y = b[i + d]
                val e = if (x == SILENCIO || y == SILENCIO) 8 else Integer.bitCount(x xor y)
                val p = llenos % VENTANA
                if (llenos >= VENTANA) suma -= err[p]
                err[p] = e
                suma += e
                llenos++
                largo = if (llenos >= VENTANA && suma <= 4 * VENTANA) largo + 1 else 0
                if (largo > mejor) {
                    mejor = largo
                    finA = i
                    salto = d
                }
            }
        }
        val ms = { cuadro: Int -> (cuadro.toLong() * PASO / 16).toInt() }
        if (mejor == 0 || ms(mejor) < minMs || ms(mejor) > maxMs) return null
        val desde = maxOf(finA - mejor + 1 - VENTANA / 2, 0)
        val hasta = finA - VENTANA / 2
        return Tramo(ms(desde), ms(hasta), ms(maxOf(desde + salto, 0)), ms(maxOf(hasta + salto, 0)))
    }
}
