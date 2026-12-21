package com.castv.app

import android.content.Context

/** [SALTAR-39c] Salta en la TV los tramos marcados, una sola vez cada uno para poder volver atrás a verlos. */
object SaltoTv {
    private var video = ""
    private val hechos = HashSet<Salto>()

    fun revisar(c: Context, m: MediaItem?, pos: Int): Salto? {
        if (m == null || m.id == 0L || m.isMusic) return null
        if (m.uriString != video) {
            video = m.uriString
            hechos.clear()
        }
        val s = Saltos.en(Saltos.de(c, m.uriString, m.name), pos * 1000) ?: return null
        return if (hechos.add(s)) s else null
    }
}
