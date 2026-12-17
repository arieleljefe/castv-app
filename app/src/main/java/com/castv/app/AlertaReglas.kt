package com.castv.app

/** [CAMARAS-ALERTA-2a] Zona y horario de la vigilancia de cámaras. Sin Android, para probarlo en TESTS-1. */
object AlertaReglas {
    val zonas = arrayOf("Toda la imagen", "Solo arriba", "Solo abajo", "Solo izquierda", "Solo derecha", "Solo el centro")

    /** ¿La casilla (x, y) de una cuadrícula cols × filas entra en la zona? */
    fun enZona(zona: Int, x: Int, y: Int, cols: Int, filas: Int): Boolean = when (zona) {
        1 -> y < filas / 2
        2 -> y >= filas / 2
        3 -> x < cols / 2
        4 -> x >= cols / 2
        5 -> x >= cols / 4 && x < cols - cols / 4 && y >= filas / 4 && y < filas - filas / 4
        else -> true
    }

    /** Minutos desde las 00:00. Si [desde] es igual a [hasta], siempre; si es mayor, cruza la medianoche. */
    fun enHorario(ahora: Int, desde: Int, hasta: Int): Boolean = when {
        desde == hasta -> true
        desde < hasta -> ahora >= desde && ahora < hasta
        else -> ahora >= desde || ahora < hasta
    }
}
