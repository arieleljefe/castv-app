package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * [PODCASTS-1a] Lector de RSS de podcasts: baja el RSS, saca el título y los episodios (enlace de audio, fecha y duración).
 * Solo lectura y solo http o https; el audio de cada episodio se reproduce por el mismo camino que «Reproducir enlace».
 */
object PodcastRss {
    class Episode(val title: String, val url: String, val date: Long, val durSec: Int)
    class Feed(val url: String, val title: String, val episodes: List<Episode>, val image: String = "")   // [VIAJE-2c] image

    private const val MAX_BYTES = 6 * 1024 * 1024   // un RSS enorme no debe llenar la memoria
    private const val MAX_EPISODES = 300

    /** Baja y lee un RSS. Falla con un mensaje corto y claro (se muestra tal cual). Si la dirección es una página web con el RSS
     *  anunciado dentro, se sigue ese RSS una vez. */
    fun fetch(url: String): Feed {
        val first = download(url.trim())
        val text = first.first
        if (looksXml(text)) return parse(first.second, text)
        val alt = findFeedLink(text, first.second)
        if (alt != null) {
            val second = download(alt)
            if (looksXml(second.first)) return parse(second.second, second.first)
        }
        throw Exception("Eso no parece el RSS de un podcast")
    }

    private fun looksXml(t: String): Boolean {
        val head = t.trimStart().take(400).lowercase()
        return head.startsWith("<?xml") || head.startsWith("<rss") || head.startsWith("<feed")
    }

    /** Busca en una página web la etiqueta que anuncia su RSS. */
    private fun findFeedLink(html: String, base: String): String? {
        val tags = Regex("<link[^>]+>", RegexOption.IGNORE_CASE).findAll(html.take(200_000))
        for (m in tags) {
            val tag = m.value
            if (!Regex("application/(rss|atom)\\+xml", RegexOption.IGNORE_CASE).containsMatchIn(tag)) continue
            val href = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: continue
            return try { URL(URL(base), href.replace("&amp;", "&")).toString() } catch (e: Exception) { null }
        }
        return null
    }

