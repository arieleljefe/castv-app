package com.castv.app

import java.text.Normalizer

/** [BUSCA-45] Busca una frase en los subtítulos, sin distinguir mayúsculas, acentos ni signos. */
object BuscaDicho {

    /** [desde] y [hasta] son los índices de la primera y la última frase que ocupa la coincidencia. */
    data class Hallazgo(val desde: Int, val hasta: Int)

    private val marcas = Regex("\\p{Mn}+")
    private val separadores = Regex("[^\\p{L}\\p{N}]+")

    fun normalizar(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(marcas, "")
            .lowercase().replace(separadores, " ").trim()

    /** La coincidencia empieza al inicio de una palabra y puede seguir en la frase siguiente. Una por frase. */
    fun buscar(frases: List<String>, consulta: String, max: Int = 200): List<Hallazgo> {
        val q = normalizar(consulta)
        if (q.isEmpty()) return emptyList()
        val todo = StringBuilder(" ")
        val inicios = ArrayList<Int>()
        val duenos = ArrayList<Int>()
        for (i in frases.indices) {
            val t = normalizar(frases[i])
            if (t.isEmpty()) continue
            inicios.add(todo.length)
            duenos.add(i)
            todo.append(t).append(' ')
        }
        fun frase(pos: Int): Int {
            val k = inicios.binarySearch(pos)
            return duenos[if (k >= 0) k else -k - 2]
        }
        val out = ArrayList<Hallazgo>()
        var p = todo.indexOf(" $q")
        while (p >= 0 && out.size < max) {
            val desde = frase(p + 1)
            if (out.lastOrNull()?.desde != desde) out.add(Hallazgo(desde, frase(p + q.length)))
            p = todo.indexOf(" $q", p + 1)
        }
        return out
    }
}
