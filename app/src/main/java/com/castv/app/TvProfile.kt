package com.castv.app

/** [COMPAT-TV-1b] Cada TV tiene su forma de pedir y aguantar el video en vivo. Aquí se elige el perfil a partir de la TV
 *  elegida (`TvController`). Para una TV nueva basta añadir un perfil y su regla en [current]; el resto de la app no cambia. */
object TvProfile {

    /** [quickStart]: contestarle a la TV al instante y leer la lista del canal después (relleno con paquetes TS nulos mientras tanto).
     *  [fillAfterMs]: segundos sin datos del canal antes de empezar a rellenar. */
    data class Profile(val id: String, val quickStart: Boolean, val fillAfterMs: Long, val reason: String)

    /** Hisense/Vidaa (la de casa): se queda como siempre. */
    private fun classic(reason: String) = Profile("clasico", false, 5_000L, reason)

    /** Cualquier otra TV (p. ej. TCL con Google TV): respuesta inmediata y relleno desde el primer segundo. */
    private fun quick(reason: String) = Profile("rapido", true, 1_000L, reason)

    fun current(): Profile {
        val port = TvController.tvPort
        val ctl = TvController.controlPath
        return if (port == 38400 || ctl.contains("mingusavtr", ignoreCase = true))
            classic("puerto $port, ruta de control $ctl")
        else
            quick("puerto $port, ruta de control $ctl")
    }
}
