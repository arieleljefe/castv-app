package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [NAV-2] Datos del navegador (Navegador): favoritos, historial y pestañas abiertas. Todo en `castv_nav`.
 * - Favoritos (`favs`): son también los sitios de «Mis sitios» ([WEB-ANCLAS-1]); viajan en el respaldo (Backup). El historial y las pestañas NO viajan: son de este teléfono.
 * - Historial (`hist`): solo de pestañas normales, nunca de las privadas; máximo [MAX_HIST]; una dirección repetida seguida solo sube.
 * - Pestañas (`tabs`): solo las normales; las privadas jamás se guardan.
 * Solo se guardan direcciones http y https.
 * [LECTURA-29] `reader_sp`: tamaño del texto del modo lectura (no viaja en el respaldo).
 * [LEER-28] «Leer después» (`later`): páginas guardadas sin conexión en `filesDir/nav_offline`; solo de pestañas normales; NO viajan en el respaldo (la lista sin sus archivos no serviría).
 * [NAV-5] Permisos de sitio (`site_perms`): qué sitios https tienen «Siempre» cámara, micrófono o ubicación. No viajan en el respaldo.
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
        val k = iconKey(url)
        if (k.isNotEmpty() && favs(ctx).none { iconKey(it.url) == k }) iconFile(ctx, k).delete()   // [WEB-ANCLAS-3]
    }

    /** [DESHACER-3] Quita un favorito y devuelve cómo ponerlo otra vez en su lugar, con su logo. */
    fun removeFavConVuelta(ctx: Context, url: String): () -> Unit {
        val antes = favs(ctx)
        val donde = antes.indexOfFirst { it.url == url }
        if (donde < 0) return {}
        val e = antes[donde]
        val k = iconKey(url)
        val logo = if (k.isEmpty()) null else iconFile(ctx, k).takeIf { it.exists() }?.let { f -> try { f.readBytes() } catch (ex: Exception) { null } }
        removeFav(ctx, url)
        return {
            val cur = favs(ctx)
            if (cur.none { it.url == url } && cur.size < MAX_FAVS) {
                write(ctx, "favs", cur.toMutableList().apply { add(donde.coerceAtMost(size), e) })
                if (logo != null) try {
                    val f = iconFile(ctx, k)
                    f.parentFile?.mkdirs()
                    f.writeBytes(logo)
                } catch (ex: Exception) { DebugLog.err("NAV devolver-logo", ex) }
            }
        }
    }

    // ------------------------------------------------------------------ [WEB-ANCLAS-3] Logos de «Mis sitios»

    /** Dominio sin «www.» ni «m.»; vacío si no es una dirección web. */
    private fun iconKey(url: String): String {
        if (!isWeb(url)) return ""
        val h = try { android.net.Uri.parse(url).host } catch (e: Exception) { null } ?: ""
        return h.lowercase().removePrefix("www.").removePrefix("m.").filter { it.isLetterOrDigit() || it == '.' || it == '-' }
    }

    private fun iconFile(ctx: Context, key: String) = File(File(ctx.filesDir, "nav_icons"), key + ".png")

    /** Guarda el logo solo si ese dominio está en «Mis sitios» (no deja rastro de lo demás). Se queda con el más grande. */
    fun saveIcon(ctx: Context, url: String, icon: Bitmap) {
        val k = iconKey(url)
        if (k.isEmpty() || icon.width < 16 || icon.height < 16 || favs(ctx).none { iconKey(it.url) == k }) return
        try {
            val img = if (icon.width > 192 || icon.height > 192) Bitmap.createScaledBitmap(icon, 192, 192, true) else icon
            val f = iconFile(ctx, k)
            if (f.exists()) {
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                BitmapFactory.decodeFile(f.path, o)
                if (o.outWidth >= img.width) return
            }
            f.parentFile?.mkdirs()
            f.outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: Exception) { DebugLog.err("NAV guardar-logo", e) }
    }

    fun icon(ctx: Context, url: String): Bitmap? {
        val k = iconKey(url)
        if (k.isEmpty()) return null
        val f = iconFile(ctx, k)
        return if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    }

    /** [WEB-ANCLAS-2] Un favorito sin nombre toma el título de la página la primera vez que se visita (se busca por la misma
     *  dirección o, si fue a otra por una redirección, por el mismo dominio cuando solo hay uno sin nombre). Devuelve true si cambió algo. */
    fun autoTitle(ctx: Context, loadedUrl: String, pageTitle: String): Boolean {
        val t = pageTitle.trim().take(200)
        if (t.isEmpty() || t.startsWith("http://", true) || t.startsWith("https://", true) || t.equals(loadedUrl, true)) return false
        val list = favs(ctx)
        val blank = list.filter { it.title.isEmpty() }
        if (blank.isEmpty()) return false
        fun host(u: String): String = (try { android.net.Uri.parse(u).host } catch (e: Exception) { null } ?: "").removePrefix("www.").lowercase()
        val target = blank.firstOrNull { it.url == loadedUrl }
            ?: blank.filter { host(it.url) == host(loadedUrl) && host(loadedUrl).isNotEmpty() }.singleOrNull()
            ?: return false
        write(ctx, "favs", list.map { if (it.url == target.url) Entry(t, it.url, it.time) else it })
        return true
    }

    /** [WEB-ANCLAS-1] Cambia el nombre de un favorito sin moverlo de sitio. Nombre vacío = se muestra el dominio
     *  hasta la primera visita y después el título de la página ([WEB-ANCLAS-2]). */
    fun renameFav(ctx: Context, url: String, title: String) {
        val t = title.trim().take(200)
        write(ctx, "favs", favs(ctx).map { if (it.url == url) Entry(t, it.url, it.time) else it })
    }

    // ------------------------------------------------------------------ [WEB-ANCLAS-4] «Mis sitios» al abrir pestaña nueva

    fun sitesOnNewTab(ctx: Context): Boolean = sp(ctx).getBoolean("sites_new_tab", true)

    fun setSitesOnNewTab(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean("sites_new_tab", on).apply() }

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

    /** [DESHACER-3] Quita una visita y devuelve cómo ponerla otra vez en su lugar. */
    fun removeHistoryConVuelta(ctx: Context, url: String, time: Long): () -> Unit {
        val antes = history(ctx)
        val donde = antes.indexOfFirst { it.url == url && it.time == time }
        if (donde < 0) return {}
        val e = antes[donde]
        removeHistory(ctx, url, time)
        return {
            val cur = history(ctx)
            if (cur.none { it.url == url && it.time == time })
                write(ctx, "hist", cur.toMutableList().apply { add(donde.coerceAtMost(size), e) }.take(MAX_HIST))
        }
    }

    fun clearHistory(ctx: Context) {
        sp(ctx).edit().remove("hist").apply()
    }

    // ------------------------------------------------------------------ [LEER-28] Leer después (páginas guardadas sin conexión)

    const val MAX_LATER = 30
    const val MAX_LATER_BYTES = 100L * 1024 * 1024

    /** Carpeta interna (no se ve en Descargas ni viaja en el respaldo) con un archivo `<id>.mht` por página. */
    fun laterDir(ctx: Context) = File(ctx.filesDir, "nav_offline")

    /** El `time` de la entrada es su número: da el nombre del archivo. */
    fun laterFile(ctx: Context, e: Entry) = File(laterDir(ctx), e.time.toString() + ".mht")

    /** Páginas guardadas, la más nueva primero; solo las que todavía tienen su archivo. */
    fun later(ctx: Context): List<Entry> = read(ctx, "later").filter { laterFile(ctx, it).exists() }

    fun laterBytes(ctx: Context): Long = later(ctx).sumOf { laterFile(ctx, it).length() }

    /** Anota una página ya guardada en `<id>.mht`. Una copia más vieja de la misma dirección se reemplaza; si se pasa de
     *  [MAX_LATER] páginas o [MAX_LATER_BYTES], se quitan las más viejas. Devuelve cuántas se quitaron por el tope. */
    fun addLater(ctx: Context, title: String, url: String, id: Long): Int {
        if (!isWeb(url)) return 0
        val all = read(ctx, "later")
        for (o in all) if (o.url == url) laterFile(ctx, o).delete()
        var list = listOf(Entry(title.trim().take(200), url, id)) + all.filter { it.url != url && laterFile(ctx, it).exists() }
        var removed = 0
        while (list.size > 1 && (list.size > MAX_LATER || list.sumOf { laterFile(ctx, it).length() } > MAX_LATER_BYTES)) {
            laterFile(ctx, list.last()).delete()
            list = list.dropLast(1)
            removed++
        }
        write(ctx, "later", list)
        return removed
    }

    fun removeLater(ctx: Context, e: Entry) {
        laterFile(ctx, e).delete()
        write(ctx, "later", read(ctx, "later").filter { it.time != e.time })
    }

    fun clearLater(ctx: Context) {
        for (o in read(ctx, "later")) laterFile(ctx, o).delete()
        sp(ctx).edit().remove("later").apply()
    }

    // ------------------------------------------------------------------ [LECTURA-29] Modo lectura

    const val READER_MIN = 14
    const val READER_MAX = 44

    /** Tamaño del texto del lector en sp (propio, no es el «Tamaño del texto» de las páginas; no viaja en el respaldo). */
    fun readerSize(ctx: Context): Int = sp(ctx).getInt("reader_sp", 24).coerceIn(READER_MIN, READER_MAX)

    fun setReaderSize(ctx: Context, v: Int) { sp(ctx).edit().putInt("reader_sp", v.coerceIn(READER_MIN, READER_MAX)).apply() }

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

    // ------------------------------------------------------------------ [NAV-5] Permisos de sitio

    const val KIND_CAM = "cam"
    const val KIND_MIC = "mic"
    const val KIND_GEO = "geo"
    private const val MAX_SITES = 200

    /** «https://host» o «https://host:puerto» en minúsculas; vacío si no es una dirección web. */
    fun siteKey(raw: String): String {
        return try {
            val u = android.net.Uri.parse(raw.trim())
            val sch = (u.scheme ?: "").lowercase()
            val host = (u.host ?: "").lowercase()
            if ((sch != "http" && sch != "https") || host.isEmpty()) ""
            else sch + "://" + host + (if (u.port != -1) ":" + u.port else "")
        } catch (e: Exception) { "" }
    }

    private fun readSites(ctx: Context): JSONObject =
        try { JSONObject(sp(ctx).getString("site_perms", "{}") ?: "{}") }
        catch (e: Exception) { DebugLog.err("NAV leer-permisos", e); JSONObject() }

    private fun kindsOf(a: JSONArray?): Set<String> {
        val out = LinkedHashSet<String>()
        if (a != null) {
            for (i in 0 until a.length()) {
                val s = a.optString(i)
                if (s.isNotEmpty()) out.add(s)
            }
        }
        return out
    }

    fun siteAllows(ctx: Context, site: String, kind: String): Boolean =
        kindsOf(readSites(ctx).optJSONArray(site)).contains(kind)

    /** Recuerda «Siempre» para [kinds] en [site] (el que llama ya comprobó que es https y que la pestaña no es privada). */
    fun allowSite(ctx: Context, site: String, kinds: List<String>) {
        if (site.isEmpty()) return
        val o = readSites(ctx)
        if (!o.has(site) && o.length() >= MAX_SITES) return
        val all = LinkedHashSet<String>(kindsOf(o.optJSONArray(site)))
        all.addAll(kinds)
        val a = JSONArray()
        for (k in all) a.put(k)
        o.put(site, a)
        sp(ctx).edit().putString("site_perms", o.toString()).apply()
    }

    /** Sitios con permisos guardados, por orden alfabético. */
    fun sitePerms(ctx: Context): List<Pair<String, Set<String>>> {
        val o = readSites(ctx)
        val out = ArrayList<Pair<String, Set<String>>>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val kinds = kindsOf(o.optJSONArray(k))
            if (kinds.isNotEmpty()) out.add(Pair(k, kinds))
        }
        return out.sortedBy { it.first }
    }

    fun revokeSite(ctx: Context, site: String) {
        val o = readSites(ctx)
        o.remove(site)
        sp(ctx).edit().putString("site_perms", o.toString()).apply()
    }

    fun clearSitePerms(ctx: Context) {
        sp(ctx).edit().remove("site_perms").apply()
    }
}
