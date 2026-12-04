package com.castv.app

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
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
 * [NAV-1] Más › Navegador: navegador propio con WebView. Barra de dirección con búsqueda, atrás, adelante, recargar,
 * barra de progreso, pestañas (normales y privadas), enlaces con mantener pulsado, subir archivos y pantalla completa de video.
 *
 * Pestaña privada: no guarda caché ni datos de formularios, se cierra limpiando la caché y la ventana no sale en las
 * capturas ni en «recientes». LÍMITE de Android: las cookies y el almacenamiento del sitio son los mismos para todas las
 * pestañas (el WebView del sistema no los separa), así que una pestaña privada no cierra tus sesiones ni te las oculta.
 * Sin extensiones, sin DRM (Netflix y similares no reproducen) y sin cuenta de Google.
 * Pendiente (NAV-2 a 6): favoritos e historial, descargas, buscar en la página, modo escritorio, zoom, permisos de sitio,
 * ventanas emergentes y «Enviar al TV».
 */
class BrowserActivity : CastvActivity() {

    private class Tab(val web: WebView, val priv: Boolean) {
        var title = ""
        var url = ""
        var loading = false
    }

    private val tabs = ArrayList<Tab>()
    private var cur = -1

    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var urlBox: EditText
    private lateinit var urlFrame: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var btnBack: ImageView
    private lateinit var btnFwd: ImageView
    private lateinit var btnReload: ImageView
    private lateinit var tabCount: TextView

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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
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
        urlBox.textSize = 15f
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

