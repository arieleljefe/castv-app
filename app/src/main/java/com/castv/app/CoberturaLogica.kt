package com.castv.app

/**
 * [COBERTURA-1] La parte sin Android del mapa de cobertura Wi-Fi: puntos medidos por cuarto (señal, velocidad del enlace y latencia al router),
 * su gravedad (verde, naranja o rojo) y la carga de los canales de Wi-Fi según las redes de alrededor.
 * No es un plano: Android no da la posición dentro de la casa, así que cada punto es un cuarto con el nombre que le pones.
 */
object CoberturaLogica {
    const val MAX_PUNTOS = 30
    const val MAX_NOMBRE = 30
    val CANDIDATOS_24 = listOf(1, 6, 11)
    val CANDIDATOS_5 = listOf(36, 40, 44, 48, 149, 153, 157, 161)

    /** [medianaMs] y [perdidaPct] valen -1 si el router no contestó a las pruebas (no se pudo medir). */
    class Punto(
        val cuarto: String, val rssi: Int, val linkMbps: Int, val banda: String,
        val medianaMs: Long, val perdidaPct: Int, val hora: Long
    )

    class Red(val freqMhz: Int, val nivel: Int)

    fun limpiarNombre(s: String): String = s.replace(Regex("[\\r\\n\"]+"), " ").trim().take(MAX_NOMBRE)

    /** 0 = bien · 1 = regular · 2 = mal. Manda lo peor de señal, enlace y router; lo que no se pudo medir no cuenta. */
    fun gravedad(p: Punto): Int {
        val s = if (p.rssi >= -65) 0 else if (p.rssi >= -75) 1 else 2
        val l = if (p.linkMbps <= 0) 0 else if (p.linkMbps >= 100) 0 else if (p.linkMbps >= 40) 1 else 2
        val r = when {
            p.perdidaPct < 0 || p.medianaMs < 0 -> 0
            p.perdidaPct >= 10 || p.medianaMs > 60 -> 2
            p.perdidaPct >= 3 || p.medianaMs > 30 -> 1
            else -> 0
        }
        return maxOf(s, l, r)
    }

    fun emoji(g: Int): String = when (g) { 0 -> "🟢"; 1 -> "🟠"; else -> "🔴" }

    /** 0 = punto nuevo · 1 = ya había uno de ese cuarto y se reemplazó · 2 = lleno. */
    fun ponerPunto(ps: MutableList<Punto>, p: Punto): Int {
        val i = ps.indexOfFirst { it.cuarto.equals(p.cuarto, ignoreCase = true) }
        if (i >= 0) { ps[i] = p; return 1 }
        if (ps.size >= MAX_PUNTOS) return 2
        ps.add(p)
        return 0
    }

    fun quitarPunto(ps: MutableList<Punto>, cuarto: String): Boolean = ps.removeAll { it.cuarto.equals(cuarto, ignoreCase = true) }

    /** De la mejor señal a la peor. */
    fun ordenados(ps: List<Punto>): List<Punto> = ps.sortedByDescending { it.rssi }

    fun detalle(p: Punto): String {
        val partes = ArrayList<String>()
        partes.add(p.rssi.toString() + " dBm")
        if (p.banda.isNotEmpty() && p.banda != "?") partes.add(p.banda)
        if (p.linkMbps > 0) partes.add(p.linkMbps.toString() + " Mbps")
        partes.add(if (p.medianaMs < 0) "router sin medir" else "router " + p.medianaMs + " ms" + (if (p.perdidaPct > 0) " · " + p.perdidaPct + " % pérdida" else ""))
        return partes.joinToString(" · ")
    }

    fun resumen(ps: List<Punto>): String {
        if (ps.size < 2) return "Mide en 2 cuartos o más para comparar"
        val o = ordenados(ps)
        val peor = o.last()
        return "Mejor: " + o.first().cuarto + " · Peor: " + peor.cuarto + (if (gravedad(peor) == 2) " (llega mal)" else "")
    }

    fun textoMapa(ps: List<Punto>): String {
        if (ps.isEmpty()) return "Sin puntos medidos."
        val sb = StringBuilder()
        for (p in ordenados(ps)) sb.append(emoji(gravedad(p))).append(' ').append(p.cuarto).append(" · ").append(detalle(p)).append('\n')
        sb.append(resumen(ps))
        return sb.toString()
    }

    // ------------------------------------------------------------------ canales

    fun canalDe(freqMhz: Int): Int = when {
        freqMhz == 2484 -> 14
        freqMhz in 2412..2472 -> (freqMhz - 2407) / 5
        freqMhz in 5160..5885 -> (freqMhz - 5000) / 5
        else -> 0
    }