    /** Devuelve (texto, dirección final) siguiendo hasta 5 redirecciones (también de http a https). */
    private fun download(start: String): Pair<String, String> {
        var cur = start
        for (hop in 0..5) {
            val low = cur.lowercase()
            if (!low.startsWith("http://") && !low.startsWith("https://")) throw Exception("El enlace debe empezar con http:// o https://")
            val c = URL(cur).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 15_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "CASTV")
                c.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml, */*")
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw Exception("El sitio redirige sin decir a dónde")
                    cur = URL(URL(cur), loc).toString()
                    continue
                }
                if (code != 200) throw Exception("El sitio contestó con error $code")
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                c.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BYTES) throw Exception("El RSS es demasiado grande")
                    }
                }
                return Pair(String(out.toByteArray(), Charsets.UTF_8), cur)
            } finally {
                c.disconnect()
            }
        }
        throw Exception("Demasiadas redirecciones")
    }

    private fun parse(feedUrl: String, xml: String): Feed {
        val p = android.util.Xml.newPullParser()
        p.setInput(java.io.StringReader(xml))
        var channelTitle = ""
        var image = ""
        var inImage = false
        var inItem = false
        var iTitle = ""; var iUrl = ""; var iType = ""; var iDate = 0L; var iDur = 0
        val eps = ArrayList<Episode>()
        var ev = p.eventType
        while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT && eps.size < MAX_EPISODES) {
            if (ev == org.xmlpull.v1.XmlPullParser.START_TAG) {
                when (p.name.lowercase()) {
                    "item" -> { inItem = true; iTitle = ""; iUrl = ""; iType = ""; iDate = 0L; iDur = 0 }
                    "title" -> {
                        val t = safeText(p)
                        if (inItem) iTitle = t else if (channelTitle.isEmpty()) channelTitle = t
                    }
                    "itunes:image" -> if (!inItem) p.getAttributeValue(null, "href")?.let { image = it.trim() }
                    "image" -> if (!inItem) inImage = true
                    "url" -> if (inImage && image.isEmpty()) image = safeText(p)
                    "enclosure" -> if (inItem) {
                        iUrl = p.getAttributeValue(null, "url") ?: ""
                        iType = p.getAttributeValue(null, "type") ?: ""
                    }
                    "pubdate" -> if (inItem) iDate = parseDate(safeText(p))
                    "itunes:duration" -> if (inItem) iDur = parseDur(safeText(p))
                }
            } else if (ev == org.xmlpull.v1.XmlPullParser.END_TAG && p.name.lowercase() == "item") {
                inItem = false
                val tl = iType.lowercase()
                val ok = iUrl.startsWith("http", ignoreCase = true) &&
                    (tl.startsWith("audio") || tl.startsWith("video") || tl.isEmpty() || tl.contains("mpeg") || tl.contains("mp4"))
                if (ok) eps.add(Episode(iTitle.ifBlank { "Episodio" }, iUrl.trim(), iDate, iDur))
            }
            if (ev == org.xmlpull.v1.XmlPullParser.END_TAG && p.name.lowercase() == "image") inImage = false
            ev = try { p.next() } catch (e: Exception) { if (eps.isEmpty()) throw Exception("El RSS está dañado") else org.xmlpull.v1.XmlPullParser.END_DOCUMENT }
        }
        if (eps.isEmpty()) throw Exception("No encontré episodios con audio en ese RSS")
        eps.sortByDescending { it.date }   // el más nuevo primero (los que no traen fecha quedan al final)
        return Feed(feedUrl, channelTitle.ifBlank { "Podcast" }, eps, image)
    }

    private fun safeText(p: org.xmlpull.v1.XmlPullParser): String =
        try { p.nextText().trim() } catch (e: Exception) { "" }

    private fun parseDate(s: String): Long {
        val fmts = arrayOf("EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm Z")
        for (f in fmts) {
            try { return SimpleDateFormat(f, Locale.US).parse(s.trim())?.time ?: continue } catch (e: Exception) { }
        }
        return 0L
    }

    /** «1:02:03», «45:10» o segundos sueltos. */
    private fun parseDur(s: String): Int {
        val parts = s.trim().split(":")
        return try {
            when (parts.size) {
                1 -> parts[0].toDouble().toInt()
                2 -> parts[0].toInt() * 60 + parts[1].toDouble().toInt()
                3 -> parts[0].toInt() * 3600 + parts[1].toInt() * 60 + parts[2].toDouble().toInt()
                else -> 0
            }
        } catch (e: Exception) { 0 }
    }
}

/**
 * [PODCASTS-1b] Suscripciones a podcasts (`castv_pod`, clave `subs`; viajan en el respaldo). De cada una se guarda el RSS, el título
 * y la fecha del episodio más nuevo que ya viste (`seen`): los episodios con fecha mayor cuentan como «nuevos».
 */
object PodStore {
    private const val FILE = "castv_pod"
    const val MAX_SUBS = 60

    class Sub(val url: String, val title: String, val seen: Long)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun subs(ctx: Context): List<Sub> {
        val raw = sp(ctx).getString("subs", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Sub>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val u = o.optString("u")
                if (u.startsWith("http", ignoreCase = true)) out.add(Sub(u, o.optString("t"), o.optLong("s")))
            }
            out
        } catch (e: Exception) { DebugLog.err("PODCASTS leer", e); emptyList() }
    }

    private fun write(ctx: Context, list: List<Sub>) {
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("u", s.url).put("t", s.title).put("s", s.seen))
        sp(ctx).edit().putString("subs", a.toString()).apply()
    }

    fun isSub(ctx: Context, url: String): Boolean = subs(ctx).any { it.url == url }

    /** true = suscrito; false = ya estaba o se llegó al máximo. Lo que ya existe cuenta como visto: «nuevos» son solo los que salgan después. */
    fun add(ctx: Context, url: String, title: String, newest: Long): Boolean {
        val cur = subs(ctx)
        if (cur.any { it.url == url } || cur.size >= MAX_SUBS) return false
        write(ctx, cur + Sub(url, title.take(200), newest))
        return true
    }

    fun remove(ctx: Context, url: String) = write(ctx, subs(ctx).filter { it.url != url })

    fun markSeen(ctx: Context, url: String, newest: Long) {
        write(ctx, subs(ctx).map { if (it.url == url && newest > it.seen) Sub(it.url, it.title, newest) else it })
    }
}