        // Páginas
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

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
        tabCount.textSize = 12f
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
        for (v in listOf<View>(btnBack, btnFwd, btnReload, tabBtn, btnMore)) {
            bar.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f))
        }
        root.addView(bar)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { atras() }
        })

        newTab(intent.getStringExtra("url"), intent.getBooleanExtra("private", false))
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
    }

    // ------------------------------------------------------------------ Pestañas

    private val maxTabs = 20

    private fun newTab(url: String?, priv: Boolean) {
        if (tabs.size >= maxTabs) { toast("Máximo $maxTabs pestañas: cierra alguna"); return }
        val t = Tab(WebView(this), priv)
        setup(t)
        tabs.add(t)
        content.addView(t.web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        select(tabs.size - 1)
        t.web.loadUrl(if (url.isNullOrBlank()) NavUrl.home(this) else NavUrl.resolve(this, url))
    }

    private fun select(i: Int) {
        if (i !in tabs.indices) return
        cur = i
        for ((k, t) in tabs.withIndex()) {
            if (k == i) { t.web.visibility = View.VISIBLE; t.web.onResume() }
            else { t.web.visibility = View.GONE; t.web.onPause() }
        }
        val t = tabs[i]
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
            name.textSize = 15f
            name.setTypeface(null, Typeface.BOLD)
            name.setTextColor(txt)
            name.isSingleLine = true
            name.ellipsize = TextUtils.TruncateAt.END
            col.addView(name)
            val u = TextView(this)
            u.text = t.url.removePrefix("https://").removePrefix("http://")
            u.textSize = 12f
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
            .setPositiveButton("Nueva") { _, _ -> newTab(null, false) }
            .setNeutralButton("Nueva privada") { _, _ -> newTab(null, true) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------------------------------ Navegar

    private fun go(text: String) {
        val t = tabs.getOrNull(cur) ?: return
        if (text.isBlank()) return
        t.web.loadUrl(NavUrl.resolve(this, text))
        urlBox.clearFocus()
        t.web.requestFocus()
    }

    private fun atras() {
        if (fullView != null) { exitFull(); return }
        if (urlBox.hasFocus()) { urlBox.clearFocus(); tabs.getOrNull(cur)?.web?.requestFocus(); return }
        val t = tabs.getOrNull(cur)
        if (t != null && t.web.canGoBack()) { t.web.goBack(); return }
        if (tabs.size > 1) { closeTab(cur, false); return }
        finish()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup(t: Tab) {
        val w = t.web
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.javaScriptCanOpenWindowsAutomatically = false
        s.setSupportMultipleWindows(false)   // [NAV-5] las ventanas emergentes llegarán con permisos de sitio
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        if (t.priv) {
            s.cacheMode = WebSettings.LOAD_NO_CACHE
            s.saveFormData = false   // (obsoleto en Android 8+, no hace daño)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)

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

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                t.loading = true
                t.url = url ?: t.url
                t.title = ""
                if (tabs.getOrNull(cur) === t) {
                    progress.progress = 5
                    progress.visibility = View.VISIBLE
                    updateBar()
                }
            }

            override fun onPageFinished(view: WebView, url: String?) {
                t.loading = false
                t.url = url ?: t.url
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

            override fun onReceivedTitle(view: WebView, title: String?) {
                t.title = title ?: ""
            }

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

        w.setDownloadListener { _, _, _, _, _ -> toast("Las descargas llegan en NAV-3") }

        w.setOnLongClickListener {
            val r = w.hitTestResult
            val ex = r.extra
            val isLink = r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            if (isLink && ex != null && (ex.startsWith("http://") || ex.startsWith("https://"))) { linkMenu(ex); true } else false
        }
    }

    private fun showError(t: Tab, url: String, msg: String) {
        t.loading = false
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

    private fun showMenu(anchor: View) {
        val t = tabs.getOrNull(cur) ?: return
        val pm = PopupMenu(this, anchor)
        pm.menu.add(0, 1, 0, "Nueva pestaña")
        pm.menu.add(0, 2, 1, "Nueva pestaña privada")
        pm.menu.add(0, 3, 2, "Inicio")
        pm.menu.add(0, 4, 3, "Compartir enlace")
        pm.menu.add(0, 5, 4, "Copiar enlace")
        pm.menu.add(0, 6, 5, "Abrir en otra app")
        pm.menu.add(0, 7, 6, "Buscador: " + NavUrl.engineNames[NavUrl.engine(this)])
        pm.menu.add(0, 8, 7, "Cerrar navegador")
        pm.setOnMenuItemClickListener { mi ->
            val link = t.url
            val web = link.startsWith("http://") || link.startsWith("https://")
            when (mi.itemId) {
                1 -> newTab(null, false)
                2 -> newTab(null, true)
                3 -> t.web.loadUrl(NavUrl.home(this))
                4 -> if (web) compartir(link) else toast("No hay un enlace que compartir")
                5 -> if (web) copiar(link) else toast("No hay un enlace que copiar")
                6 -> if (web) {
                    try { startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, Uri.parse(link)), "Abrir con")) }
                    catch (e: Exception) { toast("No hay una app para abrirlo") }
                } else toast("No hay un enlace que abrir")
                7 -> elegirBuscador()
                8 -> finish()
            }
            true
        }
        pm.show()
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

    override fun onResume() {
        super.onResume()
        tabs.getOrNull(cur)?.web?.onResume()
    }

    override fun onPause() {
        for (t in tabs) t.web.onPause()
        try { CookieManager.getInstance().flush() } catch (e: Exception) { }
        super.onPause()
    }

    override fun onDestroy() {
        exitFull()
        fileCb?.onReceiveValue(null)
        fileCb = null
        for (t in ArrayList(tabs)) destroyTab(t)
        tabs.clear()
        super.onDestroy()
    }
}

/**
 * [NAV-1] Qué hacer con lo que se escribe en la barra: dirección (con o sin «https://») o búsqueda con el buscador elegido.
 * Las direcciones de la red local (192.168…, localhost, «.local») se abren con http; el resto, con https.
 * Lo que no es dirección web (javascript:, file:, etc.) se busca como texto: nunca se carga tal cual.
 */
object NavUrl {
    val engineNames = arrayOf("Google", "DuckDuckGo", "Bing")
    private val searchUrls = arrayOf("https://www.google.com/search?q=", "https://duckduckgo.com/?q=", "https://www.bing.com/search?q=")
    private val homes = arrayOf("https://www.google.com/", "https://duckduckgo.com/", "https://www.bing.com/")
    private const val KEY = "nav_engine"
    private val schemeLike = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?!\\d)")   // «algo:» que no es «host:puerto»
    private val lan = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?$", RegexOption.IGNORE_CASE)

    fun engine(ctx: Context): Int =
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt(KEY, 0).let { if (it in engineNames.indices) it else 0 }

    fun setEngine(ctx: Context, i: Int) {
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt(KEY, i.coerceIn(0, engineNames.size - 1)).apply()
    }

    fun home(ctx: Context): String = homes[engine(ctx)]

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
