package com.castv.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * [NAV-2] Datos del navegador (Más › Navegador): favoritos, historial y pestañas abiertas. Todo en `castv_nav`.
 * - Favoritos (`favs`): viajan en el respaldo (Backup). El historial y las pestañas NO viajan: son de este teléfono.
 * - Historial (`hist`): solo de pestañas normales, nunca de las privadas; máximo [MAX_HIST]; una dirección repetida seguida solo sube.
 * - Pestañas (`tabs`): solo las normales; las privadas jamás se guardan.
 * Solo se guardan direcciones http y https.
 */
object NavStore {
    private const val FILE = "castv_nav"
    const val MAX_HIST = 500
    const val MAX_FAVS = 300

    class Entry(val title: String, val url: String, val time: Long)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isWeb(url: String?): Boolean {
        val u = (url ?: "").lowercase()
        return u.startsWith("http://") || u.startsWith("https://")
    }

    private fun read(ctx: Context, key: String): List<Entry> {
        val raw = sp(ctx).getString(key, null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Entry>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val u = o.optString("u")
                if (isWeb(u)) out.add(Entry(o.optString("t"), u, o.optLong("d")))
            }
            out
        } catch (e: Exception) { DebugLog.err("NAV leer-$key", e); emptyList() }
    }

    private fun write(ctx: Context, key: String, list: List<Entry>) {
        val a = JSONArray()
        for (e in list) a.put(JSONObject().put("t", e.title).put("u", e.url).put("d", e.time))
        sp(ctx).edit().putString(key, a.toString()).apply()
    }

    // ------------------------------------------------------------------ Favoritos (el más nuevo primero)

    fun favs(ctx: Context): List<Entry> = read(ctx, "favs")

    fun isFav(ctx: Context, url: String): Boolean = favs(ctx).any { it.url == url }

    /** true = agregado; false = ya estaba, no es web o se llegó al máximo. */
    fun addFav(ctx: Context, title: String, url: String): Boolean {
        if (!isWeb(url)) return false
        val cur = favs(ctx)
        if (cur.any { it.url == url } || cur.size >= MAX_FAVS) return false
        write(ctx, "favs", listOf(Entry(title.trim().take(200), url, System.currentTimeMillis())) + cur)
        return true
    }

    fun removeFav(ctx: Context, url: String) {
        write(ctx, "favs", favs(ctx).filter { it.url != url })
    }

    // ------------------------------------------------------------------ Historial (el más nuevo primero)

    fun history(ctx: Context): List<Entry> = read(ctx, "hist")

    /** Anota una visita (solo pestañas normales; quien llama ya lo comprueba). */
    fun visit(ctx: Context, title: String, url: String) {
        if (!isWeb(url)) return
        val cur = history(ctx)
        val first = cur.firstOrNull()
        val t = title.trim().take(200)
        val now = System.currentTimeMillis()
        val next = if (first != null && first.url == url) {
            listOf(Entry(if (t.isNotEmpty()) t else first.title, url, now)) + cur.drop(1)
        } else listOf(Entry(t, url, now)) + cur
        write(ctx, "hist", next.take(MAX_HIST))
    }

    fun removeHistory(ctx: Context, url: String, time: Long) {
        write(ctx, "hist", history(ctx).filter { !(it.url == url && it.time == time) })
    }

    fun clearHistory(ctx: Context) {
        sp(ctx).edit().remove("hist").apply()
    }

    // ------------------------------------------------------------------ Pestañas abiertas (solo normales)

    /** Guarda las direcciones de las pestañas normales y cuál estaba abierta ([current] es el índice dentro de [urls]). */
    fun saveTabs(ctx: Context, urls: List<String>, titles: List<String>, current: Int) {
        val web = ArrayList<Entry>()
        var cur = 0
        for ((i, u) in urls.withIndex()) {
            if (!isWeb(u)) continue
            if (i == current) cur = web.size
            web.add(Entry(titles.getOrElse(i) { "" }, u, 0L))
        }
        write(ctx, "tabs", web)
        sp(ctx).edit().putInt("tabs_cur", cur).apply()
    }

    fun savedTabs(ctx: Context): List<Entry> = read(ctx, "tabs")

    fun savedCurrent(ctx: Context): Int = sp(ctx).getInt("tabs_cur", 0)
}
