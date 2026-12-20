package com.castv.app

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.content.Intent
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * [BUSCAR-TODO-1] [BUSCAR-TODO-2] Pantalla «Buscar en todo»: un solo campo que busca a la vez en Videos, Música, Canales, Radios, Podcasts,
 * Mis equipos y Cámaras (estos dos por nombre: no mira dentro de los equipos, eso exigiría red),
 * con los resultados agrupados. Un toque reproduce según la Salida (teléfono o TV); mantener pulsado ofrece enviar al TV,
 * poner en la cola o elegir destino. Solo mira lo que ya hay guardado en el teléfono: no usa la red ni descarga nada.
 * Canales sale de las copias ya guardadas de mis listas, sin los ocultos; con PIN de Canales pide el PIN antes de mirarlos.
 * [FILTRO-BUSCAR-1] Fila de chips bajo el campo: «Todo», una por colección y una por etiqueta; elegir una deja solo videos, música y canales de ella
 * (con el campo vacío muestra todo lo suyo). Además, escribir una etiqueta encuentra lo que la lleva. Fotos y enlaces no se buscan aquí.
 */
object SearchAll {
    private const val FIRST = 5     // filas que se ven de cada grupo
    private const val MORE = 30     // tope al pulsar «Ver todos»

    /** [BUSCAR-TODO-2] Un equipo guardado de Mis equipos: nombre y «host:puerto» (nada de usuario ni clave). */
    private class EqHit(val name: String, val sub: String)

    fun show(a: MainActivity, initial: String) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val textC = ContextCompat.getColor(a, R.color.vlc_text)
        val mutedC = ContextCompat.getColor(a, R.color.vlc_muted)
        val accent = Themes.accentNow(a)
        val h = Handler(Looper.getMainLooper())
        var dlg: AlertDialog? = null

        // ---- datos (se cargan una vez al abrir; la búsqueda en sí es en memoria)
        var loaded = false
        var vids: List<MediaItem> = emptyList(); var vHay: List<String> = emptyList()
        var music: List<MediaItem> = emptyList(); var mHay: List<String> = emptyList()
        var chans: List<M3uChannel> = emptyList(); var cHay: List<String> = emptyList()
        var radios: List<RadioStore.Fav> = emptyList()
        var pods: List<PodStore.Sub> = emptyList()
        var eqs: List<EqHit> = emptyList()   // [BUSCAR-TODO-2]
        var cams: List<Cameras.Cam> = emptyList()   // [BUSCAR-TODO-2]
        val guard = ParentalPin.guardsChannels(a)
        var unlocked = !guard
        val limits = HashMap<String, Int>()

        // [FILTRO-BUSCAR-1] etiquetas y colecciones (no salen en modo invitado ni donde Perms lo bloquea)
        val etqOn = Colecciones.disponible(a)
        val tagMap: Map<String, List<String>> = if (etqOn) try { Etiquetas.mapa(a) } catch (e: Exception) { emptyMap() } else emptyMap()
        val colNames: List<String> = if (etqOn) try { Colecciones.nombres(a) } catch (e: Exception) { emptyList() } else emptyList()
        val tagNames: List<String> = if (etqOn) try { Etiquetas.nombres(a).map { it.first } } catch (e: Exception) { emptyList() } else emptyList()
        var filtro: String? = null          // "c:" + colección o "t:" + etiqueta
        var filtroSet: Set<String>? = null  // claves (tipo|ref) de lo que lleva el filtro
        var filtroOtros = 0                 // fotos y enlaces del filtro (no se buscan aquí)
        fun tagsTxt(tipo: Char, ref: String): String = tagMap[EtiquetasLogica.clave(tipo, ref)]?.joinToString(" ") ?: ""

        fun norm(s: String) = CastvText.norm(s)

        fun loadChannels() {
            val hiddenCh = Store.hiddenUrls()
            val lists = Store.m3uLists()
            val cache = a.cacheDir
            thread {
                val out = ArrayList<M3uChannel>()
                val hay = ArrayList<String>()
                val seen = HashSet<String>()
                for (l in lists) {
                    val f = java.io.File(cache, "m3u_" + l.url.hashCode() + ".txt")
                    if (!f.exists()) continue
                    val parsed = try { M3uParser.parse(f.readText()) } catch (e: Exception) { continue }
                    for (c in parsed) {
                        if (out.size >= 40000) break
                        if (c.url in hiddenCh || !seen.add(c.url)) continue
                        out.add(c); hay.add(norm(c.name + " " + tagsTxt('c', c.url)))   // [FILTRO-BUSCAR-1]
                    }
                }
                a.runOnUiThread { chans = out; cHay = hay; renderLater(h, 0L) }
            }
        }