/**
 * [PODCASTS-2] Buscador de podcasts: catálogo abierto de Apple (iTunes Search API, sin clave ni cuenta; unas 20 consultas por minuto).
 * Devuelve el RSS de cada podcast, que luego se abre como cualquier otro. Solo llega al catálogo lo que escribes y el país de tu teléfono.
 */
object PodSearch {
    class Hit(val name: String, val artist: String, val feedUrl: String, val episodes: Int, val genre: String)

    fun search(term: String, country: String): List<Hit> {
        val q = StringBuilder("https://itunes.apple.com/search?media=podcast&entity=podcast&limit=25&term=")
            .append(URLEncoder.encode(term.trim(), "UTF-8"))
        if (country.length == 2) q.append("&country=").append(country.uppercase(Locale.US))
        val c = URL(q.toString()).openConnection() as HttpURLConnection
        val text = try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "CASTV/1.0")
            val code = c.responseCode
            if (code != 200) throw Exception(if (code == 403 || code == 429) "Demasiadas búsquedas seguidas: prueba en un minuto" else "El catálogo contestó con error $code")
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 2 * 1024 * 1024) throw Exception("respuesta demasiado grande")
                }
            }
            String(out.toByteArray(), Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
        return hits(JSONObject(text).optJSONArray("results"))
    }

    private fun hits(arr: org.json.JSONArray?): List<Hit> {
        if (arr == null) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Hit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val feed = o.optString("feedUrl").trim()
            if (!(feed.startsWith("http://", true) || feed.startsWith("https://", true)) || !seen.add(feed)) continue
            val name = o.optString("collectionName").ifBlank { o.optString("trackName") }.trim()
            if (name.isEmpty()) continue
            out.add(Hit(name, o.optString("artistName").trim(), feed, o.optInt("trackCount"), o.optString("primaryGenreName").trim()))
        }
        return out
    }

    private fun fetch(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "CASTV/1.0")
            val code = c.responseCode
            if (code != 200) throw Exception(if (code == 403 || code == 429) "Demasiadas consultas seguidas: prueba en un minuto" else "El catálogo contestó con error $code")
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 2 * 1024 * 1024) throw Exception("respuesta demasiado grande")
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    /** [PODCASTS-3] Los podcasts más escuchados de un país (lista abierta de Apple); si ese país no tiene, los de Estados Unidos. */
    fun top(country: String): List<Hit> {
        val cc = if (country.length == 2) country.lowercase(Locale.US) else "us"
        val ids = try { topIds(cc) } catch (e: Exception) { if (cc == "us") throw e else topIds("us") }
        if (ids.isEmpty()) return emptyList()
        val look = JSONObject(fetch("https://itunes.apple.com/lookup?entity=podcast&id=" + ids.joinToString(",")))
        val byId = HashMap<String, Int>()
        ids.forEachIndexed { i, id -> byId[id] = i }
        val got = hits(look.optJSONArray("results"))
        val arr = look.optJSONArray("results")
        // se conserva el orden de la lista de más escuchados
        val order = HashMap<String, Int>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            order[o.optString("feedUrl").trim()] = byId[o.optLong("collectionId").toString()] ?: 999
        }
        return got.sortedBy { order[it.feedUrl] ?: 999 }
    }

    private fun topIds(cc: String): List<String> {
        val j = JSONObject(fetch("https://itunes.apple.com/$cc/rss/toppodcasts/limit=25/json"))
        val e = j.optJSONObject("feed")?.optJSONArray("entry") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until e.length()) {
            val id = e.optJSONObject(i)?.optJSONObject("id")?.optJSONObject("attributes")?.optString("im:id") ?: continue
            if (id.isNotBlank()) out.add(id)
        }
        return out
    }
}

/**
 * [PODCASTS-1d] Dónde te quedaste en cada episodio y a qué velocidad lo oías (`castv_podpos`, no viaja en el respaldo).
 * Claves: `pos|<enlace>` (segundos), `done|<enlace>` (escuchado), `spd|<enlace>` (velocidad del episodio) y `spd|last` (la última velocidad
 * que elegiste en un podcast: la usan los episodios que aún no tienen la suya).
 */
object PodResume {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("castv_podpos", Context.MODE_PRIVATE)

    fun pos(ctx: Context, url: String): Int = sp(ctx).getInt("pos|$url", 0)
    fun done(ctx: Context, url: String): Boolean = sp(ctx).getBoolean("done|$url", false)

