package com.castv.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.text.Normalizer
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Listas M3U (canales de TV por internet): se cargan por enlace, se buscan y se filtran por grupo.
 * Al tocar un canal se reproduce sin cerrar esta pantalla (📺 TV o 📱 móvil) y se puede marcar con ★.
 */
class M3uActivity : CastvActivity() {   // [TEXTO-TAM-1]

    private lateinit var listBtn: TextView
    private lateinit var groupBtn: TextView
    private lateinit var searchBox: EditText
    private lateinit var statusView: TextView
    private lateinit var statusBox: LinearLayout   // [FAV-HUECO-1] contiene la fila de botones y, a veces, el texto de estado encima
    private lateinit var statusRowV: LinearLayout   // [FAV-HUECO-1]
    private var statusOnTop = true   // [FAV-HUECO-1] [INTERFAZ-a] el texto de estado va siempre en su propia línea, a todo el ancho
    private lateinit var channelList: ListView
    private lateinit var chAdapter: ChannelAdapter
    // [CANAL-MINI-1] barra de abajo con el canal que está en el TV (⏮ ⏯ ⏭ ★ ✕)
    private lateinit var nowBar: LinearLayout
    private lateinit var nowTitle: TextView
    private lateinit var recBar: LinearLayout   // [REC-5] aviso «Grabando» mientras LiveRecorder graba
    private lateinit var recText: TextView
    private val recHandler = Handler(Looper.getMainLooper())
    private val recTick = object : Runnable {
        override fun run() {
            updateRecBar()
            recHandler.postDelayed(this, 2000L)
        }
    }
    private lateinit var nowBack: TextView   // [ANTERIOR-1] «↩» vuelve al canal de antes
    private lateinit var nowFav: TextView
    private var nowDismissed: String? = null
    private var nowRecv: BroadcastReceiver? = null
    private lateinit var sections: LinearLayout   // [ESTILO-2] cabecera del ListView: Continuar y Favoritos
    private lateinit var estadoBox: LinearLayout   // [ESTADOS-6b]
    private var estadoLista: (() -> View)? = null

    private var txtColor = Color.BLACK
    private var mutedColor = Color.GRAY
    private var current: M3uList? = null
    private var channels: List<M3uChannel> = emptyList()
    private var normNames: List<String> = emptyList()
    private var shown: List<M3uChannel> = emptyList()
    private var groupFilter: String? = null
    private var moodFilter = -1   // [ESTILO-3] índice en MOODS (-1 = ningún ánimo)
    private lateinit var moodScroll: HorizontalScrollView
    private lateinit var moodRow: LinearLayout
    private var moodCounts = IntArray(MOODS.size)
    private var moodSig = ""     // de qué lista/ocultos son moodCounts
    private var moodDrawn = ""   // qué se dibujó la última vez (lista + ánimo activo)
    private val moodMaskCache = HashMap<String, Int>()
    private var loadGen = 0
    private var fromCache = false
    private var cacheNote = " · sin conexión (copia guardada)"   // [LISTA-VAL-1] texto del pie cuando se usa la copia
    private var favs: Set<String> = emptySet()
    private var favOnly = false
    private var favNew = false   // [NUEVOS-FAV-1] con ★ Favs: ver solo los añadidos en los últimos 7 días
    private var newUrls: Set<String> = emptySet()   // [NUEVOS-DIAS-1] favoritos nuevos (para la marca 🆕 en la tarjeta)
    private var favAz = false   // [FAV-AZ-1] con ★ Favs: ordenar de la A a la Z (solo la vista; el orden guardado no cambia)
    private var favTop = false   // [FAV-TOP-1] con ★ Favs: ordenar por más vistos (solo la vista; el orden guardado no cambia)
    private var notes: Map<String, String> = emptyMap()   // [NOTA-CANAL-1] enlace → nota del canal
    private var favGroup: String? = null   // [FAV-GRUPOS-1] grupo de favoritos activo (null = todos; "" = los que no tienen grupo)
    private var favChannels: List<M3uChannel> = emptyList()   // [FAV-1] favoritos de todas las listas
    private var favNorm: List<String> = emptyList()
    private lateinit var favBtn: TextView
    private lateinit var hiddenBtn: TextView   // [OCULTAR-1] "👁 N": canales ocultos (solo se ve si hay alguno)
    @Volatile private var hidden: Set<String> = emptySet()   // [OCULTAR-1] enlaces de los canales ocultos
    private lateinit var guideBtn: TextView   // [EPG-1] "📅": guía de programación (solo se ve con la guía activada en Ajustes)
    private lateinit var failBtn: TextView   // [FUENTES-1] "⚠ N": canales que fallan seguido (solo se ve si hay alguno)
    @Volatile private var slow: Set<String> = emptySet()   // [CANAL-LENTO-1]
    @Volatile private var failed: Map<String, Int> = emptyMap()   // [FUENTES-1] enlace → fallos seguidos (2 o más)
    private val reqPlayer = 4715
    private val reqVoice = 4717   // [VOZ-1] dictado para el buscador de canales
    private val reqSave = 4716   // [M3U-EXPORT-1] «Guardar…» el .m3u de favoritos
    private var exportPending: String? = null   // [M3U-EXPORT-1] texto del .m3u mientras se elige dónde guardarlo
    private val reqImport = 4718   // [IMPORTAR-GRUPO-1] «Importar .m3u como grupo…»
    private lateinit var exportBtn: TextView   // [M3U-EXPORT-1]
    private lateinit var playBtn: TextView   // [PLAY-GRUPO-1] «▶ Reproducir» (solo con ★ Favs)
    private var pendingQueue: List<M3uChannel>? = null   // [ALEATORIO-1] lista mezclada para ⏮ ⏭ (solo si se abrió con «al azar»)
    // [MULTI-FAV-1] selección múltiple: «☑» activa; un toque marca en vez de abrir; barra «N elegidos · ★ · 📁 · Ocultar»
    private var selecting = false
    private val picked = LinkedHashMap<String, M3uChannel>()   // enlace → canal elegido
    private lateinit var pickBtn: TextView
    private lateinit var selBar: LinearLayout
    private lateinit var selCount: TextView
    private lateinit var selFav: TextView
    private lateinit var selGrp: TextView
    private lateinit var selHide: TextView
    private lateinit var selBack: OnBackPressedCallback
    private var regionName: String? = null   // [EPG-REGION-1] región abierta (null con una lista suelta)
    private var regionLists: List<M3uList> = emptyList()   // [EPG-REGION-1]
    private val regionMax = 40000   // [REGIONES-1b] tope de canales al unir una región
    // [CHECK-1] revisar qué canales responden
    private lateinit var checkBtn: TextView
    @Volatile private var checkGen = 0   // sube al detener o salir: los hilos viejos dejan de contar
    private var checking = false
    private var checkPool: java.util.concurrent.ExecutorService? = null

    private val freeTvUrl = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8"
    private val diacritics = Regex("\\p{InCombiningDiacriticalMarks}+")

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(m: String) = castvAviso(m)   // [INTERFAZ-1b]

    /**
     * [INTERFAZ-1g] Hoja con filas (sustituye a un `AlertDialog` con `setItems`). Cada fila puede llevar icono (el texto lo trae);
     * [extra] son filas de acción al pie (lo que antes era el botón de la izquierda). Atrás o tocar fuera cierran.
     */
    private fun hojaFilas(title: CharSequence, rows: List<CharSequence>, extra: List<Hojas.Boton> = emptyList(),
                          onCancel: (() -> Unit)? = null, onPick: (Int) -> Unit): BottomSheetDialog {
        val root = Podcasts.sheetRoot(this)
        root.addView(Podcasts.title(this, "").also { it.text = title })
        lateinit var sheet: BottomSheetDialog
        rows.forEachIndexed { i, r ->
            val row = Podcasts.action(this, r.toString(), "") { sheet.dismiss(); onPick(i) }
            Hojas.hide(row, "")
            ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text = r   // conserva el icono del texto
            root.addView(row)
        }
        for (b in extra) {
            val row = Podcasts.action(this, b.texto.toString(), "") { if (b.cierra) sheet.dismiss(); b.accion() }
            Hojas.hide(row, "")
            root.addView(row)
        }
        sheet = Hojas.mostrar(this, root)
        if (onCancel != null) sheet.setOnCancelListener { onCancel() }
        return sheet
    }

    /** [INTERFAZ-1g] Filas ☑ / ☐ para `Hojas.panel` (sustituye a `setMultiChoiceItems`); [checked] se modifica al tocar. [onLong]: pulsación larga en una fila. */
    private fun casillaFilas(labels: List<String>, checked: BooleanArray, onLong: ((Int) -> Unit)? = null): LinearLayout {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        labels.forEachIndexed { i, n ->
            fun marca(): String = (if (checked[i]) "☑ " else "☐ ") + n
            lateinit var row: LinearLayout
            row = Podcasts.action(this, marca(), "") {
                checked[i] = !checked[i]
                ((row.getChildAt(0) as LinearLayout).getChildAt(0) as TextView).text = marca()
            }
            Hojas.hide(row, "")
            if (onLong != null) row.setOnLongClickListener { onLong(i); true }
            col.addView(row)
        }
        return col
    }

    /** [VISTA-1] Fondo claro redondeado detrás del logo: así los logos oscuros se ven con el tema oscuro. Sin logo (icono gris de TV) no lleva fondo. */
    private fun styleLogo(logo: ImageView, url: String) {   // [VISTA-5] el fondo depende del brillo del logo
        if (url.isNotEmpty()) {
            logo.background = GradientDrawable().apply {
                setColor(Logos.bgFor(url))
                cornerRadius = dp(6).toFloat()
            }
            logo.setPadding(dp(3), dp(2), dp(3), dp(2))
        } else {
            logo.background = null
            logo.setPadding(0, 0, 0, 0)
        }
    }

