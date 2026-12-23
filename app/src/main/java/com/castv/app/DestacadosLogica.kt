package com.castv.app

/** [CLIPS-47a] Elige los momentos en que el sonido sube claramente sobre lo normal del video. */
object DestacadosLogica {

    data class Clip(val inicio: Int, val fin: Int, val fuerza: Float)   // segundos

    /**
     * [niveles] = volumen de cada segundo. Devuelve hasta [max] tramos de [largo] segundos sin solaparse, en orden de tiempo.
     * El momento fuerte queda hacia el primer tercio del tramo, para que se vea lo que lo provocó.
     */
    fun elegir(niveles: FloatArray, largo: Int, max: Int): List<Clip> {
        val n = niveles.size
        if (n == 0 || largo <= 0) return emptyList()
        val suave = FloatArray(n) { i ->
            val a = maxOf(0, i - 1)
            val b = minOf(n - 1, i + 1)
            var s = 0f
            for (k in a..b) s += niveles[k]
            s / (b - a + 1)
        }
        val normal = maxOf(niveles.sorted()[n / 2], 0.005f)   // mediana, con un piso para videos casi mudos
        val out = ArrayList<Clip>()
        for (p in (0 until n).sortedByDescending { suave[it] }) {
            if (out.size >= max || suave[p] < normal * 1.5f) break
            val inicio = (p - largo / 3).coerceIn(0, maxOf(0, n - largo))
            val fin = minOf(n, inicio + largo)
            if (out.none { inicio < it.fin && fin > it.inicio }) out.add(Clip(inicio, fin, suave[p] / normal))
        }
        return out.sortedBy { it.inicio }
    }
}
