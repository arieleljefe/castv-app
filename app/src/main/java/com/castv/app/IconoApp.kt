package com.castv.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * [ICONO-APP-1] Icono de la app a tu manera. Cada icono es un `activity-alias` del manifest
 * (IconoClasico, IconoCian...); solo uno está activo a la vez. El clásico es el de siempre.
 * Lo que dice cuál está activo es el propio sistema (no se guarda nada aparte).
 */
object IconoApp {
    class Variante(val nombre: String, val alias: String)

    val variantes: List<Variante> = listOf(
        Variante("Clásico (la bandera)", "IconoClasico"),
        Variante("Cian", "IconoCian"),
        Variante("Verde", "IconoVerde"),
        Variante("Naranja", "IconoNaranja"),
        Variante("Morado", "IconoMorado"),
        Variante("Rosa", "IconoRosa"),
        Variante("Rojo", "IconoRojo"),
        Variante("Azul", "IconoAzul"),
        Variante("Dorado", "IconoDorado")
    )

    val nombres: Array<String> get() = variantes.map { it.nombre }.toTypedArray()

    // El paquete de las clases (namespace) no tiene por qué ser el applicationId.
    private fun comp(c: Context, v: Variante) = ComponentName(c.packageName, "com.castv.app." + v.alias)

    private fun activo(c: Context, i: Int): Boolean {
        val s = try {
            c.packageManager.getComponentEnabledSetting(comp(c, variantes[i]))
        } catch (e: Exception) {
            return false
        }
        return s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (s == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && i == 0)   // el clásico viene activo de fábrica
    }

    /** Índice del icono activo (0 = clásico). */
    fun actual(c: Context): Int = variantes.indices.firstOrNull { activo(c, it) } ?: 0

    fun nombre(c: Context): String = variantes[actual(c)].nombre

    /** Activa el icono [i] y apaga los demás. false si el sistema no lo aceptó (no queda sin icono: se enciende primero el nuevo). */
    fun poner(c: Context, i: Int): Boolean {
        if (i !in variantes.indices) return false
        val pm = c.packageManager
        return try {
            pm.setComponentEnabledSetting(comp(c, variantes[i]),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            for (j in variantes.indices) if (j != i) {
                pm.setComponentEnabledSetting(comp(c, variantes[j]),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
            true
        } catch (e: Exception) {
            false
        }
    }
}
