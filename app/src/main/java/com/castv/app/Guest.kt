package com.castv.app

import android.content.Context

/**
 * [INVITADO-17] Modo invitado: al prestar el teléfono o la TV se esconden listas, favoritos, historial, «Continuar»,
 * «Últimos envíos», cámaras, equipos, podcasts, radios y fotos. Se activa con un toque y se sale con el PIN de siempre
 * (`ParentalPin`); sin PIN no se puede activar. Mientras dura, el incógnito queda encendido (lo que vea el invitado no se anota)
 * y al salir vuelve al estado que tenía. Vive en `castv_guest`, fuera de los respaldos a propósito (R9): restaurar un respaldo no lo enciende.
 */
object Guest {
    private fun sp(c: Context) = c.getSharedPreferences("castv_guest", Context.MODE_PRIVATE)

    fun isOn(c: Context): Boolean = sp(c).getBoolean("on", false)

    /** Ids de las opciones de «Más» que el invitado no ve ni puede abrir (atajos y automatizaciones también pasan por aquí). */
    val HIDDEN: Set<Int> = setOf(
        4,                       // listas de reproducción
        15, 18, 19, 17,          // reproducir enlace (historial), carpetas, incógnito, respaldo
        21, 22, 23, 26, 32, 33,  // lo más visto, favoritos, continuar, resumen, recién añadidas y nunca reproducidas
        34, 35, 36, 37,          // cámaras, añadir cámara, compartir con PC, mis equipos
        42, 47, 88, 89, 90,              // fotos a la TV, ver fotos y buscar en ellas
        43, 44, 45, 46,          // podcasts y radio
        49,                      // últimos envíos a la TV
        53, 54,                  // panel de la casa y enviar archivos por QR
        57,                      // [CAMTEL-1] cámara del teléfono en la TV
        72,                      // [MAYORES-1] modo mayores
        73,                      // [NFC-1] etiquetas NFC
        74,                      // [USB-1] memoria USB
        75,                      // [PIZARRA-1] pizarra y PDF en la TV
        91,                      // [MAGNET-53] magnet a la TV
        92,                      // [REMOTO-54] mi casa desde fuera
        93                       // [WEBCAM-49a] teléfono como webcam
    )

    fun blocks(c: Context, id: Int): Boolean = id in HIDDEN && isOn(c)

    fun enter(c: Context) {
        sp(c).edit().putBoolean("prev_incog", Store.incognito).putBoolean("on", true).apply()
        Store.incognito = true
    }

    fun leave(c: Context) {
        val prev = sp(c).getBoolean("prev_incog", false)
        sp(c).edit().putBoolean("on", false).apply()
        Store.incognito = prev
    }
}