    fun savePos(ctx: Context, url: String, sec: Int) {
        sp(ctx).edit().putInt("pos|$url", sec).remove("done|$url").apply()
    }

    fun markDone(ctx: Context, url: String) {
        sp(ctx).edit().remove("pos|$url").putBoolean("done|$url", true).apply()
    }

    /** Velocidad de este episodio; si no tiene, la última que elegiste; 0 = ninguna guardada. */
    fun speed(ctx: Context, url: String): Float {
        val s = sp(ctx)
        val own = s.getFloat("spd|$url", 0f)
        return if (own > 0f) own else s.getFloat("spd|last", 0f)
    }

    fun saveSpeed(ctx: Context, url: String, v: Float) {
        sp(ctx).edit().putFloat("spd|$url", v).putFloat("spd|last", v).apply()
    }
}

/**
 * [PODCASTS-1a] Más › Podcasts: hoja con tus suscripciones y «Añadir podcast» (pegar el RSS o la página del podcast);
 * al tocar un podcast salen sus episodios y al tocar un episodio se reproduce según la Salida de arriba (teléfono o TV).
 * [PODCASTS-1b] Suscripciones con «N nuevos» (se revisan al abrir) y respaldo.
 * Todo son hojas y cuadros sobre `MainActivity`: no hay pantalla nueva ni cambios del manifest.
 */
object Podcasts {
    private val cache = HashMap<String, Pair<Long, PodcastRss.Feed>>()   // RSS ya bajado (10 minutos)
    private const val CACHE_MS = 10 * 60 * 1000L
    private const val PAGE = 40   // episodios por tanda

    internal fun dp(a: Activity, v: Int): Int = (v * a.resources.displayMetrics.density).toInt()
    internal fun colr(a: Activity, id: Int): Int = ContextCompat.getColor(a, id)

    /** [MAS-VOLVER-2] Qué hacer cuando una hoja o diálogo de Podcasts o Radio se cierra con Atrás o tocando fuera: reabrir «Más».
     *  Se borra al elegir un episodio o una emisora (ya se está reproduciendo) y al usarse. */
    @Volatile internal var back: (() -> Unit)? = null
    internal fun volver() { val b = back; back = null; b?.invoke() }

