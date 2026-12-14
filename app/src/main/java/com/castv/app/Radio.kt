package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.concurrent.thread

/**
 * [RADIO-1a] Radios por internet con el catálogo abierto de radio-browser.info: búsqueda por nombre (o por género) y las más escuchadas
 * (de tu país o del mundo). Solo lectura, solo http o https; la emisora se reproduce por el mismo camino que «Reproducir enlace».
 * Se prueban los servidores de.api, de2, nl1 y at1 por turno (si uno falla pasa al siguiente). Al catálogo solo llega lo que escribes
 * en la búsqueda y un identificador de la app (CASTV).
 */
object RadioApi {
    class Station(val name: String, val url: String, val country: String, val codec: String, val bitrate: Int, val tags: String)

    private val SERVERS = arrayOf(
        "https://de1.api.radio-browser.info", "https://de2.api.radio-browser.info",
        "https://nl1.api.radio-browser.info", "https://at1.api.radio-browser.info")

    /** Busca por nombre (si [name] viene vacío, las más escuchadas; [country] es un código de 2 letras o vacío). Falla con un mensaje corto. */
    fun search(name: String, country: String, byTag: Boolean = false, limit: Int = 40): List<Station> {
        val q = StringBuilder("/json/stations/search?hidebroken=true&order=clickcount&reverse=true&limit=").append(limit)
        if (name.isNotBlank()) q.append(if (byTag) "&tag=" else "&name=").append(URLEncoder.encode(name.trim(), "UTF-8"))
        if (country.length == 2) q.append("&countrycode=").append(country.uppercase(Locale.US))
        var last: Exception? = null
        for (srv in SERVERS) {
            try { return parse(get(srv + q)) } catch (e: Exception) { last = e }
        }
        throw Exception(if (last != null && esDeRed(last)) friendly(last) else "No se pudo consultar el catálogo de radios (" + (last?.message ?: "sin red") + ")")
    }

    private fun esDeRed(e: Exception): Boolean =
        e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException || e is java.net.NoRouteToHostException

    /** [RADIO-2] Mensaje corto y en español para un fallo de red (antes salía el texto técnico en inglés). */
    fun friendly(e: Exception): String =
        if (esDeRed(e)) "Sin conexión a internet. Revisa el Wi-Fi o los datos e inténtalo de nuevo." else (e.message ?: "Sin conexión")

    /** [RADIO-1c] Canción que suena ahora, leída de los metadatos ICY del propio flujo (null si la emisora no los da). */
    fun nowPlaying(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("User-Agent", "CASTV/1.0")
            c.setRequestProperty("Icy-MetaData", "1")
            if (c.responseCode != 200) return null
            val every = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: return null
            if (every <= 0 || every > 256 * 1024) return null
            c.inputStream.use { ins ->
                var left = every.toLong()
                val skipBuf = ByteArray(8192)
                while (left > 0) {
                    val n = ins.read(skipBuf, 0, minOf(skipBuf.size.toLong(), left).toInt())
                    if (n < 0) return null
                    left -= n
                }
                val len = ins.read()
                if (len <= 0) return null
                val block = ByteArray(len * 16)
                var got = 0
                while (got < block.size) {
                    val n = ins.read(block, got, block.size - got)
                    if (n < 0) break
                    got += n
                }
                val txt = String(block, 0, got, Charsets.UTF_8)
                val m = Regex("StreamTitle='(.*?)';").find(txt) ?: return null
                return m.groupValues[1].trim().ifEmpty { null }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun get(u: String): String {
        val c = URL(u).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "CASTV/1.0")
            if (c.responseCode != 200) throw Exception("error " + c.responseCode)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            c.inputStream.use { ins ->
                while (true) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 4 * 1024 * 1024) throw Exception("respuesta demasiado grande")
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    private fun parse(json: String): List<Station> {
        val a = JSONArray(json)
        val seen = HashSet<String>()
        val out = ArrayList<Station>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
            val name = o.optString("name").trim()
            if (name.isEmpty() || !(url.startsWith("http://", true) || url.startsWith("https://", true))) continue
            if (!seen.add(name.lowercase(Locale.ROOT))) continue   // el catálogo repite emisoras con distinto nombre de servidor
            out.add(Station(name, url, o.optString("country").trim(), o.optString("codec").trim(), o.optInt("bitrate"),
                o.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", ")))
        }
        return out
    }
}

