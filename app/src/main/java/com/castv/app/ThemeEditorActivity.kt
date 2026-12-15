package com.castv.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * [TEMAS-7] Editor de temas: modo, acento, fondo, arte o imagen, forma y letra en una sola pantalla,
 * con vista previa en vivo. Los cambios son un borrador hasta pulsar «Aplicar».
 * [FONDO-ARTE-1] «Fondo ilustrado»: arte propio de los temas de anime o tu imagen.
 */
class ThemeEditorActivity : AppCompatActivity() {

    // Borrador
    private var mode = 2
    private var accent = 0
    private var bg = 0
    private var shape = 0
    private var font = 0
    private var src = 0   // 0 = ninguno, 1 a 7 = arte del tema, 8 = mi imagen
    private var origin: String? = null   // nombre del tema propio del que se partió
    private var txtSz = -1   // [EDITOR-2] tamaño del texto del tema (-1 = no cambia)
    private var icCol = -1   // [EDITOR-2] color de los iconos del tema (-1 = no cambia)
    private var icSz = -1    // [EDITOR-2] tamaño de los iconos del tema (-1 = no cambia)
    private var extrasTouched = false   // [EDITOR-2] se tocó alguno de los tres
    private var hex = 0   // [TEMAS-9] acento exacto del borrador (0 = el de la paleta)

    private var txt = 0
    private var muted = 0
    private var line = 0
    private var surface = 0
    private var uiAccent = 0

    private lateinit var scroll: ScrollView
    private lateinit var pinned: LinearLayout   // [TEMA-VISTA-1] mini vista previa fija
    private lateinit var content: LinearLayout
    private lateinit var tabsBar: LinearLayout   // [EDITOR-1] pestañas fijas
    private var tab = 0   // [EDITOR-1] 0 Inicio · 1 Colores · 2 Fondo · 3 Forma y letra
    private val closed = HashSet<String>()   // [EDITOR-1] secciones plegadas
    private val tabNames = arrayOf("Inicio", "Colores", "Fondo", "Forma y letra")
    private lateinit var bottom: LinearLayout
    private var pinFrom = 0   // [VISTA-GRANDE-1] a partir de este scroll (px) la grande ya no se ve y sale la mini fija
    private val hsViews = HashMap<String, HorizontalScrollView>()
    private val hsPos = HashMap<String, Int>()
    private val previews = HashMap<String, Themes.Preview>()

    private val modeNames = arrayOf("Sistema", "Claro", "Oscuro")
    private val shapeShort = arrayOf("Redondeada", "Cuadrada", "Píldora", "Suave", "Muy redondeada", "Recta", "Mixta")   // [EDITOR-3]
    private val artNames = arrayOf("Ninguno") + ThemeArt.names + arrayOf("Mi imagen")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun applyNightMode(m: Int) {
        AppCompatDelegate.setDefaultNightMode(when (m) {
            0 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_YES
        })
    }

