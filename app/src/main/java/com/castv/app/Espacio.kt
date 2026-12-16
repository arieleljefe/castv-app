package com.castv.app

import java.util.Locale

/** [ESPACIO-1] Texto claro del espacio libre para los avisos antes de grabar o descargar. */
object Espacio {
    /** Bytes en palabras: «850 MB», «2,4 GB». */
    fun texto(bytes: Long): String {
        val mb = bytes / 1048576.0
        return if (mb < 1024) String.format(Locale.getDefault(), "%.0f MB", mb)
        else String.format(Locale.getDefault(), "%.1f GB", mb / 1024.0)
    }
}
