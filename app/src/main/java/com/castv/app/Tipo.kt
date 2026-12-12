package com.castv.app

/**
 * [TIPO-1] Jerarquía tipográfica única (INTERFAZ-PRO punto 1). Cinco tamaños en sp para toda la app; los mismos valores
 * están en `res/values/tipo.xml` para los layouts. El escalado «Tamaño del texto» (CastvTextSize) sigue funcionando
 * porque cambia el `fontScale`, no estos valores. No tocan: la burbuja A–Z (34), el `Paint` de ImageTools y los widgets.
 */
object Tipo {
    /** Título de pantalla o de diálogo grande. */
    const val PANTALLA = 20f
    /** Título de fila (nombre del canal, video, pista, ajuste). */
    const val FILA = 16f
    /** Texto secundario (descripciones, botones, chips). */
    const val SECUNDARIO = 14f
    /** Metadato (tiempos, contadores, etiquetas pequeñas). */
    const val METADATO = 12f
    /** Cifras o iconos grandes (corazón, estrella, números destacados). */
    const val GRANDE = 24f
}
