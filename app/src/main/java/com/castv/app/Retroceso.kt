package com.castv.app

/** [PAUSA-VIVO-40b] Retroceder en un canal en vivo: se reenvía a la TV empezando más atrás en el búfer. */
object Retroceso {
    private class Envio(val url: String, val titulo: String, val mime: String, val cuando: Long)

    @Volatile private var envio: Envio? = null
    @Volatile private var vivoVisto = 0L
    @Volatile private var hasta = 0L
    @Volatile var segundos = 0
        private set

    fun enviado(url: String, titulo: String, mime: String) { envio = Envio(url, titulo, mime, System.currentTimeMillis()) }

    fun sirviendoVivo() { vivoVisto = System.currentTimeMillis() }

    /** Lo último que se envió a la TV fue un canal en vivo. */
    fun disponible() = envio.let { it != null && vivoVisto >= it.cuando }

    /** Durante unos segundos, las conexiones nuevas de la TV empiezan atrás. */
    fun pendiente() = System.currentTimeMillis() < hasta

    /** 0 = volver al directo. */
    fun ver(seg: Int, fallo: () -> Unit) {
        val e = envio ?: return
        kotlin.concurrent.thread(name = "castv-retroceso") {
            segundos = seg
            hasta = System.currentTimeMillis() + 15_000L
            if (!TvController.setUriAndPlay(e.url, e.titulo, e.mime, false)) fallo()
        }
    }
}