/** [RADIO-1b] Tus radios favoritas (`castv_radio`, clave `favs`; viajan en el respaldo). */
object RadioStore {
    const val MAX = 200
    class Fav(val name: String, val url: String, val info: String)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("castv_radio", Context.MODE_PRIVATE)

    fun favs(ctx: Context): List<Fav> {
        val raw = sp(ctx).getString("favs", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Fav>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val u = o.optString("u")
                if (u.startsWith("http", ignoreCase = true)) out.add(Fav(o.optString("n"), u, o.optString("i")))
            }
            out
        } catch (e: Exception) { DebugLog.err("RADIO leer", e); emptyList() }
    }

    private fun write(ctx: Context, list: List<Fav>) {
        val a = JSONArray()
        for (f in list) a.put(JSONObject().put("n", f.name).put("u", f.url).put("i", f.info))
        sp(ctx).edit().putString("favs", a.toString()).apply()
    }

    fun isFav(ctx: Context, url: String): Boolean = favs(ctx).any { it.url == url }

    /** true = quedó como favorita; false = se quitó (o no cabe: máximo [MAX]). */
    fun toggle(ctx: Context, name: String, url: String, info: String): Boolean {
        val cur = favs(ctx)
        if (cur.any { it.url == url }) { write(ctx, cur.filter { it.url != url }); return false }
        if (cur.size >= MAX) return false
        write(ctx, cur + Fav(name.take(120), url, info.take(120)))
        return true
    }
}

/** [CANCION-20] Canciones guardadas desde la radio (`castv_radio`, clave `songs`; viajan en el respaldo). Las más nuevas primero. */
object SongStore {
    const val MAX = 200
    class Song(val title: String, val station: String, val time: Long)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("castv_radio", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Song> {
        val raw = sp(ctx).getString("songs", null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            val out = ArrayList<Song>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val t = o.optString("t")
                if (t.isNotEmpty()) out.add(Song(t, o.optString("s"), o.optLong("d")))
            }
            out
        } catch (e: Exception) { DebugLog.err("CANCION leer", e); emptyList() }
    }

    private fun write(ctx: Context, list: List<Song>) {
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("t", s.title).put("s", s.station).put("d", s.time))
        sp(ctx).edit().putString("songs", a.toString()).apply()
    }

    /** false = ya estaba guardada. Si se llena, sale la más antigua. */
    fun add(ctx: Context, title: String, station: String): Boolean {
        val t = title.take(200)
        val cur = list(ctx)
        if (cur.any { it.title.equals(t, ignoreCase = true) }) return false
        write(ctx, (listOf(Song(t, station.take(120), System.currentTimeMillis())) + cur).take(MAX))
        return true
    }

    fun remove(ctx: Context, title: String) = write(ctx, list(ctx).filter { it.title != title })
}

/**
 * [RADIO-1a] Más › Radio: las más escuchadas de tu país (o del mundo) y «Buscar una radio»; [RADIO-1b] ☆ para guardar favoritas y
 * Más › Mis radios para volver a ellas. Todo son hojas y cuadros sobre `MainActivity` (sin pantalla nueva ni manifest).
 */
