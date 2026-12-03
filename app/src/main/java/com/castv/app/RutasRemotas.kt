package com.castv.app

/** [FTP-4] Nombres y rutas que vienen de otro equipo: nunca se confía en ellos para escribir fuera de la carpeta de bajadas. */
object RutasRemotas {

    /** Sin separadores ni puntos al principio (así «..» no puede subir de carpeta); si queda vacío, [vacio]. */
    fun limpio(name: String, vacio: String = "archivo"): String =
        name.replace('/', '_').replace('\\', '_').trimStart('.').ifEmpty { vacio }

    /** «Carpeta/sub/archivo.txt» → [Carpeta, sub, archivo.txt]. */
    fun partir(rel: String): List<String> = rel.split('/').filter { it.isNotEmpty() }
}
