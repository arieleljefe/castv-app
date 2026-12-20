package com.castv.app

/**
 * [VIGILANTE-RED-1] Lógica pura del vigilante de red (sin Android, para probarla): quién entra y quién sale entre un barrido
 * y el siguiente, y el historial de eventos. Un aparato solo se da por «ido» si falta en dos barridos seguidos, porque un
 * barrido puede no verlo por un instante.
 */
object VigilanteRedLogica {

    const val FALTAS_PARA_SALIR = 2
    const val MAX_EVENTOS = 150

    class Evento(val t: Long, val entra: Boolean, val clave: String, val nombre: String, val ip: String)

    /** Estado de una red: quiénes se dan por conectados y cuántos barridos seguidos llevan sin verse. */
    class Estado(val presentes: Set<String>, val faltas: Map<String, Int>)

    class Paso(val estado: Estado, val entran: List<String>, val salen: List<String>)

    /**
     * [antes] null = primer barrido de esa red: solo toma la base y no genera eventos.
     * [vistos] = claves de lo que se ve ahora.
     */
    fun comparar(antes: Estado?, vistos: Set<String>): Paso {
        if (antes == null) return Paso(Estado(vistos, emptyMap()), emptyList(), emptyList())
        val entran = vistos.filter { it !in antes.presentes }.sorted()
        val presentes = HashSet(antes.presentes)
        presentes.addAll(entran)
        val faltas = HashMap<String, Int>()
        val salen = ArrayList<String>()
        for (k in antes.presentes) {
            if (k in vistos) continue
            val n = (antes.faltas[k] ?: 0) + 1
            if (n >= FALTAS_PARA_SALIR) { presentes.remove(k); salen.add(k) } else faltas[k] = n
        }
        return Paso(Estado(presentes, faltas), entran, salen.sorted())
    }

    // ---- guardar y leer (texto plano: las pruebas no tienen org.json)

    private fun limpio(s: String): String = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    fun codificarEventos(l: List<Evento>): String =
        l.joinToString("\n") { listOf(it.t.toString(), if (it.entra) "+" else "-", limpio(it.clave), limpio(it.nombre), limpio(it.ip)).joinToString("\t") }

    fun leerEventos(s: String): List<Evento> = s.split('\n').mapNotNull { linea ->
        val p = linea.split('\t')
        val t = p.getOrNull(0)?.toLongOrNull()
        if (p.size < 5 || t == null || (p[1] != "+" && p[1] != "-")) null else Evento(t, p[1] == "+", p[2], p[3], p[4])
    }

    /** Añade al final y deja solo los últimos [MAX_EVENTOS]. */
    fun agregar(actual: List<Evento>, nuevos: List<Evento>): List<Evento> = (actual + nuevos).takeLast(MAX_EVENTOS)

    fun codificarEstado(e: Estado): String {
        val p = e.presentes.sorted().joinToString("\n")
        val f = e.faltas.entries.sortedBy { it.key }.joinToString("\n") { it.key + "\t" + it.value }
        return p + "\u0001" + f
    }

    fun leerEstado(s: String?): Estado? {
        if (s == null) return null
        val partes = s.split('\u0001')
        if (partes.size != 2) return null
        val presentes = partes[0].split('\n').filter { it.isNotEmpty() }.toSet()
        val faltas = HashMap<String, Int>()
        for (l in partes[1].split('\n')) {
            val x = l.split('\t')
            val n = x.getOrNull(1)?.toIntOrNull()
            if (x.size == 2 && n != null && x[0].isNotEmpty()) faltas[x[0]] = n
        }
        return Estado(presentes, faltas)
    }

    // ---- texto

    /** «▲ Sala TV · 192.168.1.20 · hoy 14:32». [fecha] da el texto de la hora (así no depende de Android). */
    fun linea(e: Evento, fecha: (Long) -> String): String =
        (if (e.entra) "▲ se conectó  " else "▼ se fue  ") + e.nombre.ifEmpty { e.ip } + " · " + e.ip + " · " + fecha(e.t)

    /** Más nuevo primero. */
    fun historial(l: List<Evento>, fecha: (Long) -> String): String =
        if (l.isEmpty()) "Aún no hay movimientos." else l.asReversed().joinToString("\n") { linea(it, fecha) }

    /** Cuántos entraron y salieron desde [desde]. */
    fun resumen(l: List<Evento>, desde: Long): String {
        val r = l.filter { it.t >= desde }
        if (r.isEmpty()) return "Sin movimientos en las últimas 24 h"
        return "Últimas 24 h: ▲ " + r.count { it.entra } + " · ▼ " + r.count { !it.entra }
    }
}