object Radio {
    /** [RADIO-1c] Países (código de 2 letras) y géneros (etiqueta del catálogo) que se ofrecen para elegir. */
    private val COUNTRIES = arrayOf(
        "Argentina" to "AR", "Bolivia" to "BO", "Brasil" to "BR", "Chile" to "CL", "Colombia" to "CO", "Costa Rica" to "CR",
        "Cuba" to "CU", "Ecuador" to "EC", "El Salvador" to "SV", "España" to "ES", "Estados Unidos" to "US", "Francia" to "FR",
        "Guatemala" to "GT", "Honduras" to "HN", "Italia" to "IT", "México" to "MX", "Nicaragua" to "NI", "Panamá" to "PA",
        "Paraguay" to "PY", "Perú" to "PE", "Portugal" to "PT", "Puerto Rico" to "PR", "Reino Unido" to "GB",
        "República Dominicana" to "DO", "Uruguay" to "UY", "Venezuela" to "VE")
    private val GENRES = arrayOf(
        "Pop" to "pop", "Rock" to "rock", "Jazz" to "jazz", "Clásica" to "classical", "Salsa" to "salsa", "Reggaetón" to "reggaeton",
        "Urbana" to "urban", "Electrónica" to "electronic", "Hip hop" to "hip hop", "Baladas" to "baladas", "Vallenato" to "vallenato",
        "Regional mexicana" to "regional mexicano", "Noticias" to "news", "Deportes" to "sports", "Charlas" to "talk",
        "Cristiana" to "christian", "Country" to "country", "Blues" to "blues", "Reggae" to "reggae", "Relajación" to "chillout",
        "Años 80" to "80s", "Años 90" to "90s", "Infantil" to "kids")

    /** [CANCION-20] La última radio que se puso desde Radio (para «Guardar canción» en el reproductor). */
    private var lastName: String? = null
    private var lastUrl: String? = null

    /** [CANCION-20] Enlace de la radio que corresponde a lo que suena; null si no es una radio conocida. */
    internal fun stationUrl(a: Activity, url: String?, name: String?): String? = when {
        url != null && (url == lastUrl || RadioStore.isFav(a, url)) -> url
        name != null && name == lastName -> lastUrl
        else -> null
    }