        // ---- interfaz
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(4))
            minimumHeight = (a.resources.displayMetrics.heightPixels * 0.78f).toInt()
        }
        val input = EditText(a).apply {
            setBackgroundResource(R.drawable.bg_search)
            hint = if (tagNames.isNotEmpty()) "Buscar en todo (también por etiqueta)…" else "Buscar en videos, música, canales, radios, equipos…"   // [FILTRO-BUSCAR-1]
            setHintTextColor(mutedC); setTextColor(textC)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            maxLines = 1
            setPadding(dp(16), 0, dp(16), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Tipo.FILA.toFloat())
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        root.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        // [FILTRO-BUSCAR-1] fila de chips (se llena más abajo, en buildChips)
        val chipsBox = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val chipsScroll = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(chipsBox) }
        root.addView(chipsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        val results = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(a).apply { addView(results); isFillViewport = false }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })

        fun tv(text: CharSequence, sp: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        fun row(title: String, sub: String?, onTap: () -> Unit, onLong: (() -> Unit)?): View {
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                val tb = android.util.TypedValue()
                if (a.theme.resolveAttribute(android.R.attr.selectableItemBackground, tb, true)) setBackgroundResource(tb.resourceId)
                isClickable = true
                setOnClickListener { onTap() }
                if (onLong != null) setOnLongClickListener { onLong(); true }
            }
            r.addView(tv(title, Tipo.FILA.toFloat(), textC).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (!sub.isNullOrBlank()) r.addView(tv(sub, Tipo.METADATO.toFloat(), mutedC).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            return r
        }

        fun note(msg: String) {
            results.addView(tv(msg, Tipo.SECUNDARIO.toFloat(), mutedC).apply { setPadding(dp(8), dp(14), dp(8), dp(6)) })
        }

        /** [FILTRO-BUSCAR-1] Guarda qué filtro se eligió (null = Todo) y de qué claves está hecho. */
        fun aplicarFiltro(f: String?) {
            filtro = f
            limits.clear()
            if (f == null) { filtroSet = null; filtroOtros = 0; return }
            val es = if (f.startsWith("c:")) Colecciones.entradas(a, f.substring(2)) else Etiquetas.entradas(a, f.substring(2))
            filtroSet = es.map { EtiquetasLogica.clave(it.tipo, it.ref) }.toSet()
            filtroOtros = es.count { it.tipo == 'f' || it.tipo == 'l' }
        }

        fun buildChips() {
            chipsBox.removeAllViews()
            if (colNames.isEmpty() && tagNames.isEmpty()) { chipsScroll.visibility = View.GONE; return }
            chipsScroll.visibility = View.VISIBLE
            fun chip(label: CharSequence, key: String?) {
                val on = filtro == key
                val t = TextView(a).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, Tipo.SECUNDARIO.toFloat())
                    setTextColor(if (on) accent else mutedC)
                    if (on) setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setBackgroundResource(R.drawable.bg_search)
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    isClickable = true
                    setOnClickListener { aplicarFiltro(if (on) null else key); buildChips(); renderLater(h, 0L) }
                }
                chipsBox.addView(t, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
            }
            chip("Todo", null)
            for (n in colNames) chip(CastvIcons.emoji(a, "📚 $n", accent), "c:$n")
            for (n in tagNames) chip(CastvIcons.emoji(a, "🏷 $n", accent), "t:$n")
        }

        fun finish(q: String, go: () -> Unit) {
            if (!Guest.isOn(a) && q.isNotBlank()) Store.addRecentSearch(q)   // [INVITADO-17] · [FILTRO-BUSCAR-1] sin texto no se anota
            dlg?.dismiss()
            go()
        }

        fun dur(s: Int): String = when {
            s <= 0 -> ""
            s >= 3600 -> "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
            else -> "%d:%02d".format(s / 60, s % 60)
        }

        /** Un grupo: encabezado con cuenta, las primeras filas y «Ver todos». */
        fun <T> group(key: String, title: String, hits: List<T>, build: (T, Int) -> View) {
            if (hits.isEmpty()) return
            results.addView(tv(CastvIcons.emoji(a, "$title · ${hits.size}", accent), Tipo.SECUNDARIO.toFloat(), accent, true)
                .apply { setPadding(dp(8), dp(14), dp(8), dp(2)) })
            val shown = minOf(hits.size, limits[key] ?: FIRST)
            for (i in 0 until shown) results.addView(build(hits[i], i))
            if (hits.size > shown) {
                val next = minOf(hits.size, MORE)
                if (shown < next) {
                    results.addView(row("Ver ${if (hits.size > MORE) "los primeros $MORE" else "todos"} ›", null, {
                        limits[key] = MORE; renderLater(h, 0L)
                    }, null))
                } else {
                    note("Hay ${hits.size - shown} más: escribe algo más para afinar.")
                }
            }
        }

        fun linkMenu(url: String, name: String) {
            val labels = arrayOf<CharSequence>("Al TV", "En el teléfono")
            AlertDialog.Builder(a).setTitle(name).setItems(labels) { _, w ->
                dlg?.dismiss()
                if (w == 0) a.searchLinkToTv(url, name) else a.searchLinkToPhone(url, name)
            }.setNegativeButton("Cancelar", null).show()
        }

        fun itemMenu(item: MediaItem, hits: List<MediaItem>, idx: Int, q: String) {
            val labels = ArrayList<CharSequence>()
            val acts = ArrayList<() -> Unit>()
            labels.add("Reproducir"); acts.add { finish(q) { a.searchPlayItem(hits, idx) } }
            labels.add(if (a.outPhone) "Cambiar la salida a TV y enviar" else "Enviar al TV")
            acts.add { finish(q) { a.searchSendItemToTv(item) } }
            if (item.isMusic) {
                labels.add("Reproducir a continuación"); acts.add { a.searchQueueAdd(item, true) }
                labels.add("Añadir a la cola"); acts.add { a.searchQueueAdd(item, false) }
            }
            AlertDialog.Builder(a).setTitle(a.prettyTitle(item))
                .setItems(labels.toTypedArray()) { _, w -> acts.getOrNull(w)?.invoke() }
                .setNegativeButton("Cancelar", null).show()
        }

        fun render() {
            results.removeAllViews()
            val q = input.text.toString().trim()
            val toks = norm(q).split(' ').filter { it.isNotEmpty() }
            if (toks.isEmpty() && filtroSet == null) {   // [FILTRO-BUSCAR-1] con filtro y sin texto se muestra todo lo del filtro
                val rec = Store.recentSearches()
                if (rec.isEmpty()) { note("Escribe para buscar en todo a la vez."); return }
                results.addView(tv("Búsquedas recientes", Tipo.SECUNDARIO.toFloat(), accent, true).apply { setPadding(dp(8), dp(14), dp(8), dp(2)) })
                for (s in rec) results.addView(row(s, null, { input.setText(s); input.setSelection(input.text.length) }, null))
                results.addView(row("Borrar historial de búsquedas", null, { Store.clearRecentSearches(); renderLater(h, 0L) }, null))
                return
            }
            if (!loaded) { note("Buscando…"); return }
            val fs = filtroSet
            fun idxs(hay: List<String>, tipo: Char, refOf: (Int) -> String): List<Int> =   // [FILTRO-BUSCAR-1]
                hay.indices.filter { i -> toks.all { hay[i].contains(it) } && (fs == null || EtiquetasLogica.clave(tipo, refOf(i)) in fs) }
            if (fs != null && filtroOtros > 0) {
                note("Filtro «${filtro?.substring(2) ?: ""}»: $filtroOtros foto(s) o enlace(s) suyos no se buscan aquí; se abren desde Más › Colecciones.")
            }
            val base = results.childCount

            val vHits = idxs(vHay, 'v') { Store.key(vids[it]) }.map { vids[it] }
            val mHits = idxs(mHay, 'a') { Store.key(music[it]) }.map { music[it] }
            group("v", "🎬 Videos", vHits) { m, i ->
                row(a.prettyTitle(m), listOf(dur(m.durationSec), m.folder).filter { it.isNotBlank() }.joinToString(" · "),
                    { finish(q) { a.searchPlayItem(vHits, i) } }, { itemMenu(m, vHits, i, q) })
            }
            group("m", "🎵 Música", mHits) { m, i ->
                row(a.prettyTitle(m), listOf(m.artist, m.album).filter { it.isNotBlank() && it != "?" }.joinToString(" · "),
                    { finish(q) { a.searchPlayItem(mHits, i) } }, { itemMenu(m, mHits, i, q) })
            }
            if (!unlocked) {
                results.addView(tv(CastvIcons.emoji(a, "📡 Canales", accent), Tipo.SECUNDARIO.toFloat(), accent, true).apply { setPadding(dp(8), dp(14), dp(8), dp(2)) })
                results.addView(row("Canales pide el PIN · tocar para desbloquear ›", null, {
                    ParentalPin.ask(a, "PIN para buscar en Canales") { unlocked = true; loadChannels() }
                }, null))
            } else {
                val cHits = idxs(cHay, 'c') { chans[it].url }.map { chans[it] }
                group("c", "📡 Canales", cHits) { c, _ ->
                    row(c.name, c.group, { finish(q) { a.searchPlayLink(c.url, c.name) } }, { linkMenu(c.url, c.name) })
                }
            }
            val rHits = radios.filter { f -> val hh = norm(f.name + " " + f.info); fs == null && toks.all { hh.contains(it) } }
            group("r", "📻 Radios", rHits) { f, _ ->
                row(f.name, f.info, { finish(q) { a.searchPlayLink(f.url, f.name) } }, { linkMenu(f.url, f.name) })
            }
            val pHits = pods.filter { s -> val hh = norm(s.title); fs == null && toks.all { hh.contains(it) } }
            group("p", "🎙 Podcasts", pHits) { s, _ ->
                row(s.title, "Ver episodios ›", { finish(q) { a.searchOpenPodcast(s.url) } }, null)
            }
            // [BUSCAR-TODO-2] Mis equipos y Cámaras, por nombre (tocar los abre; sin claves ni red)
            val eHits = eqs.filter { e -> val hh = norm(e.name + " " + e.sub); fs == null && toks.all { hh.contains(it) } }
            group("e", "📂 Mis equipos", eHits) { e, _ ->
                row(e.name, e.sub + " · abrir ›", { finish(q) { a.startActivity(Intent(a, DevicesActivity::class.java).putExtra("open_equipo", e.name)) } }, null)
            }
            val camHits = cams.filter { c -> val hh = norm(c.name + " " + c.ip); fs == null && toks.all { hh.contains(it) } }
            group("k", "📷 Cámaras", camHits) { c, _ ->
                row(c.name, c.ip + ":" + c.port + " · ver en directo ›", { finish(q) { a.startActivity(Intent(a, CameraViewActivity::class.java).putExtra("cam_id", c.id)) } }, null)
            }
            if (results.childCount == base) note(if (q.isEmpty()) "Este filtro no tiene videos, música ni canales que mostrar." else "Sin resultados para «$q» en lo que hay guardado.")
        }
        renderHook = ::render
        buildChips()   // [FILTRO-BUSCAR-1]

        // ---- carga de datos en segundo plano
        val app = a.applicationContext
        thread {
            val hidden = app.getSharedPreferences("castv", Context.MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()
            val v = try { MediaScanner.scanVideos(app).filter { it.folder !in hidden } } catch (e: Exception) { emptyList() }
            val m = try { MediaScanner.scanMusic(app).filter { it.folder !in hidden }.map { Store.applyTag(it) } } catch (e: Exception) { emptyList() }
            val vh = v.map { norm(it.name + " " + a.prettyTitle(it) + " " + tagsTxt('v', Store.key(it))) }   // [FILTRO-BUSCAR-1]
            val mh = m.map { norm(it.name + " " + a.prettyTitle(it) + " " + it.artist + " " + it.album + " " + tagsTxt('a', Store.key(it))) }
            val guestOn = Guest.isOn(app)   // [INVITADO-17] radios, podcasts, equipos y cámaras no salen
            val rd = if (guestOn) emptyList<RadioStore.Fav>() else try { RadioStore.favs(app) } catch (e: Exception) { emptyList() }
            val pd = if (guestOn) emptyList<PodStore.Sub>() else try { PodStore.subs(app) } catch (e: Exception) { emptyList() }
            val eq = if (guestOn) emptyList<EqHit>() else try {   // [BUSCAR-TODO-2] solo nombre, dirección y tipo; la clave no se lee
                val arr = org.json.JSONArray(app.getSharedPreferences("castv_devices", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]")
                (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
                    EqHit(o.optString("name"), (if (o.optString("tipo", "ftp") == "smb") "Windows · " else "") + o.optString("host") + ":" + o.optInt("port", 2121))
                }
            } catch (e: Exception) { emptyList() }
            val cm = if (guestOn) emptyList<Cameras.Cam>() else try { Cameras.all(app) } catch (e: Exception) { emptyList() }
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                vids = v; vHay = vh; music = m; mHay = mh; radios = rd; pods = pd; eqs = eq; cams = cm
                loaded = true
                render()
            }
        }
        if (unlocked) loadChannels()

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { limits.clear(); renderLater(h, 220L) }
        })
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                if (!Guest.isOn(a)) Store.addRecentSearch(input.text.toString())   // [INVITADO-17]
                (a.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
                true
            } else false
        }
        input.setText(initial)
        input.setSelection(input.text.length)

        val dialog = AlertDialog.Builder(a)
            .setView(root)
            .setNegativeButton("Cerrar", null)
            .create()
        dlg = dialog
        dialog.setOnDismissListener { h.removeCallbacksAndMessages(null); renderHook = null }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        render()
    }

    /** Pinta otra vez (con un pequeño retraso al escribir, para no repintar en cada letra). */
    private var renderHook: (() -> Unit)? = null
    private fun renderLater(h: Handler, delayMs: Long) {
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ renderHook?.invoke() }, delayMs)
    }
}
