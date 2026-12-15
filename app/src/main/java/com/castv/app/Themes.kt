package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.util.TypedValue
import android.view.ViewGroup
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * [TEMAS-1] Colores de acento: la lista, el estilo de cada uno y el selector con bolitas de color.
 * Los números 0 a 3 son los de siempre (Cian, Verde, Naranja, Morado); los nuevos siguen del 4 al 9.
 * El color se guarda en la clave `accent` de las preferencias `castv`.
 *
 * [TEMAS-2] Fondos del modo oscuro: Medianoche (el de siempre), AMOLED, Pizarra, Bosque y Vino.
 * Se guarda en la clave `bgstyle` de `castv`. En modo claro no se aplica. Las pantallas leen los
 * colores de fondo con los atributos castvBg, castvSurface, castvSurface2, castvNav y castvStroke.
 */
object Themes {
    /** [TEMAS-8a] Los 10 acentos de siempre (0 a 9); del 10 al 137 sigue [AccentPalette]. */
    const val BASE_COUNT = 10

    val names: Array<String> = arrayOf(
        "Cian", "Verde", "Naranja", "Morado",
        "Rosa", "Rojo Quisqueya", "Azul", "Dorado", "Menta", "Índigo"
    ) + AccentPalette.names

    private val overlays = intArrayOf(
        R.style.AccentOverlayCyan, R.style.AccentOverlayGreen,
        R.style.AccentOverlayOrange, R.style.AccentOverlayPurple,
        R.style.AccentOverlayPink, R.style.AccentOverlayRed,
        R.style.AccentOverlayBlue, R.style.AccentOverlayGold,
        R.style.AccentOverlayMint, R.style.AccentOverlayIndigo
    ) + AccentPalette.styles

    private val swatches = intArrayOf(
        R.color.accent_cyan, R.color.accent_green,
        R.color.accent_orange, R.color.accent_purple,
        R.color.accent_pink, R.color.accent_red,
        R.color.accent_blue, R.color.accent_gold,
        R.color.accent_mint, R.color.accent_indigo
    ) + AccentPalette.colors

    val bgNames = arrayOf(
        "Medianoche", "AMOLED (negro)", "Pizarra", "Bosque", "Vino",
        "Papel (modo claro)", "Neón", "Cassette", "Quisqueya",   // [TEMAS-3b]
        "Sakura (modo claro)", "Tokio", "Acero", "Kawaii (modo claro)"   // [TEMAS-5]
    )

    /** [TEMAS-3b] Papel es el único fondo para modo claro; el resto, para modo oscuro. */
    const val PAPER_BG = 5

    /** [TEMAS-5] Fondos pensados para modo claro: Papel (5), Sakura (9) y Kawaii (12). */
    private val lightBgs = setOf(5, 9, 12)

    // 0 = Medianoche: no lleva estilo propio (usa los colores de values-night)
    private val bgOverlays = intArrayOf(
        0, R.style.BgOverlayAmoled, R.style.BgOverlaySlate,
        R.style.BgOverlayForest, R.style.BgOverlayWine,
        R.style.BgOverlayPaper, R.style.BgOverlayNeon, R.style.BgOverlayCassette, R.style.BgOverlayQuisqueya,
        R.style.BgOverlaySakura, R.style.BgOverlayTokio, R.style.BgOverlayAcero, R.style.BgOverlayKawaii
    )

    private val bgSwatches = intArrayOf(
        R.color.bgs_midnight_surface, R.color.bgs_amoled_surface, R.color.bgs_slate_surface,
        R.color.bgs_forest_surface, R.color.bgs_wine_surface,
        R.color.bgs_paper_surface, R.color.bgs_neon_surface, R.color.bgs_cassette_surface, R.color.bgs_quisqueya_surface,
        R.color.bgs_sakura_surface, R.color.bgs_tokio_surface, R.color.bgs_acero_surface, R.color.bgs_kawaii_surface
    )

    // [FONDO-PANEL-1] Transparencia de los paneles cuando hay imagen o arte de fondo (clave `bgpanel`)
    val panelNames = arrayOf("Poca (paneles casi sólidos)", "Media", "Mucha (se ve más el fondo)")
    private val panelOverlays = intArrayOf(R.style.PanelOverlay0, R.style.PanelOverlay1, R.style.PanelOverlay2)

    // [TEMAS-3a] Forma y letra. 0 = la de siempre (sin estilo). Claves `shape` y `font` en `castv`.
    // [EDITOR-3] 4 formas más al final (los índices 0 a 2 no cambian: los temas y códigos de antes siguen valiendo)
    val shapeNames = arrayOf("Redondeada (la de siempre)", "Cuadrada", "Píldora", "Suave", "Muy redondeada", "Recta", "Mixta")
    private val shapeOverlays = intArrayOf(
        0, R.style.ShapeOverlaySquare, R.style.ShapeOverlayPill,
        R.style.ShapeOverlaySoft, R.style.ShapeOverlayRound, R.style.ShapeOverlayFlat, R.style.ShapeOverlayMixed
    )
    val fontNames = arrayOf("Normal", "Serif", "Monoespaciada", "Condensada", "Divertida")
    private val fontOverlays = intArrayOf(
        0, R.style.FontOverlaySerif, R.style.FontOverlayMono, R.style.FontOverlayCondensed, R.style.FontOverlayCasual
    )

    fun savedShape(a: Context): Int {
        val v = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("shape", 0)
        return if (v in shapeNames.indices) v else 0
    }

    fun savedFont(a: Context): Int {
        val v = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("font", 0)
        return if (v in fontNames.indices) v else 0
    }

    /** Un solo número con forma y letra, para que MainActivity sepa si cambiaron en Ajustes. */
    fun styleKey(a: Context): Int = (BgImage.stamp(a) * 100 + savedShape(a) * 10 + savedFont(a)) xor exactHex(a)   // [FONDO-IMG-1] la imagen también cuenta; [TEMAS-8a-2] el hex exacto también

    /** [TEMAS-3b] ¿Este fondo se pinta con el modo actual? (Papel en claro; los demás en oscuro; 0 = el de siempre.) */
    fun bgApplies(c: Context, b: Int): Boolean =
        b != 0 && (if (b in lightBgs) !isNight(c) else isNight(c))

    /** Aviso para Ajustes cuando el fondo elegido no se ve con el modo actual. */
    fun bgNote(c: Context): String {
        val b = savedBg(c)
        if (b == 0 || bgApplies(c, b)) return ""
        return if (b in lightBgs) " · solo en modo claro" else " · solo en modo oscuro"
    }