    private val pickImg = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            Toast.makeText(this, "Preparando la imagen…", Toast.LENGTH_SHORT).show()
            val app = applicationContext
            Thread {
                val ok = BgImage.save(app, uri, false)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        if (ok) { src = 8; render() }
                        else Toast.makeText(this, "No pude usar esa imagen", Toast.LENGTH_SHORT).show()
                    }
                }
            }.start()
        }
    }

    // [TEMAS-PAQUETE-1] Importar un tema completo desde un archivo .castvtema
    private val pickPack = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            Toast.makeText(this, "Leyendo el tema…", Toast.LENGTH_SHORT).show()
            val app = applicationContext
            Thread {
                val res = try {
                    contentResolver.openInputStream(uri)?.use { ThemePack.read(app, it) }
                        ?: ThemePack.Result(null, null, 0, 0, "No pude abrir el archivo.")
                } catch (e: Exception) { ThemePack.Result(null, null, 0, 0, "No pude leer el archivo.") }
                runOnUiThread {
                    if (isFinishing || isDestroyed) { res.imagen?.delete() } else paqueteLeido(res)
                }
            }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyNightMode(Themes.savedMode(this))
        super.onCreate(savedInstanceState)
        Themes.apply(this)
        setResult(Activity.RESULT_OK)   // Ajustes se redibuja al volver

        txt = androidx.core.content.ContextCompat.getColor(this, R.color.vlc_text)
        muted = androidx.core.content.ContextCompat.getColor(this, R.color.vlc_muted)
        line = Themes.color(this, R.attr.castvStroke)
        surface = Themes.color(this, R.attr.castvSurface)
        uiAccent = Themes.color(this, R.attr.castvAccent)

        mode = Themes.savedMode(this)
        accent = Themes.saved(this)
        bg = Themes.savedBg(this)
        shape = Themes.savedShape(this)
        font = Themes.savedFont(this)
        src = savedSrc()
        origin = Themes.myMatching(this)
        Themes.myThemes(this).firstOrNull { it.name == origin }?.let { txtSz = it.txtSize; icCol = it.iconColor; icSz = it.iconSize }   // [EDITOR-2]
        hex = Themes.exactHex(this)   // [TEMAS-9] el borrador parte del acento exacto que haya ahora

        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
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

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(8), dp(8), dp(16), dp(8))
        val back = TextView(this)
        back.text = "←"
        back.textSize = Tipo.GRANDE
        back.setTextColor(txt)
        back.gravity = Gravity.CENTER
        back.contentDescription = "Atrás"
        back.setPadding(dp(12), dp(4), dp(12), dp(4))
        back.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        header.addView(back)
        val title = TextView(this)
        title.text = "Tema"
        title.textSize = Tipo.GRANDE
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        title.setTextColor(txt)
        header.addView(title)
        root.addView(header)

        // [TEMA-VISTA-1] mini vista previa fija: aparece al bajar, cuando la grande ya no se ve
        pinned = LinearLayout(this)
        pinned.orientation = LinearLayout.HORIZONTAL
        pinned.gravity = Gravity.CENTER_VERTICAL
        pinned.setPadding(dp(16), dp(2), dp(16), dp(2))
        pinned.visibility = View.GONE
        root.addView(pinned)

        tabsBar = LinearLayout(this)   // [EDITOR-1]
        tabsBar.orientation = LinearLayout.HORIZONTAL
        tabsBar.setPadding(dp(12), dp(2), dp(12), dp(2))
        root.addView(tabsBar)

        scroll = ScrollView(this)
        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(16), dp(4), dp(16), dp(16))
        scroll.addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        scroll.viewTreeObserver.addOnScrollChangedListener {   // [TEMA-VISTA-1]
            val y = scroll.scrollY
            if (y > pinFrom) pinned.visibility = View.VISIBLE else if (y < pinFrom - dp(40)) pinned.visibility = View.GONE
        }

        bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.setPadding(dp(16), dp(8), dp(16), dp(12))
        root.addView(bottom, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!dirty()) { finish(); return }
                AlertDialog.Builder(this@ThemeEditorActivity)
                    .setTitle("Cambios sin aplicar")
                    .setItems(arrayOf("Aplicar y salir", "Salir sin aplicar", "Seguir editando")) { _, w ->
                        when (w) {
                            0 -> applyDraft(true)
                            1 -> finish()
                            else -> {}
                        }
                    }
                    .show()
            }
        })
        render()
    }

    // ------------------------------------------------------------------ estado

    private fun savedSrc(): Int {
        val art = BgImage.artId(this)
        return if (art > 0) art else if (BgImage.has(this)) 8 else 0
    }

    private fun draftArt(): Int = if (src in 1..ThemeArt.COUNT) src else 0

    private fun dirty(): Boolean =
        mode != Themes.savedMode(this) || accent != Themes.saved(this) || bg != Themes.savedBg(this) ||
            shape != Themes.savedShape(this) || font != Themes.savedFont(this) || src != savedSrc() || extrasTouched || hex != Themes.exactHex(this)   // [EDITOR-2] [TEMAS-9]

    private fun applyDraft(thenFinish: Boolean) {
        val before = Themes.savedMode(this)
        Themes.applyValues(this, mode, accent, bg, shape, font, draftArt(), txtSz, icCol, icSz, hex)   // [EDITOR-2] [TEMAS-9]
        BgImage.setActive(this, src == 8)
        applyNightMode(mode)
        if (thenFinish) finish() else if (before == mode) recreate()
    }

    private fun loadFrom(m: Int, a: Int, b: Int, sh: Int, f: Int, art: Int, mine: String?) {
        mode = m; accent = a; bg = b; shape = sh; font = f
        src = if (art in 1..ThemeArt.COUNT) art else if (src == 8) 8 else 0
        origin = mine
        val my = Themes.myThemes(this).firstOrNull { it.name == mine }   // [EDITOR-2] un tema propio trae su texto e iconos
        txtSz = my?.txtSize ?: -1; icCol = my?.iconColor ?: -1; icSz = my?.iconSize ?: -1
        hex = my?.hex ?: 0   // [TEMAS-9]
        extrasTouched = false
        render()
    }

    private fun preview(m: Int, a: Int, b: Int): Themes.Preview {
        val key = "$m:$a:$b"
        return previews.getOrPut(key) { Themes.preview(this, m, a, b) }
    }

    // ------------------------------------------------------------------ dibujo

    private fun render() {
        for ((k, v) in hsViews) hsPos[k] = v.scrollX
        hsViews.clear()
        val sy = scroll.scrollY
        content.removeAllViews()

        // Vista previa en vivo + resumen
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(0, dp(4), 0, dp(8))
        // [VISTA-GRANDE-1] la vista previa principal ocupa ~48 % del ancho de la pantalla (150 a 230 dp), proporción de teléfono
        val bigW = (resources.configuration.screenWidthDp * 0.48f).toInt().coerceIn(150, 230)
        val bigH = (bigW * 1.78f).toInt()
        pinFrom = dp(bigH + 12)
        val phone = miniPhone(mode, accent, bg, shape, font, draftArt(), src == 8, bigW)
        phone.contentDescription = "Vista previa del tema. Toca para verla en grande"   // [TEMA-VISTA-2]
        phone.setOnClickListener { showBigPreview() }   // [TEMA-VISTA-2]
        top.addView(phone, LinearLayout.LayoutParams(dp(bigW), dp(bigH)))
        val info = LinearLayout(this)
        info.orientation = LinearLayout.VERTICAL
        info.setPadding(dp(16), 0, 0, 0)
        val p = preview(mode, accent, bg)
        info.addView(label(origin ?: "Tema nuevo", 20f, true))   // [TEMA-VISTA-2] 18 → 20
        val srcName = if (src == 0) "sin fondo ilustrado" else artNames[src]
        info.addView(label(
            modeNames[mode] + " · " + Themes.names[accent] + "\n" + Themes.bgNames[bg] + "\n" +
                shapeShort[shape] + " · " + Themes.fontNames[font] + "\n" + srcName, 14f, false, muted))   // [TEMA-VISTA-2] 13 → 14
        info.addView(label("Toca la vista previa para verla en grande", 11f, false, muted))   // [TEMA-VISTA-2]
        if (!p.fits) {
            info.addView(label(
                "⚠ Este fondo solo se ve en modo " + (if (Themes.isLightBg(bg)) "claro" else "oscuro") + ".",
                12f, false, 0xFFF59E0B.toInt()))
        }
        if (ColorUtils.calculateContrast(p.accent or 0xFF000000.toInt(), p.bg or 0xFF000000.toInt()) < 3.0) {   // [TEMAS-8e]
            info.addView(label("⚠ El acento se lee poco sobre este fondo.", 12f, false, 0xFFF59E0B.toInt()))
        }
        top.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(top)

        // [TEMA-VISTA-1] la misma vista previa en pequeño, fija arriba cuando se baja por la lista
        pinned.removeAllViews()
        val pinPhone = miniPhone(mode, accent, bg, shape, font, draftArt(), src == 8, 88)   // [TEMA-VISTA-2] 72 → 88
        pinPhone.contentDescription = "Vista previa del tema. Toca para verla en grande"
        pinPhone.setOnClickListener { showBigPreview() }
        pinned.addView(pinPhone, LinearLayout.LayoutParams(dp(88), dp((88 * 1.78f).toInt())))
        val pinInfo = LinearLayout(this)
        pinInfo.orientation = LinearLayout.VERTICAL
        pinInfo.setPadding(dp(12), 0, 0, 0)
        pinInfo.addView(label(origin ?: "Tema nuevo", 15f, true))   // [TEMA-VISTA-2] 14 → 15
        pinInfo.addView(label(modeNames[mode] + " · " + Themes.names[accent] + " · " + Themes.bgNames[bg], 13f, false, muted))   // [TEMA-VISTA-2] 12 → 13
        pinned.addView(pinInfo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // [EDITOR-1] pestañas Inicio · Colores · Fondo · Forma y letra; cada sección se pliega y muestra su resumen
        drawTabs()
        when (tab) {
            0 -> fold("packs", "Empezar desde un tema", origin ?: "Tema nuevo") {
                val cards = LinearLayout(this)
                cards.orientation = LinearLayout.HORIZONTAL
                for (t in Themes.myThemes(this)) {
                    cards.addView(card(t.name, miniPhone(t.mode, t.accent, t.bg, t.shape, t.font, t.art, false, 84),   // [VISTA-GRANDE-1] 70 → 84
                        origin == t.name, { loadFrom(t.mode, t.accent, t.bg, t.shape, t.font, t.art, t.name) }, { myMenu(t) }, 92))
                }
                for (pk in Themes.packs) {
                    cards.addView(card(pk.name, miniPhone(pk.mode, pk.accent, pk.bg, pk.shape, pk.font, pk.art, false, 84),
                        origin == null && sameAs(pk), { loadFrom(pk.mode, pk.accent, pk.bg, pk.shape, pk.font, pk.art, null) }, null, 92))
                }
                content.addView(hscroll("packs", cards))
                val tools = LinearLayout(this)   // [TEMAS-8c]
                tools.orientation = LinearLayout.HORIZONTAL
                tools.addView(chip("Importar tema…", null, false) { importTheme() })
                tools.addView(chip("Importar archivo…", null, false) { pickPack.launch(arrayOf("*/*")) })   // [TEMAS-PAQUETE-1]
                content.addView(hscroll("tools", tools))
            }
            1 -> {
                fold("modes", "Modo", modeNames[mode]) {
                    val modes = LinearLayout(this)
                    modes.orientation = LinearLayout.HORIZONTAL
                    for (i in modeNames.indices) modes.addView(chip(modeNames[i], null, mode == i) { mode = i; render() })
                    content.addView(hscroll("modes", modes))
                }
                fold("accent", "Color de acento", if (hex != 0) String.format("#%06X", hex and 0xFFFFFF) else Themes.names[accent]) {   // [TEMAS-9] muestra el hex exacto
                    val dots = LinearLayout(this)
                    dots.orientation = LinearLayout.HORIZONTAL
                    val shown = ArrayList<Int>()   // [TEMAS-8a] los 10 de siempre + el elegido si es de la paleta ampliada
                    for (i in 0 until Themes.BASE_COUNT) shown.add(i)
                    if (accent >= Themes.BASE_COUNT) shown.add(accent)
                    for (i in shown) {
                        val d = View(this)
                        val c = Themes.accentColor(this, i)
                        d.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(c)
                            setStroke(dp(if (accent == i) 3 else 1), if (accent == i) txt else line)
                        }
                        d.contentDescription = Themes.names[i]
                        d.setOnClickListener { accent = i; hex = 0; render() }   // [TEMAS-9]
                        val lp = LinearLayout.LayoutParams(dp(38), dp(38))
                        lp.setMargins(dp(4), dp(6), dp(4), dp(6))
                        dots.addView(d, lp)
                    }
                    val more = TextView(this)   // [TEMAS-8a] «＋»: paleta ampliada, código hex y color de la imagen
                    more.text = "＋"
                    more.textSize = Tipo.PANTALLA
                    more.gravity = Gravity.CENTER
                    more.setTextColor(txt)
                    more.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(1), line)
                    }
                    more.contentDescription = "Más colores"
                    more.setOnClickListener { Themes.pickIndex(this, accent) { n -> accent = n; hex = 0; render() } }
                    val mlp = LinearLayout.LayoutParams(dp(38), dp(38))
                    mlp.setMargins(dp(4), dp(6), dp(4), dp(6))
                    dots.addView(more, mlp)
                    content.addView(hscroll("accents", dots))
                }
            }
            2 -> {
                fold("bgs", "Fondo", Themes.bgNames[bg]) {
                    val bgs = LinearLayout(this)
                    bgs.orientation = LinearLayout.HORIZONTAL
                    for (i in Themes.bgNames.indices) {
                        bgs.addView(card(Themes.bgNames[i], miniPhone(mode, accent, i, shape, font, 0, false, 76), bg == i, { bg = i; render() }, null, 84))   // [VISTA-GRANDE-1] 56 → 76
                    }
                    content.addView(hscroll("bgs", bgs))
                }
                fold("arts", "Fondo ilustrado", if (src == 0) "ninguno" else artNames[src]) {
                    val arts = LinearLayout(this)
                    arts.orientation = LinearLayout.HORIZONTAL
                    for (i in 0..8) {
                        val view: View = if (i == 8 && !BgImage.hasFile(this)) placeholder("＋") else miniPhone(mode, accent, bg, shape, font, if (i in 1..7) i else 0, i == 8, 76)
                        arts.addView(card(artNames[i], view, src == i, {
                            if (i == 8 && !BgImage.hasFile(this)) changeImage() else { src = i; render() }   // [FONDOS-2]
                        }, null, 84))   // [VISTA-GRANDE-1] 56 → 76
                    }
                    content.addView(hscroll("arts", arts))
                    val artRow = LinearLayout(this)
                    artRow.orientation = LinearLayout.HORIZONTAL
                    if (src != 0) artRow.addView(chip("Oscurecer: " + BgImage.dim(this) + " %", null, false) { dimMenu() })
                    if (src == 8) artRow.addView(chip("Desenfoque: " + BgImage.blurNames[BgImage.blur(this)], null, false) { blurMenu() })   // [TEMAS-8b]
                    if (BgImage.hasFile(this) || BgImage.gallery(this).isNotEmpty()) {
                        artRow.addView(chip("Cambiar imagen…", null, false) { changeImage() })   // [FONDOS-2]
                    }
                    if (BgImage.hasFile(this)) {
                        artRow.addView(chip("Borrar imagen", null, false) {
                            BgImage.clear(this)
                            if (src == 8) src = 0
                            render()
                        })
                    }
                    if (artRow.childCount > 0) content.addView(hscroll("artrow", artRow))
                    content.addView(label("El arte lo dibuja la app, sin personajes ni marcas. La imagen es la que tú elijas (también de Mis fondos).", 12f, false, muted))
                }
            }
            else -> {
                fold("shapes", "Forma", shapeShort[shape]) {
                    val shapes = LinearLayout(this)
                    shapes.orientation = LinearLayout.HORIZONTAL
                    for (i in shapeShort.indices) shapes.addView(chip(shapeShort[i], null, shape == i) { shape = i; render() })
                    content.addView(hscroll("shapes", shapes))
                }
                fold("fonts", "Letra", Themes.fontNames[font]) {
                    val fonts = LinearLayout(this)
                    fonts.orientation = LinearLayout.HORIZONTAL
                    for (i in Themes.fontNames.indices) fonts.addView(chip(Themes.fontNames[i], Themes.typefaceOf(i), font == i) { font = i; render() })
                    content.addView(hscroll("fonts", fonts))
                }
                // [EDITOR-2] texto e iconos DENTRO del tema: «No cambia» deja lo que haya en Ajustes
                fold("extras", "Texto e iconos del tema", extrasSummary()) {
                    content.addView(label("Si eliges un valor, el tema lo pone al aplicarse y viaja al guardarlo, compartirlo o usarlo en el tema automático.", 12f, false, muted))
                    content.addView(label("Tamaño del texto", 13f, true))
                    content.addView(hscroll("xt", extraRow(CastvTextSize.names.map { it.toString() }, txtSz) { txtSz = it }))
                    content.addView(label("Color de los iconos", 13f, true))
                    content.addView(hscroll("xc", extraRow(CastvIconStyle.colorNames.map { it.toString() }, icCol) { icCol = it }))
                    content.addView(label("Tamaño de los iconos", 13f, true))
                    content.addView(hscroll("xs", extraRow(CastvIconStyle.sizeNames.map { it.toString() }, icSz) { icSz = it }))
                }
                // [EDITOR-1] ajustes de aspecto que valen para toda la app (no se guardan dentro del tema): atajos a Ajustes ya filtrados
                fold("more", "Más personalización", "toda la app") {
                    content.addView(label("Estos ajustes no cambian con el tema: valen siempre. Tócalos para abrirlos en Ajustes.", 12f, false, muted))
                    val r1 = LinearLayout(this)
                    r1.orientation = LinearLayout.HORIZONTAL
                    r1.addView(chip("Tamaño del texto", null, false) { openSettings("Tamaño del texto") })
                    r1.addView(chip("Iconos", null, false) { openSettings("iconos") })
                    r1.addView(chip("Barra inferior", null, false) { openSettings("Barra inferior") })
                    content.addView(hscroll("more1", r1))
                    val r2 = LinearLayout(this)
                    r2.orientation = LinearLayout.HORIZONTAL
                    r2.addView(chip("Paneles", null, false) { openSettings("Transparencia") })
                    r2.addView(chip("Filas compactas", null, false) { openSettings("Filas compactas") })
                    r2.addView(chip("Miniaturas anchas", null, false) { openSettings("Miniaturas anchas") })
                    content.addView(hscroll("more2", r2))
                    val r3 = LinearLayout(this)
                    r3.orientation = LinearLayout.HORIZONTAL
                    r3.addView(chip("Mis fondos", null, false) { openSettings("Mis fondos") })
                    r3.addView(chip("Tema por hora", null, false) { openSettings("Tema automático") })
                    r3.addView(chip("Acento diario", null, false) { openSettings("Acento al azar") })
                    content.addView(hscroll("more3", r3))
                }
            }
        }

        buildBottom()
        scroll.post { scroll.scrollTo(0, sy) }
    }

    // ------------------------------------------------------------------ [EDITOR-1] pestañas, secciones plegables, atajos

    private fun drawTabs() {
        tabsBar.removeAllViews()
        val weights = floatArrayOf(0.8f, 1f, 0.8f, 1.35f)
        for (i in tabNames.indices) {
            val sel = tab == i
            val tv = TextView(this)
            tv.text = tabNames[i]
            tv.textSize = Tipo.SECUNDARIO
            tv.isSingleLine = true
            tv.gravity = Gravity.CENTER
            tv.setTextColor(if (sel) uiAccent else muted)
            tv.setTypeface(null, if (sel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            tv.setPadding(dp(4), dp(10), dp(4), dp(10))
            tv.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(if (sel) ColorUtils.setAlphaComponent(uiAccent, 40) else Color.TRANSPARENT)
            }
            tv.setOnClickListener { if (tab != i) { tab = i; scroll.scrollTo(0, 0); render() } }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights[i])
            lp.setMargins(dp(2), 0, dp(2), 0)
            tabsBar.addView(tv, lp)
        }
    }

    /** Sección con título, resumen de una línea y flecha ▾/▸; un toque la pliega o la abre. */
    private fun fold(key: String, title: String, summary: String, body: () -> Unit) {
        val open = !closed.contains(key)
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(0, dp(14), 0, dp(4))
        head.addView(label(title, 14f, true, uiAccent))
        val s = label("  ·  " + summary, 13f, false, muted)
        s.isSingleLine = true
        s.ellipsize = android.text.TextUtils.TruncateAt.END
        head.addView(s, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(label(if (open) "▾" else "▸", 16f, false, muted))
        head.contentDescription = title + ", " + summary + (if (open) ". Toca para plegar" else ". Toca para abrir")
        head.setOnClickListener { if (open) closed.add(key) else closed.remove(key); render() }
        content.addView(head)
        if (open) body()
    }

    // [EDITOR-2]
    private fun extrasSummary(): String {
        if (txtSz < 0 && icCol < 0 && icSz < 0) return "no cambian"
        val parts = ArrayList<String>()
        if (txtSz >= 0) parts.add("texto " + CastvTextSize.names[txtSz.coerceIn(0, CastvTextSize.names.size - 1)].lowercase())
        if (icCol >= 0) parts.add("iconos " + CastvIconStyle.colorNames[icCol.coerceIn(0, CastvIconStyle.colorNames.size - 1)].lowercase())
        if (icSz >= 0) parts.add("de " + CastvIconStyle.sizeNames[icSz.coerceIn(0, CastvIconStyle.sizeNames.size - 1)].lowercase())
        return parts.joinToString(", ")
    }

    private fun extraRow(names: List<String>, cur: Int, set: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(chip("No cambia", null, cur < 0) { set(-1); extrasTouched = true; render() })
        for (i in names.indices) row.addView(chip(names[i], null, cur == i) { set(i); extrasTouched = true; render() })
        return row
    }

    private fun openSettings(q: String) {
        startActivity(Intent(this, SettingsActivity::class.java).putExtra("q", q))
    }

    // [FONDOS-2] «Mi imagen» puede salir de Mis fondos (galería de Ajustes) o de otra imagen del teléfono
    private fun changeImage() {
        val gal = BgImage.gallery(this)
        if (gal.isEmpty()) { pickImg.launch(arrayOf("image/*")); return }
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(8), dp(12), dp(4))
        val hint = label("Toca una imagen de Mis fondos para usarla en este tema.", 13f, false, muted)
        hint.setPadding(0, 0, 0, dp(8))
        root.addView(hint)
        val cols = 3
        val side = (resources.displayMetrics.widthPixels - dp(24 + 48)) / cols
        var row: LinearLayout? = null
        var dlg: AlertDialog? = null
        gal.forEachIndexed { i, f ->
            if (i % cols == 0) {
                row = LinearLayout(this)
                row?.orientation = LinearLayout.HORIZONTAL
                root.addView(row)
            }
            val iv = android.widget.ImageView(this)
            iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            val lp = LinearLayout.LayoutParams(side, side * 4 / 3)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            iv.layoutParams = lp
            val bmp = BgImage.galleryThumb(f)
            if (bmp != null) iv.setImageBitmap(bmp) else iv.setBackgroundColor(Color.DKGRAY)
            iv.setOnClickListener {
                dlg?.dismiss()
                if (BgImage.useGallery(this, f, false)) { src = 8; render() }
                else Toast.makeText(this, "No pude usar esa imagen", Toast.LENGTH_SHORT).show()
            }
            row?.addView(iv)
        }
        val sv = ScrollView(this)
        sv.addView(root)
        dlg = AlertDialog.Builder(this)
            .setTitle("Mis fondos")
            .setView(sv)
            .setPositiveButton("Otra imagen…") { _, _ -> pickImg.launch(arrayOf("image/*")) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun sameAs(pk: Themes.Pack): Boolean =
        pk.mode == mode && pk.accent == accent && pk.bg == bg && pk.shape == shape && pk.font == font && pk.art == draftArt() && hex == 0

    private fun buildBottom() {
        bottom.removeAllViews()
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(button("Aplicar", true) { applyDraft(false) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        row.addView(button("Guardar como mi tema", false) { saveAs() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) })
        bottom.addView(row)
        val o = origin
        if (o != null && Themes.myThemes(this).any { it.name == o }) {
            bottom.addView(button("Actualizar «$o»", false) { updateOrigin(o) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { topMargin = dp(8) })
        }
    }

    private fun saveAs() {
        val n0 = "Mi tema " + (Themes.myThemes(this).size + 1)
        Themes.askName(this, "Nombre de tu tema", n0) { n ->
            val name = if (n.isEmpty()) n0 else n
            if (Themes.addMy(this, Themes.MyTheme(name, mode, accent, bg, shape, font, draftArt(), txtSz, icCol, icSz, hex), {})) {
                origin = name
                render()
            }
        }
    }

    private fun updateOrigin(name: String) {
        val l = Themes.myThemes(this)
        val i = l.indexOfFirst { it.name == name }
        if (i < 0) return
        l[i] = Themes.MyTheme(name, mode, accent, bg, shape, font, draftArt(), txtSz, icCol, icSz, hex)
        Themes.saveMyThemes(this, l)
        Toast.makeText(this, "✓ Actualizado: $name", Toast.LENGTH_SHORT).show()
        render()
    }

    private fun myMenu(t: Themes.MyTheme) {
        AlertDialog.Builder(this)
            .setTitle(t.name)
            .setItems(arrayOf("Compartir (código)", "Compartir completo (archivo)", "Renombrar", "Borrar", "Cancelar")) { _, w ->   // [TEMAS-PAQUETE-1]
                when (w) {
                    0 -> {   // [TEMAS-8c]
                        val i = android.content.Intent(android.content.Intent.ACTION_SEND)
                        i.type = "text/plain"
                        i.putExtra(android.content.Intent.EXTRA_TEXT, Themes.shareText(t))
                        startActivity(android.content.Intent.createChooser(i, "Compartir tema"))
                    }
                    1 -> compartirPaquete(t)   // [TEMAS-PAQUETE-1]
                    2 -> Themes.askName(this, "Nuevo nombre", t.name) { n ->
                        val cur = Themes.myThemes(this)
                        val j = cur.indexOfFirst { it.name == t.name }
                        if (n.isEmpty() || j < 0) return@askName
                        if (n != t.name && cur.any { it.name == n }) {
                            Toast.makeText(this, "Ya hay un tema con ese nombre", Toast.LENGTH_SHORT).show()
                            return@askName
                        }
                        cur[j] = t.withName(n)   // [EDITOR-2] conserva texto e iconos
                        Themes.saveMyThemes(this, cur)
                        if (origin == t.name) origin = n
                        render()
                    }
                    3 -> AlertDialog.Builder(this)
                        .setTitle("¿Borrar «" + t.name + "»?")
                        .setPositiveButton("Borrar") { _, _ ->
                            val cur = Themes.myThemes(this)
                            cur.removeAll { it.name == t.name }
                            Themes.saveMyThemes(this, cur)
                            if (origin == t.name) origin = null
                            render()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                    else -> {}
                }
            }
            .show()
    }

    private fun dimMenu() {
        val vals = intArrayOf(30, 50, 70)
        val names = arrayOf("Poco · 30 %", "Medio · 50 %", "Mucho · 70 %")
        AlertDialog.Builder(this)
            .setTitle("Oscurecer el fondo ilustrado")
            .setSingleChoiceItems(names, vals.indexOf(BgImage.dim(this))) { d, which ->
                BgImage.setDim(this, vals[which])
                d.dismiss()
                render()
            }
            .show()
    }

    /** [TEMAS-8c] Pega el código de un tema (se rellena solo si el portapapeles lo trae) y lo guarda en «Mis temas». */
    private fun importTheme() {
        val clip = try {
            (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()
        } catch (e: Exception) { null }
        val et = android.widget.EditText(this)
        et.hint = "Pega aquí el mensaje con CASTV-TEMA:"
        et.minLines = 3
        et.setTextColor(txt)
        et.setHintTextColor(muted)
        if (clip != null && clip.contains(Themes.SHARE_PREFIX)) et.setText(clip)
        val box = LinearLayout(this)
        box.setPadding(dp(24), dp(8), dp(24), 0)
        box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Importar tema")
            .setView(box)
            .setNeutralButton("Pegar", null)   // [TEMA-IMPORTAR-2] se engancha abajo para que no cierre el diálogo
            .setPositiveButton("Importar") { _, _ ->
                val t = Themes.parseShared(et.text.toString())
                if (t == null) {
                    Toast.makeText(this, "Ese código no es un tema de CASTV", Toast.LENGTH_LONG).show()
                } else {
                    val n = Themes.uniqueName(this, t.name)
                    if (Themes.addMy(this, t.withName(n), {})) {   // [EDITOR-2]
                        origin = n
                        render()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.setOnShowListener {   // [TEMA-IMPORTAR-2] botón «Pegar»: trae lo que haya en el portapapeles
            dlg.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                val c2 = try {
                    (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()
                } catch (e: Exception) { null }
                if (c2.isNullOrBlank()) Toast.makeText(this, "No hay nada para pegar", Toast.LENGTH_SHORT).show()
                else et.setText(c2)
            }
        }
        dlg.show()
    }

    /** [TEMAS-PAQUETE-1] Compartir un tema como archivo; si el tema no usa un arte ilustrado y hay una imagen de fondo propia, se ofrece llevarla dentro. */
    private fun compartirPaquete(t: Themes.MyTheme) {
        if (t.art != 0 || !BgImage.hasFile(this)) { enviarPaquete(t, false); return }
        AlertDialog.Builder(this)
            .setTitle("Compartir «" + t.name + "»")
            .setMessage("¿Incluyo tu imagen de fondo actual? Quien importe el archivo podrá añadirla a sus fondos.")
            .setPositiveButton("Con la imagen") { _, _ -> enviarPaquete(t, true) }
            .setNeutralButton("Solo el tema") { _, _ -> enviarPaquete(t, false) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun enviarPaquete(t: Themes.MyTheme, conImagen: Boolean) {
        Toast.makeText(this, "Preparando el archivo…", Toast.LENGTH_SHORT).show()
        val app = applicationContext
        Thread {
            var f: java.io.File? = null
            var r = -1
            try {
                val dir = java.io.File(app.cacheDir, "share")
                dir.mkdirs()
                val dest = java.io.File(dir, ThemePack.fileName(t))
                r = dest.outputStream().use { ThemePack.write(app, t, conImagen, it) }
                f = dest
            } catch (e: Exception) { DebugLog.err("TEMA PAQUETE preparar", e) }
            val ff = f
            val rr = r
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ff == null || rr < 0) {
                    Toast.makeText(this, "No pude preparar el archivo", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                try {
                    val uri = androidx.core.content.FileProvider.getUriForFile(this, packageName + ".shareprovider", ff)
                    val i = Intent(Intent.ACTION_SEND)
                    i.type = "application/octet-stream"
                    i.putExtra(Intent.EXTRA_STREAM, uri)
                    i.putExtra(Intent.EXTRA_TEXT, "Mi tema de CASTV «" + t.name + "». Para usarlo: CASTV › Ajustes › Interfaz › Tema › Editor › «Importar archivo…».")
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivity(Intent.createChooser(i, "Compartir tema"))
                } catch (e: Exception) {
                    DebugLog.err("TEMA PAQUETE compartir", e)
                    Toast.makeText(this, "No se pudo compartir el archivo", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    /** [TEMAS-PAQUETE-1] Resultado de leer un archivo de tema: si trae imagen, se pregunta antes de tocar nada. */
    private fun paqueteLeido(res: ThemePack.Result) {
        val t = res.tema
        if (t == null) {
            Toast.makeText(this, res.msg, Toast.LENGTH_LONG).show()
            return
        }
        val img = res.imagen
        if (img == null) { terminarImport(res, false); return }
        AlertDialog.Builder(this)
            .setTitle("«" + t.name + "» trae una imagen de fondo")
            .setMessage("Se añade a Mis fondos y se usa con este tema. Tu imagen de fondo actual no se borra: queda en Mis fondos si ya la tenías allí.")
            .setPositiveButton("Añadirla y usarla") { _, _ -> terminarImport(res, true) }
            .setNeutralButton("Solo el tema") { _, _ -> img.delete(); terminarImport(res, false) }
            .setNegativeButton("Cancelar") { _, _ -> img.delete() }
            .setOnCancelListener { img.delete() }
            .show()
    }

    private fun terminarImport(res: ThemePack.Result, usarImagen: Boolean) {
        val t = res.tema ?: return
        val app = applicationContext
        Thread {
            var ok = !usarImagen
            val img = res.imagen
            if (usarImagen && img != null) {
                try {
                    if (BgImage.addToGallery(app, android.net.Uri.fromFile(img))) {
                        val nueva = BgImage.gallery(app).firstOrNull()
                        if (nueva != null && BgImage.useGallery(app, nueva, false)) {
                            BgImage.setDim(app, res.dim)
                            BgImage.setBlur(app, res.blur)
                            ok = true
                        }
                    }
                } catch (e: Exception) { DebugLog.err("TEMA PAQUETE imagen", e) }
            }
            try { img?.delete() } catch (e: Exception) { }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (usarImagen && !ok) Toast.makeText(this, "No pude usar la imagen (¿Mis fondos está lleno?). Se importa solo el tema.", Toast.LENGTH_LONG).show()
                val n = Themes.uniqueName(this, t.name)
                if (Themes.addMy(this, t.withName(n), {})) {
                    if (usarImagen && ok && t.art == 0) src = 8   // el tema usa «mi imagen» (la que acaba de quedar preparada)
                    loadFrom(t.mode, t.accent, t.bg, t.shape, t.font, t.art, n)
                }
            }
        }.start()
    }

    private fun blurMenu() {   // [TEMAS-8b]
        AlertDialog.Builder(this)
            .setTitle("Desenfoque de la imagen")
            .setSingleChoiceItems(BgImage.blurNames, BgImage.blur(this)) { d, which ->
                BgImage.setBlur(this, which)
                d.dismiss()
                render()
            }
            .show()
    }

    // ------------------------------------------------------------------ piezas

    private fun label(t: String, size: Float, bold: Boolean, color: Int = txt): TextView {
        val tv = TextView(this)
        tv.text = t
        tv.textSize = size
        tv.setTextColor(color)
        if (bold) tv.setTypeface(null, android.graphics.Typeface.BOLD)
        tv.setPadding(0, dp(2), 0, dp(2))
        return tv
    }

    private fun section(t: String): TextView {
        val tv = label(t, 14f, true, uiAccent)
        tv.setPadding(0, dp(16), 0, dp(4))
        return tv
    }

    private fun hscroll(key: String, inner: View): HorizontalScrollView {
        val hs = HorizontalScrollView(this)
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(inner)
        hsViews[key] = hs
        val x = hsPos[key] ?: 0
        hs.post { hs.scrollTo(x, 0) }
        return hs
    }

    private fun chip(text: String, tf: android.graphics.Typeface?, selected: Boolean, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = if (selected) "$text  ✓" else text
        tv.textSize = Tipo.SECUNDARIO
        if (tf != null) tv.typeface = tf
        tv.setTextColor(txt)
        tv.setPadding(dp(14), dp(8), dp(14), dp(8))
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(if (selected) ColorUtils.setAlphaComponent(uiAccent, 60) else surface)
            setStroke(dp(if (selected) 2 else 1), if (selected) uiAccent else line)
        }
        tv.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(4), dp(8), dp(4))
        tv.layoutParams = lp
        return tv
    }

    private fun button(text: String, primary: Boolean, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = Tipo.FILA
        tv.setTypeface(null, android.graphics.Typeface.BOLD)
        tv.gravity = Gravity.CENTER
        tv.setTextColor(if (primary) onColor(uiAccent) else txt)
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (primary) setColor(uiAccent) else { setColor(surface); setStroke(dp(1), line) }
        }
        tv.setOnClickListener { onClick() }
        return tv
    }

    private fun onColor(c: Int): Int = if (ColorUtils.calculateLuminance(c) > 0.5) Color.BLACK else Color.WHITE

    private fun placeholder(sign: String): View {
        val tv = TextView(this)
        tv.text = sign
        tv.textSize = Tipo.GRANDE
        tv.gravity = Gravity.CENTER
        tv.setTextColor(muted)
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), line)
        }
        return tv
    }

    /** Tarjeta con vista previa y nombre; [wDp] es el ancho de la vista previa (alto = ancho × 1,78). */
    private fun card(name: String, view: View, selected: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?, wDp: Int = 78): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(4), dp(4), dp(4), dp(4))
        box.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (selected) { setColor(ColorUtils.setAlphaComponent(uiAccent, 40)); setStroke(dp(2), uiAccent) }
        }
        val pw = if (wDp == 78) 70 else wDp - 8
        box.addView(view, LinearLayout.LayoutParams(dp(pw), dp((pw * 1.78f).toInt())))
        val tv = TextView(this)
        tv.text = name
        tv.textSize = Tipo.METADATO
        tv.maxLines = 2
        tv.gravity = Gravity.CENTER
        tv.setTextColor(if (selected) txt else muted)
        tv.setPadding(0, dp(3), 0, 0)
        box.addView(tv, LinearLayout.LayoutParams(dp(pw), ViewGroup.LayoutParams.WRAP_CONTENT))
        box.setOnClickListener { onClick() }
        if (onLong != null) box.setOnLongClickListener { onLong(); true }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(2), dp(8), dp(2))
        box.layoutParams = lp
        return box
    }

    /** [TEMA-VISTA-2] La vista previa casi a pantalla completa en un diálogo; tocarla o «Cerrar» lo cierra. */
    private fun showBigPreview() {
        val cfg = resources.configuration
        val wDp = minOf(cfg.screenWidthDp - 48, ((cfg.screenHeightDp - 190) / 1.78f).toInt()).coerceAtLeast(160)
        val hDp = (wDp * 1.78f).toInt()
        val holder = FrameLayout(this)
        holder.setPadding(dp(16), dp(16), dp(16), dp(8))
        val big = miniPhone(mode, accent, bg, shape, font, draftArt(), src == 8, wDp)
        holder.addView(big, FrameLayout.LayoutParams(dp(wDp), dp(hDp), Gravity.CENTER_HORIZONTAL))
        val dlg = AlertDialog.Builder(this).setView(holder).setPositiveButton("Cerrar", null).create()
        holder.setOnClickListener { dlg.dismiss() }
        big.setOnClickListener { dlg.dismiss() }
        dlg.show()
    }

    /** Mini teléfono: fondo (color, arte o imagen), barra, tres filas, botón, reproductor y barra de abajo. */
    private fun miniPhone(m: Int, a: Int, b: Int, sh: Int, f: Int, art: Int, img: Boolean, wDp: Int): View {
        val p = preview(m, a, b)
        val k = wDp / 120f
        val d = resources.displayMetrics.density
        fun px(v: Float): Int = (v * k * d).toInt().coerceAtLeast(1)
        fun size(tv: TextView, v: Float) { tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, v * k) }
        val tf = Themes.typefaceOf(f)
        val r = Themes.shapeRadius(sh)

        val frame = FrameLayout(this)
        frame.background = GradientDrawable().apply {
            setColor(p.bg)
            cornerRadius = px(10f).toFloat()
            setStroke(px(1.5f), p.stroke)
        }
        frame.clipToOutline = true
        val layer: android.graphics.drawable.Drawable? = when {
            art in 1..ThemeArt.COUNT -> BgImage.artDrawable(this, art, p.dark)
            img -> BgImage.drawable(this, p.dark)
            else -> null
        }
        if (layer != null) {
            val v = View(this)
            v.background = layer
            frame.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val bar = TextView(this)
        bar.text = "CASTV"
        size(bar, 8f)
        bar.typeface = tf
        bar.setTextColor(p.accent)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(px(7f), 0, 0, 0)
        bar.setBackgroundColor(p.nav)
        col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(20f)))

        for (i in 0 until 3) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(px(4f), px(3f), px(4f), px(3f))
            row.background = GradientDrawable().apply { setColor(p.surface); cornerRadius = px(r * 0.45f).toFloat() }
            val th = View(this)
            th.background = GradientDrawable().apply { setColor(p.surface2); cornerRadius = px(r * 0.35f).toFloat() }
            row.addView(th, LinearLayout.LayoutParams(px(16f), px(16f)))
            val tx = LinearLayout(this)
            tx.orientation = LinearLayout.VERTICAL
            tx.setPadding(px(4f), 0, 0, 0)
            val b1 = View(this)
            b1.setBackgroundColor(ColorUtils.setAlphaComponent(p.text, 200))
            tx.addView(b1, LinearLayout.LayoutParams(px(38f - i * 6f), px(3f)))
            val b2 = View(this)
            b2.setBackgroundColor(ColorUtils.setAlphaComponent(p.muted, 200))
            val l2 = LinearLayout.LayoutParams(px(26f), px(2.5f))
            l2.topMargin = px(3f)
            tx.addView(b2, l2)
            row.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (i == 0) {
                val dotv = View(this)
                dotv.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.accent) }
                row.addView(dotv, LinearLayout.LayoutParams(px(7f), px(7f)))
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(px(5f), px(4f), px(5f), 0)
            col.addView(row, lp)
        }

        val btn = TextView(this)
        btn.text = "Aa  ▶"
        size(btn, 9f)
        btn.typeface = tf
        btn.gravity = Gravity.CENTER
        btn.setTextColor(onColor(p.accent))
        btn.background = GradientDrawable().apply { setColor(p.accent); cornerRadius = px(r * 0.6f).toFloat() }
        val blp = LinearLayout.LayoutParams(px(52f), px(17f))
        blp.setMargins(px(7f), px(8f), 0, 0)
        col.addView(btn, blp)

        val spacer = View(this)
        col.addView(spacer, LinearLayout.LayoutParams(1, 0, 1f))

        val player = LinearLayout(this)
        player.orientation = LinearLayout.HORIZONTAL
        player.gravity = Gravity.CENTER_VERTICAL
        player.setPadding(px(5f), 0, px(5f), 0)
        player.background = GradientDrawable().apply { setColor(p.surface2); cornerRadius = px(r * 0.4f).toFloat() }
        val pb = View(this)
        pb.setBackgroundColor(ColorUtils.setAlphaComponent(p.text, 200))
        player.addView(pb, LinearLayout.LayoutParams(0, px(3f), 1f))
        val pd = View(this)
        pd.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(p.accent) }
        val plp = LinearLayout.LayoutParams(px(10f), px(10f))
        plp.leftMargin = px(5f)
        player.addView(pd, plp)
        val pl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(20f))
        pl.setMargins(px(5f), 0, px(5f), px(4f))
        col.addView(player, pl)

        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.gravity = Gravity.CENTER
        nav.setBackgroundColor(p.nav)
        for (i in 0 until 4) {
            val nd = View(this)
            nd.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (i == 0) p.accent else p.muted) }
            val nlp = LinearLayout.LayoutParams(px(6f), px(6f))
            nlp.setMargins(px(7f), 0, px(7f), 0)
            nav.addView(nd, nlp)
        }
        col.addView(nav, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(20f)))

        frame.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return frame
    }
}
