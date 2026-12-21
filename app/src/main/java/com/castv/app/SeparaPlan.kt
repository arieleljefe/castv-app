package com.castv.app

/** Reparte una canción en trozos que se solapan, para que no se noten las uniones. */
class SeparaPlan(val trozo: Int, val margen: Int) {
    val util = trozo - 2 * margen

    fun veces(total: Int) = (total + util - 1) / util

    /** Primera muestra que entra en el trozo k (puede caer antes del inicio). */
    fun desde(k: Int) = k * util - margen

    fun cortar(x: FloatArray, k: Int) = FloatArray(trozo) {
        val p = desde(k) + it
        if (p >= 0 && p < x.size) x[p] else 0f
    }

    /** Copia en destino solo la parte central del trozo k. */
    fun pegar(salida: FloatArray, k: Int, destino: FloatArray) {
        val inicio = k * util
        val n = minOf(util, destino.size - inicio)
        if (n > 0) salida.copyInto(destino, inicio, margen, margen + n)
    }
}