    /** [RADIO-1c] Mantener pulsada una emisora: qué canción suena ahora. [CANCION-20] Si se sabe, se puede guardar. */
    internal fun whatsPlaying(a: Activity, name: String, url: String) {
        Podcasts.toast(a, "Consultando qué suena en $name…")
        thread {
            val t = try { RadioApi.nowPlaying(url) } catch (e: Exception) { DebugLog.err("RADIO suena", e); null }
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                AlertDialog.Builder(a)
                    .setTitle(name)
                    .setMessage(if (t != null) "🎵 $t" else "Esta emisora no informa qué canción suena (o no respondió).")
                    .setPositiveButton("Cerrar", null)
                    .setNegativeButton("⏺ Grabar…") { _, _ -> recordMenu(a, name, url) }   // [RADIOGRAB-21]
                    .apply {
                        if (t != null) setNeutralButton("☆ Guardar canción") { _, _ ->
                            Podcasts.toast(a, if (SongStore.add(a, t, name)) "★ Guardada en Canciones guardadas" else "Ya la tenías guardada")
                        }
                    }
                    .show()
            }
        }
    }

    /** [RADIOGRAB-21] Grabar una emisora ahora o a una hora (mismo servicio que las grabaciones de canales). */
    private fun recordMenu(a: Activity, name: String, url: String) {
        AlertDialog.Builder(a)
            .setTitle("Grabar $name")
            .setItems(arrayOf("Grabar ahora", "Grabar a una hora…")) { _, i -> pickMinutes(a, name, url, later = i == 1) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun pickMinutes(a: Activity, name: String, url: String, later: Boolean) {
        val labels = if (later) arrayOf("15 minutos", "30 minutos", "1 hora", "2 horas")
            else arrayOf("15 minutos", "30 minutos", "1 hora", "2 horas", "Hasta que yo pare")
        val mins = intArrayOf(15, 30, 60, 120, 0)
        AlertDialog.Builder(a)
            .setTitle("¿Cuánto tiempo?")
            .setItems(labels) { _, i -> if (later) pickTime(a, name, url, mins[i]) else recordNow(a, name, url, mins[i]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun recordNow(a: Activity, name: String, url: String, minutes: Int) {
        if (LiveRecorder.running) { Podcasts.toast(a, "Ya hay una grabación en curso (${LiveRecorder.name})"); return }
        LiveRecorder.markRadio(a, url)
        val svc = android.content.Intent(a, RecService::class.java)
            .putExtra("url", url).putExtra("name", name).putExtra("min", minutes).putExtra("now", true)
        try {
            androidx.core.content.ContextCompat.startForegroundService(a, svc)
            Podcasts.toast(a, "Grabando. Para parar: notificación o Mis grabaciones")
        } catch (e: Exception) {
            DebugLog.err("RADIOGRAB servicio", e)
            Podcasts.toast(a, "No se pudo empezar a grabar")
        }
    }

    private fun pickTime(a: Activity, name: String, url: String, minutes: Int) {
        val now = java.util.Calendar.getInstance()
        android.app.TimePickerDialog(a, { _, h, m ->
            val c = java.util.Calendar.getInstance()
            c.set(java.util.Calendar.HOUR_OF_DAY, h)
            c.set(java.util.Calendar.MINUTE, m)
            c.set(java.util.Calendar.SECOND, 0)
            val tomorrow = c.timeInMillis <= System.currentTimeMillis()
            if (tomorrow) c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            LiveRecorder.markRadio(a, url)
            val ok = RecSchedule.schedule(a, url, name, c.timeInMillis, minutes)
            Podcasts.toast(a, if (ok) "Se grabará " + (if (tomorrow) "mañana" else "hoy") + " a las " + String.format(Locale.ROOT, "%02d:%02d", h, m)
                else "No se pudo programar (máximo 10 grabaciones)")
        }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), true).show()
    }

    private fun pickList(a: Activity, title: String, items: Array<Pair<String, String>>, onPick: (Pair<String, String>) -> Unit) {
        AlertDialog.Builder(a)
            .setTitle(title)
            .setItems(Array(items.size) { items[it].first }) { _, i -> onPick(items[i]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Hoja principal. [favsOnly] abre directo «Mis radios». [play0] recibe (enlace, nombre) y decide el destino según la Salida.
     *  [onBack] (MAS-VOLVER-2) se llama si se sale con Atrás sin elegir nada. */
    fun show(a: Activity, favsOnly: Boolean, onBack: (() -> Unit)? = null, play0: (String, String) -> Unit) {
        Podcasts.back = onBack
        val play: (String, String) -> Unit = { u, n -> Podcasts.back = null; lastUrl = u; lastName = n; play0(u, n) }
        if (favsOnly) showFavs(a, play) else showTop(a, Locale.getDefault().country, play)
    }

    private fun info(s: RadioApi.Station): String {
        val p = ArrayList<String>()
        if (s.country.isNotEmpty()) p.add(s.country)
        if (s.codec.isNotEmpty() && !s.codec.equals("UNKNOWN", true)) p.add(s.codec + if (s.bitrate > 0) " " + s.bitrate + " kbps" else "")
        if (s.tags.isNotEmpty()) p.add(s.tags)
        return p.joinToString(" · ")
    }

    private fun showTop(a: Activity, country: String, play: (String, String) -> Unit) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { Podcasts.volver() }   // [MAS-VOLVER-2]
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Radio"))
        root.addView(Podcasts.iconAction(a, R.drawable.ic_search, "Buscar una radio", "Por nombre o por género (jazz, rock, noticias…)") { sheet.dismiss(); askSearch(a, country, play) })
        root.addView(Podcasts.iconAction(a, R.drawable.ic_nav_audio, "Por género", "Pop, rock, jazz, salsa, noticias…") { pickList(a, "Género", GENRES) { g -> sheet.dismiss(); showResults(a, g.second, play, byTag = true, label = g.first) } })   // [RADIO-1c]
        root.addView(Podcasts.iconAction(a, R.drawable.ic_mas_globe, "Por país", "Las más escuchadas de otro país") { pickList(a, "País", COUNTRIES) { c -> sheet.dismiss(); showTop(a, c.second, play) } })   // [RADIO-1c]
        val hasCountry = country.length == 2
        if (hasCountry) {
            root.addView(Podcasts.iconAction(a, R.drawable.ic_mas_chart, "Más escuchadas del mundo", "En lugar de las de ${COUNTRIES.firstOrNull { it.second == country }?.first ?: country}") { sheet.dismiss(); showTop(a, "", play) })
        }
        root.addView(Podcasts.action(a, "★ Mis radios", "Las que guardaste") { sheet.dismiss(); showFavs(a, play) })
        root.addView(Podcasts.action(a, "🎵 Canciones guardadas", "Para guardar una, mantén pulsada una emisora") { sheet.dismiss(); showSongs(a) })   // [CANCION-20]
        val cab = Podcasts.note(a, if (hasCountry) "★ Las más escuchadas en ${COUNTRIES.firstOrNull { it.second == country }?.first ?: country}" else "★ Las más escuchadas del mundo")
        cab.setTypeface(null, android.graphics.Typeface.BOLD)   // [RADIO-2] cabecera de la lista que viene debajo
        cab.setPadding(cab.paddingLeft, Podcasts.dp(a, 16), cab.paddingRight, cab.paddingBottom)
        root.addView(cab)
        val holder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        holder.addView(Estados.cargando(a, "Cargando radios…"))
        root.addView(holder)
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
        thread {
            try {
                val list = RadioApi.search("", country)
                a.runOnUiThread { if (!a.isFinishing && sheet.isShowing) fill(a, sheet, holder, list, play) }
            } catch (e: Exception) {
                DebugLog.err("RADIO populares", e)
                a.runOnUiThread {
                    if (!a.isFinishing && sheet.isShowing) {
                        holder.removeAllViews()
                        holder.addView(Estados.error(a, e.message ?: "Sin conexión") { sheet.dismiss(); showTop(a, country, play) })   // [RADIO-2] [ESTADOS-6a]
                    }
                }
            }
        }
    }

    private fun fill(a: Activity, sheet: com.google.android.material.bottomsheet.BottomSheetDialog, holder: LinearLayout,
                     list: List<RadioApi.Station>, play: (String, String) -> Unit) {
        holder.removeAllViews()
        if (list.isEmpty()) { holder.addView(Estados.bloque(a, R.drawable.ic_search, "Sin resultados", "No encontré radios con ese nombre.")); return }
        for (s in list) {
            val line = info(s)
            lateinit var row: LinearLayout
            row = Podcasts.action(a, s.name, line, extra = {
                val on = RadioStore.toggle(a, s.name, s.url, line)
                (row.getChildAt(1) as TextView).text = if (on) "★" else "☆"
                Podcasts.toast(a, if (on) "★ Guardada en Mis radios" else "Quitada de Mis radios")
            }, extraText = if (RadioStore.isFav(a, s.url)) "★" else "☆") {
                sheet.dismiss()
                play(s.url, s.name)
            }
            row.setOnLongClickListener { whatsPlaying(a, s.name, s.url); true }   // [RADIO-1c]
            holder.addView(row)
        }
    }

    private fun askSearch(a: Activity, country: String, play: (String, String) -> Unit) {
        val input = EditText(a).apply {
            hint = "Nombre o género"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
        }
        val box = android.widget.FrameLayout(a).apply {
            val pad = Podcasts.dp(a, 20)
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(a)
            .setTitle("Buscar una radio")
            .setView(box)
            .setPositiveButton("Buscar") { _, _ -> showResults(a, input.text.toString().trim(), play) }
            .setNegativeButton("Cancelar") { _, _ -> Podcasts.volver() }   // [MAS-VOLVER-2]
            .setOnCancelListener { Podcasts.volver() }
            .show()
    }

    private fun showResults(a: Activity, q: String, play: (String, String) -> Unit, byTag: Boolean = false, label: String = q) {
        if (q.length < 2) { Podcasts.toast(a, "Escribe al menos 2 letras"); return }
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { Podcasts.volver() }   // [MAS-VOLVER-2]
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Radios: $label"))
        root.addView(Podcasts.note(a, "Mantén pulsada una emisora para ver qué canción suena."))   // [RADIO-1c]
        val holder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        holder.addView(Estados.cargando(a, "Buscando radios…"))
        root.addView(holder)
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
        thread {
            try {
                var list = RadioApi.search(q, "", byTag = byTag)
                if (list.isEmpty() && !byTag) list = RadioApi.search(q, "", byTag = true)   // si no hay por nombre, se prueba como género
                a.runOnUiThread { if (!a.isFinishing && sheet.isShowing) fill(a, sheet, holder, list, play) }
            } catch (e: Exception) {
                DebugLog.err("RADIO buscar", e)
                a.runOnUiThread { if (!a.isFinishing && sheet.isShowing) { holder.removeAllViews(); holder.addView(Estados.error(a, e.message ?: "Sin conexión") { sheet.dismiss(); showResults(a, q, play, byTag, label) }) } }
            }
        }
    }

    /** [CANCION-20] Tocar copia el nombre; ✕ la quita. */
    private fun showSongs(a: Activity) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { Podcasts.volver() }
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Canciones guardadas"))
        val songs = SongStore.list(a)
        if (songs.isEmpty()) {
            root.addView(Estados.bloque(a, R.drawable.ic_nav_audio, "Aún no guardaste ninguna", "Mantén pulsada una emisora y toca ☆ Guardar canción."))
        } else {
            root.addView(Podcasts.note(a, "Toca una para copiar su nombre."))
            val day = java.text.SimpleDateFormat("d MMM", Locale("es"))
            for (s in songs) {
                root.addView(Podcasts.action(a, s.title, s.station + " · " + day.format(java.util.Date(s.time)), extra = {
                    SongStore.remove(a, s.title)
                    sheet.dismiss(); showSongs(a)
                }, extraText = "✕") {
                    val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Canción", s.title))
                    Podcasts.toast(a, "Nombre copiado")
                })
            }
        }
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
    }

    private fun showFavs(a: Activity, play: (String, String) -> Unit) {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(a)
        sheet.setOnCancelListener { Podcasts.volver() }   // [MAS-VOLVER-2]
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Mis radios"))
        val favs = RadioStore.favs(a)
        if (favs.isEmpty()) {
            root.addView(Estados.bloque(a, R.drawable.ic_nav_audio, "Aún no guardaste ninguna", "En Más › Radio toca ☆ junto a una emisora."))
        } else {
            for (f in favs) {
                val frow = Podcasts.action(a, f.name, f.info, extra = {
                    RadioStore.toggle(a, f.name, f.url, f.info)
                    Podcasts.toast(a, "Quitada de Mis radios")
                    sheet.dismiss(); showFavs(a, play)
                }, extraText = "★") {
                    sheet.dismiss()
                    play(f.url, f.name)
                }
                frow.setOnLongClickListener { whatsPlaying(a, f.name, f.url); true }   // [RADIO-1c]
                root.addView(frow)
            }
        }
        root.addView(Podcasts.action(a, "＋ Buscar más radios", "") { sheet.dismiss(); showTop(a, Locale.getDefault().country, play) })
        val sv = ScrollView(a); sv.addView(root)
        sheet.setContentView(sv)
        sheet.show()
    }
}
