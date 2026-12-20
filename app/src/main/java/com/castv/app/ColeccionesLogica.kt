package com.castv.app

/**
 * [COLECCIONES-1] La parte sin Android de las colecciones: nombres, límites y altas y bajas.
 * Una colección mezcla elementos de varios tipos: 'v' video y 'a' canción (por su clave de la biblioteca),
 * 'c' canal, 'l' enlace y 'f' foto (estos tres llegan en COLECCIONES-2).
 */
object ColeccionesLogica {
    const val MAX_COL = 50
    const val MAX_ENT = 200
    const val MAX_NOMBRE = 30
    const val MAX_TITULO = 80
    const val TIPOS = "vacfl"

    class Entrada(val tipo: Char, val ref: String, val titulo: String)
    class Col(var nombre: String, val entradas: MutableList<Entrada> = ArrayList())

    fun limpiarNombre(s: String): String = s.replace(Regex("[\\r\\n\"]+"), " ").trim().take(MAX_NOMBRE)

    fun existe(cols: List<Col>, nombre: String): Boolean = cols.any { it.nombre.equals(nombre, ignoreCase = true) }

    fun crearEn(cols: MutableList<Col>, nombre: String): Boolean {
        val n = limpiarNombre(nombre)
        if (n.isEmpty() || existe(cols, n) || cols.size >= MAX_COL) return false
        cols.add(Col(n))
        return true
    }

    fun renombrarEn(cols: MutableList<Col>, viejo: String, nuevo: String): Boolean {
        val c = cols.firstOrNull { it.nombre == viejo } ?: return false
        val n = limpiarNombre(nuevo)
        if (n.isEmpty()) return false
        if (!n.equals(viejo, ignoreCase = true) && existe(cols, n)) return false
        c.nombre = n
        return true
    }

    fun borrarEn(cols: MutableList<Col>, nombre: String): Boolean = cols.removeAll { it.nombre == nombre }

    /** 0 = añadido · 1 = ya estaba · 2 = la colección está llena · 3 = no existe. */
    fun anadirEn(cols: List<Col>, nombre: String, e: Entrada): Int {
        val c = cols.firstOrNull { it.nombre == nombre } ?: return 3
        if (c.entradas.any { it.tipo == e.tipo && it.ref == e.ref }) return 1
        if (c.entradas.size >= MAX_ENT) return 2
        c.entradas.add(Entrada(e.tipo, e.ref, e.titulo.take(MAX_TITULO)))
        return 0
    }

    fun quitarEn(cols: List<Col>, nombre: String, tipo: Char, ref: String): Boolean {
        val c = cols.firstOrNull { it.nombre == nombre } ?: return false
        return c.entradas.removeAll { it.tipo == tipo && it.ref == ref }
    }

    fun contiene(cols: List<Col>, nombre: String, tipo: Char, ref: String): Boolean =
        cols.firstOrNull { it.nombre == nombre }?.entradas?.any { it.tipo == tipo && it.ref == ref } == true

    fun cuentaTexto(n: Int): String = when (n) { 0 -> "Vacía"; 1 -> "1 elemento"; else -> "$n elementos" }
}