    fun isNight(c: Context): Boolean =
        (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** Color que tiene ahora un atributo del tema (castvBg, castvSurface...). */
    fun color(c: Context, attr: Int): Int {
        val tv = TypedValue()
        c.theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    /** Fondo guardado (un valor fuera de rango vuelve a Medianoche). */
    fun savedBg(a: Context): Int {
        val v = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("bgstyle", 0)
        return if (v in bgNames.indices) v else 0
    }

    // ---------------------------------------------------------------- [TEMAS-8a-2] Acento exacto (hex)
    // El tema solo puede traer los colores de la paleta compilada; el hex exacto se guarda aparte (clave `accent_hex` en
    // `castv`, 0 = ninguno) y lo leen todas las pantallas que pintan por código con [accentNow]. El número de acento
    // (`accent`) sigue guardando el color MÁS CERCANO, que es el que ven los dibujos y layouts XML.
    fun exactHex(a: Context): Int = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("accent_hex", 0)

    /** Acento que se pinta ahora: el hex exacto si hay uno, si no el del tema. */
    fun accentNow(c: Context): Int {
        val h = exactHex(c)
        return if (h != 0) h or 0xFF000000.toInt() else color(c, R.attr.castvAccent)
    }

    /**
     * [TEMAS-8j] Pinta con el color exacto la capa `castvAccentLayer` de un dibujo XML (raya del mini reproductor,
     * barra de la pista que suena, subrayado de pestañas, botón ▶ redondo). Devuelve true si había esa capa.
     * Toca solo una copia propia del dibujo (`mutate`), no la de los demás.
     */
    fun tintAccentLayer(d: Drawable?, color: Int): Boolean {
        val layers = d?.mutate() as? LayerDrawable ?: return false
        val g = layers.findDrawableByLayerId(R.id.castvAccentLayer) as? GradientDrawable ?: return false
        g.setColor(color)
        return true
    }

    /** [TEMAS-8j] Pone un fondo de la paleta; con un hex exacto elegido, su capa de acento va con ese color. */
    fun setBg(v: View, res: Int) {
        if (exactHex(v.context) == 0) { v.setBackgroundResource(res); return }
        val d = ContextCompat.getDrawable(v.context, res)
        if (d == null) { v.setBackgroundResource(res); return }
        tintAccentLayer(d, accentNow(v.context))
        v.background = d
    }

    /** [TEMAS-8j] Pinta con el hex exacto el fondo ya puesto de una vista (si tiene la capa de acento). */
    fun tintBackground(v: View, color: Int): Boolean {
        val bg = v.background ?: return false
        if (!tintAccentLayer(bg, color)) return false
        v.background = bg
        return true
    }

    private var exactMode = false   // pickIndex ofrece «Usar este color exacto» solo cuando lo abre [pick]
    private var lastExact = 0       // lo deja el botón «exacto» justo antes de cerrar el selector

    /** Acento guardado (un valor fuera de rango vuelve al Cian). */
    fun saved(a: Activity): Int {
        val v = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("accent", 0)
        return if (v in names.indices) v else 0
    }

    /**
     * Aplica el acento y el fondo guardados al tema de la pantalla (llamar en onCreate, después de
     * super.onCreate). Con [paintWindow] en false (reproductor de video) no toca la ventana.
     */
    fun apply(a: Activity, paintWindow: Boolean = true) {
        a.theme.applyStyle(overlays[saved(a)], true)
        val sh = savedShape(a)   // [TEMAS-3a]
        if (sh != 0) a.theme.applyStyle(shapeOverlays[sh], true)
        val fo = savedFont(a)
        if (fo != 0) a.theme.applyStyle(fontOverlays[fo], true)
        val bgImg = if (paintWindow) BgImage.windowDrawable(a) else null   // [FONDO-IMG-1]
        if (bgImg != null) {
            a.theme.applyStyle(R.style.BgImageOverlay, true)
            a.theme.applyStyle(panelOverlays[BgImage.panel(a)], true)   // [FONDO-PANEL-1] paneles translucidos
        }
        val b = savedBg(a)
        if (bgApplies(a, b)) {   // [TEMAS-2] Medianoche = sin cambios; en modo claro no se usa
            a.theme.applyStyle(bgOverlays[b], true)
            if (paintWindow) {
                a.window.setBackgroundDrawable(ColorDrawable(color(a, R.attr.castvBg)))
                a.window.statusBarColor = color(a, R.attr.castvBg)
                a.window.navigationBarColor = color(a, R.attr.castvSurface)
            }
        }
        if (bgImg != null) a.window.setBackgroundDrawable(bgImg)   // [FONDO-IMG-1]
    }

    // ------------------------------------------------------------------ [TEMAS-3b] Temas
    /** Un tema = modo + acento + fondo + forma + letra. Los tres últimos números son colores solo para la vista previa. */
    class Pack(
        val name: String, val desc: String,
        val mode: Int, val accent: Int, val bg: Int, val shape: Int, val font: Int,
        val pBg: Int, val pAccent: Int,
        val kind: Int = 0,   // [TEMAS-6] 0 = de fábrica, 1 = mío, 2 = fila «Guardar el tema de ahora»
        val art: Int = 0   // [FONDO-ARTE-1] 0 = sin arte; 1 a 7 = ver ThemeArt
    )

    val packs = listOf(
        Pack("CASTV", "El de siempre: azul noche y cian", 2, 0, 0, 0, 0, 0xFF0B0F14.toInt(), 0xFF22D3EE.toInt()),
        Pack("Cine", "Negro total, dorado y letra serif", 2, 7, 1, 1, 1, 0xFF000000.toInt(), 0xFFE5B93C.toInt()),
        Pack("Neón", "Morado oscuro, rosa y esquinas de píldora", 2, 4, 6, 2, 3, 0xFF0D0620.toInt(), 0xFFF472B6.toInt()),
        Pack("Cassette", "Marrón oscuro, naranja y letra de máquina", 2, 2, 7, 1, 2, 0xFF1A120B.toInt(), 0xFFFB923C.toInt()),
        Pack("Papel", "Claro y cálido, tinta índigo y serif", 1, 9, 5, 0, 1, 0xFFF5EFE0.toInt(), 0xFF4F46E5.toInt()),
        Pack("Quisqueya", "Azul marino y rojo", 2, 5, 8, 0, 0, 0xFF0A1226.toInt(), 0xFFEF4444.toInt()),
        // [TEMAS-5] Estilo anime (solo colores, formas y letra; sin personajes ni marcas)
        Pack("Sakura", "🌸 Claro, rosa de cerezo y esquinas de píldora", 1, 4, 9, 2, 0, 0xFFFFF1F5.toInt(), 0xFFDB2777.toInt(), 0, art = 1),
        Pack("Neo Tokio", "🌃 Noche de ciudad, cian y letra condensada", 2, 0, 10, 1, 3, 0xFF070A1F.toInt(), 0xFF22D3EE.toInt(), 0, art = 2),
        Pack("Shonen", "⚡ Pizarra oscura, naranja de energía y esquinas rectas", 2, 2, 2, 1, 3, 0xFF16181D.toInt(), 0xFFFB923C.toInt(), 0, art = 3),
        Pack("Mecha", "🤖 Acero oscuro, rojo y letra de consola", 2, 5, 11, 1, 2, 0xFF101417.toInt(), 0xFFEF4444.toInt(), 0, art = 4),
        Pack("Kawaii", "🍬 Claro lavanda, morado y letra divertida", 1, 3, 12, 2, 4, 0xFFF5F0FF.toInt(), 0xFF7C3AED.toInt(), 0, art = 5),
        Pack("Samurái", "⚔️ Vino oscuro, rojo y serif", 2, 5, 4, 1, 1, 0xFF140A10.toInt(), 0xFFEF4444.toInt(), 0, art = 6),
        Pack("Espíritu del bosque", "🍃 Bosque oscuro, menta y esquinas suaves", 2, 8, 3, 0, 0, 0xFF0A130F.toInt(), 0xFF2DD4BF.toInt(), 0, art = 7)
    )

    fun savedMode(a: Context): Int = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("theme", 2)

    private fun matches(a: Context, p: Pack): Boolean =
        savedMode(a) == p.mode && a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("accent", 0) == p.accent &&
            savedBg(a) == p.bg && savedShape(a) == p.shape && savedFont(a) == p.font && savedArt(a) == p.art

    /** Nombre del tema que coincide con lo guardado, o «Personalizado» si se retocó algo a mano. */
    fun packLabel(a: Context): String =
        packs.firstOrNull { matches(a, it) }?.name
            ?: myThemes(a).firstOrNull { matchesMy(a, it) }?.name
            ?: "Personalizado"

    fun typefaceOf(font: Int): Typeface = when (font) {
        1 -> Typeface.SERIF
        2 -> Typeface.MONOSPACE
        3 -> Typeface.create("sans-serif-condensed", Typeface.NORMAL)
        4 -> Typeface.create("casual", Typeface.NORMAL)
        else -> Typeface.DEFAULT
    }

    // ------------------------------------------------------------------ [TEMAS-6] Mis temas
    class MyTheme(
        val name: String, val mode: Int, val accent: Int, val bg: Int, val shape: Int, val font: Int, val art: Int = 0,
        // [EDITOR-2] ajustes que el tema puede llevar dentro; -1 = «no cambia» (se queda lo que haya en Ajustes)
        val txtSize: Int = -1, val iconColor: Int = -1, val iconSize: Int = -1,
        // [TEMAS-9] acento exacto (ARGB); 0 = ninguno, se queda el color de la paleta
        val hex: Int = 0
    ) {
        fun withName(n: String) = MyTheme(n, mode, accent, bg, shape, font, art, txtSize, iconColor, iconSize, hex)
    }

    /** [EDITOR-2] Un valor de texto/iconos válido (0 hasta n-1) o -1. */
    fun okExtra(v: Int, n: Int): Int = if (v in 0 until n) v else -1

    /** [TEMAS-9] Un acento exacto válido (con opacidad total) o 0. */
    fun okHex(v: Int): Int = if (v == 0) 0 else v or 0xFF000000.toInt()

    private fun myPrefs(a: Context) = a.getSharedPreferences("castv_themes", Context.MODE_PRIVATE)

    fun myThemes(a: Context): MutableList<MyTheme> {
        val out = ArrayList<MyTheme>()
        try {
            val arr = org.json.JSONArray(myPrefs(a).getString("list", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(MyTheme(
                    o.optString("name", "Mi tema"), o.optInt("mode", 2).coerceIn(0, 2),
                    o.optInt("accent", 0), o.optInt("bg", 0), o.optInt("shape", 0), o.optInt("font", 0),
                    o.optInt("art", 0).coerceIn(0, ThemeArt.COUNT),
                    okExtra(o.optInt("ts", -1), CastvTextSize.names.size),   // [EDITOR-2]
                    okExtra(o.optInt("ic", -1), CastvIconStyle.colorNames.size),
                    okExtra(o.optInt("is", -1), CastvIconStyle.sizeNames.size),
                    okHex(o.optInt("hx", 0))   // [TEMAS-9]
                ))
            }
        } catch (e: Exception) {
            // lista dañada: se ignora y se empieza vacía
        }
        return out
    }

    fun saveMyThemes(a: Context, l: List<MyTheme>) {
        val arr = org.json.JSONArray()
        for (t in l) {
            val jo = org.json.JSONObject()
                .put("name", t.name).put("mode", t.mode).put("accent", t.accent)
                .put("bg", t.bg).put("shape", t.shape).put("font", t.font).put("art", t.art)
            if (t.txtSize >= 0) jo.put("ts", t.txtSize)   // [EDITOR-2]
            if (t.iconColor >= 0) jo.put("ic", t.iconColor)
            if (t.iconSize >= 0) jo.put("is", t.iconSize)
            if (t.hex != 0) jo.put("hx", t.hex)   // [TEMAS-9]
            arr.put(jo)
        }
        myPrefs(a).edit().putString("list", arr.toString()).apply()
    }

    private fun currentAsMy(a: Context, name: String): MyTheme {
        val sp = a.getSharedPreferences("castv", Context.MODE_PRIVATE)
        // [TEMAS-9] el tema de ahora lleva también texto, iconos y acento exacto (-1 = nunca se tocó)
        fun extra(k: String, n: Int): Int = if (sp.contains(k)) okExtra(sp.getInt(k, -1), n) else -1
        return MyTheme(
            name, savedMode(a), sp.getInt("accent", 0), savedBg(a), savedShape(a), savedFont(a), savedArt(a),
            extra("text_size", CastvTextSize.names.size), extra("icon_color", CastvIconStyle.colorNames.size),
            extra("icon_size", CastvIconStyle.sizeNames.size), exactHex(a)
        )
    }

    private fun matchesMy(a: Context, t: MyTheme): Boolean =
        savedMode(a) == t.mode && a.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("accent", 0) == t.accent &&
            savedBg(a) == t.bg && savedShape(a) == t.shape && savedFont(a) == t.font && savedArt(a) == t.art &&
            exactHex(a) == t.hex   // [TEMAS-9]

    // ------------------------------------------------------------------ [TEMAS-8c] Compartir e importar
    const val SHARE_PREFIX = "CASTV-TEMA:"

    /** Código de un tema propio: `CASTV-TEMA:` + JSON corto (sin la imagen de fondo). */
    fun shareCode(t: MyTheme): String {
        val jo = org.json.JSONObject()
            .put("n", t.name).put("m", t.mode).put("a", t.accent).put("b", t.bg)
            .put("s", t.shape).put("f", t.font).put("r", t.art)
        if (t.txtSize >= 0) jo.put("ts", t.txtSize)   // [EDITOR-2] los temas de antes siguen importándose igual
        if (t.iconColor >= 0) jo.put("ic", t.iconColor)
        if (t.iconSize >= 0) jo.put("is", t.iconSize)
        if (t.hex != 0) jo.put("hx", t.hex)   // [TEMAS-9]
        return SHARE_PREFIX + jo.toString()
    }

    /** Mensaje para la hoja de compartir: una línea de explicación y el código. */
    fun shareText(t: MyTheme): String =
        "Mi tema de CASTV «" + t.name + "» (sin imagen de fondo). Para usarlo: CASTV › Ajustes › Interfaz › Tema › " +
            "«Importar tema…» y pega todo este mensaje.\n" + shareCode(t)

    /** Lee un código de tema pegado (con o sin texto alrededor). Null si no es un tema válido: se valida todo antes de guardar. */
    fun parseShared(text: String): MyTheme? {
        val i = text.indexOf(SHARE_PREFIX)
        if (i < 0) return null
        return try {
            val o = org.json.JSONObject(text.substring(i + SHARE_PREFIX.length).trim())
            val mode = o.getInt("m"); val acc = o.getInt("a"); val bg = o.getInt("b")
            val sh = o.getInt("s"); val fo = o.getInt("f"); val art = o.getInt("r")
            if (mode !in 0..2 || acc !in names.indices || bg !in bgNames.indices ||
                sh !in shapeNames.indices || fo !in fontNames.indices || art !in 0..ThemeArt.COUNT) return null
            val name = o.optString("n", "").filter { !it.isISOControl() }.trim().take(24).ifEmpty { "Tema importado" }
            MyTheme(name, mode, acc, bg, sh, fo, art,
                okExtra(o.optInt("ts", -1), CastvTextSize.names.size),   // [EDITOR-2]
                okExtra(o.optInt("ic", -1), CastvIconStyle.colorNames.size),
                okExtra(o.optInt("is", -1), CastvIconStyle.sizeNames.size),
                okHex(o.optInt("hx", 0)))   // [TEMAS-9]
        } catch (e: Exception) { null }
    }

    /** Un nombre que no pise ningún tema propio: «Nombre», «Nombre (2)», «Nombre (3)»… */
    fun uniqueName(a: Context, name: String): String {
        val used = myThemes(a).map { it.name }.toSet()
        if (name !in used) return name
        var n = 2
        while (name.take(19) + " (" + n + ")" in used) n++
        return name.take(19) + " (" + n + ")"
    }

    // ------------------------------------------------------------------ [TEMAS-8d] Tema automático por hora
    // Claves en `castv`: auto_on, auto_day y auto_night (nombre del tema), auto_from (inicio del día) y auto_to (inicio de la noche), en minutos.
    private fun autoPrefs(a: Context) = a.getSharedPreferences("castv", Context.MODE_PRIVATE)
    fun autoOn(a: Context): Boolean = autoPrefs(a).getBoolean("auto_on", false)
    fun setAutoOn(a: Context, on: Boolean) { autoPrefs(a).edit().putBoolean("auto_on", on).apply() }
    fun autoDay(a: Context): String = autoPrefs(a).getString("auto_day", "") ?: ""
    fun autoNight(a: Context): String = autoPrefs(a).getString("auto_night", "") ?: ""
    fun setAutoDay(a: Context, n: String) { autoPrefs(a).edit().putString("auto_day", n).apply() }
    fun setAutoNight(a: Context, n: String) { autoPrefs(a).edit().putString("auto_night", n).apply() }
    fun autoFrom(a: Context): Int = autoPrefs(a).getInt("auto_from", 7 * 60).coerceIn(0, 1439)
    fun autoTo(a: Context): Int = autoPrefs(a).getInt("auto_to", 20 * 60).coerceIn(0, 1439)
    fun setAutoFrom(a: Context, m: Int) { autoPrefs(a).edit().putInt("auto_from", m.coerceIn(0, 1439)).apply() }
    fun setAutoTo(a: Context, m: Int) { autoPrefs(a).edit().putInt("auto_to", m.coerceIn(0, 1439)).apply() }
    fun clock(m: Int): String = String.format("%02d:%02d", m / 60, m % 60)

    /** Nombres que se pueden elegir: primero «Mis temas», luego los de fábrica. */
    fun autoChoices(a: Context): List<String> = myThemes(a).map { it.name } + packs.map { it.name }

    private fun lookupTheme(a: Context, name: String): MyTheme? =
        myThemes(a).firstOrNull { it.name == name }
            ?: packs.firstOrNull { it.name == name }?.let { MyTheme(it.name, it.mode, it.accent, it.bg, it.shape, it.font, it.art) }

    fun isDayNow(a: Context): Boolean {
        val c = java.util.Calendar.getInstance()
        val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        val f = autoFrom(a)
        val t = autoTo(a)
        return if (f < t) now in f until t else (now >= f || now < t)
    }

    /**
     * Si el tema automático está encendido, pone el tema de día o de noche según la hora. Devuelve true si
     * cambió algo (quien llama vuelve a dibujar la pantalla). Se llama al abrir y al volver a la app; sin servicio ni alarma.
     */
    fun autoTick(a: Context): Boolean {
        if (!autoOn(a)) return false
        val name = if (isDayNow(a)) autoDay(a) else autoNight(a)
        if (name.isEmpty()) return false
        val base = lookupTheme(a, name) ?: return false
        // [TEMAS-8f] con «acento al azar cada día» encendido, el tema de día o de noche no pisa el acento del día
        val acc = if (dailyOn(a)) autoPrefs(a).getInt("accent", 0) else base.accent
        val t = MyTheme(base.name, base.mode, acc, base.bg, base.shape, base.font, base.art, base.txtSize, base.iconColor, base.iconSize,
            if (dailyOn(a)) 0 else base.hex)   // [TEMAS-9] con el acento diario encendido no hay hex
        if (matchesMy(a, t)) return false
        applyValues(a, t.mode, t.accent, t.bg, t.shape, t.font, t.art, t.txtSize, t.iconColor, t.iconSize, t.hex)   // [EDITOR-2] [TEMAS-9]
        return true
    }

    // ------------------------------------------------------------------ [TEMAS-8g] Mis colores (hasta 12 acentos favoritos)
    // Clave `acc_favs` en `castv`: números de acento separados por comas.
    fun favAccents(a: Context): List<Int> =
        (autoPrefs(a).getString("acc_favs", "") ?: "").split(",").mapNotNull { it.trim().toIntOrNull() }
            .filter { it in names.indices }.distinct()

    private fun saveFavAccents(a: Context, l: List<Int>) { autoPrefs(a).edit().putString("acc_favs", l.joinToString(",")).apply() }

    /** false si ya estaba o si ya hay 12. */
    fun addFavAccent(a: Context, i: Int): Boolean {
        val l = favAccents(a).toMutableList()
        if (i in l || l.size >= 12) return false
        l.add(i)
        saveFavAccents(a, l)
        return true
    }

    fun removeFavAccent(a: Context, i: Int) { saveFavAccents(a, favAccents(a).filter { it != i }) }

    // ------------------------------------------------------------------ [TEMAS-8f] Acento al azar cada día
    // Claves en `castv`: acc_daily (encendido) y acc_daily_day (año*1000 + día del año del último sorteo).
    fun dailyOn(a: Context): Boolean = autoPrefs(a).getBoolean("acc_daily", false)

    fun setDailyOn(a: Context, on: Boolean) {
        autoPrefs(a).edit().putBoolean("acc_daily", on).putInt("acc_daily_day", 0).apply()   // 0 = sortear en cuanto se pueda
    }

    /** Si está encendido y hoy no se ha sorteado, elige un acento de la paleta legible con el modo actual. true si cambió. */
    fun dailyAccentTick(a: Context): Boolean {
        if (!dailyOn(a)) return false
        val c = java.util.Calendar.getInstance()
        val today = c.get(java.util.Calendar.YEAR) * 1000 + c.get(java.util.Calendar.DAY_OF_YEAR)
        if (autoPrefs(a).getInt("acc_daily_day", 0) == today) return false
        // De noche leen bien los matices vivo, suave y claro; de día, vivo, profundo y apagado (nunca grises)
        val tones = if (isNight(a)) intArrayOf(0, 1, 4) else intArrayOf(0, 2, 3)
        val tone = tones[kotlin.random.Random.nextInt(tones.size)]
        val idx = BASE_COUNT + tone * AccentPalette.HUES + kotlin.random.Random.nextInt(AccentPalette.HUES)
        autoPrefs(a).edit().putInt("accent", idx).remove("accent_hex").putInt("acc_daily_day", today).apply()   // [TEMAS-8a-2] el sorteo manda
        return true
    }

    fun applyValues(a: Context, mode: Int, accent: Int, bg: Int, shape: Int, font: Int, art: Int = 0,
                    txtSize: Int = -1, iconColor: Int = -1, iconSize: Int = -1, hex: Int = 0) {   // [EDITOR-2] -1 = no tocar el ajuste; [TEMAS-9] hex 0 = sin acento exacto
        val ed = a.getSharedPreferences("castv", Context.MODE_PRIVATE).edit()
            .putInt("theme", mode).putInt("accent", accent).remove("accent_hex").putInt("bgstyle", bg)   // [TEMAS-8a-2] un tema usa el acento de la paleta
            .putInt("shape", shape).putInt("font", font).putInt("bgart", art.coerceIn(0, ThemeArt.COUNT))
        if (hex != 0) ed.putInt("accent_hex", okHex(hex))   // [TEMAS-9] va después del remove de arriba
        if (txtSize >= 0) ed.putInt("text_size", okExtra(txtSize, CastvTextSize.names.size).coerceAtLeast(0))
        if (iconColor >= 0) ed.putInt("icon_color", okExtra(iconColor, CastvIconStyle.colorNames.size).coerceAtLeast(0))
        if (iconSize >= 0) ed.putInt("icon_size", okExtra(iconSize, CastvIconStyle.sizeNames.size).coerceAtLeast(0))
        ed.apply()
    }

    // ------------------------------------------------------------------ [TEMAS-7] Editor de temas
    /** Arte del tema guardado (0 = ninguno). */
    fun savedArt(a: Context): Int = BgImage.artId(a)

    /** Nombre del tema propio que coincide con lo guardado, o null. */
    fun myMatching(a: Context): String? = myThemes(a).firstOrNull { matchesMy(a, it) }?.name

    fun isLightBg(b: Int): Boolean = b in lightBgs

    private val shapeRadii = floatArrayOf(12f, 3f, 22f, 8f, 17f, 0f, 10f)   // [EDITOR-3] radio de la vista previa de cada forma
    fun shapeRadius(shape: Int): Float = shapeRadii.getOrElse(shape) { 12f }

    fun accentColor(a: Context, i: Int): Int = ContextCompat.getColor(a, swatches[i.coerceIn(0, swatches.size - 1)])

    /** Colores que tendría la app con un modo, un acento y un fondo (para la vista previa del editor). */
    class Preview(
        val bg: Int, val surface: Int, val surface2: Int, val nav: Int, val stroke: Int,
        val accent: Int, val text: Int, val muted: Int, val dark: Boolean, val fits: Boolean
    )

    fun preview(a: Activity, mode: Int, accent: Int, bg: Int): Preview {
        val dark = when (mode) {
            0 -> (android.content.res.Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            1 -> false
            else -> true
        }
        val cfg = Configuration(a.resources.configuration)
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            (if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        val ctx = android.view.ContextThemeWrapper(a.createConfigurationContext(cfg), R.style.Theme_Castv)
        ctx.theme.applyStyle(overlays[accent.coerceIn(0, overlays.size - 1)], true)
        val b = bg.coerceIn(0, bgOverlays.size - 1)
        val fits = b == 0 || bgApplies(ctx, b)
        if (b != 0 && fits) ctx.theme.applyStyle(bgOverlays[b], true)
        return Preview(
            color(ctx, R.attr.castvBg), color(ctx, R.attr.castvSurface), color(ctx, R.attr.castvSurface2),
            color(ctx, R.attr.castvNav), color(ctx, R.attr.castvStroke), color(ctx, R.attr.castvAccent),
            ContextCompat.getColor(ctx, R.color.vlc_text), ContextCompat.getColor(ctx, R.color.vlc_muted), dark, fits
        )
    }

    /** Añade o reemplaza (mismo nombre) un tema propio; máximo 20. */
    fun addMy(a: Activity, t: MyTheme, onSaved: () -> Unit): Boolean {
        val l = myThemes(a)
        if (l.size >= 20 && l.none { it.name == t.name }) {
            android.widget.Toast.makeText(a, "Máximo 20 temas propios: borra alguno primero", android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        l.removeAll { it.name == t.name }
        l.add(t)
        saveMyThemes(a, l)
        onSaved()
        android.widget.Toast.makeText(a, "✓ Guardado: " + t.name, android.widget.Toast.LENGTH_SHORT).show()
        return true
    }

    fun askName(a: Activity, title: String, initial: String, onOk: (String) -> Unit) {
        val dp = a.resources.displayMetrics.density
        val et = android.widget.EditText(a).apply {
            setText(initial)
            setSelectAllOnFocus(true)
            isSingleLine = true
            filters = arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(24))
            setTextColor(ContextCompat.getColor(a, R.color.vlc_text))
        }
        val box = LinearLayout(a).apply {
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(a)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Guardar") { _, _ -> onOk(et.text.toString().trim()) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Mantener pulsado en la galería: copia de un tema de fábrica, o editar uno propio. */
    private fun editMenu(a: Activity, p: Pack, onSaved: () -> Unit, reopen: () -> Unit) {
        if (p.kind == 0) {
            AlertDialog.Builder(a)
                .setTitle(p.name)
                .setItems(arrayOf("Guardar una copia en Mis temas", "Cancelar")) { _, w ->
                    if (w == 0) {
                        askName(a, "Nombre de la copia", p.name + " (mío)") { n ->
                            val name = if (n.isEmpty()) p.name + " (mío)" else n
                            addMy(a, MyTheme(name, p.mode, p.accent, p.bg, p.shape, p.font, p.art), onSaved)
                            reopen()
                        }
                    } else reopen()
                }
                .show()
            return
        }
        AlertDialog.Builder(a)
            .setTitle(p.name)
            .setItems(arrayOf("Actualizar con lo de ahora", "Renombrar", "Borrar", "Cancelar")) { _, w ->
                val l = myThemes(a)
                val i = l.indexOfFirst { it.name == p.name }
                when {
                    w == 0 && i >= 0 -> {
                        l[i] = currentAsMy(a, p.name)
                        saveMyThemes(a, l); onSaved()
                        android.widget.Toast.makeText(a, "✓ Actualizado: " + p.name, android.widget.Toast.LENGTH_SHORT).show()
                        reopen()
                    }
                    w == 1 && i >= 0 -> askName(a, "Nuevo nombre", p.name) { n ->
                        val cur = myThemes(a)
                        val j = cur.indexOfFirst { it.name == p.name }
                        if (n.isEmpty() || j < 0) {
                            reopen()
                        } else if (n != p.name && cur.any { it.name == n }) {
                            android.widget.Toast.makeText(a, "Ya hay un tema con ese nombre", android.widget.Toast.LENGTH_SHORT).show()
                            reopen()
                        } else {
                            val t = cur[j]
                            cur[j] = t.withName(n)   // [TEMAS-9] conserva texto, iconos y acento exacto
                            saveMyThemes(a, cur); onSaved(); reopen()
                        }
                    }
                    w == 2 && i >= 0 -> AlertDialog.Builder(a)
                        .setTitle("¿Borrar «" + p.name + "»?")
                        .setPositiveButton("Borrar") { _, _ ->
                            val cur = myThemes(a)
                            cur.removeAll { it.name == p.name }
                            saveMyThemes(a, cur); onSaved(); reopen()
                        }
                        .setNegativeButton("Cancelar") { _, _ -> reopen() }
                        .show()
                    else -> reopen()
                }
            }
            .show()
    }

    /**
     * Galería de temas con vista previa; al elegir guarda los cinco ajustes y llama a [onPicked].
     * [TEMAS-6] Arriba: «＋ Guardar el tema de ahora» y «Mis temas»; mantener pulsado = copiar, renombrar, actualizar o borrar.
     * [onSaved] se llama cuando cambia la lista o el nombre que muestra Ajustes.
     */
    fun pickPack(a: Activity, onSaved: () -> Unit = {}, onPicked: () -> Unit) {
        val mine = myThemes(a)
        val rows = ArrayList<Pack>()
        rows.add(Pack("＋ Guardar el tema de ahora", "Con el nombre que quieras: modo, acento, fondo, forma y letra", 2, 0, 0, 0, 0, 0, 0, 2))
        for (t in mine) {
            rows.add(Pack(
                t.name, "Mi tema · mantén pulsado para editarlo", t.mode, t.accent, t.bg, t.shape, t.font,
                ContextCompat.getColor(a, bgSwatches[t.bg.coerceIn(0, bgSwatches.size - 1)]),
                ContextCompat.getColor(a, swatches[t.accent.coerceIn(0, swatches.size - 1)]), 1
            ))
        }
        rows.addAll(packs)
        val cur = rows.indexOfFirst { it.kind != 2 && matches(a, it) }
        val dp = a.resources.displayMetrics.density
        val adapter = object : ArrayAdapter<Pack>(a, 0, rows) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val p = rows[position]
                val tf = typefaceOf(p.font)
                val fg = if (p.kind == 2) ContextCompat.getColor(a, R.color.vlc_text) else p.pAccent
                val prev = TextView(a).apply {
                    text = if (p.kind == 2) "＋" else "Aa"
                    textSize = Tipo.PANTALLA
                    typeface = if (p.kind == 2) Typeface.DEFAULT else tf
                    gravity = Gravity.CENTER
                    setTextColor(fg)
                    background = GradientDrawable().apply {
                        setColor(if (p.kind == 2) 0 else p.pBg)
                        cornerRadius = shapeRadius(p.shape) * dp   // [EDITOR-3]
                        setStroke((2 * dp).toInt(), fg)
                    }
                    layoutParams = LinearLayout.LayoutParams((64 * dp).toInt(), (44 * dp).toInt())
                }
                val name = TextView(a).apply {
                    text = if (position == cur) p.name + "  ✓" else p.name
                    textSize = Tipo.FILA
                    typeface = if (p.kind == 2) Typeface.DEFAULT_BOLD else tf
                    setTextColor(ContextCompat.getColor(a, R.color.vlc_text))
                }
                val desc = TextView(a).apply {
                    text = p.desc
                    textSize = Tipo.SECUNDARIO
                    setTextColor(ContextCompat.getColor(a, R.color.vlc_muted))
                }
                val box = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((16 * dp).toInt(), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    addView(name)
                    addView(desc)
                }
                return LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding((24 * dp).toInt(), (10 * dp).toInt(), (24 * dp).toInt(), (10 * dp).toInt())
                    addView(prev)
                    addView(box)
                }
            }
        }
        val reopen = { pickPack(a, onSaved, onPicked) }
        val dlg = AlertDialog.Builder(a)
            .setTitle("Tema")
            .setAdapter(adapter) { d, which ->
                val p = rows[which]
                d.dismiss()
                if (p.kind == 2) {
                    val n0 = "Mi tema " + (mine.size + 1)
                    askName(a, "Nombre de tu tema", n0) { n ->
                        addMy(a, currentAsMy(a, if (n.isEmpty()) n0 else n), onSaved)
                        reopen()
                    }
                } else {
                    val my = if (p.kind == 1) myThemes(a).firstOrNull { it.name == p.name } else null   // [EDITOR-2] un tema propio lleva texto e iconos
                    applyValues(a, p.mode, p.accent, p.bg, p.shape, p.font, p.art, my?.txtSize ?: -1, my?.iconColor ?: -1, my?.iconSize ?: -1, my?.hex ?: 0)
                    onPicked()
                }
            }
            .show()
        dlg.listView.setOnItemLongClickListener { _, _, pos, _ ->
            val p = rows[pos]
            if (p.kind != 2) {
                dlg.dismiss()
                editMenu(a, p, onSaved, reopen)
            }
            true
        }
    }

    /** [TEMAS-2] Diálogo con una bolita por fondo; al elegir guarda y llama a [onPicked]. */
    fun pickBg(a: Activity, onPicked: () -> Unit) {
        val cur = savedBg(a)
        val dp = a.resources.displayMetrics.density
        val adapter = object : ArrayAdapter<String>(a, 0, bgNames) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val tv = (convertView as? TextView) ?: TextView(a)
                val dot = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(a, bgSwatches[position]))
                    setStroke((2 * dp).toInt(), ContextCompat.getColor(a, R.color.vlc_muted))
                    setSize((28 * dp).toInt(), (28 * dp).toInt())
                }
                tv.text = if (position == cur) bgNames[position] + "  ✓" else bgNames[position]
                tv.textSize = Tipo.FILA
                tv.setTextColor(ContextCompat.getColor(a, R.color.vlc_text))
                tv.gravity = Gravity.CENTER_VERTICAL
                tv.compoundDrawablePadding = (16 * dp).toInt()
                tv.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null)
                tv.setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt())
                return tv
            }
        }
        AlertDialog.Builder(a)
            .setTitle("Fondo")
            .setAdapter(adapter) { d, which ->
                a.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt("bgstyle", which).apply()
                d.dismiss()
                onPicked()
            }
            .show()
    }

    private fun pickList(a: Activity, title: String, items: Array<String>, cur: Int, key: String, onPicked: () -> Unit) {
        AlertDialog.Builder(a)
            .setTitle(title)
            .setSingleChoiceItems(items, cur) { d, which ->
                a.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt(key, which).apply()
                d.dismiss()
                onPicked()
            }
            .show()
    }

    /** [TEMAS-3a] Diálogo de forma (esquinas); al elegir guarda y llama a [onPicked]. */
    fun pickShape(a: Activity, onPicked: () -> Unit) = pickList(a, "Forma", shapeNames, savedShape(a), "shape", onPicked)

    /** [TEMAS-3a] Diálogo de letra; al elegir guarda y llama a [onPicked]. */
    fun pickFont(a: Activity, onPicked: () -> Unit) = pickList(a, "Letra", fontNames, savedFont(a), "font", onPicked)

    /** Diálogo con una bolita de color por opción; al elegir guarda y llama a [onPicked]. */
    fun pick(a: Activity, onPicked: () -> Unit) {
        exactMode = true   // [TEMAS-8a-2]
        pickIndex(a, saved(a)) { which ->
            val e = a.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt("accent", which)
            if (lastExact != 0) e.putInt("accent_hex", lastExact) else e.remove("accent_hex")
            lastExact = 0
            e.apply()
            onPicked()
        }
    }

    /**
     * [TEMAS-8a] Selector de acento: los 10 de siempre, la paleta ampliada por matices, y un cuadro para
     * escribir el código hex o mover tono, saturación y brillo (elige el color más cercano de la paleta),
     * más un botón para tomar el color de la imagen de fondo. Devuelve el número del acento (0 a 137).
     */
    fun pickIndex(a: Activity, current: Int, onChosen: (Int) -> Unit) {
        val allowExact = exactMode   // [TEMAS-8a-2]
        exactMode = false
        lastExact = 0
        val dp = a.resources.displayMetrics.density
        fun px(v: Int): Int = (v * dp).toInt()
        val txt = ContextCompat.getColor(a, R.color.vlc_text)
        val muted = ContextCompat.getColor(a, R.color.vlc_muted)
        val soft = (muted and 0x00FFFFFF) or 0x55000000
        val cur = current.coerceIn(0, names.size - 1)
        val hsv = FloatArray(3)
        Color.colorToHSV(accentColor(a, cur), hsv)
        var busy = false
        var dialog: AlertDialog? = null
        var matchIdx = cur

        val root = LinearLayout(a)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(px(20), px(8), px(20), px(8))

        fun label(t: String): TextView {
            val v = TextView(a)
            v.text = t
            v.textSize = Tipo.SECUNDARIO
            v.setTextColor(muted)
            v.setPadding(0, px(12), 0, px(4))
            return v
        }
        fun dot(color: Int, size: Int, stroke: Int, width: Int): View {
            val v = View(a)
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(px(width), stroke)
            }
            return v
        }
        fun finish(i: Int) { dialog?.dismiss(); onChosen(i) }

        // --- Por código o a mano
        root.addView(label(if (allowExact) "Por código o a mano (puedes usar el color exacto)" else "Por código o a mano (queda el color más cercano de la paleta)"))
        val hexBox = EditText(a)
        hexBox.hint = "#RRGGBB"
        hexBox.setSingleLine(true)
        hexBox.setTextColor(txt)
        hexBox.setHintTextColor(muted)
        root.addView(hexBox)

        val prevRow = LinearLayout(a)
        prevRow.orientation = LinearLayout.HORIZONTAL
        prevRow.gravity = Gravity.CENTER_VERTICAL
        prevRow.setPadding(0, px(8), 0, px(4))
        val pickedHolder = LinearLayout(a)
        val matchHolder = LinearLayout(a)
        val prevText = TextView(a)
        prevText.textSize = Tipo.SECUNDARIO
        prevText.setTextColor(txt)
        prevText.setPadding(px(10), 0, 0, 0)
        prevRow.addView(pickedHolder)
        prevRow.addView(TextView(a).apply { text = "  →  "; setTextColor(muted) })
        prevRow.addView(matchHolder)
        prevRow.addView(prevText)
        root.addView(prevRow)

        fun bar(title: String, max: Int, start: Int, onChange: (Int) -> Unit): SeekBar {
            root.addView(label(title))
            val sb = SeekBar(a)
            sb.max = max
            sb.progress = start
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser && !busy) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            root.addView(sb)
            return sb
        }

        fun colorNow(): Int = Color.HSVToColor(hsv)
        lateinit var hueBar: SeekBar
        lateinit var satBar: SeekBar
        lateinit var valBar: SeekBar

        val warn = TextView(a)   // [TEMAS-8e] aviso de contraste (se declara antes de refresh, que lo usa)
        warn.textSize = Tipo.METADATO
        warn.setTextColor(0xFFF59E0B.toInt())
        val bgSamples = BgImage.samples(a)   // [ACCESIBLE-39] se mide una vez

        fun refresh(fromHex: Boolean) {
            val c = colorNow()
            matchIdx = BASE_COUNT + AccentPalette.nearest(c)
            pickedHolder.removeAllViews()
            matchHolder.removeAllViews()
            pickedHolder.addView(dot(c, 30, soft, 1), LinearLayout.LayoutParams(px(30), px(30)))
            matchHolder.addView(dot(accentColor(a, matchIdx), 30, txt, 2), LinearLayout.LayoutParams(px(30), px(30)))
            prevText.text = names[matchIdx]
            val ratio = androidx.core.graphics.ColorUtils.calculateContrast(
                accentColor(a, matchIdx) or 0xFF000000.toInt(), color(a, R.attr.castvBg) or 0xFF000000.toInt())
            warn.text = if (ratio < 3.0) "⚠ Se leería poco sobre el fondo del tema (contraste " + String.format("%.1f", ratio) + ":1)" else ""
            // [ACCESIBLE-39] sobre la imagen: aviso si en 1 de cada 10 puntos o más el acento se lee poco (sin contar paneles).
            val accentNow = accentColor(a, matchIdx) or 0xFF000000.toInt()
            val weak = bgSamples?.count { androidx.core.graphics.ColorUtils.calculateContrast(accentNow, it or 0xFF000000.toInt()) < 3.0 } ?: 0
            if (ratio >= 3.0 && bgSamples != null && weak * 10 >= bgSamples.size) {
                warn.text = "⚠ Sobre tu imagen de fondo se leería poco en el ${weak * 100 / bgSamples.size} % de la pantalla (sin contar los paneles)"
            }
            if (!fromHex) {
                busy = true
                hexBox.setText(String.format("#%06X", c and 0xFFFFFF))
                busy = false
            }
        }
        fun setFrom(color: Int) {
            Color.colorToHSV(color, hsv)
            busy = true
            hueBar.progress = hsv[0].toInt().coerceIn(0, 359)
            satBar.progress = (hsv[1] * 100).toInt()
            valBar.progress = (hsv[2] * 100).toInt()
            busy = false
            refresh(false)
        }

        hueBar = bar("Tono", 359, hsv[0].toInt().coerceIn(0, 359)) { hsv[0] = it.toFloat(); refresh(false) }
        satBar = bar("Saturación", 100, (hsv[1] * 100).toInt()) { hsv[1] = it / 100f; refresh(false) }
        valBar = bar("Brillo", 100, (hsv[2] * 100).toInt()) { hsv[2] = it / 100f; refresh(false) }

        hexBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                if (busy) return
                val t = (e?.toString() ?: "").trim().removePrefix("#")
                if (t.length != 6) return
                val v = t.toIntOrNull(16) ?: return
                Color.colorToHSV(0xFF000000.toInt() or v, hsv)
                busy = true
                hueBar.progress = hsv[0].toInt().coerceIn(0, 359)
                satBar.progress = (hsv[1] * 100).toInt()
                valBar.progress = (hsv[2] * 100).toInt()
                busy = false
                refresh(true)
            }
        })

        root.addView(warn)   // [TEMAS-8e]

        val use = Button(a)
        use.text = "Usar este color"
        use.setOnClickListener { finish(matchIdx) }
        root.addView(use)

        if (allowExact) {   // [TEMAS-8a-2]
            val exactBtn = Button(a)
            exactBtn.text = "Usar este color exacto"
            exactBtn.setOnClickListener { lastExact = colorNow() or 0xFF000000.toInt(); finish(matchIdx) }
            root.addView(exactBtn)
            val note = TextView(a)
            note.textSize = Tipo.METADATO
            note.setTextColor(muted)
            note.text = "Exacto: se ve igual en Canales, Ajustes, reproductor de video, pestañas y menús. Algunos detalles de la pantalla principal (raya del mini reproductor, botón ▶, subrayado de pestañas) usan el color de la paleta más parecido."
            root.addView(note)
        }

        val favBtn = Button(a)   // [TEMAS-8g]
        favBtn.text = "★ Guardar este color en Mis colores"
        favBtn.setOnClickListener {
            if (addFavAccent(a, matchIdx)) {
                Toast.makeText(a, "Guardado en Mis colores", Toast.LENGTH_SHORT).show()
                dialog?.dismiss()
                exactMode = allowExact; pickIndex(a, cur, onChosen)
            } else Toast.makeText(a, "Ya está guardado o ya tienes 12", Toast.LENGTH_SHORT).show()
        }
        root.addView(favBtn)

        if (BgImage.hasFile(a)) {
            val fromImg = Button(a)
            fromImg.text = "Tomar el color de mi imagen de fondo"
            fromImg.setOnClickListener {
                val d = AccentPalette.fromBackground(a)
                if (d == null) Toast.makeText(a, "La imagen casi no tiene color", Toast.LENGTH_SHORT).show()
                else setFrom(d)
            }
            root.addView(fromImg)
        }
        refresh(false)

        // --- Filas de colores
        fun reopen() { dialog?.dismiss(); exactMode = allowExact; pickIndex(a, cur, onChosen) }
        fun rowOf(title: String, list: List<Int>, removable: Boolean) {
            root.addView(label(title))
            val inner = LinearLayout(a)
            inner.orientation = LinearLayout.HORIZONTAL
            for (i in list) {
                val d = dot(accentColor(a, i), 36, if (i == cur) txt else soft, if (i == cur) 3 else 1)
                d.contentDescription = names[i]
                d.setOnClickListener { finish(i) }
                if (removable) d.setOnLongClickListener {   // [TEMAS-8g]
                    removeFavAccent(a, i)
                    Toast.makeText(a, "Quitado de Mis colores", Toast.LENGTH_SHORT).show()
                    reopen()
                    true
                }
                val lp = LinearLayout.LayoutParams(px(38), px(38))
                lp.setMargins(px(4), px(4), px(4), px(4))
                inner.addView(d, lp)
            }
            val hs = HorizontalScrollView(a)
            hs.isHorizontalScrollBarEnabled = false
            hs.addView(inner)
            root.addView(hs)
        }
        fun row(title: String, from: Int, count: Int) = rowOf(title, (from until from + count).toList(), false)
        val favs = favAccents(a)
        if (favs.isNotEmpty()) rowOf("Mis colores (mantén pulsado para quitar)", favs, true)
        row("Los de siempre", 0, BASE_COUNT)
        for (t in 0 until AccentPalette.TONES) row(AccentPalette.toneTitles[t], BASE_COUNT + t * AccentPalette.HUES, AccentPalette.HUES)
        row("Grises", BASE_COUNT + AccentPalette.HUES * AccentPalette.TONES, 8)

        val sv = ScrollView(a)
        sv.addView(root)
        dialog = AlertDialog.Builder(a)
            .setTitle("Color de acento")
            .setView(sv)
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
