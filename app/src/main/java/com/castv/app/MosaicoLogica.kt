package com.castv.app

/** [MOSAICO-41] Reparto de los cuadros del mosaico; sin Android, con pruebas. */
object MosaicoLogica {
    const val MINIMO = 2
    const val MAXIMO = 4

    /** [columnas, filas] para [n] canales: 2 van lado a lado; 3 y 4 en cuadrícula de 2 × 2. */
    fun rejilla(n: Int): IntArray = if (n <= 2) intArrayOf(2, 1) else intArrayOf(2, 2)

    /** [izquierda, arriba, ancho, alto] del cuadro [i] en una pantalla [w] × [h]; el ampliado la llena. */
    fun cuadro(i: Int, n: Int, w: Int, h: Int, ampliado: Int): IntArray {
        if (i == ampliado) return intArrayOf(0, 0, w, h)
        val (cols, filas) = rejilla(n).let { it[0] to it[1] }
        val cw = w / cols
        val ch = h / filas
        return intArrayOf((i % cols) * cw, (i / cols) * ch, cw, ch)
    }
}
