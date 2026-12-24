package com.castv.app

/** [CANAL-LENTO-1] Decide con los últimos 10 fragmentos medidos: 3 o más lentos marcan el canal; ninguno lo desmarca. */
class CanalLento {
    private val ultimos = ArrayDeque<Boolean>()

    /** Devuelve true (marcar), false (quitar la marca) o null (todavía no cambia nada). */
    fun medir(lento: Boolean): Boolean? {
        ultimos.addLast(lento)
        if (ultimos.size > 10) ultimos.removeFirst()
        val lentos = ultimos.count { it }
        return when {
            lentos >= 3 -> true
            lentos == 0 && ultimos.size == 10 -> false
            else -> null
        }
    }
}
