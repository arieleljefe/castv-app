package com.castv.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * [NAV-1] Barra inferior › Navegador ([SECCIONES-1]): navegador propio con WebView. Barra de dirección con búsqueda, atrás, adelante, recargar,
 * barra de progreso, pestañas (normales y privadas), enlaces con mantener pulsado, subir archivos y pantalla completa de video.
 *
 * Pestaña privada: no guarda caché ni datos de formularios, se cierra limpiando la caché y la ventana no sale en las
 * capturas ni en «recientes». LÍMITE de Android: las cookies y el almacenamiento del sitio son los mismos para todas las
 * pestañas (el WebView del sistema no los separa), así que una pestaña privada no cierra tus sesiones ni te las oculta.
 * Sin extensiones, sin DRM (Netflix y similares no reproducen) y sin cuenta de Google.
 * [NAV-2] Favoritos, historial (solo pestañas normales) y pestañas abiertas que se recuerdan (solo las normales): ver [NavStore].
 * [WEB-ANCLAS-1] «Mis sitios»: cuadrícula de mosaicos con los favoritos y «+ Añadir sitio» (se pega el enlace).
 * [NAV-3] Descargas con avance, pausa y reanudación (ver [NavDownloads]); se guardan en Descargas/CASTV.
 * [NAV-4] Buscar en la página, sitio de escritorio (por pestaña) y tamaño del texto (para todas las pestañas).
 * [NAV-5] Permisos de sitio (cámara, micrófono y ubicación: siempre se pregunta; «Siempre» solo en sitios https y fuera de las
 * pestañas privadas) y ventanas emergentes (las que abre un toque tuyo van a una pestaña nueva; las demás se bloquean con aviso).
 * [NAV-6] «Enviar al TV»: manda a la TV un video de la página (los .mp4 y .m3u8 que la página carga y los `<video>` con dirección
 * directa), por el mismo camino que los enlaces de la pantalla principal; ver [NavHandoff]. Sin DRM ni videos `blob:`.
 */
class BrowserActivity : CastvActivity() {

    private class Tab(val web: WebView, val priv: Boolean) {
        var title = ""
        var url = ""
        var icon: Bitmap? = null      // [WEB-ANCLAS-3] logo de la página actual
        var iconUrl = ""
        var loading = false
        @Volatile var site = ""       // [NAV-ADS-1a] sitio de la página (se lee desde el hilo de red)
        val ads = java.util.concurrent.atomic.AtomicInteger(0)   // [NAV-ADS-1a] peticiones bloqueadas en esta página
        val subs = ArrayList<Pair<String, String>>()   // [TV-SUBS-1] pistas de subtítulos de la página: (idioma, dirección)
        var pending: String? = null   // [NAV-2] pestaña restaurada: se carga al abrirla, no antes
        var errSkips = 0              // [NAV-2] páginas de error que no deben entrar al historial
        var desktop = false           // [NAV-4] «Sitio de escritorio» (solo esta pestaña, no se recuerda al salir)
        val blocked = ArrayList<String>()   // [NAV-5] ventanas emergentes bloqueadas (máximo 5)
        val media = ArrayList<String>()     // [NAV-6] .mp4 y .m3u8 que la página pidió (máximo 12; se vacía al cambiar de página)
    }

