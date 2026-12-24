package com.castv.app

/** [WEBCAM-49a] Lógica sin Android: rutas con código, elección de tamaño y paso de YUV a NV21. */
object WebcamLogica {
    const val MAX_FALLOS = 10

    enum class Ruta { PAGINA, VIDEO, AUDIO, MALA, OTRA }

    /** [linea] es la primera línea HTTP, p. ej. «GET /123456/video HTTP/1.1». */
    fun ruta(linea: String, codigo: String): Ruta {
        val p = linea.split(' ')
        if (p.size < 2 || p[0] != "GET") return Ruta.OTRA
        val partes = p[1].substringBefore('?').split('/').filter { it.isNotEmpty() }
        if (partes.isEmpty() || partes[0] == "favicon.ico") return Ruta.OTRA
        if (partes[0] != codigo) return Ruta.MALA
        return when {
            partes.size == 1 -> Ruta.PAGINA
            partes.size == 2 && partes[1] == "video" -> Ruta.VIDEO
            partes.size == 2 && partes[1] == "audio" -> Ruta.AUDIO
            else -> Ruta.OTRA
        }
    }

    /** [WEBCAM-49b] Cabecera WAV (PCM de 16 bits, un canal) para un flujo sin final conocido. */
    fun cabeceraWav(hz: Int): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(Int.MAX_VALUE).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(hz).putInt(hz * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(Int.MAX_VALUE - 36)
        return b.array()
    }

    /** Índice del tamaño más cercano en píxeles al pedido; -1 si no hay ninguno. */
    fun tamano(disponibles: List<Pair<Int, Int>>, ancho: Int, alto: Int): Int {
        val meta = ancho.toLong() * alto
        return disponibles.indices.minByOrNull { Math.abs(disponibles[it].first.toLong() * disponibles[it].second - meta) } ?: -1
    }

    /** Copia los tres planos de YUV_420_888 a NV21 (Y y luego V,U intercalados). */
    fun nv21(
        ancho: Int, alto: Int,
        y: ByteArray, pasoFilaY: Int,
        u: ByteArray, v: ByteArray, pasoFilaUv: Int, pasoPixelUv: Int,
        salida: ByteArray
    ) {
        for (f in 0 until alto) System.arraycopy(y, f * pasoFilaY, salida, f * ancho, ancho)
        var o = ancho * alto
        for (f in 0 until alto / 2) {
            for (c in 0 until ancho / 2) {
                val i = f * pasoFilaUv + c * pasoPixelUv
                salida[o++] = v[i]
                salida[o++] = u[i]
            }
        }
    }
}
