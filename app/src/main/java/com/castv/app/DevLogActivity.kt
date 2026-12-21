package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * [DEV-LOG-1] Ajustes › Avanzado › «Ver registro»: el registro (/log) en vivo dentro de la app.
 * Se actualiza solo cada segundo, con filtros, búsqueda, pausa, copiar, compartir y limpiar.
 * Solo LEE `DebugLog` (que ya oculta claves al guardar cada línea); no toca la reproducción ni el servidor.
 */
class DevLogActivity : CastvActivity() {

    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var infoView: TextView
    private lateinit var countView: TextView
    private lateinit var pauseBtn: TextView
    private val chips = ArrayList<TextView>()
    private val handler = Handler(Looper.getMainLooper())

    private var paused = false
    private var filter = 0
    private var query = ""
    private var lastVer = -1L
    private var shown = ""      // texto que se ve ahora (para copiar y compartir)
    private var ticks = 0
    private var logSp = 11               // [DEV-PRO-1] tamaño de letra del registro (A− y A+), se recuerda
    private var lastSelSize = 0          // [DEV-PRO-1] líneas que se veían la última vez (para el aviso «↓ N nuevas»)
    private var newCount = 0
    private lateinit var newPill: TextView

    private var txtColor = Color.BLACK
    private var mutedColor = Color.GRAY
    private var accent = Color.BLUE
    private var surface = Color.WHITE
    private var line = Color.LTGRAY

    private val filters = arrayOf("Todo", "TV", "En vivo", "Errores", "2.º plano", "Desde la marca")   // [DEV-PRO-1]

