package com.castv.app

/**
 * [CAMARAS-ALERTA-2a] Zona y horario de la vigilancia de cámaras. Sin Android, para probarlo en TESTS-1.
 * [CAMARAS-ALERTA-2b] Modo «solo persona o vehículo» y elección de lo que cuenta entre lo que ve el detector.
 */
object AlertaReglas {
    val zonas = arrayOf("Toda la imagen", "Solo arriba", "Solo abajo", "Solo izquierda", "Solo derecha", "Solo el centro")

    /** [CAMARAS-ALERTA-2b] 0 = cualquier movimiento (como antes), 1 = solo si el detector ve persona o vehículo. */
    val modos = arrayOf("Cualquier movimiento", "Solo persona o vehículo (prueba)")

    val sensibilidades = arrayOf("Sensibilidad baja", "Sensibilidad media", "Sensibilidad alta")

    /** [VIGILAR-RECORDAR-1] La última elección de una cámara, como «sens|modo|zona|desde|hasta». */
    fun codificar(sens: Int, modo: Int, zona: Int, desde: Int, hasta: Int): String = "$sens|$modo|$zona|$desde|$hasta"

    /** [VIGILAR-RECORDAR-1] Lo contrario de [codificar]; null si falta, está mal escrito o algo queda fuera de rango. */
    fun decodificar(txt: String?): IntArray? {
        if (txt.isNullOrBlank()) return null
        val p = txt.split("|")
        if (p.size != 5) return null
        val v = IntArray(5)
        for (i in 0 until 5) v[i] = p[i].trim().toIntOrNull() ?: return null
        if (v[0] !in sensibilidades.indices || v[1] !in modos.indices || v[2] !in zonas.indices) return null
        if (v[3] !in 0..1439 || v[4] !in 0..1439) return null
        return v
    }

    private fun horaTexto(min: Int): String = (min / 60).toString().padStart(2, '0') + ":" + (min % 60).toString().padStart(2, '0')

    /** [VIGILAR-RECORDAR-1] Una línea con lo que se recuerda, para mostrarla antes de reutilizarla. */
    fun resumen(v: IntArray): String =
        sensibilidades[v[0]] + " · " + modos[v[1]] + " · " + zonas[v[2]] + " · " +
            (if (v[3] == v[4]) "Siempre" else horaTexto(v[3]) + " a " + horaTexto(v[4]))

    /** Clases del modelo COCO SSD (numeración del modelo, 0 = persona): persona, bicicleta, coche, moto, autobús y camión. */
    fun esBlanco(clase: Int): Boolean = clase == 0 || clase == 1 || clase == 2 || clase == 3 || clase == 5 || clase == 7

    fun etiqueta(clase: Int): String = when (clase) {
        0 -> "Persona"
        1 -> "Bicicleta"
        2 -> "Coche"
        3 -> "Moto"
        5 -> "Autobús"
        7 -> "Camión"
        else -> "Movimiento"
    }

    /**
     * De lo que ve el detector (clases, puntajes 0 a 1 y cajas [ymin, xmin, ymax, xmax] normalizadas), devuelve la clase
     * de mayor puntaje que sea persona o vehículo, llegue al [minimo] y tenga el centro de su caja dentro de la [zona].
     * -1 si no hay ninguna. Un puntaje que no sea número no cuenta.
     */
    fun mejorBlanco(clases: FloatArray, puntos: FloatArray, cajas: Array<FloatArray>, n: Int,
                    minimo: Float, zona: Int, cols: Int, filas: Int): Int {
        var mejor = -1
        var mejorP = 0f
        for (i in 0 until minOf(n, clases.size, puntos.size, cajas.size)) {
            val c = clases[i].toInt()
            val p = puntos[i]
            if (!esBlanco(c) || !(p >= minimo) || p <= mejorP) continue
            val b = cajas[i]
            if (b.size < 4) continue
            val cy = ((b[0] + b[2]) / 2f).coerceIn(0f, 0.999f)
            val cx = ((b[1] + b[3]) / 2f).coerceIn(0f, 0.999f)
            if (!enZona(zona, (cx * cols).toInt(), (cy * filas).toInt(), cols, filas)) continue
            mejor = c
            mejorP = p
        }
        return mejor
    }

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
