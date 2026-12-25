package com.castv.app

/**
 * [CAMARAS-ALERTA-2a] Zona y horario de la vigilancia de cámaras. Sin Android, para probarlo en TESTS-1.
 * [CAMARAS-ALERTA-2b] Modo «solo persona o vehículo» y elección de lo que cuenta entre lo que ve el detector.
 */
object AlertaReglas {
    val zonas = arrayOf("Toda la imagen", "Solo arriba", "Solo abajo", "Solo izquierda", "Solo derecha", "Solo el centro")

    // [ZONA-DIBUJO-1] Una zona dibujada viaja en el mismo entero que las fijas: BASE + los cuatro bordes en % (0 a 100).
    private const val BASE = 1000
    private const val PASOS = 101
    const val LADO_MINIMO = 10

    /** Entero de una zona dibujada; los bordes van en % de la imagen y cada lado mide al menos [LADO_MINIMO]. */
    fun zonaDibujada(x0: Int, y0: Int, x1: Int, y1: Int): Int {
        val izq = minOf(x0, x1).coerceIn(0, 100 - LADO_MINIMO)
        val arr = minOf(y0, y1).coerceIn(0, 100 - LADO_MINIMO)
        val der = maxOf(x0, x1).coerceIn(izq + LADO_MINIMO, 100)
        val aba = maxOf(y0, y1).coerceIn(arr + LADO_MINIMO, 100)
        return BASE + izq + PASOS * (arr + PASOS * (der + PASOS * aba))
    }

    /** [izquierda, arriba, derecha, abajo] en %, o null si [zona] no es una zona dibujada válida. */
    fun rectangulo(zona: Int): IntArray? {
        if (zona < BASE) return null
        var n = zona - BASE
        val r = IntArray(4)
        for (i in 0 until 4) { r[i] = n % PASOS; n /= PASOS }
        return if (n == 0 && r[2] - r[0] >= LADO_MINIMO && r[3] - r[1] >= LADO_MINIMO) r else null
    }

    fun nombreZona(zona: Int): String = if (rectangulo(zona) != null) "Zona dibujada" else zonas.getOrElse(zona) { zonas[0] }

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
        if (v[0] !in sensibilidades.indices || v[1] !in modos.indices || (v[2] !in zonas.indices && rectangulo(v[2]) == null)) return null
        if (v[3] !in 0..1439 || v[4] !in 0..1439) return null
        return v
    }

    private fun horaTexto(min: Int): String = (min / 60).toString().padStart(2, '0') + ":" + (min % 60).toString().padStart(2, '0')

    /** [VIGILAR-RECORDAR-1] Una línea con lo que se recuerda, para mostrarla antes de reutilizarla. */
    fun resumen(v: IntArray): String =
        sensibilidades[v[0]] + " · " + modos[v[1]] + " · " + nombreZona(v[2]) + " · " +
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
        for (i in blancos(clases, puntos, cajas, n, minimo, zona, cols, filas)) {
            if (puntos[i] <= mejorP) continue
            mejor = clases[i].toInt()
            mejorP = puntos[i]
        }
        return mejor
    }

    /** [ZONA-DIBUJO-1] Posiciones de todo lo que cuenta (mismas condiciones que [mejorBlanco]), para dibujar sus cajas. */
    fun blancos(clases: FloatArray, puntos: FloatArray, cajas: Array<FloatArray>, n: Int,
                minimo: Float, zona: Int, cols: Int, filas: Int): List<Int> {
        val out = ArrayList<Int>()
        for (i in 0 until minOf(n, clases.size, puntos.size, cajas.size)) {
            val c = clases[i].toInt()
            val p = puntos[i]
            if (!esBlanco(c) || !(p >= minimo)) continue
            val b = cajas[i]
            if (b.size < 4) continue
            val cy = ((b[0] + b[2]) / 2f).coerceIn(0f, 0.999f)
            val cx = ((b[1] + b[3]) / 2f).coerceIn(0f, 0.999f)
            if (!enZona(zona, (cx * cols).toInt(), (cy * filas).toInt(), cols, filas)) continue
            out.add(i)
        }
        return out
    }

    /** ¿La casilla (x, y) de una cuadrícula cols × filas entra en la zona? */
    fun enZona(zona: Int, x: Int, y: Int, cols: Int, filas: Int): Boolean = when (zona) {
        1 -> y < filas / 2
        2 -> y >= filas / 2
        3 -> x < cols / 2
        4 -> x >= cols / 2
        5 -> x >= cols / 4 && x < cols - cols / 4 && y >= filas / 4 && y < filas - filas / 4
        else -> {
            val r = rectangulo(zona)
            if (r == null) true else {
                val px = (x * 100 + 50) / cols
                val py = (y * 100 + 50) / filas
                px >= r[0] && px < r[2] && py >= r[1] && py < r[3]
            }
        }
    }

    /** Minutos desde las 00:00. Si [desde] es igual a [hasta], siempre; si es mayor, cruza la medianoche. */
    fun enHorario(ahora: Int, desde: Int, hasta: Int): Boolean = when {
        desde == hasta -> true
        desde < hasta -> ahora >= desde && ahora < hasta
        else -> ahora >= desde || ahora < hasta
    }
}