    private fun norm(s: String): String =
        diacritics.replace(Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD), "")

    private fun accent(): Int {
        return Themes.accentNow(this)   // [TEMAS-8a-2] hex exacto si lo hay
    }

    /** [ICONOS-2] Pone «icono + texto» en un botón (el icono va dentro del texto, así se centra con él). [tint] por defecto = color del texto. */
    private fun iconLabel(btn: TextView, res: Int, label: String, tint: Int = btn.currentTextColor) {
        val d = ContextCompat.getDrawable(this, res)?.mutate()
        if (d == null) { btn.text = label; return }
        d.setTint(tint)
        val s = (btn.textSize * 1.2f).toInt()
        d.setBounds(0, 0, s, s)
        val sp = android.text.SpannableString("\u00A0 $label")
        sp.setSpan(android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_BASELINE), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        btn.text = sp
    }

    /** [ICONOS-1] Botón con icono vectorial del mismo color del texto (alternativa a un emoji). */
    private fun iconBtn(res: Int, desc: String, onClick: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(txtColor)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))   // [VISUAL-2] 48 dp de toque, el icono mide igual (24 dp)
        val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
        background = ta.getDrawable(0)
        ta.recycle()
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))   // [VISUAL-2]
    }

    /** [SECCIONES-7] Fila que se desliza: borde difuminado en el lado donde hay más y un hueco al final, para que lo último se vea entero al llegar. */
    private fun slideHint(sv: HorizontalScrollView) {
        sv.isHorizontalFadingEdgeEnabled = true
        sv.setFadingEdgeLength(dp(36))
        sv.clipToPadding = false
        sv.setPadding(sv.paddingLeft, sv.paddingTop, dp(28), sv.paddingBottom)
    }

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(txtColor)
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(8), dp(14), dp(8))
        minHeight = dp(48)   // [VISUAL-2] chips de Canales con 48 dp de alto para el dedo
        minWidth = dp(48)
        background = GradientDrawable().apply {
            setColor(0x33888888)
            cornerRadius = dp(18).toFloat()
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(8)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // [ACENTO-1] aplica el color de acento elegido en Ajustes (igual que MainActivity)
        Themes.apply(this)   // [TEMAS-1]
        Store.init(this)
        favs = Store.chFavs()
        notes = Store.chNotes()   // [NOTA-CANAL-1]
        hidden = Store.hiddenUrls()   // [OCULTAR-1]
        slow = Store.slowChannels()
        failed = Store.failedChannels()   // [FUENTES-1]
        txtColor = ContextCompat.getColor(this, R.color.vlc_text)
        mutedColor = ContextCompat.getColor(this, R.color.vlc_muted)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))   // [TEMAS-2]
        root.setPadding(dp(12), dp(16), dp(12), 0)

        // [PULIDO-3e] Encabezado: ← Canales (igual que Ajustes)
        val header = LinearLayout(this)
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(0, 0, 0, 0)   // [CANALES-1]
        val back = TextView(this)
        back.text = "←"
        back.textSize = Tipo.GRANDE
        back.setTextColor(txtColor)
        back.gravity = Gravity.CENTER
        back.contentDescription = "Atrás"
        back.setPadding(dp(8), dp(4), dp(16), dp(4))
        back.setOnClickListener { leave() }
        header.addView(back)
        // [CANALES-1] el botón de la lista actual va en la misma fila que la flecha (antes: fila «Canales» + fila de lista)

        // Fila 1: lista actual, añadir, quitar
        // [VISTA-3] Fila 1a: la lista actual con su nombre completo, a lo ancho
        listBtn = chip("📡 Sin lista ▾") { chooseList() }
        listBtn.maxLines = 1
        listBtn.ellipsize = TextUtils.TruncateAt.END
        (listBtn.layoutParams as LinearLayout.LayoutParams).apply {
            width = 0
            weight = 1f
            leftMargin = 0
        }
        header.addView(listBtn)   // [CANALES-1]
        // [CANALES-2] ★ Favs va en la cabecera (se usa a cada rato); 👁, ＋ Lista y 🗑 Quitar pasan a la cabecera de la lista y se van al bajar
        favBtn = chip("☆ Favs") { toggleFavOnly() }
        favBtn.textSize = Tipo.SECUNDARIO
        favBtn.maxLines = 1
        favBtn.setPadding(dp(10), dp(8), dp(10), dp(8))
        header.addView(favBtn)
        // [INTERFAZ-a] «Lista M3U» y «Quitar lista» salen de la fila de la lista y pasan a este menú ⋮ (se usan poco)
        val moreBtn = chip("⋮") {}
        moreBtn.textSize = Tipo.PANTALLA
        moreBtn.contentDescription = "Más opciones de la lista"
        moreBtn.setOnClickListener { v ->
            val pm = android.widget.PopupMenu(this, v)
            pm.menu.add(0, 1, 0, "＋ Lista M3U")
            pm.menu.add(0, 2, 1, "🗑 Quitar lista")
            pm.menu.add(0, 3, 2, "▦ Mosaico de canales")   // [MOSAICO-41]
            pm.setOnMenuItemClickListener { mi ->
                when (mi.itemId) {
                    1 -> addListDialog()
                    2 -> removeCurrent()
                    3 -> startActivity(Intent(this, MosaicoActivity::class.java))
                }
                true
            }
            pm.show()
        }
        header.addView(moreBtn)
        root.addView(header)
        // [VISTA-3] Fila de acciones con texto, repartidas a partes iguales ([CANALES-2] ahora dentro de la lista)
        val row1 = LinearLayout(this)
        row1.gravity = Gravity.CENTER_VERTICAL
        row1.setPadding(0, dp(2), 0, dp(2))
        hiddenBtn = chip("👁") { showHiddenDialog() }   // [OCULTAR-1]
        hiddenBtn.contentDescription = "Canales ocultos"
        for (b in listOf(hiddenBtn)) {   // [CANALES-2] favBtn ya está en la cabecera · [INTERFAZ-a] «Lista M3U» y «Quitar lista» ahora están en el menú ⋮ de la cabecera
            b.textSize = Tipo.SECUNDARIO
            b.maxLines = 1
            b.setPadding(dp(6), dp(8), dp(6), dp(8))
            (b.layoutParams as LinearLayout.LayoutParams).apply {
                if (b === hiddenBtn) {   // [PULIDO-PRO-1] 👁 es solo un icono: no reparte el ancho a partes iguales, deja sitio a los textos
                    width = ViewGroup.LayoutParams.WRAP_CONTENT
                    weight = 0f
                    rightMargin = dp(4)
                } else {
                    width = 0
                    weight = 1f
                }
            }
            row1.addView(b)
        }
        hiddenBtn.setPadding(dp(14), dp(8), dp(14), dp(8))
        (hiddenBtn.layoutParams as LinearLayout.LayoutParams).leftMargin = 0   // [CANALES-2]
        iconLabel(favBtn, R.drawable.ic_star_border, "Favs")   // [ICONOS-2]
        favBtn.setOnLongClickListener { favStartMenu(); true }   // [FAV-INICIO-1]
        // [M3U-EXPORT-1] solo se ve con ★ Favs activo: exporta los favoritos como .m3u
        exportBtn = chip("📤") { exportFavsDialog() }
        exportBtn.contentDescription = "Exportar favoritos como .m3u"
        exportBtn.textSize = Tipo.SECUNDARIO
        exportBtn.maxLines = 1
        exportBtn.setPadding(dp(14), dp(8), dp(14), dp(8))
        (exportBtn.layoutParams as LinearLayout.LayoutParams).apply {   // [PULIDO-PRO-1] también solo icono: ancho justo
            width = ViewGroup.LayoutParams.WRAP_CONTENT
            weight = 0f
            rightMargin = dp(4)
        }
        exportBtn.visibility = View.GONE
        row1.addView(exportBtn, 0)   // [CANALES-2] 📤 va primero en la fila (solo se ve con ★ Favs)
        updateHiddenBtn()

        // Fila 2: buscador y grupo
        val row2 = LinearLayout(this)
        row2.gravity = Gravity.CENTER_VERTICAL
        row2.setPadding(0, dp(6), 0, 0)   // [CANALES-2]
        searchBox = EditText(this)
        searchBox.hint = "Buscar canal…"
        searchBox.setSingleLine(true)
        searchBox.setTextColor(txtColor)
        searchBox.setHintTextColor(mutedColor)
        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { applyFilter() }
        })
        row2.addView(searchBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row2.addView(chip("🎤") { startVoiceSearch() })   // [VOZ-1]
        groupBtn = chip("Grupo: Todos ▾") { pickGroup() }
        row2.addView(groupBtn)
        root.addView(row2)

        // [ESTILO-3] Fila de ánimos (chips desplazables); se llena en refreshMoods()
        moodRow = LinearLayout(this)
        moodRow.gravity = Gravity.CENTER_VERTICAL
        moodScroll = HorizontalScrollView(this)
        moodScroll.isHorizontalScrollBarEnabled = false
        moodScroll.setPadding(0, dp(8), 0, 0)
        moodScroll.visibility = View.GONE
        slideHint(moodScroll)   // [VISTA-4] [SECCIONES-7] el borde se difumina más y queda hueco al final
        moodScroll.addView(moodRow)
        val moodHolder = LinearLayout(this)   // [CANALES-1] los ánimos van dentro de la lista: se van al bajar y dejan más sitio a los canales
        moodHolder.orientation = LinearLayout.VERTICAL
        moodHolder.addView(row1)   // [CANALES-2] acciones de la lista arriba de los ánimos
        moodHolder.addView(moodScroll)

        statusView = TextView(this)
        statusView.setTextColor(mutedColor)
        statusView.textSize = Tipo.SECUNDARIO
        statusView.setPadding(dp(4), dp(8), dp(4), dp(4))
        // [CHECK-1] el estado y, a la derecha, el botón 🔎 Revisar
        val statusRow = LinearLayout(this)
        statusRow.gravity = Gravity.CENTER_VERTICAL
        statusRow.gravity = Gravity.CENTER_VERTICAL or Gravity.END   // [INTERFAZ-a] el texto de estado va arriba (ver más abajo); aquí solo los botones, a la derecha
        checkBtn = chip("🔎 Revisar") { onCheckClick() }
        checkBtn.textSize = Tipo.SECUNDARIO
        checkBtn.maxLines = 1   // [INTERFAZ-a] «Revisar» se partía letra por letra cuando faltaba ancho
        checkBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
        iconLabel(checkBtn, R.drawable.ic_search, "Revisar")   // [ICONOS-2]
        failBtn = chip("⚠") { showFailedDialog() }   // [FUENTES-1]
        failBtn.contentDescription = "Canales que fallan"
        failBtn.textSize = Tipo.SECUNDARIO
        failBtn.maxLines = 1   // [INTERFAZ-a]
        failBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
        failBtn.visibility = View.GONE
        pickBtn = chip("☑") { if (selecting) endSelect() else startSelect() }   // [MULTI-FAV-1]
        pickBtn.contentDescription = "Elegir varios canales"
        pickBtn.textSize = Tipo.SECUNDARIO
        pickBtn.maxLines = 1
        pickBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
        playBtn = chip("▶ Reproducir") { playShown() }   // [PLAY-GRUPO-1]
        playBtn.contentDescription = "Reproducir lo que se ve (mantener pulsado: al azar)"
        playBtn.setOnLongClickListener { playShuffled(); true }   // [ALEATORIO-1]
        playBtn.textSize = Tipo.SECUNDARIO
        playBtn.maxLines = 1
        playBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
        playBtn.visibility = View.GONE
        guideBtn = chip("📅 Guía") { guideDialog() }   // [CANALES-1] con texto   // [EPG-1]
        guideBtn.contentDescription = "Guía de programación"
        guideBtn.textSize = Tipo.SECUNDARIO
        guideBtn.maxLines = 1   // [INTERFAZ-a]
        guideBtn.setPadding(dp(10), dp(4), dp(10), dp(4))
        iconLabel(guideBtn, R.drawable.ic_event, "Guía")   // [ICONOS-2]
        guideBtn.visibility = if (Epg.enabled(this)) View.VISIBLE else View.GONE
        statusRow.addView(pickBtn)   // [MULTI-FAV-1]
        statusRow.addView(playBtn)   // [PLAY-GRUPO-1]
        statusRow.addView(guideBtn)
        statusRow.addView(failBtn)
        statusRow.addView(checkBtn)
        statusRow.setPadding(0, dp(6), 0, dp(2))   // [VISTA-4] "Revisar" con más aire respecto a los chips de ánimo
        statusRowV = statusRow   // [FAV-HUECO-1]
        statusBox = LinearLayout(this)
        statusBox.orientation = LinearLayout.VERTICAL
        statusBox.addView(statusView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))   // [INTERFAZ-a] el texto va siempre arriba, a todo el ancho
        // [INTERFAZ-a] los botones van en una fila que se desplaza si no caben (antes se apretaban unos contra otros)
        val btnScroll = HorizontalScrollView(this)
        btnScroll.isHorizontalScrollBarEnabled = false
        btnScroll.isFillViewport = true
        slideHint(btnScroll)   // [SECCIONES-7]
        btnScroll.addView(statusRow, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        statusBox.addView(btnScroll)
        root.addView(statusBox)

        chAdapter = ChannelAdapter()
        channelList = ListView(this)
        sections = LinearLayout(this)   // [ESTILO-2] se llena en refreshSections()
        sections.orientation = LinearLayout.VERTICAL
        channelList.addHeaderView(moodHolder, null, false)   // [CANALES-1]
        channelList.addHeaderView(sections, null, false)   // antes del adapter; la cabecera desplaza los índices
        estadoBox = LinearLayout(this)   // [ESTADOS-6b] vacío, cargando y error
        estadoBox.orientation = LinearLayout.VERTICAL
        channelList.addHeaderView(estadoBox, null, false)
        channelList.adapter = chAdapter
        channelList.divider = null
        channelList.setOnItemClickListener { _, _, pos, _ ->
            val i = pos - channelList.headerViewsCount   // [ESTILO-2]
            if (i in shown.indices) { if (selecting) togglePick(shown[i]) else openChannel(shown[i]) }   // [MULTI-FAV-1]
        }
        channelList.setOnItemLongClickListener { _, _, pos, _ ->   // [OCULTAR-1] mantener pulsado el canal = quitarlo
            val i = pos - channelList.headerViewsCount   // [ESTILO-2]
            if (i in shown.indices) { if (selecting) togglePick(shown[i]) else if (favOnly) favRowMenu(i) else channelMenu(i) }   // [FAV-ORDEN-1] [ENVIAR-CANAL-1] [MULTI-FAV-1]
            true
        }
        root.addView(
            channelList,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // [MULTI-FAV-1] barra de selección múltiple (solo se ve con «☑» activo)
        selBar = LinearLayout(this)
        selBar.gravity = Gravity.CENTER_VERTICAL
        selBar.setPadding(dp(12), dp(8), dp(4), dp(8))
        selBar.background = ContextCompat.getDrawable(this, R.drawable.bg_mini_player)
        selBar.visibility = View.GONE
        selCount = TextView(this)
        selCount.setTextColor(txtColor)
        selCount.textSize = Tipo.SECUNDARIO
        selCount.setTypeface(null, android.graphics.Typeface.BOLD)
        selCount.maxLines = 1
        selCount.ellipsize = TextUtils.TruncateAt.END
        selBar.addView(selCount, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        selFav = chip("★ Favs") { pickedFav() }
        selGrp = chip("📁 Grupo") { pickedGroup() }
        selHide = chip("Ocultar") { pickedHide() }
        for (b in listOf(selFav, selGrp, selHide)) {
            b.textSize = Tipo.SECUNDARIO
            b.maxLines = 1
            b.setPadding(dp(8), dp(6), dp(8), dp(6))
            selBar.addView(b)
        }
        root.addView(selBar)
        // [CANAL-MINI-1] los botones mandan las mismas órdenes que la notificación; las atiende la pantalla principal
        nowBar = LinearLayout(this)
        nowBar.gravity = Gravity.CENTER_VERTICAL
        nowBar.setPadding(dp(12), dp(10), dp(4), dp(8))
        nowBar.background = ContextCompat.getDrawable(this, R.drawable.bg_mini_player)
        nowBar.visibility = View.GONE
        nowTitle = TextView(this)
        nowTitle.setTextColor(txtColor)
        nowTitle.textSize = Tipo.SECUNDARIO
        nowTitle.setTypeface(null, android.graphics.Typeface.BOLD)
        nowTitle.maxLines = 1
        nowTitle.ellipsize = TextUtils.TruncateAt.END
        nowBar.addView(nowTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tvCmd = { act: String -> sendBroadcast(Intent(act).setPackage(packageName)) }
        nowFav = chip("☆") {
            tvCmd(MainActivity.ACT_FAV)
            Handler(Looper.getMainLooper()).postDelayed({ favs = Store.chFavs(); updateNowBar(); chAdapter.notifyDataSetChanged() }, 400)
        }
        // [ICONOS-1] ⏮ ⏯ ⏭ con los mismos iconos de la pantalla principal (los emojis se ven distinto en cada teléfono)
        nowBar.addView(iconBtn(R.drawable.ic_prev, "Canal anterior") { tvCmd(MainActivity.ACT_PREV) })
        nowBar.addView(iconBtn(R.drawable.ic_pause, "Pausar o continuar") { tvCmd(MainActivity.ACT_TOGGLE) })
        nowBar.addView(iconBtn(R.drawable.ic_next, "Canal siguiente") { tvCmd(MainActivity.ACT_NEXT) })
        nowBack = chip("↩") { backToPrevChannel() }   // [ANTERIOR-1]
        nowBack.visibility = View.GONE
        for (b in listOf(nowBack, nowFav, chip("✕") { nowDismissed = Zap.nowTitle; updateNowBar() })) {
            b.textSize = Tipo.FILA
            b.setPadding(dp(10), dp(6), dp(10), dp(6))
            nowBar.addView(b)
        }
        // [REC-5] punto rojo y nombre del canal que se está grabando; tocarlo abre «Mis grabaciones»
        recBar = LinearLayout(this)
        recBar.gravity = Gravity.CENTER_VERTICAL
        recBar.setPadding(dp(14), dp(6), dp(12), dp(6))
        recBar.visibility = View.GONE
        val recDot = ImageView(this)
        recDot.setImageResource(R.drawable.ic_ch_rec)
        recDot.setColorFilter(0xFFE53935.toInt())
        recBar.addView(recDot, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) })
        recText = TextView(this)
        recText.setTextColor(txtColor)
        recText.textSize = Tipo.SECUNDARIO
        recText.maxLines = 1
        recText.ellipsize = TextUtils.TruncateAt.END
        recBar.addView(recText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        recBar.setOnClickListener { Recordings.show(this) }
        root.addView(recBar)
        root.addView(nowBar)
        // [SECCIONES-2] la barra de CASTV va fuera del margen de la pantalla, a todo el ancho
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL
        outer.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        outer.addView(root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val sections = SectionBar.create(this, SectionBar.CHANNELS)
        outer.addView(sections)
        sectionBar = sections
        setContentView(outer)
        selBack = object : OnBackPressedCallback(false) {   // [MULTI-FAV-1] «atrás» sale de la selección antes de cerrar Canales
            override fun handleOnBackPressed() { endSelect() }
        }
        // [SECCIONES-3] va antes que la de selección: la última añadida tiene preferencia
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { leave() }
        })
        onBackPressedDispatcher.addCallback(this, selBack)
        lookAtStart = lookNow()
        nowRecv = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                nowDismissed = null
                Zap.nowTitle = i?.getStringExtra("title")
                Zap.nowUrl = i?.getStringExtra("url")
                updateNowBar()
            }
        }
        val nowFilter = IntentFilter(MainActivity.ACT_CHANNEL_ON_TV)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(nowRecv, nowFilter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(nowRecv, nowFilter)
        updateNowBar()

        val added = Store.installCatalog(Catalog.VERSION, Catalog.items)   // [CATALOGO-1] listas de fábrica, una sola vez
        if (added > 0) toast("📡 Se añadieron $added listas de canales")
        val saved = Store.m3uLists()
        val last = Store.lastM3u
        val start = saved.firstOrNull { it.url == last } ?: saved.firstOrNull()
        intent.getStringExtra("q")?.takeIf { it.isNotBlank() }?.let { searchBox.setText(it) }   // [BUSCA-1] viene del buscador de la pantalla principal
        if (start != null) {
            loadList(start)
        } else {
            estadoSinLista()
            addListDialog()
        }
        // [FAV-INICIO-1] con la opción activa, Canales abre directo en ★ Favs (si hay favoritos y no se viene de una búsqueda)
        if (start != null && Store.favStart && !favOnly && Store.chFavs().isNotEmpty() && intent.getStringExtra("q").isNullOrBlank()) toggleFavOnly()
        if (savedInstanceState == null) { openShortcutChannel(); openShortcutGroup() }   // [ACCESO-1] [ACCESO-2] viene de un acceso directo del inicio
    }

    // ------------------------------------------------------------ [ACCESO-1] Acceso directo a un favorito en el inicio

    /** Identificador opaco del canal: el acceso directo lo guarda el sistema, así que NO lleva el enlace. */
    private fun shortId(url: String): String {
        val d = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return d.take(8).joinToString("") { "%02x".format(it) }
    }

    /** Pide a la pantalla de inicio un acceso directo al favorito [c]; no se ofrece para enlaces con usuario y clave (Xtream). */
    private fun pinShortcut(c: M3uChannel) {
        if (Xtream.isXtream(c.url) || Xtream.leakFilter(this)(c.url)) { toast("No disponible para canales con usuario y clave (por seguridad)"); return }
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) { toast("Tu pantalla de inicio no permite añadir accesos directos"); return }
        try {
            val id = shortId(c.url)
            val open = Intent(this, M3uActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("short_id", id)
            val icon = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_media_play
            val info = ShortcutInfoCompat.Builder(this, "ch_$id")
                .setShortLabel(c.name.take(24).ifBlank { "Canal" })
                .setLongLabel(c.name.take(60).ifBlank { "Canal" })
                .setIcon(shortcutIcon(c) ?: IconCompat.createWithResource(this, icon))   // [ACCESO-3] el logo del canal si ya está bajado
                .setIntent(open)
                .build()
            if (ShortcutManagerCompat.requestPinShortcut(this, info, null)) toast("📌 Confirma en la pantalla de inicio")
            else toast("No se pudo añadir el acceso directo")
        } catch (e: Exception) { toast("No se pudo añadir el acceso directo") }
    }

    /** Abre el favorito de un acceso directo (el intent solo trae el identificador); pregunta TV o teléfono como siempre. */
    private fun openShortcutChannel() {
        val id = intent.getStringExtra("short_id")
        val url = intent.getStringExtra("nfc_url")   // [NFC-1]
        if (id == null && url == null) return
        intent.removeExtra("short_id")
        intent.removeExtra("nfc_url")
        val c = Store.chFavChannels().firstOrNull { if (url != null) it.url == url else shortId(it.url) == id }
        if (c == null) { toast("Ese canal ya no está en favoritos"); return }
        openChannel(c)
    }

    /** [ACCESO-3] Icono del acceso directo: el logo del canal sobre su fondo, en un cuadrado redondeado. null si el logo aún no está en memoria (entonces se usa el icono de la app). */
    private fun shortcutIcon(c: M3uChannel): IconCompat? {
        val logo = Logos.cached(c.logo) ?: return null
        return try {
            val s = 192
            val out = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(out)
            val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            bg.color = Logos.bgFor(c.logo)
            cv.drawRoundRect(android.graphics.RectF(0f, 0f, s.toFloat(), s.toFloat()), 40f, 40f, bg)
            val k = minOf(136f / logo.width, 136f / logo.height)
            val w = logo.width * k
            val h = logo.height * k
            val dst = android.graphics.RectF((s - w) / 2f, (s - h) / 2f, (s + w) / 2f, (s + h) / 2f)
            cv.drawBitmap(logo, null, dst, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            IconCompat.createWithBitmap(out)
        } catch (e: Exception) { null }
    }

    /** [ACCESO-4] Icono del acceso directo de un grupo: mosaico con los logos de sus primeros 4 canales (los que ya están en memoria; 1 logo = centrado, 2 = mitades, 3-4 = cuadrícula 2×2). null si ninguno está listo (entonces se usa el icono de la app). */
    private fun groupIcon(name: String): IconCompat? {
        val gm = Store.chFavGroupMap()
        val logos = ArrayList<Pair<String, android.graphics.Bitmap>>()
        for (c in Store.chFavChannels()) {
            if (gm[c.url] != name || c.logo.isEmpty()) continue
            val b = Logos.cached(c.logo) ?: continue
            logos.add(Pair(c.logo, b))
            if (logos.size == 4) break
        }
        if (logos.isEmpty()) return null
        return try {
            val s = 192
            val sf = s.toFloat()
            val h = sf / 2f
            val mos = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(mos)
            val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fill.color = 0xFF37474F.toInt()
            cv.drawRect(0f, 0f, sf, sf, fill)
            val cells: List<android.graphics.RectF> = when (logos.size) {
                1 -> listOf(android.graphics.RectF(0f, 0f, sf, sf))
                2 -> listOf(android.graphics.RectF(0f, 0f, h - 2f, sf), android.graphics.RectF(h + 2f, 0f, sf, sf))
                else -> listOf(
                    android.graphics.RectF(0f, 0f, h - 2f, h - 2f), android.graphics.RectF(h + 2f, 0f, sf, h - 2f),
                    android.graphics.RectF(0f, h + 2f, h - 2f, sf), android.graphics.RectF(h + 2f, h + 2f, sf, sf))
            }
            val bmpPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
            for (i in logos.indices) {
                val url = logos[i].first
                val logo = logos[i].second
                val r = cells[i]
                fill.color = Logos.bgFor(url)
                cv.drawRect(r, fill)
                val pad = minOf(r.width(), r.height()) * 0.14f
                val k = minOf((r.width() - 2 * pad) / logo.width, (r.height() - 2 * pad) / logo.height)
                val w = logo.width * k
                val lh = logo.height * k
                val dst = android.graphics.RectF(r.centerX() - w / 2f, r.centerY() - lh / 2f, r.centerX() + w / 2f, r.centerY() + lh / 2f)
                cv.drawBitmap(logo, null, dst, bmpPaint)
            }
            val out = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val shape = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            shape.shader = android.graphics.BitmapShader(mos, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            android.graphics.Canvas(out).drawRoundRect(android.graphics.RectF(0f, 0f, sf, sf), 40f, 40f, shape)   // esquinas redondeadas con borde suave
            IconCompat.createWithBitmap(out)
        } catch (e: Exception) { null }
    }

    /** [ACCESO-2] Pide a la pantalla de inicio un acceso directo al grupo de favoritos [name]; el acceso directo solo guarda el nombre del grupo (nunca enlaces de canales). */
    private fun pinGroupShortcut(name: String) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) { toast("Tu pantalla de inicio no permite añadir accesos directos"); return }
        try {
            val open = Intent(this, M3uActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("short_group", name)
            val icon = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.ic_media_play
            val info = ShortcutInfoCompat.Builder(this, "gr_${shortId(name)}")
                .setShortLabel(name.take(24).ifBlank { "Grupo" })
                .setLongLabel("★ " + name.take(58).ifBlank { "Grupo" })
                .setIcon(groupIcon(name) ?: IconCompat.createWithResource(this, icon))   // [ACCESO-4] mosaico con los logos del grupo si ya están bajados
                .setIntent(open)
                .build()
            if (ShortcutManagerCompat.requestPinShortcut(this, info, null)) toast("📌 Confirma en la pantalla de inicio")
            else toast("No se pudo añadir el acceso directo")
        } catch (e: Exception) { toast("No se pudo añadir el acceso directo") }
    }

    /** [ACCESO-2] Abre ★ Favs ya filtrado en el grupo de un acceso directo (el intent solo trae el nombre del grupo). */
    private fun openShortcutGroup() {
        val g = intent.getStringExtra("short_group") ?: return
        intent.removeExtra("short_group")
        if (Store.chFavs().isEmpty()) { toast("Aún no tienes favoritos"); return }
        if (!favOnly) toggleFavOnly()
        if (Store.chFavGroupNames().contains(g)) { favGroup = g; applyFilter() }
        else toast("Ese grupo ya no existe")
    }

    /** [FAV-INICIO-1] Mantener pulsado «Favs»: elegir si Canales abre directo en ★ Favs. */
    private fun favStartMenu() {
        // [INTERFAZ-2b] 5 filas → 3: abrir en Favs, Mantener favoritos (nuevos y repetidos) e Importar y seguir
        val on = Store.favStart
        val dup = dupFavGroups().size
        val seguir = if (Follow.enabled(this)) "encendido" else "apagado"
        hojaFilas("★ Favs", listOf(
            fila(if (on) "✓ Canales abre en ★ Favs" else "Abrir Canales siempre en ★ Favs", if (on) "Tocar para quitarlo" else "") {
                Store.favStart = !on
                toast(if (!on) "Canales abrirá en ★ Favs" else "Canales abrirá en la lista completa")
            },
            fila("Mantener favoritos", "Días para «nuevo»: ${Store.favNewDays} · repetidos: $dup") {   // [NUEVOS-DIAS-1] [FAV-UNIR-1]
                hojaFilas("Mantener favoritos", listOf(
                    fila("Días para «nuevo»", "${Store.favNewDays}") { favNewDaysMenu() },
                    fila("Unir repetidos", "$dup") { mergeDupFavs() }
                ), { favStartMenu() })
            },
            fila("Importar y seguir", "Importar .m3u · Seguir programas: $seguir") {   // [IMPORTAR-GRUPO-1] [SEGUIR-26]
                hojaFilas("Importar y seguir", listOf(
                    fila("Importar .m3u como grupo…") { pickImportFile() },
                    fila("Seguir programas", seguir) { followMenu() }
                ), { favStartMenu() })
            }
        ))
    }

    /** [FAV-UNIR-1] Grupos de favoritos con el mismo nombre (sin acentos ni mayúsculas, sin etiquetas) y distinto enlace. Los de Xtream no entran (llevan usuario y clave). */
    private fun dupFavGroups(): List<List<M3uChannel>> {
        val leak = Xtream.leakFilter(this)
        val by = LinkedHashMap<String, MutableList<M3uChannel>>()
        for (c in Store.chFavChannels()) {
            if (Xtream.isXtream(c.url) || leak(c.url)) continue
            val k = norm(splitName(c.name).first)
            if (k.isEmpty()) continue
            by.getOrPut(k) { ArrayList() }.add(c)
        }
        return by.values.filter { it.size >= 2 }
    }

    /** [FAV-UNIR-1] Mantener pulsado «Favs» › «Unir repetidos»: de cada grupo elegido queda el de arriba y los demás pasan a ser sus respaldos (máx. 2). */
    private fun mergeDupFavs() {
        val groups = dupFavGroups()
        if (groups.isEmpty()) { toast("No hay favoritos repetidos"); return }
        val labels = Array(groups.size) { splitName(groups[it][0].name).first + " · " + groups[it].size + " fuentes" }
        val checked = BooleanArray(groups.size) { true }
        Hojas.panel(this, CastvIcons.emoji(this, "🔗 Unir: queda el de arriba y los demás pasan a respaldo"),
            view = casillaFilas(labels.toList(), checked),
            botones = listOf(
                Hojas.Boton("Unir") {
                val snap = Store.snapshotChFavs()   // [DESHACER-UNIR-1]
                var merged = 0
                var left = 0
                for (gi in groups.indices) {
                    if (!checked[gi]) continue
                    val keep = groups[gi][0]
                    for (d in groups[gi].drop(1)) {
                        val had = Store.chAlts(keep.url).any { it.url == d.url }
                        if (!had && !Store.addChAlt(keep.url, d)) { left++; continue }   // ya tiene 2 respaldos: este sigue como favorito
                        for (a in Store.chAlts(d.url)) Store.addChAlt(keep.url, a)   // sus propios respaldos pasan también si caben
                        Store.toggleChFav(d.url)
                        Store.forgetChFav(d.url)
                        merged++
                    }
                }
                favs = Store.chFavs()
                notes = Store.chNotes()
                reloadFavChannels()
                applyFilter()
                val msg = "🔗 Unidos: $merged" + (if (left > 0) " · $left no cupieron (ya hay 2 respaldos)" else "")
                if (merged == 0) {
                    toast(msg)
                } else {
                    // [DESHACER-UNIR-1] 10 segundos para volver atrás (devuelve favoritos, notas y respaldos como estaban)
                    Snackbar.make(findViewById<View>(android.R.id.content), msg, 10000)
                        .setAction("DESHACER") {
                            Store.restoreChFavs(snap)
                            favs = Store.chFavs()
                            notes = Store.chNotes()
                            reloadFavChannels()
                            applyFilter()
                            toast("↩ Unión deshecha")
                        }
                        .show()
                }
            },
                Hojas.Boton("Cancelar")
            ))
    }

    /**
     * [SEGUIR-26] Mantener pulsado «Favs» › «Seguir programas»: palabras que la app busca en la guía de tus canales favoritos
     * (próximas 24 h) para dejar puestos los avisos «⏰» sola. Los avisos puestos a mano no se tocan.
     */
    private fun followMenu() {
        val on = Follow.enabled(this)
        val ws = Follow.words(this)
        val labels = ArrayList<String>()
        labels.add(if (on) "✓ Encendido · tocar para apagar" else "Apagado · tocar para encender")
        labels.add("➕ Añadir palabra…")
        for (w in ws) labels.add("✕ $w")
        labels.add("🔄 Revisar ahora")
        labels.add(if (Follow.recording(this)) "⏺ Grabar solos: sí · tocar para apagar" else "⏺ Grabar solos: no · tocar para encender")   // [GRABA-PALABRAS-1]
        labels.add("ℹ Cómo funciona")
        Hojas.lista(this, "⏰ Seguir programas", labels.toTypedArray()) { i ->
                when {
                    i == 0 -> followToggle(!on)
                    i == 1 -> followAddWord()
                    i in 2 until 2 + ws.size -> {
                        val w = ws[i - 2]
                        Follow.removeWord(this, w)
                        toast("Quitada «$w» y sus avisos")
                        followMenu()
                    }
                    i == 2 + ws.size -> followNow()
                    i == 3 + ws.size -> {   // [GRABA-PALABRAS-1]
                        val rec = !Follow.recording(this)
                        Follow.setRecording(this, rec)
                        if (rec && on) followNow() else {
                            toast(if (rec) "Grabará solo cuando «Seguir programas» esté encendido" else "Ya no graba solo: se quitaron esas grabaciones")
                            followMenu()
                        }
                    }
                    else -> Hojas.panel(this, "⏰ Seguir programas",
                        message = "Escribe palabras (por ejemplo «Champions» o «noticias»). Cuando la guía de tus canales ★ favoritos " +
                            "traiga un programa con esa palabra en las próximas 24 horas, CASTV deja puesto el aviso ⏰ sola.\n\n" +
                            "• Se revisa cada vez que se carga o actualiza la guía en Canales (con datos móviles, solo con «Actualizar ya» en 📅).\n" +
                            "• Si quitas una palabra o lo apagas, se quitan los avisos que puso. Los que pusiste tú a mano no se tocan.\n" +
                            "• Si quitas un aviso, no vuelve a ponerse.\n" +
                            "• «Grabar solos» graba esos programas (hasta ${RecSchedule.MAX_AUTO}, sin pisar otras grabaciones y con 1 GB libre). Deja el teléfono encendido y a CASTV sin ahorro de batería.\n" +
                            "• Los avisos pueden llegar con unos minutos de retraso si el teléfono ahorra batería. Máximo ${Follow.MAX_AUTO} avisos.",
                        botones = listOf(
                            Hojas.Boton("Entendido") { followMenu() }
                        ))
                }
            }
    }

    private fun followToggle(on: Boolean) {
        if (on && !androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33) {
                androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
            }
            toast("Activa las notificaciones de CASTV y vuelve a encender «Seguir programas»")
            return
        }
        Follow.setEnabled(this, on)
        if (!on) { toast("Seguir programas apagado: se quitaron sus avisos"); return }
        if (Follow.words(this).isEmpty()) { followAddWord(); return }
        followNow()
    }

    private fun followAddWord() {
        val inp = EditText(this)
        inp.hint = "Palabra o programa (por ejemplo: Champions)"
        inp.setSingleLine(true)
        inp.inputType = InputType.TYPE_CLASS_TEXT
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(inp, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        Hojas.panel(this, "➕ Palabra a seguir",
            view = box,
            botones = listOf(
                Hojas.Boton("Añadir") {
                val err = Follow.addWord(this, inp.text.toString())
                if (err != null) { toast(err); followMenu(); return@Boton }
                if (!Follow.enabled(this)) Follow.setEnabled(this, true)
                followNow()
            },
                Hojas.Boton("Cancelar") { followMenu() }
            ),
            foco = inp,
            onCancel = { followMenu() })
    }

    /** [SEGUIR-26] Revisa la guía ya cargada y dice qué dejó puesto. */
    private fun followNow() {
        thread {
            val res = followSync()
            runOnUiThread { if (!isFinishing) { toast(res); followMenu() } }
        }
    }

    /** [NUEVOS-DIAS-1] Cuántos días cuenta un favorito como «nuevo» (mantener pulsado «Favs» o el chip «🆕 Nuevos»). */
    private fun favNewDaysMenu() {
        val opts = intArrayOf(3, 7, 14, 30)
        val cur = Store.favNewDays
        Hojas.lista(this, "🆕 Días para «nuevo»", Array(opts.size) { (if (opts[it] == cur) "✓ " else "") + "${opts[it]} días" }) { i ->
                Store.favNewDays = opts[i]
                if (favOnly) applyFilter()
            }
    }

    // ------------------------------------------------------------ Listas

    private fun loadList(l: M3uList) {
        if (checking) stopCheck(null)   // [CHECK-1]
        current = l
        regionName = null   // [EPG-REGION-1]
        regionLists = emptyList()
        Epg.clear()   // [EPG-1] la guía de la lista anterior no se mezcla con esta
        Store.lastM3u = l.url
        listBtn.text = "📡 ${l.name} ▾"
        statusView.text = ""
        channels = emptyList()
        normNames = emptyList()
        shown = emptyList()
        groupFilter = null
        moodFilter = -1   // [ESTILO-3]
        groupBtn.text = "Grupo: Todos ▾"
        chAdapter.notifyDataSetChanged()
        refreshMoods()   // [ESTILO-3] lista vacía: la fila se esconde
        estadoLista = { Estados.cargando(this, "Descargando lista…") }
        pintarEstado()
        val real = if (Xtream.isXtream(l.url)) Xtream.playlistUrl(this, l.url) else l.url   // [XTREAM-1] enlace con usuario y clave solo para descargar
        if (real == null) {
            estadoLista = { Estados.bloque(this, R.drawable.ic_mas_link, "Falta tu usuario y clave",
                "No viajan en los respaldos.", "Escribir usuario y clave") { xtreamDialog(l.name, l.url) } }
            pintarEstado()
            xtreamDialog(l.name, l.url)
            return
        }
        val gen = ++loadGen
        val cache = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
        thread {
            var text: String? = null
            var offline = false
            var bad = false                          // [LISTA-VAL-1] la descarga llegó vacía o dañada
            var pre: List<M3uChannel>? = null        // [LISTA-VAL-1] ya parseada (no se parsea dos veces)
            try {
                val t = M3uParser.download(real)
                val p = M3uParser.parse(t)
                if (p.isNotEmpty()) {
                    text = t
                    pre = p
                    try { cache.writeText(t) } catch (e: Exception) { }
                } else {
                    // [LISTA-VAL-1] no se pisa la copia buena con algo vacío o dañado
                    bad = true
                    DebugLog.add("M3U: la lista nueva llegó vacía o dañada, se conserva la anterior: ${l.url}")
                }
            } catch (e: Exception) {
                DebugLog.add("M3U: no se pudo descargar ${l.url}: ${e.javaClass.simpleName}: ${e.message}")
            }
            if (text == null && cache.exists()) {
                try { text = cache.readText(); offline = true } catch (x: Exception) { }
            }
            val body = text
            val parsed = pre ?: (if (body != null) M3uParser.parse(body) else emptyList())
            val list = parsed.distinctBy { it.url }   // [CATALOGO-1] sin enlaces repetidos
            Store.backfillChFavs(list)   // [FAV-1] completa el nombre de los favoritos de esta lista
            if (list.size != parsed.size) DebugLog.add("M3U: ${l.name}: ${parsed.size - list.size} repetidos quitados")
            val names = list.map { norm(it.name) }
            runOnUiThread {
                if (isFinishing || gen != loadGen) return@runOnUiThread
                channels = list
                normNames = names
                fromCache = offline
                cacheNote = if (bad) " · lista nueva dañada (copia guardada)" else " · sin conexión (copia guardada)"   // [LISTA-VAL-1]
                estadoLista = if (body == null) {
                    { Estados.error(this, if (bad) "La lista llegó vacía o dañada. Revisa el enlace." else "Revisa el enlace y tu conexión.") { loadList(l) } }
                } else if (list.isEmpty()) {
                    { Estados.bloque(this, R.drawable.ic_nav_channels, "Lista sin canales", "La lista no tiene canales http/https.") }
                } else null
                applyFilter()
            }
            loadEpg(l, body, list, gen, false)   // [EPG-1] ya en el hilo aparte, después de mostrar la lista
        }
    }

    /** [EPG-1] Carga la guía (copia reciente o descarga). Llamar desde un hilo aparte. Con datos móviles solo se descarga si [force]. */
    private fun loadEpg(l: M3uList, body: String?, list: List<M3uChannel>, gen: Int, force: Boolean): String {
        if (!Epg.enabled(this)) return "apagada"
        if (list.isEmpty()) return "sin canales"
        val urls = Epg.sources(this, l.url, body)
        val res = Epg.load(this, l.url, urls, list, force, force || !onMobileData()) { gen == loadGen && !isFinishing }
        if (gen == loadGen) followSync()   // [SEGUIR-26] con la guía al día, se ponen los avisos de las palabras seguidas
        runOnUiThread {
            if (!isFinishing && gen == loadGen) {
                chAdapter.notifyDataSetChanged()
                refreshSections()
            }
        }
        return res
    }

    /** [SEGUIR-26] Pone al día los avisos de «Seguir programas» con la guía cargada. Llamar desde un hilo aparte. */
    private fun followSync(): String =
        try { Follow.sync(this, Store.chFavChannels()) } catch (e: Exception) { DebugLog.err("SEGUIR-26", e); "No se pudo revisar la guía" }

    /** [EPG-1] Recuadro 📅: de dónde sale la guía, pegar una URL XMLTV propia y actualizar ya. */
    private fun guideDialog() {
        val l = current
        if (l == null) {
            val rn = regionName
            if (rn != null) regionGuideDialog(rn, regionLists) else toast("Elige una lista o una región para ver su guía")   // [EPG-REGION-1]
            return
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val info = TextView(this)
        val src = if (Epg.lastSource.isEmpty()) "" else "Fuente: ${Epg.lastSource}.\n"
        val res = if (Epg.lastResult.isEmpty()) "" else "Último intento: ${Epg.lastResult}.\n"
        info.text = src + res + Epg.info()
        info.textSize = Tipo.SECUNDARIO
        info.setTextColor(mutedColor)
        box.addView(info)
        val urlIn = EditText(this)
        urlIn.hint = "URL de guía propia (.xml o .xml.gz), opcional"
        urlIn.setSingleLine(true)
        urlIn.inputType = InputType.TYPE_TEXT_VARIATION_URI
        urlIn.setText(Epg.manualUrl(this, l.url))
        box.addView(urlIn)
        Hojas.panel(this, "Guía de programación",
            view = box,
            botones = listOf(
                Hojas.Boton("Guardar y actualizar") {
                val u = urlIn.text.toString().trim()
                if (u.isNotEmpty() && !u.startsWith("http://") && !u.startsWith("https://")) {
                    toast("El enlace debe empezar con http:// o https://")
                } else {
                    Epg.setManualUrl(this, l.url, u)
                    refreshEpg(l)
                }
            },
                Hojas.Boton("Actualizar ya") { refreshEpg(l) },
                Hojas.Boton("Cerrar")
            ))
    }

    /** [EPG-1] Descarga la guía otra vez (sin usar la copia reciente, también con datos móviles). */
    private fun refreshEpg(l: M3uList) {
        if (!Epg.enabled(this)) { toast("Activa la guía en Ajustes › Video"); return }
        val gen = loadGen
        val list = channels
        toast("📅 Actualizando la guía…")
        thread {
            var body: String? = null
            try {
                val f = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                if (f.exists()) body = f.readText()
            } catch (e: Exception) { }
            val res = loadEpg(l, body, list, gen, true)
            runOnUiThread { if (!isFinishing) toast("📅 " + res) }
        }
    }

    /** [EPG-REGION-1] Guía de «toda la región»: junta las guías de las cabeceras de sus listas. Llamar desde un hilo aparte. */
    private fun loadEpgRegion(name: String, heads: List<List<String>>, list: List<M3uChannel>, gen: Int, force: Boolean): String {
        if (!Epg.enabled(this)) return "apagada"
        if (list.isEmpty()) return "sin canales"
        val urls = Epg.regionSources(heads)
        val res = if (urls.isEmpty()) {
            val r = "las listas de esta región no traen guía"
            Epg.lastResult = r
            DebugLog.add("EPG: $r")
            r
        } else {
            Epg.load(this, "region:" + name, urls, list, force, force || !onMobileData()) { gen == loadGen && !isFinishing }
        }
        if (gen == loadGen && urls.isNotEmpty()) followSync()   // [SEGUIR-26]
        runOnUiThread {
            if (!isFinishing && gen == loadGen) {
                chAdapter.notifyDataSetChanged()
                refreshSections()
            }
        }
        return res
    }

    /** [EPG-REGION-1] Recuadro 📅 de una región: de dónde sale la guía y «Actualizar ya». Sin URL propia (eso es por lista). */
    private fun regionGuideDialog(name: String, lists: List<M3uList>) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val info = TextView(this)
        val src = if (Epg.lastSource.isEmpty()) "" else "Fuente: ${Epg.lastSource}.\n"
        val res = if (Epg.lastResult.isEmpty()) "" else "Último intento: ${Epg.lastResult}.\n"
        info.text = src + res + Epg.info() + "\n\nPara pegar una URL de guía propia, abre una sola lista."
        info.textSize = Tipo.SECUNDARIO
        info.setTextColor(mutedColor)
        box.addView(info)
        Hojas.panel(this, "Guía de la región",
            view = box,
            botones = listOf(
                Hojas.Boton("Actualizar ya") { refreshEpgRegion(name, lists) },
                Hojas.Boton("Cerrar")
            ))
    }

    /** [EPG-REGION-1] Descarga otra vez la guía de la región (sin la copia reciente, también con datos móviles). */
    private fun refreshEpgRegion(name: String, lists: List<M3uList>) {
        if (!Epg.enabled(this)) { toast("Activa la guía en Ajustes › Video"); return }
        val gen = loadGen
        val list = channels
        toast("📅 Actualizando la guía…")
        thread {
            val heads = lists.map { l ->
                try {
                    val f = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                    if (f.exists()) M3uParser.epgUrls(f.readText(), 300) else emptyList()
                } catch (e: Exception) { emptyList<String>() }
            }
            val res = loadEpgRegion(name, heads, list, gen, true)
            runOnUiThread { if (!isFinishing) toast("📅 " + res) }
        }
    }

    private fun chooseList() {
        val saved = Store.m3uLists()
        if (saved.isEmpty()) {
            addListDialog()
            return
        }
        // [REGIONES-1a] nivel 1: regiones y categorías; nivel 2: las listas de la región elegida
        val groups = Regions.ORDER
            .map { r -> r to saved.filter { Regions.regionOf(it.url) == r } }
            .filter { it.second.isNotEmpty() }
        if (groups.size <= 1) {
            showListsOf(saved, "Mis listas M3U", false)
            return
        }
        val labels = ArrayList<String>()
        for ((r, l) in groups) labels.add("$r (${l.size})")
        labels.add("📋 Ver todas (${saved.size})")
        labels.add("🔎 Buscar en todas mis listas")   // [BUSCA-TODO-1]
        hojaFilas("Regiones y categorías", Array<CharSequence>(labels.size) { if (it >= groups.size) CastvIcons.emoji(this, labels[it]) else labels[it] }.toList(),
            extra = listOf(Hojas.Boton("＋ Nueva") { addListDialog() })) { which ->   // [ICONOS-12] solo las dos filas fijas, no los nombres de región
                if (which == groups.size + 1) loadAllCached(saved)   // [BUSCA-TODO-1]
                else if (which == groups.size) showListsOf(saved, "Todas mis listas", true)
                else showListsOf(groups[which].second, groups[which].first, true, groups[which].first)   // [REGIONES-1b]
            }
    }

    /** [REGIONES-1a] Lista de listas; con "← Regiones" vuelve al nivel 1. */
    private fun showListsOf(lists: List<M3uList>, title: String, canGoBack: Boolean, regionName: String? = null) {
        // [REGIONES-1b2] "Toda la región" va como primera fila (arriba) para que Cerrar y ← Regiones quepan en una fila
        val names = lists.map { it.name }.toMutableList()
        if (regionName != null) names.add(0, "🌐 Toda la región (${lists.size} listas)")
        hojaFilas(title, Array<CharSequence>(names.size) { if (regionName != null && it == 0) CastvIcons.emoji(this, names[0]) else names[it] }.toList(),
            extra = listOf(if (canGoBack) Hojas.Boton("← Regiones") { chooseList() } else Hojas.Boton("＋ Nueva") { addListDialog() })) { which ->   // [ICONOS-12] solo «Toda la región», no los nombres de las listas
                if (regionName != null && which == 0) loadRegion(lists, regionName)
                else loadList(lists[if (regionName != null) which - 1 else which])
            }
    }

    /** [REGIONES-1b] Descarga y une todas las listas de una región o categoría, sin repetidos por enlace de stream. */
    private fun loadRegion(lists: List<M3uList>, name: String) {
        if (lists.isEmpty()) return
        if (checking) stopCheck(null)   // [CHECK-1]
        current = null
        regionName = name   // [EPG-REGION-1] la guía de la región se arma con las cabeceras de sus listas
        regionLists = lists
        Epg.clear()   // [EPG-1] la guía de la lista anterior no se mezcla con esta
        groupFilter = null
        moodFilter = -1   // [ESTILO-3]
        groupBtn.text = "Grupo: Todos ▾"
        listBtn.text = "🌐 ${name.trimStart { !it.isLetterOrDigit() }} · toda ▾"   // [PULIDO-3a] un solo icono
        channels = emptyList()
        normNames = emptyList()
        shown = emptyList()
        fromCache = false
        refreshMoods()   // [ESTILO-3]
        statusView.text = ""
        chAdapter.notifyDataSetChanged()
        estadoLista = { Estados.cargando(this, "Descargando ${lists.size} listas…") }
        pintarEstado()
        val gen = ++loadGen
        val total = lists.size
        val results = arrayOfNulls<List<M3uChannel>>(total)
        val heads = arrayOfNulls<List<String>>(total)   // [EPG-REGION-1] guías de la cabecera de cada lista
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val failed = java.util.concurrent.atomic.AtomicInteger(0)
        val kept = java.util.concurrent.atomic.AtomicInteger(0)   // [LISTA-VAL-1] listas que llegaron dañadas y usaron su copia
        val normCache = java.util.concurrent.ConcurrentHashMap<String, String>()
        val applied = IntArray(1)   // solo se toca en el hilo de la interfaz
        val pool = Executors.newFixedThreadPool(4)
        for (idx in 0 until total) {
            pool.execute {
                if (gen != loadGen) return@execute
                val l = lists[idx]
                val cache = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                var text: String? = null
                var pre: List<M3uChannel>? = null   // [LISTA-VAL-1] ya parseada
                try {
                    val t = M3uParser.download(l.url)
                    val p = M3uParser.parse(t)
                    if (p.isNotEmpty()) {
                        text = t
                        pre = p
                        try { cache.writeText(t) } catch (e: Exception) { }
                    } else {
                        // [LISTA-VAL-1] no se pisa la copia buena con algo vacío o dañado
                        kept.incrementAndGet()
                        DebugLog.add("M3U región: la lista nueva llegó vacía o dañada, se conserva la anterior: ${l.url}")
                    }
                } catch (e: Exception) {
                    DebugLog.add("M3U región: no se pudo descargar ${l.url}: ${e.javaClass.simpleName}: ${e.message}")
                }
                if (text == null && cache.exists()) {
                    try { text = cache.readText() } catch (x: Exception) { }
                }
                val body = text
                if (body == null) failed.incrementAndGet()
                val parsed = pre ?: (if (body != null) M3uParser.parse(body) else emptyList())
                synchronized(results) {
                    results[idx] = parsed
                    heads[idx] = if (body != null) M3uParser.epgUrls(body, 300) else emptyList()   // [EPG-REGION-1]
                }
                val n = done.incrementAndGet()
                // Une todo lo que ya llegó, en el orden de las listas (el primero que trae un enlace gana)
                val merged = LinkedHashMap<String, M3uChannel>()
                var dupes = 0
                var capped = false
                synchronized(results) {
                    loop@ for (r in results) {
                        if (r == null) continue
                        for (c in r) {
                            if (merged.containsKey(c.url)) { dupes++; continue }
                            if (merged.size >= regionMax) { capped = true; break@loop }
                            merged[c.url] = c
                        }
                    }
                }
                val list = ArrayList(merged.values)
                val names = list.map { normCache.getOrPut(it.url) { norm(it.name) } }
                if (n == total) {
                    DebugLog.add("M3U región $name: $total listas, ${list.size} canales, $dupes repetidos quitados" +
                        (if (failed.get() > 0) ", ${failed.get()} sin conexión" else "") + (if (capped) ", tope de $regionMax" else ""))
                    Store.backfillChFavs(list)   // [FAV-1]
                    pool.shutdown()
                }
                runOnUiThread {
                    if (isFinishing || gen != loadGen || n <= applied[0]) return@runOnUiThread
                    applied[0] = n
                    channels = list
                    normNames = names
                    if (n == total) estadoLista = if (list.isEmpty()) {
                        { Estados.error(this, "No llegó ningún canal. Revisa tu conexión.") { loadRegion(lists, name) } }
                    } else null
                    applyFilter()
                    if (!favOnly) {
                        val vn = visibleCount(list)   // [OCULTAR-1]
                        statusView.text = if (n < total) "Descargando $n de $total listas… · $vn canales"
                            else "$vn canales de $total listas (sin repetidos)" +
                                (if (failed.get() > 0) " · ${failed.get()} sin conexión" else "") +
                                (if (kept.get() > 0) " · ${kept.get()} con copia anterior" else "") +   // [LISTA-VAL-1]
                                (if (capped) " · tope de $regionMax" else "")
                    }
                }
                // [EPG-REGION-1] ya mostrada la región completa, se carga su guía (sigue en este hilo aparte)
                if (n == total && gen == loadGen) {
                    val hs = synchronized(results) { heads.map { it ?: emptyList() } }
                    loadEpgRegion(name, hs, list, gen, false)
                }
            }
        }
        pool.shutdown()   // deja terminar lo ya pedido y no acepta más
    }

    /**
     * [BUSCA-TODO-1] Une, SIN descargar nada, las copias guardadas de todas mis listas (las que ya se abrieron alguna vez)
     * para buscar en todas a la vez con el buscador de siempre. Sin repetidos por enlace; mismo tope que una región.
     * La guía solo se lee de su copia (nunca se descarga sola); con «Actualizar ya» en 📅 se baja, como en una región.
     */
    private fun loadAllCached(lists: List<M3uList>) {
        if (lists.isEmpty()) return
        if (checking) stopCheck(null)   // [CHECK-1]
        val name = "Todas mis listas"
        current = null
        regionName = name
        regionLists = lists
        Epg.clear()
        groupFilter = null
        moodFilter = -1
        groupBtn.text = "Grupo: Todos ▾"
        listBtn.text = "🔎 $name ▾"
        channels = emptyList()
        normNames = emptyList()
        shown = emptyList()
        fromCache = false
        refreshMoods()
        statusView.text = ""
        chAdapter.notifyDataSetChanged()
        estadoLista = { Estados.cargando(this, "Leyendo las copias guardadas…") }
        pintarEstado()
        val gen = ++loadGen
        thread {
            val merged = LinkedHashMap<String, M3uChannel>()
            val heads = ArrayList<List<String>>()
            var withCopy = 0
            var dupes = 0
            var capped = false
            for (l in lists) {
                if (gen != loadGen) return@thread
                val f = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                if (!f.exists()) continue
                val body: String = try { f.readText() } catch (e: Exception) { continue }
                val parsed = M3uParser.parse(body)
                if (parsed.isEmpty()) continue
                withCopy++
                heads.add(M3uParser.epgUrls(body, 300))
                for (c in parsed) {
                    if (merged.containsKey(c.url)) { dupes++; continue }
                    if (merged.size >= regionMax) { capped = true; break }
                    merged[c.url] = c
                }
            }
            val missing = lists.size - withCopy
            val list = ArrayList(merged.values)
            val names = list.map { norm(it.name) }
            DebugLog.add("M3U todas: $withCopy listas con copia, ${list.size} canales, $dupes repetidos quitados" +
                (if (missing > 0) ", $missing sin copia" else "") + (if (capped) ", tope de $regionMax" else ""))
            runOnUiThread {
                if (isFinishing || gen != loadGen) return@runOnUiThread
                channels = list
                normNames = names
                fromCache = list.isNotEmpty()
                cacheNote = " · de $withCopy listas" + (if (missing > 0) " ($missing sin copia)" else "") + (if (capped) " · tope de $regionMax" else "")
                estadoLista = if (list.isEmpty()) {
                    { Estados.bloque(this, R.drawable.ic_nav_channels, "Sin copias guardadas",
                        "Abre una lista (o «Toda la región») una vez para poder buscar en ella.") }
                } else null
                applyFilter()
                if (list.isEmpty()) {
                    statusView.text = ""
                } else {
                    searchBox.requestFocus()
                    try {
                        (getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                            .showSoftInput(searchBox, 0)
                    } catch (e: Exception) { }
                }
            }
            if (list.isNotEmpty() && Epg.enabled(this)) {
                // la guía solo de su copia guardada (allowNet = false): así se puede buscar también por programa
                Epg.load(this, "region:" + name, Epg.regionSources(heads), list, false, false) { gen == loadGen && !isFinishing }
                if (gen == loadGen) followSync()   // [SEGUIR-26]
                runOnUiThread {
                    if (!isFinishing && gen == loadGen) applyFilter()
                }
            }
            Store.backfillChFavs(list)   // [FAV-1]
        }
    }

    private fun addListDialog() {
        val firstTime = Store.m3uLists().isEmpty()
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.hint = "Nombre (ej. Canales gratis)"
        nameIn.setSingleLine(true)
        val urlIn = EditText(this)
        urlIn.hint = "https://…/lista.m3u"
        urlIn.setSingleLine(true)
        urlIn.inputType = InputType.TYPE_TEXT_VARIATION_URI
        if (firstTime) {
            // Lista de canales gratuitos (emisión abierta) para probar
            nameIn.setText("Free-TV (gratis)")
            urlIn.setText(freeTvUrl)
        }
        box.addView(nameIn)
        box.addView(urlIn)
        var addDlg: BottomSheetDialog? = null
        val qrLink = TextView(this)   // [QR-1] pasar la lista desde otro dispositivo
        qrLink.text = "📲 Desde otro dispositivo (QR)"
        qrLink.textSize = Tipo.FILA
        qrLink.setTextColor(accent())
        qrLink.setPadding(0, dp(8), 0, dp(8))
        qrLink.minHeight = dp(56)   // [VISUAL-5] 48 dp de toque y el mismo aire de antes arriba
        qrLink.gravity = Gravity.CENTER_VERTICAL
        qrLink.setOnClickListener { addDlg?.dismiss(); startQr() }
        box.addView(qrLink)
        val curList = current
        if (curList != null) {   // [QR-2a] enviar la lista abierta a otro móvil
            val sendLink = TextView(this)
            sendLink.text = "📤 Enviar esta lista a otro teléfono"
            sendLink.textSize = Tipo.FILA
            sendLink.setTextColor(accent())
            sendLink.setPadding(0, dp(8), 0, dp(8))
            sendLink.minHeight = dp(48)   // [VISUAL-5]
            sendLink.gravity = Gravity.CENTER_VERTICAL
            sendLink.setOnClickListener { addDlg?.dismiss(); sendList(curList) }
            box.addView(sendLink)
        }
        addDlg = Hojas.panel(this, "Añadir lista M3U",
            view = box,
            botones = listOf(
                Hojas.Boton("Guardar y abrir") {
                val u = urlIn.text.toString().trim()
                if (!u.startsWith("http://") && !u.startsWith("https://")) {
                    toast("El enlace debe empezar con http:// o https://")
                } else {
                    var n = nameIn.text.toString().trim()
                    if (n.isEmpty()) n = android.net.Uri.parse(u).host ?: "Lista"
                    Store.addM3uList(n, u)
                    loadList(M3uList(n, u))
                }
            },
                Hojas.Boton("🔑 Xtream") { xtreamDialog(null, null) },
                Hojas.Boton("Cancelar")
            ))
    }

    /** [QR-1] Comprueba que el servidor de CASTV responde y, si sí, abre el recuadro con el QR. */
    private fun startQr(onReady: (String) -> Unit = { showQrDialog(it) }) {   // [QR-2a] onReady: qué recuadro abrir
        val ip = CastvNet.localIpAddress(null)
        if (ip == null) { toast("Conéctate a un Wi-Fi para usar esto"); return }
        thread {
            val ok = try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", ServerPort.port), 700) }
                true
            } catch (e: Exception) { false }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (ok) onReady(ip) else toast("El servidor de CASTV no está activo. Abre la pantalla principal y vuelve a intentarlo.")
            }
        }
    }

    /** [QR-1] Recuadro con el QR y la dirección. Se cierra solo al recibir la lista, a los 5 minutos o con «Cerrar». */
    private fun showQrDialog(ip: String) {
        var dlg: BottomSheetDialog? = null
        val tok = QrAdd.open { name, url ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                dlg?.dismiss()
                val n = if (name.isEmpty()) (android.net.Uri.parse(url).host ?: "Lista") else name
                Store.addM3uList(n, url)
                loadList(M3uList(n, url))
                toast("📲 Lista recibida: $n")
            }
        }
        val addr = "http://$ip:${ServerPort.port}/qr/$tok"
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val bmp = QrImage.make(addr, dp(240))
        if (bmp != null) {
            val img = ImageView(this)
            img.setImageBitmap(bmp)
            box.addView(img, LinearLayout.LayoutParams(dp(240), dp(240)))
        }
        val t = TextView(this)
        t.text = "Con otro teléfono u ordenador del mismo Wi-Fi, escanea el QR o abre:\n$addr\n\nSe cierra solo al recibir la lista o en 5 minutos."
        t.textSize = Tipo.SECUNDARIO
        t.setTextColor(mutedColor)
        t.setPadding(0, dp(12), 0, 0)
        t.setTextIsSelectable(true)
        box.addView(t)
        dlg = Hojas.panel(this, "Desde otro dispositivo",
            view = box,
            botones = listOf(
                Hojas.Boton("Cerrar")
            ),
            onDismiss = { QrAdd.close("recuadro cerrado") })
        val d = dlg
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (d != null && d.isShowing) d.dismiss() }, 5L * 60_000L)
    }

    /** [QR-2a] Envía la lista abierta a otro móvil. Las listas con usuario y clave no se envían: se explica por qué. */
    private fun sendList(l: M3uList) {
        val why = QrSend.check(l.url)
        if (why != null) {
            Hojas.aviso(this, "No se puede enviar esta lista", why, "Entendido")
            return
        }
        startQr { ip -> showSendDialog(ip, l) }
    }

    /** [QR-2a] Recuadro con el QR y la dirección de envío. Se cierra solo al entregar la lista, a los 5 minutos o con «Cerrar». */
    private fun showSendDialog(ip: String, l: M3uList) {
        var dlg: BottomSheetDialog? = null
        val tok = QrSend.open(l.name, l.url) {
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                dlg?.dismiss()
                toast("📤 Lista enviada: ${l.name}")
            }
        }
        if (tok == null) { toast("Esta lista no se puede enviar"); return }
        val addr = "http://$ip:${ServerPort.port}/send/$tok"
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val bmp = QrImage.make(addr, dp(240))
        if (bmp != null) {
            val img = ImageView(this)
            img.setImageBitmap(bmp)
            box.addView(img, LinearLayout.LayoutParams(dp(240), dp(240)))
        }
        val t = TextView(this)
        t.text = "Con el otro teléfono del mismo Wi-Fi, escanea el QR o abre:\n$addr\n\nSe cierra sola al entregar la lista o en 5 minutos."
        t.textSize = Tipo.SECUNDARIO
        t.setTextColor(mutedColor)
        t.setPadding(0, dp(12), 0, 0)
        t.setTextIsSelectable(true)
        box.addView(t)
        dlg = Hojas.panel(this, "Enviar «${l.name}»",
            view = box,
            botones = listOf(
                Hojas.Boton("Cerrar")
            ),
            onDismiss = { QrSend.close("recuadro cerrado") })
        val d = dlg
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (d != null && d.isShowing) d.dismiss() }, 5L * 60_000L)
    }

    /** [XTREAM-1] Lista de un proveedor Xtream: servidor, usuario y clave. Con [reuse] se vuelve a poner el acceso de una lista existente. */
    private fun xtreamDialog(name: String?, reuse: String?) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.hint = "Nombre (ej. Mi proveedor)"
        nameIn.setSingleLine(true)
        if (name != null) nameIn.setText(name)
        val srvIn = EditText(this)
        srvIn.hint = "Servidor: http://servidor:puerto"
        srvIn.setSingleLine(true)
        srvIn.inputType = InputType.TYPE_TEXT_VARIATION_URI
        val userIn = EditText(this)
        userIn.hint = "Usuario"
        userIn.setSingleLine(true)
        userIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val passIn = EditText(this)
        passIn.hint = "Clave"
        passIn.setSingleLine(true)
        passIn.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        box.addView(nameIn)
        box.addView(srvIn)
        box.addView(userIn)
        box.addView(passIn)
        Hojas.panel(this, "Lista Xtream",
            message = "El usuario y la clave se guardan solo en este teléfono: no entran en respaldos ni en el /log.",
            view = box,
            botones = listOf(
                Hojas.Boton("Guardar y abrir") {
                val s = srvIn.text.toString()
                val u = userIn.text.toString().trim()
                val p = passIn.text.toString()
                if (!Xtream.validServer(s)) {
                    toast("El servidor debe empezar con http:// o https://")
                } else if (u.isEmpty() || p.isEmpty()) {
                    toast("Falta el usuario o la clave")
                } else {
                    val url = Xtream.save(this, s, u, p, reuse)
                    var n = nameIn.text.toString().trim()
                    if (n.isEmpty()) n = android.net.Uri.parse(Xtream.cleanServer(s)).host ?: "Xtream"
                    Store.addM3uList(n, url)
                    loadList(M3uList(n, url))
                }
            },
                Hojas.Boton("Cancelar")
            ))
    }

    private fun removeCurrent() {
        val cur = current ?: run { toast("Elige una lista para quitarla"); return }   // [REGIONES-1b]
        Hojas.confirm(this, "¿Quitar la lista?", "«${cur.name}» se quitará de tus listas (los canales no se borran de internet).", "Quitar") {
                Store.removeM3uList(cur.url)
                if (Xtream.isXtream(cur.url)) Xtream.remove(this, cur.url)   // [XTREAM-1] también se borra su usuario y clave
                try { File(cacheDir, "m3u_" + cur.url.hashCode() + ".txt").delete() } catch (e: Exception) { }
                Epg.forget(this, cur.url)   // [EPG-1] su URL de guía y su copia
                current = null
                val next = Store.m3uLists().firstOrNull()
                if (next != null) {
                    loadList(next)
                } else {
                    loadGen++
                    channels = emptyList()
                    normNames = emptyList()
                    shown = emptyList()
                    listBtn.text = "📡 Sin lista ▾"
                    chAdapter.notifyDataSetChanged()
                    estadoSinLista()
                }
            }
    }

    // ------------------------------------------------------------ Filtros

    /**
     * [FAV-HUECO-1] Con ★ Favs la fila lleva un botón más («▶ Reproducir») y el texto de estado se quedaba sin ancho: se partía
     * letra por letra, la fila crecía y la lista de favoritos salía de la pantalla. Con ★ Favs el texto va en su propia línea, encima de los botones.
     */
    private fun placeStatus(top: Boolean) {
        if (!::statusBox.isInitialized || statusOnTop == top) return
        statusOnTop = top
        (statusView.parent as? ViewGroup)?.removeView(statusView)
        if (top) statusBox.addView(statusView, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        else statusRowV.addView(statusView, 0, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    /** [ESTADOS-6b] Con canales a la vista no hay bloque; si no, el de favoritos, el de filtros o el de la carga. */
    private fun pintarEstado() {
        if (!::estadoBox.isInitialized) return
        estadoBox.removeAllViews()
        if (shown.isNotEmpty()) return
        val v: View? = if (favOnly && favChannels.isEmpty())
            Estados.bloque(this, R.drawable.ic_vp_star, "Aún no tienes favoritos", "Marca ★ en un canal.")
        else if (favOnly || channels.isNotEmpty()) {
            val filtrado = searchBox.text.toString().isNotBlank() || (!favOnly && (groupFilter != null || moodFilter >= 0)) ||
                (favOnly && (favGroup != null || favNew))
            if (filtrado) Estados.bloque(this, R.drawable.ic_search, "Sin resultados",
                "No hay canales con esa búsqueda o esos filtros.", "Quitar filtros") { quitarFiltros() }
            else Estados.bloque(this, R.drawable.ic_nav_channels, "No hay canales para mostrar", "Puede que estén ocultos.")
        } else estadoLista?.invoke()
        if (v != null) estadoBox.addView(v)
    }

    private fun quitarFiltros() {
        groupFilter = null
        moodFilter = -1
        favGroup = null
        favNew = false
        groupBtn.text = "Grupo: Todos ▾"
        searchBox.setText("")
        applyFilter()
    }

    private fun estadoSinLista() {
        estadoLista = { Estados.bloque(this, R.drawable.ic_nav_channels, "Sin listas",
            "Añade una lista M3U (enlace).", "Añadir lista") { addListDialog() } }
        statusView.text = ""
        pintarEstado()
    }

    private fun applyFilter() {
        val toks = norm(searchBox.text.toString()).split(' ').filter { it.isNotEmpty() }
        val g = groupFilter
        val mood = moodFilter   // [ESTILO-3]
        val out = ArrayList<M3uChannel>()
        val byProg = toks.isNotEmpty() && Epg.enabled(this)   // [EPG-BUSCAR-1] también se busca en el programa de ahora
        // [FAV-1] con ★ Favs activo la base son los favoritos de TODAS las listas
        val base = if (favOnly) favChannels else channels
        val baseNames = if (favOnly) favNorm else normNames
        var fgm: Map<String, String>? = null   // [FAV-GRUPOS-1]
        if (favOnly && favGroup != null) {
            val gm = Store.chFavGroupMap()
            val fg = favGroup
            val gone = if (fg == "") favChannels.all { gm.containsKey(it.url) } else (fg != null && !gm.containsValue(fg))
            if (gone) favGroup = null else fgm = gm   // el grupo ya no existe (o ya no hay favoritos sin grupo)
        }
        var newMap: Map<String, Long>? = null   // [NUEVOS-FAV-1]
        val allNew: Map<String, Long> = if (favOnly) Store.chFavNew() else emptyMap()   // [NUEVOS-DIAS-1]
        newUrls = allNew.keys.toSet()
        if (favOnly && favNew) {
            val nm = allNew
            if (nm.isEmpty()) favNew = false else newMap = nm   // ya no queda ninguno nuevo
        }
        val nmap: Map<String, Long>? = newMap
        var viewMap: Map<String, Int>? = null   // [FAV-TOP-1]
        if (favOnly && favTop) {
            val vm = Store.chViews()
            if (vm.isEmpty()) favTop = false else viewMap = vm   // el contador se reinició
        }
        val vmap: Map<String, Int>? = viewMap
        for (i in base.indices) {
            val c = base[i]
            if (hidden.isNotEmpty() && hidden.contains(c.url)) continue   // [OCULTAR-1]
            if (fgm != null && (fgm[c.url] ?: "") != favGroup) continue   // [FAV-GRUPOS-1]
            if (nmap != null && !nmap.containsKey(c.url)) continue   // [NUEVOS-FAV-1]
            if (!favOnly && g != null && !groupKeys(c).contains(g)) continue   // [GRUPOS-1]
            if (!favOnly && mood >= 0 && (moodMask(c.group) and (1 shl mood)) == 0) continue   // [ESTILO-3]
            val n = baseNames[i]
            val nt = if (notes.isEmpty()) null else notes[c.url]   // [NOTA-CANAL-1] también se busca en la nota
            if (toks.all { n.contains(it) }) out.add(c)
            else if (nt != null && norm(nt).let { nn -> toks.all { nn.contains(it) } }) out.add(c)
            else if (byProg) {   // [EPG-BUSCAR-1]
                val pt = Epg.nowTitle(c)
                if (pt != null) {
                    val pn = norm(pt)
                    if (toks.all { pn.contains(it) }) out.add(c)
                }
            }
        }
        // Favoritos primero (el orden es estable: el resto conserva su orden)
        shown = if (nmap != null) out.sortedByDescending { nmap[it.url] ?: 0L }   // [NUEVOS-FAV-1] el más reciente primero
            else if (vmap != null) out.sortedByDescending { vmap[it.url] ?: 0 }   // [FAV-TOP-1] estable: los empates conservan tu orden
            else if (favOnly && favAz) out.sortedBy { norm(splitName(it.name).first) }   // [FAV-AZ-1] por el nombre que se ve, sin acentos ni mayúsculas
            else if (favs.isEmpty()) out else out.sortedByDescending { favs.contains(it.url) }
        chAdapter.notifyDataSetChanged()
        placeStatus(true)   // [FAV-HUECO-1] [INTERFAZ-a] siempre en su línea
        if (favOnly) {
            statusView.text = if (favChannels.isEmpty()) ""
                else "${shown.size} de ${favChannels.size} favoritos (de todas las listas)" +
                    (if (favGroup != null) " · " + (if (favGroup == "") "sin grupo" else "«$favGroup»") else "") +
                    (if (favNew) " · 🆕 nuevos (${Store.favNewDays} días)" else "") +   // [NUEVOS-FAV-1]
                    (if (favTop) " · 🔥 más vistos" else "") +   // [FAV-TOP-1]
                    (if (favAz) " · 🔤 A–Z" else "")   // [FAV-AZ-1]
        } else if (channels.isNotEmpty()) {
            statusView.text = "${shown.size} de ${visibleCount(channels)} canales" +
                (if (fromCache) cacheNote else "")
        }
        playBtn.visibility = if (favOnly && shown.isNotEmpty()) View.VISIBLE else View.GONE   // [PLAY-GRUPO-1]
        if (selecting) updateSelUi()   // [MULTI-FAV-1] 📁 solo se ofrece con ★ Favs
        refreshSections()   // [ESTILO-2]
        refreshMoods()   // [ESTILO-3]
        updateFailBtn()   // [FUENTES-1]
        pintarEstado()   // [ESTADOS-6b]
    }

    // ------------------------------------------------------------ [ESTILO-3] Ánimos

    /** Máscara de ánimos (un bit por ánimo) de un texto de grupos "Movies;Music"; se guarda por texto, no por canal. */
    private fun moodMask(group: String): Int = moodMaskCache.getOrPut(group) {
        var m = 0
        for (k in group.split(';')) {
            val n = norm(k.trim())
            for (i in MOODS.indices) if (MOODS[i].keys.contains(n)) m = m or (1 shl i)
        }
        m
    }

    private fun toggleMood(i: Int) {
        moodFilter = if (moodFilter == i) -1 else i
        if (moodFilter >= 0) {   // ánimo y grupo no se mezclan
            groupFilter = null
            groupBtn.text = "Grupo: Todos ▾"
        }
        applyFilter()
    }

    /** Dibuja la fila de ánimos: solo los que tienen canales en la lista abierta (y el activo). Se esconde con ★ Favs. */
    private fun refreshMoods() {
        if (!::moodRow.isInitialized) return
        if (favOnly) {
            drawFavGroups()   // [FAV-GRUPOS-1] con ★ Favs la fila muestra los grupos de favoritos
            return
        }
        val sig = System.identityHashCode(channels).toString() + "|" + channels.size + "|" + hidden.size
        val drawn = sig + "|" + moodFilter
        if (drawn == moodDrawn) return   // nada cambió (p. ej. solo se escribió en el buscador)
        if (sig != moodSig) {
            val cnt = IntArray(MOODS.size)
            val h = hidden
            for (c in channels) {
                if (h.isNotEmpty() && h.contains(c.url)) continue   // [OCULTAR-1]
                val m = moodMask(c.group)
                if (m == 0) continue
                for (i in MOODS.indices) if ((m and (1 shl i)) != 0) cnt[i]++
            }
            moodCounts = cnt
            moodSig = sig
        }
        moodDrawn = drawn
        moodRow.removeAllViews()
        var any = false
        for (i in MOODS.indices) {
            if (moodCounts[i] == 0 && i != moodFilter) continue
            any = true
            val t = chip(MOODS[i].label) { toggleMood(i) }
            t.textSize = Tipo.SECUNDARIO
            t.setPadding(dp(12), dp(6), dp(12), dp(6))
            if (i == moodFilter) {
                t.setTextColor(accent())
                t.setTypeface(null, android.graphics.Typeface.BOLD)
                t.background = GradientDrawable().apply {
                    setColor(0x33888888)
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(2), accent())
                }
            }
            moodRow.addView(t)
        }
        moodScroll.visibility = if (any) View.VISIBLE else View.GONE
    }

    // ------------------------------------------------------------ [FAV-GRUPOS-1] Grupos propios de favoritos

    private fun styleActiveChip(t: TextView) {
        t.setTextColor(accent())
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        t.background = GradientDrawable().apply {
            setColor(0x33888888)
            cornerRadius = dp(18).toFloat()
            setStroke(dp(2), accent())
        }
    }

    /** Con ★ Favs: fila de chips con los grupos (tocar = filtrar; mantener pulsado = renombrar o quitar el grupo). Sin grupos, se esconde. */
    private fun drawFavGroups() {
        val gm = Store.chFavGroupMap()
        val names = Store.chFavGroupNames()   // [GRUPOS-ORDEN-1]
        moodDrawn = ""   // al salir de ★ Favs se vuelve a dibujar la fila de ánimos
        moodRow.removeAllViews()
        val newCount = Store.chFavNew().size   // [NUEVOS-FAV-1]
        val views = Store.chViews()   // [FAV-TOP-1] el chip se ofrece con 2 o más favoritos con vistas (o si ya está activo)
        val showTop = favTop || favChannels.count { (views[it.url] ?: 0) > 0 } >= 2
        val showAz = favAz || favChannels.size >= 3   // [FAV-AZ-1]
        if (names.isEmpty() && newCount == 0 && !showTop && !showAz) { moodScroll.visibility = View.GONE; return }
        if (newCount > 0) {
            val t = chip("🆕 Nuevos · $newCount") { favNew = !favNew; if (favNew) { favGroup = null; favTop = false; favAz = false }; applyFilter() }
            t.textSize = Tipo.SECUNDARIO
            t.setPadding(dp(12), dp(6), dp(12), dp(6))
            if (favNew) styleActiveChip(t)
            t.setOnLongClickListener { favNewDaysMenu(); true }   // [NUEVOS-DIAS-1]
            moodRow.addView(t)
        }
        if (showTop) {   // [FAV-TOP-1]
            val t = chip("🔥 Más vistos") { favTop = !favTop; if (favTop) { favNew = false; favAz = false }; applyFilter() }
            t.textSize = Tipo.SECUNDARIO
            t.setPadding(dp(12), dp(6), dp(12), dp(6))
            if (favTop) styleActiveChip(t)
            moodRow.addView(t)
        }
        if (showAz) {   // [FAV-AZ-1]
            val t = chip("🔤 A–Z") { favAz = !favAz; if (favAz) { favNew = false; favTop = false }; applyFilter() }
            t.textSize = Tipo.SECUNDARIO
            t.setPadding(dp(12), dp(6), dp(12), dp(6))
            if (favAz) styleActiveChip(t)
            moodRow.addView(t)
        }
        fun add(label: String, value: String, long: (() -> Unit)?) {
            val t = chip(label) { favGroup = if (favGroup == value) null else value; if (favGroup != null) favNew = false; applyFilter() }
            t.textSize = Tipo.SECUNDARIO
            t.setPadding(dp(12), dp(6), dp(12), dp(6))
            if (favGroup == value) styleActiveChip(t)
            if (long != null) t.setOnLongClickListener { long(); true }
            moodRow.addView(t)
        }
        for (n in names) add("📁 $n", n) { favGroupMenu(n) }
        val loose = favChannels.count { !gm.containsKey(it.url) }   // [SINGRUPO-1]
        if (loose > 0) add("Sin grupo · $loose", "") { moveUngrouped() }
        moodScroll.visibility = View.VISIBLE
    }

    /** [SINGRUPO-1] Mantener pulsado «Sin grupo · N»: deja solo esos favoritos, los marca todos y abre «Mover a…»; con Cancelar quedan marcados para desmarcar a mano y usar 📁. */
    private fun moveUngrouped() {
        favNew = false   // [NUEVOS-FAV-1]
        favGroup = ""
        applyFilter()
        if (shown.isEmpty()) { toast("No hay favoritos sin grupo"); return }
        if (!selecting) startSelect()
        picked.clear()
        for (c in shown) picked[c.url] = c
        updateSelUi()
        chAdapter.notifyDataSetChanged()
        pickedGroup()
    }

    private fun favGroupMenu(name: String) {
        val names = Store.chFavGroupNames()
        val pos = names.indexOf(name)
        val opts = ArrayList<CharSequence>()
        val acts = ArrayList<() -> Unit>()
        if (pos > 0) { opts.add(CastvIcons.item(this, R.drawable.ic_ch_left, "Mover antes")); acts.add { if (Store.moveChFavGroup(name, -1)) applyFilter() } }   // [GRUPOS-ORDEN-1]
        if (pos >= 0 && pos < names.size - 1) { opts.add(CastvIcons.item(this, R.drawable.ic_ch_right, "Mover después")); acts.add { if (Store.moveChFavGroup(name, 1)) applyFilter() } }
        opts.add(CastvIcons.item(this, R.drawable.ic_ch_edit, "Renombrar")); acts.add { renameFavGroup(name) }
        opts.add(CastvIcons.item(this, R.drawable.ic_ch_pin, "Añadir al inicio")); acts.add { pinGroupShortcut(name) }   // [ACCESO-2]
        opts.add(CastvIcons.item(this, R.drawable.ic_ch_upload, "Exportar este grupo (.m3u)")); acts.add { exportFavsDialog(name) }   // [EXPORTA-GRUPO-1]
        opts.add(CastvIcons.item(this, R.drawable.ic_delete, "Quitar el grupo (los canales siguen en favoritos)")); acts.add {
            val n = Store.deleteChFavGroup(name)
            if (favGroup == name) favGroup = null
            reloadFavChannels(); applyFilter()
            toast("Grupo quitado ($n canales siguen en favoritos)")
        }
        hojaFilas(name, opts) { which -> if (which in acts.indices) acts[which]() }
    }

    private fun renameFavGroup(name: String) {
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.setSingleLine(true)
        nameIn.setText(name)
        box.addView(nameIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        Hojas.panel(this, "Renombrar grupo",
            view = box,
            botones = listOf(
                Hojas.Boton("Guardar") {
                if (Store.renameChFavGroup(name, nameIn.text.toString()) > 0) {
                    if (favGroup == name) favGroup = nameIn.text.toString().trim()
                    reloadFavChannels(); applyFilter()
                }
            },
                Hojas.Boton("Cancelar")
            ),
            foco = nameIn)
    }

    private fun setFavGroup(c: M3uChannel, name: String) {
        if (Store.setChFavGroup(c.url, name)) { reloadFavChannels(); applyFilter() }
    }

    private fun pickFavGroup(c: M3uChannel) {
        val cur = Store.chFavGroup(c.url)
        val opts = ArrayList<CharSequence>()
        val acts = ArrayList<() -> Unit>()
        for (n in Store.chFavGroupNames()) {   // [GRUPOS-ORDEN-1]
            if (n == cur) continue
            opts.add(CastvIcons.item(this, R.drawable.ic_vp_folder, n)); acts.add { setFavGroup(c, n) }
        }
        opts.add(CastvIcons.item(this, R.drawable.ic_vp_add, "Grupo nuevo…")); acts.add {
            val box = LinearLayout(this)
            box.setPadding(dp(20), dp(8), dp(20), 0)
            val nameIn = EditText(this)
            nameIn.hint = "Nombre (ej. Noticias)"
            nameIn.setSingleLine(true)
            box.addView(nameIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            Hojas.panel(this, "Grupo nuevo",
                view = box,
                botones = listOf(
                    Hojas.Boton("Crear") {
                    val g = nameIn.text.toString().trim()
                    if (g.isEmpty()) toast("Escribe un nombre") else setFavGroup(c, g)
                },
                    Hojas.Boton("Cancelar")
                ),
                foco = nameIn)
        }
        if (cur.isNotEmpty()) { opts.add(CastvIcons.item(this, R.drawable.ic_vp_close, "Quitar de «$cur»")); acts.add { setFavGroup(c, "") } }
        hojaFilas("Mover «${c.name}» a…", opts) { which -> if (which in acts.indices) acts[which]() }
    }

    // ------------------------------------------------------------ [ESTILO-2] Continuar y Favoritos

    /** [MANDO-BT-1] Mando de juegos. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        Mando.key(event, null, null, ::mandoVolume) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Mando.motion(ev, ::mandoVolume) || super.dispatchGenericMotionEvent(ev)

    private fun mandoVolume(dir: Int) {
        val k = if (dir > 0) KeyEvent.KEYCODE_VOLUME_UP else KeyEvent.KEYCODE_VOLUME_DOWN
        if (!onKeyDown(k, KeyEvent(KeyEvent.ACTION_DOWN, k))) Mando.phoneVolume(this, dir)
    }

    /** [VOLUMEN-TV-1] Con un canal en el TV, los botones de volumen del teléfono suben/bajan el volumen del TV (de 5 en 5). */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            TvController.tvIp != null && Zap.nowTitle != null) {
            val delta = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 5 else -5
            thread {
                val base = if (TvController.lastVol >= 0) TvController.lastVol else (TvController.getVolume() ?: 0).let { if (it > 0) it else 20 }
                val v = (base + delta).coerceIn(0, 100)
                val ok = TvController.setVolume(v)
                runOnUiThread { toast(if (ok) "🔊 Volumen del TV: $v" else "⚠️ El TV no cambió el volumen") }
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onPause() {   // [FAV-WIDGET-1] las ★ pudieron cambiar: se repinta el widget de favoritos
        super.onPause()
        recHandler.removeCallbacks(recTick)   // [REC-5]
        CastvFavsWidget.refresh(this)
    }

    private var sectionBar: LinearLayout? = null   // [SECCIONES-2]
    private var lookAtStart: List<Any?>? = null   // [SECCIONES-3]

    /** [SECCIONES-3] Lo que, si cambia en Ajustes, obliga a redibujar Canales (ahora se queda abierto). */
    private fun lookNow(): List<Any?> = listOf(Themes.savedBg(this), Themes.styleKey(this),
        Themes.accentNow(this), CastvTextSize.saved(this), CastvCompact.on(this))

    /** [SECCIONES-3] «Atrás» vuelve a la principal y Canales conserva lista, grupo, búsqueda y posición. */
    private fun leave() {
        if (isTaskRoot) finish() else SectionBar.open(this, SectionBar.BACK)
    }

    /** [SECCIONES-2] Canales ya abierto: si llega una búsqueda desde la pantalla principal, se escribe aquí. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("q")?.takeIf { it.isNotBlank() }?.let { if (::searchBox.isInitialized) searchBox.setText(it) }
    }

    override fun onResume() {
        super.onResume()
        if (lookAtStart != null && lookAtStart != lookNow()) { recreate(); return }
        sectionBar?.let { SectionBar.refresh(this, it) }
        favs = Store.chFavs()   // [FAV-REPRO-1] la ★ pudo cambiar en el reproductor
        notes = Store.chNotes()   // [NOTA-CANAL-1]
        slow = Store.slowChannels()
        failed = Store.failedChannels()   // [FUENTES-1] el reproductor pudo anotar fallos o aciertos
        if (::chAdapter.isInitialized) { if (favOnly) { reloadFavChannels(); applyFilter() } else { chAdapter.notifyDataSetChanged(); updateFailBtn() } }
        refreshSections()   // al volver del reproductor, "Continuar" ya trae el canal visto
        if (::guideBtn.isInitialized) guideBtn.visibility = if (Epg.enabled(this)) View.VISIBLE else View.GONE   // [EPG-1] pudo cambiar en Ajustes
        updateNowBar()   // [CANAL-MINI-1]
        recHandler.removeCallbacks(recTick)   // [REC-5]
        recHandler.post(recTick)
    }

    /** [REC-5] Muestra u oculta el aviso de grabación en curso. */
    private fun updateRecBar() {
        if (!::recBar.isInitialized) return
        if (LiveRecorder.running) {
            recText.text = "Grabando «" + LiveRecorder.name + "» · toca para ver"
            recBar.visibility = View.VISIBLE
        } else {
            recBar.visibility = View.GONE
        }
    }

    /** [ANTERIOR-1] «↩»: vuelve al canal que estaba en el TV antes del actual; pulsarlo otra vez regresa al de ahora. */
    private fun backToPrevChannel() {
        val u = Zap.prevUrl ?: return
        val c = Store.recentChannels().firstOrNull { it.url == u }
            ?: Store.chFavChannels().firstOrNull { it.url == u }
            ?: channels.firstOrNull { it.url == u }
            ?: M3uChannel("Canal anterior", u, "")
        playChannel(c, true)
    }

    /** [CANAL-MINI-1] Muestra u oculta la barra del canal que está en el TV. */
    private fun updateNowBar() {
        if (!::nowBar.isInitialized) return
        val t = Zap.nowTitle
        if (t == null || t == nowDismissed) { nowBar.visibility = View.GONE; return }
        nowTitle.text = "📺 $t"
        nowFav.text = if (Zap.nowUrl?.let { favs.contains(it) } == true) "★" else "☆"
        val pu = Zap.prevUrl   // [ANTERIOR-1]
        nowBack.visibility = if (pu != null && pu != Zap.nowUrl) View.VISIBLE else View.GONE
        nowBar.visibility = View.VISIBLE
    }

    /** Arma las dos filas de tarjetas de arriba. Se esconden al buscar, filtrar por grupo o con ★ Favs; una fila vacía no se muestra. */
    private var lastSectionsKey = ""     // [ANIM-1b]
    private var sectionsFade = false     // [ANIM-1b]

    private fun refreshSections() {
        if (!::sections.isInitialized) return
        // [SECCIONES-3] las filas se rehacen: se recuerda hasta dónde estaba deslizada cada una
        val scrolls = sectionScrolls().map { it.scrollX }
        sections.removeAllViews()
        val plain = !favOnly && groupFilter == null && moodFilter < 0 && searchBox.text.isNullOrEmpty()   // [ESTILO-3]
        if (!plain) { lastSectionsKey = ""; return }
        val h = hidden
        val recent = Store.recentChannels().filter { !h.contains(it.url) }
        val favList = Store.chFavChannels().filter { !h.contains(it.url) }.take(20)
        val topList = Store.topChannels().filter { !h.contains(it.first.url) }   // [TOP-CANALES-1]
        // [ANIM-1b] el fundido solo si cambió lo que se ve (no en cada repintado igual, para que no parpadee)
        val key = (recent.map { it.url } + "|" + favList.map { it.url } + "|" + topList.map { it.first.url }).joinToString(",")
        sectionsFade = key != lastSectionsKey
        // [LOGO-PRIORIDAD-1] los logos de lo que se ve arriba se bajan ya (y se guardan en el teléfono)
        Logos.prefetch(this, (favList + recent + topList.map { it.first }).map { it.logo })
        lastSectionsKey = key
        addSection("🕘 Continuar", recent)
        addSection("★ Favoritos", favList, big = true)   // [VISTA-4] misma estrella (color de acento) que la lista; [CARTELERA-1] tarjetas grandes
        val top = topList
        addSection("🔥 Más vistos", top.map { it.first }, top.associate { it.first.url to it.second }) { confirmResetTop() }
        if (!sectionsFade) sectionScrolls().forEachIndexed { i, v ->
            val x = scrolls.getOrNull(i) ?: 0
            if (x > 0) v.post { v.scrollTo(x, 0) }
        }
    }

    private fun sectionScrolls(): List<HorizontalScrollView> =
        (0 until sections.childCount).mapNotNull { sections.getChildAt(it) as? HorizontalScrollView }

    /** [TOP-CANALES-1] Mantener pulsado el título «Más vistos» ofrece reiniciar solo el contador. */
    private fun confirmResetTop() {
        Hojas.confirm(this, "¿Reiniciar «Más vistos»?", "Solo se borra el contador de veces. Tus favoritos, listas e historial no cambian.", "Reiniciar") {
                Store.clearTopChannels()
                refreshSections()
            }
    }

    private fun addSection(title: String, list: List<M3uChannel>, plays: Map<String, Int>? = null, big: Boolean = false, onHeaderLong: (() -> Unit)? = null) {
        if (list.isEmpty()) return
        val t = TextView(this)
        val sp = android.text.SpannableString(title)
        if (title.startsWith("★")) {   // [VISTA-4]
            sp.setSpan(android.text.style.ForegroundColorSpan(accent()), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        t.text = sp
        t.textSize = Tipo.SECUNDARIO
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        t.setTextColor(txtColor)
        t.setPadding(dp(4), dp(6), dp(4), dp(2))   // [VISTA-2]
        if (onHeaderLong != null) t.setOnLongClickListener { onHeaderLong(); true }   // [TOP-CANALES-1]
        sections.addView(t)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for ((i, c) in list.withIndex()) {
            val cv = if (big) bigCard(c) else card(c, plays?.get(c.url))
            row.addView(cv, LinearLayout.LayoutParams(dp(if (big) 168 else 96), ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })   // [CARTELERA-1]
            if (sectionsFade && i < 8) CastvMotion.fadeIn(cv, i)   // [ANIM-1b] las primeras tarjetas aparecen con fundido, una tras otra
        }
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        slideHint(scroll)   // [SECCIONES-7] Continuar, Favoritos y Más vistos: se nota que siguen hacia el lado
        scroll.addView(row)
        sections.addView(scroll)
    }

    /** [CARTELERA-1] Tarjeta grande de la fila ★ Favoritos: fondo redondeado, logo grande, nombre y «▶ ahora» (con la guía activada).
     *  Tocar = mismo menú 📺 / 📱; mantener pulsado = ocultar (igual que la tarjeta pequeña). */
    private fun bigCard(c: M3uChannel): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(10), dp(10), dp(10), dp(10))
        box.minimumHeight = dp(128)
        box.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Themes.color(this@M3uActivity, R.attr.castvSurface))
        }
        val logo = ImageView(this)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        Logos.load(logo, c.logo, c.name)   // [LOGO-FICHA-1]
        if (c.logo.isEmpty()) {
            logo.setImageResource(R.drawable.ic_tv)
            logo.setColorFilter(mutedColor)
        } else {
            logo.clearColorFilter()
        }
        styleLogo(logo, c.logo)
        box.addView(logo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
        val name = TextView(this)
        name.text = (if (failed.containsKey(c.url)) "⚠ " else "") + (if (slow.contains(c.url)) "🐢 " else "") + (if (newUrls.contains(c.url)) "🆕 " else "") + splitName(c.name).first
        name.setTextColor(txtColor)
        name.textSize = Tipo.SECUNDARIO
        name.setTypeface(null, android.graphics.Typeface.BOLD)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        box.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        val nowT = Epg.nowTitle(c)
        if (nowT != null) {
            val g = TextView(this)
            g.text = "▶ $nowT"
            g.setTextColor(accent())
            g.textSize = Tipo.METADATO
            g.maxLines = 2
            g.ellipsize = TextUtils.TruncateAt.END
            box.addView(g, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })
        }
        box.setOnClickListener { openChannel(c) }
        box.setOnLongClickListener { channelMenu(c); true }   // [ENVIAR-TV-13c] menú completo (incluye «Ocultar…»)
        return box
    }

    /** Tarjeta pequeña: logo y nombre. Tocar = mismo menú 📺 / 📱; mantener pulsado = quitar (como en la lista). */
    private fun card(c: M3uChannel, plays: Int? = null): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(4), dp(4), dp(4), dp(4))   // [VISTA-2]
        val logo = ImageView(this)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        Logos.load(logo, c.logo, c.name)   // [LOGO-FICHA-1]
        if (c.logo.isEmpty()) {
            logo.setImageResource(R.drawable.ic_tv)
            logo.setColorFilter(mutedColor)
        } else {
            logo.clearColorFilter()
        }
        styleLogo(logo, c.logo)   // [VISTA-1] [VISTA-5]
        box.addView(logo, LinearLayout.LayoutParams(dp(64), dp(36)))   // [VISTA-2]
        val name = TextView(this)
        name.text = (if (failed.containsKey(c.url)) "⚠ " else "") + (if (slow.contains(c.url)) "🐢 " else "") + splitName(c.name).first   // [FUENTES-1]
        name.setTextColor(txtColor)
        name.textSize = Tipo.METADATO   // [VISTA-2] tarjeta más ancha y letra algo menor: caben más nombres completos
        name.gravity = Gravity.CENTER_HORIZONTAL
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        box.addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val nowT = Epg.nowTitle(c)   // [EPG-1] programa en curso
        if (nowT != null) {
            val g = TextView(this)
            g.text = "▶ $nowT"
            g.setTextColor(mutedColor)
            g.textSize = Tipo.METADATO
            g.gravity = Gravity.CENTER_HORIZONTAL
            g.maxLines = 2
            g.ellipsize = TextUtils.TruncateAt.END
            box.addView(g, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        if (plays != null) {   // [TOP-CANALES-1]
            val p = TextView(this)
            p.text = if (plays == 1) "1 vez" else "$plays veces"
            p.setTextColor(accent())
            p.textSize = Tipo.METADATO
            p.gravity = Gravity.CENTER_HORIZONTAL
            p.maxLines = 1
            box.addView(p, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        box.setOnClickListener { openChannel(c) }
        box.setOnLongClickListener { channelMenu(c); true }   // [ENVIAR-TV-13c] menú completo (incluye «Ocultar…»)
        return box
    }

    private fun pickGroup() {
        val vis = visible(channels)   // [OCULTAR-1] los ocultos no cuentan
        // [GRUPOS-1] cada categoría aparece una sola vez (un canal puede estar en varias)
        val counts = HashMap<String, Int>()
        for (c in vis) for (k in groupKeys(c)) counts[k] = (counts[k] ?: 0) + 1
        val keys = counts.keys.sortedWith(
            compareByDescending<String> { counts[it] ?: 0 }.thenBy { groupLabel(it) })
        if (keys.size <= 1) {
            toast("Esta lista no tiene grupos")
            return
        }
        val labels = ArrayList<String>()
        labels.add("Todos (${vis.size})")
        for (k in keys) labels.add("${groupLabel(k)} (${counts[k]})")
        Hojas.lista(this, "Filtrar por grupo", labels.toTypedArray()) { which ->
                groupFilter = if (which == 0) null else keys[which - 1]
                if (groupFilter != null) moodFilter = -1   // [ESTILO-3] ánimo y grupo no se mezclan
                groupBtn.text = "Grupo: " + (groupFilter?.let { groupLabel(it) } ?: "Todos") + " ▾"
                applyFilter()
            }
    }

    /** [GRUPOS-1] Las categorías sueltas de un canal ("Movies;Music" → Movies, Music); sin grupo → "". */
    private fun groupKeys(c: M3uChannel): List<String> {
        val l = c.group.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        return if (l.isEmpty()) listOf("") else l
    }

    /** [GRUPOS-1] / [PULIDO-3b] Nombre de la categoría en español para mostrar. */
    private fun groupLabel(k: String): String =
        if (k.isEmpty()) "Sin grupo" else (GROUP_ES[k.lowercase()] ?: k)

    /** [PULIDO-3c] Separa del nombre las etiquetas "[Geo-blocked]", "[Not 24/7]" y "(720p)". */
    private fun splitName(name: String): Pair<String, String> {
        val tags = ArrayList<String>()
        val clean = TAG_RE.replace(name) { m ->
            tags.add((m.groups[1]?.value ?: m.groups[2]?.value ?: "").trim())
            ""
        }.trim()
        return Pair(if (clean.isEmpty()) name else clean, tags.filter { it.isNotEmpty() }.joinToString(" · "))
    }

    // ------------------------------------------------------------ Ocultar canales [OCULTAR-1]

    /** Los canales de [l] que no están ocultos. */
    private fun visible(l: List<M3uChannel>): List<M3uChannel> {
        val h = hidden
        return if (h.isEmpty()) l else l.filter { !h.contains(it.url) }
    }

    private fun visibleCount(l: List<M3uChannel>): Int {
        val h = hidden
        return if (h.isEmpty()) l.size else l.count { !h.contains(it.url) }
    }

    private fun updateHiddenBtn() {
        val n = hidden.size
        iconLabel(hiddenBtn, R.drawable.ic_visibility, "$n")   // [ICONOS-2]
        hiddenBtn.visibility = if (n > 0) View.VISIBLE else View.GONE
    }

    /** [DESHACER-1] Ya no pregunta: quita el canal al momento y ofrece DESHACER unos segundos (también sigue el 👁). */
    /** [FAV-ORDEN-1] Con ★ Favs activo, mantener pulsado un canal ofrece ponerlo primero, subirlo, bajarlo u ocultarlo. */
    private fun favRowMenu(i: Int) {
        // [INTERFAZ-2b] unas 13 filas → 4 o 5: Enviar al TV, Ordenar, Compartir y guardar, Ajustes del canal y Ocultar
        if (i !in shown.indices) return
        val c = shown[i]
        fun moved(done: Boolean) { if (done) { reloadFavChannels(); applyFilter() } }
        val orden = ArrayList<Triple<String, String, () -> Unit>>()
        if (i > 0 && !favTop && !favAz) {   // [FAV-TOP-1] con «Más vistos» el orden mostrado no es el guardado: no se mueve
            val prev = shown[i - 1].url
            orden.add(fila("Poner el primero") { moved(Store.moveChFavFirst(c.url)) })
            orden.add(fila("Subir") { moved(Store.moveChFavNear(c.url, prev, false)) })
        }
        if (i < shown.size - 1 && !favTop && !favAz) {
            val next = shown[i + 1].url
            orden.add(fila("Bajar") { moved(Store.moveChFavNear(c.url, next, true)) })
        }
        val filas = ArrayList<Triple<String, String, () -> Unit>>()
        filas.add(fila("Enviar al TV") { menuSendChannel(c) })   // [ENVIAR-TV-13b]
        if (orden.isNotEmpty()) filas.add(fila("Ordenar", "Primero, subir o bajar") { hojaFilas(c.name, orden, { favRowMenu(i) }) })
        filas.add(fila("Compartir y guardar", guardarResumen(true)) { hojaFilas(c.name, guardarRows(c, true), { favRowMenu(i) }) })
        filas.add(fila("Ajustes del canal", "Aviso, otra fuente, audio en la TV, respaldos, grupo y grabar") { hojaFilas(c.name, ajustesRows(c, true), { favRowMenu(i) }) })
        filas.add(fila("Ocultar…") { confirmHide(c) })
        hojaFilas(c.name, filas)
    }

    /** [INTERFAZ-2b] Lo que dice la fila «Compartir y guardar» según lo que hay disponible. */
    private fun guardarResumen(conInicio: Boolean): String =
        "Compartir" + (if (Colecciones.disponible(this)) ", colección" else "") + (if (conInicio) ", inicio" else "") + " y nota"

    /** [INTERFAZ-2b] Compartir canal, colección, atajo al inicio (solo en favoritos) y nota. */
    private fun guardarRows(c: M3uChannel, conInicio: Boolean): List<Triple<String, String, () -> Unit>> {
        val r = ArrayList<Triple<String, String, () -> Unit>>()
        r.add(fila("Compartir canal") { shareChannel(c) })   // [ENVIAR-CANAL-1]
        if (Colecciones.disponible(this)) r.add(fila("Añadir a colección…") { Colecciones.anadirDialog(this, 'c', c.url, c.name) })   // [COLECCIONES-2]
        if (conInicio) r.add(fila("Añadir al inicio") { pinShortcut(c) })   // [ACCESO-1]
        r.add(fila(noteLabel(c)) { editNote(c) })   // [NOTA-CANAL-1]
        return r
    }

    /** [INTERFAZ-2b] Aviso a una hora, otra fuente, audio en la TV, respaldos y grupo (solo en favoritos) y grabación. */
    private fun ajustesRows(c: M3uChannel, favorito: Boolean): List<Triple<String, String, () -> Unit>> {
        val r = ArrayList<Triple<String, String, () -> Unit>>()
        if (alarmAllowed(c)) r.add(fila(alarmLabel(c)) { alarmMenu(c) })   // [CANAL-HORA-1]
        r.add(fila("Buscar otra fuente…") { findAltSource(c) })   // [FUENTE-ALT-1]
        r.add(fila(avSyncLabel(c)) { avSyncDialog(c) })   // [DESFASE-26a]
        if (favorito) {
            r.add(fila("Respaldos…", "${Store.chAlts(c.url).size}") { showAlts(c) })   // [FUENTES-FAV-1]
            r.add(fila("Mover a grupo…") { pickFavGroup(c) })   // [FAV-GRUPOS-1]
        }
        r.addAll(recRows(c))   // [REC-1]
        return r
    }

    /** [INTERFAZ-2b] Fila de una hoja: texto, estado (puede ir vacío) y lo que hace al tocarla. */
    private fun fila(texto: String, estado: String = "", accion: () -> Unit): Triple<String, String, () -> Unit> = Triple(texto, estado, accion)

    /** [INTERFAZ-2b] Hoja con filas hechas con [fila]; Atrás o tocar fuera llama a [volver]. */
    private fun hojaFilas(titulo: String, filas: List<Triple<String, String, () -> Unit>>, volver: (() -> Unit)? = null) {
        if (filas.isEmpty()) return
        Hojas.menu(this, titulo, filas.map { it.first to it.second }, volver) { i -> if (i in filas.indices) filas[i].third() }
    }

    /** [VOZ-1] Abre el dictado de Android y pone lo que se dijo en el buscador (sin permisos propios: lo hace la app de voz del teléfono). */
    @Suppress("DEPRECATION")
    private fun startVoiceSearch() {
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Di el nombre del canal")
        }
        try { startActivityForResult(i, reqVoice) } catch (e: Exception) { toast("Este teléfono no tiene dictado por voz") }
    }

    /** [ENVIAR-CANAL-1] Mantener pulsado un canal (fuera de ★ Favs): compartirlo u ocultarlo. */
    private fun channelMenu(i: Int) {
        if (i in shown.indices) channelMenu(shown[i])
    }

    private fun channelMenu(c: M3uChannel) {
        // [INTERFAZ-2b] unas 10 filas → 4: Enviar al TV, Compartir y guardar, Ajustes del canal y Ocultar
        hojaFilas(c.name, listOf(
            fila("Enviar al TV") { menuSendChannel(c) },   // [ENVIAR-TV-13b]
            fila("Compartir y guardar", guardarResumen(false)) { hojaFilas(c.name, guardarRows(c, false), { channelMenu(c) }) },
            fila("Ajustes del canal", "Aviso, otra fuente, audio en la TV y grabar") { hojaFilas(c.name, ajustesRows(c, false), { channelMenu(c) }) },
            fila("Ocultar…") { confirmHide(c) }
        ))
    }

    /** [ENVIAR-TV-13b] El mismo camino que tocar el canal y elegir «Al TV» (revisa el canal antes de enviar). */
    private fun menuSendChannel(c: M3uChannel) {
        TvElegir.antesDeEnviar(this) { pendingQueue = null; playChannel(c, true) }
    }

    // ------------------------------------------------------------ [DESFASE-26a] Audio y video en la TV

    private fun avSyncLabel(c: M3uChannel): String {
        val v = AvSync.get(this, c.url)
        return if (v == 0) "Ajustar el audio en la TV…" else "Audio en la TV: " + AvSync.fmt(v) + " (ajustar)…"
    }

    /** Subir (+) retrasa el audio; bajar (−) lo adelanta. Cada toque se guarda; se nota en unos segundos (el siguiente fragmento). */
    private fun avSyncDialog(c: M3uChannel) {
        var v = AvSync.get(this, c.url)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))
        val hint = TextView(this)
        hint.text = "Solo cuando este canal va a la TV con el audio unido por CASTV (por ejemplo Pluto). Si la voz se oye ANTES que la imagen, sube (+); si se oye DESPUÉS, baja (−). Se nota en unos segundos."
        hint.textSize = Tipo.SECUNDARIO
        val value = TextView(this)
        value.textSize = Tipo.GRANDE
        value.gravity = Gravity.CENTER
        value.setTextColor(accent())
        value.setPadding(0, dp(12), 0, dp(12))
        fun paint() { value.text = AvSync.fmt(v) }
        fun change(d: Int) {
            v = (v + d).coerceIn(-AvSync.MAX_MS, AvSync.MAX_MS)
            AvSync.set(this, c.url, v)
            paint()
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        fun btn(label: String, d: Int) {
            val b = android.widget.Button(this)
            b.text = label
            b.textSize = Tipo.SECUNDARIO
            b.setOnClickListener { change(d) }
            row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        btn("\u2212500", -500)
        btn("\u2212100", -AvSync.STEP_MS)
        btn("+100", AvSync.STEP_MS)
        btn("+500", 500)
        paint()
        box.addView(hint)
        box.addView(value)
        box.addView(row)
        Hojas.panel(this, "Audio en la TV · " + c.name,
            view = box,
            botones = listOf(
                Hojas.Boton("Listo"),
                Hojas.Boton("A cero") { AvSync.set(this, c.url, 0) }
            ))
    }

    // ------------------------------------------------------------ [CANAL-HORA-1] Avisarme a una hora

    /** No se ofrece para canales con usuario y clave (Xtream): el enlace se guardaría en el archivo de avisos (R9). */
    private fun alarmAllowed(c: M3uChannel): Boolean = !(Xtream.isXtream(c.url) || Xtream.leakFilter(this)(c.url))

    private fun alarmHhmm(at: Long): String = "%tR".format(java.util.Date(at))

    private fun alarmLabel(c: M3uChannel): String {
        val a = ChannelAlarm.find(this, c.url)
        return if (a == null) "Avisarme a una hora…" else "Aviso a las ${alarmHhmm(a.at)} (quitar)"
    }

    /** Sin aviso: pide la hora (si ya pasó hoy, es mañana). Con aviso: lo quita. */
    private fun alarmMenu(c: M3uChannel) {
        if (!alarmAllowed(c)) return
        val cur = ChannelAlarm.find(this, c.url)
        if (cur != null) { ChannelAlarm.cancel(this, cur.id); toast("⏰ Aviso quitado"); return }
        val now = java.util.Calendar.getInstance()
        android.app.TimePickerDialog(this, { _, h, m ->
            val t = java.util.Calendar.getInstance()
            t.set(java.util.Calendar.HOUR_OF_DAY, h); t.set(java.util.Calendar.MINUTE, m)
            t.set(java.util.Calendar.SECOND, 0); t.set(java.util.Calendar.MILLISECOND, 0)
            if (t.timeInMillis <= System.currentTimeMillis() + 30000L) t.add(java.util.Calendar.DAY_OF_MONTH, 1)
            val tomorrow = t.get(java.util.Calendar.DAY_OF_YEAR) != java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
            if (ChannelAlarm.schedule(this, c.url, c.name, t.timeInMillis))
                toast("⏰ Te aviso " + (if (tomorrow) "mañana " else "") + "a las " + alarmHhmm(t.timeInMillis))
            else toast("No se pudo programar el aviso (máximo 20)")
        }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).show()
    }

    // ------------------------------------------------------------ [FUENTE-ALT-1] Buscar otra fuente de un canal

    /** [FUENTE-ALT-1] Nombre sin etiquetas de calidad (HD, FHD, 4K, 1080p…) ni paréntesis, para reconocer el mismo canal en otra lista. */
    private fun altBase(name: String): String {
        val tags = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h265", "h264", "1080p", "720p", "576p", "480p", "360p")
        val s = norm(name).replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ").replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        val t = s.split(' ').filter { it.isNotEmpty() && !tags.contains(it) }.joinToString(" ")
        return if (t.isNotEmpty()) t else s.trim()
    }

    /** [FUENTE-ALT-1] Busca el mismo nombre (sin etiquetas de calidad) en las listas ya guardadas en `cacheDir`; no descarga nada. Hasta 8 opciones. */
    private fun findAltSource(c: M3uChannel) {
        val base = altBase(c.name)
        if (base.isEmpty()) { toast("Este canal no tiene un nombre que comparar"); return }
        toast("🔁 Buscando en tus listas guardadas…")
        val lists = Store.m3uLists().filter { !Xtream.isXtream(it.url) }
        val leak = Xtream.leakFilter(this)
        val hid = hidden
        thread {
            val found = ArrayList<Pair<M3uChannel, String>>()
            val seen = HashSet<String>()
            seen.add(c.url)
            for (l in lists) {
                if (found.size >= 8) break
                val f = File(cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                if (!f.exists()) continue
                try {
                    for (x in M3uParser.parse(f.readText())) {
                        if (found.size >= 8) break
                        if (hid.contains(x.url) || leak(x.url) || !seen.add(x.url)) continue
                        if (altBase(x.name) == base) found.add(Pair(x, l.name))
                    }
                } catch (e: Exception) { }
            }
            runOnUiThread { if (!isFinishing) showAltSources(c, found) }
        }
    }

    private fun showAltSources(c: M3uChannel, found: List<Pair<M3uChannel, String>>) {
        if (found.isEmpty()) {
            Hojas.aviso(this, c.name, "No encontré otra fuente con el mismo nombre. Solo se buscan las listas que ya abriste antes (no se descarga nada).", "OK")
            return
        }
        val labels = found.map { it.first.name + " · " + it.second }.toTypedArray()
        Hojas.lista(this, "Otras fuentes de «${c.name}»", labels) { which -> if (which in found.indices) altSourceMenu(c, found[which].first) }
    }

    private fun altSourceMenu(c: M3uChannel, alt: M3uChannel) {
        val opts = ArrayList<CharSequence>()
        val acts = ArrayList<() -> Unit>()
        opts.add(CastvIcons.item(this, R.drawable.ic_vp_play, "Reproducir")); acts.add { openChannel(alt) }
        if (favs.contains(c.url)) {
            opts.add(CastvIcons.item(this, R.drawable.ic_vp_star, "Reemplazar en favoritos")); acts.add {
                if (favs.contains(alt.url)) toast("Esa fuente ya está en tus favoritos")
                else if (Store.replaceChFav(c.url, alt)) {
                    favs = Store.chFavs()
                    notes = Store.chNotes()
                    reloadFavChannels()
                    applyFilter()
                    toast("✅ Favorito reemplazado (mismo lugar, grupo y nota)")
                } else toast("No se pudo reemplazar")
            }
        }
        if (favs.contains(c.url)) {   // [FUENTES-FAV-1]
            opts.add(CastvIcons.item(this, R.drawable.ic_ch_shield, "Guardar como respaldo")); acts.add {
                if (Xtream.leakFilter(this)(alt.url) || Xtream.isXtream(alt.url)) toast("Los canales de Xtream no se guardan como respaldo (llevan usuario y clave)")
                else if (Store.addChAlt(c.url, alt)) toast("✅ Respaldo guardado (${Store.chAlts(c.url).size} de 2)")
                else toast("No se pudo guardar: ya está o ya hay 2 respaldos")
            }
        }
        hojaFilas(alt.name, opts) { which -> if (which in acts.indices) acts[which]() }
    }

    /** [FUENTES-FAV-1] Respaldos guardados de un favorito: tocar uno para verlo, usarlo como principal o quitarlo. */
    private fun showAlts(c: M3uChannel) {
        val l = Store.chAlts(c.url)
        if (l.isEmpty()) {
            Hojas.aviso(this, "Respaldos de «${c.name}»", "Aún no tiene respaldos. Mantén pulsado el canal › 🔁 Buscar otra fuente… › elige una › 🛟 Guardar como respaldo (hasta 2). Si el canal falla al mandarlo al TV, se prueban primero sus respaldos.", "OK")
            return
        }
        val labels = l.map { it.name + " · " + (android.net.Uri.parse(it.url).host ?: "") }.toTypedArray()
        Hojas.lista(this, "Respaldos de «${c.name}»", labels) { which -> if (which in l.indices) backupMenu(c, l[which]) }
    }

    private fun backupMenu(c: M3uChannel, alt: M3uChannel) {
        val opts = arrayOf<CharSequence>(
            CastvIcons.item(this, R.drawable.ic_vp_play, "Reproducir"),
            CastvIcons.item(this, R.drawable.ic_vp_star, "Usar como principal"),
            CastvIcons.item(this, R.drawable.ic_delete, "Quitar respaldo"))
        hojaFilas(alt.name, opts.toList()) { which ->
                when (which) {
                    0 -> openChannel(alt)
                    1 -> {
                        if (Store.replaceChFav(c.url, alt)) {
                            Store.addChAlt(alt.url, c)   // el principal anterior queda como respaldo
                            favs = Store.chFavs()
                            notes = Store.chNotes()
                            reloadFavChannels()
                            applyFilter()
                            toast("✅ Ahora es el principal (el anterior quedó de respaldo)")
                        } else toast("No se pudo cambiar (esa fuente ya está en tus favoritos)")
                    }
                    else -> {
                        Store.removeChAlt(c.url, alt.url)
                        toast("Respaldo quitado")
                    }
                }
            }
    }

    private fun noteLabel(c: M3uChannel): String = if (notes[c.url].isNullOrEmpty()) "Añadir nota…" else "Editar nota…"

    /** [NOTA-CANAL-1] Nota corta (hasta 60 letras) del canal; vacía la borra. Los canales de Xtream no llevan nota. */
    private fun editNote(c: M3uChannel) {
        if (Xtream.leakFilter(this)(c.url) || Xtream.isXtream(c.url)) { toast("Los canales de Xtream no llevan nota (tienen usuario y clave)"); return }
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val noteIn = EditText(this)
        noteIn.hint = "Ej. sin audio en HD"
        noteIn.setSingleLine(true)
        noteIn.filters = arrayOf(android.text.InputFilter.LengthFilter(60))
        noteIn.setText(notes[c.url] ?: "")
        box.addView(noteIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        Hojas.panel(this, "✎ Nota de «${c.name}»",
            view = box,
            botones = listOf(
                Hojas.Boton("Guardar") {
                if (Store.setChNote(c.url, noteIn.text.toString())) {
                    notes = Store.chNotes()
                    if (favOnly) reloadFavChannels()
                    applyFilter()
                }
            },
                Hojas.Boton("Cancelar")
            ),
            foco = noteIn)
    }

    /** [ENVIAR-CANAL-1] Manda el nombre y el enlace del canal por el menú de compartir de Android. Los de Xtream (llevan usuario y clave) no se comparten. */
    /** [REC-1] Entrada del menú de un canal: «Grabar este canal…», o «Parar la grabación» si ya hay una en curso. */
    private fun recRows(c: M3uChannel): List<Triple<String, String, () -> Unit>> {   // [INTERFAZ-2b] antes addRecItem (filas con icono)
        val r = ArrayList<Triple<String, String, () -> Unit>>()
        for (j in LiveRecorder.active()) r.add(fila("Parar la grabación", j.name) { j.stopReq = true; toast("Parando y guardando…") })
        if (!LiveRecorder.full && LiveRecorder.active().none { it.url == c.url }) r.add(fila("Grabar este canal…") { recordDialog(c) })
        r.add(fila("Mis grabaciones…") { Recordings.show(this) })   // [REC-3]
        // [PAUSA-VIVO-40b]
        if (Retroceso.disponible()) r.add(fila("Retroceder el canal de la TV…") {
            val saltos = listOf(30, 120, 300, 0)
            val filas: List<CharSequence> = listOf("Hace 30 segundos", "Hace 2 minutos", "Hace 5 minutos", "Volver al directo")
            Hojas.filas(this, "Ver en la TV", filas) {
                toast("Reenviando a la TV…")
                Retroceso.ver(saltos[it]) { runOnUiThread { toast("La TV no aceptó el envío") } }
            }
        })
        // [PAUSA-VIVO-40a]
        val etiqueta = { m: Int -> if (m == 0) "Corta" else "$m min" }
        r.add(fila("Pausa en vivo en la TV", etiqueta(Anillo.elegidos(this))) {
            val filas: List<CharSequence> = Anillo.OPCIONES.map { if (it == 0) "Corta (como antes)" else "$it min · hasta ${it * 30} MB" }
            Hojas.filas(this, "Cuánto guardar (al volver a enviar el canal)", filas) { Anillo.elegir(this, Anillo.OPCIONES[it]) }
        })
        val nPend = RecSchedule.pending(this).size   // [REC-5]
        if (nPend > 0) r.add(fila("Grabaciones programadas", "$nPend") { Recordings.showScheduled(this) })
        if (alarmAllowed(c)) {   // [REC-4]
            val rs = RecSchedule.find(this, c.url)
            r.add(fila(if (rs == null) "Grabar a una hora…" else "Grabación a las ${alarmHhmm(rs.at)} (quitar)") { recAtMenu(c) })
        }
        return r
    }

    /** [REC-1] Pregunta cuánto grabar y empieza. Se guarda un .ts en Descargas; «Cancelar» de la notificación para y guarda. */
    private fun recordDialog(c: M3uChannel) {
        val labels = arrayOf("15 minutos", "30 minutos", "1 hora", "2 horas", "Hasta que yo pare (máx. 8 h)")
        val mins = intArrayOf(15, 30, 60, 120, 0)
        Hojas.lista(this, "Grabar «${c.name}»", labels) { which ->
                if (which in mins.indices) {
                    val err = LiveRecorder.start(applicationContext, c.name, c.url, mins[which])
                    if (err != null) toast(err)
                    else castvAviso("Grabando. Se guarda en Descargas; para parar, toca «Cancelar» en la notificación.")
                }
            }
    }

    /** [REC-4] Sin grabación programada: pide la hora (si ya pasó hoy, es mañana) y cuánto grabar. Con una programada: la quita. */
    private fun recAtMenu(c: M3uChannel) {
        if (!alarmAllowed(c)) return
        val cur = RecSchedule.find(this, c.url)
        if (cur != null) { RecSchedule.cancel(this, cur.id); toast("Grabación programada quitada"); return }
        val now = java.util.Calendar.getInstance()
        android.app.TimePickerDialog(this, { _, h, m ->
            val t = java.util.Calendar.getInstance()
            t.set(java.util.Calendar.HOUR_OF_DAY, h); t.set(java.util.Calendar.MINUTE, m)
            t.set(java.util.Calendar.SECOND, 0); t.set(java.util.Calendar.MILLISECOND, 0)
            if (t.timeInMillis <= System.currentTimeMillis() + 30000L) t.add(java.util.Calendar.DAY_OF_MONTH, 1)
            recAtDuration(c, t.timeInMillis)
        }, now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).also { d ->
            d.show()   // [VISUAL-5] «Grabar a una hora…»: botones con el acento, como los demás diálogos
            d.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setTextColor(accent())
            d.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)?.setTextColor(accent())
        }
    }

    /** [REC-4] Segundo paso: cuánto grabar desde la hora elegida. */
    private fun recAtDuration(c: M3uChannel, at: Long) {
        val labels = arrayOf("15 minutos", "30 minutos", "1 hora", "2 horas")
        val mins = intArrayOf(15, 30, 60, 120)
        Hojas.lista(this, "¿Cuánto grabar desde las ${alarmHhmm(at)}?", labels) { which ->
                if (which in mins.indices) recAtRepeat(c, at, mins[which], labels[which])
            }
    }

    /** [REC-REPETIR-1] Tercer paso: si se repite (también se puede cambiar después en Mis grabaciones › Programadas). */
    private fun recAtRepeat(c: M3uChannel, at: Long, mins: Int, cuanto: String) {
        val reps = intArrayOf(RecSchedule.REP_NONE, RecSchedule.REP_DAILY, RecSchedule.REP_WEEKDAYS, RecSchedule.REP_WEEKLY)
        val labels = arrayOf("Solo esta vez", "Todos los días", "De lunes a viernes", "Cada semana")
        Hojas.lista(this, "¿Repetir esta grabación?", labels) { which ->
                if (which in reps.indices) {
                    if (RecSchedule.schedule(this, c.url, c.name, at, mins, reps[which]))
                        castvAviso("Grabo «${c.name}» desde las ${alarmHhmm(at)} ($cuanto" + (if (reps[which] != RecSchedule.REP_NONE) ", " + RecSchedule.repeatLabel(reps[which]) else "") + "). Deja el teléfono encendido y a CASTV sin ahorro de batería.")
                    else toast("No se pudo programar (máximo 10)")
                }
            }
    }

    private fun shareChannel(c: M3uChannel) {
        val low = c.url.lowercase()
        if (!(low.startsWith("http://") || low.startsWith("https://"))) { toast("Este canal no tiene un enlace http(s) que compartir"); return }
        if (Xtream.leakFilter(this)(c.url)) { toast("Es un canal de Xtream (lleva usuario y clave): no se comparte"); return }
        val name = c.name.replace(Regex("[\\r\\n]+"), " ").trim().ifEmpty { "Canal" }
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, name)
            putExtra(Intent.EXTRA_TEXT, name + "\n" + c.url)
        }
        try { startActivity(Intent.createChooser(i, "Compartir canal")) } catch (e: Exception) { toast("No se pudo compartir") }
    }

    private fun confirmHide(c: M3uChannel) {
        val wasFav = favs.contains(c.url)
        hideChannel(c)
        castvAvisoDeshacer("🗑 «${c.name}» quitado" + (if (wasFav) " (y de favoritos)" else "")) { undoHide(c, wasFav) }   // [DESHACER-2] aviso propio, igual que en las demás pantallas
    }

    private fun undoHide(c: M3uChannel, wasFav: Boolean) {
        Store.unhideChannels(listOf(c.url))
        if (wasFav && !Store.chFavs().contains(c.url)) {
            Store.toggleChFav(c.url)   // vuelve la ★ que se quitó al ocultarlo
            Store.rememberChFav(c)
        }
        hidden = Store.hiddenUrls()
        favs = Store.chFavs()
        if (favOnly) reloadFavChannels()
        applyFilter()
        updateHiddenBtn()
    }

    private fun hideChannel(c: M3uChannel) {
        Store.hideChannel(c)          // también le quita la ★ si la tenía
        hidden = Store.hiddenUrls()
        favs = Store.chFavs()
        if (favOnly) reloadFavChannels()
        applyFilter()
        updateHiddenBtn()
    }

    private fun showHiddenDialog() {
        val hl = Store.hiddenChannels()
        if (hl.isEmpty()) {
            toast("No hay canales ocultos")
            return
        }
        val labels = Array(hl.size) { i -> if (hl[i].group.isBlank()) hl[i].name else "${hl[i].name} · ${hl[i].group}" }
        val checked = BooleanArray(hl.size)
        Hojas.panel(this, "Canales ocultos (${hl.size})",
            view = casillaFilas(labels.toList(), checked),
            botones = listOf(
                Hojas.Boton("Restaurar") {
                val urls = ArrayList<String>()
                for (i in hl.indices) if (checked[i]) urls.add(hl[i].url)
                if (urls.isEmpty()) toast("Marca los canales que quieres devolver") else restoreChannels(urls)
            },
                Hojas.Boton("Todos") { restoreChannels(hl.map { it.url }) },
                Hojas.Boton("Cerrar")
            ))
    }

    private fun restoreChannels(urls: List<String>) {
        Store.unhideChannels(urls)
        hidden = Store.hiddenUrls()
        applyFilter()
        updateHiddenBtn()
        toast("👁 Canales restaurados: ${urls.size}")
    }

    // ------------------------------------------------------------ Salud de canales [FUENTES-1]

    /** Canales de lo que se ve ahora (lista actual, o favoritos si ★ Favs está activo) que no están ocultos y fallaron 2 veces o más seguidas. */
    private fun failedNow(): List<M3uChannel> {
        val f = failed
        if (f.isEmpty()) return emptyList()
        val base = if (favOnly) favChannels else channels
        return visible(base).filter { f.containsKey(it.url) }.sortedByDescending { f[it.url] ?: 0 }
    }

    private fun updateFailBtn() {
        if (!::failBtn.isInitialized) return
        val n = failedNow().size
        iconLabel(failBtn, R.drawable.ic_warning, if (n == 1) "1 falla" else "$n fallan")   // [CANALES-1] [ICONOS-2]
        failBtn.visibility = if (n > 0) View.VISIBLE else View.GONE
    }

    /** Lista de los canales que fallan seguido, con todos desmarcados: se marcan a mano los que se quieran ocultar. */
    private fun showFailedDialog() {
        val fl = failedNow()
        if (fl.isEmpty()) {
            toast("No hay canales con fallos")
            return
        }
        val labels = Array(fl.size) { i -> "${fl[i].name} · falló ${failed[fl[i].url] ?: 2} veces seguidas" }
        val checked = BooleanArray(fl.size)
        var sh: com.google.android.material.bottomsheet.BottomSheetDialog? = null
        sh = Hojas.panel(this, "⚠ Fallan seguido (${fl.size})\nMarca para ocultar · mantén pulsado uno para buscar otra fuente",
            view = casillaFilas(labels.toList(), checked) { i -> if (i in fl.indices) { sh?.dismiss(); findAltSource(fl[i]) } },
            botones = listOf(
                Hojas.Boton("Ocultar marcados") {
                val sel = ArrayList<M3uChannel>()
                for (i in fl.indices) if (checked[i]) sel.add(fl[i])
                if (sel.isEmpty()) toast("No marcaste ningún canal") else hideFailed(sel)
            },
                Hojas.Boton("Olvidar avisos") {
                Store.clearHealth()
                slow = emptySet()
                failed = emptyMap()
                chAdapter.notifyDataSetChanged()
                refreshSections()
                updateFailBtn()
                toast("Avisos ⚠ borrados (los canales siguen igual)")
            },
                Hojas.Boton("Cerrar")
            ))
    }

    // ------------------------------------------------------------ Revisar canales [CHECK-1]

    private class CheckFail(val ch: M3uChannel, val why: String)

    /** Toca 🔎: pide confirmación y revisa los canales que se ven en pantalla; si ya está revisando, lo detiene. */
    private fun onCheckClick() {
        if (checking) {
            stopCheck("⏹ Revisión detenida")
            return
        }
        val list = ArrayList(shown)
        if (list.isEmpty()) {
            toast("No hay canales para revisar")
            return
        }
        val mins = (list.size * 1.5 / 8 / 60).toInt() + 1   // cálculo grueso: 8 a la vez, ~1,5 s por canal
        Hojas.confirm(this, CastvIcons.emoji(this, "🔎 Revisar ${list.size} canales"), "El teléfono pide la lista de cada canal para ver si su servidor responde. No se reproduce nada y se gastan pocos datos.\n\n" +
                "Puede tardar " + (if (mins <= 1) "un minuto" else "unos $mins minutos") + ". Nada se oculta sin que tú aceptes.\n\n" +
                "Ojo: un canal que no responde no siempre está caído; puede estar bloqueado para tu país o tener un enlace que caduca.", "Revisar") { startCheck(list) }
    }

    private fun startCheck(list: List<M3uChannel>) {
        val gen = ++checkGen
        checking = true
        val total = list.size
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val fails = java.util.concurrent.ConcurrentLinkedQueue<CheckFail>()
        val oks = java.util.concurrent.ConcurrentLinkedQueue<String>()   // [FUENTES-1]
        val pool = Executors.newFixedThreadPool(8)
        checkPool = pool
        iconLabel(checkBtn, R.drawable.ic_stop, "0/$total")   // [ICONOS-2]
        statusView.text = "🔎 Revisando $total canales…"
        val listName = listBtn.text.toString()
        for (c in list) {
            pool.execute {
                if (gen != checkGen) return@execute
                val why = MediaServer.checkChannel(c.url)
                if (gen != checkGen) return@execute
                if (why != null) fails.add(CheckFail(c, why)) else oks.add(c.url)
                val n = done.incrementAndGet()
                if (n == total) {
                    Store.recordHealth(fails.map { it.ch.url }, oks.toList())   // [FUENTES-1] una sola escritura al terminar
                    runOnUiThread { if (!isFinishing && gen == checkGen) finishCheck(total, fails.toList(), listName) }
                } else if (n % 5 == 0) {
                    runOnUiThread {
                        if (!isFinishing && gen == checkGen) {
                            iconLabel(checkBtn, R.drawable.ic_stop, "$n/$total")
                            statusView.text = "🔎 Revisando… $n de $total · ${fails.size} sin respuesta"
                        }
                    }
                }
            }
        }
        pool.shutdown()   // deja terminar lo ya pedido y no acepta más
    }

    /** Detiene la revisión (los hilos que sigan en curso terminan solos y su resultado se ignora). */
    private fun stopCheck(msg: String?) {
        checkGen++
        checkPool?.shutdownNow()
        checkPool = null
        checking = false
        iconLabel(checkBtn, R.drawable.ic_search, "Revisar")
        if (msg != null) {
            toast(msg)
            applyFilter()
        }
    }

    private fun finishCheck(total: Int, fails: List<CheckFail>, listName: String) {
        checkPool = null
        checking = false
        iconLabel(checkBtn, R.drawable.ic_search, "Revisar")
        DebugLog.add("CHECK-1: $listName: $total revisados, ${fails.size} sin respuesta")
        slow = Store.slowChannels()
        failed = Store.failedChannels()   // [FUENTES-1]
        applyFilter()
        if (fails.isEmpty()) {
            Hojas.aviso(this, "✅ Todo responde", "Los $total canales revisados respondieron bien.", "Cerrar")
            return
        }
        val byWhy = LinkedHashMap<String, Int>()
        for (f in fails) {
            val k = f.why.substringBefore(" (")
            byWhy[k] = (byWhy[k] ?: 0) + 1
        }
        val resumen = byWhy.entries.sortedByDescending { it.value }.joinToString("\n") { "• ${it.key}: ${it.value}" }
        val favN = fails.count { favs.contains(it.ch.url) }
        Hojas.panel(this, CastvIcons.emoji(this, "🔎 ${fails.size} de $total no responden"),
            message = resumen +
                (if (favN > 0) "\n\n$favN de ellos son favoritos ★ y también se quitarían de tus favoritos." else "") +
                "\n\nPuedes ocultarlos todos (se devuelven con el botón 👁) o elegir cuáles.",
            botones = listOf(
                Hojas.Boton("Ocultar") { hideFailed(fails.map { it.ch }) },
                Hojas.Boton("Ver cuáles") { pickFailed(fails) },
                Hojas.Boton("Cancelar")
            ))
    }

    /** Lista con todos marcados; se desmarcan los que se quieran conservar y se ocultan los demás. */
    private fun pickFailed(fails: List<CheckFail>) {
        val labels = Array(fails.size) { i -> "${fails[i].ch.name} · ${fails[i].why}" }
        val checked = BooleanArray(fails.size) { true }
        var sh: com.google.android.material.bottomsheet.BottomSheetDialog? = null
        sh = Hojas.panel(this, "Sin respuesta (${fails.size})\nMantén pulsado uno para buscar otra fuente",
            view = casillaFilas(labels.toList(), checked) { i -> if (i in fails.indices) { sh?.dismiss(); findAltSource(fails[i].ch) } },
            botones = listOf(
                Hojas.Boton("Ocultar marcados") {
                val sel = ArrayList<M3uChannel>()
                for (i in fails.indices) if (checked[i]) sel.add(fails[i].ch)
                if (sel.isEmpty()) toast("No marcaste ningún canal") else hideFailed(sel)
            },
                Hojas.Boton("Cancelar")
            ))
    }

    private fun hideFailed(cs: List<M3uChannel>) {
        val wasFav = cs.filter { favs.contains(it.url) }   // [DESHACER-2]
        Store.hideChannels(cs)
        hidden = Store.hiddenUrls()
        favs = Store.chFavs()
        if (favOnly) reloadFavChannels()
        applyFilter()
        updateHiddenBtn()
        castvAvisoDeshacer("🗑 ${cs.size} canales ocultos (👁 para restaurar)") { undoHideMany(cs, wasFav) }   // [DESHACER-2]
    }

    override fun onDestroy() {
        checkGen++   // [CHECK-1] si se sale de la pantalla, la revisión se detiene
        try { nowRecv?.let { unregisterReceiver(it) } } catch (e: Exception) { }   // [CANAL-MINI-1]
        QrAdd.close("pantalla cerrada")   // [QR-1]
        QrSend.close("pantalla cerrada")   // [QR-2a]
        checkPool?.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------ Canales

    private fun toggleFavOnly() {
        favOnly = !favOnly
        favGroup = null   // [FAV-GRUPOS-1]
        favNew = false   // [NUEVOS-FAV-1]
        favTop = false   // [FAV-TOP-1]
        favAz = false   // [FAV-AZ-1]
        if (favOnly) iconLabel(favBtn, R.drawable.ic_star, "Favs", accent()) else iconLabel(favBtn, R.drawable.ic_star_border, "Favs")   // [ICONOS-2]
        if (favOnly) reloadFavChannels()   // [FAV-1]
        exportBtn.visibility = if (favOnly) View.VISIBLE else View.GONE   // [M3U-EXPORT-1]
        applyFilter()
    }

    /** [PLAY-GRUPO-1] «▶ Reproducir» (con ★ Favs): abre el primer canal de lo que se ve (un grupo, una búsqueda o todos). Pregunta TV o teléfono como siempre; ⏮ ⏭ recorren esa lista. */
    private fun playShown() {
        val first = shown.firstOrNull()
        if (first == null) { toast("No hay canales para reproducir"); return }
        openChannel(first)
    }

    /** [ALEATORIO-1] Mantener pulsado «▶ Reproducir»: mezcla lo que se ve y abre el primero; ⏮ ⏭ recorren esa lista mezclada. */
    private fun playShuffled() {
        val list = shown.shuffled()
        if (list.isEmpty()) { toast("No hay canales para reproducir"); return }
        toast("🔀 Al azar")
        openChannel(list[0], list)
    }

    /** [ALEATORIO-1] Lista para ⏮ ⏭: la mezclada (si se abrió con «al azar» y trae ese canal) o la que se ve. */
    private fun queueFor(url: String): List<M3uChannel> {
        val q = pendingQueue
        if (q != null && q.any { it.url == url }) return q
        return if (shown.any { it.url == url }) shown else visible(channels)
    }

    // ------------------------------------------------------------ [MULTI-FAV-1] Elegir varios canales

    private fun startSelect() {
        selecting = true
        selBack.isEnabled = true
        updateSelUi()
        chAdapter.notifyDataSetChanged()
    }

    private fun endSelect() {
        selecting = false
        picked.clear()
        selBack.isEnabled = false
        updateSelUi()
        chAdapter.notifyDataSetChanged()
    }

    private fun togglePick(c: M3uChannel) {
        if (picked.remove(c.url) == null) picked[c.url] = c
        updateSelUi()
        chAdapter.notifyDataSetChanged()
    }

    private fun updateSelUi() {
        selBar.visibility = if (selecting) View.VISIBLE else View.GONE
        pickBtn.text = if (selecting) "✕" else "☑"
        if (!selecting) return
        selCount.text = if (picked.isEmpty()) "Toca canales" else "${picked.size} elegidos"
        val allFav = picked.isNotEmpty() && picked.keys.all { favs.contains(it) }
        selFav.text = if (allFav) "☆ Quitar" else "★ Favs"
        selGrp.visibility = if (favOnly) View.VISIBLE else View.GONE
        val a = if (picked.isEmpty()) 0.4f else 1f
        selFav.alpha = a
        selGrp.alpha = a
        selHide.alpha = a
    }

    /** ★ Favs de la barra: si todos los elegidos ya son favoritos los quita; si no, añade los que faltan. */
    private fun pickedFav() {
        if (picked.isEmpty()) { toast("Elige al menos un canal"); return }
        val cur = Store.chFavs()
        val cs = ArrayList(picked.values)
        val remove = cs.all { cur.contains(it.url) }
        var n = 0
        for (c in cs) {
            val isFav = cur.contains(c.url)
            if (remove) { Store.toggleChFav(c.url); Store.forgetChFav(c.url); n++ }
            else if (!isFav) { Store.toggleChFav(c.url); Store.rememberChFav(c); n++ }
        }
        favs = Store.chFavs()
        if (favOnly) reloadFavChannels()
        endSelect()
        applyFilter()
        toast(if (remove) "☆ $n canales quitados de favoritos" else "★ $n canales añadidos a favoritos")
    }

    /** 📁 Grupo de la barra (solo con ★ Favs): mueve los favoritos elegidos a un grupo (o los saca de su grupo). */
    private fun pickedGroup() {
        if (picked.isEmpty()) { toast("Elige al menos un canal"); return }
        val cur = Store.chFavs()
        val cs = picked.values.filter { cur.contains(it.url) }
        if (cs.isEmpty()) { toast("Los canales elegidos no son favoritos"); return }
        fun moveTo(name: String) {
            var n = 0
            for (c in cs) if (Store.setChFavGroup(c.url, name)) n++
            reloadFavChannels()
            endSelect()
            applyFilter()
            toast(if (n == 0) "Sin cambios" else if (name.isEmpty()) "📁 $n canales sin grupo" else "📁 $n canales en «$name»")
        }
        val opts = ArrayList<CharSequence>()
        val acts = ArrayList<() -> Unit>()
        for (n in Store.chFavGroupNames()) { opts.add(CastvIcons.item(this, R.drawable.ic_vp_folder, n)); acts.add { moveTo(n) } }
        opts.add(CastvIcons.item(this, R.drawable.ic_vp_add, "Grupo nuevo…")); acts.add {
            val box = LinearLayout(this)
            box.setPadding(dp(20), dp(8), dp(20), 0)
            val nameIn = EditText(this)
            nameIn.hint = "Nombre (ej. Noticias)"
            nameIn.setSingleLine(true)
            box.addView(nameIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            Hojas.panel(this, "Grupo nuevo",
                view = box,
                botones = listOf(
                    Hojas.Boton("Crear") {
                    val g = nameIn.text.toString().trim()
                    if (g.isEmpty()) toast("Escribe un nombre") else moveTo(g)
                },
                    Hojas.Boton("Cancelar")
                ),
                foco = nameIn)
        }
        opts.add(CastvIcons.item(this, R.drawable.ic_vp_close, "Quitar de su grupo")); acts.add { moveTo("") }
        hojaFilas("Mover ${cs.size} canales a…", opts) { which -> if (which in acts.indices) acts[which]() }
    }

    /** Ocultar de la barra: oculta los elegidos (los favoritos también pierden la ★) con DESHACER. */
    private fun pickedHide() {
        if (picked.isEmpty()) { toast("Elige al menos un canal"); return }
        val cs = ArrayList(picked.values)
        val wasFav = cs.filter { favs.contains(it.url) }
        Hojas.confirm(this, "Ocultar ${cs.size} canales", "Se quitan de la pantalla (y de favoritos si lo eran). Los recuperas con 👁.", "Ocultar") {
                Store.hideChannels(cs)
                hidden = Store.hiddenUrls()
                favs = Store.chFavs()
                if (favOnly) reloadFavChannels()
                endSelect()
                applyFilter()
                updateHiddenBtn()
                castvAvisoDeshacer("🗑 ${cs.size} canales ocultos") { undoHideMany(cs, wasFav) }   // [DESHACER-2]
            }
    }

    private fun undoHideMany(cs: List<M3uChannel>, wasFav: List<M3uChannel>) {
        Store.unhideChannels(cs.map { it.url })
        val cur = Store.chFavs()
        for (c in wasFav) if (!cur.contains(c.url)) {
            Store.toggleChFav(c.url)   // vuelve la ★ que se quitó al ocultarlo
            Store.rememberChFav(c)
        }
        hidden = Store.hiddenUrls()
        favs = Store.chFavs()
        if (favOnly) reloadFavChannels()
        applyFilter()
        updateHiddenBtn()
    }

    // ------------------------------------------------------------ [M3U-EXPORT-1] Exportar ★ Favoritos como .m3u

    /** Arma el .m3u con los favoritos de todas las listas. Los canales con usuario y clave (Xtream) y los que no son http(s) se omiten; devuelve el texto y cuántos se omitieron. */
    private fun favM3u(group: String? = null): Pair<String, Int> {   // [EXPORTA-GRUPO-1] con [group], solo los favoritos de ese grupo
        val leak = Xtream.leakFilter(this)
        val sb = StringBuilder("#EXTM3U\n")
        var skipped = 0
        val fgm = Store.chFavGroupMap()   // [FAV-GRUPOS-1] el grupo propio manda sobre el de la lista
        for (c in Store.chFavChannels()) {
            if (group != null && fgm[c.url] != group) continue   // [EXPORTA-GRUPO-1]
            val low = c.url.lowercase()
            if (!(low.startsWith("http://") || low.startsWith("https://")) || leak(c.url)) { skipped++; continue }
            val name = c.name.replace(Regex("[\\r\\n]+"), " ").trim().ifEmpty { "Canal" }
            sb.append("#EXTINF:-1")
            if (c.logo.startsWith("http", ignoreCase = true)) sb.append(" tvg-logo=\"").append(c.logo.replace("\"", "%22").replace(Regex("\\s"), "")).append("\"")
            val g = (fgm[c.url] ?: c.group).replace(Regex("[\\r\\n]+"), " ").replace('"', '\'').trim()
            if (g.isNotEmpty()) sb.append(" group-title=\"").append(g).append("\"")
            sb.append(',').append(name).append('\n').append(c.url).append('\n')
        }
        return Pair(sb.toString(), skipped)
    }

    private fun exportFavsDialog(group: String? = null) {   // [EXPORTA-GRUPO-1]
        val (text, skipped) = favM3u(group)
        val fileName = if (group == null) "castv-favoritos.m3u" else "castv-" + norm(group).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "grupo" } + ".m3u"
        val n = text.lineSequence().count { it.startsWith("#EXTINF") }
        if (n == 0) {
            toast(if (skipped > 0) "Esos favoritos son de Xtream (llevan usuario y clave): no se exportan" else if (group != null) "Ese grupo no tiene canales" else "Aún no tienes favoritos")
            return
        }
        val extra = if (skipped > 0) "\n\n$skipped canal(es) no se incluyen (Xtream: llevan usuario y clave)." else ""
        Hojas.panel(this, if (group == null) "Exportar favoritos" else "Exportar «$group»",
            message = "$n canales en un archivo .m3u.$extra",
            botones = listOf(
                Hojas.Boton("Compartir") { shareFavM3u(text, fileName) },
                Hojas.Boton("Guardar…") { saveFavM3u(text, fileName) },
                Hojas.Boton("Cancelar")
            ))
    }

    private fun shareFavM3u(text: String, fileName: String = "castv-favoritos.m3u") {
        try {
            val dir = File(cacheDir, "share")
            dir.mkdirs()
            val f = File(dir, fileName)
            f.writeText(text, Charsets.UTF_8)
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.shareprovider", f)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "audio/x-mpegurl"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "Compartir favoritos"))
        } catch (e: Exception) {
            toast("No se pudo compartir el archivo")
        }
    }

    @Suppress("DEPRECATION")
    private fun saveFavM3u(text: String, fileName: String = "castv-favoritos.m3u") {
        exportPending = text
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/x-mpegurl"
            putExtra(Intent.EXTRA_TITLE, fileName)
        }
        try {
            startActivityForResult(i, reqSave)
        } catch (e: Exception) {
            exportPending = null
            toast("No se pudo abrir el selector de archivos")
        }
    }

    // ------------------------------------------------------------ [IMPORTAR-GRUPO-1] Importar un .m3u como grupo de favoritos

    private val importMax = 500   // [IMPORTAR-GRUPO-1] tope de canales nuevos por importación

    @Suppress("DEPRECATION")
    private fun pickImportFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(i, reqImport)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** Lee el archivo elegido (máx. 5 MB) fuera del hilo principal y sigue en [importGroupDialog]. */
    private fun readImportFile(uri: android.net.Uri) {
        thread {
            var text: String? = null
            var tooBig = false
            try {
                contentResolver.openInputStream(uri)?.use { ins ->
                    val bos = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 5 * 1024 * 1024) { tooBig = true; break }
                        bos.write(buf, 0, n)
                    }
                    if (!tooBig) text = bos.toString("UTF-8")
                }
            } catch (e: Exception) { text = null }
            var name = ""
            try {
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) name = cur.getString(0) ?: ""
                }
            } catch (e: Exception) { }
            val t = text
            val big = tooBig
            val fname = name
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                when {
                    big -> toast("El archivo es demasiado grande (máximo 5 MB)")
                    t == null -> toast("No se pudo leer el archivo")
                    else -> importGroupDialog(t, fname)
                }
            }
        }
    }

    /** Muestra cuántos canales entran y pide el nombre del grupo; solo http(s) sin usuario ni clave. Los que ya eran favoritos no se tocan. */
    private fun importGroupDialog(text: String, fileName: String) {
        val leak = Xtream.leakFilter(this)
        val seen = HashSet<String>()
        val ok = ArrayList<M3uChannel>()
        var skipped = 0
        for (c in M3uParser.parse(text.removePrefix("\uFEFF"))) {
            if (!seen.add(c.url)) continue
            if (Xtream.isXtream(c.url) || leak(c.url)) { skipped++; continue }
            ok.add(c)
        }
        if (ok.isEmpty()) {
            toast(if (skipped > 0) "Esos canales llevan usuario y clave: no se importan" else "No encontré canales en ese archivo")
            return
        }
        val have = Store.chFavs()
        val fresh = ok.filter { !have.contains(it.url) }
        if (fresh.isEmpty()) { toast("Todos esos canales ya son favoritos"); return }
        val toAdd = if (fresh.size > importMax) fresh.subList(0, importMax) else fresh
        val already = ok.size - fresh.size
        val info = StringBuilder("${toAdd.size} canales nuevos")
        if (fresh.size > importMax) info.append(" (de ${fresh.size}; se importan los primeros $importMax)")
        if (already > 0) info.append("\n$already ya eran favoritos (siguen en su grupo)")
        if (skipped > 0) info.append("\n$skipped omitidos (llevan usuario y clave)")
        val base = fileName.substringBeforeLast('.').removePrefix("castv-").replace('-', ' ').replace('_', ' ')
            .replace(Regex("[\\r\\n\"]+"), " ").trim().take(30).ifEmpty { "Importados" }
        val box = LinearLayout(this)
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val nameIn = EditText(this)
        nameIn.setSingleLine(true)
        nameIn.setText(base)
        nameIn.setSelection(nameIn.text.length)
        box.addView(nameIn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        Hojas.panel(this, "Importar como grupo",
            message = info.toString(),
            view = box,
            botones = listOf(
                Hojas.Boton("Importar") {
                val g = nameIn.text.toString().replace(Regex("[\\r\\n\"]+"), " ").trim().take(30)
                if (g.isEmpty()) { toast("Escribe un nombre para el grupo"); return@Boton }
                val n = Store.addChFavsToGroup(toAdd, g)
                if (n == 0) { toast("No se agregó ningún canal"); return@Boton }
                favs = Store.chFavs()
                reloadFavChannels()
                if (!favOnly) toggleFavOnly()
                favNew = false
                favTop = false
                favAz = false
                favGroup = if (Store.chFavGroupNames().contains(g)) g else null
                applyFilter()
                toast("✅ $n canales en «$g»")
            },
                Hojas.Boton("Cancelar")
            ),
            foco = nameIn)
    }

    /** [FAV-1] Vuelve a leer los favoritos de todas las listas (con su nombre). */
    private fun reloadFavChannels() {
        favChannels = Store.chFavChannels()
        favNorm = favChannels.map { norm(it.name) }
    }

    private fun toggleFav(c: M3uChannel) {
        val antes = Store.snapshotChFavs()   // [DESHACER-2]
        val on = Store.toggleChFav(c.url)
        if (on) Store.rememberChFav(c) else Store.forgetChFav(c.url)   // [FAV-1]
        favs = Store.chFavs()
        if (favOnly) { reloadFavChannels(); applyFilter() } else { chAdapter.notifyDataSetChanged(); refreshSections() }   // [ESTILO-2]
        if (!on) castvAvisoDeshacer("☆ «${c.name}» quitado de favoritos") {
            Store.restoreChFavs(antes)
            favs = Store.chFavs()
            notes = Store.chNotes()
            if (favOnly) { reloadFavChannels(); applyFilter() } else { chAdapter.notifyDataSetChanged(); refreshSections() }
        }
    }

    private fun isHls(url: String) = url.substringBefore('?').lowercase().endsWith(".m3u8")

    private fun openChannel(c: M3uChannel, queue: List<M3uChannel>? = null) {
        pendingQueue = queue   // [ALEATORIO-1] una apertura normal borra la lista mezclada
        val labels = arrayOf<CharSequence>(
            CastvIcons.item(this, R.drawable.ic_vp_tv, "Al TV"),   // [HLS-TEXTO-1] los canales HLS ya van bien al TV
            CastvIcons.item(this, R.drawable.ic_vp_phone, "En el teléfono"))
        hojaFilas(c.name, labels.toList()) { which ->
                if (which == 0) {
                    val q = pendingQueue
                    TvElegir.antesDeEnviar(this) { pendingQueue = q; playChannel(c, true) }
                } else playChannel(c, false)
            }
    }

    /** Reproduce el canal y esta pantalla se queda abierta para cambiar de canal. */
    private fun playChannel(c: M3uChannel, toTv: Boolean) {
        Store.addLink(c.url, c.name)   // queda en el 🕘 Historial
        Store.rememberRecentChannel(c)   // [ESTILO-2] fila "Continuar"
        if (toTv) {
            // [ZAP-1] la lista que se ve ahora queda como contexto para cambiar de canal con ⏮ ⏭
            Zap.remember(queueFor(c.url), c)
            sendToTv(c.url, c.name)
        } else playOnPhone(c.url, c.name)
    }

    /** [RED-1b] true si la conexión activa es de datos móviles (no Wi-Fi ni cable); también con VPN sobre datos. */
    private fun onMobileData(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 23) return false
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) || cm.isActiveNetworkMetered)
        } catch (e: Exception) { false }
    }

    private fun playOnPhone(url: String, title: String, skipWarn: Boolean = false) {
        // [RED-1b] con datos móviles se pregunta antes de gastar datos (Ajustes › Red)
        if (!skipWarn && getSharedPreferences("castv", MODE_PRIVATE).getBoolean("warn_mobile", true) && onMobileData()) {
            Hojas.confirm(this, "📶 Estás usando datos móviles", "Ver «$title» en el teléfono gastará datos de tu plan. ¿Seguir?", "Reproducir") { playOnPhone(url, title, true) }
            return
        }
        Zap.rememberPhone(queueFor(url), url)   // [ZAP-2] ⏮ ⏭ en el reproductor del teléfono
        val i = Intent(this, VideoPlayerActivity::class.java)
            .putExtra("url", url).putExtra("urlTitle", title)
        @Suppress("DEPRECATION")
        startActivityForResult(i, reqPlayer)
    }

    /** [AVISO-HLS] El canal no se pudo preparar: se dice por qué y se ofrece verlo en el móvil o probar igual en el TV. */
    private fun warnChannel(url: String, title: String, why: String) {
        Hojas.panel(this, "⚠️ Este canal puede no verse en el TV",
            message = "«$title»\n\n$why\n\nPuedes verlo en el teléfono o probar en el TV de todas formas.",
            botones = listOf(
                Hojas.Boton("📱 En el teléfono") { playOnPhone(url, title) },
                Hojas.Boton("📺 Enviar igual") { sendToTv(url, title, true) },
                Hojas.Boton("Cancelar")
            ))
    }

    private fun sendToTv(url: String, title: String, skipCheck: Boolean = false) {
        toast("🚀 Enviando al TV…")
        thread {
            if (TvController.tvIp == null) {
                runOnUiThread { toast("⚠️ TV no encontrado todavía. Espera unos segundos o usa Más › Elegir TV en la pantalla principal.") }
                return@thread
            }
            val hls = isHls(url)
            val phoneIp = CastvNet.localIpAddress(TvController.tvIp)
            val live = hls && phoneIp != null
            // [AVISO-HLS] antes de tocar nada (ni detener lo local), se revisa que el canal se pueda preparar
            if (live && !skipCheck) {
                val why = MediaServer.probeLive(url)
                if (why != null) {
                    Store.markChFail(url)   // [FUENTES-1]
                    DebugLog.add("AVISO-HLS: $title: $why")
                    // [AUTO-FUENTE-1] antes de avisar, se prueba otra fuente del mismo canal (listas ya guardadas)
                    val alt = AltSource.firstWorking(this, title, url)
                    if (alt != null) {
                        DebugLog.add("AUTO-FUENTE: $title: uso otra fuente (${alt.name})")
                        runOnUiThread { if (!isFinishing) { toast("🔁 «$title» no respondía: envío otra fuente"); sendToTv(alt.url, title, true) } }
                        return@thread
                    }
                    runOnUiThread { if (!isFinishing) warnChannel(url, title, why) }
                    return@thread
                }
            }
            sendBroadcast(Intent(MainActivity.ACT_STOP_LOCAL).setPackage(packageName))   // [LOCAL-1] detiene lo local del teléfono
            val mime = if (live) "video/mp2t" else if (hls) "application/vnd.apple.mpegurl" else "video/mp4"
            val sendUrl = if (phoneIp == null) url else if (live) TvSend.liveUrl(phoneIp, url) else TvSend.relayUrl(phoneIp, url, hls)
            DebugLog.add("ENLACE (M3U): $url -> $sendUrl")
            val ok = TvController.setUriAndPlay(sendUrl, title, mime, false)
            if (ok) Store.markChOk(url)   // [FUENTES-1]
            if (ok) sendBroadcast(Intent(MainActivity.ACT_CHANNEL_ON_TV).setPackage(packageName).putExtra("title", title).putExtra("live", live).putExtra("url", url))   // [NOW-1] [FAV-REPRO-3] la barra y la notificación muestran el canal (y su ★)
            runOnUiThread {
                toast(if (ok) "✅ Canal en el TV" else "❌ El TV no aceptó el canal")
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqVoice) {   // [VOZ-1]
            val said = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (resultCode == RESULT_OK && !said.isNullOrEmpty()) {
                searchBox.setText(said)
                searchBox.setSelection(searchBox.text.length)
            }
            return
        }
        if (requestCode == reqImport) {   // [IMPORTAR-GRUPO-1]
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) readImportFile(uri)
            return
        }
        if (requestCode == reqSave) {   // [M3U-EXPORT-1]
            val text = exportPending
            exportPending = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && text != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                    toast("✅ Favoritos guardados")
                } catch (e: Exception) {
                    toast("No se pudo guardar el archivo")
                }
            }
            return
        }
        // 📺 pulsado dentro del reproductor del móvil: se manda ese mismo canal al TV
        if (requestCode == reqPlayer && resultCode == RESULT_OK && data != null && data.hasExtra("tvUrl")) {
            val u = data.getStringExtra("tvUrl") ?: return
            shown.firstOrNull { it.url == u }?.let { Zap.remember(shown, it) }   // [ZAP-2] ⏮ ⏭ también en el TV
            val name = data.getStringExtra("tvName") ?: "Canal"
            TvElegir.antesDeEnviar(this) { sendToTv(u, name) }
        }
    }

    // ------------------------------------------------------------ [FAV-ARRASTRAR-1] Arrastrar un favorito para ordenarlo

    private var dragFrom = -1   // posición (en lo que se ve) del favorito que se arrastra; -1 = nada
    private var dragTo = -1     // posición sobre la que va el dedo
    private var dragLastY = 0f  // y del dedo en pantalla
    private val dragHandler = Handler(Looper.getMainLooper())
    private val dragTick = object : Runnable {   // desplaza la lista sola cuando el dedo está cerca de un borde
        override fun run() {
            if (dragFrom < 0) return
            val loc = IntArray(2)
            channelList.getLocationOnScreen(loc)
            val y = dragLastY - loc[1]
            val edge = dp(64).toFloat()
            if (y < edge) channelList.scrollListBy(-dp(12))
            else if (y > channelList.height - edge) channelList.scrollListBy(dp(12))
            updateDragTarget()
            dragHandler.postDelayed(this, 30)
        }
    }

    /** El asa solo se ofrece con ★ Favs, sin selección, sin búsqueda y sin 🆕 / 🔥 / A–Z (en esas vistas el orden mostrado no es el guardado). */
    private fun dragEnabled(): Boolean = favOnly && !selecting && !favNew && !favTop && !favAz && searchBox.text.isNullOrBlank()

    private fun dragBg(i: Int): Int = when {
        dragFrom < 0 -> Color.TRANSPARENT
        i == dragFrom -> (accent() and 0x00FFFFFF) or 0x44000000
        i == dragTo -> (accent() and 0x00FFFFFF) or 0x77000000
        else -> Color.TRANSPARENT
    }

    /**
     * [TARJETA-3c] Fondo de una fila de canal con la tarjeta única (`Tarjeta`): un margen de 8 dp a los lados y 3 dp arriba y abajo
     * hecho con un `InsetDrawable` (no cambia el diseño de la fila). Marcada (acento translúcido) si está elegida ([sel]) o si
     * [drag] trae color (arrastre de favoritos). Se vuelve a poner el relleno de la fila porque `setBackground` lo reinicia.
     */
    private fun paintRow(v: View, sel: Boolean, drag: Int) {
        val a = if (Color.alpha(drag) > 0) Color.alpha(drag) else if (sel) 0x33 else 0
        val card = if (a > 0) Tarjeta.activa(this, a) else Tarjeta.fondo(this)
        v.background = android.graphics.drawable.InsetDrawable(card, dp(8), dp(3), dp(8), dp(3))
        v.setPadding(dp(8), dp(3), dp(8), dp(3))
    }

    private fun paintDrag() {
        val first = channelList.firstVisiblePosition
        val hc = channelList.headerViewsCount
        for (k in 0 until channelList.childCount) {
            val i = first + k - hc
            if (i in shown.indices) paintRow(channelList.getChildAt(k), false, dragBg(i))   // [TARJETA-3c]
        }
    }

    private fun updateDragTarget() {
        if (shown.isEmpty()) return
        val loc = IntArray(2)
        channelList.getLocationOnScreen(loc)
        val y = (dragLastY - loc[1]).toInt()
        val hc = channelList.headerViewsCount
        val pos = channelList.pointToPosition(channelList.width / 2, y.coerceIn(0, maxOf(channelList.height - 1, 0)))
        val t = if (pos == android.widget.AdapterView.INVALID_POSITION) {
            if (y < channelList.height / 2) channelList.firstVisiblePosition - hc else channelList.lastVisiblePosition - hc
        } else pos - hc
        dragTo = t.coerceIn(0, shown.size - 1)
        paintDrag()
    }

    private fun onHandleTouch(hv: View, ev: android.view.MotionEvent, position: Int): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (!dragEnabled() || position !in shown.indices) return false
                dragFrom = position
                dragTo = position
                dragLastY = ev.rawY
                hv.parent?.requestDisallowInterceptTouchEvent(true)
                hv.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                paintDrag()
                dragHandler.removeCallbacks(dragTick)
                dragHandler.postDelayed(dragTick, 30)
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if (dragFrom < 0) return false
                dragLastY = ev.rawY
                updateDragTarget()
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (dragFrom < 0) return false
                finishDrag(ev.actionMasked == android.view.MotionEvent.ACTION_UP)
                return true
            }
        }
        return false
    }

    /** Al soltar: el favorito queda justo antes (si sube) o justo después (si baja) del favorito sobre el que se soltó. */
    private fun finishDrag(commit: Boolean) {
        val from = dragFrom
        val to = dragTo
        dragFrom = -1
        dragTo = -1
        dragHandler.removeCallbacks(dragTick)
        if (commit && from != to && from in shown.indices && to in shown.indices) {
            if (Store.moveChFavNear(shown[from].url, shown[to].url, to > from)) {
                reloadFavChannels()
                applyFilter()
                toast("↕ Movido")
                return
            }
        }
        chAdapter.notifyDataSetChanged()   // quita el resaltado
    }

    private inner class ChannelAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = (convertView as? LinearLayout) ?: LinearLayout(this@M3uActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@M3uActivity).apply {
                    textSize = Tipo.GRANDE
                    gravity = Gravity.CENTER
                    isFocusable = false
                    setPadding(dp(8), dp(8), dp(12), dp(8))
                })
                addView(ImageView(this@M3uActivity).apply {   // [REGIONES-1c] logo del canal
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    isFocusable = false
                }, LinearLayout.LayoutParams(dp(44), dp(32)).apply { rightMargin = dp(10) })
                addView(LinearLayout(this@M3uActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), dp(8), dp(10))
                    addView(TextView(this@M3uActivity).apply {
                        setTextColor(txtColor)
                        textSize = Tipo.FILA
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@M3uActivity).apply {
                        setTextColor(mutedColor)
                        textSize = Tipo.METADATO
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(TextView(this@M3uActivity).apply {   // [FAV-ARRASTRAR-1] asa para arrastrar (solo se ve con ★ Favs en orden propio)
                    text = "≡"
                    textSize = Tipo.GRANDE
                    gravity = Gravity.CENTER
                    isFocusable = false
                    visibility = View.GONE
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                })
            }
            val c = shown[position]
            val star = v.getChildAt(0) as TextView
            val logo = v.getChildAt(1) as ImageView
            val box = v.getChildAt(2) as LinearLayout
            val handle = v.getChildAt(3) as TextView   // [FAV-ARRASTRAR-1]
            // [COMPACTO-1] fila normal o compacta (se aplica en cada fila: ListView reutiliza las vistas)
            val compact = CastvCompact.on(this@M3uActivity)
            val padV = dp(if (compact) 3 else 8)
            star.setPadding(dp(8), padV, dp(12), padV)
            star.textSize = if (compact) Tipo.PANTALLA else Tipo.GRANDE
            handle.setPadding(dp(14), padV, dp(14), padV)
            val logoLp = logo.layoutParams
            val lw = dp(if (compact) 36 else 44)
            val lh = dp(if (compact) 26 else 32)
            if (logoLp.width != lw || logoLp.height != lh) { logoLp.width = lw; logoLp.height = lh; logo.layoutParams = logoLp }
            box.setPadding(0, dp(if (compact) 4 else 10), dp(8), dp(if (compact) 4 else 10))
            (box.getChildAt(0) as TextView).textSize = if (compact) Tipo.SECUNDARIO else Tipo.FILA
            (box.getChildAt(1) as TextView).textSize = Tipo.METADATO
            if (dragEnabled()) {
                handle.visibility = View.VISIBLE
                handle.setTextColor(mutedColor)
                handle.setOnTouchListener { hv, ev -> onHandleTouch(hv, ev, position) }
            } else {
                handle.visibility = View.GONE
                handle.setOnTouchListener(null)
            }
            val on = favs.contains(c.url)
            val sel = selecting && picked.containsKey(c.url)   // [MULTI-FAV-1]
            if (selecting) {
                star.text = if (sel) "☑" else "☐"
                star.setTextColor(if (sel) accent() else mutedColor)
                star.setOnClickListener { togglePick(c) }
            } else {
                star.text = if (on) "★" else "☆"
                star.setTextColor(if (on) accent() else mutedColor)
                star.setOnClickListener { toggleFav(c); if (favs.contains(c.url)) StarPop.pop(it) }   // [ANIM-1]
            }
            paintRow(v, sel, dragBg(position))   // [FAV-ARRASTRAR-1] [TARJETA-3c] tarjeta; marcada si está elegida o se arrastra
            logo.visibility = View.VISIBLE
            Logos.load(logo, c.logo, c.name)   // [LOGO-FICHA-1]
            if (c.logo.isEmpty()) {   // [PULIDO-3d] sin logo: icono genérico de TV en gris
                logo.setImageResource(R.drawable.ic_tv)
                logo.setColorFilter(mutedColor)
            } else {
                logo.clearColorFilter()
            }
            styleLogo(logo, c.logo)   // [VISTA-1] [VISTA-5]
            // [PULIDO-3b/3c] nombre limpio; categorías en español y etiquetas en la línea gris
            val (shownName, badges) = splitName(c.name)
            val cats = if (c.group.isBlank()) "" else groupKeys(c).joinToString(" · ") { groupLabel(it) }
            (box.getChildAt(0) as TextView).text = (if (failed.containsKey(c.url)) "⚠ " else "") + (if (slow.contains(c.url)) "🐢 " else "") + (if (favOnly && !favNew && newUrls.contains(c.url)) "🆕 " else "") + shownName   // [FUENTES-1] [NUEVOS-DIAS-1]
            val line2 = Epg.nowLine(c)   // [EPG-1] con guía: «▶ programa · hasta HH:MM»; si no, categorías y etiquetas
                ?: listOf(cats, badges).filter { it.isNotEmpty() }.joinToString(" · ")
            val note = notes[c.url]   // [NOTA-CANAL-1] la nota va primero en la línea gris
            (box.getChildAt(1) as TextView).text = if (note.isNullOrEmpty()) line2 else if (line2.isEmpty()) "✎ $note" else "✎ $note · $line2"
            return v
        }
    }
}

