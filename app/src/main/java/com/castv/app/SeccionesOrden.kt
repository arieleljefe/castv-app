package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.Toast

/**
 * [SECCIONES-ORDEN-1] Barra de secciones a tu manera: Más › «Barra de secciones» ordena y oculta las pestañas de la barra
 * inferior (la de la pantalla principal y la de Navegador y Canales). «Más» siempre queda al final y siempre se ve, y siempre
 * hay al menos tres secciones además de «Más»; en las barras de Navegador y Canales la pantalla en la que estás se ve aunque la
 * hayas ocultado (en la barra de la pantalla principal, lo oculto se oculta). Solo se guarda el
 * orden y qué está oculto (`castv_secciones`); nada se manda a la red. Las funciones puras no usan Android.
 */
object SeccionesOrden {
    private const val PREF = "castv_secciones"
    const val MIN_VISIBLES = 4   // contando «Más»

    /** Orden de fábrica (el de siempre). */
    val porDefecto = listOf(SectionBar.HOME, SectionBar.VIDEO, SectionBar.AUDIO, SectionBar.CHANNELS,
        SectionBar.BROWSER, SectionBar.CASA, SectionBar.MORE)

    fun nombre(id: String): String = when (id) {
        SectionBar.HOME -> "Inicio"
        SectionBar.VIDEO -> "Video"
        SectionBar.AUDIO -> "Audio"
        SectionBar.CHANNELS -> "Canales"
        SectionBar.BROWSER -> "Navegador"
        SectionBar.CASA -> "Casa"
        else -> "Más"
    }

    /** Lo guardado («a,b,c»): ids conocidos sin repetir, las que falten van al final de las movibles y «Más» siempre al final. */
    fun ordenar(guardado: String?): List<String> {
        val movibles = porDefecto.filter { it != SectionBar.MORE }
        val vistos = LinkedHashSet<String>()
        for (x in (guardado ?: "").split(",")) { val id = x.trim(); if (id in movibles) vistos.add(id) }
        for (id in movibles) vistos.add(id)
        return vistos.toList() + SectionBar.MORE
    }

    /** Ids ocultos guardados; «Más» nunca puede estar oculta. */
    fun ocultasDe(guardado: String?): Set<String> =
        (guardado ?: "").split(",").map { it.trim() }.filter { it in porDefecto && it != SectionBar.MORE }.toSet()

    /** Lo que se dibuja, en orden: lo no oculto, «Más» y la pantalla [actual]. */
    fun visibles(orden: List<String>, ocultas: Set<String>, actual: String?): List<String> =
        orden.filter { it == SectionBar.MORE || it !in ocultas || it == actual }

    /** Sube (-1) o baja (+1) una sección entre las movibles; si no se puede, deja el orden igual. */
    fun mover(orden: List<String>, id: String, delta: Int): List<String> {
        val m = orden.filter { it != SectionBar.MORE }.toMutableList()
        val i = m.indexOf(id)
        val j = i + delta
        if (i < 0 || j < 0 || j >= m.size) return orden
        m.removeAt(i)
        m.add(j, id)
        return m + SectionBar.MORE
    }

    /** Oculta o muestra [id]; null si ocultarla dejaría menos de [MIN_VISIBLES] pestañas o si es «Más». */
    fun alternar(ocultas: Set<String>, id: String): Set<String>? {
        if (id == SectionBar.MORE || id !in porDefecto) return null
        if (id in ocultas) return ocultas - id
        val visiblesDespues = porDefecto.size - (ocultas.size + 1)
        return if (visiblesDespues >= MIN_VISIBLES) ocultas + id else null
    }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun orden(ctx: Context): List<String> = try { ordenar(sp(ctx).getString("orden", null)) } catch (e: Exception) { porDefecto }
    fun ocultas(ctx: Context): Set<String> = try { ocultasDe(sp(ctx).getString("ocultas", null)) } catch (e: Exception) { emptySet() }
    fun visibles(ctx: Context, actual: String?): List<String> = visibles(orden(ctx), ocultas(ctx), actual)

    private fun guardar(ctx: Context, orden: List<String>, ocultas: Set<String>) {
        try { sp(ctx).edit().putString("orden", orden.joinToString(",")).putString("ocultas", ocultas.joinToString(",")).apply() }
        catch (e: Exception) { DebugLog.err("SECCIONES-ORDEN-1", e) }
    }

    /** El panel: una fila por sección (✓ visible, ✗ oculta); tocar una abre Subir, Bajar y Ocultar o Mostrar. */
    fun panel(a: Activity, volver: (() -> Unit)?, alCambiar: () -> Unit) {
        val orden = orden(a)
        val oc = ocultas(a)
        val ids = orden.filter { it != SectionBar.MORE }
        val filas = ids.map { id -> ((if (id in oc) "✗ " else "✓ ") + nombre(id)) to (if (id in oc) "Oculta" else "") }
        Hojas.menu(a, "Barra de secciones", filas + ("Restaurar el orden de fábrica" to "«Más» siempre va al final y se ve"), { volver?.invoke() }) { i ->
            if (i >= ids.size) {
                guardar(a, porDefecto, emptySet())
                alCambiar()
                panel(a, volver, alCambiar)
            } else fila(a, ids[i], volver, alCambiar)
        }
    }

    private fun fila(a: Activity, id: String, volver: (() -> Unit)?, alCambiar: () -> Unit) {
        val oculta = id in ocultas(a)
        val opciones = listOf("Subir" to "", "Bajar" to "", (if (oculta) "Mostrar" else "Ocultar") to "")
        Hojas.menu(a, nombre(id), opciones, { panel(a, volver, alCambiar) }) { j ->
            when (j) {
                0 -> guardar(a, mover(orden(a), id, -1), ocultas(a))
                1 -> guardar(a, mover(orden(a), id, 1), ocultas(a))
                else -> {
                    val n = alternar(ocultas(a), id)
                    if (n == null) CastvToast.makeText(a, "Dejo siempre «Más» y al menos tres secciones a la vista", Toast.LENGTH_SHORT).show()
                    else guardar(a, orden(a), n)
                }
            }
            alCambiar()
            panel(a, volver, alCambiar)
        }
    }
}