    /** Hoja principal. [play0] recibe (enlace, título) y decide el destino según la Salida; [add] abre directo «Añadir podcast».
     *  [onBack] (MAS-VOLVER-2) se llama si se sale con Atrás sin elegir nada. */
    fun show(a: Activity, add: Boolean, onBack: (() -> Unit)? = null, play0: (String, String) -> Unit) {
        back = onBack
        val play: (String, String) -> Unit = { u, t -> back = null; play0(u, t) }
        if (add) { askAdd(a, play); return }
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { volver() }   // [MAS-VOLVER-2]
        val root = sheetRoot(a)
        root.addView(title(a, "Podcasts"))
        val subs = PodStore.subs(a)
        root.addView(iconAction(a, R.drawable.ic_search, "Buscar podcasts", "Por nombre o tema, sin salir de la app") { sheet.dismiss(); askSearch(a, play) })   // [PODCASTS-2]
        root.addView(iconAction(a, R.drawable.ic_mas_chart, "Más escuchados", "Los podcasts más populares de tu país") { sheet.dismiss(); showTop(a, play) })   // [PODCASTS-3]
        root.addView(action(a, "＋ Añadir podcast", "Pegar el RSS o la página del podcast") { sheet.dismiss(); askAdd(a, play) })
        val badges = HashMap<String, TextView>()
        if (subs.isEmpty()) {
            root.addView(Estados.bloque(a, R.drawable.ic_nav_audio, "Aún no sigues ningún podcast", "Toca «Buscar podcasts», o pega el enlace de su RSS (o de su página) en «Añadir podcast»."))
        } else {
            for (s in subs) {
                val row = action(a, s.title.ifBlank { "Podcast" }, "Comprobando episodios…") {
                    sheet.dismiss(); openFeed(a, s.url, play)
                }
                row.setOnLongClickListener {
                    HojaAlerta(a)
                        .setTitle("Dejar de seguir")
                        .setMessage("«${s.title}»")
                        .setPositiveButton("Dejar de seguir") { _, _ -> PodStore.remove(a, s.url); sheet.dismiss(); show(a, false, onBack, play0) }   // [MAS-VOLVER-2]
                        .setNegativeButton("Cancelar", null)
                        .show()
                    true
                }
                root.addView(row)
                badges[s.url] = (row.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
            }
            root.addView(note(a, "Mantén pulsado un podcast para dejar de seguirlo."))
        }
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
        if (subs.isEmpty()) return
        // [PODCASTS-1b] se revisa cada RSS en segundo plano y se rellena «N nuevos» (o el último episodio)
        thread {
            for (s in subs) {
                val label = try {
                    val f = load(s.url)
                    val n = f.episodes.count { it.date > s.seen }
                    if (n > 0) "● $n " + (if (n == 1) "nuevo" else "nuevos") + " · " + f.episodes.size + " episodios"
                    else f.episodes.size.toString() + " episodios · al día"
                } catch (e: Exception) { "No se pudo comprobar (" + (e.message ?: "sin red") + ")" }
                a.runOnUiThread { if (!a.isFinishing && sheet.isShowing) badges[s.url]?.text = label }
            }
        }
    }

    private fun load(url: String): PodcastRss.Feed {
        val now = System.currentTimeMillis()
        synchronized(cache) {
            val c = cache[url]
            if (c != null && now - c.first < CACHE_MS) return c.second
        }
        val f = PodcastRss.fetch(url)
        synchronized(cache) { cache[url] = Pair(now, f) }
        return f
    }

    /** [PODCASTS-2] Pide qué buscar y muestra los podcasts encontrados. */
    private fun askSearch(a: Activity, play: (String, String) -> Unit) {
        val input = EditText(a).apply {
            hint = "Nombre o tema (historia, noticias…)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val box = android.widget.FrameLayout(a).apply {
            val pad = dp(a, 20)
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        HojaAlerta(a)
            .setTitle("Buscar podcasts")
            .setView(box)
            .setPositiveButton("Buscar") { _, _ -> showFound(a, input.text.toString().trim(), play) }
            .setNegativeButton("Cancelar") { _, _ -> volver() }   // [MAS-VOLVER-2]
            .setOnCancelListener { volver() }
            .show()
    }

    private fun showFound(a: Activity, q: String, play: (String, String) -> Unit) {
        if (q.length < 2) { toast(a, "Escribe al menos 2 letras"); return }
        showHits(a, "Podcasts: $q", "Buscando…", "No encontré podcasts con ese nombre. Prueba con otra palabra.", play) {
            val cc = Locale.getDefault().country
            var hits = PodSearch.search(q, cc)
            if (hits.isEmpty() && cc.length == 2) hits = PodSearch.search(q, "")   // si en tu país no hay, se prueba sin país
            hits
        }
    }

    /** [PODCASTS-3] Los más escuchados de tu país. */
    private fun showTop(a: Activity, play: (String, String) -> Unit) {
        val cc = Locale.getDefault().country
        showHits(a, "Más escuchados" + if (cc.length == 2) " ($cc)" else "", "Cargando…", "No pude traer la lista de más escuchados.", play) { PodSearch.top(cc) }
    }

    private fun showHits(a: Activity, ttl: String, loading: String, empty: String, play: (String, String) -> Unit, load: () -> List<PodSearch.Hit>) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { volver() }   // [MAS-VOLVER-2]
        val root = sheetRoot(a)
        root.addView(title(a, ttl))
        val holder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        holder.addView(Estados.cargando(a, loading))
        root.addView(holder)
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
        thread {
            try {
                val hits = load()
                a.runOnUiThread {
                    if (a.isFinishing || !sheet.isShowing) return@runOnUiThread
                    holder.removeAllViews()
                    if (hits.isEmpty()) { holder.addView(Estados.bloque(a, R.drawable.ic_search, "Sin resultados", empty)); return@runOnUiThread }
                    for (h in hits) {
                        val parts = ArrayList<String>()
                        if (h.artist.isNotEmpty()) parts.add(h.artist)
                        if (h.episodes > 0) parts.add(h.episodes.toString() + " episodios")
                        if (h.genre.isNotEmpty()) parts.add(h.genre)
                        holder.addView(action(a, h.name, parts.joinToString(" · ")) { sheet.dismiss(); openFeed(a, h.feedUrl, play) })
                    }
                }
            } catch (e: Exception) {
                DebugLog.err("PODCASTS lista", e)
                a.runOnUiThread { if (!a.isFinishing && sheet.isShowing) { holder.removeAllViews(); holder.addView(Estados.error(a, RadioApi.friendly(e)) { sheet.dismiss(); showHits(a, ttl, loading, empty, play, load) }) } }
            }
        }
    }

    /** Pide el RSS, lo comprueba y abre sus episodios. */
    private fun askAdd(a: Activity, play: (String, String) -> Unit) {
        val input = EditText(a).apply {
            hint = "https://…/feed.xml"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = PegarEnlace.caja(a, input)   // [AVISOS-21] antes el portapapeles se leía solo y Android avisaba sin explicación
        HojaAlerta(a)
            .setTitle("Añadir podcast")
            .setView(box)
            .setPositiveButton("Abrir") { _, _ -> openFeed(a, input.text.toString().trim(), play) }
            .setNegativeButton("Cancelar") { _, _ -> volver() }   // [MAS-VOLVER-2]
            .setOnCancelListener { volver() }
            .show()
    }

    /** [BUSCAR-UNICO-1] Abre un podcast ya suscrito directo (desde el buscador de la pantalla principal). */
    fun open(a: Activity, url: String, play0: (String, String) -> Unit) {
        back = null
        openFeed(a, url) { u, t -> back = null; play0(u, t) }
    }

    private fun openFeed(a: Activity, url: String, play: (String, String) -> Unit) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            toast(a, "⚠️ El enlace debe empezar con http:// o https://")
            return
        }
        toast(a, "🔎 Leyendo el podcast…")
        thread {
            try {
                val f = load(url)
                a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) showEpisodes(a, f, PAGE, play) }
            } catch (e: Exception) {
                DebugLog.err("PODCASTS abrir", e)
                a.runOnUiThread { toast(a, "⚠️ " + (e.message ?: "No se pudo leer el podcast")) }
            }
        }
    }

    private fun showEpisodes(a: Activity, f: PodcastRss.Feed, shown: Int, play: (String, String) -> Unit) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { volver() }   // [MAS-VOLVER-2]
        val root = sheetRoot(a)
        root.addView(title(a, f.title))
        val newest = f.episodes.firstOrNull()?.date ?: 0L
        val subbed = PodStore.isSub(a, f.url)
        val seenBefore = PodStore.subs(a).firstOrNull { it.url == f.url }?.seen ?: Long.MAX_VALUE
        // [PODCASTS-1b] seguir o dejar de seguir; al abrir un podcast que sigues, sus episodios pasan a «vistos»
        root.addView(action(a, if (subbed) "✓ Sigues este podcast" else "＋ Seguir este podcast",
            if (subbed) "Tocar para dejar de seguirlo" else "Te avisa de episodios nuevos al abrir Podcasts") {
            if (subbed) { PodStore.remove(a, f.url); toast(a, "Dejaste de seguir «${f.title}»") }
            else if (PodStore.add(a, f.url, f.title, newest)) toast(a, "✓ Sigues «${f.title}»")
            else toast(a, "No se pudo seguir (máximo ${PodStore.MAX_SUBS} podcasts)")
            sheet.dismiss(); showEpisodes(a, f, shown, play)
        })
        val fmt = SimpleDateFormat("d MMM yyyy", Locale("es"))
        for (e in f.episodes.take(shown)) {
            val parts = ArrayList<String>()
            if (e.date > 0) parts.add(fmt.format(java.util.Date(e.date)))
            if (e.durSec > 0) parts.add(durText(e.durSec))
            if (subbed && e.date > seenBefore) parts.add("● nuevo")
            // [PODCASTS-1d] lo escuchado y el punto donde lo dejaste
            if (PodResume.done(a, e.url)) parts.add("✓ escuchado")
            else PodResume.pos(a, e.url).let { if (it >= 10) parts.add("▶ sigue en " + clock(it)) }
            root.addView(action(a, e.title, parts.joinToString(" · "), extra = { download(a, f, e) }) {   // [PODCASTS-1c] botón ⬇
                sheet.dismiss()
                play(e.url, e.title)
            })
        }
        if (f.episodes.size > shown) {
            root.addView(action(a, "Ver más episodios", "Mostrando $shown de ${f.episodes.size}") {
                sheet.dismiss(); showEpisodes(a, f, shown + PAGE, play)
            })
        }
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
        if (subbed) PodStore.markSeen(a, f.url, newest)
    }

    private fun clock(sec: Int): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** [PODCASTS-1c] Baja el episodio a Descargas/CASTV con las descargas con pausa del navegador (`NavDownloads`): avance, Pausar,
     *  Reanudar y Cancelar en el aviso, y sigue con la pantalla apagada. */
    private fun download(a: Activity, f: PodcastRss.Feed, e: PodcastRss.Episode) {
        val ext = e.url.substringBefore('?').substringAfterLast('.', "").lowercase()
            .let { if (it.length in 2..4 && it.all { ch -> ch.isLetterOrDigit() }) it else "mp3" }
        val name = NavDownloads.limpiarNombre(f.title + " - " + e.title).take(110).trim() + "." + ext
        val why = NavDownloads.encolar(a, e.url, "", "", name, "", -1L)
        if (why == null) PodArt.save(a, name, f.image)   // [VIAJE-2c]
        toast(a, if (why == null) "⬇ Bajando el episodio: el avance sale en el aviso y queda en Descargas/CASTV" else "⚠️ $why")
    }

    private fun durText(sec: Int): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        return if (h > 0) "${h} h ${m} min" else "${maxOf(1, m)} min"
    }

    // ---------------------------------------------------------------- piezas de la hoja (mismo estilo y fondo que «Más», R14 intacto)

    internal fun sheetRoot(a: Activity): LinearLayout {
        val r = dp(a, 20).toFloat()
        return LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(a, 12), 0, dp(a, 20))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Themes.color(a, R.attr.castvSheetBg))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
    }

    internal fun title(a: Activity, t: String) = TextView(a).apply {
        text = t
        textSize = Tipo.PANTALLA
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(colr(a, R.color.vlc_text))
        setPadding(dp(a, 20), dp(a, 4), dp(a, 20), dp(a, 8))
    }

    internal fun note(a: Activity, t: String) = TextView(a).apply {
        text = t
        textSize = Tipo.SECUNDARIO
        setTextColor(colr(a, R.color.vlc_muted))
        setPadding(dp(a, 20), dp(a, 8), dp(a, 20), dp(a, 4))
    }

    /** Fila de dos líneas (título y detalle); el primer hijo es la columna de textos. */
    internal fun action(a: Activity, label: String, detail: String, extra: (() -> Unit)? = null, extraText: String = "⬇", onTap: () -> Unit): LinearLayout {
        val sel = android.util.TypedValue()
        a.theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
        val line = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(a, 56)
            setPadding(dp(a, 20), dp(a, 8), dp(a, 20), dp(a, 8))
            setBackgroundResource(sel.resourceId)
            setOnClickListener { onTap() }
        }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(a).apply {
            text = label
            textSize = Tipo.FILA
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(colr(a, R.color.vlc_text))
        })
        col.addView(TextView(a).apply {
            text = detail
            textSize = Tipo.METADATO
            setTextColor(colr(a, R.color.vlc_muted))
            if (detail.isEmpty()) visibility = android.view.View.GONE
        })
        line.addView(col, LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (extra != null) {   // [PODCASTS-1c] botón ⬇ a la derecha (48 dp)
            line.addView(TextView(a).apply {
                text = extraText   // [RADIO-1] ⬇ en episodios, ☆ y ★ en radios
                textSize = Tipo.PANTALLA
                gravity = android.view.Gravity.CENTER
                setTextColor(colr(a, R.color.vlc_text))
                contentDescription = if (extraText == "⬇") "Descargar episodio" else "Favorita"
                setBackgroundResource(sel.resourceId)
                setOnClickListener { extra() }
            }, LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)))
        }
        return line
    }

    /** [ICONOS-15] Fila de [action] con un icono vectorial delante del título (el texto de la hoja y su detalle no cambian). */
    internal fun iconAction(a: Activity, res: Int, label: String, detail: String, onTap: () -> Unit): LinearLayout {
        val row = action(a, label, detail, onTap = onTap)
        val t = (row.getChildAt(0) as? LinearLayout)?.getChildAt(0) as? TextView
        if (t != null) t.text = CastvIcons.item(a, res, label, t.currentTextColor)
        return row
    }

    internal fun toast(a: Activity, msg: String) {
        a.runOnUiThread { CastvToast.makeText(a, msg, android.widget.Toast.LENGTH_SHORT).show() }
    }
}
