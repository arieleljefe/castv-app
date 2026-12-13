package com.castv.app

import android.content.Context

/**
 * [DESFASE-26a] Ajuste del audio contra el video, por canal, para lo que CASTV manda a la TV uniendo audio y video
 * (canales con audio aparte y HLS fMP4: `MediaServer.TsMux.join`). Positivo = el audio suena más tarde.
 *
 * Se guarda en `castv` › `avsync_<número>`, donde el número sale del enlace sin la parte después de «?» (así no cambia con las
 * sesiones). No se guarda el enlace (R9). Entra en el respaldo porque `castv` viaja entero.
 */
object AvSync {
    const val MAX_MS = 2000
    const val STEP_MS = 100

    @Volatile private var app: Context? = null

    /** Lo llama `MediaServer` al crearse: el flujo en vivo no tiene contexto propio. */
    fun attach(ctx: Context) { app = ctx.applicationContext }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE)

    private fun key(url: String): String = "avsync_" + url.substringBefore('?').hashCode()

    fun get(ctx: Context, url: String): Int = prefs(ctx).getInt(key(url), 0).coerceIn(-MAX_MS, MAX_MS)

    fun set(ctx: Context, url: String, ms: Int) {
        val v = ms.coerceIn(-MAX_MS, MAX_MS)
        val e = prefs(ctx).edit()
        if (v == 0) e.remove(key(url)) else e.putInt(key(url), v)
        e.apply()
    }

    /** Para el servidor: 0 si no hay ajuste o si algo falla. */
    fun offsetMs(url: String): Int {
        val c = app ?: return 0
        return try { get(c, url) } catch (_: Exception) { 0 }
    }

    fun fmt(ms: Int): String =
        if (ms == 0) "0 ms" else (if (ms > 0) "+" else "\u2212") + Math.abs(ms) + " ms"
}
