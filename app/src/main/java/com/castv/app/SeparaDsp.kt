package com.castv.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Espectro para separar voz y música (idea 37). nFft = potencia de 2, o 3 por potencia de 2. */
class SeparaDsp(
    val nFft: Int = 6144,
    val hop: Int = 1024,
    val dimF: Int = 2048,
    val dimT: Int = 256
) {
    val trozo = hop * (dimT - 1)
    private val cs = FloatArray(nFft) { cos(2 * PI * it / nFft).toFloat() }
    private val sn = FloatArray(nFft) { (-sin(2 * PI * it / nFft)).toFloat() }
    private val win = FloatArray(nFft) { (0.5 - 0.5 * cos(2 * PI * it / nFft)).toFloat() }
    private val bins = minOf(dimF, nFft / 2 + 1)

    fun fft(re: FloatArray, im: FloatArray, outRe: FloatArray, outIm: FloatArray) =
        rec(re, im, 0, 1, outRe, outIm, 0, nFft)

    private fun rec(re: FloatArray, im: FloatArray, off: Int, paso: Int,
                    oRe: FloatArray, oIm: FloatArray, o: Int, n: Int) {
        val salto = nFft / n
        if (n % 2 != 0) {
            for (k in 0 until n) {
                var a = 0f
                var b = 0f
                for (j in 0 until n) {
                    val w = (k * j % n) * salto
                    val x = re[off + j * paso]
                    val y = im[off + j * paso]
                    a += x * cs[w] - y * sn[w]
                    b += x * sn[w] + y * cs[w]
                }
                oRe[o + k] = a
                oIm[o + k] = b
            }
            return
        }
        val m = n / 2
        rec(re, im, off, paso * 2, oRe, oIm, o, m)
        rec(re, im, off + paso, paso * 2, oRe, oIm, o + m, m)
        for (k in 0 until m) {
            val w = k * salto
            val p = o + k
            val q = p + m
            val a = oRe[q] * cs[w] - oIm[q] * sn[w]
            val b = oRe[q] * sn[w] + oIm[q] * cs[w]
            oRe[q] = oRe[p] - a
            oIm[q] = oIm[p] - b
            oRe[p] += a
            oIm[p] += b
        }
    }

    /** Devuelve [4, dimF, dimT] en plano: izq. real, izq. imag., der. real, der. imag. */
    fun stft(izq: FloatArray, der: FloatArray): FloatArray {
        require(izq.size == trozo && der.size == trozo)
        val out = FloatArray(4 * dimF * dimT)
        val re = FloatArray(nFft)
        val im = FloatArray(nFft)
        val oRe = FloatArray(nFft)
        val oIm = FloatArray(nFft)
        for ((c, x) in listOf(izq, der).withIndex()) {
            for (t in 0 until dimT) {
                for (i in 0 until nFft) {
                    var p = t * hop + i - nFft / 2
                    if (p < 0) p = -p
                    if (p >= trozo) p = 2 * trozo - 2 - p
                    re[i] = x[p] * win[i]
                }
                fft(re, im, oRe, oIm)
                for (f in 0 until bins) {
                    out[(2 * c * dimF + f) * dimT + t] = oRe[f]
                    out[((2 * c + 1) * dimF + f) * dimT + t] = oIm[f]
                }
            }
        }
        return out
    }

    fun istft(s: FloatArray): Pair<FloatArray, FloatArray> {
        val largo = trozo + nFft
        val re = FloatArray(nFft)
        val im = FloatArray(nFft)
        val oRe = FloatArray(nFft)
        val oIm = FloatArray(nFft)
        fun canal(c: Int): FloatArray {
            val suma = FloatArray(largo)
            val peso = FloatArray(largo)
            for (t in 0 until dimT) {
                re.fill(0f)
                im.fill(0f)
                for (f in 0 until bins) {
                    val a = s[(2 * c * dimF + f) * dimT + t]
                    val b = s[((2 * c + 1) * dimF + f) * dimT + t]
                    re[f] = a
                    im[f] = -b
                    if (f > 0 && f < nFft / 2) {
                        re[nFft - f] = a
                        im[nFft - f] = b
                    }
                }
                fft(re, im, oRe, oIm)
                for (i in 0 until nFft) {
                    suma[t * hop + i] += oRe[i] / nFft * win[i]
                    peso[t * hop + i] += win[i] * win[i]
                }
            }
            return FloatArray(trozo) {
                val p = it + nFft / 2
                if (peso[p] > 1e-8f) suma[p] / peso[p] else 0f
            }
        }
        return canal(0) to canal(1)
    }
}
