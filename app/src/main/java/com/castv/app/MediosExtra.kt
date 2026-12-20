package com.castv.app

/**
 * [14c] Lógica pura de lo que Jellyfin, Emby y Plex saben de ti (sin Android, para probarla): el nombre de la carpeta
 * «Continuar viendo», cómo se cuenta por dónde ibas y el texto que se muestra junto a cada archivo.
 */
object MediosExtra {

    /** Carpeta virtual que sale primero en la raíz del servidor cuando hay algo a medias. */
    const val CONTINUAR = "▶ Continuar viendo"

    /** Jellyfin y Emby cuentan el avance en «ticks» de 100 ns; 10.000 ticks = 1 ms. */
    fun ticksAMs(ticks: Long): Long = if (ticks <= 0L) 0L else ticks / 10_000L

    /** «12 min» o «1 h 05 min»; nunca menos de «1 min». */
    fun duracion(ms: Long): String {
        val min = ((ms + 30_000L) / 60_000L).coerceAtLeast(1L)
        return if (min < 60L) "$min min" else String.format(java.util.Locale.ROOT, "%d h %02d min", min / 60L, min % 60L)
    }

    /** En «Continuar viendo» un episodio dice de qué serie es: «Serie · 03 · Título». */
    fun conSerie(serie: String, nombre: String): String =
        if (serie.isBlank()) nombre else JellyfinLogica.limpio(serie) + " · " + nombre

    /** Lo que se escribe bajo el nombre: «✓ visto», «seguir en 12 min» o nada. Menos de 1 minuto de avance no cuenta. */
    fun estado(visto: Boolean, avanceMs: Long): String =
        if (visto) "✓ visto" else if (avanceMs >= 60_000L) "seguir en " + duracion(avanceMs) else ""
}
