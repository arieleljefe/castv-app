package com.castv.app

/** [Etapa 14-C] Arma las URL que se mandan al TV, sacado de MainActivity. Mismas URL que antes. */
object TvSend {
    /** Enlace de internet (mp4 o m3u8) servido por /relay del teléfono. */
    fun relayUrl(phoneIp: String, url: String, hls: Boolean): String {
        val token = android.util.Base64.encodeToString(url.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "http://$phoneIp:${ServerPort.port}/relay/$token.${if (hls) "m3u8" else "mp4"}"
    }

    /** [LIVE-1] Canal HLS (.m3u8) entregado por el teléfono como un solo flujo TS continuo (/live). */
    fun liveUrl(phoneIp: String, url: String): String {
        val token = android.util.Base64.encodeToString(url.toByteArray(Charsets.UTF_8),
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "http://$phoneIp:${ServerPort.port}/live/$token.ts"
    }

    /** [ESPEJO-1] Pantalla del teléfono duplicada, entregada como flujo TS en vivo (/mirror). */
    fun mirrorUrl(phoneIp: String): String = "http://$phoneIp:${ServerPort.port}/mirror/pantalla.ts"

    /** [CAMARAS-TV-1] Una cámara RTSP vista en la TV, entregada como TS por /camara. El número cambia en cada envío (la TV no reutiliza lo anterior). */
    fun camUrl(phoneIp: String, n: Int): String = "http://$phoneIp:${ServerPort.port}/camara/$n.ts"

    /** [FOTOS-TV-1a] Una foto ya reducida, servida desde la memoria del teléfono por /foto. El número cambia con cada foto. */
    fun fotoUrl(phoneIp: String, n: Int): String = "http://$phoneIp:${ServerPort.port}/foto/$n.jpg"

    /** [SEMAFORO-3] La copia convertida para la TV (ver `TvConvert`), servida por /conv. */
    fun convUrl(phoneIp: String, n: Int): String = "http://$phoneIp:${ServerPort.port}/conv/$n.mp4"

    /** [TV-UNIVERSAL-4] La página del reproductor web que abre el navegador de la TV. */
    fun webUrl(phoneIp: String): String = "http://$phoneIp:${ServerPort.port}/tv"

    /** Archivo local (música o video) servido por /audio o /video del teléfono. */
    fun mediaUrl(phoneIp: String, kind: String, id: Long, ext: String): String =
        "http://$phoneIp:${ServerPort.port}/$kind/$id.$ext"
}