    private val tabs = ArrayList<Tab>()
    private var cur = -1
    private val privAllow: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())   // [NAV-ADS-1a] permisos de pestañas privadas: no se guardan
    private var sawNormal = false          // [NAV-2] hubo alguna pestaña normal en esta sesión
    private var lastNormal: Tab? = null    // [NAV-2] la última pestaña normal que estuvo abierta

    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var urlBox: EditText
    private lateinit var urlFrame: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var btnBack: ImageView
    private lateinit var btnFwd: ImageView
    private lateinit var btnReload: ImageView
    private lateinit var tabCount: TextView
    private lateinit var findBar: LinearLayout     // [NAV-4]
    private lateinit var findBox: EditText
    private lateinit var findCount: TextView
    private lateinit var popupNote: TextView       // [NAV-5] aviso «Ventana emergente bloqueada»
    private lateinit var tvPill: TextView          // [NAV-TV-4] botón «Enviar al TV» que aparece solo cuando la página carga un video
    private var permDlg: AlertDialog? = null       // [NAV-5] la pregunta de permiso que está en pantalla
    private var permCb: ((Map<String, Boolean>) -> Unit)? = null

    private var txt = Color.BLACK
    private var muted = Color.GRAY
    private var accent = Color.BLUE

    private var fullView: View? = null
    private var fullCb: WebChromeClient.CustomViewCallback? = null
    private var fileCb: ValueCallback<Array<Uri>>? = null

    private val fileChooser = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = fileCb
        fileCb = null
        cb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->   // [NAV-5]
        val cb = permCb
        permCb = null
        cb?.invoke(res)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    override fun noteCovered(): Boolean = fullView != null
    private fun toast(m: String) = castvAviso(m)   // [INTERFAZ-1b]

    override fun onCreate(savedInstanceState: Bundle?) {
        // [WEB-ANCLAS-3] sin abrir esta base (obsoleta) el WebView no entrega los logos en `onReceivedIcon`
        try {
            @Suppress("DEPRECATION")
            android.webkit.WebIconDatabase.getInstance().open(getDir("nav_icondb", Context.MODE_PRIVATE).path)
        } catch (e: Exception) { DebugLog.err("NAV logos", e) }
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        txt = ContextCompat.getColor(this, R.color.vlc_text)
        muted = ContextCompat.getColor(this, R.color.vlc_muted)
        accent = Themes.accentNow(this)

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        root.isFocusable = true   // al soltar el foco de la barra no vuelve a ella (ni salta el teclado)
        root.isFocusableInTouchMode = true
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        // Barra de dirección
        urlFrame = LinearLayout(this)
        urlFrame.orientation = LinearLayout.HORIZONTAL
        urlFrame.gravity = Gravity.CENTER_VERTICAL
        urlFrame.setPadding(dp(14), 0, dp(14), 0)
        urlBox = EditText(this)
        urlBox.background = null
        urlBox.isSingleLine = true
        urlBox.maxLines = 1
        urlBox.textSize = Tipo.FILA
        urlBox.setTextColor(txt)
        urlBox.setHintTextColor(muted)
        urlBox.hint = "Buscar o escribir dirección"
        urlBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        urlBox.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        urlBox.setSelectAllOnFocus(true)
        urlBox.ellipsize = TextUtils.TruncateAt.END
        urlFrame.addView(urlBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        val topRow = LinearLayout(this)
        topRow.setPadding(dp(10), dp(8), dp(10), dp(6))
        topRow.addView(urlFrame, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(topRow)
        urlBox.setOnFocusChangeListener { _, has ->
            val t = tabs.getOrNull(cur)
            if (has) {
                if (t != null) urlBox.setText(t.url)
                urlBox.selectAll()
            } else {
                hideKeyboard()
                updateBar()
            }
        }
        urlBox.setOnEditorActionListener { _, action, ev ->
            val enter = ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN
            if (action == EditorInfo.IME_ACTION_GO || enter) {
                go(urlBox.text.toString())
                true
            } else false
        }

        // Progreso
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        progress.visibility = View.INVISIBLE
        progress.progressTintList = android.content.res.ColorStateList.valueOf(accent)
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        // [NAV-4] Barra de «Buscar en la página» (oculta hasta que se pide)
        findBar = LinearLayout(this)
        findBar.orientation = LinearLayout.HORIZONTAL
        findBar.gravity = Gravity.CENTER_VERTICAL
        findBar.setPadding(dp(14), 0, dp(4), 0)
        findBar.setBackgroundColor(Themes.color(this, R.attr.castvSurface))
        findBar.visibility = View.GONE
        findBox = EditText(this)
        findBox.background = null
        findBox.isSingleLine = true
        findBox.maxLines = 1
        findBox.textSize = Tipo.FILA
        findBox.setTextColor(txt)
        findBox.setHintTextColor(muted)
        findBox.hint = "Buscar en la página"
        findBox.inputType = InputType.TYPE_CLASS_TEXT
        findBox.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        findBar.addView(findBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        findCount = TextView(this)
        findCount.textSize = Tipo.SECUNDARIO
        findCount.setTextColor(muted)
        findCount.setPadding(dp(6), 0, dp(6), 0)
        findBar.addView(findCount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val findPrev = iconBtn(R.drawable.ic_web_back, "Anterior") { findStep(false) }
        findPrev.rotation = 90f    // la flecha de «atrás», girada, apunta hacia arriba
        val findNext = iconBtn(R.drawable.ic_web_back, "Siguiente") { findStep(true) }
        findNext.rotation = 270f   // y hacia abajo
        val findClose = iconBtn(R.drawable.ic_web_close, "Cerrar búsqueda") { hideFind() }
        for (v in listOf<View>(findPrev, findNext, findClose)) findBar.addView(v, LinearLayout.LayoutParams(dp(44), dp(44)))
        root.addView(findBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        findBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { findRun(s?.toString().orEmpty()) }
        })
        findBox.setOnEditorActionListener { _, action, ev ->
            val enter = ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN
            if (action == EditorInfo.IME_ACTION_SEARCH || enter) { findStep(true); true } else false
        }

        // Páginas
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // [NAV-5] Aviso de ventana emergente bloqueada (encima de la página, abajo)
        popupNote = TextView(this)
        popupNote.textSize = Tipo.SECUNDARIO
        popupNote.setTextColor(txt)
        popupNote.setPadding(dp(16), dp(10), dp(16), dp(10))
        val noteBg = DevUi.card(this)
        noteBg.cornerRadius = dp(20).toFloat()
        noteBg.setStroke(dp(2), accent)
        popupNote.background = noteBg
        popupNote.visibility = View.GONE
        popupNote.setOnClickListener { openBlocked() }
        val noteLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        noteLp.bottomMargin = dp(16)
        content.addView(popupNote, noteLp)

        // [NAV-TV-4] Botón visible «Enviar al TV»: sale abajo a la derecha cuando la página de ahora cargó un video; un toque = lo mismo que ⋮ › «Enviar al TV»
        tvPill = TextView(this)
        tvPill.text = "Enviar al TV"
        tvPill.textSize = Tipo.SECUNDARIO
        tvPill.setTextColor(txt)
        tvPill.gravity = Gravity.CENTER_VERTICAL
        tvPill.minHeight = dp(48)
        tvPill.compoundDrawablePadding = dp(8)
        tvPill.setPadding(dp(16), dp(8), dp(18), dp(8))
        ContextCompat.getDrawable(this, R.drawable.ic_tv)?.mutate()?.let { ic ->
            ic.setBounds(0, 0, dp(22), dp(22))
            ic.setTint(accent)
            tvPill.setCompoundDrawablesRelative(ic, null, null, null)
        }
        val pillBg = DevUi.card(this)
        pillBg.cornerRadius = dp(24).toFloat()
        pillBg.setStroke(dp(2), accent)
        tvPill.background = pillBg
        tvPill.contentDescription = "Enviar el video de esta página al TV"
        tvPill.visibility = View.GONE
        tvPill.setOnClickListener { enviarAlTv() }
        val pillLp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        pillLp.bottomMargin = dp(72)   // por encima del aviso de ventanas emergentes
        pillLp.marginEnd = dp(16)
        content.addView(tvPill, pillLp)

        // Barra de abajo
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(Themes.color(this, R.attr.castvSurface))
        btnBack = iconBtn(R.drawable.ic_web_back, "Atrás") { tabs.getOrNull(cur)?.web?.let { if (it.canGoBack()) it.goBack() } }
        btnFwd = iconBtn(R.drawable.ic_web_forward, "Adelante") { tabs.getOrNull(cur)?.web?.let { if (it.canGoForward()) it.goForward() } }
        btnReload = iconBtn(R.drawable.ic_web_reload, "Recargar") {
            val t = tabs.getOrNull(cur)
            if (t != null) { if (t.loading) t.web.stopLoading() else t.web.reload() }
        }
        val tabBtn = FrameLayout(this)
        tabCount = TextView(this)
        tabCount.textSize = Tipo.METADATO
        tabCount.setTypeface(null, Typeface.BOLD)
        tabCount.setTextColor(txt)
        tabCount.gravity = Gravity.CENTER
        val box = GradientDrawable()
        box.cornerRadius = dp(6).toFloat()
        box.setStroke(dp(2), txt)
        tabCount.background = box
        tabBtn.addView(tabCount, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        tabBtn.contentDescription = "Pestañas"
        applyRipple(tabBtn)
        tabBtn.setOnClickListener { showTabs() }
        val btnMore = iconBtn(R.drawable.ic_web_more, "Menú") { showMenu(it) }
        // [SECCIONES-2] la casa de NAV-SALIR-1 se quitó: la barra de secciones ya sale a CASTV. Se mantiene «Atrás» largo.
        btnBack.setOnLongClickListener { salir(); true }
        for (v in listOf<View>(btnBack, btnFwd, btnReload, tabBtn, btnMore)) {
            bar.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        root.addView(bar)
        sectionBar = SectionBar.create(this, SectionBar.BROWSER)   // [SECCIONES-2]
        root.addView(sectionBar)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { atras() }
        })

        val first = intent.getStringExtra("url")
        val priv = intent.getBooleanExtra("private", false)
        if (!priv) restoreTabs()   // [NAV-2] vuelven las pestañas de la vez anterior
        if (priv || tabs.isEmpty() || !first.isNullOrBlank()) newTab(first, priv)
    }

    // ------------------------------------------------------------------ Piezas de pantalla

    private fun applyRipple(v: View) {
        val sel = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, sel, true)) v.setBackgroundResource(sel.resourceId)
    }

    private fun iconBtn(res: Int, desc: String, onClick: (View) -> Unit): ImageView {
        val v = ImageView(this)
        v.setImageResource(res)
        v.setColorFilter(txt)
        v.contentDescription = desc
        v.scaleType = ImageView.ScaleType.CENTER_INSIDE
        v.setPadding(dp(14), dp(14), dp(14), dp(14))
        applyRipple(v)
        v.setOnClickListener { onClick(v) }
        return v
    }

    private fun hideKeyboard() {
        try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBox.windowToken, 0)
        } catch (e: Exception) { }
    }

    private fun hostOf(url: String): String = try { Uri.parse(url).host ?: "" } catch (e: Exception) { "" }

    private fun nameOf(t: Tab): String = t.title.ifEmpty { hostOf(t.url) }.ifEmpty { "Pestaña nueva" }

    /** Refresca la barra con lo de la pestaña de ahora (dirección, botones, progreso, contador). */
    private fun updateBar() {
        val t = tabs.getOrNull(cur) ?: return
        if (!urlBox.hasFocus()) {
            urlBox.setText(t.url.removePrefix("https://").removePrefix("http://"))
            urlBox.setTextColor(if (t.url.startsWith("http://")) DevUi.AMBER else txt)   // sitio sin cifrar: la dirección sale en ámbar
        }
        val bg = DevUi.card(this)
        bg.cornerRadius = dp(23).toFloat()
        if (t.priv) bg.setStroke(dp(2), accent)
        urlFrame.background = bg
        urlBox.hint = if (t.priv) "Navegación privada" else "Buscar o escribir dirección"
        btnBack.alpha = if (t.web.canGoBack()) 1f else 0.35f
        btnFwd.alpha = if (t.web.canGoForward()) 1f else 0.35f
        btnReload.setImageResource(if (t.loading) R.drawable.ic_web_close else R.drawable.ic_web_reload)
        btnReload.contentDescription = if (t.loading) "Detener" else "Recargar"
        tabCount.text = tabs.size.toString()
        if (!t.loading) progress.visibility = View.INVISIBLE
        updateTvPill()   // [NAV-TV-4]
    }

    /** [NAV-TV-4] El botón «Enviar al TV» se ve solo si la pestaña de ahora ya pidió algún video (sin piezas ni publicidad, como en noteMedia). */
    private fun updateTvPill() {
        if (!::tvPill.isInitialized) return
        val t = tabs.getOrNull(cur)
        val hay = t != null && synchronized(t.media) { t.media.isNotEmpty() }
        tvPill.visibility = if (hay) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------------ Pestañas

    private val maxTabs = 20

    private fun newTab(url: String?, priv: Boolean) {
        if (tabs.size >= maxTabs) { toast("Máximo $maxTabs pestañas: cierra alguna"); return }
        val t = Tab(WebView(this), priv)
        setup(t)
        tabs.add(t)
        if (!priv) sawNormal = true
        content.addView(t.web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        select(tabs.size - 1)
        t.web.loadUrl(if (url.isNullOrBlank()) NavUrl.home(this) else NavUrl.resolve(this, url))
    }

    /** [WEB-ANCLAS-2] Pestaña nueva pedida por la persona (sin enlace): carga el inicio del buscador y, si ya hay sitios guardados,
     *  abre «Mis sitios» encima para elegir uno (cerrar la hoja deja el buscador). Las pestañas con enlace no pasan por aquí. */
    private fun nuevaVacia(priv: Boolean) {
        newTab(null, priv)
        if (NavStore.sitesOnNewTab(this) && NavStore.favs(this).isNotEmpty()) window.decorView.post { if (!isFinishing && !isDestroyed) showSitios() }
    }

    /** [NAV-2] Abre de nuevo las pestañas normales guardadas. Solo se carga la que se ve; las demás cargan al tocarlas. */
    private fun restoreTabs() {
        val saved = NavStore.savedTabs(this).take(maxTabs)
        if (saved.isEmpty()) return
        for (e in saved) {
            val t = Tab(WebView(this), false)
            setup(t)
            t.url = e.url
            t.title = e.title
            t.pending = e.url
            tabs.add(t)
            content.addView(t.web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        sawNormal = true
        select(NavStore.savedCurrent(this).coerceIn(0, tabs.size - 1))
    }

    private fun select(i: Int) {
        if (i !in tabs.indices) return
        cur = i
        hideFind()   // [NAV-4] la búsqueda es de una pestaña: al cambiar se cierra
        popupNote.visibility = View.GONE   // [NAV-5] y el aviso de emergentes también
        popupNote.bringToFront()           // [NAV-5] las páginas se añaden después: el aviso debe quedar encima
        if (::tvPill.isInitialized) tvPill.bringToFront()   // [NAV-TV-4] y el botón de la TV también
        for ((k, t) in tabs.withIndex()) {
            if (k == i) { t.web.visibility = View.VISIBLE; t.web.onResume() }
            else { t.web.visibility = View.GONE; t.web.onPause() }
        }
        val t = tabs[i]
        if (!t.priv) lastNormal = t
        val p = t.pending
        if (p != null) { t.pending = null; t.web.loadUrl(p) }
        if (t.priv) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)   // sin capturas ni vista en «recientes»
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        progress.visibility = View.INVISIBLE
        urlBox.clearFocus()
        updateBar()
    }

    private fun destroyTab(t: Tab) {
        try {
            t.web.stopLoading()
            if (t.priv) { t.web.clearCache(true); t.web.clearHistory() }
            (t.web.parent as? ViewGroup)?.removeView(t.web)
            t.web.destroy()
        } catch (e: Exception) { DebugLog.err("NAV destruir-pestaña", e) }
    }

    /** Cierra la pestaña [i]. Con [keepOne], si era la última se abre una nueva (si no, se cierra el navegador). */
    private fun closeTab(i: Int, keepOne: Boolean) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        destroyTab(t)
        if (tabs.isEmpty()) {
            cur = -1
            if (keepOne) newTab(null, false) else finish()
            return
        }
        select(minOf(i, tabs.size - 1))
    }

    private fun showTabs() {
        hideKeyboard()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(4))
        var dlg: AlertDialog? = null
        for ((i, t) in tabs.withIndex()) {
            val row = LinearLayout(this)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(dp(14), dp(8), dp(4), dp(8))
            val bg = DevUi.card(this)
            if (i == cur) bg.setStroke(dp(2), accent)
            row.background = bg
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            val name = TextView(this)
            name.text = (if (t.priv) "Privada · " else "") + nameOf(t)
            name.textSize = Tipo.FILA
            name.setTypeface(null, Typeface.BOLD)
            name.setTextColor(txt)
            name.isSingleLine = true
            name.ellipsize = TextUtils.TruncateAt.END
            col.addView(name)
            val u = TextView(this)
            u.text = t.url.removePrefix("https://").removePrefix("http://")
            u.textSize = Tipo.METADATO
            u.setTextColor(muted)
            u.isSingleLine = true
            u.ellipsize = TextUtils.TruncateAt.END
            col.addView(u)
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val x = iconBtn(R.drawable.ic_web_close, "Cerrar pestaña") {
                dlg?.dismiss()
                closeTab(i, true)
                if (tabs.size > 1) showTabs()
            }
            row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
            row.setOnClickListener { dlg?.dismiss(); select(i) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            box.addView(row, lp)
        }
        val sv = ScrollView(this)
        sv.addView(box)
        dlg = AlertDialog.Builder(this)
            .setTitle("Pestañas (" + tabs.size + ")")
            .setView(sv)
            .setPositiveButton("Nueva") { _, _ -> nuevaVacia(false) }   // [WEB-ANCLAS-2]
            .setNeutralButton("Nueva privada") { _, _ -> nuevaVacia(true) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------------------------------ Navegar

    private fun go(text: String) {
        val t = tabs.getOrNull(cur) ?: return
        if (text.isBlank()) return
        t.errSkips = 0
        t.web.loadUrl(NavUrl.resolve(this, text))
        urlBox.clearFocus()
        t.web.requestFocus()
    }

    /** [NAV-SALIR-1] Cierra el navegador de una vez. Las pestañas normales se guardan en onPause y vuelven al abrirlo; las
     *  privadas no se guardan, y se avisa. */
    private fun salir() {
        if (tabs.any { it.priv }) toast("Las pestañas privadas se cerraron")
        finish()
    }

    private fun atras() {
        if (fullView != null) { exitFull(); return }
        if (::findBar.isInitialized && findBar.visibility == View.VISIBLE) { hideFind(); return }   // [NAV-4]
        if (urlBox.hasFocus()) { urlBox.clearFocus(); tabs.getOrNull(cur)?.web?.requestFocus(); return }
        val t = tabs.getOrNull(cur)
        if (t != null && t.web.canGoBack()) { t.web.goBack(); return }
        if (tabs.size > 1) { closeTab(cur, false); return }
        // [SECCIONES-3] salir con «Atrás» vuelve a CASTV sin destruir la página (cerrar de verdad: ⋮ o «Atrás» largo)
        if (isTaskRoot) finish() else SectionBar.open(this, SectionBar.BACK)
    }

    /** [NAV-ADS-1b] Esconde los huecos de anuncios de la página, si el bloqueo aplica aquí. */
    private fun hideAds(t: Tab) {
        val js = NavAds.hideScript(this, t.site, if (t.priv) privAllow else emptySet()) ?: return
        t.web.evaluateJavascript(js, null)
    }

    /** [NAV-ADS-1b] Fecha de la lista, actualizar y volver atrás. */
    private fun listaAnuncios(t: Tab) {
        val b = AlertDialog.Builder(this)
            .setTitle("Lista de anuncios")
            .setMessage("En uso: " + NavAds.listDate(this))
            .setPositiveButton("Actualizar") { _, _ ->
                val app = applicationContext
                toast("Bajando la lista…")
                Thread {
                    val msg = NavAds.update(app)
                    runOnUiThread { if (!isFinishing && !isDestroyed) { toast(msg); if (t.pending == null && NavStore.isWeb(t.url)) t.web.reload() } }
                }.start()
            }
            .setNegativeButton("Cerrar", null)
        if (NavAds.hasDownloaded(this)) b.setNeutralButton("Volver atrás") { _, _ ->
            toast(NavAds.rollback(this))
            if (t.pending == null && NavStore.isWeb(t.url)) t.web.reload()
        }
        b.show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup(t: Tab) {
        val w = t.web
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.javaScriptCanOpenWindowsAutomatically = true   // [NAV-5] así llega el aviso; onCreateWindow decide (toque tuyo = pestaña nueva, si no, bloqueada)
        s.setSupportMultipleWindows(true)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.textZoom = zoomNow()   // [NAV-4]
        if (t.priv) {
            s.cacheMode = WebSettings.LOAD_NO_CACHE
            s.saveFormData = false   // (obsoleto en Android 8+, no hace daño)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)

        WebExtractor.attach(w, { url, origin -> noteExtracted(t, url, origin) }, { lang, url -> noteSub(t, lang, url) })   // [EXTRACTOR-1] [TV-SUBS-1]

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                return when ((u.scheme ?: "").lowercase()) {
                    "http", "https", "about", "blob" -> false
                    "mailto", "tel", "sms" -> {
                        try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { toast("No hay una app para abrir eso") }
                        true
                    }
                    else -> { toast("Enlace a otra app bloqueado"); true }   // intent:, market:, data:, file:, javascript:…
                }
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                noteMedia(t, request.url.toString(), request.requestHeaders)   // [NAV-6] [NAV-TV-2] solo anota
                // [NAV-ADS-1a] nunca la página principal ni lo que parezca video
                val u = request.url.toString()
                if (!request.isForMainFrame && !mediaLike(u) && !probableVideo(u, request.requestHeaders) &&
                    NavAds.blocks(this@BrowserActivity, request.url.host, t.site, if (t.priv) privAllow else emptySet())) {
                    t.ads.incrementAndGet()
                    return WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                synchronized(t.media) { t.media.clear() }   // [NAV-6]
                synchronized(t.subs) { t.subs.clear() }   // [TV-SUBS-1]
                t.loading = true
                t.url = url ?: t.url
                t.site = NavAds.site(t.url)   // [NAV-ADS-1a]
                t.ads.set(0)
                t.title = ""
                t.icon = null   // [WEB-ANCLAS-3]
                if (tabs.getOrNull(cur) === t) {
                    progress.progress = 5
                    progress.visibility = View.VISIBLE
                    updateBar()
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String?) { desktopViewport(t); hideAds(t) }   // [NAV-4] [NAV-ADS-1b]

            override fun onPageFinished(view: WebView, url: String?) {
                t.loading = false
                desktopViewport(t)   // [NAV-4]
                t.url = url ?: t.url
                hideAds(t)   // [NAV-ADS-1b]
                if (t.errSkips > 0) t.errSkips--
                else if (!t.priv) {
                    NavStore.visit(this@BrowserActivity, t.title.ifEmpty { view.title ?: "" }, t.url)   // [NAV-2]
                    NavStore.autoTitle(this@BrowserActivity, t.url, t.title.ifEmpty { view.title ?: "" })   // [WEB-ANCLAS-2]
                }
                if (tabs.getOrNull(cur) === t) updateBar()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                val msg = when (error.errorCode) {
                    WebViewClient.ERROR_HOST_LOOKUP -> "No se encontró el sitio. Revisa la dirección y tu conexión."
                    WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO -> "No se pudo conectar con el sitio."
                    WebViewClient.ERROR_TIMEOUT -> "El sitio tardó demasiado en responder."
                    else -> error.description?.toString() ?: "Error desconocido"
                }
                showError(t, request.url.toString(), msg)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()   // nunca se sigue adelante con un certificado malo
                showError(t, error.url ?: t.url, "La conexión no es segura: el certificado del sitio no es de fiar.")
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                runOnUiThread {
                    val i = tabs.indexOf(t)
                    if (i >= 0) { closeTab(i, true); toast("La pestaña se cerró por un fallo del sitio") }
                }
                return true
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (tabs.getOrNull(cur) !== t) return
                progress.progress = newProgress
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.INVISIBLE
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {   // [WEB-ANCLAS-3]
                if (t.priv || icon == null) return
                val u = view.url ?: t.url
                t.icon = icon
                t.iconUrl = u
                NavStore.saveIcon(this@BrowserActivity, u, icon)
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                t.title = title ?: ""
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {   // [NAV-5]
                return popupWindow(t, isUserGesture, resultMsg)
            }

            override fun onPermissionRequest(request: PermissionRequest) {   // [NAV-5]
                runOnUiThread {
                    val kinds = ArrayList<String>()
                    for (r in request.resources) {
                        if (r == PermissionRequest.RESOURCE_VIDEO_CAPTURE) kinds.add(NavStore.KIND_CAM)
                        else if (r == PermissionRequest.RESOURCE_AUDIO_CAPTURE) kinds.add(NavStore.KIND_MIC)
                    }
                    if (kinds.isEmpty()) { request.deny(); return@runOnUiThread }
                    siteDecision(t, request.origin.toString(), kinds) { ok ->
                        val res = ArrayList<String>()
                        if (NavStore.KIND_CAM in ok) res.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                        if (NavStore.KIND_MIC in ok) res.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                        try {
                            if (res.isEmpty()) request.deny() else request.grant(res.toTypedArray())
                        } catch (e: Exception) { DebugLog.err("NAV permiso-sitio", e) }
                    }
                }
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) { runOnUiThread { permDlg?.dismiss() } }

            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {   // [NAV-5]
                runOnUiThread {
                    siteDecision(t, origin, listOf(NavStore.KIND_GEO)) { ok -> callback.invoke(origin, ok.isNotEmpty(), false) }
                }
            }

            override fun onGeolocationPermissionsHidePrompt() { runOnUiThread { permDlg?.dismiss() } }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) = enterFull(view, callback)

            override fun onHideCustomView() = exitFull()

            override fun onShowFileChooser(webView: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                try {
                    fileChooser.launch(params.createIntent())
                } catch (e: Exception) {
                    fileCb = null
                    cb.onReceiveValue(null)
                    toast("No se pudo abrir el selector de archivos")
                }
                return true
            }
        }

        w.setFindListener { active, total, _ ->   // [NAV-4]
            if (tabs.getOrNull(cur) === t && findBar.visibility == View.VISIBLE) {
                findCount.text = if (findBox.text.isNullOrEmpty()) "" else if (total == 0) "Sin resultados" else (active + 1).toString() + " de " + total
            }
        }

        w.setDownloadListener { url, agent, disp, mime, len -> askDownload(t, url, agent, disp, mime, len) }

        w.setOnLongClickListener {
            val r = w.hitTestResult
            val ex = r.extra
            val isLink = r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            if (isLink && ex != null && (ex.startsWith("http://") || ex.startsWith("https://"))) { linkMenu(ex); true }
            else if (r.type == WebView.HitTestResult.IMAGE_TYPE && ex != null && (ex.startsWith("http://") || ex.startsWith("https://"))) { imageMenu(t, ex); true }   // [NAV-3]
            else false
        }
    }

    private fun showError(t: Tab, url: String, msg: String) {
        t.loading = false
        t.errSkips = 2   // [NAV-2] la página fallida y la de error no entran al historial
        val u = TextUtils.htmlEncode(url)
        val html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'><style>" +
            "body{font-family:sans-serif;margin:0;padding:32px 24px;background:#fff;color:#1b1f24}" +
            "@media(prefers-color-scheme:dark){body{background:#0e1218;color:#e6e9ee}a{color:#7dd3fc}}" +
            "h2{margin:0 0 12px}p{opacity:.8;word-break:break-all}a{font-size:18px}</style></head><body>" +
            "<h2>No se pudo abrir la página</h2><p>" + u + "</p><p>" + TextUtils.htmlEncode(msg) +
            "</p><p><a href=\"" + u + "\">Reintentar</a></p></body></html>"
        t.web.loadDataWithBaseURL(url, html, "text/html", "utf-8", url)
    }

    // ------------------------------------------------------------------ Menús

    private fun linkMenu(link: String) {
        AlertDialog.Builder(this)
            .setTitle(hostOf(link).ifEmpty { "Enlace" })
            .setItems(arrayOf("Abrir en pestaña nueva", "Abrir en pestaña privada", "Copiar enlace", "Compartir enlace")) { _, w ->
                when (w) {
                    0 -> newTab(link, false)
                    1 -> newTab(link, true)
                    2 -> copiar(link)
                    else -> compartir(link)
                }
            }
            .show()
    }

    /** [NAV-7] El menú ⋮ es una hoja inferior con iconos, 2 opciones por fila y 4 grupos (antes una lista de 17 filas). */
    private fun showMenu(anchor: View) {
        val t = tabs.getOrNull(cur) ?: return
        val isWebPage = NavStore.isWeb(t.url)
        val isFav = isWebPage && NavStore.isFav(this, t.url)
        val bajando = NavDownloads.activas()
        class Op(val id: Int, val label: String, val state: String, val icon: Int)
        val groups = ArrayList<Pair<String, List<Op>>>()
        groups.add("Pestañas" to listOf(
            Op(1, "Nueva pestaña", "", R.drawable.ic_vp_add),
            Op(2, "Nueva pestaña privada", "", R.drawable.ic_mas_incognito),
            Op(3, "Mis sitios", "", R.drawable.ic_mas_globe),   // [WEB-ANCLAS-1] antes «Inicio» (el inicio del buscador sigue en esa hoja)
            Op(8, "Cerrar navegador", "", R.drawable.ic_web_close)))
        val saved = ArrayList<Op>()
        saved.add(Op(9, "Favoritos", "", R.drawable.ic_vp_star))
        saved.add(Op(10, if (isFav) "Quitar de favoritos" else "Agregar a favoritos", "",
            if (isFav) R.drawable.ic_vp_star else R.drawable.ic_vp_star_border))
        if (!t.priv) saved.add(Op(11, "Historial", "", R.drawable.ic_mn_history))
        if (!t.priv) saved.add(Op(18, "Guardar para leer después", "", R.drawable.ic_mn_download))   // [LEER-28]
        NavStore.later(this).size.let { n -> saved.add(Op(19, "Leer después", if (n > 0) "$n guardadas" else "", R.drawable.ic_vp_subs)) }   // [LEER-28]
        saved.add(Op(12, "Descargas", if (bajando > 0) bajando.toString() + " en curso" else "", R.drawable.ic_mn_download))   // [NAV-3]
        groups.add("Guardado" to saved)
        groups.add("Esta página" to listOf(
            Op(17, "Enviar al TV", "", R.drawable.ic_tv),   // [NAV-6]
            Op(25, "Reproducir enlace", "", R.drawable.ic_vp_play),   // [REORDENAR-CASA-1d]
            Op(21, "Descargar video", "", R.drawable.ic_mn_download),   // [DESCARGA-30]
            Op(13, "Buscar en la página", "", R.drawable.ic_search),   // [NAV-4]
            Op(14, "Sitio de escritorio", if (t.desktop) "Sí" else "No", R.drawable.ic_vp_aspect),
            Op(15, "Tamaño del texto", zoomNow().toString() + " %", R.drawable.ic_vp_subs),
            Op(16, "Permisos del sitio", "", R.drawable.ic_vp_lock),   // [NAV-5]
            Op(20, "Modo lectura", "", R.drawable.ic_vp_subs),   // [LECTURA-29]
            Op(7, "Buscador", NavUrl.engineNames[NavUrl.engine(this)].toString(), R.drawable.ic_vp_build)))
        val adsAllowed = (NavAds.allowed(this) + privAllow).any { NavAds.under(t.site, it) }   // [NAV-ADS-1a]
        groups.add("Anuncios" to listOf(
            Op(22, "Bloquear anuncios", if (!NavAds.isOn(this)) "No" else "Sí · " + t.ads.get() + " aquí", R.drawable.ic_vp_lock),
            Op(23, "Permitir en este sitio", if (adsAllowed) "Sí" else "No", R.drawable.ic_mas_globe),
            Op(24, "Lista de anuncios", NavAds.listDate(this), R.drawable.ic_mn_download)))
        groups.add("Compartir" to listOf(
            Op(4, "Compartir enlace", "", R.drawable.ic_mn_share),
            Op(5, "Copiar enlace", "", R.drawable.ic_mas_copy),
            Op(6, "Abrir en otra app", "", R.drawable.ic_mas_link)))

        // Las acciones son las mismas de siempre (el `when` del menú anterior), ahora en una función local.
        fun act(id: Int) {
            val link = t.url
            val web = NavStore.isWeb(link)
            when (id) {
                1 -> nuevaVacia(false)   // [WEB-ANCLAS-2]
                2 -> nuevaVacia(true)
                3 -> showSitios()
                4 -> if (web) compartir(link) else toast("No hay un enlace que compartir")
                5 -> if (web) copiar(link) else toast("No hay un enlace que copiar")
                6 -> if (web) {
                    try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(link)), "Abrir con")) }
                    catch (e: Exception) { toast("No hay una app para abrirlo") }
                } else toast("No hay un enlace que abrir")
                7 -> elegirBuscador()
                8 -> salir()
                9 -> showFavs()
                10 -> if (!web) toast("Abre una página para guardarla")
                    else if (NavStore.isFav(this, link)) { NavStore.removeFav(this, link); toast("Quitado de favoritos") }
                    else if (NavStore.addFav(this, nameOf(t), link)) toast("Agregado a favoritos")
                    else toast("No se pudo agregar (máximo " + NavStore.MAX_FAVS + ")")
                11 -> showHistory()
                12 -> showDownloads()
                13 -> showFind()
                14 -> {
                    t.desktop = !t.desktop
                    applyDesktop(t)
                    toast(if (t.desktop) "Sitio de escritorio" else "Sitio para móvil")
                    if (web && t.pending == null) t.web.reload()
                }
                15 -> elegirZoom()
                16 -> showSitePerms()
                17 -> enviarAlTv()
                25 -> SectionBar.open(this, "link")   // [REORDENAR-CASA-1d] el recuadro de siempre, en la principal
                18 -> guardarParaLeer(t)   // [LEER-28]
                19 -> showLater()
                20 -> modoLectura(t)   // [LECTURA-29]
                21 -> descargarVideo(t)   // [DESCARGA-30]
                24 -> listaAnuncios(t)   // [NAV-ADS-1b]
                22 -> {   // [NAV-ADS-1a]
                    NavAds.setOn(this, !NavAds.isOn(this))
                    toast(if (NavAds.isOn(this)) "Bloqueo de anuncios activado" else "Bloqueo de anuncios desactivado")
                    if (web && t.pending == null) t.web.reload()
                }
                23 -> if (!web || t.site.isEmpty()) toast("Abre una página primero") else {
                    val allow = !adsAllowed
                    if (!t.priv) NavAds.setAllowed(this, t.site, allow)
                    if (allow && t.priv) privAllow.add(t.site)
                    if (!allow) privAllow.removeAll { NavAds.under(t.site, it) }
                    toast(if (allow) "Anuncios permitidos en " + t.site else "Anuncios bloqueados en " + t.site)
                    if (t.pending == null) t.web.reload()
                }
            }
        }

        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val r = dp(20).toFloat()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(20))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Themes.color(this@BrowserActivity, R.attr.castvSheetBg))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val sel = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
        for ((name, ops) in groups) {
            root.addView(TextView(this).apply {
                text = name
                textSize = Tipo.SECUNDARIO
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(accent)
                setPadding(dp(20), dp(14), dp(20), dp(4))
            })
            for (pairOps in ops.chunked(2)) {
                val pair = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(8), 0, dp(8), 0)
                }
                for (op in pairOps) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(56)
                        setPadding(dp(12), dp(8), dp(8), dp(8))
                        setBackgroundResource(sel.resourceId)
                        setOnClickListener {
                            sheet.dismiss()
                            act(op.id)
                        }
                    }
                    row.addView(ImageView(this).apply {
                        setImageResource(op.icon)
                        setColorFilter(muted)
                        layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                    })
                    val texts = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
                    }
                    texts.addView(TextView(this).apply {
                        text = op.label
                        textSize = Tipo.SECUNDARIO
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(txt)
                    })
                    if (op.state.isNotEmpty()) {
                        texts.addView(TextView(this).apply {
                            text = op.state
                            textSize = Tipo.METADATO
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(muted)
                        })
                    }
                    row.addView(texts)
                    pair.addView(row, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                }
                if (pairOps.size == 1) pair.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                root.addView(pair)
            }
        }
        val scroll = androidx.core.widget.NestedScrollView(this)
        scroll.addView(root)
        sheet.setContentView(scroll)
        (scroll.parent as? View)?.setBackgroundColor(0)
        sheet.setOnShowListener {
            sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        sheet.show()
    }

    // ------------------------------------------------------------------ [NAV-2] Favoritos e historial

    private fun showFavs() = showEntries("Favoritos", { NavStore.favs(this) }, false,
        { NavStore.removeFav(this, it.url) }, null)

    // ------------------------------------------------------------------ [LEER-28] Leer después

    /** ⋮ › «Guardar para leer después»: guarda lo que el WebView ya cargó en un solo archivo (.mht) dentro de CASTV. */
    private fun guardarParaLeer(t: Tab) {
        val link = t.url
        if (t.priv) { toast("En pestañas privadas no se guarda nada"); return }
        if (!NavStore.isWeb(link) || t.pending != null) { toast("Abre una página para guardarla"); return }
        if (t.loading) { toast("Espera a que la página termine de cargar"); return }
        val id = System.currentTimeMillis()
        val dir = NavStore.laterDir(this)
        dir.mkdirs()
        val f = java.io.File(dir, "$id.mht")
        val title = nameOf(t)
        toast("Guardando…")
        try {
            t.web.saveWebArchive(f.path, false) { saved ->
                if (saved == null || !f.exists() || f.length() < 200L) {
                    f.delete()
                    DebugLog.add("LEER-28: no se pudo guardar la página")
                    if (!isFinishing) toast("No se pudo guardar esta página")
                } else {
                    val quitadas = NavStore.addLater(this, title, link, id)
                    DebugLog.add("LEER-28: página guardada (" + (f.length() / 1024) + " KB)" + (if (quitadas > 0) ", se quitaron $quitadas viejas" else ""))
                    if (!isFinishing) toast("📖 Guardada para leer sin conexión" + (if (quitadas > 0) " (se quitó la más vieja: tope de " + NavStore.MAX_LATER + " páginas o 100 MB)" else ""))
                }
            }
        } catch (e: Exception) {
            f.delete()
            DebugLog.err("LEER-28 guardar", e)
            toast("No se pudo guardar esta página")
        }
    }

    // ------------------------------------------------------------------ [LECTURA-29] Modo lectura

    /** Lo que se saca de la página: título y bloques (true = encabezado, false = párrafo). */
    private class ReaderDoc(val title: String, val blocks: List<Pair<Boolean, String>>)

    /**
     * Busca el bloque de la página con más texto en párrafos (o un `<article>`) y devuelve título y texto plano, sin menús,
     * anuncios, formularios ni imágenes. Devuelve un JSON como texto: {ok, title, b:[{h|p}]}. Solo lee; no cambia la página.
     */
    private val readerJs = """
(function(){
 try{
  function tx(n){return (n.innerText||n.textContent||'').replace(/\s+/g,' ').trim();}
  var bad=/(^|[^a-z])(nav|menu|footer|header|aside|sidebar|comment|comments|share|social|advert|ads?|cookie|banner|related|promo|newsletter|popup|modal|subscribe)([^a-z]|$)/i;
  var tags=/^(SCRIPT|STYLE|NOSCRIPT|NAV|ASIDE|FOOTER|FORM|BUTTON|IFRAME|SVG|FIGURE|SELECT|TEXTAREA|INPUT)$/;
  function skip(n){
    if(!n||n.nodeType!==1) return false;
    if(tags.test(n.tagName)) return true;
    var c=(typeof n.className==='string'?n.className:'')+' '+(n.id||'');
    return bad.test(c);
  }
  var cands=document.querySelectorAll('article,main,[role=main],section,div');
  var best=null,bs=0;
  for(var i=0;i<cands.length&&i<2500;i++){
    var c=cands[i]; if(skip(c)) continue;
    var ps=c.querySelectorAll(':scope > p, :scope > * > p'); var s=0;
    for(var j=0;j<ps.length;j++){var L=tx(ps[j]).length; if(L>=60) s+=L;}
    if(c.tagName==='ARTICLE') s=s*1.5;
    if(s>bs){bs=s;best=c;}
  }
  if(!best||bs<300) return JSON.stringify({ok:false});
  var out=[],total=0,els=best.querySelectorAll('h1,h2,h3,p,li,blockquote');
  for(var k=0;k<els.length&&out.length<400&&total<80000;k++){
    var e=els[k],p=e,no=false;
    while(p&&p!==best){ if(skip(p)){no=true;break;} p=p.parentNode; }
    if(no) continue;
    var t=tx(e); if(!t) continue;
    var g=e.tagName;
    if(/^H/.test(g)){ if(t.length<=160){ out.push({h:t}); total+=t.length; } }
    else if(t.length>=40||(g==='LI'&&t.length>=20)){ out.push({p:(g==='LI'?'\u2022 ':'')+t}); total+=t.length; }
  }
  if(out.length<2) return JSON.stringify({ok:false});
  return JSON.stringify({ok:true,title:(document.title||'').trim(),b:out});
 }catch(e){ return JSON.stringify({ok:false}); }
})()
"""

    private fun parseReader(raw: String?): ReaderDoc? {
        if (raw == null || raw == "null") return null
        try {
            val txt = org.json.JSONTokener(raw).nextValue() as? String ?: return null
            val o = org.json.JSONObject(txt)
            if (!o.optBoolean("ok")) return null
            val arr = o.optJSONArray("b") ?: return null
            val out = ArrayList<Pair<Boolean, String>>()
            for (i in 0 until arr.length()) {
                val b = arr.optJSONObject(i) ?: continue
                val h = b.optString("h")
                val p = b.optString("p")
                if (h.isNotEmpty()) out.add(Pair(true, h)) else if (p.isNotEmpty()) out.add(Pair(false, p))
            }
            return if (out.size < 2) null else ReaderDoc(o.optString("title"), out)
        } catch (e: Exception) { DebugLog.err("LECTURA-29", e); return null }
    }

    /** ⋮ › «Modo lectura»: saca el texto de la página abierta y lo muestra grande y limpio. */
    private fun modoLectura(t: Tab) {
        if (t.priv) { toast("En pestañas privadas no hay modo lectura"); return }
        if (!NavStore.isWeb(t.url) || t.pending != null) { toast("Abre una página para leerla"); return }
        toast("Preparando la lectura…")
        t.web.evaluateJavascript(readerJs) { raw ->
            if (isFinishing) return@evaluateJavascript
            val doc = parseReader(raw)
            if (doc == null) {
                DebugLog.add("LECTURA-29: no se encontró un texto para leer")
                toast("No encontré un texto para leer en esta página")
            } else {
                DebugLog.add("LECTURA-29: " + doc.blocks.size + " bloques, " + doc.blocks.sumOf { it.second.length } + " caracteres")
                showReader(doc.title.ifEmpty { nameOf(t) }, hostOf(t.url).removePrefix("www."), doc)
            }
        }
    }

    /** Pantalla de lectura: solo texto plano (nunca HTML) con A− / A+, compartir y ayuda para verlo en la TV. */
    private fun showReader(title: String, site: String, doc: ReaderDoc) {
        val dark = androidx.core.graphics.ColorUtils.calculateLuminance(txt) > 0.5
        val bg = if (dark) Color.BLACK else Color.WHITE
        val fg = if (dark) 0xFFF2F2F2.toInt() else 0xFF111111.toInt()
        val dlg = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(bg)
        var size = NavStore.readerSize(this)
        val bodies = ArrayList<Pair<TextView, Boolean>>()
        fun applySize() { for ((tv, isH) in bodies) tv.textSize = if (isH) size * 1.25f else size.toFloat() }
        fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = Tipo.FILA
            setTypeface(null, Typeface.BOLD)
            setTextColor(accent)
            gravity = Gravity.CENTER
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(8), 0, dp(8), 0)
            setOnClickListener { onClick() }
        }
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(12), dp(4), dp(4), dp(4))
        val head = LinearLayout(this)
        head.orientation = LinearLayout.VERTICAL
        head.addView(TextView(this).apply {
            text = "📖 Modo lectura"
            textSize = Tipo.SECUNDARIO
            setTypeface(null, Typeface.BOLD)
            setTextColor(fg)
        })
        head.addView(TextView(this).apply {
            text = site
            textSize = Tipo.METADATO
            setTextColor(if (dark) 0xFFB0B0B0.toInt() else 0xFF666666.toInt())
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        bar.addView(head, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(chip("A−") { size = (size - 2).coerceAtLeast(NavStore.READER_MIN); NavStore.setReaderSize(this, size); applySize() })
        bar.addView(chip("A+") { size = (size + 2).coerceAtMost(NavStore.READER_MAX); NavStore.setReaderSize(this, size); applySize() })
        bar.addView(chip("📺") {
            AlertDialog.Builder(this)
                .setTitle("Verlo en la TV")
                .setMessage((if (ScreenMirror.active) "📺 Ya estás duplicando la pantalla: la TV muestra este lector.\n\n" else
                    "Activa «Duplicar pantalla» (el mosaico de ajustes rápidos de Android o el menú de la pantalla principal de CASTV) y vuelve a este lector: la TV muestra lo mismo que el teléfono.\n\n") +
                    "Usa A+ para que el texto se lea bien desde lejos. Lo que se ve en el lector está en esta pantalla; al cerrarlo, la TV vuelve a mostrar lo que haya.")
                .setPositiveButton("Entendido", null)
                .show()
        })
        bar.addView(chip("↗") {
            val full = title + "\n" + site + "\n\n" + doc.blocks.joinToString("\n\n") { it.second }
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, full.take(200_000)), "Compartir texto"))
            } catch (e: Exception) { toast("No se pudo compartir") }
        })
        bar.addView(iconBtn(R.drawable.ic_web_close, "Cerrar") { dlg.dismiss() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(20), dp(8), dp(20), dp(40))
        fun add(text: String, isHead: Boolean) {
            val tv = TextView(this)
            tv.text = text   // texto plano: lo sacado de la página no se interpreta como HTML
            tv.setTextColor(fg)
            tv.setLineSpacing(0f, 1.3f)
            if (isHead) tv.setTypeface(null, Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(if (isHead) 18 else 10)
            body.addView(tv, lp)
            bodies.add(Pair(tv, isHead))
        }
        add(title, true)
        for ((h, tx) in doc.blocks) add(tx, h)
        applySize()
        val sv = ScrollView(this)
        sv.addView(body)
        col.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dlg.setContentView(col)
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // no se apaga mientras se lee o se duplica
    }

    private fun showLater() = showEntries("Leer después", { NavStore.later(this) }, true,
        { NavStore.removeLater(this, it) }, { openLater(it) }) {
        AlertDialog.Builder(this)
            .setTitle("¿Borrar todo lo guardado?")
            .setMessage("Se borran las páginas guardadas de este teléfono. No se puede deshacer.")
            .setPositiveButton("Borrar") { _, _ -> NavStore.clearLater(this); toast("Lo guardado se borró") }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Abre una página guardada en un lector aparte: sin JavaScript y sin red (solo lo que quedó en el archivo). Es una
     *  pantalla propia porque los WebView del Navegador no pueden leer archivos del teléfono (`allowFileAccess = false`). */
    private fun openLater(e: NavStore.Entry) {
        val f = NavStore.laterFile(this, e)
        if (!f.exists()) { NavStore.removeLater(this, e); toast("Esa página ya no está guardada"); return }
        val wv = WebView(this)
        val ws = wv.settings
        ws.javaScriptEnabled = false
        ws.allowFileAccess = true
        ws.allowContentAccess = false
        ws.blockNetworkLoads = true
        ws.setSupportMultipleWindows(false)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true   // no se sale de la página guardada
        }
        val dlg = android.app.Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val bar = LinearLayout(this)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(16), dp(8), dp(4), dp(8))
        bar.setBackgroundColor(Themes.color(this, R.attr.castvSheetBg))
        val col2 = LinearLayout(this)
        col2.orientation = LinearLayout.VERTICAL
        col2.addView(TextView(this).apply {
            text = e.title.ifEmpty { hostOf(e.url) }
            textSize = Tipo.FILA
            setTypeface(null, Typeface.BOLD)
            setTextColor(txt)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        col2.addView(TextView(this).apply {
            text = "📖 Guardada sin conexión · " + java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(e.time))
            textSize = Tipo.METADATO
            setTextColor(muted)
            isSingleLine = true
        })
        bar.addView(col2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(iconBtn(R.drawable.ic_web_close, "Cerrar") { dlg.dismiss() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(wv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dlg.setContentView(col)
        dlg.setOnDismissListener {
            try { wv.stopLoading(); (wv.parent as? ViewGroup)?.removeView(wv); wv.destroy() } catch (_: Exception) { }
        }
        wv.loadUrl("file://" + f.path)
        dlg.show()
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun showHistory() = showEntries("Historial", { NavStore.history(this) }, true,
        { NavStore.removeHistory(this, it.url, it.time) }) {
        AlertDialog.Builder(this)
            .setTitle("¿Borrar todo el historial?")
            .setMessage("No se puede deshacer. Los favoritos no se tocan.")
            .setPositiveButton("Borrar") { _, _ -> NavStore.clearHistory(this); toast("Historial borrado") }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Lista con buscador: tocar abre en esta pestaña, mantener pulsado da más opciones, ✕ quita la entrada. */
    private fun showEntries(
        title: String,
        load: () -> List<NavStore.Entry>,
        showTime: Boolean,
        onRemove: (NavStore.Entry) -> Unit,
        onOpen: ((NavStore.Entry) -> Unit)? = null,   // [LEER-28] otra forma de abrir al tocar (por defecto, cargar en la pestaña)
        clearAll: (() -> Unit)? = null
    ) {
        hideKeyboard()
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.setPadding(dp(16), dp(8), dp(16), dp(4))
        val search = EditText(this)
        search.isSingleLine = true
        search.textSize = Tipo.FILA
        search.setTextColor(txt)
        search.setHintTextColor(muted)
        search.hint = "Buscar"
        search.setPadding(dp(14), dp(10), dp(14), dp(10))
        search.background = DevUi.card(this)
        outer.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(10), 0, 0)
        val sv = ScrollView(this)
        sv.addView(box)
        outer.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.5).toInt()))
        val fmt = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault())
        var dlg: AlertDialog? = null

        fun fill() {
            box.removeAllViews()
            val q = search.text.toString().trim().lowercase()
            val all = load()
            val list = if (q.isEmpty()) all else all.filter { it.title.lowercase().contains(q) || it.url.lowercase().contains(q) }
            if (list.isEmpty()) {
                val empty = TextView(this)
                empty.text = if (all.isEmpty()) "Todavía no hay nada aquí." else "Sin resultados."
                empty.textSize = Tipo.SECUNDARIO
                empty.setTextColor(muted)
                empty.setPadding(dp(4), dp(8), dp(4), dp(8))
                box.addView(empty)
                return
            }
            for (e in list.take(200)) {
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(8), dp(4), dp(8))
                row.background = DevUi.card(this)
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                val name = TextView(this)
                name.text = e.title.ifEmpty { hostOf(e.url) }
                name.textSize = Tipo.FILA
                name.setTypeface(null, Typeface.BOLD)
                name.setTextColor(txt)
                name.isSingleLine = true
                name.ellipsize = TextUtils.TruncateAt.END
                col.addView(name)
                val u = TextView(this)
                u.text = e.url.removePrefix("https://").removePrefix("http://") + if (showTime && e.time > 0L) " · " + fmt.format(java.util.Date(e.time)) else ""
                u.textSize = Tipo.METADATO
                u.setTextColor(muted)
                u.isSingleLine = true
                u.ellipsize = TextUtils.TruncateAt.END
                col.addView(u)
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val x = iconBtn(R.drawable.ic_web_close, "Quitar") { onRemove(e); fill() }
                row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
                row.setOnClickListener {
                    dlg?.dismiss()
                    if (onOpen != null) { onOpen(e); return@setOnClickListener }   // [LEER-28]
                    val cw = tabs.getOrNull(cur)
                    if (cw != null) { cw.errSkips = 0; cw.web.loadUrl(e.url) } else newTab(e.url, false)
                }
                row.setOnLongClickListener { dlg?.dismiss(); linkMenu(e.url); true }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                box.addView(row, lp)
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { fill() }
        })
        fill()
        val b = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(outer)
            .setNegativeButton("Cerrar", null)
        if (clearAll != null) b.setNeutralButton("Borrar todo") { _, _ -> clearAll() }
        dlg = b.show()
    }

    // ------------------------------------------------------------------ [WEB-ANCLAS-1] Mis sitios

    private var sitiosDlg: AlertDialog? = null
    private val tileColors = intArrayOf(
        0xFF2563EB.toInt(), 0xFF7C3AED.toInt(), 0xFFDB2777.toInt(), 0xFFEA580C.toInt(),
        0xFF059669.toInt(), 0xFF0891B2.toInt(), 0xFF65A30D.toInt(), 0xFF475569.toInt())

    private fun siteTitle(e: NavStore.Entry): String = e.title.ifEmpty { hostOf(e.url).removePrefix("www.") }.ifEmpty { e.url }

    private fun siteLetter(e: NavStore.Entry): String {
        val c = siteTitle(e).firstOrNull { it.isLetterOrDigit() } ?: return "•"
        return c.toString().uppercase()
    }

    private fun siteColor(e: NavStore.Entry): Int {
        val h = hostOf(e.url).removePrefix("www.").hashCode()
        return tileColors[((h % tileColors.size) + tileColors.size) % tileColors.size]
    }

    /** Hoja «Mis sitios»: los favoritos como mosaicos (logo o letra inicial, nombre y dominio) y «+ Añadir sitio».
     *  [WEB-ANCLAS-3] El logo lo entrega el propio WebView al visitar el sitio; no se pide a ningún servicio. */
    private fun showSitios() {
        hideKeyboard()
        sitiosDlg?.dismiss()
        val cols = 3
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(10), dp(8), dp(10), dp(4))
        val sv = ScrollView(this)
        sv.addView(box)

        // [WEB-ANCLAS-3] un sitio recién añadido desde una pestaña abierta ya sale con su logo
        for (t in tabs) { val ic = t.icon; if (!t.priv && ic != null) NavStore.saveIcon(this, t.iconUrl, ic) }

        fun fill() {
            box.removeAllViews()
            val favs = NavStore.favs(this)
            val items = ArrayList<NavStore.Entry?>()   // null = el mosaico «+ Añadir sitio»
            items.add(null)
            items.addAll(favs)
            for (chunk in items.chunked(cols)) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                for (k in 0 until cols) {
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    lp.setMargins(dp(4), dp(4), dp(4), dp(4))
                    if (k >= chunk.size) { row.addView(View(this), lp); continue }
                    val e = chunk[k]
                    val cell = LinearLayout(this)
                    cell.orientation = LinearLayout.VERTICAL
                    cell.gravity = Gravity.CENTER_HORIZONTAL
                    cell.setPadding(dp(6), dp(12), dp(6), dp(10))
                    cell.background = DevUi.card(this)
                    val badge = TextView(this)
                    badge.gravity = Gravity.CENTER
                    badge.textSize = Tipo.PANTALLA
                    badge.setTypeface(null, Typeface.BOLD)
                    val circle = GradientDrawable()
                    circle.shape = GradientDrawable.OVAL
                    if (e == null) {
                        badge.text = "+"
                        badge.setTextColor(accent)
                        circle.setColor(Color.TRANSPARENT)
                        circle.setStroke(dp(2), accent)
                    } else {
                        badge.text = siteLetter(e)
                        badge.setTextColor(Color.WHITE)
                        circle.setColor(siteColor(e))
                    }
                    badge.background = circle
                    val logo = if (e == null) null else NavStore.icon(this, e.url)   // [WEB-ANCLAS-3]
                    if (logo == null) cell.addView(badge, LinearLayout.LayoutParams(dp(44), dp(44)))
                    else {
                        circle.setColor(Color.WHITE)   // fondo claro para que se vean los logos oscuros
                        val img = ImageView(this)
                        img.setImageBitmap(logo)
                        img.setPadding(dp(9), dp(9), dp(9), dp(9))
                        img.background = circle
                        cell.addView(img, LinearLayout.LayoutParams(dp(44), dp(44)))
                    }
                    val name = TextView(this)
                    name.text = if (e == null) "Añadir sitio" else siteTitle(e)
                    name.textSize = Tipo.SECUNDARIO
                    name.setTypeface(null, Typeface.BOLD)
                    name.setTextColor(txt)
                    name.gravity = Gravity.CENTER
                    name.isSingleLine = true
                    name.ellipsize = TextUtils.TruncateAt.END
                    val nlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    nlp.topMargin = dp(8)
                    cell.addView(name, nlp)
                    val sub = TextView(this)
                    sub.text = if (e == null) "Pega un enlace" else hostOf(e.url).removePrefix("www.")
                    sub.textSize = Tipo.METADATO
                    sub.setTextColor(muted)
                    sub.gravity = Gravity.CENTER
                    sub.isSingleLine = true
                    sub.ellipsize = TextUtils.TruncateAt.END
                    cell.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    if (e == null) {
                        cell.contentDescription = "Añadir sitio"
                        cell.setOnClickListener { anclarSitio { fill() } }
                    } else {
                        cell.contentDescription = siteTitle(e)
                        cell.setOnClickListener {
                            sitiosDlg?.dismiss()
                            val cw = tabs.getOrNull(cur)
                            if (cw != null) { cw.errSkips = 0; cw.web.loadUrl(e.url) } else newTab(e.url, false)
                        }
                        cell.setOnLongClickListener { sitioMenu(e) { fill() }; true }
                    }
                    row.addView(cell, lp)
                }
                box.addView(row)
            }
            if (favs.isEmpty()) {
                val hint = TextView(this)
                hint.text = "Todavía no hay sitios. Toca «Añadir sitio» y pega un enlace."
                hint.textSize = Tipo.SECUNDARIO
                hint.setTextColor(muted)
                hint.setPadding(dp(8), dp(10), dp(8), dp(6))
                box.addView(hint)
            }
            val auto = TextView(this)   // [WEB-ANCLAS-4]
            val on = NavStore.sitesOnNewTab(this)
            auto.text = "Mostrar al abrir pestaña nueva: " + (if (on) "Sí" else "No")
            auto.textSize = Tipo.SECUNDARIO
            auto.setTextColor(accent)
            auto.gravity = Gravity.CENTER_VERTICAL
            auto.minimumHeight = dp(48)
            auto.setPadding(dp(8), 0, dp(8), 0)
            auto.setOnClickListener { NavStore.setSitesOnNewTab(this, !on); fill() }
            box.addView(auto)
        }

        fill()
        sitiosDlg = AlertDialog.Builder(this)
            .setTitle("Mis sitios")
            .setView(sv)
            .setNegativeButton("Cerrar", null)
            .setNeutralButton("Inicio") { _, _ -> tabs.getOrNull(cur)?.web?.loadUrl(NavUrl.home(this)) }
            .show()
    }

    /** Cuadro «Añadir sitio»: enlace (se rellena solo si el portapapeles trae uno válido) y nombre opcional. Es un favorito. */
    private fun anclarSitio(done: () -> Unit) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(8), dp(20), 0)
        val link = EditText(this)
        link.isSingleLine = true
        link.textSize = Tipo.FILA
        link.setTextColor(txt)
        link.setHintTextColor(muted)
        link.hint = "Enlace (por ejemplo ejemplo.com)"
        link.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        link.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        col.addView(link, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val name = EditText(this)
        name.isSingleLine = true
        name.textSize = Tipo.FILA
        name.setTextColor(txt)
        name.setHintTextColor(muted)
        name.hint = "Nombre (opcional; vacío = título de la página)"
        name.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        name.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        col.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip
            if (clip != null && clip.itemCount > 0) {
                val s = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty().trim()
                if (s.length <= 2000 && NavUrl.site(s) != null) { link.setText(s); link.selectAll() }
            }
        } catch (ex: Exception) { }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Añadir sitio")
            .setView(col)
            .setPositiveButton("Anclar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnShowListener {
            dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val url = NavUrl.site(link.text.toString())
                if (url == null) { toast("Escribe una dirección web válida (http o https, sin usuario ni clave)"); return@setOnClickListener }
                if (NavStore.isFav(this, url)) { toast("Ese sitio ya está en Mis sitios"); return@setOnClickListener }
                if (NavStore.addFav(this, name.text.toString(), url)) {
                    toast("Sitio anclado")
                    dlg.dismiss()
                    done()
                } else toast("No se pudo anclar (máximo " + NavStore.MAX_FAVS + ")")
            }
        }
        dlg.show()
    }

    /** Mantener pulsado un mosaico. */
    private fun sitioMenu(e: NavStore.Entry, done: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(siteTitle(e))
            .setItems(arrayOf("Abrir en pestaña nueva", "Abrir en pestaña privada", "Renombrar", "Quitar de Mis sitios", "Añadir al inicio del teléfono")) { _, w ->
                when (w) {
                    0 -> { sitiosDlg?.dismiss(); newTab(e.url, false) }
                    1 -> { sitiosDlg?.dismiss(); newTab(e.url, true) }
                    2 -> renombrarSitio(e, done)
                    3 -> { NavStore.removeFav(this, e.url); toast("Quitado de Mis sitios"); done() }
                    else -> accesoSitio(e)
                }
            }
            .show()
    }

    private fun renombrarSitio(e: NavStore.Entry, done: () -> Unit) {
        val col = LinearLayout(this)
        col.setPadding(dp(20), dp(8), dp(20), 0)
        val box = EditText(this)
        box.isSingleLine = true
        box.textSize = Tipo.FILA
        box.setTextColor(txt)
        box.setHintTextColor(muted)
        box.hint = "Vacío = título de la página"   // [WEB-ANCLAS-2]
        box.setText(e.title)
        box.setSelection(box.text.length)
        box.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        col.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this)
            .setTitle("Renombrar")
            .setView(col)
            .setPositiveButton("Guardar") { _, _ -> NavStore.renameFav(this, e.url, box.text.toString()); done() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Acceso directo del sitio en la pantalla de inicio del teléfono: abre el navegador en ese enlace. Icono con el logo guardado o, si no hay uno nítido, con la letra. */
    private fun accesoSitio(e: NavStore.Entry) {
        try {
            if (!androidx.core.content.pm.ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
                toast("Tu pantalla de inicio no permite crear accesos directos")
                return
            }
            val go = Intent(this, BrowserActivity::class.java)
            go.action = Intent.ACTION_VIEW
            go.putExtra("url", e.url)
            val info = androidx.core.content.pm.ShortcutInfoCompat.Builder(this, "web-" + Integer.toHexString(e.url.hashCode()))
                .setShortLabel(siteTitle(e).take(25))
                .setIcon(androidx.core.graphics.drawable.IconCompat.createWithBitmap(letterIcon(e)))
                .setIntent(go)
                .build()
            androidx.core.content.pm.ShortcutManagerCompat.requestPinShortcut(this, info, null)
            toast("Confirma el acceso directo en la pantalla que aparece")
        } catch (ex: Exception) { DebugLog.err("NAV acceso-sitio", ex); toast("No se pudo crear el acceso directo") }
    }

    private fun letterIcon(e: NavStore.Entry): Bitmap {
        val size = 192
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val logo = NavStore.icon(this, e.url)   // [WEB-ANCLAS-3]
        if (logo != null && logo.width >= 48) {
            p.color = Color.WHITE
            c.drawCircle(size / 2f, size / 2f, size / 2f, p)
            p.isFilterBitmap = true
            c.drawBitmap(logo, null, android.graphics.RectF(40f, 40f, size - 40f, size - 40f), p)
            return bmp
        }
        p.color = siteColor(e)
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        p.color = Color.WHITE
        p.textSize = size * 0.5f
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = android.graphics.Paint.Align.CENTER
        c.drawText(siteLetter(e), size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p)
        return bmp
    }

    // ------------------------------------------------------------------ [NAV-3] Descargas

    private var askDlg: AlertDialog? = null

    private fun imageMenu(t: Tab, img: String) {
        AlertDialog.Builder(this)
            .setTitle(hostOf(img).ifEmpty { "Imagen" })
            .setItems(arrayOf("Descargar imagen", "Abrir imagen en pestaña nueva", "Copiar dirección de la imagen")) { _, w ->
                when (w) {
                    0 -> askDownload(t, img, null, null, null, -1L)
                    1 -> newTab(img, t.priv)
                    else -> copiar(img)
                }
            }
            .show()
    }

    /** Antes de bajar nada se pregunta: una página no puede guardarte archivos sin que lo veas. */
    private fun askDownload(t: Tab, url: String, agent: String?, disp: String?, mime: String?, len: Long) {
        if (!NavStore.isWeb(url)) { toast("Este archivo lo crea la propia página y no se puede bajar aquí"); return }
        if (askDlg?.isShowing == true) return   // una página que insiste no apila avisos
        val name = NavDownloads.limpiarNombre(URLUtil.guessFileName(url, disp, mime))
        val sb = StringBuilder(name)
        sb.append("\n\n").append(hostOf(url))
        if (len > 0) sb.append(" · ").append(NavDownloads.tamano(len))
        sb.append("\n\nSe guarda en Descargas/CASTV.")
        if (name.lowercase().endsWith(".apk")) sb.append("\n\nUn APK puede instalar programas en tu teléfono. Bájalo solo si confías en el sitio.")
        askDlg = AlertDialog.Builder(this)
            .setTitle("¿Descargar este archivo?")
            .setMessage(sb.toString())
            .setPositiveButton("Descargar") { _, _ ->
                val err = NavDownloads.encolar(this, url, t.url, agent ?: "", name, mime ?: "", len)
                toast(err ?: "Descargando… mira el avance en ⋮ › Descargas")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private val uiHandler = Handler(Looper.getMainLooper())

    private fun textBtn(label: String, onClick: () -> Unit): TextView {
        val v = TextView(this)
        v.text = label
        v.textSize = Tipo.SECUNDARIO
        v.setTypeface(null, Typeface.BOLD)
        v.setTextColor(accent)
        v.setPadding(dp(12), dp(10), dp(12), dp(10))
        applyRipple(v)
        v.setOnClickListener { onClick() }
        return v
    }

    private fun openDownloaded(d: NavDownloads.Item, share: Boolean) {
        val u = d.uri ?: return
        val ext = d.name.substringAfterLast('.', "").lowercase()
        val mime = (if (ext.isNotEmpty()) android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null) ?: "*/*"
        try {
            if (share) {
                val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, "Compartir"))
            } else {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        } catch (e: Exception) { toast("No hay una app para abrir este archivo") }
    }

    private fun downloadInfo(d: NavDownloads.Item): String = when (d.state) {
        NavDownloads.ST_BAJANDO -> NavDownloads.avance(d) + if (d.speed > 0) " · " + NavDownloads.tamano(d.speed) + "/s" else ""
        NavDownloads.ST_PAUSADA -> "En pausa · " + NavDownloads.avance(d)
        NavDownloads.ST_ERROR -> d.msg + " · " + NavDownloads.tamano(d.done)
        else -> "Listo · " + d.msg
    }

    /** Lista de descargas que se actualiza sola mientras está abierta. */
    private fun showDownloads() {
        hideKeyboard()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(4))
        val sv = ScrollView(this)
        sv.addView(box)
        val infos = HashMap<Int, TextView>()
        val bars = HashMap<Int, ProgressBar>()
        var lastSig = ""

        fun sig(): String = NavDownloads.all().joinToString(",") { it.id.toString() + ":" + it.state }

        fun refresh() {
            for (d in NavDownloads.all()) {
                infos[d.id]?.text = downloadInfo(d)
                val b = bars[d.id] ?: continue
                if (d.total > 0) { b.isIndeterminate = false; b.progress = (d.done * 1000 / d.total).toInt().coerceIn(0, 1000) }
                else b.isIndeterminate = d.state == NavDownloads.ST_BAJANDO
            }
        }

        fun build() {
            box.removeAllViews()
            infos.clear()
            bars.clear()
            lastSig = sig()
            val list = NavDownloads.all().reversed()
            if (list.isEmpty()) {
                val empty = TextView(this)
                empty.text = "No hay descargas en esta sesión."
                empty.textSize = Tipo.SECUNDARIO
                empty.setTextColor(muted)
                empty.setPadding(dp(4), dp(8), dp(4), dp(8))
                box.addView(empty)
                return
            }
            for (d in list) {
                val card = LinearLayout(this)
                card.orientation = LinearLayout.VERTICAL
                card.setPadding(dp(14), dp(10), dp(8), dp(4))
                card.background = DevUi.card(this)
                val name = TextView(this)
                name.text = d.name
                name.textSize = Tipo.FILA
                name.setTypeface(null, Typeface.BOLD)
                name.setTextColor(txt)
                name.isSingleLine = true
                name.ellipsize = TextUtils.TruncateAt.MIDDLE
                card.addView(name)
                val info = TextView(this)
                info.textSize = Tipo.METADATO
                info.setTextColor(muted)
                card.addView(info)
                infos[d.id] = info
                if (d.state == NavDownloads.ST_BAJANDO || d.state == NavDownloads.ST_PAUSADA) {
                    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
                    bar.max = 1000
                    bar.progressTintList = android.content.res.ColorStateList.valueOf(accent)
                    val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4))
                    blp.topMargin = dp(6)
                    card.addView(bar, blp)
                    bars[d.id] = bar
                }
                val acts = LinearLayout(this)
                acts.gravity = Gravity.END
                when (d.state) {
                    NavDownloads.ST_BAJANDO -> {
                        acts.addView(textBtn("Pausar") { NavDownloads.pausar(this, d.id) })
                        acts.addView(textBtn("Cancelar") { NavDownloads.cancelar(this, d.id) })
                    }
                    NavDownloads.ST_PAUSADA -> {
                        acts.addView(textBtn("Reanudar") { NavDownloads.reanudar(this, d.id) })
                        acts.addView(textBtn("Cancelar") { NavDownloads.cancelar(this, d.id) })
                    }
                    NavDownloads.ST_ERROR -> {
                        acts.addView(textBtn("Reintentar") { NavDownloads.reanudar(this, d.id) })
                        acts.addView(textBtn("Quitar") { NavDownloads.quitar(this, d.id) })
                    }
                    else -> {
                        if (d.uri != null) {
                            acts.addView(textBtn("Abrir") { openDownloaded(d, false) })
                            acts.addView(textBtn("Compartir") { openDownloaded(d, true) })
                        }
                        acts.addView(textBtn("Quitar") { NavDownloads.quitar(this, d.id) })
                    }
                }
                card.addView(acts)
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                box.addView(card, lp)
            }
            refresh()
        }

        val tick = object : Runnable {
            override fun run() {
                if (sig() != lastSig) build() else refresh()
                uiHandler.postDelayed(this, 700)
            }
        }
        build()
        val dlg = AlertDialog.Builder(this)
            .setTitle("Descargas")
            .setView(sv)
            .setNegativeButton("Cerrar", null)
            .create()
        dlg.setOnDismissListener { uiHandler.removeCallbacks(tick) }
        dlg.show()
        uiHandler.postDelayed(tick, 700)
    }

    // ------------------------------------------------------------------ [NAV-6] Enviar al TV

    private val PIECE_NAME = Regex("(^|[-_])(init|segment|chunk|fragment|seg)[-_0-9.]")
    private val AD_WORDS = listOf("/notifications/", "/banner", "/ads/", "/adserver", "doubleclick", "googlesyndication", "popunder", "gambling", "casino", "/preroll", "/promo/")

    private fun isHls(url: String): Boolean = url.substringBefore('?').lowercase().endsWith(".m3u8") || DashDiag.isDash(url)   // [DASH-2b]

    private fun mediaLike(url: String): Boolean {
        val p = url.substringBefore('?').substringBefore('#').lowercase()
        return p.endsWith(".mp4") || p.endsWith(".m4v") || p.endsWith(".m3u8") || p.endsWith(".mpd") ||   // [DASH-2a]
            p.endsWith(".mkv") || p.endsWith(".webm")   // [MKV-1]
    }

    /** [NAV-TV-3] Una pieza suelta de un video por partes (init-v1.mp4, .m4s, .ts, .aac): no es el video; mandarla a la TV no reproduce nada. */
    private fun isPiece(url: String): Boolean {
        val name = url.substringBefore('?').substringBefore('#').lowercase().substringAfterLast('/')
        if (name.endsWith(".m4s") || name.endsWith(".ts") || name.endsWith(".aac") || name.endsWith(".cmfv") || name.endsWith(".cmfa")) return true
        return (name.endsWith(".mp4") || name.endsWith(".m4v")) && PIECE_NAME.containsMatchIn(name)
    }

    /** [NAV-TV-3] Videos de publicidad que las páginas cargan aparte (avisos, banners, casinos): no se ofrecen para la TV. */
    private fun adLike(url: String): Boolean {
        val u = url.lowercase()
        return AD_WORDS.any { u.contains(it) }
    }

    /** [NAV-TV-3] Orden de preferencia: lista HLS maestra, otra lista HLS, mp4 o m4v, y al final los que solo parecen video. */
    private fun rank(url: String): Int {
        val p = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            p.endsWith(".m3u8") && p.substringAfterLast('/').contains("master") -> 0
            p.endsWith(".m3u8") -> 1
            p.endsWith(".mp4") || p.endsWith(".m4v") || p.endsWith(".mkv") || p.endsWith(".webm") -> 2
            else -> 3
        }
    }

    private fun folderOf(url: String): String = url.substringBefore('?').substringBefore('#').substringBeforeLast('/')

    private fun header(h: Map<String, String>?, name: String): String? =
        h?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** [NAV-TV-2] Un pedido con Range de algo que no es página, imagen, letra, script ni trozo de lista: casi seguro lo pidió un reproductor
     *  (así piden el video los sitios cuyo enlace no termina en .mp4 ni .m3u8). */
    private fun probableVideo(url: String, h: Map<String, String>?): Boolean {
        val r = header(h, "Range") ?: return false
        if (!r.lowercase().startsWith("bytes=")) return false
        val p = url.substringBefore('?').substringBefore('#').lowercase()
        val ext = p.substringAfterLast('/', "").substringAfterLast('.', "")
        return ext !in setOf("js", "css", "png", "jpg", "jpeg", "gif", "webp", "avif", "svg", "ico", "woff", "woff2", "ttf", "otf", "json",
            "html", "htm", "vtt", "srt", "ass", "xml", "pdf", "zip", "apk", "ts", "m4s", "aac", "m4a", "mp3", "key", "wasm", "map")
    }

    /** Anota un video que la página pidió (corre en un hilo del WebView): los .mp4, .m4v y .m3u8, y [NAV-TV-2] los pedidos con Range que parecen video.
     *  También recuerda con qué Referer y Origin se pidió, para repetirlo al mandarlo a la TV. */
    private fun noteMedia(t: Tab, url: String, hdr: Map<String, String>?) {
        if (!NavStore.isWeb(url)) return
        if (!mediaLike(url) && !probableVideo(url, hdr)) return
        if (isPiece(url) || adLike(url)) return   // [NAV-TV-3] ni piezas sueltas ni publicidad
        NavHeaders.noteSeen(url, header(hdr, "Referer"), header(hdr, "Origin"))
        synchronized(t.media) {
            if (t.media.contains(url)) return
            t.media.add(url)
            while (t.media.size > 16) t.media.removeAt(0)
        }
        runOnUiThread { if (!isFinishing && !isDestroyed && tabs.getOrNull(cur) === t) updateTvPill() }   // [NAV-TV-4]
    }

    /** [TV-SUBS-1] Pista de subtítulos que el reproductor de la página tiene puesta (idioma y dirección). Solo se anota; no se baja hasta enviar. */
    private fun noteSub(t: Tab, lang: String, url: String) {
        synchronized(t.subs) {
            if (t.subs.any { it.second == url }) return
            t.subs.add(Pair(lang, url))
            while (t.subs.size > 8) t.subs.removeAt(0)
        }
        DebugLog.add("EXTRACTOR: subtítulos de " + hostOf(url))
    }

    /** [TV-SUBS-1] Corre en un hilo, antes de mandar [sendUrl]: baja la pista que la página muestra (español, si hay) y la deja lista para la TV. */
    private fun offerWebSubs(t: Tab?, sendUrl: String) {
        if (t == null) return
        val list = synchronized(t.subs) { ArrayList(t.subs) }
        if (list.isEmpty()) return
        val url = TvSubs.pickTrack(list) ?: return
        val raw = TvSubs.download(url)
        if (raw == null) { DebugLog.add("TV SUBS: no se pudo bajar el subtítulo de " + hostOf(url)); return }
        val cues = TvSubs.parse(raw)
        if (cues.isEmpty()) { DebugLog.add("TV SUBS: el subtítulo de la página no se pudo leer"); return }
        TvSubs.offer(TvSubs.pathOf(sendUrl), cues)
    }

    /** [EXTRACTOR-1] Video que el reproductor tiene puesto. Si la red ya lo anotó, se deja como está (sus cabeceras son mejores). */
    private fun noteExtracted(t: Tab, url: String, origin: String) {
        if (!NavStore.isWeb(url) || isPiece(url) || adLike(url)) return
        synchronized(t.media) {
            if (t.media.contains(url)) return
            t.media.add(url)
            while (t.media.size > 16) t.media.removeAt(0)
        }
        if (NavStore.isWeb(origin)) NavHeaders.noteSeen(url, "$origin/", origin)
        DebugLog.add("EXTRACTOR: video de " + hostOf(url))
        runOnUiThread { if (!isFinishing && !isDestroyed && tabs.getOrNull(cur) === t) updateTvPill() }
    }

    /** [SECCIONES-4] El menú «Enviar al TV» mira también los `<video>` de la página; el botón flotante solo veía los pedidos de red.
     *  Mientras la pantalla se ve, se miran igual cada poco para que el botón salga sin abrir el menú. */
    private val pillScan = object : Runnable {
        override fun run() {
            val t = tabs.getOrNull(cur)
            if (t != null && fullView == null && ::tvPill.isInitialized && tvPill.visibility != View.VISIBLE) {
                scanVideos(t) { found -> if (t in tabs) for (u in found) noteExtracted(t, u, "") }
            }
            uiHandler.postDelayed(this, 2500)
        }
    }

    /** Lee de la página los `<video>`, `<audio>` y `<source>` con dirección (los `blob:` no sirven y se descartan después). */
    private fun scanVideos(t: Tab, done: (List<String>) -> Unit) {
        val js = "(function(){var o=[];document.querySelectorAll('video,audio,source').forEach(function(e){var u=e.currentSrc||e.src;if(u)o.push(u);});return JSON.stringify(o);})()"
        try {
            t.web.evaluateJavascript(js) { raw ->
                val out = ArrayList<String>()
                try {
                    val v = org.json.JSONTokener(raw ?: "").nextValue()
                    if (v is String) {
                        val a = org.json.JSONArray(v)
                        for (i in 0 until a.length()) out.add(a.optString(i))
                    }
                } catch (e: Exception) { }
                done(out)
            }
        } catch (e: Exception) { done(emptyList()) }
    }

    private fun enviarAlTv() {
        val t = tabs.getOrNull(cur) ?: return
        scanVideos(t) { found ->
            val all = LinkedHashSet<String>()
            for (u in found) if (NavStore.isWeb(u)) all.add(u)
            // [NAV-TV-2] primero los enlaces seguros (.mp4, .m4v, .m3u8) y después los que solo parecen video, los más nuevos arriba
            synchronized(t.media) {
                for (u in t.media.reversed()) if (mediaLike(u)) all.add(u)
                for (u in t.media.reversed()) all.add(u)
            }
            if (NavStore.isWeb(t.url) && mediaLike(t.url)) all.add(t.url)
            // [NAV-TV-3] sin piezas ni publicidad; si hay lista maestra, sus listas hermanas sobran; maestra primero
            val cleaned = all.filter { !isPiece(it) && !adLike(it) }
            val masters = cleaned.filter { rank(it) == 0 }.map { folderOf(it) }
            val list = cleaned.filter { rank(it) != 1 || folderOf(it) !in masters }.sortedBy { rank(it) }.take(10)
            when {
                list.isEmpty() -> AlertDialog.Builder(this)
                    .setTitle("No encontré un video para enviar")
                    .setMessage("La página no está cargando ningún video que se pueda mandar. Si el video aún no empezó, ponlo a reproducir y vuelve a intentarlo. Si la página tiene varios servidores, prueba otro (Mega, YouTube, Netflix y similares cifran el video en el navegador y no se pueden enviar).")
                    .setPositiveButton("Entendido", null)
                    .show()
                list.size == 1 -> sendToTv(list[0], nameOf(t), t.priv)
                else -> {
                    val labels = Array(list.size) { i ->
                        val u = list[i]
                        hostOf(u).ifEmpty { "video" } + " · " + u.substringBefore('?').substringAfterLast('/').take(40) + (if (DashDiag.isDash(u)) " (DASH)" else if (isHls(u)) (if (rank(u) == 0) " (lista HLS maestra)" else " (lista HLS)") else if (!mediaLike(u)) " (video probable)" else "")
                    }
                    AlertDialog.Builder(this)
                        .setTitle("¿Cuál video?")
                        .setItems(labels) { _, w -> sendToTv(list[w], nameOf(t), t.priv) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
        }
    }

    // ------------------------------------------------------------------ [DESCARGA-30] Descargar el video de la página

    /**
     * ⋮ › «Descargar video»: busca los videos de la página como «Enviar al TV» (mismo escáner y misma limpieza), deja fuera las listas
     * por partes (HLS/DASH: no son un archivo), revisa con el semáforo si la TV lo aceptará y lo baja con [NavDownloads] (avance, pausa y
     * reanudación en ⋮ › Descargas, Descargas/CASTV). No sale en pestañas privadas. Nada de la dirección ni del nombre va al /log (R9).
     */
    private fun descargarVideo(t: Tab) {
        if (t.priv) { toast("En pestañas privadas no se descargan videos"); return }
        if (t.pending != null) { toast("Abre una página para buscar su video"); return }
        toast("Buscando el video…")
        scanVideos(t) { found ->
            if (isFinishing || isDestroyed) return@scanVideos
            val all = LinkedHashSet<String>()
            for (u in found) if (NavStore.isWeb(u)) all.add(u)
            synchronized(t.media) {
                for (u in t.media.reversed()) if (mediaLike(u)) all.add(u)
                for (u in t.media.reversed()) all.add(u)
            }
            if (NavStore.isWeb(t.url) && mediaLike(t.url)) all.add(t.url)
            val cleaned = all.filter { !isPiece(it) && !adLike(it) }
            val files = cleaned.filter { !isHls(it) }.sortedBy { rank(it) }.take(10)
            when {
                files.isEmpty() && cleaned.isNotEmpty() -> {
                    DebugLog.add("DESCARGA-30: solo hay listas por partes")
                    AlertDialog.Builder(this)
                        .setTitle("Este video va por partes")
                        .setMessage("La página lo reparte en pedacitos (HLS o DASH), no es un archivo que se pueda bajar con un toque. Sí se puede mandar a la TV.")
                        .setNegativeButton("Cerrar", null)
                        .setPositiveButton("Enviar al TV") { _, _ -> enviarAlTv() }
                        .show()
                }
                files.isEmpty() -> {
                    DebugLog.add("DESCARGA-30: no se encontró video")
                    AlertDialog.Builder(this)
                        .setTitle("No encontré un video para descargar")
                        .setMessage("La página no está cargando ningún video. Si aún no empezó, ponlo a reproducir y vuelve a intentarlo.")
                        .setPositiveButton("Entendido", null)
                        .show()
                }
                files.size == 1 -> prepararDescarga(t, files[0])
                else -> {
                    val labels = Array(files.size) { i ->
                        val u = files[i]
                        hostOf(u).ifEmpty { "video" } + " · " + u.substringBefore('?').substringAfterLast('/').take(40)
                    }
                    AlertDialog.Builder(this)
                        .setTitle("¿Cuál video descargar?")
                        .setItems(labels) { _, w -> prepararDescarga(t, files[w]) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
        }
    }

    /** Revisa el video con el semáforo (en un hilo) y pregunta antes de bajarlo, con el aviso de compatibilidad a la vista. */
    private fun prepararDescarga(t: Tab, url: String) {
        // lo del WebView se lee aquí, en el hilo principal
        val pageUrl = t.url
        val ua = try { t.web.settings.userAgentString } catch (e: Exception) { null }
        val referer = NavHeaders.refererFor(url) ?: pageUrl
        val origin = NavHeaders.originFor(url) ?: ""
        val name = NavDownloads.limpiarNombre(URLUtil.guessFileName(url, null, "video/mp4"))
        toast("Revisando el video…")
        Thread {
            val aviso = try { SemaforoAviso.revisarPara(this, url, pageUrl, ua) } catch (e: Exception) { DebugLog.err("DESCARGA-30", e); null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val sb = StringBuilder(name).append("\n\n").append(hostOf(url))
                sb.append("\n\nSe guarda en Descargas/CASTV.\n\n")
                if (aviso != null) sb.append("🟡 Puede que tu TV no lo reproduzca:\n").append(aviso.texto)
                else sb.append("Sin avisos de compatibilidad para tu TV.")
                AlertDialog.Builder(this)
                    .setTitle("¿Descargar este video?")
                    .setMessage(sb.toString())
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Descargar") { _, _ ->
                        val err = NavDownloads.encolar(this, url, referer ?: "", ua ?: "", name, "video/mp4", 0L, origin)
                        DebugLog.add("DESCARGA-30: " + (err ?: "empezó") + (if (aviso != null) " (con aviso)" else ""))
                        toast(err ?: "Descargando… mira el avance en ⋮ › Descargas")
                    }
                    .show()
            }
        }.start()
    }

    /** Pregunta la TV (TvElegir) y manda el video por /relay (mp4) o /live (HLS), igual que los enlaces de la pantalla principal. */
    private fun sendToTv(url: String, title: String, priv: Boolean) {
        // [NAV-TV-2] lo del navegador que el relay repetirá al bajar el video (se lee aquí: el WebView solo se toca en el hilo principal)
        val tab = tabs.getOrNull(cur)
        val pageUrl = tab?.url
        val ua = try { tab?.web?.settings?.userAgentString } catch (e: Exception) { null }
        TvElegir.antesDeEnviar(this) {
            toast("Enviando al TV…")
            Thread {
                try {
                    NavHeaders.register(url, pageUrl, ua)   // [NAV-TV-2] antes de probar la lista y de mandarla
                    val tvIp = TvController.tvIp
                    val phoneIp = CastvNet.localIpAddress(tvIp)
                    if (tvIp == null || phoneIp == null) {
                        runOnUiThread { toast("No se encontró la TV o la red Wi-Fi") }
                        return@Thread
                    }
                    val why = if (isHls(url)) MediaServer.probeLive(url) else null
                    if (why != null) {
                        runOnUiThread { if (!isFinishing && !isDestroyed) askSendAnyway(url, title, priv, why, phoneIp) }
                        return@Thread
                    }
                    // [SEMAFORO-1] MP4: si el índice dice que el TV quizá no pueda, se pregunta antes de enviar
                    val aviso = if (isHls(url)) null else SemaforoAviso.revisar(this, url)
                    if (aviso != null) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) SemaforoAviso.mostrar(this, aviso) {
                                Thread {
                                    try { sendNow(url, title, priv, phoneIp) }
                                    catch (e: Exception) { DebugLog.err("NAV enviar-tv", e); runOnUiThread { toast("No se pudo enviar al TV") } }
                                }.start()
                            }
                        }
                        return@Thread
                    }
                    sendNow(url, title, priv, phoneIp)
                } catch (e: Exception) {
                    DebugLog.err("NAV enviar-tv", e)
                    runOnUiThread { toast("No se pudo enviar al TV") }
                }
            }.start()
        }
    }

    private fun askSendAnyway(url: String, title: String, priv: Boolean, why: String, phoneIp: String) {
        AlertDialog.Builder(this)
            .setTitle("No se pudo preparar")
            .setMessage(why)
            .setPositiveButton("Enviar igual") { _, _ ->
                Thread {
                    try { sendNow(url, title, priv, phoneIp) }
                    catch (e: Exception) { DebugLog.err("NAV enviar-tv", e); runOnUiThread { toast("No se pudo enviar al TV") } }
                }.start()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Corre en un hilo. Al aceptarlo la TV deja el traspaso para la pantalla principal (título, controles y duración). */
    private fun sendNow(url: String, title: String, priv: Boolean, phoneIp: String) {
        val live = isHls(url)
        val sendUrl = if (live) TvSend.liveUrl(phoneIp, url) else TvSend.relayUrl(phoneIp, url, false)
        DebugLog.add("NAV ENVIAR: video de " + hostOf(url) + " al TV" + (if (live) " (HLS en vivo)" else ""))
        if (!live) {   // [TV-SUBS-1] un fallo con los subtítulos nunca impide mandar el video
            try { offerWebSubs(tabs.getOrNull(cur), sendUrl) } catch (e: Exception) { DebugLog.err("TV SUBS", e) }
        }
        val ok = TvController.setUriAndPlay(sendUrl, title, if (live) "video/mp2t" else "video/mp4", false)
        runOnUiThread {
            if (ok) {
                NavHandoff.set(NavHandoff.Item(url, title, sendUrl, live, priv))
                toast("✅ En el TV. Los controles están en la pantalla principal")
            } else toast("❌ El TV no aceptó el video. ¿Está encendida y en el mismo Wi-Fi?")
            // [COMPAT-1] cadena de rescate
            LinkRescue.watch(this, url, title, live, ok, phoneIp, { true },
                retry = { kotlin.concurrent.thread { sendNow(url, title, priv, phoneIp) } }) { played ->   // [ERRORES-2]
                NavHandoff.set(NavHandoff.Item(url, title, played, live, priv))
                toast("✅ En el TV")
            }
        }
        if (ok && !live) watchWebSubs(url, title, sendUrl, phoneIp, priv)   // [TV-SUBS-3]
    }

    /**
     * [TV-SUBS-3] Si el enlace salió con subtítulo, la TV reproduce y en 14 s no lo pidió, ofrece una copia con los subtítulos
     * pegados a la imagen (igual que en los videos del teléfono). Si el video ni reproduce, manda el rescate de siempre (LinkRescue).
     */
    private fun watchWebSubs(url: String, title: String, sendUrl: String, phoneIp: String, priv: Boolean) {
        val key = TvSubs.pathOf(sendUrl)
        if (TvSubs.cuesFor(key) == null) return
        kotlin.concurrent.thread {
            var waited = 0
            while (waited < 14 && !TvSubs.wasFetched(key)) {
                try { Thread.sleep(1000) } catch (e: InterruptedException) { return@thread }
                waited++
            }
            if (TvSubs.wasFetched(key)) { DebugLog.add("TV SUBS: la TV pidió el subtítulo"); return@thread }
            val cues = TvSubs.cuesFor(key) ?: return@thread
            if (TvController.getTransportState() != "PLAYING") return@thread
            DebugLog.add("TV SUBS: la TV no pidió el subtítulo del enlace en 14 s")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("La TV no mostró los subtítulos")
                    .setMessage("Esta TV no los pide por DLNA. Puedo hacer una copia con los subtítulos pegados a la imagen y mandarla en su lugar " +
                        "(descarga el video entero y lo convierte en el teléfono: tarda y gasta batería).")
                    .setNegativeButton("Así está bien", null)
                    .setPositiveButton("Quemar y enviar") { _, _ ->
                        TvConvert.showLinkBurn(this, Uri.parse(sendUrl), title, cues) { n ->
                            kotlin.concurrent.thread {
                                val copy = TvSend.convUrl(phoneIp, n)
                                val ok2 = TvController.setUriAndPlay(copy, title, "video/mp4", false)
                                DebugLog.add("TV SUBS: copia con subtítulos " + if (ok2) "enviada" else "rechazada")
                                runOnUiThread {
                                    if (ok2) {
                                        NavHandoff.set(NavHandoff.Item(url, title, copy, false, priv))
                                        toast("✅ En el TV, con subtítulos")
                                    } else toast("❌ La TV no aceptó la copia con subtítulos")
                                }
                            }
                        }
                    }
                    .show()
            }
        }
    }

    // ------------------------------------------------------------------ [NAV-5] Permisos de sitio y ventanas emergentes

    private fun kindName(k: String): String = when (k) {
        NavStore.KIND_CAM -> "la cámara"
        NavStore.KIND_MIC -> "el micrófono"
        else -> "la ubicación"
    }

    private fun granted(p: String): Boolean = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun kindGranted(k: String): Boolean = when (k) {
        NavStore.KIND_CAM -> granted(Manifest.permission.CAMERA)
        NavStore.KIND_MIC -> granted(Manifest.permission.RECORD_AUDIO)
        else -> granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    /** Pide a Android lo que falte para [kinds]; [result] recibe los tipos que ya se pueden dar. */
    private fun androidPerms(kinds: List<String>, result: (List<String>) -> Unit) {
        val need = ArrayList<String>()
        for (k in kinds) {
            when (k) {
                NavStore.KIND_CAM -> need.add(Manifest.permission.CAMERA)
                NavStore.KIND_MIC -> need.add(Manifest.permission.RECORD_AUDIO)
                else -> { need.add(Manifest.permission.ACCESS_FINE_LOCATION); need.add(Manifest.permission.ACCESS_COARSE_LOCATION) }
            }
        }
        val missing = need.filter { !granted(it) }.distinct()
        if (missing.isEmpty()) { result(kinds); return }
        permCb?.invoke(emptyMap())   // una petición anterior sin contestar se da por negada
        permCb = { _ -> result(kinds.filter { kindGranted(it) }) }
        try { permLauncher.launch(missing.toTypedArray()) }
        catch (e: Exception) { permCb = null; DebugLog.err("NAV permiso-android", e); result(emptyList()) }
    }

    /**
     * Una página pide [kinds] desde [origin]. Si el sitio (https, pestaña normal) ya tiene «Siempre», no pregunta.
     * Si no, pregunta: «Permitir esta vez», «Siempre en este sitio» (solo https y fuera de privadas) o «No».
     * [result] recibe los tipos concedidos (vacío = negar).
     */
    private fun siteDecision(t: Tab, origin: String, kinds: List<String>, result: (List<String>) -> Unit) {
        val key = NavStore.siteKey(origin)
        if (key.isEmpty()) { result(emptyList()); return }
        val canSave = !t.priv && key.startsWith("https://")
        if (canSave && kinds.all { NavStore.siteAllows(this, key, it) }) { androidPerms(kinds, result); return }
        if (permDlg != null) { result(emptyList()); return }   // una pregunta a la vez
        var answered = false
        fun answer(allow: Boolean, always: Boolean) {
            if (answered) return
            answered = true
            if (!allow) { result(emptyList()); return }
            if (always && canSave) NavStore.allowSite(this, key, kinds)
            androidPerms(kinds, result)
        }
        val names = kinds.joinToString(" y ") { kindName(it) }
        val b = AlertDialog.Builder(this)
            .setTitle("Permiso del sitio")
            .setMessage(hostOf(key).ifEmpty { key } + " quiere usar " + names + ".")
            .setPositiveButton("Permitir esta vez") { _, _ -> answer(true, false) }
            .setNegativeButton("No") { _, _ -> answer(false, false) }
            .setOnCancelListener { answer(false, false) }
            .setOnDismissListener { permDlg = null }
        if (canSave) b.setNeutralButton("Siempre en este sitio") { _, _ -> answer(true, true) }
        permDlg = b.show()
    }

    private fun showSitePerms() {
        hideKeyboard()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), dp(8), dp(16), dp(4))
        val sv = ScrollView(this)
        sv.addView(box)
        fun fill() {
            box.removeAllViews()
            val list = NavStore.sitePerms(this)
            if (list.isEmpty()) {
                val empty = TextView(this)
                empty.text = "Ningún sitio tiene permisos guardados. Cada vez que una página pida cámara, micrófono o ubicación, se te preguntará."
                empty.textSize = Tipo.SECUNDARIO
                empty.setTextColor(muted)
                empty.setPadding(dp(4), dp(8), dp(4), dp(8))
                box.addView(empty)
                return
            }
            for ((site, kinds) in list) {
                val row = LinearLayout(this)
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(8), dp(4), dp(8))
                row.background = DevUi.card(this)
                val col = LinearLayout(this)
                col.orientation = LinearLayout.VERTICAL
                val name = TextView(this)
                name.text = hostOf(site).ifEmpty { site }
                name.textSize = Tipo.FILA
                name.setTypeface(null, Typeface.BOLD)
                name.setTextColor(txt)
                name.isSingleLine = true
                name.ellipsize = TextUtils.TruncateAt.END
                col.addView(name)
                val sub = TextView(this)
                sub.text = kinds.joinToString(", ") { kindName(it).removePrefix("la ").removePrefix("el ") }
                sub.textSize = Tipo.METADATO
                sub.setTextColor(muted)
                col.addView(sub)
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val x = iconBtn(R.drawable.ic_web_close, "Quitar permisos") { NavStore.revokeSite(this, site); fill() }
                row.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)))
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                lp.bottomMargin = dp(8)
                box.addView(row, lp)
            }
        }
        fill()
        AlertDialog.Builder(this)
            .setTitle("Permisos del sitio")
            .setView(sv)
            .setNeutralButton("Quitar todos") { _, _ -> NavStore.clearSitePerms(this); toast("Permisos quitados") }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /**
     * La página quiere abrir una ventana ([NAV-5]). Se le da un WebView de prueba que nunca se muestra, solo para saber la
     * dirección: con toque tuyo se abre en una pestaña nueva (privada si esta lo es); sin toque se bloquea y sale el aviso.
     */
    private fun popupWindow(t: Tab, gesture: Boolean, msg: android.os.Message): Boolean {
        val transport = msg.obj as? WebView.WebViewTransport ?: return false
        val probe = WebView(this)
        var done = false
        fun settle(url: String?) {
            if (done) return
            done = true
            uiHandler.post {
                try { probe.stopLoading(); probe.destroy() } catch (e: Exception) { }
                if (url == null || !NavStore.isWeb(url)) return@post
                if (gesture) newTab(url, t.priv)
                else if (t.blocked.size < 5) {
                    t.blocked.add(url)
                    if (tabs.getOrNull(cur) === t) showPopupNote()
                }
            }
        }
        probe.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                settle(request.url.toString())
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!url.isNullOrEmpty() && url != "about:blank") settle(url)
            }
        }
        uiHandler.postDelayed({ settle(null) }, 5000)   // si nunca dice a dónde iba, se descarta
        transport.webView = probe
        msg.sendToTarget()
        return true
    }

    private val hideNote = Runnable { popupNote.visibility = View.GONE }

    private fun showPopupNote() {
        popupNote.text = "Ventana emergente bloqueada · Abrir"
        popupNote.visibility = View.VISIBLE
        popupNote.bringToFront()
        uiHandler.removeCallbacks(hideNote)
        uiHandler.postDelayed(hideNote, 8000)
    }

    /** Tocar el aviso: con una sola se abre en pestaña nueva; con varias se elige. */
    private fun openBlocked() {
        val t = tabs.getOrNull(cur) ?: return
        popupNote.visibility = View.GONE
        val list = ArrayList(t.blocked)
        t.blocked.clear()
        if (list.isEmpty()) return
        if (list.size == 1) { newTab(list[0], t.priv); return }
        AlertDialog.Builder(this)
            .setTitle("Ventanas bloqueadas")
            .setItems(Array(list.size) { hostOf(list[it]).ifEmpty { list[it] } }) { _, w -> newTab(list[w], t.priv) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------------------------------ [NAV-4] Buscar, escritorio y tamaño del texto

    private fun showFind() {
        if (tabs.getOrNull(cur) == null) return
        findBar.visibility = View.VISIBLE
        findBox.requestFocus()
        findBox.selectAll()
        try {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findBox, InputMethodManager.SHOW_IMPLICIT)
        } catch (e: Exception) { }
        findRun(findBox.text.toString())
    }

    private fun hideFind() {
        if (!::findBar.isInitialized || findBar.visibility != View.VISIBLE) return
        findBar.visibility = View.GONE
        hideKeyboard()
        for (t in tabs) t.web.clearMatches()
        findCount.text = ""
        findBox.clearFocus()
        tabs.getOrNull(cur)?.web?.requestFocus()
    }

    private fun findRun(q: String) {
        val w = tabs.getOrNull(cur)?.web ?: return
        if (q.isEmpty()) { w.clearMatches(); findCount.text = ""; return }
        w.findAllAsync(q)
    }

    private fun findStep(next: Boolean) {
        val w = tabs.getOrNull(cur)?.web ?: return
        if (findBox.text.isNullOrEmpty()) return
        w.findNext(next)
    }

    /** «Sitio de escritorio»: el WebView se anuncia como Linux de escritorio (sin «Mobile» ni «wv»). Nulo = el de siempre. */
    private val desktopUa: String by lazy {
        val d = try { WebSettings.getDefaultUserAgent(this) } catch (e: Exception) { "" }
        if (d.isEmpty()) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        else d.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "").replace("Version/4.0 ", "")
    }

    private fun applyDesktop(t: Tab) {
        t.web.settings.userAgentString = if (t.desktop) desktopUa else null
    }

    /** En modo escritorio fuerza una vista ancha (1280 px) aunque la página pida «width=device-width». */
    private fun desktopViewport(t: Tab) {
        if (!t.desktop) return
        t.web.evaluateJavascript(
            "(function(){var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}m.setAttribute('content','width=1280');})();",
            null
        )
    }

    private val zoomSteps = intArrayOf(50, 75, 100, 125, 150, 175, 200)

    private fun zoomNow(): Int =
        getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("nav_zoom", 100).let { if (it in 50..200) it else 100 }

    private fun elegirZoom() {
        val names = Array(zoomSteps.size) { zoomSteps[it].toString() + " %" + (if (zoomSteps[it] == 100) " (normal)" else "") }
        val sel = zoomSteps.indexOf(zoomNow()).let { if (it < 0) 2 else it }
        AlertDialog.Builder(this)
            .setTitle("Tamaño del texto")
            .setSingleChoiceItems(names, sel) { d, w ->
                val z = zoomSteps[w]
                getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt("nav_zoom", z).apply()
                for (t in tabs) t.web.settings.textZoom = z
                d.dismiss()
                toast("Texto al " + z + " %")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun elegirBuscador() {
        AlertDialog.Builder(this)
            .setTitle("Buscador")
            .setSingleChoiceItems(NavUrl.engineNames, NavUrl.engine(this)) { d, w ->
                NavUrl.setEngine(this, w)
                d.dismiss()
                toast("Buscador: " + NavUrl.engineNames[w])
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun copiar(link: String) {
        try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("enlace", link))
            toast("Enlace copiado")
        } catch (e: Exception) { toast("No se pudo copiar") }
    }

    private fun compartir(link: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        try { startActivity(Intent.createChooser(i, "Compartir enlace")) } catch (e: Exception) { toast("No se pudo compartir") }
    }

    // ------------------------------------------------------------------ Pantalla completa (video de la página)

    private fun enterFull(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (fullView != null) { cb.onCustomViewHidden(); return }
        fullView = v
        fullCb = cb
        v.setBackgroundColor(Color.BLACK)
        v.keepScreenOn = true
        (window.decorView as FrameLayout).addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.visibility = View.GONE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun exitFull() {
        val v = fullView ?: return
        fullView = null
        (v.parent as? ViewGroup)?.removeView(v)
        root.visibility = View.VISIBLE
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        fullCb?.onCustomViewHidden()
        fullCb = null
    }

    // ------------------------------------------------------------------ Ciclo de vida

    private var sectionBar: LinearLayout? = null   // [SECCIONES-2]

    override fun onResume() {
        super.onResume()
        sectionBar?.let { SectionBar.refresh(this, it) }
        tabs.getOrNull(cur)?.web?.onResume()
        updateTvPill()                       // [SECCIONES-4] al volver de otra sección
        uiHandler.removeCallbacks(pillScan)
        uiHandler.postDelayed(pillScan, 800)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(pillScan)   // [SECCIONES-4]
        for (t in tabs) t.web.onPause()
        saveSession()
        try { CookieManager.getInstance().flush() } catch (e: Exception) { }
        super.onPause()
    }

    /** [NAV-2] Guarda las pestañas normales (nunca las privadas). Si solo hay privadas y nunca hubo una normal, no toca lo guardado. */
    private fun saveSession() {
        try {
            val normal = tabs.filter { !it.priv }
            if (normal.isEmpty() && !sawNormal) return
            val idx = normal.indexOf(lastNormal).coerceAtLeast(0)
            NavStore.saveTabs(this, normal.map { it.url }, normal.map { it.title }, idx)
        } catch (e: Exception) { DebugLog.err("NAV guardar-pestañas", e) }
    }

    override fun onDestroy() {
        permDlg?.dismiss()
        sitiosDlg?.dismiss()   // [WEB-ANCLAS-1]
        uiHandler.removeCallbacks(hideNote)
        exitFull()
        fileCb?.onReceiveValue(null)
        fileCb = null
        for (t in ArrayList(tabs)) destroyTab(t)
        tabs.clear()
        super.onDestroy()
    }
}

/**
 * [NAV-6] Traspaso del navegador a la pantalla principal: cuando la TV acepta un video enviado desde el navegador, aquí queda
 * lo necesario para que `MainActivity` (al volver a verse) muestre el título, los controles y la duración. De las pestañas
 * privadas no se guarda nada en el historial de enlaces ([Item.priv]).
 */
object NavHandoff {
    class Item(val url: String, val title: String, val sendUrl: String, val live: Boolean, val priv: Boolean)

    @Volatile private var pending: Item? = null

    fun set(i: Item) { pending = i }

    fun take(): Item? {
        val p = pending
        pending = null
        return p
    }
}

/**
 * [NAV-1] Qué hacer con lo que se escribe en la barra: dirección (con o sin «https://») o búsqueda con el buscador elegido.
 * Las direcciones de la red local (192.168…, localhost, «.local») se abren con http; el resto, con https.
 * Lo que no es dirección web (javascript:, file:, etc.) se busca como texto: nunca se carga tal cual.
 */
object NavUrl {
    val engineNames = arrayOf("Google", "DuckDuckGo", "Bing", "Brave")
    private val searchUrls = arrayOf("https://www.google.com/search?q=", "https://duckduckgo.com/?q=", "https://www.bing.com/search?q=", "https://search.brave.com/search?q=")
    private val homes = arrayOf("https://www.google.com/", "https://duckduckgo.com/", "https://www.bing.com/", "https://search.brave.com/")
    private const val KEY = "nav_engine"
    private val schemeLike = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d)")   // «algo:» que no es «host:puerto»
    private val lan = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?$", RegexOption.IGNORE_CASE)

    fun engine(ctx: Context): Int =
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt(KEY, 0).let { if (it in engineNames.indices) it else 0 }

    fun setEngine(ctx: Context, i: Int) {
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt(KEY, i.coerceIn(0, engineNames.size - 1)).apply()
    }

    fun home(ctx: Context): String = homes[engine(ctx)]

    /**
     * [WEB-ANCLAS-1] Dirección para anclar un sitio: con o sin «https://», o null si no es una dirección web (una búsqueda,
     * javascript:, file:…), si trae usuario o clave, o si es demasiado larga. Nunca devuelve una búsqueda.
     */
    fun site(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty() || t.length > 2000) return null
        val lower = t.lowercase()
        val full: String
        if (lower.startsWith("http://") || lower.startsWith("https://")) full = t
        else {
            if (schemeLike.containsMatchIn(t) || t.any { it.isWhitespace() }) return null
            val host = t.substringBefore('/').substringBefore('?')
            val isLan = lan.matches(host) || host.endsWith(".local", ignoreCase = true)
            if (!isLan && !t.contains('.')) return null
            full = (if (isLan) "http://" else "https://") + t
        }
        return try {
            val u = Uri.parse(full)
            if ((u.host ?: "").isEmpty() || u.userInfo != null) null else full
        } catch (e: Exception) { null }
    }

    fun resolve(ctx: Context, raw: String): String {
        val t = raw.trim()
        val lower = t.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) return t
        if (t.isEmpty() || schemeLike.containsMatchIn(t)) return searchUrls[engine(ctx)] + Uri.encode(t)   // javascript:, file:, mailto:… se buscan como texto
        val noSpace = t.none { it.isWhitespace() }
        val host = t.substringBefore('/').substringBefore('?')
        val isLan = lan.matches(host) || host.endsWith(".local", ignoreCase = true)
        if (noSpace && (isLan || t.contains('.'))) return (if (isLan) "http://" else "https://") + t
        return searchUrls[engine(ctx)] + Uri.encode(t)
    }
}
