package com.castv.app

import android.content.Context

/** [SALTAR-39a] Tramos (intro o anuncio) marcados a mano. En milisegundos. */
data class Salto(val desde: Int, val hasta: Int, val intro: Boolean)

object Saltos {
    /** Lo que va antes del primer número del nombre; null si es demasiado corto para agrupar. */
    fun serie(nombre: String): String? =
        nombre.substringBeforeLast('.').takeWhile { !it.isDigit() }
            .trim(' ', '-', '_', '.', '(').removeSuffix(" S").lowercase().takeIf { it.length >= 3 }

    fun escribir(l: List<Salto>) = l.joinToString(";") { "${it.desde},${it.hasta},${if (it.intro) 1 else 0}" }

    fun leer(s: String?): List<Salto> = s.orEmpty().split(';').mapNotNull {
        val p = it.split(',')
        val a = p.getOrNull(0)?.toIntOrNull()
        val b = p.getOrNull(1)?.toIntOrNull()
        if (a == null || b == null) null else Salto(a, b, p.getOrNull(2) == "1")
    }

    fun en(l: List<Salto>, pos: Int) = l.firstOrNull { pos >= it.desde && pos < it.hasta - 1000 }

    private fun prefs(c: Context) = c.getSharedPreferences("castv_saltos", Context.MODE_PRIVATE)

    fun de(c: Context, uri: String, nombre: String): List<Salto> =
        leer(prefs(c).getString("v:$uri", null)) + leer(serie(nombre)?.let { prefs(c).getString("s:$it", null) })

    fun anotar(c: Context, uri: String, nombre: String, s: Salto, todaLaSerie: Boolean) {
        val grupo = if (todaLaSerie) serie(nombre) else null
        val clave = if (grupo != null) "s:$grupo" else "v:$uri"
        val antes = if (grupo != null) emptyList() else leer(prefs(c).getString(clave, null))
        prefs(c).edit().putString(clave, escribir(antes + s)).apply()
    }

    fun borrar(c: Context, uri: String, nombre: String) {
        val e = prefs(c).edit().remove("v:$uri")
        serie(nombre)?.let { e.remove("s:$it") }
        e.apply()
    }
}
