package com.castv.app

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** [CINE-44b] Lógica pura de OpenSubtitles: huella del video y lectura de resultados. */
internal object OsLogica {
    const val TROZO = 65536

    class Sub(val archivo: Int, val version: String, val idioma: String, val descargas: Int, val exacto: Boolean)

    /** Huella «moviehash»: tamaño más la suma de los primeros y los últimos 64 KB en palabras de 8 bytes. */
    fun huella(tamano: Long, inicio: ByteArray, fin: ByteArray): String {
        var h = tamano
        for (b in listOf(inicio, fin)) {
            val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            while (bb.remaining() >= 8) h += bb.long
        }
        return java.lang.Long.toHexString(h).padStart(16, '0')
    }

    /** Los que coinciden con la huella van primero; después, los más descargados. */
    fun resultados(json: String): List<Sub> {
        val a = JSONObject(json).optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val at = a.getJSONObject(i).optJSONObject("attributes") ?: return@mapNotNull null
            val f = at.optJSONArray("files")?.optJSONObject(0) ?: return@mapNotNull null
            val version = if (at.isNull("release")) "" else at.optString("release")
            Sub(f.getInt("file_id"), version.ifEmpty { f.optString("file_name") }, at.optString("language"),
                at.optInt("download_count"), at.optBoolean("moviehash_match"))
        }.sortedWith(compareByDescending<Sub> { it.exacto }.thenByDescending { it.descargas }).take(15)
    }
}
