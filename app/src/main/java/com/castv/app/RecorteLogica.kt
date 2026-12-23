package com.castv.app

/** [CLIPS-47b] Camino de la cámara para el recorte vertical. Las posiciones van de 0 (izquierda) a 1 (derecha). */
object RecorteLogica {
    private const val ZONA_QUIETA = 0.08f   // movimientos menores no mueven el encuadre
    private const val PASO_MAX = 0.10f      // lo más que avanza entre dos muestras

    /**
     * [vistos] = dónde está la acción en cada muestra (null = no se sabe). [ancho] = parte del ancho que se conserva.
     * Devuelve el centro del encuadre en cada muestra, sin salirse de la imagen.
     */
    fun camino(vistos: List<Float?>, ancho: Float): FloatArray {
        val min = ancho / 2
        val max = 1 - ancho / 2
        var objetivo = vistos.firstOrNull { it != null } ?: 0.5f
        var camara = objetivo.coerceIn(min, max)
        return FloatArray(vistos.size) { i ->
            vistos[i]?.let { objetivo = it }
            val falta = objetivo.coerceIn(min, max) - camara
            if (kotlin.math.abs(falta) > ZONA_QUIETA) camara += falta.coerceIn(-PASO_MAX, PASO_MAX)
            camara
        }
    }

    /** Centro en el segundo [seg], interpolando entre muestras separadas [paso] segundos. */
    fun en(camino: FloatArray, seg: Float, paso: Float): Float {
        if (camino.isEmpty()) return 0.5f
        val p = (seg / paso).coerceIn(0f, (camino.size - 1).toFloat())
        val i = p.toInt()
        val j = minOf(i + 1, camino.size - 1)
        return camino[i] + (camino[j] - camino[i]) * (p - i)
    }
}
