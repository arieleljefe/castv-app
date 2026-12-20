package com.castv.app

/**
 * [ETIQ-SUELTAS-1] La parte sin Android de las etiquetas sueltas: palabras cortas («familia», «para el viaje») que se ponen a cualquier elemento
 * (video 'v', canción 'a', canal 'c', enlace 'l' o foto 'f') sin armar una colección. Un elemento puede llevar varias; sin distinguir mayúsculas.
 */
object EtiquetasLogica {
    const val MAX_POR_ELEM = 12
    const val MAX_TAG = 24
    const val MAX_ELEM = 2000
    const val MAX_DISTINTAS = 100
    const val MAX_TITULO = 80

    class Elem(val tipo: Char, val ref: String, var titulo: String, val tags: MutableList<String> = ArrayList())

    /** Sin saltos de línea ni comillas, sin «#» al principio, y de hasta [MAX_TAG] letras. */
    fun limpiar(s: String): String = s.replace(Regex("[\\r\\n\"]+"), " ").trim().trimStart('#').trim().take(MAX_TAG)

    fun mismo(a: String, b: String): Boolean = a.equals(b, ignoreCase = true)

    /** Todas las etiquetas que hay, una sola vez cada una (la primera escritura manda) y en orden alfabético. */
    fun distintas(es: List<Elem>): List<String> {
        val vistas = LinkedHashMap<String, String>()
        for (e in es) for (t in e.tags) if (!vistas.containsKey(t.lowercase())) vistas[t.lowercase()] = t
        return vistas.values.sortedBy { it.lowercase() }
    }

    /** [FILTRO-BUSCAR-1] Clave de un elemento para cruzar listas: tipo, barra y referencia (por ejemplo «v|clave»). */
    fun clave(tipo: Char, ref: String): String = tipo.toString() + "|" + ref

    /** [FILTRO-BUSCAR-1] Las etiquetas de cada elemento, por su [clave]. */
    fun mapa(es: List<Elem>): Map<String, List<String>> {
        val m = HashMap<String, List<String>>()
        for (e in es) m[clave(e.tipo, e.ref)] = e.tags.toList()
        return m
    }

    fun cuenta(es: List<Elem>, tag: String): Int = es.count { e -> e.tags.any { mismo(it, tag) } }

    fun de(es: List<Elem>, tipo: Char, ref: String): List<String> =
        es.firstOrNull { it.tipo == tipo && it.ref == ref }?.tags?.toList() ?: emptyList()

    fun con(es: List<Elem>, tag: String): List<Elem> = es.filter { e -> e.tags.any { mismo(it, tag) } }

    /**
     * Deja en el elemento exactamente las etiquetas [nuevas] (vacío = sin etiquetas). Escribe cada una como ya estaba escrita si existe.
     * 0 = guardado · 2 = demasiadas en un elemento · 3 = demasiados elementos con etiquetas · 4 = demasiadas etiquetas distintas.
     */
    fun poner(es: MutableList<Elem>, tipo: Char, ref: String, titulo: String, nuevas: List<String>): Int {
        val conocidas = distintas(es)
        val limpias = ArrayList<String>()
        for (n in nuevas) {
            val l = limpiar(n)
            if (l.isEmpty()) continue
            val canon = conocidas.firstOrNull { mismo(it, l) } ?: l
            if (limpias.none { mismo(it, canon) }) limpias.add(canon)
        }
        if (limpias.size > MAX_POR_ELEM) return 2
        val actual = es.firstOrNull { it.tipo == tipo && it.ref == ref }
        if (limpias.isEmpty()) {
            if (actual != null) es.remove(actual)
            return 0
        }
        if (actual == null && es.size >= MAX_ELEM) return 3
        val quedan = HashSet<String>()
        for (e in es) if (e !== actual) for (t in e.tags) quedan.add(t.lowercase())
        for (t in limpias) quedan.add(t.lowercase())
        if (quedan.size > MAX_DISTINTAS) return 4
        if (actual == null) {
            es.add(Elem(tipo, ref, titulo.take(MAX_TITULO), ArrayList(limpias)))
        } else {
            actual.tags.clear()
            actual.tags.addAll(limpias)
            if (titulo.isNotEmpty()) actual.titulo = titulo.take(MAX_TITULO)
        }
        return 0
    }

    /** Quita [tag] de todos los elementos; los que se quedan sin etiquetas desaparecen. Devuelve a cuántos se les quitó. */
    fun quitarEtiqueta(es: MutableList<Elem>, tag: String): Int {
        var n = 0
        val iter = es.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (e.tags.removeAll { t -> mismo(t, tag) }) {
                n++
                if (e.tags.isEmpty()) iter.remove()
            }
        }
        return n
    }

    /** Quita [tag] de un solo elemento. */
    fun quitarDe(es: MutableList<Elem>, tipo: Char, ref: String, tag: String): Boolean {
        val e = es.firstOrNull { it.tipo == tipo && it.ref == ref } ?: return false
        val quito = e.tags.removeAll { t -> mismo(t, tag) }
        if (e.tags.isEmpty()) es.remove(e)
        return quito
    }
}
