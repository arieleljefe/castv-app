package com.castv.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [ENVIOS-TV-1] Últimos envíos a la TV, para volver a mandarlos con un toque (Más › «Últimos envíos a la TV»).
 * Guarda hasta 10 enlaces (canales, radios, podcasts, videos del Navegador) y 5 archivos del teléfono (video o música).
 * Vive en sus propias preferencias (`castv_sends`), FUERA de los respaldos a propósito: los enlaces pueden llevar
 * usuario y clave (R9). No guarda nada en modo incógnito. Nunca escribe enlaces en el /log.
 * [GRAFICAS-38b] El conteo de envíos de «Tu resumen» ya NO sale de aquí (la lista es corta y no anota todo): se suma en TvController.setUriAndPlay.
 */
object SendHistory {
    const val KIND_LINK = "link"
    const val KIND_VIDEO = "video"
    const val KIND_MUSIC = "music"
    private const val PREFS = "castv_sends"
    private const val MAX_LINKS = 10
    private const val MAX_LOCAL = 5

    /** Un envío. `url` solo en enlaces; `id` solo en archivos del teléfono. */
    data class Sent(val kind: String, val url: String, val title: String, val id: Long, val t: Long) {
        val key: String get() = if (kind == KIND_LINK) "l:$url" else "$kind:$id"
    }

    fun link(url: String, title: String) = Sent(KIND_LINK, url, title, 0L, 0L)

    fun local(id: Long, music: Boolean, title: String) =
        Sent(if (music) KIND_MUSIC else KIND_VIDEO, "", title, id, 0L)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(ctx: Context): List<Sent> {
        val raw = prefs(ctx).getString("list", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val kind = o.optString("k", "")
                if (kind != KIND_LINK && kind != KIND_VIDEO && kind != KIND_MUSIC) null
                else Sent(kind, o.optString("u", ""), o.optString("n", ""), o.optLong("i", 0L), o.optLong("t", 0L))
            }
        } catch (e: Exception) { emptyList() }
    }

    private fun write(ctx: Context, l: List<Sent>) {
        try {
            val arr = JSONArray()
            for (x in l) arr.put(JSONObject().put("k", x.kind).put("u", x.url).put("n", x.title).put("i", x.id).put("t", x.t))
            prefs(ctx).edit().putString("list", arr.toString()).apply()
        } catch (e: Exception) { DebugLog.err("ENVIOS-TV", e) }
    }

    /** Anota (o sube al principio) un envío que el TV aceptó. En modo incógnito no hace nada. */
    @Synchronized
    fun add(ctx: Context, s: Sent) {
        if (Store.incognito) return
        if (s.kind == KIND_LINK && s.url.isBlank()) return
        val all = read(ctx).filter { it.key != s.key }.toMutableList()
        all.add(0, s.copy(t = System.currentTimeMillis()))
        val links = all.filter { it.kind == KIND_LINK }.take(MAX_LINKS)
        val local = all.filter { it.kind != KIND_LINK }.take(MAX_LOCAL)
        write(ctx, (links + local).sortedByDescending { it.t })
    }

    /** Del más reciente al más antiguo. */
    fun list(ctx: Context): List<Sent> = read(ctx).sortedByDescending { it.t }

    @Synchronized
    fun remove(ctx: Context, key: String) {
        write(ctx, read(ctx).filter { it.key != key })
    }

    /** [DESHACER-3] Devuelve un envío quitado, con su hora de antes. */
    @Synchronized
    fun restore(ctx: Context, s: Sent) {
        val all = read(ctx)
        if (all.any { it.key == s.key }) return
        write(ctx, (all + s).sortedByDescending { it.t })
    }

    @Synchronized
    fun clear(ctx: Context) {
        prefs(ctx).edit().remove("list").apply()
    }

    /** «ahora», «hace 5 min», «hace 3 h», «hace 2 d». */
    fun ago(t: Long, now: Long = System.currentTimeMillis()): String {
        val s = (now - t) / 1000
        return when {
            t <= 0L -> ""
            s < 60 -> "ahora"
            s < 3600 -> "hace ${s / 60} min"
            s < 86400 -> "hace ${s / 3600} h"
            else -> "hace ${s / 86400} d"
        }
    }
}