// [ESTILO-3] Ánimos: cada uno agrupa categorías (en minúsculas y sin acentos, en inglés de iptv-org y en español).
private class Mood(val label: String, val keys: Set<String>)

private val MOODS = listOf(
    Mood("😴 Relajarme", setOf("relax", "lifestyle", "travel", "outdoor", "relajacion", "estilo de vida", "viajes", "aire libre")),
    Mood("🎭 Entretenimiento", setOf("comedy", "entertainment", "comedia", "entretenimiento")),
    Mood("🧠 Aprender", setOf("documentary", "education", "science", "culture", "documentales", "documental", "educacion", "ciencia", "cultura")),
    Mood("👨‍👩‍👧 Familia", setOf("kids", "family", "animation", "infantil", "familia", "animacion")),
    Mood("🎬 Cine y series", setOf("movies", "series", "classic", "peliculas", "pelicula", "cine", "clasicos")),
    Mood("⚽ Deportes", setOf("sports", "sport", "deportes", "deporte")),
    Mood("📰 Informarme", setOf("news", "weather", "business", "legislative", "noticias", "clima", "negocios", "legislativo")),
    Mood("🎵 Música", setOf("music", "musica"))
)

// [PULIDO-3b] Categorías de iptv-org en español (clave en minúsculas); las que no estén salen tal cual.
private val GROUP_ES = mapOf(
    "animation" to "Animación", "auto" to "Autos", "business" to "Negocios", "classic" to "Clásicos",
    "comedy" to "Comedia", "cooking" to "Cocina", "culture" to "Cultura", "documentary" to "Documentales",
    "education" to "Educación", "entertainment" to "Entretenimiento", "family" to "Familia",
    "general" to "General", "kids" to "Infantil", "legislative" to "Legislativo",
    "lifestyle" to "Estilo de vida", "movies" to "Películas", "music" to "Música", "news" to "Noticias",
    "outdoor" to "Aire libre", "relax" to "Relax", "religious" to "Religión", "science" to "Ciencia",
    "series" to "Series", "shop" to "Compras", "sports" to "Deportes", "travel" to "Viajes",
    "weather" to "Clima", "undefined" to "Sin grupo"
)

// [PULIDO-3c] "[algo]" (cualquiera) o "(720p)" / "(1080i)" al nombre del canal.
private val TAG_RE = Regex("""\s*(?:\[([^\]]+)]|\((\d{3,4}[pi])\))""")
