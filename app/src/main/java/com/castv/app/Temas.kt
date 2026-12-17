package com.castv.app

import kotlin.math.ln
import kotlin.math.sqrt

/**
 * [TEMAS-1] Temas y resumen de un video a partir de sus subtítulos (los de IA, uno externo o el que ya esté cargado).
 * Sin Android, sin red y sin modelo de lenguaje: parte el texto en tramos de 30 s, mide cuánto cambia el vocabulario
 * entre los 3 min de antes y los 3 de después de cada punto y corta donde más cambia (idea de TextTiling).
 * El título de cada tema son sus palabras más propias; el resumen, sus frases más representativas (frases del propio video).
 */
object Temas {
    class Linea(val startMs: Long, val text: String)
    class Tema(val startMs: Long, val titulo: String, val resumen: List<String>)

    const val MAX_TEMAS = 12
    const val MIN_LINEAS = 30
    const val MIN_SPAN_MS = 300_000L
    private const val BLOCK_MS = 30_000L
    private const val VENTANA = 6
    private const val MIN_SCORE = 0.05
    private val SEP = Regex("[^\\p{L}]+")

    /** Lista corta de palabras vacías (español, inglés y portugués); las de menos de 4 letras ya no cuentan. */
    private val VACIAS: Set<String> = setOf(
        "pero", "como", "para", "porque", "cuando", "donde", "entonces", "también", "tambien", "aunque", "sobre", "entre", "hasta", "desde",
        "esto", "esta", "este", "estos", "estas", "eso", "esa", "ese", "algo", "todo", "todos", "toda", "todas", "ahora", "aquí", "allí",
        "bien", "cada", "tiene", "tienen", "tengo", "hace", "hacer", "puede", "pueden", "poder", "siempre", "nunca", "sido", "está", "están",
        "estoy", "estamos", "estaba", "fueron", "había", "hemos", "vamos", "dice", "dijo", "decir", "cosa", "cosas", "gente", "mismo", "misma",
        "otro", "otra", "otros", "otras", "pues", "luego", "quiero", "quiere", "tenemos", "tener", "unos", "unas", "ellos", "ellas", "usted",
        "veces", "solo", "poco", "mucho", "mucha", "muchos", "muchas", "menos", "más", "parte", "manera", "forma", "sino", "antes", "después",
        "durante", "según", "quien", "cual", "isso", "esse", "essa", "mais", "muito", "então", "porque", "quando", "onde", "você", "vocês",
        "fazer", "são", "estão", "coisa", "aqui", "ainda", "depois", "mesmo", "tudo", "nada", "pode", "podem",
        "that", "this", "with", "from", "they", "have", "been", "were", "would", "could", "should", "there", "their", "what", "which", "when",
        "where", "about", "because", "just", "like", "know", "going", "really", "think", "right", "well", "then", "than", "them", "these",
        "those", "into", "your", "here", "some", "very", "more", "also", "other", "only", "over", "even", "much", "many", "such", "okay",
        "yeah", "thing", "things", "want", "need", "come", "made", "make", "said", "does", "doing", "being", "back", "still", "kind", "people",
        "actually", "gonna"
    )

    private fun palabras(t: String): List<String> {
        val out = ArrayList<String>()
        for (w in t.lowercase().split(SEP)) if (w.length >= 4 && w !in VACIAS) out.add(w)
        return out
    }

    private fun vector(bloques: Array<HashMap<String, Int>>, desde: Int, hasta: Int, idf: Map<String, Double>): HashMap<String, Double> {
        val cnt = HashMap<String, Int>()
        for (i in desde until hasta) for ((w, c) in bloques[i]) cnt[w] = (cnt[w] ?: 0) + c
        val v = HashMap<String, Double>()
        for ((w, c) in cnt) v[w] = (1.0 + ln(c.toDouble())) * (idf[w] ?: 1.0)
        return v
    }

    /** Parecido entre dos vectores (1 = mismo vocabulario). Sin palabras en alguno: 1, para no cortar donde no hay con qué decidir. */
    private fun coseno(a: Map<String, Double>, b: Map<String, Double>): Double {
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for ((w, x) in a) {
            na += x * x
            val y = b[w]
            if (y != null) dot += x * y
        }
        for (y in b.values) nb += y * y
        if (na <= 0.0 || nb <= 0.0) return 1.0
        return dot / (sqrt(na) * sqrt(nb))
    }

    private fun limpiar(t: String): String {
        val s = t.trim().replace(Regex("\\s+"), " ")
        if (s.length <= 160) return s
        val corte = s.lastIndexOf(' ', 157)
        return s.substring(0, if (corte > 80) corte else 157) + "…"
    }

