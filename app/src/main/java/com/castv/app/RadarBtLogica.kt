package com.castv.app

/**
 * [RADAR-BT-1] La parte sin Android del radar Bluetooth: lo que se oye (por su dirección), la señal suavizada,
 * la zona (muy cerca, cerca, lejos, muy lejos) y si el aparato se está acercando o alejando («caliente» o «frío»).
 * La señal da una idea, no una distancia exacta: paredes, el cuerpo y la antena la cambian mucho.
 */
object RadarBtLogica {
    const val MAX_VISTOS = 200
    const val MAX_HIST = 12
    const val OLVIDO_MS = 30_000L
    const val MAX_MS = 5 * 60_000L

    class Visto(
        val id: String, var nombre: String, var rssi: Int, var ultimo: Long, var emparejado: Boolean,
        val hist: ArrayList<Int> = ArrayList()
    )

    /** Dos partes de lo anterior y una de lo nuevo: la cifra no salta con cada anuncio. */
    fun suavizar(prev: Int?, nuevo: Int): Int = if (prev == null) nuevo else (prev * 2 + nuevo) / 3

    /** Anota un anuncio oído. Se ignoran señales imposibles (0 o positivas, o menores de -127). Tope de [MAX_VISTOS]: sale el más viejo. */
    fun actualizar(m: MutableMap<String, Visto>, id: String, nombre: String, rssi: Int, ahora: Long, emparejado: Boolean) {
        if (rssi >= 0 || rssi < -127) return
        val v = m[id]
        if (v == null) {
            if (m.size >= MAX_VISTOS) {
                val viejo = m.values.minByOrNull { it.ultimo }
                if (viejo != null) m.remove(viejo.id)
            }
            val n = Visto(id, nombre.trim().take(40), rssi, ahora, emparejado)
            n.hist.add(rssi)
            m[id] = n
        } else {
            v.rssi = suavizar(v.rssi, rssi)
            v.ultimo = ahora
            if (nombre.isNotBlank()) v.nombre = nombre.trim().take(40)
            if (emparejado) v.emparejado = true
            v.hist.add(rssi)
            while (v.hist.size > MAX_HIST) v.hist.removeAt(0)
        }
    }

    /** Los que se oyeron hace menos de [OLVIDO_MS], del más fuerte al más débil. */
    fun ordenar(m: Map<String, Visto>, ahora: Long): List<Visto> =
        m.values.filter { ahora - it.ultimo <= OLVIDO_MS }.sortedByDescending { it.rssi }

    /** 0 = muy cerca · 1 = cerca · 2 = lejos · 3 = muy lejos. */
    fun zona(rssi: Int): Int = when {
        rssi >= -55 -> 0
        rssi >= -70 -> 1
        rssi >= -85 -> 2
        else -> 3
    }

    fun textoZona(z: Int): String = when (z) { 0 -> "🔥 Muy cerca"; 1 -> "🟠 Cerca"; 2 -> "🔵 Lejos"; else -> "❄ Muy lejos" }

    /** +1 = más caliente (se acerca) · -1 = más frío (se aleja) · 0 = igual o aún pocas muestras (hacen falta 6). */
    fun tendencia(hist: List<Int>): Int {
        if (hist.size < 6) return 0
        val ult = hist.takeLast(3).average()
        val ant = hist.dropLast(3).takeLast(3).average()
        val d = ult - ant
        return if (d >= 3.0) 1 else if (d <= -3.0) -1 else 0
    }

    fun nombreVisible(v: Visto): String = if (v.nombre.isNotEmpty()) v.nombre else "Sin nombre · " + v.id.takeLast(5)

    fun fila(v: Visto): String =
        textoZona(zona(v.rssi)) + " · " + nombreVisible(v) + (if (v.emparejado) " · emparejado" else "") + "\n" + v.rssi + " dBm"

    fun textoSeguimiento(v: Visto): String {
        val t = when (tendencia(v.hist)) { 1 -> "▲ Más caliente: te acercas"; -1 -> "▼ Más frío: te alejas"; else -> "● Igual: muévete despacio" }
        return textoZona(zona(v.rssi)) + "\n" + t + "\n" + nombreVisible(v) + " · " + v.rssi + " dBm"
    }
}
