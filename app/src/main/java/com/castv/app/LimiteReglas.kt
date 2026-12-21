package com.castv.app

/** [LIMITE-1] Reglas puras del límite por perfil. */
object LimiteReglas {
    const val LIBRE = 0
    const val TIEMPO = 1
    const val DORMIR = 2
    const val DESPERTAR = 6 * 60   // la hora de dormir dura hasta las 06:00

    /** [corte] y [ahora] en minutos desde las 0:00; [corte] -1 = sin hora. [minutos] 0 = sin límite. */
    fun motivo(minutos: Int, usadoSeg: Int, corte: Int, ahora: Int): Int = when {
        dormido(corte, ahora) -> DORMIR
        minutos > 0 && usadoSeg >= minutos * 60 -> TIEMPO
        else -> LIBRE
    }

    fun dormido(corte: Int, ahora: Int): Boolean = when {
        corte < 0 -> false
        corte >= DESPERTAR -> ahora >= corte || ahora < DESPERTAR
        else -> ahora >= corte && ahora < DESPERTAR
    }
}
