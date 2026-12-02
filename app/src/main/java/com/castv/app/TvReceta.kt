package com.castv.app

import android.content.Context

/**
 * [TV-DIAG-1 C] «Recetas» por TV: la forma de pedirle algo a la TV (tipo MIME, datos DLNA, ficha DIDL, espera antes de Play).
 * La receta [BASE] es EXACTAMENTE lo que la app hacía siempre. Las demás solo se usan (1) en «Probar esta TV › Buscar receta»
 * cuando el tono no suena con la normal y (2) como reintento automático cuando una TV (no la de perfil «clásico») RECHAZA
 * un video o canal. La primera receta que hace sonar/reproducir se guarda por IP (`castv_tvficha`, clave `r_<IP>`).
 */
object TvReceta {

    /** [alt]: usa otro tipo MIME equivalente. [proto]: full (como siempre) | simple (`http-get:*:mime:*`) | op00 (sin búsqueda).
     *  [didl]: full (como siempre) | none (metadatos vacíos). [waitMs]: espera entre SetAVTransportURI y Play. */
    class Receta(val id: String, val alt: Boolean, val proto: String, val didl: String, val waitMs: Long, val texto: String) {
        fun mimeFor(m: String): String = if (alt) altMime(m) else m
    }

    val BASE = Receta("base", false, "full", "full", 800L, "la normal (como siempre)")

    val LADDER: List<Receta> = listOf(
        BASE,
        Receta("simple", false, "simple", "full", 800L, "datos DLNA mínimos"),
        Receta("sinmeta", false, "simple", "none", 800L, "sin ficha DIDL"),
        Receta("mimealt", true, "full", "full", 800L, "otro tipo MIME"),
        Receta("mimealt-simple", true, "simple", "full", 800L, "otro tipo MIME y datos mínimos"),
        Receta("lenta", false, "full", "full", 2000L, "espera larga antes de Play"),
        Receta("lenta-sinmeta", false, "simple", "none", 2000L, "espera larga, datos mínimos y sin ficha"),
        Receta("op00", false, "op00", "full", 800L, "sin búsqueda (OP=00)")
    )

    fun altMime(m: String): String = when (m.lowercase()) {
        "audio/wav" -> "audio/x-wav"
        "audio/x-wav" -> "audio/wav"
        "audio/mpeg" -> "audio/mp3"
        "audio/mp3" -> "audio/mpeg"
        "audio/aac" -> "audio/x-aac"
        "audio/mp4" -> "audio/x-m4a"
        "audio/flac" -> "audio/x-flac"
        "video/mp4" -> "video/x-m4v"
        "video/x-matroska" -> "video/x-mkv"
        "video/mp2t" -> "video/vnd.dlna.mpeg-tts"
        else -> m
    }

    fun porId(id: String): Receta? = LADDER.firstOrNull { it.id == id }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("castv_tvficha", Context.MODE_PRIVATE)

    /** Receta guardada para la TV [ip] (null = ninguna: se usa la normal). [ctx] null = no se puede leer. */
    fun aprendida(ctx: Context?, ip: String): Receta? {
        if (ctx == null) return null
        return try {
            val id = prefs(ctx).getString("r_$ip", null) ?: return null
            porId(id)?.takeIf { it.id != "base" }
        } catch (e: Exception) { null }
    }

    fun guardar(ctx: Context?, ip: String, id: String) {
        if (ctx == null) return
        try { prefs(ctx).edit().putString("r_$ip", id).apply() } catch (e: Exception) { }
        DebugLog.add("TV RECETA: guardada «$id» para $ip")
    }

    fun borrar(ctx: Context?, ip: String) {
        if (ctx == null) return
        try { prefs(ctx).edit().remove("r_$ip").apply() } catch (e: Exception) { }
        DebugLog.add("TV RECETA: borrada la guardada de $ip")
    }
}