    /** Temas del video, en orden. Lista vacía si hay poco texto (menos de [MIN_LINEAS] líneas o de 5 min de voz). */
    fun calcular(lineas: List<Linea>): List<Tema> {
        if (lineas.size < MIN_LINEAS) return emptyList()
        val ord = lineas.sortedBy { it.startMs }
        val t0 = ord.first().startMs
        val span = ord.last().startMs - t0
        if (span < MIN_SPAN_MS) return emptyList()

        val nB = (span / BLOCK_MS).toInt() + 1
        val toks = ord.map { palabras(it.text) }
        val bloques = Array(nB) { HashMap<String, Int>() }
        for (i in ord.indices) {
            val b = ((ord[i].startMs - t0) / BLOCK_MS).toInt().coerceIn(0, nB - 1)
            for (w in toks[i]) bloques[b][w] = (bloques[b][w] ?: 0) + 1
        }
        val df = HashMap<String, Int>()
        for (b in bloques) for (w in b.keys) df[w] = (df[w] ?: 0) + 1
        val idf = HashMap<String, Double>()
        for ((w, d) in df) idf[w] = ln(1.0 + nB.toDouble() / d)

        // cuánto cambia el vocabulario en cada punto entre tramos
        val score = DoubleArray(nB)
        for (g in 1 until nB) {
            val izq = vector(bloques, maxOf(0, g - VENTANA), g, idf)
            val der = vector(bloques, g, minOf(nB, g + VENTANA), idf)
            score[g] = 1.0 - coseno(izq, der)
        }
        var suma = 0.0
        for (g in 1 until nB) suma += score[g]
        val media = suma / (nB - 1)
        var vari = 0.0
        for (g in 1 until nB) vari += (score[g] - media) * (score[g] - media)
        val desv = sqrt(vari / (nB - 1))
        val umbral = maxOf(MIN_SCORE, media + 0.5 * desv)

        val minDistMs = maxOf(150_000L, span / MAX_TEMAS)
        val minDist = (minDistMs / BLOCK_MS).toInt().coerceAtLeast(1)
        val candidatos = ArrayList<Int>()
        for (g in minDist until nB - minDist + 1) {
            if (g < 1 || g >= nB || score[g] <= umbral) continue
            var maximo = true
            for (j in maxOf(1, g - 2)..minOf(nB - 1, g + 2)) if (score[j] > score[g]) { maximo = false; break }
            if (maximo) candidatos.add(g)
        }
        candidatos.sortWith(compareByDescending<Int> { score[it] }.thenBy { it })
        val cortes = ArrayList<Int>()
        for (g in candidatos) {
            if (cortes.size >= MAX_TEMAS - 1) break
            var lejos = true
            for (a in cortes) if (kotlin.math.abs(a - g) < minDist) { lejos = false; break }
            if (lejos) cortes.add(g)
        }
        cortes.sort()

        // líneas de cada tema
        val inicios = ArrayList<Long>()
        inicios.add(0L)
        for (g in cortes) inicios.add(t0 + g * BLOCK_MS)
        val nT = inicios.size
        val grupos = Array(nT) { ArrayList<Int>() }
        for (i in ord.indices) {
            var k = 0
            for (j in 1 until nT) if (ord[i].startMs >= inicios[j]) k = j
            grupos[k].add(i)
        }

        val tf = ArrayList<HashMap<String, Int>>()
        for (k in 0 until nT) {
            val m = HashMap<String, Int>()
            for (i in grupos[k]) for (w in toks[i]) m[w] = (m[w] ?: 0) + 1
            tf.add(m)
        }
        val dft = HashMap<String, Int>()
        for (m in tf) for (w in m.keys) dft[w] = (dft[w] ?: 0) + 1
        fun peso(k: Int, w: String): Double {
            val c = tf[k][w] ?: return 0.0
            return (1.0 + ln(c.toDouble())) * ln(1.0 + nT.toDouble() / (dft[w] ?: 1))
        }

        val out = ArrayList<Tema>()
        for (k in 0 until nT) {
            var cand = tf[k].keys.filter { (tf[k][it] ?: 0) >= 2 }
            if (cand.size < 2) cand = tf[k].keys.toList()
            val top = cand.sortedWith(compareByDescending<String> { peso(k, it) }.thenBy { it }).take(3)
            val titulo = if (top.isEmpty()) "Tema " + (k + 1)
                else top.joinToString(" · ").replaceFirstChar { it.uppercase() }

            val elegibles = grupos[k].filter { i ->
                val t = ord[i].text.trim()
                t.length in 25..220 && toks[i].size >= 3
            }
            val mejores = elegibles.sortedWith(compareByDescending<Int> { i ->
                var s = 0.0
                for (w in toks[i]) s += peso(k, w)
                s / sqrt(toks[i].size.toDouble())
            }.thenBy { it })
            val vistos = HashSet<String>()
            val sel = ArrayList<Int>()
            for (i in mejores) {
                if (sel.size >= 2) break
                if (vistos.add(ord[i].text.trim().lowercase())) sel.add(i)
            }
            sel.sort()
            out.add(Tema(inicios[k], titulo, sel.map { limpiar(ord[it].text) }))
        }
        return out
    }
}