    private val tick = object : Runnable {
        override fun run() {
            if (ticks % 5 == 0) infoView.text = infoText()
            ticks++
            if (!paused) refresh(false)
            handler.postDelayed(this, 1000L)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = CastvToast.makeText(this, m, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)

        logSp = getSharedPreferences("castv", MODE_PRIVATE).getInt("dev_log_sp", 11).coerceIn(9, 18)   // [DEV-PRO-1]
        txtColor = ContextCompat.getColor(this, R.color.vlc_text)
        mutedColor = ContextCompat.getColor(this, R.color.vlc_muted)
        accent = Themes.accentNow(this)
        surface = Tarjeta.rellenoColor(this)   // [DESARROLLO-TRANSP-2] receta única de tarjeta (la de Ajustes)
        line = Tarjeta.bordeColor(this)   // [DESARROLLO-TRANSP-2]

        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        root.addView(DevUi.header(this, "Desarrollo · registro", "Lo que hace la app, en directo"))   // [DEV-PRO-1]

        // Datos de la conexión
        infoView = TextView(this)
        infoView.textSize = Tipo.METADATO
        infoView.typeface = Typeface.MONOSPACE
        infoView.setTextColor(mutedColor)
        infoView.setPadding(dp(14), dp(10), dp(14), dp(10))
        infoView.background = DevUi.card(this)
        infoView.text = infoText()
        val ilp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ilp.setMargins(dp(12), 0, dp(12), dp(8))
        root.addView(infoView, ilp)

        // Filtros
        val chipRow = LinearLayout(this)
        chipRow.orientation = LinearLayout.HORIZONTAL
        chipRow.setPadding(dp(12), 0, dp(12), 0)
        for (i in filters.indices) {
            val c = pill(filters[i], i == filter) {
                filter = i
                updateChips()
                refresh(true)
            }
            chips.add(c)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(8)
            chipRow.addView(c, lp)
        }
        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        // Búsqueda
        val search = EditText(this)
        search.hint = "Buscar en el registro"
        search.isSingleLine = true
        search.textSize = Tipo.FILA
        search.setTextColor(txtColor)
        search.setHintTextColor(mutedColor)
        search.setPadding(dp(16), dp(8), dp(16), dp(8))
        val sbg = GradientDrawable()
        sbg.cornerRadius = dp(24).toFloat()
        sbg.setColor(surface)
        sbg.setStroke(dp(1), line)
        search.background = sbg
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = (s?.toString() ?: "").trim()
                refresh(true)
            }
        })
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        slp.setMargins(dp(12), dp(8), dp(12), dp(4))
        root.addView(search, slp)

        // [DEV-PRO-1] fila del contador con letra A− y A+ y la «Marca»
        val countRow = LinearLayout(this)
        countRow.orientation = LinearLayout.HORIZONTAL
        countRow.gravity = Gravity.CENTER_VERTICAL
        countRow.setPadding(dp(16), 0, dp(8), 0)
        countRow.setBackgroundColor(Themes.color(this, R.attr.castvRowBg))   // [DESARROLLO-TRANSP-2] el contador y A−/A+/Marca se leen sobre la imagen
        countView = TextView(this)
        countView.textSize = Tipo.METADATO
        countView.setTextColor(mutedColor)
        countRow.addView(countView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countRow.addView(tool("A−", "Letra más pequeña") { setLogSp(logSp - 1) })
        countRow.addView(tool("A+", "Letra más grande") { setLogSp(logSp + 1) })
        countRow.addView(tool("Marca", "Poner una marca en el registro") { addMark() })
        root.addView(countRow)

        // El registro
        logView = TextView(this)
        logView.textSize = logSp.toFloat()   // [DEV-PRO-1]
        logView.typeface = Typeface.MONOSPACE
        logView.setTextColor(txtColor)
        logView.setTextIsSelectable(true)
        logView.setPadding(dp(12), dp(4), dp(12), dp(8))
        scroll = ScrollView(this)
        scroll.addView(logView)
        scroll.background = DevUi.card(this)   // [VISUAL-1] panel detrás del registro para leerlo sobre el fondo
        scroll.clipToPadding = true
        scroll.setPadding(0, dp(6), 0, dp(6))
        // [DEV-PRO-1] aviso flotante «↓ N nuevas» cuando subes a leer y siguen entrando líneas
        newPill = pill("", true) {
            newCount = 0
            newPill.visibility = View.GONE
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
        newPill.visibility = View.GONE
        newPill.textSize = Tipo.SECUNDARIO
        scroll.viewTreeObserver.addOnScrollChangedListener {
            if (newCount > 0 && atBottom()) {
                newCount = 0
                newPill.visibility = View.GONE
            }
        }
        val frame = FrameLayout(this)
        frame.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val plp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        plp.setMargins(0, 0, dp(10), dp(10))
        frame.addView(newPill, plp)
        val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        rlp.setMargins(dp(12), dp(2), dp(12), 0)
        root.addView(frame, rlp)

        // Botones de abajo
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(dp(8), dp(6), dp(8), dp(6))
        pauseBtn = pill("Pausar", false) { togglePause() }
        addBarButton(bar, pauseBtn)
        addBarButton(bar, pill("Copiar", false) { copyShown() })
        addBarButton(bar, pill("Compartir", false) { shareShown() })
        addBarButton(bar, pill("Limpiar", false) {
            try { DebugLog.clear() } catch (e: Exception) { }
            refresh(true)
            toast("🧹 Registro limpio")
        })
        root.addView(bar)
        root.addView(DevTabs.bar(this, 0))   // [DEV-TABS-1]

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh(true)
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    // ------------------------------------------------------------------ botones

    /** [DEV-PRO-1] Botón de texto pequeño (A−, A+, Marca) con zona táctil de 48 dp. */
    private fun tool(text: String, desc: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.SECUNDARIO
        t.gravity = Gravity.CENTER
        t.minWidth = dp(48)
        t.minHeight = dp(48)
        t.setTextColor(accent)
        t.setTypeface(null, Typeface.BOLD)
        t.contentDescription = desc
        t.setOnClickListener { onClick() }
        return t
    }

    private fun setLogSp(v: Int) {
        logSp = v.coerceIn(9, 18)
        logView.textSize = logSp.toFloat()
        getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("dev_log_sp", logSp).apply()
    }

    /** Pone una raya en el registro: haz la prueba y toca «Desde la marca» para ver (y copiar) solo lo que pasó después. */
    private fun addMark() {
        DebugLog.mark()
        toast("Marca puesta. Toca «Desde la marca» para ver solo lo que pase después")
        refresh(true)
    }

    private fun atBottom(): Boolean {
        val child = scroll.getChildAt(0) ?: return true
        return child.bottom - (scroll.height + scroll.scrollY) < dp(48)
    }

    private fun addBarButton(bar: LinearLayout, b: TextView) {
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginStart = dp(3)
        lp.marginEnd = dp(3)
        b.textSize = Tipo.SECUNDARIO
        b.setPadding(dp(4), 0, dp(4), 0)
        bar.addView(b, lp)
    }

    private fun pill(text: String, on: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.SECUNDARIO
        t.gravity = Gravity.CENTER
        t.minHeight = dp(48)   // objetivo táctil de 48 dp
        t.setPadding(dp(16), 0, dp(16), 0)
        styleChip(t, on)
        t.setOnClickListener { onClick() }
        return t
    }

    private fun styleChip(t: TextView, on: Boolean) {
        val g = GradientDrawable()
        g.cornerRadius = dp(24).toFloat()
        if (on) {
            g.setColor(accent)
            t.setTextColor(DevUi.onAccent(accent))
        } else {
            g.setColor(surface)
            g.setStroke(dp(1), line)
            t.setTextColor(txtColor)
        }
        t.background = g
    }

    private fun updateChips() {
        for (i in chips.indices) styleChip(chips[i], i == filter)
    }

    private fun togglePause() {
        paused = !paused
        pauseBtn.text = if (paused) "Seguir" else "Pausar"   // [DEV-ICONOS-2] sin emoji; el chip resaltado indica la pausa
        styleChip(pauseBtn, paused)
        if (paused) toast("En pausa: ya puedes seleccionar texto")
        else refresh(true)
    }

    private fun copyShown() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Registro CASTV", shown))
            toast("📋 Registro copiado")
        } catch (e: Exception) {
            toast("No se pudo copiar (es muy grande)")
        }
    }

    private fun shareShown() {
        try {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shown),
                "Compartir registro"))
        } catch (e: Exception) {
            toast("No se pudo abrir el selector para compartir")
        }
    }

    // ------------------------------------------------------------------ registro

    private fun isError(l: String): Boolean = DebugLog.isError(l)   // [DEV-PRO-1] una sola regla en DebugLog

    private fun inFilter(l: String, f: Int): Boolean = when (f) {
        1 -> l.contains("TV ") || l.contains("DLNA") || l.contains("SOAP") || l.contains("VOLUMEN")
        2 -> l.contains("LIVE") || l.contains("HUECO") || l.contains("AUTO-REENVIO")
        3 -> isError(l)
        4 -> l.contains("SEGUNDO PLANO")
        else -> true
    }

    private fun matches(l: String): Boolean =
        inFilter(l, filter) && (query.isEmpty() || l.contains(query, ignoreCase = true))

    private fun colorFor(l: String): Int = when {
        isError(l) -> DevUi.RED
        l.contains("⚠") || l.contains("RED-1: rechazado") -> DevUi.AMBER
        l.contains("SEGUNDO PLANO") -> mutedColor
        l.contains("✅") -> DevUi.GREEN
        l.contains("TV ") -> accent
        else -> 0
    }

    /** Redibuja solo si el registro cambió (o si [force]). Si estabas al final, baja solo; si subiste a leer, no te mueve y avisa cuántas líneas nuevas hay. */
    private fun refresh(force: Boolean) {
        val v = try { DebugLog.version() } catch (e: Exception) { -1L }
        if (!force && v == lastVer) return
        lastVer = v
        val all = try { DebugLog.dump().lines() } catch (e: Exception) { emptyList<String>() }
        val src = all.filter { it.isNotBlank() }

        // [DEV-PRO-1] números en los chips (TV, En vivo, Errores, 2.º plano): se ve de un vistazo dónde hay actividad
        for (i in 1..4) {
            val n = src.count { inFilter(it, i) }
            val label = filters[i] + (if (n > 0) " " + n else "")
            if (chips[i].text.toString() != label) chips[i].text = label
        }

        val markAt = src.indexOfLast { it.contains(DebugLog.MARK) }
        val base = if (filter == 5) (if (markAt >= 0) src.subList(markAt, src.size) else emptyList<String>()) else src
        val sel = base.filter { matches(it) }

        val wasBottom = atBottom()
        val grew = sel.size - lastSelSize
        lastSelSize = sel.size

        val sb = SpannableStringBuilder()
        for (l in sel) {
            val start = sb.length
            sb.append(l).append('\n')
            val end = sb.length
            if (l.contains(DebugLog.MARK)) {
                sb.setSpan(ForegroundColorSpan(accent), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                // la hora (HH:mm:ss) siempre apagada; el resto con el color de su tipo
                val ts = if (l.length > 8 && l[2] == ':' && l[5] == ':') 8 else 0
                val c = colorFor(l)
                if (c != 0) sb.setSpan(ForegroundColorSpan(c), start + ts, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (ts > 0) sb.setSpan(ForegroundColorSpan(mutedColor), start, start + ts, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        shown = sel.joinToString("\n")
        logView.text = when {
            sel.isNotEmpty() -> sb
            filter == 5 && markAt < 0 -> "(Aún no hay ninguna marca. Toca «Marca», haz la prueba y vuelve aquí.)"
            else -> "(Sin líneas con este filtro)"
        }
        val total = if (filter == 5) base.size else src.size
        countView.text = "${sel.size} de $total líneas" + (if (paused) " · en pausa" else " · en vivo")
        if (wasBottom || force) {
            newCount = 0
            newPill.visibility = View.GONE
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        } else if (grew > 0) {
            newCount += grew
            newPill.text = "↓ $newCount nuevas"
            newPill.visibility = View.VISIBLE
        }
    }

    // ------------------------------------------------------------------ datos de la conexión

    private fun phoneIp(): String? = try {
        java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces()).asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { java.util.Collections.list(it.inetAddresses).asSequence() }
            .firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) { null }

    private fun infoText(): String {
        val sb = StringBuilder()
        sb.append("Teléfono ").append(phoneIp() ?: "sin Wi-Fi").append(":").append(ServerPort.port)
        val err = ServerState.error
        if (err != null) sb.append(" · ⚠ ").append(err)
        sb.append("\nDestino: ").append(TvController.tvName.ifEmpty { "(sin elegir)" })
        val tvIp = TvController.tvIp
        if (tvIp == null) sb.append(" · sin conexión") else sb.append(" · ").append(tvIp).append(":").append(TvController.tvPort)
        sb.append("\nCalidad en vivo: ").append(DevUi.calidad(MediaServer.liveQuality))
        val st = DebugLog.stats()   // [DEV-PRO-1]
        sb.append("\nRegistro: ").append(st.total).append(" líneas · ").append(st.errors).append(if (st.errors == 1) " error" else " errores")
        return sb.toString()
    }
}
