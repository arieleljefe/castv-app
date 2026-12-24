package com.castv.app

import android.content.Context

/**
 * [PERMISOS-1] Permisos por perfil: cada perfil extra (no el principal) puede esconder grupos de opciones.
 * Usa el mismo candado que el modo invitado (por número de opción de «Más»), así que también cubre atajos y automatizaciones.
 * Se guarda en `castv_profiles` (clave `perm_<perfil>` = números de los grupos ocultos, sin enlaces ni nombres) y viaja en el respaldo.
 * El perfil principal (0) lo ve todo siempre. Sin PIN (`ParentalPin`) es solo una guía: cualquiera puede cambiar de perfil.
 */
object Perms {
    class Group(val n: Int, val label: String, val ids: Set<Int>)

    val GROUPS: List<Group> = listOf(
        Group(1, "Listas, favoritos y «Continuar»", setOf(4, 21, 22, 23, 26, 32, 33, 68)),   // [COLECCIONES-1] 68 = Colecciones
        Group(2, "Cámaras", setOf(34, 35, 57, 93)),
        Group(3, "Equipos y panel de la casa", setOf(36, 37, 53, 59, 60, 61, 64, 65, 73, 74, 89, 90)),   // [PERMISOS-1b] 60 y 61 = compartir mando y biblioteca
        Group(4, "Podcasts, radio y paquete de viaje", setOf(43, 44, 45, 46, 62)),   // [PERMISOS-1b] 62 = Paquete de viaje
        Group(5, "Fotos", setOf(42, 47, 66, 88)),
        Group(6, "Enlaces, envíos, QR, mando de la TV y portapapeles", setOf(15, 49, 54, 58, 63, 69, 70, 76, 77, 78, 79, 80, 81, 82, 83, 91, 92)),   // [PORTAPAPELES-1] 63 = Portapapeles de la casa   // [APPS-TV-1] 58 = Mando de la TV (apps y entradas)
        Group(7, "Ajustes, respaldo e incógnito", setOf(17, 18, 19))
    )

    /** Atajos: lo que se ESCONDE. */
    val NINO: Set<Int> = setOf(2, 3, 5, 6, 7)
    val FAMILIA: Set<Int> = setOf(2, 3, 7)

    private fun sp(c: Context) = c.getSharedPreferences("castv_profiles", Context.MODE_PRIVATE)

    /** Grupos ocultos del perfil [id]. El principal nunca tiene. */
    fun hidden(c: Context, id: Int): Set<Int> {
        if (id == 0) return emptySet()
        return try {
            (sp(c).getString("perm_$id", "") ?: "").split(",").mapNotNull { it.trim().toIntOrNull() }
                .filter { n -> GROUPS.any { it.n == n } }.toSet()
        } catch (e: Exception) { emptySet() }
    }

    fun set(c: Context, id: Int, hidden: Set<Int>) {
        if (id == 0) return
        val ed = sp(c).edit()
        if (hidden.isEmpty()) ed.remove("perm_$id") else ed.putString("perm_$id", hidden.sorted().joinToString(","))
        ed.apply()
    }

    fun restricted(c: Context, id: Int): Boolean = hidden(c, id).isNotEmpty()

    private fun activeHidden(c: Context): Set<Int> = try { hidden(c, Store.activeProfile()) } catch (e: Exception) { emptySet() }

    /** Ids de «Más» que el perfil activo no ve ni puede abrir. */
    fun hiddenIds(c: Context): Set<Int> {
        val h = activeHidden(c)
        if (h.isEmpty()) return emptySet()
        return GROUPS.filter { it.n in h }.flatMap { it.ids }.toSet()
    }

    fun blocks(c: Context, id: Int): Boolean = id in hiddenIds(c)

    fun blocksSettings(c: Context): Boolean = 7 in activeHidden(c)

    /** Listas, favoritos y «Continuar» escondidos (pestaña LISTAS y tira de «Continuar»). */
    fun hidesLists(c: Context): Boolean = 1 in activeHidden(c)
}