    fun en24(freqMhz: Int) = freqMhz in 2400..2500
    fun en5(freqMhz: Int) = freqMhz in 5160..5885

    fun banda(freqMhz: Int): String = when {
        en24(freqMhz) -> "2,4 GHz"
        en5(freqMhz) -> "5 GHz"
        freqMhz in 5925..7125 -> "6 GHz"
        else -> "?"
    }

    /** Una red fuerte pesa 3, una normal 2 y una débil 1. */
    fun peso(nivel: Int): Int = if (nivel >= -60) 3 else if (nivel >= -75) 2 else 1

    /** Carga de los canales 1, 6 y 11: cuenta las redes que los pisan (a 4 canales o menos). */
    fun carga24(redes: List<Red>): Map<Int, Int> {
        val m = LinkedHashMap<Int, Int>()
        for (c in CANDIDATOS_24) {
            m[c] = redes.filter { en24(it.freqMhz) }.filter { Math.abs(canalDe(it.freqMhz) - c) <= 4 }.sumOf { peso(it.nivel) }
        }
        return m
    }

    /** Carga de los canales de 5 GHz sin radar (DFS): solo cuenta las redes en ese mismo canal. */
    fun carga5(redes: List<Red>): Map<Int, Int> {
        val m = LinkedHashMap<Int, Int>()
        for (c in CANDIDATOS_5) m[c] = redes.filter { en5(it.freqMhz) && canalDe(it.freqMhz) == c }.sumOf { peso(it.nivel) }
        return m
    }

    /** El canal menos cargado; si hay empate, el primero de la lista. null si no hay candidatos. */
    fun mejor(carga: Map<Int, Int>): Int? = carga.entries.minByOrNull { it.value }?.key

    /** Quita de la lista la red del propio router (misma frecuencia y señal parecida) para que no cuente contra su canal. */
    fun sinPropia(redes: List<Red>, miFreq: Int, miRssi: Int): List<Red> {
        var idx = -1
        var dif = Int.MAX_VALUE
        for (i in redes.indices) {
            val r = redes[i]
            if (r.freqMhz != miFreq) continue
            val d = Math.abs(r.nivel - miRssi)
            if (d <= 8 && d < dif) { dif = d; idx = i }
        }
        if (idx < 0) return redes
        return redes.filterIndexed { i, _ -> i != idx }
    }

    private fun barra(n: Int): String = if (n <= 0) "libre" else "▇".repeat(minOf(n, 12)) + " " + n

    fun textoCanales(redes: List<Red>, miFreq: Int, miRssi: Int): String {
        val sb = StringBuilder()
        val mi = if (miFreq > 0) canalDe(miFreq) else 0
        if (mi > 0) sb.append("Tu Wi-Fi ahora: canal ").append(mi).append(" (").append(banda(miFreq)).append(")\n")
        if (redes.isEmpty()) {
            sb.append("No se vio ninguna red de alrededor. Enciende la ubicación del teléfono (Android la pide para buscar redes) y prueba otra vez; Android también limita los escaneos a unos 4 cada 2 minutos.")
            return sb.toString()
        }
        val otras = if (miFreq > 0) sinPropia(redes, miFreq, miRssi) else redes
        val r24 = otras.filter { en24(it.freqMhz) }
        val r5 = otras.filter { en5(it.freqMhz) }
        sb.append("Redes de alrededor (sin la tuya): ").append(r24.size).append(" en 2,4 GHz · ").append(r5.size).append(" en 5 GHz\n")
        val c24 = carga24(otras)
        val b24 = mejor(c24)
        sb.append("\n2,4 GHz (solo el 1, el 6 y el 11 no se pisan)\n")
        for ((c, n) in c24) sb.append("  canal ").append(c).append(" · ").append(barra(n)).append('\n')
        if (b24 != null) sb.append("  → el menos cargado: canal ").append(b24).append(if (mi == b24) " (ya usas ese)" else "").append('\n')
        if (r5.isNotEmpty() || en5(miFreq)) {
            val c5 = carga5(otras)
            val b5 = mejor(c5)
            sb.append("\n5 GHz (sin los canales de radar)\n")
            for ((c, n) in c5) sb.append("  canal ").append(c).append(" · ").append(barra(n)).append('\n')
            if (b5 != null) sb.append("  → el menos cargado: canal ").append(b5).append(if (mi == b5) " (ya usas ese)" else "").append('\n')
        }
        sb.append("\nLa carga es una estimación: suma las redes cercanas y pesa más las fuertes. Si tu router tiene canal automático, ya elige solo. El canal se cambia en el router: en «Barrer la red», su tarjeta tiene «Abrir panel del router». No se ven las redes ocultas ni las de 6 GHz.")
        return sb.toString()
    }
}
