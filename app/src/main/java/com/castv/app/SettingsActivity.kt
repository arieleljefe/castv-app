package com.castv.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * [UI-1b] Pantalla de Ajustes (botón ⋮), organizada por categorías como en VLC.
 * Tema, color y borrado se cambian aquí mismo. Respaldo y "Mis redes y contacto" le piden a
 * MainActivity que los abra (extra "action": "backup" o "socials") y esta pantalla se cierra.
 */
class SettingsActivity : CastvActivity() {   // [TEXTO-TAM-1]

    private lateinit var content: LinearLayout
    private lateinit var headerTitle: TextView
    private var openSection: String? = null   // [AJUSTES-3] sección abierta (null = portada)
    private val sectionBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { showSection(null) }
    }
    private val renderSearch = Runnable { render() }   // [ORG-2] repintado diferido de la búsqueda
    private var unlocked = false   // [PARENTAL-1] PIN ya escrito en esta sesión de Ajustes
    private var txtColor = Color.BLACK
    private var mutedColor = Color.GRAY
    private var lineColor = Color.GRAY

    private val accentNames get() = Themes.names

    // [AJUSTES-2a] buscador y estilo de subtítulos
    private lateinit var search: EditText
    private var query = ""
    private val subSizeNames = arrayOf("Pequeño", "Mediano", "Grande", "Muy grande")
    private val subColorNames = arrayOf("Blanco", "Amarillo", "Cian", "Verde")
    private val subBgNames = arrayOf("Semitransparente", "Opaco", "Sin fondo")

    private class Entry(
        val section: String, val title: String, val subtitle: String?, val onClick: (() -> Unit)?)

    private fun prefs() = getSharedPreferences("castv", MODE_PRIVATE)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = castvAviso(m)   // [INTERFAZ-1b]

    private fun accent(): Int {
        return Themes.accentNow(this)   // [TEMAS-8a-2] hex exacto si lo hay
    }

    /** Tema guardado: 0 = Sistema, 1 = Claro, 2 = Oscuro (por defecto Oscuro, igual que MainActivity). */
    private fun savedTheme(): Int = prefs().getInt("theme", 2)

    /** Color de acento guardado (0 a 9, ver Themes.names). */
    private fun savedAccent(): Int = Themes.saved(this)   // [TEMAS-1]

    private fun themeLabel(): String = when (savedTheme()) {
        0 -> "Sistema"
        1 -> "Claro"
        else -> "Oscuro"
    }

    private fun applyThemeMode(mode: Int) {
        AppCompatDelegate.setDefaultNightMode(when (mode) {
            0 -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            1 -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_YES
        })
    }

    /** Android 11+: se puede mandar a la papelera del sistema. Misma regla que MainActivity. */
    private fun useTrash(): Boolean =
        Build.VERSION.SDK_INT >= 30 && prefs().getBoolean("trash", true)

    override fun onCreate(savedInstanceState: Bundle?) {
        applyThemeMode(savedTheme())
        super.onCreate(savedInstanceState)
        Store.init(this)   // [AJUSTES-2b] por si Android recrea Ajustes sin pasar por MainActivity
        if (Perms.blocksSettings(this)) {   // [PERMISOS-1] este perfil no tiene Ajustes (cubre cualquier camino que los abra)
            android.widget.Toast.makeText(this, "🔒 Ajustes no está disponible en este perfil", android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        if (intent.getBooleanExtra("ayuda_remota", false)) window.decorView.post { showAyudaRemota() }   // [AYUDA-REMOTA-1] al tocar el aviso
        Themes.apply(this)   // [TEMAS-1]

        txtColor = ContextCompat.getColor(this, R.color.vlc_text)
        // [INTERFAZ-d2] el gris secundario se perdía sobre las flores del fondo: algo más cerca del color del texto (R14: la transparencia no se toca)
        mutedColor = androidx.core.graphics.ColorUtils.blendARGB(
            ContextCompat.getColor(this, R.color.vlc_muted), ContextCompat.getColor(this, R.color.vlc_text), 0.4f)
        lineColor = Themes.color(this, R.attr.castvStroke)   // [TEMAS-2]

        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))   // [TEMAS-2] [FONDO-IMG-1]
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        // Encabezado: ← Ajustes
        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(8), dp(8), dp(16), dp(8))
        val back = TextView(this)
        back.text = "←"
        back.textSize = Tipo.GRANDE
        back.setTextColor(txtColor)
        back.gravity = Gravity.CENTER
        back.contentDescription = "Atrás"
        back.setPadding(dp(12), dp(4), dp(12), dp(4))
        back.setOnClickListener { if (openSection != null) showSection(null) else finish() }   // [AJUSTES-3]
        header.addView(back)
        val title = TextView(this)
        headerTitle = title
        title.text = "Ajustes"
        title.textSize = Tipo.GRANDE
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        title.setTextColor(txtColor)
        header.addView(title)
        root.addView(header)

        // [AJUSTES-2a] Buscador de ajustes (fuera del ScrollView para no perder el foco al redibujar)
        search = EditText(this)
        search.hint = "Buscar ajustes"   // [PULIDO-AJUSTES-1] la lupa es un icono vectorial, no un emoji
        search.isSingleLine = true
        search.textSize = Tipo.FILA
        search.setTextColor(txtColor)
        search.setHintTextColor(mutedColor)
        search.setPadding(dp(16), dp(10), dp(44), dp(10))   // [BUSCAR-X-1] deja sitio para la ✕
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)   // [PULIDO-AJUSTES-1]
        search.compoundDrawablePadding = dp(10)
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(search, android.content.res.ColorStateList.valueOf(mutedColor))
        val boxBg = GradientDrawable()
        boxBg.setColor(Themes.color(this, R.attr.castvSurface))   // [TEMAS-2]
        boxBg.cornerRadius = dp(10).toFloat()
        search.background = boxBg
        // [BUSCAR-X-1] ✕ para borrar lo escrito en un toque (solo se ve si hay texto)
        val clearBtn = TextView(this)
        clearBtn.text = "✕"
        clearBtn.textSize = Tipo.FILA
        clearBtn.setTextColor(mutedColor)
        clearBtn.gravity = Gravity.CENTER
        clearBtn.contentDescription = "Borrar búsqueda"
        clearBtn.visibility = View.GONE
        clearBtn.setOnClickListener { search.setText("") }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                clearBtn.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE   // [BUSCAR-X-1]
                // [ORG-2] `render()` reconstruye todas las opciones (lee preferencias, TVs guardadas, etc.): al escribir se
                // espera 150 ms a la última letra en vez de repintar con cada tecla; al borrar todo se repinta ya.
                content.removeCallbacks(renderSearch)
                if (query.isEmpty()) render() else content.postDelayed(renderSearch, 150)
            }
        })
        val searchLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        searchLp.setMargins(dp(16), 0, dp(16), dp(4))
        val searchBox = android.widget.FrameLayout(this)   // [BUSCAR-X-1] buscador + ✕ a la derecha
        searchBox.addView(search, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        searchBox.addView(clearBtn, android.widget.FrameLayout.LayoutParams(
            dp(44), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END))
        root.addView(searchBox, searchLp)

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(this)
        scroll.addView(content)
        // [SECCIONES-6] velo suave detrás de las filas (15 % arriba, 35 % abajo; oscuro si el texto del tema es claro): el fondo ilustrado deja de comerse el texto sin subir la opacidad de los paneles (R14)
        val veilRgb = if (androidx.core.graphics.ColorUtils.calculateLuminance(txtColor) > 0.5) 0x000000 else 0xFFFFFF
        scroll.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf((0x26 shl 24) or veilRgb, (0x59 shl 24) or veilRgb))
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        onBackPressedDispatcher.addCallback(this, sectionBack)   // [AJUSTES-3]
        openSection = savedInstanceState?.getString("section")   // se conserva al cambiar color o tema
        render()
        if (savedInstanceState == null) intent.getStringExtra("q")?.let { search.setText(it) }   // [EDITOR-1] el editor de temas abre Ajustes ya filtrado

        // [PARENTAL-1] con PIN activo, Ajustes solo se abre con el PIN
        unlocked = savedInstanceState?.getBoolean("unlocked") ?: false
        // [UPDATE-2] viene del aviso "Hay una versión nueva" → abre directo la búsqueda de actualización
        val autoUpdate = savedInstanceState == null && intent.getBooleanExtra("autoUpdate", false)
        val devAi = savedInstanceState == null && intent.getBooleanExtra("dev_ai", false)   // [DEV-TABS-1]
        if (pinSet() && !unlocked) {
            content.visibility = View.INVISIBLE
            askPin("Ajustes bloqueados", exitOnCancel = true) {
                unlocked = true
                content.visibility = View.VISIBLE
                if (autoUpdate) checkUpdate()
                if (devAi) showIaTests()
            }
        } else {
            unlocked = true
            if (autoUpdate) checkUpdate()
            if (devAi) showIaTests()
        }
    }

    override fun onDestroy() {
        QrSend.close("pantalla cerrada")   // [QR-2b]
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("unlocked", unlocked)
        outState.putString("section", openSection)
    }

    // ------------------------------------------------------------ Contenido

    private fun norm(t: String): String =
        Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    private fun entries(): List<Entry> {
        val l = ArrayList<Entry>()
        l.add(Entry("Interfaz", "Tema",   // [TEMAS-7] un solo lugar: modo, acento, fondo, imagen o arte, forma y letra
            "Modo, acento, fondo, imagen, forma y letra · " + Themes.packLabel(this), { openThemeEditor() }))

        l.add(Entry("Interfaz", "Tema automático por hora",   // [TEMAS-8d]
            if (Themes.autoOn(this)) "Sí: día " + Themes.autoDay(this).ifEmpty { "—" } + " (" + Themes.clock(Themes.autoFrom(this)) +
                ") · noche " + Themes.autoNight(this).ifEmpty { "—" } + " (" + Themes.clock(Themes.autoTo(this)) + ")"
            else "No: el tema no cambia solo",
            { autoThemeMenu() }))

        l.add(Entry("Interfaz", "Acento al azar cada día",   // [TEMAS-8f]
            if (Themes.dailyOn(this)) "Sí: un color nuevo de la paleta cada día" else "No: el acento no cambia solo",
            { toggleDailyAccent() }))

        l.add(Entry("Interfaz", "Tamaño del texto", CastvTextSize.names[CastvTextSize.saved(this)],   // [TEXTO-TAM-1]
            { pickTextSize() }))

        l.add(Entry("Interfaz", "Color de los iconos",   // [INTERFAZ-1]
            CastvIconStyle.colorNames[CastvIconStyle.color(this)] + " · en los menús de ⋮ y mantener pulsado",
            { pickIconColor() }))

        l.add(Entry("Interfaz", "Tamaño de los iconos",   // [INTERFAZ-1]
            CastvIconStyle.sizeNames[CastvIconStyle.size(this)] + " · en los menús de ⋮ y mantener pulsado",
            { pickIconSize() }))

        l.add(Entry("Interfaz", "Transparencia de paneles",   // [FONDO-PANEL-1]
            Themes.panelNames[BgImage.panel(this)] + (if (BgImage.stamp(this) == 0) " · se nota con imagen o fondo ilustrado" else ""),
            { pickPanel() }))

        l.add(Entry("Interfaz", "Mis fondos",   // [FONDOS-1]
            BgImage.gallery(this).size.let { n -> if (n == 0) "Guarda varias imágenes y elige una" else "$n imágenes" + (if (BgImage.galleryDaily(this)) " · cambia cada día" else "") },
            { showGallery() }))

        l.add(Entry("Interfaz", "Barra inferior",   // [INTERFAZ-2]
            CastvNavStyle.names[CastvNavStyle.saved(this)],
            { pickNavStyle() }))

        l.add(Entry("Interfaz", "Al abrir la app",   // [INICIO-1]
            if (prefs().getBoolean("start_home", true)) "Inicio («Para ti»)" else "Video o Audio, donde lo dejaste",
            { toggleStartHome() }))

        l.add(Entry("Interfaz", "Atajos del icono",   // [ATAJOS-43]
            IconShortcuts.selected(this).joinToString(" · ") { it.name }.ifEmpty { "Ninguno" },
            { pickIconShortcuts() }))

        l.add(Entry("Interfaz", "Icono de la app",   // [ICONO-APP-1]
            IconoApp.nombre(this), { pickIconoApp() }))

        l.add(Entry("Interfaz", "Miniaturas anchas",   // [TEMAS-4]
            if (RowStyle.wide(this)) "Sí: videos con miniatura 16:9 y botón ＋" else "No: miniatura cuadrada como siempre",
            { toggleWide() }))

        l.add(Entry("Interfaz", "Carátula con fondo desenfocado",   // [ARTE-DESENF-1]
            if (ArtBlur.on(this)) "Sí: en el reproductor desplegado, la carátula grande lleva detrás ella misma borrosa"
            else "No: carátula centrada con franjas a los lados, como antes",
            { toggleArtBlur() }))

        l.add(Entry("Interfaz", "Filas compactas",   // [COMPACTO-1]
            if (CastvCompact.on(this)) "Sí: filas más bajas en Pistas, Videos y Canales" else "No: filas como siempre",
            { toggleCompact() }))

        l.add(Entry("Interfaz", "Deslizar filas (cola · favorito)",   // [ORG-1] antes en Más
            if (RowStyle.swipe(this)) "Sí: → añade a la cola, ← marca favorito (en la lista de Pistas y Videos)"
            else "No: las filas no responden al deslizar", { toggleSwipeRows() }))

        l.add(Entry("Interfaz", "Botones grandes (modo sofá)",   // [SOFA-1]
            if (CastvSofa.on(this)) "Sí: botones más grandes en el reproductor de música, el de video y el widget"
            else "No: botones como siempre", { toggleSofa() }))

        l.add(Entry("Interfaz", "Vibración al tocar",   // [VIBRA-1]
            if (hapticOn()) "Sí: vibración suave en ▶, ⏮ ⏭ y ★ (si el teléfono tiene activada la vibración al tocar)"
            else "No", { toggleHaptic() }))

        l.add(Entry("Interfaz", "Sonidos al tocar",   // [SONIDO-UI-1]
            if (SonidosUi.estilo(this) == 0) "No" else "Sí: " + SonidosUi.nombres[SonidosUi.estilo(this)] + " en ▶, ⏮ ⏭ y al deslizar filas",
            { pickSonidos() }))

        l.add(Entry("Interfaz", "Restablecer apariencia",   // [TEMAS-8j]
            "Vuelve al aspecto de fábrica (tema, color, fondo, forma, letra, iconos, tamaños). Tus temas guardados se quedan",
            { confirmResetLook() }))

        l.add(Entry("Subtítulos", "Tamaño", subSizeNames[stSize()],
            { pickSub("Tamaño", subSizeNames, stSize(), "style_size") }))
        l.add(Entry("Subtítulos", "Negrita", if (stBold()) "Sí" else "No", { toggleSubBold() }))
        l.add(Entry("Subtítulos", "Color del texto", subColorNames[stColor()],
            { pickSub("Color del texto", subColorNames, stColor(), "style_color") }))
        l.add(Entry("Subtítulos", "Fondo", subBgNames[stBg()],
            { pickSub("Fondo", subBgNames, stBg(), "style_bg") }))
        l.add(Entry("Subtítulos", "Idioma de los subtítulos con IA", WhisperModel.langName(this),
            { pickIaLang() }))   // [IA-4]
        l.add(Entry("Guardián, reglas y voz IA", "Modelo de voz (IA)", iaModelStatus(),
            { pickIaModel() }))   // [IA-4]
        l.add(Entry("Guardián, reglas y voz IA", "Eliminar modelo de voz (IA)", iaUsedStatus(),
            { pickIaDelete() }))   // [IA-5]
        l.add(Entry("Subtítulos", "Restablecer estilo",
            "Tamaño mediano, texto blanco, fondo semitransparente", { resetSubStyle() }))

        // [RED-1] Red · [ORG-1] todo lo del servidor y la red en un solo lugar
        l.add(Entry("Red", "Avisar con datos móviles",
            if (warnMobile()) "Sí: pregunta antes de reproducir un enlace en el teléfono" else "No",
            { toggleWarnMobile() }))
        l.add(Entry("Red", "Avisar en redes de uso medido",   // [AHORRO-RED-1]
            if (warnMetered()) "Sí: pregunta antes de mandar al TV un enlace o canal de internet desde una Wi-Fi de uso medido (gasta datos de esa red)" else "No",
            { toggleWarnMetered() }))
        l.add(Entry("Red", "IP del teléfono", CastvNet.localIpAddress(TvController.tvIp) ?: "Sin conexión Wi-Fi", null))

        // [PUERTO-1] Puerto real del servidor interno (solo informativo)
        val srvErr = ServerState.error
        l.add(Entry("Red", "Puerto del servidor",
            if (srvErr != null) "Sin puerto libre (se prueba del 8000 al 8010)"
            else "${ServerPort.port} (se busca uno libre del 8000 al 8010)", null))
        // [RED-1] interruptor del servidor protegido
        l.add(Entry("Red", "Proteger el servidor",
            if (netGuardOn()) "Sí: solo este teléfono y la TV elegida pueden pedir videos y canales (toca para cambiar)"
            else "No: cualquier equipo de tu Wi-Fi puede pedirlos, como antes (toca para cambiar)",
            { toggleNetGuard() }))
        // [GUARDIAN-26b] apagado por defecto
        l.add(Entry("Guardián, reglas y voz IA", "Guardián de batería y calor",
            if (BatteryGuard.isOn(this)) "Sí: avisa con poca batería o calor al enviar; en el espejo baja la calidad"
            else "No (toca para encender)",
            { toggleGuardian() }))
        // [AUTOMAT-28] reglas «cuando pase esto, haz esto»: apagadas por defecto
        l.add(Entry("Guardián, reglas y voz IA", "Automatizaciones", Automations.summary(this), { Automations.dialog(this) { render() } }))
        l.add(Entry("Red", "Avisos locales", LocalNotices.summary(this), { LocalNotices.dialog(this) { render() } }))   // [AVISOS-46]

        // [GESTOS-16] interruptor general de los gestos del reproductor de video
        l.add(Entry("Video", "Gestos del reproductor",
            if (gAllOn()) "Activados (cada uno se puede apagar abajo)" else "Apagados: solo un toque muestra u oculta los controles",
            { toggleGAll() }))
        // [GESTO-1] Vídeo
        l.add(Entry("Video", "Salto con doble toque", "${dtapSec()} segundos (en el reproductor de video)", { pickDtap() }))
        // [GESTOS-AJ-1] cada gesto se puede activar o desactivar; velocidad, controles y botones
        l.add(Entry("Video", "Deslizar de lado: adelantar", gState("g_seek"), { toggleG("g_seek", "Deslizar de lado") }))
        l.add(Entry("Video", "Deslizar a la derecha: brillo", gState("g_bright"), { toggleG("g_bright", "Brillo") }))
        l.add(Entry("Video", "Deslizar a la izquierda: volumen", gState("g_vol"), { toggleG("g_vol", "Volumen") }))
        l.add(Entry("Video", "Deslizar al centro: cambiar de canal", gState("g_zap") + " (arriba = siguiente, abajo = anterior; solo con canales de una lista)", { toggleG("g_zap", "Cambiar de canal") }))   // [ZAP-3]
        l.add(Entry("Canales", "Guía de programación (EPG)", epgState() + " (muestra «Ahora» en Canales y en el reproductor; con datos móviles solo se actualiza a mano desde 📅)", { toggleEpg() }))   // [EPG-1]
        l.add(Entry("Video", "Doble toque", gState("g_dtap") + " (con el doble toque apagado, dos toques muestran u ocultan los controles)", { toggleG("g_dtap", "Doble toque") }))
        l.add(Entry("Video", "Mantener pulsado: acelerar", gState("g_hold"), { toggleG("g_hold", "Mantener pulsado") }))
        l.add(Entry("Video", "Velocidad al mantener pulsado", fastNames[fastIdx()], { pickFast() }))
        l.add(Entry("Video", "Zoom con pellizco", gState("g_pinch"), { toggleG("g_pinch", "Zoom con pellizco") }))
        l.add(Entry("Video", "Tiempo de los controles", "Se esconden a los ${hideLabels[hideIdx()]}", { pickHide() }))
        l.add(Entry("Video", "Salto de los botones −N / +N", btnLabel(btnSecPref()), { pickBtn() }))
        l.add(Entry("Video", "Recordar brillo",   // [GESTO-2]
            if (rememberBright()) "Sí: el video se abre con el último brillo que pusiste"
            else "No: el video usa el brillo del teléfono", { toggleRememberBright() }))
        l.add(Entry("Video", "Preguntar antes de continuar",   // [CONFIRMAR-1]
            if (resumeAsk()) "Sí: al abrir un video con punto guardado pregunta si seguir o empezar de nuevo"
            else "No: continúa solo desde donde lo dejaste", { toggleResumeAsk() }))
        l.add(Entry("Video", "Ventana flotante al pulsar Inicio",   // [PIP-2]
            if (pipAuto()) "Sí: el video sigue en una ventana flotante al salir con Inicio"
            else "No: el video se pausa al salir (la ventana manual sigue en 🛠 › 🪟)", { togglePipAuto() }))
        l.add(Entry("Video", "Consejos de gestos", "Cómo usar los gestos del reproductor de video", { sendAction("tips") }))   // [NOVEDADES-1]

        // [BIBLIO-1] Biblioteca
        l.add(Entry("Biblioteca", "Re-escanear al volver a la app",
            if (rescanOnResume()) "Sí: actualiza la lista si pasó más de un minuto"
            else "No: solo al abrir la app o cambiar de pestaña",
            { toggleRescan() }))
        l.add(Entry("Biblioteca", "Re-escanear ahora", "Vuelve a leer los videos y la música del teléfono", { sendAction("rescan") }))   // [REORDENAR-CASA-1c]
        val hiddenF = hiddenFolders()   // [CARPETAS-1]
        val onHiddenF: (() -> Unit)? = if (hiddenF.isEmpty()) null else ({ pickHiddenFolders() })
        l.add(Entry("Biblioteca", "Carpetas ocultas",
            if (hiddenF.isEmpty()) "Ninguna (mantén pulsada una carpeta en el selector 📁 para ocultarla)"
            else "${hiddenF.size} ocultas (toca para elegir cuáles mostrar de nuevo)", onHiddenF))
        val hidden = Store.hiddenChannels().size
        val onHidden: (() -> Unit)? = if (hidden == 0) null else ({ confirmUnhideAll(hidden) })
        l.add(Entry("Canales", "Canales ocultos",
            if (hidden == 0) "Ninguno" else "$hidden ocultos (tocar para mostrarlos todos)", onHidden))

        l.add(Entry("Biblioteca", "Reparar biblioteca",   // [REPARAR-41]
            "Recupera favoritos, listas e historial de archivos renombrados",
            { LibraryRepair.open(this) { toast(it) } }))

        // [AUDIO-1] Audio
        l.add(Entry("Reproducción", "Sin pausa entre canciones",   // [GAPLESS-1]
            if (gaplessOn()) "Sí: la siguiente canción empieza sin silencio (música del teléfono: lista, cola y repetir todo)"
            else "No: como siempre", { toggleGapless() }))
        l.add(Entry("Reproducción", "Fundido entre canciones",   // [GAPLESS-1]
            if (xfadeIdx() == 0) "Apagado"
            else xfadeLabels[xfadeIdx()] + ": una canción baja mientras la otra sube (tiene prioridad sobre «Sin pausa»)", { pickXfade() }))
        l.add(Entry("Reproducción", "Seguir con música parecida",   // [INFINITA-1]
            if (infiniteOn()) "Sí: con «Repetir toda la lista», al acabar la lista se añaden temas parecidos de tu biblioteca (música del teléfono)"
            else "No: la lista vuelve a empezar", { toggleInfinite() }))

        // [PARENTAL-1] Control parental
        l.add(Entry("Control parental", "PIN de bloqueo",
            if (pinSet()) "Activado: se pide para abrir Ajustes (toca para cambiarlo o quitarlo)"
            else "Sin PIN (toca para crear uno de 4 a 6 números)",
            { onPinRow() }))
        if (pinSet()) {   // [PARENTAL-2] qué protege el PIN además de Ajustes
            l.add(Entry("Control parental", "Pedir PIN para borrar archivos",
                if (pinFlag("pin_delete", true)) "Sí" else "No", { togglePinFlag("pin_delete", true) }))
            l.add(Entry("Control parental", "Pedir PIN para abrir Canales",
                if (pinFlag("pin_channels", false)) "Sí" else "No", { togglePinFlag("pin_channels", false) }))
        }

        // [AJUSTES-2b] Emisión al TV (solo informativo)
        val tvIp = TvController.tvIp
        l.add(Entry("Emisión al TV", "Salida al abrir la app", outStartNames[outStartIdx()], { pickOutStart() }))   // [SALIDA-INI-1]
        l.add(Entry("Emisión al TV", "Calidad en TV", tvQualityNames[tvQualityIdx()] + (if (tvQualityIdx() == 3 && NetLearn.lastNote.isNotEmpty()) "\nÚltima vez, " + NetLearn.lastNote else ""), { pickTvQuality() }))   // [CALIDAD-1] [APRENDE-27]
        l.add(Entry("Emisión al TV", "Preguntar a qué TV enviar",   // [TV-ELEGIR-1]
            if (TvElegir.preguntar(this)) "Sí: cada vez que eliges algo para enviar" else "No: se usa la TV elegida",
            { TvElegir.cambiarPreguntar(this); render() }))
        l.add(Entry("Emisión al TV", "TV detectada", tvIp?.toString() ?: "Ninguna todavía", null))

        // [AJUSTES-2b] Historial
        val recentLinks = Store.links().count { !it.fav }
        val onLinks: (() -> Unit)? = if (recentLinks == 0) null else ({ confirmClearLinks(recentLinks) })
        l.add(Entry("Historial", "Historial de enlaces",
            if (recentLinks == 0) "Vacío (los favoritos se conservan)"
            else "$recentLinks recientes (los favoritos se conservan)", onLinks))
        val nSearch = Store.recentSearches().size   // [BUSQ-RECIENTES-1]
        val onSearch: (() -> Unit)? = if (nSearch == 0) null else ({ confirmClearSearches(nSearch) })
        l.add(Entry("Historial", "Búsquedas recientes",
            if (nSearch == 0) "Vacío (salen al tocar el buscador de la biblioteca)"
            else "$nSearch guardadas (tocar para borrarlas)", onSearch))
        val resumes = Store.resumeCount()
        val onResume: (() -> Unit)? = if (resumes == 0) null else ({ confirmClearResume(resumes) })
        l.add(Entry("Historial", "Continuar donde lo dejé",
            if (resumes == 0) "Sin puntos guardados" else "$resumes puntos guardados en videos y canciones", onResume))

        if (Build.VERSION.SDK_INT >= 30) {
            l.add(Entry("Biblioteca", "Eliminado",   // [AJUSTES-POCAS-1] antes en «Almacenamiento»
                if (useTrash()) "A la papelera de Android" else "Permanente (no se puede deshacer)",
                { toggleTrash() }))
        }

        // [DEV-HUB-1] Avanzado: todo lo de desarrollador en un solo lugar (registro, barrido, TVs guardadas, red, informe, pruebas de IA)
        val nTvsSaved = try { TvMemoria.all(this).size } catch (e: Exception) { 0 }
        l.add(Entry("Avanzado", "Desarrollo",
            "Registro, red y TVs, servidor y herramientas" +
                (if (nTvsSaved > 0) " · " + (if (nTvsSaved == 1) "1 TV guardada" else "$nTvsSaved TVs guardadas") else ""),
            { startActivity(Intent(this, DevLogActivity::class.java)) }))
        l.add(Entry("Avanzado", "Diagnóstico",   // [DIAGNOSTICO-1]
            "Informe completo con IP, TVs, cierres y registro: se ve aquí y se comparte tal cual", { showDiagnostico() }))

        // [UPDATE-1] Actualizaciones desde GitHub
        l.add(Entry("Actualizaciones", "Buscar actualización",
            updateInstalledText() + " · se descarga de GitHub", { checkUpdate() }))
        l.add(Entry("Actualizaciones", "Volver a la versión anterior",   // [VOLVER-1b]
            "Recompila un build anterior en GitHub y lo instala encima", { volverAtras() }))
        l.add(Entry("Actualizaciones", "Canal de actualizaciones",   // [ACTUALIZACIONES-1]
            if (Updater.channel(this) == Updater.CHANNEL_LATEST) "Último parche: también ofrece los builds de prueba de main, sin etiqueta" else "Estable: solo las versiones con etiqueta",
            { chooseUpdateChannel() }))
        l.add(Entry("Actualizaciones", "Avisar de versiones nuevas",   // [UPDATE-2]
            if (updateNotify()) "Sí: al abrir la app avisa si hay una versión nueva" else "No: solo buscas a mano",
            { toggleUpdateNotify() }))

        l.add(Entry("Respaldo", "Exportar o importar respaldo",
            "Favoritos, listas, historial de enlaces, listas M3U y ajustes", { sendAction("backup") }))
        l.add(Entry("Respaldo", "Enviar respaldo a otro teléfono",   // [QR-2b]
            "Con QR, por el Wi-Fi: sin cables ni correo", { confirmBackupQr() }))
        l.add(Entry("Respaldo", "Respaldo de mis fondos",   // [TEMAS-10]
            "Mi imagen y Mis fondos en un .zip aparte", { showFondosBackup() }))
        l.add(Entry("Respaldo", "Respaldo automático a la PC",   // [RESPALDOPC-33]
            RespaldoPc.resumen(this), { showRespaldoPc() }))

        l.add(Entry("Acerca de", "Acerca de CASTV", "Versión, redes y contacto, librerías y licencia",
            { startActivity(Intent(this, AboutActivity::class.java)) }))   // [ACERCA-1]
        l.add(Entry("Acerca de", "Guía de inicio", "Tres pantallas para empezar a usar CASTV",   // [ORG-1] antes en Más
            { StartGuide.show(this, 0) }))
        l.add(Entry("Acerca de", "Ayuda", "Pasos cortos para lo que más se pregunta: la TV, los enlaces, el respaldo",   // [AYUDA-1]
            { showAyuda() }))
        l.add(Entry("Acerca de", "Versión", versionText(), null))
        return l
    }

    /** [AJUSTES-3] Abre una sección (o vuelve a la portada con null). */
    private fun showSection(name: String?) {
        openSection = name
        render()
    }

    /** [ORG-1] Cómo se agrupan las secciones en la portada de Ajustes. */
    private val homeBlocks = listOf(
        "Uso" to listOf("Interfaz", "Subtítulos", "Video", "Reproducción"),
        "Contenido" to listOf("Biblioteca", "Canales", "Historial", "Control parental"),
        "TV y red" to listOf("Emisión al TV", "Red"),
        "Sistema" to listOf("Guardián, reglas y voz IA", "Respaldo", "Actualizaciones", "Avanzado", "Acerca de"))

    private fun sectionSummary(name: String): String? = when (name) {
        "Interfaz" -> "Tema (modo, color de acento, fondo, imagen, forma y letra), tamaño del texto, miniaturas anchas, filas compactas, deslizar filas, botones grandes, vibración, sonidos al tocar, icono de la app y atajos del icono"
        "Subtítulos" -> "Tamaño, color, fondo e IA"
        "Red" -> "Datos móviles, redes de uso medido, IP del teléfono, puerto y protección del servidor"
        "Video" -> "Gestos, velocidad, controles y brillo"
        "Biblioteca" -> "Re-escanear al volver, carpetas ocultas, reparar y eliminado (papelera o permanente)"
        "Canales" -> "Guía de programación y canales ocultos"
        "Guardián, reglas y voz IA" -> "Batería y calor, automatizaciones y modelo de voz"
        "Reproducción" -> "Sin pausa, fundido y música parecida al acabar la lista"
        "Control parental" -> "PIN de bloqueo"
        "Emisión al TV" -> "Salida al abrir, calidad en TV, a qué TV enviar y TV detectada"
        "Historial" -> "Enlaces, búsquedas y puntos guardados"
        "Avanzado" -> "Registro, red y TVs, informe y pruebas"
        "Actualizaciones" -> "Buscar versiones nuevas, instalarlas y avisos"
        "Respaldo" -> "Exportar o importar"
        "Acerca de" -> "Versión, guía de inicio, autor, redes y licencia"
        else -> null
    }

    private fun render() {
        content.removeAllViews()
        val q = norm(query.trim())
        val all = entries()
        val open = openSection
        sectionBack.isEnabled = open != null
        headerTitle.text = if (q.isEmpty() && open != null) open else "Ajustes"

        // [AJUSTES-3] portada: una fila por sección (sin buscar y sin sección abierta)
        if (q.isEmpty() && open == null) {
            val present = all.map { it.section }.distinct()
            val shown = HashSet<String>()
            var first = true
            for ((block, names) in homeBlocks) {   // [ORG-1] 4 bloques con encabezado
                val here = names.filter { it in present }
                if (here.isEmpty()) continue
                groupHeader(block, first)
                first = false
                for (n in here) { homeRow(n, sectionSummary(n)); shown.add(n) }
            }
            val rest = present.filter { it !in shown }   // por si algún día se añade una sección sin bloque
            if (rest.isNotEmpty()) {
                groupHeader("Otros", first)
                for (n in rest) homeRow(n, sectionSummary(n))
            }
            return
        }

        val list = all.filter {
            if (q.isEmpty()) it.section == open
            else norm(it.section + " " + it.title + " " + (it.subtitle ?: "")).contains(q)
        }
        if (list.isEmpty()) {
            val tv = TextView(this)
            tv.text = "Sin resultados"
            tv.textSize = Tipo.FILA
            tv.setTextColor(mutedColor)
            tv.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [INTERFAZ-d2]
            tv.setPadding(dp(20), dp(24), dp(20), dp(8))
            content.addView(tv)
            return
        }
        var last = ""
        var lastGroup = ""   // [AJUSTES-GRUPOS-1]
        for (e in list) {
            if (q.isEmpty() && open == "Interfaz") {
                val g = interfazGroup(e.title)
                if (g != null && g != lastGroup) { groupHeader(g, lastGroup.isEmpty()); lastGroup = g }
            }
            // con la búsqueda se siguen viendo los títulos de sección; dentro de una sección no hacen falta
            if (q.isNotEmpty() && e.section != last) {
                section(e.section, first = last.isEmpty())
                last = e.section
            }
            row(e.title, e.subtitle, e.onClick, rowIcon(e.section, e.title))   // [AJUSTES-FILAS-1]
        }
    }

    /** [AJUSTES-GRUPOS-1] Con qué opción empieza cada grupo de Ajustes › Interfaz (las opciones de cada grupo van seguidas en `entries()`). */
    private fun interfazGroup(title: String): String? = when (title) {
        "Tema" -> "Tema"
        "Tamaño del texto" -> "Texto e iconos"
        "Transparencia de paneles" -> "Fondo"
        "Barra inferior" -> "Comportamiento"
        else -> null
    }

    private fun groupHeader(name: String, first: Boolean) {
        val tv = TextView(this)
        tv.text = name.uppercase()
        tv.textSize = Tipo.METADATO
        tv.setTypeface(null, android.graphics.Typeface.BOLD)
        tv.letterSpacing = 0.08f
        tv.setTextColor(accent())
        tv.setPadding(dp(20), dp(if (first) 8 else 20), dp(20), dp(2))
        content.addView(tv)
    }

    /** [AJUSTES-ICONOS-1] Icono de cada sección de la portada (dibujos que la app ya trae). */
    private fun sectionIcon(name: String): Int = when (name) {
        "Interfaz" -> R.drawable.ic_vp_palette
        "Subtítulos" -> R.drawable.ic_vp_subs
        "Red" -> R.drawable.ic_vp_phone
        "Video" -> R.drawable.ic_nav_video
        "Biblioteca" -> R.drawable.ic_mas_folder
        "Canales" -> R.drawable.ic_nav_channels
        "Guardián, reglas y voz IA" -> R.drawable.ic_vp_build
        "Reproducción" -> R.drawable.ic_vp_play
        "Control parental" -> R.drawable.ic_vp_lock
        "Emisión al TV" -> R.drawable.ic_tv
        "Historial" -> R.drawable.ic_mn_history
        "Avanzado" -> R.drawable.ic_vp_build
        "Actualizaciones" -> R.drawable.ic_mn_download
        "Respaldo" -> R.drawable.ic_mn_upload
        "Acerca de" -> R.drawable.ic_vp_info
        else -> R.drawable.ic_mas_list
    }

    /** [AJUSTES-ICONOS-1] Fila de la portada: tarjeta redondeada con icono en círculo (color de acento), título, resumen y flecha. */
    private fun homeRow(name: String, summary: String?) {
        val acc = accent()
        val card = LinearLayout(this)
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(dp(14), dp(12), dp(12), dp(12))
        card.background = Tarjeta.pulsable(this)   // [TARJETA-2] la misma tarjeta que Más y Taller (antes castvPanelBg)
        card.isClickable = true
        card.isFocusable = true
        card.setOnClickListener {
            // [ACERCA-3] «Acerca de» abre su pantalla directo (sin otra lista «Acerca de» dentro)
            if (name == "Acerca de") startActivity(Intent(this, AboutActivity::class.java)) else showSection(name)
        }

        val circle = GradientDrawable()
        circle.shape = GradientDrawable.OVAL
        circle.setColor((acc and 0x00FFFFFF) or 0x2B000000)
        val icon = android.widget.ImageView(this)
        icon.setImageResource(sectionIcon(name))
        icon.setColorFilter(acc)
        icon.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        icon.setPadding(dp(10), dp(10), dp(10), dp(10))
        icon.background = circle
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        card.addView(icon, LinearLayout.LayoutParams(dp(44), dp(44)))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = name
        t.textSize = Tipo.FILA
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        t.setTextColor(txtColor)
        t.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [SECCIONES-6]
        col.addView(t)
        if (summary != null) {
            val s = TextView(this)
            s.text = summary
            s.textSize = Tipo.SECUNDARIO
            s.setTextColor(mutedColor)
            s.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [INTERFAZ-d2]
            s.setPadding(0, dp(2), 0, 0)
            col.addView(s)
        }
        val colLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        colLp.marginStart = dp(14)
        colLp.marginEnd = dp(8)
        card.addView(col, colLp)

        val arrow = TextView(this)
        arrow.text = "›"
        arrow.textSize = Tipo.GRANDE
        arrow.setTextColor(acc)
        card.addView(arrow)

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(dp(12), dp(4), dp(12), dp(4))
        content.addView(card, lp)
    }

    private fun section(name: String, first: Boolean = false) {
        if (!first) {
            val line = View(this)
            line.setBackgroundColor(lineColor)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            lp.topMargin = dp(8)
            content.addView(line, lp)
        }
        val tv = TextView(this)
        tv.text = name
        tv.textSize = Tipo.SECUNDARIO
        tv.setTypeface(null, android.graphics.Typeface.BOLD)
        tv.setTextColor(accent())
        tv.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [SECCIONES-6]
        tv.setPadding(dp(20), dp(16), dp(20), dp(4))
        content.addView(tv)
    }

    /** [AJUSTES-FILAS-1] Icono de cada opción dentro de una sección: por palabras del título; si no hay, el de su sección. */
    private fun rowIcon(section: String, title: String): Int {
        val t = norm(title)
        val map = listOf(
            // [ICONOS-2] cada opción de Interfaz con su propio dibujo (antes todas llevaban la paleta)
            "al abrir la app" to R.drawable.ic_nav_home, "atajos del icono" to R.drawable.ic_nav_home, "icono de la app" to R.drawable.ic_vp_palette, "deslizar filas" to R.drawable.ic_mn_queue_add, "guia de inicio" to R.drawable.ic_vp_info,
            "tema automatico" to R.drawable.ic_event, "avisos locales" to R.drawable.ic_event, "tamano del texto" to R.drawable.ic_vp_subs,
            "tamano de los iconos" to R.drawable.ic_vp_aspect, "barra inferior" to R.drawable.ic_vp_phone,
            "miniaturas" to R.drawable.ic_nav_video, "transparencia" to R.drawable.ic_mn_visibility,
            "mis fondos" to R.drawable.ic_mas_folder, "filas compactas" to R.drawable.ic_mas_list,
            "botones grandes" to R.drawable.ic_vp_play, "vibracion" to R.drawable.ic_mas_speed, "sonidos al tocar" to R.drawable.ic_mas_speed,
            "tema" to R.drawable.ic_vp_palette, "color" to R.drawable.ic_vp_palette, "fondo oscuro" to R.drawable.ic_vp_palette,
            "modelo de voz" to R.drawable.ic_vp_subs, "subtitulos con ia" to R.drawable.ic_vp_subs,
            "eliminar" to R.drawable.ic_delete, "eliminado" to R.drawable.ic_delete, "limpiar" to R.drawable.ic_delete,
            "restablecer" to R.drawable.ic_vp_build, "pruebas" to R.drawable.ic_vp_build,
            "datos moviles" to R.drawable.ic_vp_phone, "uso medido" to R.drawable.ic_vp_phone, "ip del telefono" to R.drawable.ic_vp_phone,
            "puerto" to R.drawable.ic_mas_link, "historial de enlaces" to R.drawable.ic_mas_link,
            "guia" to R.drawable.ic_event, "velocidad" to R.drawable.ic_mas_speed,
            "ventana flotante" to R.drawable.ic_vp_aspect, "carpetas" to R.drawable.ic_mas_folder,
            "busquedas" to R.drawable.ic_search, "canales ocultos" to R.drawable.ic_mn_visibility,
            "continuar" to R.drawable.ic_vp_play, "sin pausa" to R.drawable.ic_vp_play, "fundido" to R.drawable.ic_vp_play,
            "ecualizador" to R.drawable.ic_mas_eq, "pin" to R.drawable.ic_vp_lock,
            "tv" to R.drawable.ic_tv, "salida" to R.drawable.ic_tv,
            "actualizacion" to R.drawable.ic_mn_download, "versiones nuevas" to R.drawable.ic_mn_download,
            "registro" to R.drawable.ic_vp_info, "version" to R.drawable.ic_vp_info, "acerca" to R.drawable.ic_vp_info,
            "exportar" to R.drawable.ic_mn_upload, "enviar respaldo" to R.drawable.ic_mn_upload)
        for ((k, res) in map) if (t.contains(k)) return res
        return sectionIcon(section)
    }

    private fun row(title: String, subtitle: String?, onClick: (() -> Unit)?, iconRes: Int = 0) {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL   // [AJUSTES-FILAS-1] icono a la izquierda, textos a la derecha
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), dp(12))
        if (onClick != null) {
            val sel = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
            box.setBackgroundResource(sel.resourceId)
            box.setOnClickListener { onClick() }
        }
        if (iconRes != 0) {
            val acc = accent()
            val circle = GradientDrawable()
            circle.shape = GradientDrawable.OVAL
            circle.setColor((acc and 0x00FFFFFF) or 0x2B000000)
            val icon = android.widget.ImageView(this)
            icon.setImageResource(iconRes)
            icon.setColorFilter(acc)
            icon.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            icon.setPadding(dp(8), dp(8), dp(8), dp(8))
            icon.background = circle
            icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val ilp = LinearLayout.LayoutParams(dp(36), dp(36))
            ilp.marginEnd = dp(14)
            box.addView(icon, ilp)
        }
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t = TextView(this)
        t.text = title
        t.textSize = Tipo.FILA
        t.setTextColor(txtColor)
        t.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [SECCIONES-6]
        col.addView(t)
        if (subtitle != null) {
            val s = TextView(this)
            s.text = subtitle
            s.textSize = Tipo.SECUNDARIO
            s.setTextColor(mutedColor)
            s.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [INTERFAZ-d2]
            s.setPadding(0, dp(2), 0, 0)
            col.addView(s)
        }
        box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(box)
    }

    private fun versionText(): String = try {
        "CASTV " + (packageManager.getPackageInfo(packageName, 0).versionName ?: "")
    } catch (e: Exception) {
        "CASTV"
    }

    // -------------------------------------------------------------- Acciones

    private fun pickTheme() {
        val labels = arrayOf("Sistema", "Claro", "Oscuro")
        AlertDialog.Builder(this)
            .setTitle("Modo")
            .setSingleChoiceItems(labels, savedTheme()) { d, which ->
                prefs().edit().putInt("theme", which).apply()
                d.dismiss()
                render()
                applyThemeMode(which)   // recrea las pantallas con el tema elegido
            }
            .show()
    }

    // [TEMAS-8d] Tema automático por hora: un tema de día, otro de noche y las dos horas
    // [TEMA-HORA-2] pantalla con interruptor arriba y cuatro filas: tema de día, tema de noche y la hora en que empieza cada uno
    private fun autoThemeMenu() {
        var dlg: AlertDialog? = null
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(24), dp(8), dp(24), dp(8))

        val sw = androidx.appcompat.widget.SwitchCompat(this)
        sw.text = "Cambiar el tema según la hora"
        sw.textSize = Tipo.FILA
        sw.setTextColor(txtColor)
        sw.isChecked = Themes.autoOn(this)
        sw.setPadding(0, dp(12), 0, dp(12))
        sw.setOnClickListener {
            val on = sw.isChecked
            if (on && (Themes.autoDay(this).isEmpty() || Themes.autoNight(this).isEmpty())) {
                sw.isChecked = false
                toast("Elige primero un tema de día y uno de noche")
            } else {
                Themes.setAutoOn(this, on)
                dlg?.dismiss()
                autoThemeApplied()
            }
        }
        box.addView(sw)

        fun row(title: String, value: String, go: () -> Unit) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.VERTICAL
            r.setPadding(0, dp(10), 0, dp(10))
            r.isClickable = true
            r.setOnClickListener { dlg?.dismiss(); go() }
            val t1 = TextView(this)
            t1.text = title
            t1.textSize = Tipo.SECUNDARIO
            t1.setTextColor(mutedColor)
            t1.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [INTERFAZ-d2]
            val t2 = TextView(this)
            t2.text = value
            t2.textSize = Tipo.FILA
            t2.setTextColor(txtColor)
            r.addView(t1)
            r.addView(t2)
            box.addView(r)
        }
        row("Tema de día", Themes.autoDay(this).ifEmpty { "sin elegir" }) {
            autoThemePick("Tema de día", Themes.autoDay(this)) { Themes.setAutoDay(this, it) }
        }
        row("Tema de noche", Themes.autoNight(this).ifEmpty { "sin elegir" }) {
            autoThemePick("Tema de noche", Themes.autoNight(this)) { Themes.setAutoNight(this, it) }
        }
        row("El día empieza a las", Themes.clock(Themes.autoFrom(this))) {
            autoThemeTime(Themes.autoFrom(this)) { Themes.setAutoFrom(this, it) }
        }
        row("La noche empieza a las", Themes.clock(Themes.autoTo(this))) {
            autoThemeTime(Themes.autoTo(this)) { Themes.setAutoTo(this, it) }
        }
        val note = TextView(this)
        note.text = "El cambio se hace al abrir la app o volver a ella."
        note.textSize = Tipo.METADATO
        note.setTextColor(mutedColor)
        note.setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())   // [INTERFAZ-d2]
        note.setPadding(0, dp(12), 0, 0)
        box.addView(note)

        val sv = ScrollView(this)
        sv.addView(box)
        dlg = AlertDialog.Builder(this)
            .setTitle("Tema automático por hora")
            .setView(sv)
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun toggleDailyAccent() {   // [TEMAS-8f]
        Themes.setDailyOn(this, !Themes.dailyOn(this))
        if (Themes.dailyAccentTick(this)) recreate() else render()   // MainActivity se redibuja al volver (onResume)
    }

    private fun autoThemePick(title: String, current: String, save: (String) -> Unit) {
        val names = Themes.autoChoices(this).toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(names, names.indexOf(current)) { d, which ->
                save(names[which])
                d.dismiss()
                autoThemeApplied()
            }
            .show()
    }

    private fun autoThemeTime(current: Int, save: (Int) -> Unit) {
        android.app.TimePickerDialog(this, { _, h, m ->
            save(h * 60 + m)
            autoThemeApplied()
        }, current / 60, current % 60, true).show()
    }

    /** Aplica ahora lo que toque por la hora (si cambia el tema, se redibuja) y vuelve al menú. */
    private fun autoThemeApplied() {
        if (Themes.autoTick(this)) {
            applyThemeMode(savedTheme())
            recreate()   // MainActivity se redibuja al volver (onResume)
        } else {
            render()
            autoThemeMenu()
        }
    }

    private fun pickPack() {   // [TEMAS-3b]
        val before = savedTheme()
        Themes.pickPack(this, { render() }) {
            applyThemeMode(savedTheme())   // si cambia el modo, Android recrea las pantallas
            if (savedTheme() == before) recreate()   // si no, esta pantalla se redibuja; MainActivity lo hace al volver
        }
    }

    private fun pickAccent() {
        Themes.pick(this) {
            recreate()   // [TEMAS-1] esta pantalla se redibuja con el color; MainActivity lo hace al volver
        }
    }

    private fun pickBg() {   // [TEMAS-2]
        Themes.pickBg(this) {
            recreate()   // esta pantalla se redibuja con el fondo; MainActivity lo hace al volver
        }
    }

    // [TEMAS-7] editor de temas
    private val themeEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == android.app.Activity.RESULT_OK) recreate()
    }

    private fun openThemeEditor() {
        themeEditor.launch(Intent(this, ThemeEditorActivity::class.java))
    }

    // [FONDO-IMG-1] imagen de fondo propia
    private val pickBgImg = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            toast("Preparando la imagen…")
            val app = applicationContext
            Thread {
                val ok = BgImage.save(app, uri)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        if (ok) recreate() else toast("No pude usar esa imagen")
                    }
                }
            }.start()
        }
    }

    private fun pickBgImage() {   // [FONDO-IMG-1]
        val has = BgImage.has(this)
        val items = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        items.add("Elegir imagen…"); acts.add { pickBgImg.launch(arrayOf("image/*")) }
        if (has) {
            items.add("Oscurecer: ${BgImage.dim(this)} %"); acts.add { pickBgDim() }
            items.add("Desenfoque: ${BgImage.blurNames[BgImage.blur(this)]}"); acts.add { pickBgBlur() }   // [TEMAS-8b]
            items.add("Quitar la imagen"); acts.add { BgImage.clear(this); recreate() }
        }
        AlertDialog.Builder(this)
            .setTitle("Imagen de fondo")
            .setItems(items.toTypedArray()) { _, which -> acts[which]() }
            .show()
    }


    // [TEMAS-10] Respaldo de Mi imagen y Mis fondos en un .zip aparte
    private val fondosExport = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            toast("Guardando los fondos…")
            val app = applicationContext
            Thread {
                val n = try { contentResolver.openOutputStream(uri)?.use { FondosBackup.write(app, it) } ?: -1 } catch (e: Exception) { -1 }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) toast(if (n >= 0) "Guardadas $n imágenes" else "No pude guardar el archivo")
                }
            }.start()
        }
    }

    private val fondosImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            toast("Leyendo los fondos…")
            val app = applicationContext
            Thread {
                val res = try {
                    contentResolver.openInputStream(uri)?.use { FondosBackup.restore(app, it) }
                        ?: FondosBackup.Result(false, 0, "No pude abrir el archivo.")
                } catch (e: Exception) { FondosBackup.Result(false, 0, "No pude leer el archivo.") }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) { toast(res.msg); render() }
                }
            }.start()
        }
    }

    private fun showFondosBackup() {
        val n = FondosBackup.count(this)
        // [DIALOGOS-12] Exportar e Importar dentro del recuadro y solo «Cerrar» abajo (antes, tres botones apilados)
        val b = AlertDialog.Builder(this)
        val d = resources.displayMetrics.density
        val box = android.widget.LinearLayout(b.context)
        box.orientation = android.widget.LinearLayout.VERTICAL
        box.setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), 0)
        fun action(label: String): android.widget.Button {
            val bt = android.widget.Button(b.context)
            bt.text = label
            DevUi.pill(bt)
            box.addView(bt, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() })
            return bt
        }
        val export = action("Exportar…")
        val bImport = action("Importar…")
        val dlg = b
            .setTitle("Respaldo de mis fondos")
            .setMessage("Guarda «Mi imagen» y «Mis fondos» ($n imágenes) en un archivo .zip aparte, porque pesan demasiado para ir dentro del respaldo normal.\n\n" +
                "Al importar se AÑADEN a lo que ya tienes: no se quita ni se cambia nada y las repetidas se saltan.")
            .setView(box)
            .setNegativeButton("Cerrar", null)
            .create()
        export.setOnClickListener {
            dlg.dismiss()
            if (n == 0) toast("Aún no hay imágenes que guardar")
            else fondosExport.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
                putExtra(Intent.EXTRA_TITLE, "castv-fondos.zip")
            })
        }
        bImport.setOnClickListener { dlg.dismiss(); fondosImport.launch(arrayOf("*/*")) }
        dlg.show()
    }

    /** [RESPALDOPC-33] Estado del respaldo automático a un equipo de Mis equipos: subir ahora o dejar de enviar. */
    private fun showRespaldoPc() {
        val d = RespaldoPc.destino(this)
        val b = AlertDialog.Builder(this).setTitle("Respaldo automático a la PC")
        if (d == null) {
            b.setMessage("Una vez al día, con Wi-Fi sin límite de datos, CASTV sube solo una copia de tus favoritos, listas y ajustes a un equipo de Mis equipos.\n\n" +
                "Para activarlo: Más › Mis equipos › entra a una carpeta › «💾 Guardar mi respaldo aquí».")
                .setNegativeButton("Cerrar", null)
        } else {
            b.setMessage(RespaldoPc.resumen(this) + "\n\nSe sube una copia por día (castv_AAAA-MM-DD.json). Nunca reemplaza una que ya esté y no lleva claves. " +
                "Las copias viejas del equipo no se borran.")
                .setPositiveButton("Subir ahora") { _, _ ->
                    toast("Subiendo el respaldo…")
                    val app = applicationContext
                    Thread {
                        val r = try { RespaldoPc.correr(app, true) } catch (e: Exception) {
                            DebugLog.err("RESPALDO-PC ahora", e)
                            RespaldoPc.Resultado(false, "No se pudo subir el respaldo")
                        }
                        runOnUiThread { if (!isFinishing && !isDestroyed) toast(r.texto) }
                    }.start()
                }
                .setNeutralButton("Dejar de enviar") { _, _ ->
                    RespaldoPc.quitar(this)
                    toast("El respaldo ya no se envía a la PC")
                }
                .setNegativeButton("Cerrar", null)
        }
        b.show()
    }

    // [FONDOS-1] Mis fondos: galería de varias imágenes
    private var galDialog: AlertDialog? = null

    private val pickGalImgs = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            toast("Preparando las imágenes…")
            val app = applicationContext
            Thread {
                var ok = 0
                for (u in uris) { if (BgImage.addToGallery(app, u)) ok++ }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        toast(if (ok == uris.size) "Añadidas: $ok" else "Añadidas: $ok de ${uris.size} (máximo ${BgImage.GAL_MAX} o no se pudo leer alguna)")
                        render()
                        showGallery()
                    }
                }
            }.start()
        }
    }

    private fun showGallery() {
        galDialog?.dismiss()
        val files = BgImage.gallery(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(12), dp(8), dp(12), dp(4))
        val hint = TextView(this)
        hint.text = if (files.isEmpty()) "Aún no hay imágenes. Toca «Añadir» y elige varias." else "Toca una para usarla de fondo. Mantén pulsada para quitarla."
        hint.setPadding(0, 0, 0, dp(8))
        root.addView(hint)
        val cols = 3
        val side = (resources.displayMetrics.widthPixels - dp(24 + 48)) / cols
        var row: LinearLayout? = null
        files.forEachIndexed { i, f ->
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
                galDialog?.dismiss()
                if (BgImage.useGallery(this, f)) recreate() else toast("No pude usar esa imagen")   // MainActivity se redibuja al volver (styleKey)
            }
            iv.setOnLongClickListener {
                AlertDialog.Builder(this)
                    .setTitle("Quitar esta imagen")
                    .setMessage("Se quita de Mis fondos (el fondo que ya está puesto no cambia).")
                    .setPositiveButton("Quitar") { _, _ -> BgImage.removeFromGallery(this, f); render(); showGallery() }
                    .setNegativeButton("Cancelar", null)
                    .show()
                true
            }
            row?.addView(iv)
        }
        val sv = ScrollView(this)
        sv.addView(root)
        galDialog = AlertDialog.Builder(this)
            .setTitle("Mis fondos")
            .setView(sv)
            .setPositiveButton("Añadir…") { _, _ -> pickGalImgs.launch(arrayOf("image/*")) }
            .setNeutralButton(if (BgImage.galleryDaily(this)) "Cambio diario: Sí" else "Cambio diario: No") { _, _ ->
                BgImage.setGalleryDaily(this, !BgImage.galleryDaily(this))
                if (BgImage.galleryDailyTick(this)) recreate() else { render(); showGallery() }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun pickBgBlur() {   // [TEMAS-8b]
        AlertDialog.Builder(this)
            .setTitle("Desenfoque de la imagen")
            .setSingleChoiceItems(BgImage.blurNames, BgImage.blur(this)) { d, which ->
                BgImage.setBlur(this, which)
                d.dismiss()
                recreate()   // MainActivity se redibuja al volver (styleKey)
            }
            .show()
    }

    private fun pickBgDim() {   // [FONDO-IMG-1]
        val vals = intArrayOf(30, 50, 70)
        val names = arrayOf("Poco · 30 %", "Medio · 50 %", "Mucho · 70 %")
        val cur = vals.indexOf(BgImage.dim(this))
        AlertDialog.Builder(this)
            .setTitle("Oscurecer la imagen")
            .setSingleChoiceItems(names, cur) { d, which ->
                BgImage.setDim(this, vals[which])
                d.dismiss()
                recreate()
            }
            .show()
    }

    private fun pickPanel() {   // [FONDO-PANEL-1]
        AlertDialog.Builder(this)
            .setTitle("Transparencia de paneles")
            .setSingleChoiceItems(Themes.panelNames, BgImage.panel(this)) { d, which ->
                BgImage.setPanel(this, which)
                d.dismiss()
                recreate()   // MainActivity se redibuja al volver (styleKey)
            }
            .show()
    }

    private fun pickShape() {   // [TEMAS-3a]
        Themes.pickShape(this) { recreate() }
    }

    private fun pickFont() {   // [TEMAS-3a]
        Themes.pickFont(this) { recreate() }
    }

    private fun toggleTrash() {
        val now = !useTrash()
        prefs().edit().putBoolean("trash", now).apply()
        toast(if (now) "🗑 Lo eliminado irá a la papelera de Android"
              else "⚠️ Lo eliminado se perderá para siempre")
        render()
    }

    // ------------------------------------------- [AJUSTES-2a] Estilo de subtítulos
    // Mismas preferencias que usa VideoPlayerActivity (castv_subs); se aplican al abrir un video.

    private fun subPrefs() = getSharedPreferences("castv_subs", MODE_PRIVATE)
    private fun stSize() = subPrefs().getInt("style_size", 1).coerceIn(0, subSizeNames.size - 1)
    private fun stColor() = subPrefs().getInt("style_color", 0).coerceIn(0, subColorNames.size - 1)
    private fun stBg() = subPrefs().getInt("style_bg", 0).coerceIn(0, subBgNames.size - 1)
    private fun stBold() = subPrefs().getBoolean("style_bold", false)

    private fun pickSub(title: String, names: Array<String>, current: Int, key: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(names, current) { d, which ->
                subPrefs().edit().putInt(key, which).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    private fun toggleSubBold() {
        subPrefs().edit().putBoolean("style_bold", !stBold()).apply()
        render()
    }

    // ------------------------------------------------- [IA-4] Idioma y modelo de la transcripción con IA

    private fun iaModelStatus(): String {
        val sp = WhisperModel.selected(this)
        return if (WhisperModel.isReady(this, sp)) "${sp.fullLabel}: listo"
        else "${sp.fullLabel}: falta bajarlo, ${sp.sizeText}"
    }

    private fun pickIaLang() {
        val names = WhisperModel.LANGS.map { it.second }.toTypedArray()
        val cur = WhisperModel.LANGS.indexOfFirst { it.first == WhisperModel.lang(this) }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Idioma de los subtítulos con IA")
            .setSingleChoiceItems(names, cur) { d, which ->
                WhisperModel.setLang(this, WhisperModel.LANGS[which].first)
                d.dismiss()
                render()
            }
            .show()
    }

    private fun pickIaModel() {
        val specs = WhisperModel.MODELS
        val names = specs.map {
            it.fullLabel + if (WhisperModel.isReady(this, it)) "" else " · falta bajarlo, ${it.sizeText}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Modelo de voz (IA)")
            .setSingleChoiceItems(names, WhisperModel.selected(this).id) { d, which ->
                d.dismiss()
                val sp = specs[which]
                if (sp.id != WhisperModel.selected(this).id) {
                    if (WhisperModel.isReady(this, sp)) {
                        WhisperModel.setModel(this, sp.id)
                        render()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Falta el modelo ${sp.label}")
                            .setMessage("Hay que bajar el modelo de voz (${sp.shortName}, ${sp.sizeText}, una sola vez). Conviene estar con Wi-Fi. ¿Descargarlo ahora?")
                            .setPositiveButton("Descargar") { _, _ -> downloadWhisperModel(sp, false) }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
            }
            .show()
    }

    // ------------------------------------------------- [IA-5] Borrar modelos de voz

    private fun mbText(bytes: Long): String = "${bytes / 1_000_000L} MB"

    private fun iaUsedStatus(): String {
        val used = WhisperModel.usedBytes(this)
        return if (used <= 0L) "No hay modelos bajados" else "Ocupan ${mbText(used)}"
    }

    private fun pickIaDelete() {
        if (SubtitleGen.running) {
            toast("Se están generando subtítulos; espera a que terminen")
            return
        }
        val present = WhisperModel.present(this)
        if (present.isEmpty()) {
            val freed = WhisperModel.clearPartials(this)
            if (freed > 0L) {
                toast("Se limpiaron ${mbText(freed)} de descargas incompletas")
                render()
            } else {
                toast("No hay modelos bajados")
            }
            return
        }
        val names = present.map {
            it.fullLabel + " · " + mbText(WhisperModel.file(this, it).length())
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Eliminar modelo de voz (IA)")
            .setItems(names) { d, which ->
                d.dismiss()
                confirmIaDelete(present[which])
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmIaDelete(sp: WhisperModel.Spec) {
        val size = WhisperModel.file(this, sp).length()
        AlertDialog.Builder(this)
            .setTitle("¿Eliminar el modelo ${sp.label}?")
            .setMessage("Se liberan ${mbText(size)}. Si lo necesitas otra vez, habrá que bajarlo de nuevo (${sp.sizeText}).")
            .setPositiveButton("Eliminar") { _, _ ->
                if (SubtitleGen.running) {
                    toast("Se están generando subtítulos; espera a que terminen")
                } else {
                    val ok = WhisperModel.delete(this, sp)
                    WhisperModel.clearPartials(this)
                    try { DebugLog.add("IA-5: modelo ${sp.shortName} borrado (${mbText(size)}): " + (if (ok) "ok" else "no se pudo")) } catch (e: Exception) { }
                    toast(if (ok) "Modelo ${sp.fullLabel} borrado" else "No se pudo borrar el modelo")
                    render()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun resetSubStyle() {
        subPrefs().edit().remove("style_size").remove("style_bold")
            .remove("style_color").remove("style_bg").apply()
        toast("↩ Estilo de subtítulos restablecido")
        render()
    }

    // ------------------------------------------------- [AJUSTES-2b] Historial

    private fun confirmClearLinks(n: Int) {
        AlertDialog.Builder(this)
            .setTitle("Eliminar historial de enlaces")
            .setMessage("Se borrarán $n enlaces recientes. Los favoritos se conservan.")
            .setPositiveButton("Eliminar") { _, _ ->
                Store.clearRecentLinks()
                toast("🕘 Historial de enlaces borrado")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmClearResume(n: Int) {
        AlertDialog.Builder(this)
            .setTitle("Eliminar puntos de reanudación")
            .setMessage("Se olvidará dónde lo dejaste en $n videos y canciones; volverán a empezar desde el principio.")
            .setPositiveButton("Eliminar") { _, _ ->
                Store.clearAllResume()
                toast("⏱ Puntos de reanudación borrados")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmUnhideAll(n: Int) {
        AlertDialog.Builder(this)
            .setTitle("Mostrar canales ocultos")
            .setMessage("Volverán a verse los $n canales que ocultaste.")
            .setPositiveButton("Mostrar") { _, _ ->
                Store.unhideChannels(Store.hiddenUrls())
                toast("👁 Canales ocultos devueltos a la vista")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------- [UPDATE-1] Actualizar desde la app

    private fun updateInstalledText(): String = try {
        "Instalada: " + (packageManager.getPackageInfo(packageName, 0).versionName ?: "?")
    } catch (e: Exception) {
        "Instalada: ?"
    }

    private fun onMobileData(): Boolean = try {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null &&
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)
    } catch (e: Exception) {
        false
    }

    private fun simpleDialog(title: String, text: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(text)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun checkUpdate() {
        val act = this@SettingsActivity
        val msg = TextView(this)
        msg.text = "Consultando GitHub…"
        msg.setTextColor(txtColor)
        msg.setPadding(dp(24), dp(16), dp(24), dp(8))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Buscar actualización")
            .setView(msg)
            .setCancelable(false)
            .create()
        dlg.show()
        Thread {
            try { Updater.tidy(act) } catch (e: Exception) { }
            val r = Updater.check(act)
            try { DebugLog.add("UPDATE-1: consulta: ${r.message}") } catch (e: Exception) { }
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                try { if (dlg.isShowing) dlg.dismiss() } catch (e: Exception) { }
                showUpdateResult(r)
            }
        }.start()
    }

    // ------------------------------------------------- [VOLVER-1b] Volver a la versión anterior

    private fun volverAtras() {
        val act = this@SettingsActivity
        toast("Consultando GitHub…")
        Thread {
            val info = Updater.rollback(act)
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                val ready = info?.ready
                if (info == null) {
                    simpleDialog("⚠️ No se pudo consultar", "Revisa la conexión y prueba más tarde.")
                } else if (ready != null) {
                    AlertDialog.Builder(act)
                        .setTitle("Vuelta lista")
                        .setMessage(info.readyName + "\n\nHaz antes un respaldo: la versión vieja puede no entender ajustes nuevos.")
                        .setPositiveButton("Descargar e instalar") { _, _ -> downloadUpdate(ready) }
                        .setNeutralButton("Elegir otra") { _, _ -> elegirVuelta(info.previous) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                } else {
                    elegirVuelta(info.previous)
                }
            }
        }.start()
    }

    private fun elegirVuelta(tags: List<String>) {
        if (tags.isEmpty()) { simpleDialog("Sin versiones anteriores", "No encontré builds anteriores al instalado."); return }
        AlertDialog.Builder(this)
            .setTitle("¿A cuál volver?")
            .setItems(tags.toTypedArray()) { _, which -> pasosVuelta(tags[which]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun pasosVuelta(tag: String) {
        AlertDialog.Builder(this)
            .setTitle("Volver a " + tag)
            .setMessage("1. Haz un respaldo.\n2. Abre GitHub (con tu sesión) y toca «Run workflow».\n3. En «volver_a» pega " + tag + " (se copia solo).\n4. Cuando salga en verde, vuelve a esta opción para instalar.")
            .setPositiveButton("Copiar y abrir GitHub") { _, _ ->
                try {
                    val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("volver_a", tag))
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.WORKFLOW_URL)))
                } catch (e: Exception) {
                    toast("No se pudo abrir GitHub")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showUpdateResult(r: Updater.CheckResult) {
        val rel = r.release
        if (!r.ok || rel == null) {
            simpleDialog("⚠️ No se pudo buscar", r.message)
            return
        }
        if (!r.newer) {
            simpleDialog("✅ Estás al día", updateInstalledText() + "\nÚltima en GitHub: " + rel.tag)
            return
        }
        val mb = String.format(java.util.Locale.US, "%.1f", rel.size / 1_000_000.0)
        val notes = if (rel.notes.length > 1200) rel.notes.substring(0, 1200) + "…" else rel.notes
        val sb = StringBuilder()
        if (rel.test) sb.append("⚠️ Build de prueba ").append(if (rel.code > 0L) rel.code.toString() else rel.tag).append(", sin probar: puede traer fallos. Tus datos y ajustes se conservan.\n\n")   // [ACTUALIZACIONES-1]
        sb.append(updateInstalledText()).append("\nNueva: ").append(rel.tag)
        sb.append("\nTamaño: ").append(mb).append(" MB")
        if (warnMobile() && onMobileData()) {
            sb.append("\n\n⚠️ Estás con datos móviles: la descarga gastará ").append(mb).append(" MB.")
        }
        if (notes.isNotBlank()) sb.append("\n\n").append(notes.trim())
        val sv = ScrollView(this)
        val tv = TextView(this)
        tv.text = sb.toString()
        tv.textSize = Tipo.SECUNDARIO
        tv.setTextColor(txtColor)
        tv.setPadding(dp(24), dp(12), dp(24), dp(8))
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle(if (rel.test) "Build de prueba disponible" else "Nueva versión disponible")   // [ACTUALIZACIONES-1]
            .setView(sv)
            .setPositiveButton("Descargar e instalar") { _, _ -> downloadUpdate(rel) }
            .setNegativeButton("Ahora no", null)
            .show()
    }

    /** [ACTUALIZACIONES-1] Estable (solo etiquetas v*) o Último parche (también los builds de prueba de main). */
    private fun chooseUpdateChannel() {
        val names = arrayOf("Estable (solo versiones con etiqueta)", "Último parche (cada build de main, sin probar)")
        AlertDialog.Builder(this)
            .setTitle("Canal de actualizaciones")
            .setSingleChoiceItems(names, Updater.channel(this)) { d, which ->
                Updater.setChannel(this, which)
                d.dismiss()
                toast(if (which == Updater.CHANNEL_LATEST) "Se ofrecerán también los builds de prueba" else "Solo versiones estables")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun downloadUpdate(rel: Updater.Release) {
        val act = this@SettingsActivity
        val cancel = AtomicBoolean(false)
        val msg = TextView(this)
        msg.text = "Conectando…"
        msg.setTextColor(txtColor)
        msg.setPadding(dp(24), dp(16), dp(24), dp(8))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Descargando " + rel.tag)
            .setView(msg)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancel.set(true) }
            .create()
        dlg.show()
        dlg.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread {
            val d = Updater.download(act, rel, { pct, mb ->
                runOnUiThread {
                    msg.text = if (pct >= 0) "Avance: $pct % ($mb MB)" else "Descargado: $mb MB"
                }
            }, { cancel.get() }, { st -> runOnUiThread { msg.text = st } })   // [ACTUALIZADOR-1] avisos de reanudar y reintentar
            val bad = if (d.ok && d.file != null) Updater.verify(act, d.file) else null
            try {
                DebugLog.add("UPDATE-1: descarga ${rel.tag}: ${d.message}" +
                    (if (d.ok) (if (d.shaChecked) " (SHA-256 correcto)" else " (sin SHA-256 publicado)") else "") +
                    (if (bad != null) " · rechazado: $bad" else ""))
            } catch (e: Exception) { }
            if (bad != null) {
                try { d.file?.delete() } catch (e: Exception) { }
            }
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                try { if (dlg.isShowing) dlg.dismiss() } catch (e: Exception) { }
                if (d.cancelled) {
                    toast(d.message)   // [ACTUALIZADOR-1] «Descarga cancelada. Lo ya bajado se conserva.»
                } else if (!d.ok || d.file == null) {
                    simpleDialog("⚠️ No se pudo descargar", d.message)
                } else if (bad != null) {
                    simpleDialog("⚠️ No se instalará", bad)
                } else {
                    installUpdate(d.file)
                }
            }
        }.start()
    }

    private fun installUpdate(f: File) {
        try {
            if (!Updater.install(this, f)) {
                simpleDialog("Falta un permiso",
                    "Activa «Permitir desde esta fuente» para CASTV, vuelve atrás y toca otra vez " +
                    "Buscar actualización. La descarga se conserva, no hay que bajarla de nuevo.")
            }
        } catch (e: Exception) {
            try { DebugLog.add("UPDATE-1: no se pudo abrir el instalador: ${e.message}") } catch (e2: Exception) { }
            simpleDialog("⚠️ No se pudo abrir el instalador", e.message ?: "Error desconocido")
        }
    }

    // ------------------------------------------------- [UPDATE-2] Aviso al abrir la app

    // [RED-1] Proteger el servidor: la decision la toma NetGuard
    private fun netGuardOn(): Boolean = NetGuard.isOn(this)

    private fun toggleNetGuard() {
        val now = !netGuardOn()
        NetGuard.setOn(this, now)
        toast(if (now) "🛡️ Servidor protegido: solo este teléfono y la TV elegida" else "🛡️ Servidor abierto, como antes")
        render()
    }

    private fun updateNotify(): Boolean = prefs().getBoolean("upd_notify", true)

    private fun toggleUpdateNotify() {
        val now = !updateNotify()
        prefs().edit().putBoolean("upd_notify", now).apply()
        toast(if (now) "🆕 Se avisará si hay una versión nueva" else "🆕 Sin aviso de versiones nuevas")
        render()
    }

    // ------------------------------------------------- [AJUSTES-2c] Avanzado: registro

    private fun showLog() {
        val full = try { DebugLog.dump() } catch (e: Exception) { "" }
        val tv = TextView(this)
        tv.text = if (full.isBlank()) "(El registro está vacío)" else full
        tv.textSize = Tipo.METADATO
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.setTextColor(txtColor)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        val sv = ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("Registro")
            .setView(sv)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Copiar") { _, _ -> copyLog(full) }
            .show()
    }

    private fun copyLog(text: String) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Registro CASTV", text))
            toast("📋 Registro copiado")
        } catch (e: Exception) {
            toast("No se pudo copiar el registro (es muy grande)")
        }
    }

    // ------------------------------------------------- [DEV-HUB-1] Desarrollo

    /** Teléfono, IP y puerto del servidor, protección RED-1, TV elegida y su perfil. */
    private fun showDevNet() {
        val txt = try { DevReport.resumen(this) } catch (e: Exception) { "No se pudo leer el estado de la red" }
        val tv = TextView(this)
        tv.text = txt
        tv.textSize = Tipo.SECUNDARIO
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.setTextColor(txtColor)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        val sv = ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("Red y servidor")
            .setView(sv)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Copiar") { _, _ -> copyLog(txt) }
            .show()
    }

    /** [AYUDA-1] Un tema de la ayuda: título, pasos cortos y (opcional) un botón que lleva a donde se arregla. */
    private class AyudaTema(val titulo: String, val pasos: List<String>, val boton: String?, val accion: (() -> Unit)?)

    /** [AYUDA-1] Ayuda dentro de la app: lista de temas; cada uno son pasos cortos y un botón de acción. Solo texto fijo, sin red. */
    private fun showAyuda() {
        val temas = listOf(
            AyudaTema("La TV no aparece o no contesta", listOf(
                "Mira que la TV esté encendida y en el mismo Wi-Fi que el teléfono.",
                "En la pantalla principal abre Más › Elegir TV y busca otra vez.",
                "Si sigue igual, abre el Diagnóstico y compártelo: dice qué ve CASTV en tu red."),
                "Abrir Diagnóstico") { showDiagnostico() },
            AyudaTema("Un video o un canal no se ve en la TV", listOf(
                "Si sale el recuadro «No pude confirmar el envío», toca Reintentar con la TV ya encendida.",
                "Si CASTV ofrece «Convertir…», acepta: la TV recibe una copia que sí reproduce (tarda y gasta batería).",
                "Un canal en vivo no se puede convertir: prueba otro canal u otra fuente.",
                "Si ya se ve en la TV, toca Cerrar: el aviso no es un error."),
                null, null),
            AyudaTema("Guardar y recuperar mis cosas", listOf(
                "Ajustes › Respaldo › «Exportar o importar respaldo».",
                "Al exportar debe decir «guardado y verificado». Si dice dañado, exporta otra vez.",
                "Importar REEMPLAZA lo que hay ahora: elige el archivo y confirma.",
                "CASTV también guarda una copia automática al día; si una sale dañada, la marca."),
                "Exportar o importar") { sendAction("backup") },
            AyudaTema("La app se cierra sola", listOf(
                "Si se cierra dos veces seguidas, abre el modo seguro: toca «Reparar y abrir» (no borra tus listas ni ajustes).",
                "Busca una actualización: puede que ya esté arreglado.",
                "Si sigue, comparte el Diagnóstico: trae los últimos cierres."),
                "Buscar actualización") { checkUpdate() },
            AyudaTema("Empezar de cero", listOf(
                "La Guía de inicio explica en tres pantallas cómo mandar algo a la TV."),
                "Abrir la guía") { StartGuide.show(this, 0) },
            AyudaTema("Que un familiar me ayude", listOf(
                "Activa la ayuda y dale al familiar la dirección y el código.",
                "Cuando escriba el código, tú decides si le dejas entrar.",
                "Desde fuera de casa hace falta la VPN (Tailscale o WireGuard) en los dos equipos.",
                "Deja CASTV abierto. Puedes cortar cuando quieras."),
                "Ayuda remota") { showAyudaRemota() })
        val nombres = temas.map { it.titulo }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Ayuda")
            .setItems(nombres) { _, i -> showAyudaTema(temas[i]) { showAyuda() } }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /** [AYUDA-REMOTA-1] Encender, aceptar y cortar la ayuda remota. */
    private fun showAyudaRemota() {
        if (Guest.isOn(this) || Perms.blocksSettings(this)) {
            AlertDialog.Builder(this).setMessage("No disponible en modo invitado ni en este perfil.").setPositiveButton("Cerrar", null).show()
            return
        }
        if (!AyudaRemota.active()) {
            val ops = arrayOf("15 min, solo guiar", "30 min, solo guiar", "30 min, guiar y cambiar ajustes", "60 min, guiar y cambiar ajustes")
            AlertDialog.Builder(this).setTitle("Ayuda remota").setItems(ops) { _, i ->
                AyudaRemota.start(intArrayOf(15, 30, 30, 60)[i], i >= 2)
                showAyudaRemota()
            }.setNegativeButton("Cancelar", null).show()
            return
        }
        val port = MediaServer.port()
        fun texto(): String {
            val dir = if (port > 0) AyudaRemota.addresses(port).joinToString("\n") else ""
            return (if (dir.isEmpty()) "Abre la pantalla principal y conéctate a la Wi-Fi o la VPN." else dir) + "\n\n" + AyudaRemota.describe()
        }
        val d = AlertDialog.Builder(this).setTitle("Ayuda remota").setMessage(texto())
            .setPositiveButton("Permitir", null)
            .setNeutralButton("Cortar ayuda") { _, _ -> AyudaRemota.stop() }
            .setNegativeButton("Cerrar", null).create()
        d.show()
        val ok = d.getButton(AlertDialog.BUTTON_POSITIVE)
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                d.setMessage(texto())
                ok.isEnabled = AyudaRemota.waiting()
                h.postDelayed(this, 1000)
            }
        }
        ok.setOnClickListener { AyudaRemota.approve() }
        tick.run()
    }

    private fun showAyudaTema(t: AyudaTema, volver: () -> Unit) {
        val b = AlertDialog.Builder(this)
            .setTitle(t.titulo)
            .setMessage(t.pasos.mapIndexed { i, p -> "${i + 1}. $p" }.joinToString("\n\n"))
            .setNegativeButton("Atrás") { _, _ -> volver() }
        val a = t.accion
        if (t.boton != null && a != null) b.setPositiveButton(t.boton) { _, _ -> a() }
        b.show()
    }

    /** [DIAGNOSTICO-1] El informe completo (con las IP de la casa, sin claves) a la vista, para leerlo, copiarlo o compartirlo igual que se ve. */
    private fun showDiagnostico() {
        val txt = try { DevReport.build(this) } catch (e: Exception) { "No se pudo armar el diagnóstico: " + e.javaClass.simpleName }
        val tv = TextView(this)
        tv.text = txt
        tv.textSize = Tipo.SECUNDARIO
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.setTextColor(txtColor)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        val sv = ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("Diagnóstico")
            .setView(sv)
            .setPositiveButton("Compartir") { _, _ ->
                try {
                    startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, txt), "Compartir diagnóstico"))
                } catch (e: Exception) { toast("No se pudo abrir el selector para compartir") }
            }
            .setNeutralButton("Copiar") { _, _ ->
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Diagnóstico CASTV", txt))
                    toast("📋 Diagnóstico copiado")
                } catch (e: Exception) { toast("No se pudo copiar el diagnóstico") }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun copyDevReport() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Informe CASTV", DevReport.build(this)))
            toast("📋 Informe copiado")
        } catch (e: Exception) {
            toast("No se pudo copiar el informe")
        }
    }

    private fun shareDevReport() {
        try {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, DevReport.build(this)),
                "Compartir informe"))
        } catch (e: Exception) {
            toast("No se pudo abrir el selector para compartir")
        }
    }

    private fun confirmClearLog() {
        AlertDialog.Builder(this)
            .setTitle("Limpiar registro")
            .setMessage("Se borrará el registro actual. Después solo se anotará lo nuevo.")
            .setPositiveButton("Limpiar") { _, _ ->
                try { DebugLog.clear() } catch (e: Exception) { }
                toast("🧹 Registro limpio")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------- [IA-1] Prueba de extracción de audio

    private val pickIaVideo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runIaAudioTest(uri)
    }

    private fun runIaAudioTest(uri: Uri) {
        var shown: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) shown = c.getString(0)
            }
        } catch (e: Exception) { }
        val name = shown ?: (uri.lastPathSegment ?: "video")
        val outFile = File(cacheDir, "ia_audio.pcm")
        val cancel = AtomicBoolean(false)
        val msg = TextView(this)
        msg.text = "Preparando…"
        msg.setTextColor(txtColor)
        msg.setPadding(dp(24), dp(16), dp(24), dp(8))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Extrayendo audio")
            .setView(msg)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancel.set(true) }
            .create()
        dlg.show()
        val act = this@SettingsActivity
        Thread {
            val r = AudioExtractor.extract(act, uri, outFile, { pct ->
                runOnUiThread { msg.text = "Avance: $pct %" }
            }, { cancel.get() })
            try { outFile.delete() } catch (e: Exception) { }
            val secs = r.tookMs / 1000.0
            val line = if (r.ok) {
                "IA-1: $name: ${r.mime} ${r.srcHz} Hz ${r.srcChannels}ch -> ${AudioExtractor.TARGET_HZ} Hz mono; " +
                    "${r.samples} muestras; ${String.format(java.util.Locale.US, "%.1f", r.durationSec)} s de audio; " +
                    "${r.tookMs} ms"
            } else {
                "IA-1: $name: ${r.message}"
            }
            try { DebugLog.add(line) } catch (e: Exception) { }
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                try { if (dlg.isShowing) dlg.dismiss() } catch (e: Exception) { }
                val title: String
                val text: String
                if (r.ok) {
                    val mins = String.format(java.util.Locale.US, "%.1f", r.durationSec / 60.0)
                    val took = String.format(java.util.Locale.US, "%.1f", secs)
                    val speed = if (secs > 0) String.format(java.util.Locale.US, "%.0f", r.durationSec / secs) else "-"
                    title = "✅ Audio extraído"
                    text = "$name\n\n$mins min de audio en $took s (unas ${speed}x más rápido que el video).\n" +
                        "Pista: ${r.mime}, ${r.srcHz} Hz, ${r.srcChannels} canales → ${AudioExtractor.TARGET_HZ} Hz mono."
                } else if (r.cancelled) {
                    title = "Cancelado"
                    text = "Se detuvo la extracción y se borró el archivo temporal."
                } else {
                    title = "⚠️ No se pudo extraer el audio"
                    text = r.message
                }
                AlertDialog.Builder(act)
                    .setTitle(title)
                    .setMessage(text)
                    .setPositiveButton("Cerrar", null)
                    .show()
            }
        }.start()
    }

    /** [AVANZADO-1] Menú con las tres pruebas de IA que antes ocupaban tres filas de Avanzado. */
    private fun showIaTests() {
        val items = arrayOf("Probar extracción de audio", "Probar Whisper", "Probar transcripción")
        AlertDialog.Builder(this)
            .setTitle("Pruebas de IA")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickIaVideo.launch(arrayOf("video/*"))   // [IA-1]
                    1 -> runWhisperTest()                          // [IA-2a]
                    else -> startIaTranscribe()                    // [IA-2b]
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------------- [IA-2a] Prueba de Whisper

    private fun runWhisperTest() {
        val ok: Boolean
        val info: String
        try {
            info = WhisperLib.systemInfo()
            ok = true
        } catch (t: Throwable) {
            val msg = "${t.javaClass.simpleName}: ${t.message}"
            try { DebugLog.add("IA-2a: no cargó Whisper: $msg") } catch (e: Exception) { }
            AlertDialog.Builder(this)
                .setTitle("⚠️ Whisper no cargó")
                .setMessage(msg)
                .setPositiveButton("Cerrar", null)
                .show()
            return
        }
        try { DebugLog.add("IA-2a: Whisper cargó. ${info.trim()}") } catch (e: Exception) { }
        val tv = TextView(this)
        tv.text = if (ok) info.trim() else ""
        tv.textSize = Tipo.METADATO
        tv.typeface = android.graphics.Typeface.MONOSPACE
        tv.setTextColor(txtColor)
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(24), dp(16), dp(24), dp(8))
        AlertDialog.Builder(this)
            .setTitle("✅ Whisper cargó")
            .setView(tv)
            .setPositiveButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------------- [IA-2b] Modelo y transcripción de prueba

    private class IaSeg(val t0: Long, val t1: Long, val text: String)

    private val pickIaTranscribe = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runIaTranscribe(uri)
    }

    private fun fmtCs(cs: Long): String {
        val s = cs / 100
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    private fun startIaTranscribe() {
        if (WhisperModel.isReady(this)) {
            pickIaTranscribe.launch(arrayOf("video/*"))
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Falta el modelo de voz")
            .setMessage("Para transcribir hace falta bajar el modelo de voz (${WhisperModel.selected(this).shortName}, ${WhisperModel.selected(this).sizeText}, una sola vez). Conviene estar con Wi-Fi. ¿Descargarlo ahora?")
            .setPositiveButton("Descargar") { _, _ -> downloadWhisperModel() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [IA-4] [spec] = modelo a bajar; [pickAfter] = abrir el selector de video al terminar (la prueba de Avanzado). */
    private fun downloadWhisperModel(
        spec: WhisperModel.Spec = WhisperModel.selected(this),
        pickAfter: Boolean = true
    ) {
        val cancel = AtomicBoolean(false)
        val msg = TextView(this)
        msg.text = "Conectando…"
        msg.setTextColor(txtColor)
        msg.setPadding(dp(24), dp(16), dp(24), dp(8))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Descargando modelo")
            .setView(msg)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancel.set(true) }
            .create()
        dlg.show()
        dlg.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val act = this@SettingsActivity
        Thread {
            val r = WhisperModel.download(act, spec, { pct, mb ->
                runOnUiThread {
                    msg.text = if (pct >= 0) "Avance: $pct % ($mb MB)" else "Descargado: $mb MB"
                }
            }, { cancel.get() })
            try { DebugLog.add("IA-2b: modelo ${spec.shortName}: ${r.message}") } catch (e: Exception) { }
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                try { if (dlg.isShowing) dlg.dismiss() } catch (e: Exception) { }
                if (r.ok) {
                    if (pickAfter) {
                        pickIaTranscribe.launch(arrayOf("video/*"))
                    } else {
                        WhisperModel.setModel(act, spec.id)   // [IA-4] solo se cambia si la descarga terminó bien
                        toast("Modelo ${spec.fullLabel} listo")
                        render()
                    }
                } else if (r.cancelled) {
                    toast("Descarga cancelada")
                } else {
                    AlertDialog.Builder(act)
                        .setTitle("⚠️ No se pudo bajar el modelo")
                        .setMessage(r.message)
                        .setPositiveButton("Cerrar", null)
                        .show()
                }
            }
        }.start()
    }

    private fun runIaTranscribe(uri: Uri) {
        var shown: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) shown = c.getString(0)
            }
        } catch (e: Exception) { }
        val name = shown ?: (uri.lastPathSegment ?: "video")
        val pcm = File(cacheDir, "ia_audio.pcm")
        val cancel = AtomicBoolean(false)
        val msg = TextView(this)
        msg.text = "Preparando…"
        msg.setTextColor(txtColor)
        msg.setPadding(dp(24), dp(16), dp(24), dp(8))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Transcribiendo")
            .setView(msg)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ ->
                cancel.set(true)
                try { WhisperLib.setCancel(true) } catch (e: Throwable) { }
            }
            .create()
        dlg.show()
        dlg.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val act = this@SettingsActivity
        Thread {
            var ctx = 0L
            var errTitle = ""
            var errText = ""
            val segs = ArrayList<IaSeg>()
            var extractMs = 0L
            var audioSec = 0.0
            var transMs = 0L
            var cancelled = false
            try {
                WhisperLib.setCancel(false)
                runOnUiThread { msg.text = "Extrayendo audio…" }
                val r = AudioExtractor.extract(act, uri, pcm, { pct ->
                    runOnUiThread { msg.text = "Extrayendo audio: $pct %" }
                }, { cancel.get() })
                extractMs = r.tookMs
                if (!r.ok) {
                    if (r.cancelled) {
                        cancelled = true
                    } else {
                        errTitle = "⚠️ No se pudo extraer el audio"
                        errText = r.message
                    }
                } else {
                    audioSec = r.durationSec
                    runOnUiThread { msg.text = "Cargando el modelo…" }
                    ctx = WhisperLib.initContext(WhisperModel.file(act).absolutePath)
                    if (ctx == 0L) {
                        try { WhisperModel.file(act).delete() } catch (e: Exception) { }
                        errTitle = "⚠️ No se pudo cargar el modelo"
                        errText = "El archivo del modelo parece dañado y se borró. Vuelve a tocar la prueba para bajarlo otra vez."
                    } else {
                        val chunkSamples = 5 * 60 * 16000
                        val totalSamples = pcm.length() / 2
                        val chunks = ((totalSamples + chunkSamples - 1) / chunkSamples).toInt()
                        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
                        val tStart = System.currentTimeMillis()
                        java.io.FileInputStream(pcm).use { fin ->
                            val bytes = ByteArray(chunkSamples * 2)
                            var idx = 0
                            while (idx < chunks) {
                                if (cancel.get()) {
                                    cancelled = true
                                    break
                                }
                                val num = idx + 1
                                runOnUiThread { msg.text = "Transcribiendo bloque $num de $chunks…" }
                                var got = 0
                                while (got < bytes.size) {
                                    val rd = fin.read(bytes, got, bytes.size - got)
                                    if (rd < 0) break
                                    got += rd
                                }
                                val ns = got / 2
                                if (ns <= 0) break
                                // Whisper pide al menos 1 s de audio: se rellena con silencio
                                val len = if (ns < 17600) 17600 else ns
                                val audio = FloatArray(len)
                                for (k in 0 until ns) {
                                    val lo = bytes[2 * k].toInt() and 0xFF
                                    val hi = bytes[2 * k + 1].toInt()
                                    audio[k] = ((hi shl 8) or lo) / 32768f
                                }
                                val rc = WhisperLib.transcribe(ctx, threads, WhisperModel.lang(act), audio)
                                if (cancel.get()) {
                                    cancelled = true
                                    break
                                }
                                if (rc != 0) {
                                    errTitle = "⚠️ Falló la transcripción"
                                    errText = "Whisper devolvió el código $rc en el bloque $num."
                                    break
                                }
                                val offCs = idx.toLong() * chunkSamples / 160
                                val cnt = WhisperLib.segmentCount(ctx)
                                for (sIdx in 0 until cnt) {
                                    val tx = WhisperLib.segmentText(ctx, sIdx).trim()
                                    if (tx.isNotEmpty()) {
                                        segs.add(IaSeg(
                                            offCs + WhisperLib.segmentT0(ctx, sIdx),
                                            offCs + WhisperLib.segmentT1(ctx, sIdx),
                                            tx
                                        ))
                                    }
                                }
                                idx++
                            }
                        }
                        transMs = System.currentTimeMillis() - tStart
                    }
                }
            } catch (e: Throwable) {
                errTitle = "⚠️ Error en la transcripción"
                errText = "${e.javaClass.simpleName}: ${e.message}"
            } finally {
                if (ctx != 0L) {
                    try { WhisperLib.freeContext(ctx) } catch (e: Throwable) { }
                }
                try { pcm.delete() } catch (e: Exception) { }
            }
            val secs = transMs / 1000.0
            val speed = if (secs > 0) audioSec / secs else 0.0
            val f1 = { v: Double -> String.format(java.util.Locale.US, "%.1f", v) }
            val line = when {
                cancelled -> "IA-2b: $name: cancelado"
                errTitle.isNotEmpty() -> "IA-2b: $name: $errText"
                else -> "IA-2b: $name: ${segs.size} frases; ${f1(audioSec)} s de audio en ${f1(secs)} s " +
                    "(${f1(speed)}x); modelo ${WhisperModel.selected(act).shortName}; idioma ${WhisperModel.lang(act)}; extracción $extractMs ms"
            }
            try { DebugLog.add(line) } catch (e: Exception) { }
            runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                try { if (dlg.isShowing) dlg.dismiss() } catch (e: Exception) { }
                val dTitle: String
                val dBody: String
                if (cancelled) {
                    dTitle = "Cancelado"
                    dBody = "Se detuvo la transcripción y se borró el audio temporal."
                } else if (errTitle.isNotEmpty()) {
                    dTitle = errTitle
                    dBody = errText
                } else {
                    dTitle = "✅ Transcripción lista"
                    val sb = StringBuilder()
                    sb.append(name).append("\n\n")
                    sb.append("${f1(audioSec / 60.0)} min de audio en ${f1(secs)} s (${f1(speed)}x el tiempo real).\n")
                    sb.append("${segs.size} frases.\n\n")
                    if (segs.isEmpty()) {
                        sb.append("No se detectó voz.")
                    } else {
                        for (sg in segs.take(8)) {
                            sb.append("[").append(fmtCs(sg.t0)).append("] ").append(sg.text).append("\n")
                        }
                    }
                    dBody = sb.toString()
                }
                AlertDialog.Builder(act)
                    .setTitle(dTitle)
                    .setMessage(dBody)
                    .setPositiveButton("Cerrar", null)
                    .show()
            }
        }.start()
    }

    // ------------------------------------------------- [RED-1] Red

    private fun warnMobile(): Boolean = prefs().getBoolean("warn_mobile", true)

    private fun warnMetered(): Boolean = prefs().getBoolean("warn_metered", true)   // [AHORRO-RED-1]

    private fun pickIconShortcuts() {   // [ATAJOS-43]
        val all = IconShortcuts.all
        val current = IconShortcuts.selected(this).map { it.id }
        val checked = BooleanArray(all.size) { all[it].id in current }
        AlertDialog.Builder(this)
            .setTitle("Atajos del icono (hasta ${IconShortcuts.MAX})")
            .setMultiChoiceItems(all.map { it.name }.toTypedArray(), checked) { d, i, on ->
                checked[i] = on
                if (on && checked.count { it } > IconShortcuts.MAX) {
                    checked[i] = false
                    (d as AlertDialog).listView.setItemChecked(i, false)
                    toast("Máximo ${IconShortcuts.MAX}: quita uno primero")
                }
            }
            .setPositiveButton("Guardar") { _, _ ->
                IconShortcuts.save(this, all.indices.filter { checked[it] }.map { all[it].id })
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [ICONO-APP-1] Elegir el icono del lanzador (alias del manifest). El launcher puede tardar unos segundos en mostrarlo. */
    private fun pickIconoApp() {
        Hojas.choice(this, "Icono de la app", IconoApp.nombres, IconoApp.actual(this)) { which ->
            if (which != IconoApp.actual(this)) {
                if (IconoApp.poner(this, which)) {
                    // los atajos del icono van atados al icono activo: se vuelven a publicar
                    runCatching { IconShortcuts.save(this, IconShortcuts.selected(this).map { it.id }) }
                    toast("Icono: " + IconoApp.variantes[which].nombre + ". El launcher puede tardar unos segundos en cambiarlo")
                } else {
                    toast("El sistema no aceptó el cambio de icono")
                }
            }
            render()
        }
    }

    /** [SONIDO-UI-1] Elegir el sonido al tocar los botones del reproductor (apagado de fábrica). */
    private fun pickSonidos() {
        Hojas.choice(this, "Sonidos al tocar", SonidosUi.nombres, SonidosUi.estilo(this)) { which ->
            SonidosUi.poner(this, which)
            if (which > 0) {
                if (SonidosUi.sonaria(this)) SonidosUi.tocar(this, which, true)
                else toast("El teléfono está en silencio o vibración: no sonará hasta que lo subas")
            }
            render()
        }
    }

    private fun toggleWarnMetered() {   // [AHORRO-RED-1]
        val now = !warnMetered()
        prefs().edit().putBoolean("warn_metered", now).apply()
        toast(if (now) "📶 Se avisará en redes de uso medido" else "📶 Sin aviso en redes de uso medido")
        render()
    }

    private fun toggleWarnMobile() {
        val now = !warnMobile()
        prefs().edit().putBoolean("warn_mobile", now).apply()
        toast(if (now) "📶 Se avisará al usar datos móviles" else "📶 Sin aviso con datos móviles")
        render()
    }

    private fun toggleGuardian() {   // [GUARDIAN-26b]
        val now = !BatteryGuard.isOn(this)
        prefs().edit().putBoolean("guardian", now).apply()
        toast(if (now) "🔋 Guardián encendido" else "Guardián apagado")
        render()
    }

    // ------------------------------------------------- [BIBLIO-1] Biblioteca

    private fun rescanOnResume(): Boolean = prefs().getBoolean("rescan_resume", false)

    private fun toggleRescan() {
        val now = !rescanOnResume()
        prefs().edit().putBoolean("rescan_resume", now).apply()
        toast(if (now) "🔄 Se actualizará la lista al volver a la app" else "🔄 Sin re-escaneo automático")
        render()
    }

    // ------------------------------------------------- [PARENTAL-1] Control parental

    private fun pinHash(pin: String): String {
        val b = java.security.MessageDigest.getInstance("SHA-256").digest(("castv:" + pin).toByteArray())
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun pinSet(): Boolean = !prefs().getString("pin_hash", "").isNullOrEmpty()

    private fun pinBox(): EditText {
        val et = EditText(this)
        et.inputType = android.text.InputType.TYPE_CLASS_NUMBER or
            android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        et.filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        et.hint = "PIN"
        et.setSingleLine(true)
        return et
    }

    /** Pide el PIN actual y, si es correcto, ejecuta onOk. Con exitOnCancel, Salir cierra Ajustes. */
    private fun askPin(title: String, exitOnCancel: Boolean = false, onOk: () -> Unit) {
        val et = pinBox()
        val d = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Escribe tu PIN")
            .setView(et)
            .setCancelable(false)
            .setPositiveButton("Entrar", null)
            .setNegativeButton(if (exitOnCancel) "Salir" else "Cancelar") { _, _ ->
                if (exitOnCancel) finish()
            }
            .setNeutralButton("Olvidé el PIN") { _, _ -> showForgotPin(exitOnCancel) }
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (pinHash(et.text.toString()) == prefs().getString("pin_hash", "")) {
                    d.dismiss()
                    onOk()
                } else {
                    et.setText("")
                    toast("PIN incorrecto")
                }
            }
        }
        d.show()
    }

    private fun showForgotPin(exitAfter: Boolean) {
        AlertDialog.Builder(this)
            .setTitle("Olvidé el PIN")
            .setMessage(
                "CASTV no puede recuperar el PIN. Para quitarlo: Ajustes de Android › Apps › CASTV › " +
                "Almacenamiento › Borrar datos. Se pierden favoritos, listas e historial " +
                "(si tienes un respaldo exportado, impórtalo después)."
            )
            .setCancelable(false)
            .setPositiveButton("Entendido") { _, _ -> if (exitAfter) finish() }
            .show()
    }

    private fun onPinRow() {
        if (!pinSet()) {
            createPin()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("PIN de bloqueo")
            .setItems(arrayOf("Cambiar PIN", "Quitar PIN")) { _, which ->
                askPin(if (which == 0) "Cambiar PIN" else "Quitar PIN") {
                    if (which == 0) {
                        createPin()
                    } else {
                        prefs().edit().remove("pin_hash").apply()
                        toast("🔓 PIN quitado")
                        render()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun createPin() {
        val a = pinBox()
        a.hint = "PIN nuevo (4 a 6 números)"
        val b = pinBox()
        b.hint = "Repite el PIN"
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(a)
        box.addView(b)
        AlertDialog.Builder(this)
            .setTitle("Crear PIN")
            .setMessage("CASTV no puede recuperar un PIN olvidado. Anótalo en un lugar seguro y, si quieres, exporta antes un respaldo.")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val p1 = a.text.toString()
                val p2 = b.text.toString()
                when {
                    p1.length < 4 -> toast("El PIN debe tener de 4 a 6 números")
                    p1 != p2 -> toast("Los PIN no coinciden")
                    else -> {
                        prefs().edit().putString("pin_hash", pinHash(p1)).apply()
                        toast("🔒 PIN guardado")
                        render()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------- [PARENTAL-2] Qué protege el PIN

    private fun pinFlag(key: String, def: Boolean): Boolean = prefs().getBoolean(key, def)

    private fun togglePinFlag(key: String, def: Boolean) {
        val now = !pinFlag(key, def)
        prefs().edit().putBoolean(key, now).apply()
        toast(if (now) "🔒 Se pedirá el PIN" else "🔓 Ya no se pedirá el PIN aquí")
        render()
    }

    // ------------------------------------------------- [CARPETAS-1] Carpetas ocultas

    private fun hiddenFolders(): Set<String> = prefs().getStringSet("hidden_folders", emptySet()) ?: emptySet()

    private fun pickHiddenFolders() {
        val hidden = hiddenFolders().sorted()
        if (hidden.isEmpty()) return
        val checked = BooleanArray(hidden.size) { true }
        AlertDialog.Builder(this)
            .setTitle("Carpetas ocultas")
            .setMultiChoiceItems(hidden.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Guardar") { _, _ ->
                val keep = HashSet<String>()
                hidden.forEachIndexed { i, f -> if (checked[i]) keep.add(f) }
                prefs().edit().putStringSet("hidden_folders", keep).apply()
                toast(if (keep.size < hidden.size) "📁 Carpetas mostradas de nuevo" else "Sin cambios")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------- [GESTO-1] Vídeo

    private val dtapOptions = intArrayOf(5, 10, 15, 30)

    private fun dtapSec(): Int = prefs().getInt("dtap_sec", 10).let { if (it in dtapOptions) it else 10 }

    private fun pickDtap() {
        val labels = dtapOptions.map { "$it segundos" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Salto con doble toque")
            .setSingleChoiceItems(labels, dtapOptions.indexOf(dtapSec())) { d, which ->
                prefs().edit().putInt("dtap_sec", dtapOptions[which]).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    // [GESTO-2] Recordar el brillo que se ajusta deslizando en el video
    private fun rememberBright(): Boolean = prefs().getBoolean("video_bright_on", true)

    // [CONFIRMAR-1] preguntar antes de reanudar un video
    private fun resumeAsk(): Boolean = prefs().getBoolean("resume_ask", false)

    private fun toggleResumeAsk() {
        val now = !resumeAsk()
        prefs().edit().putBoolean("resume_ask", now).apply()
        toast(if (now) "⏩ Se preguntará antes de continuar un video" else "⏩ Los videos continúan solos")
        render()
    }

    // [PIP-2] ventana flotante automática al pulsar Inicio
    private fun pipAuto(): Boolean = prefs().getBoolean("pip_auto", true)

    private fun togglePipAuto() {
        val now = !pipAuto()
        prefs().edit().putBoolean("pip_auto", now).apply()
        toast(if (now) "🪟 Con Inicio, el video pasa a ventana flotante" else "🪟 Con Inicio, el video se pausa")
        render()
    }

    private fun toggleRememberBright() {
        val now = !rememberBright()
        val ed = prefs().edit().putBoolean("video_bright_on", now)
        if (!now) ed.remove("video_bright")
        ed.apply()
        toast(if (now) "☀ Se recordará el brillo del video" else "☀ El video usará el brillo del teléfono")
        render()
    }

    // ------------------------------------------------- [GESTOS-AJ-1] Gestos y controles del video

    private val fastNames = arrayOf("1.5x", "2x", "3x")
    private val hideOptions = intArrayOf(2000, 3500, 5000, 8000)
    private val hideLabels = arrayOf("2 s", "3,5 s", "5 s", "8 s")
    private val btnOptions = intArrayOf(0, 5, 10, 15, 30)   // 0 = igual que el doble toque

    private fun gOn(key: String): Boolean = prefs().getBoolean(key, true)
    private fun gState(key: String): String =
        if (!gAllOn()) "Desactivado (interruptor general apagado)" else if (gOn(key)) "Activado" else "Desactivado"   // [GESTOS-16]

    // [GESTOS-16] interruptor general: encendido por defecto; viaja en el respaldo con el resto de `castv`
    private fun gAllOn(): Boolean = prefs().getBoolean("g_all", true)

    private fun toggleGAll() {
        val now = !gAllOn()
        prefs().edit().putBoolean("g_all", now).apply()
        toast(if (now) "✅ Gestos del reproductor: activados" else "🚫 Gestos del reproductor: apagados")
        render()
    }

    // [EPG-1] [EPG-DEFECTO-1] la guía viene encendida por defecto; si Ariel ya eligió, se respeta su valor
    private fun epgState(): String = if (prefs().getBoolean("epg_on", true)) "Activado" else "Desactivado"

    private fun toggleEpg() {
        val now = !prefs().getBoolean("epg_on", true)
        prefs().edit().putBoolean("epg_on", now).apply()
        if (!now) Epg.clear()
        toast(if (now) "✅ Guía de programación: activada" else "🚫 Guía de programación: desactivada")
        render()
    }

    private fun toggleG(key: String, name: String) {
        val now = !gOn(key)
        prefs().edit().putBoolean(key, now).apply()
        toast(if (now) "✅ $name: activado" else "🚫 $name: desactivado")
        render()
    }

    private fun fastIdx(): Int = prefs().getInt("fast_i", 1).coerceIn(0, 2)

    private fun pickFast() {
        AlertDialog.Builder(this)
            .setTitle("Velocidad al mantener pulsado")
            .setSingleChoiceItems(fastNames, fastIdx()) { d, which ->
                prefs().edit().putInt("fast_i", which).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    private fun hideIdx(): Int = hideOptions.indexOf(prefs().getInt("hide_ms", 3500)).let { if (it < 0) 1 else it }

    private fun pickHide() {
        AlertDialog.Builder(this)
            .setTitle("Tiempo de los controles")
            .setSingleChoiceItems(hideLabels, hideIdx()) { d, which ->
                prefs().edit().putInt("hide_ms", hideOptions[which]).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    // [SALIDA-INI-1] Salida al abrir la app: 0 = Teléfono, 1 = TV, 2 = recordar la última
    private val outStartNames = arrayOf(
        "Teléfono (la música y los videos suenan en el teléfono)",
        "TV (como antes)",
        "Recordar la última que usé")

    private fun outStartIdx(): Int = prefs().getInt("out_start", 0).let { if (it in 0..2) it else 0 }

    private fun pickOutStart() {
        Hojas.choice(this, "Salida al abrir la app", outStartNames, outStartIdx()) { which ->   // [INTERFAZ-e3]
            prefs().edit().putInt("out_start", which).apply()
            toast("Se aplica la próxima vez que abras la app")
            render()
        }
    }

    /** [TEXTO-TAM-1] Pequeño / Normal / Grande: multiplica el tamaño de letra del sistema en todas las pantallas de CASTV. */
    private fun pickTextSize() {
        AlertDialog.Builder(this)
            .setTitle("Tamaño del texto")
            .setSingleChoiceItems(CastvTextSize.names, CastvTextSize.saved(this)) { d, which ->
                prefs().edit().putInt("text_size", which).apply()
                d.dismiss()
                recreate()   // esta pantalla se redibuja con el nuevo tamaño; MainActivity lo hace al volver
            }
            .show()
    }

    /** [INTERFAZ-1] Color de los iconos de los menús: del texto / del acento / suave. Se nota al abrir el siguiente menú. */
    private fun pickIconColor() {
        AlertDialog.Builder(this)
            .setTitle("Color de los iconos")
            .setSingleChoiceItems(CastvIconStyle.colorNames, CastvIconStyle.color(this)) { d, which ->
                prefs().edit().putInt("icon_color", which).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    /** [INTERFAZ-1] Tamaño de los iconos de los menús: pequeño / normal / grande. */
    private fun pickIconSize() {
        AlertDialog.Builder(this)
            .setTitle("Tamaño de los iconos")
            .setSingleChoiceItems(CastvIconStyle.sizeNames, CastvIconStyle.size(this)) { d, which ->
                prefs().edit().putInt("icon_size", which).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    /** [INTERFAZ-2] Barra inferior: iconos y texto / solo iconos / solo texto (MainActivity lo aplica al volver). */
    private fun pickNavStyle() {
        AlertDialog.Builder(this)
            .setTitle("Barra inferior")
            .setSingleChoiceItems(CastvNavStyle.names, CastvNavStyle.saved(this)) { d, which ->
                prefs().edit().putInt("nav_style", which).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    private fun hapticOn(): Boolean = prefs().getBoolean("haptic", true)   // [VIBRA-1]

    /**
     * [TEMAS-8j] Restablecer apariencia: borra las claves de aspecto de `castv` (vuelven a su valor de fábrica) y quita la imagen de fondo.
     * No toca «Mis temas», «Mis colores», las horas del tema automático (solo lo apaga) ni nada que no sea aspecto.
     */
    private fun confirmResetLook() {
        AlertDialog.Builder(this)
            .setTitle("Restablecer apariencia")
            .setMessage("Vuelven al aspecto de fábrica: tema, color de acento, fondo, imagen, forma, letra, tamaño del texto, iconos, barra inferior, miniaturas, filas compactas y botones grandes. Tus temas y colores guardados no se borran.")
            .setPositiveButton("Restablecer") { _, _ ->
                val e = prefs().edit()
                for (k in arrayOf("theme", "accent", "accent_hex", "bgstyle", "shape", "font", "bgart",
                    "text_size", "icon_color", "icon_size", "nav_style", "rowwide", "compact", "sofa",
                    "auto_on", "acc_daily", "acc_daily_day", "bgpanel")) e.remove(k)
                e.apply()
                if (BgImage.has(this)) BgImage.clear(this)
                CastvWidget.repaint(applicationContext)
                toast("🎨 Apariencia restablecida")
                applyThemeMode(2)   // el modo de fábrica es Oscuro; si cambia, Android recrea las pantallas
                recreate()   // esta pantalla se redibuja; MainActivity lo hace al volver (styleKey)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [COMPACTO-1] Filas más bajas en Pistas, Videos y Canales (MainActivity y Canales lo leen al volver). */
    private fun toggleWide() {   // [TEMAS-4]
        val now = !RowStyle.wide(this)
        prefs().edit().putBoolean("rowwide", now).apply()
        toast(if (now) "🎞 Miniaturas anchas" else "▫ Miniaturas cuadradas")
        render()
    }

    /** [ARTE-DESENF-1] Fondo desenfocado detrás de la carátula grande (MainActivity lo lee al cambiar de canción). */
    private fun toggleArtBlur() {
        val now = !ArtBlur.on(this)
        prefs().edit().putBoolean("art_blur", now).apply()
        toast(if (now) "🖼 Carátula con fondo desenfocado" else "🖼 Carátula como antes")
        render()
    }

    /** [INICIO-1] Con qué pantalla abre la app: Inicio o la última lista (Video o Audio). */
    private fun toggleStartHome() {
        val now = !prefs().getBoolean("start_home", true)
        prefs().edit().putBoolean("start_home", now).apply()
        toast(if (now) "🏠 Al abrir: Inicio" else "🎬 Al abrir: Video o Audio, donde lo dejaste")
        render()
    }

    private fun toggleCompact() {
        val now = !CastvCompact.on(this)
        prefs().edit().putBoolean("compact", now).apply()
        toast(if (now) "↕ Filas compactas" else "↕ Filas como siempre")
        render()
    }

    /** [SOFA-1] Botones más grandes para usar el teléfono de lejos (MainActivity y el reproductor lo leen al volver; el widget se repinta ya). */
    private fun toggleSofa() {
        val now = !CastvSofa.on(this)
        prefs().edit().putBoolean("sofa", now).apply()
        CastvWidget.repaint(applicationContext)
        toast(if (now) "🛋 Botones grandes" else "🛋 Botones como siempre")
        render()
    }

    /** [ORG-1] Deslizar una fila para actuar (→ cola, ← favorito). Antes vivía en la hoja Más; es una preferencia, así que va aquí. */
    private fun toggleSwipeRows() {
        val on = !RowStyle.swipe(this)
        RowStyle.setSwipe(this, on)
        toast(if (on) "↔ Deslizar filas activado: → cola · ← favorito" else "↔ Deslizar filas apagado")
        render()
    }

    // ------------------------------------------------------------ [GAPLESS-1] Reproducción

    private fun gaplessOn(): Boolean = prefs().getBoolean("gapless", false)

    private val xfadeValues = intArrayOf(0, 2, 4, 6)
    private val xfadeLabels = arrayOf("Apagado", "2 segundos", "4 segundos", "6 segundos")

    private fun xfadeIdx(): Int = xfadeValues.indexOf(prefs().getInt("xfade", 0)).let { if (it < 0) 0 else it }

    /** «Sin pausa»: MainActivity y el modo sin pantalla lo leen al empezar la siguiente pista. */
    private fun toggleGapless() {
        val now = !gaplessOn()
        prefs().edit().putBoolean("gapless", now).apply()
        toast(if (now) "▶▶ Sin pausa entre canciones" else "▶▶ Canciones como siempre")
        render()
    }

    /** [INFINITA-1] «Seguir con música parecida»: lo leen MainActivity y el modo sin pantalla (SimilarMix). */
    private fun infiniteOn(): Boolean = prefs().getBoolean(SimilarMix.KEY, false)

    private fun toggleInfinite() {
        val now = !infiniteOn()
        prefs().edit().putBoolean(SimilarMix.KEY, now).apply()
        toast(if (now) "∞ Al acabar la lista seguiré con música parecida" else "∞ La lista vuelve a empezar como siempre")
        render()
    }

    private fun pickXfade() {
        AlertDialog.Builder(this)
            .setTitle("Fundido entre canciones")
            .setSingleChoiceItems(xfadeLabels, xfadeIdx()) { d, which ->
                prefs().edit().putInt("xfade", xfadeValues[which]).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    private fun toggleHaptic() {
        val now = !hapticOn()
        prefs().edit().putBoolean("haptic", now).apply()
        toast(if (now) "📳 Vibración suave en los botones" else "📳 Sin vibración en los botones")
        render()
    }

    /** [BUSQ-RECIENTES-1] Confirma antes de borrar las búsquedas guardadas. */
    private fun confirmClearSearches(n: Int) {
        AlertDialog.Builder(this)
            .setTitle("Borrar búsquedas recientes")
            .setMessage("Se borran las $n búsquedas guardadas.")
            .setPositiveButton("Borrar") { _, _ ->
                Store.clearRecentSearches()
                toast("Búsquedas borradas")
                render()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // [CALIDAD-1] Calidad de los canales en vivo al TV: 0 = Baja (la de siempre), 1 = Media, 2 = Alta, 3 = Automática [CALIDAD-2]
    private val tvQualityNames = arrayOf(
        "Baja (la de siempre, la más estable)",
        "Media",
        "Alta (puede atascarse con un Wi-Fi flojo)",
        "Automática (según la red de casa)")   // [CALIDAD-2]

    private fun tvQualityIdx(): Int = prefs().getInt("tv_quality", 0).let { if (it in 0..3) it else 0 }

    private fun pickTvQuality() {
        val n = NetLearn.count(this)   // [APRENDE-27]
        val b = AlertDialog.Builder(this)
        if (n > 0) b.setNeutralButton("Borrar lo aprendido ($n)") { _, _ -> NetLearn.reset(this); toast("Lo aprendido se borró"); render() }
        b.setTitle("Calidad en TV")
            .setSingleChoiceItems(tvQualityNames, tvQualityIdx()) { d, which ->
                prefs().edit().putInt("tv_quality", which).apply()
                TvPrefs.guardar(this, TvPrefs.CALIDAD_TV, which)   // [PREF-TV-1]
                d.dismiss()
                toast((if (which == 3) "Mide la red de casa y aprende de cómo le va a tu TV a cada hora; sin medida reciente usa Media" else "Se aplica al abrir el próximo canal en el TV") + TvPrefs.nota())
                render()
            }
            .show()
    }

    private fun btnSecPref(): Int = prefs().getInt("btn_sec", 0).let { if (it in btnOptions) it else 0 }

    private fun btnLabel(v: Int): String =
        if (v == 0) "Igual que el doble toque (${dtapSec()} s)" else "$v segundos"

    private fun pickBtn() {
        val labels = btnOptions.map { btnLabel(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Salto de los botones")
            .setSingleChoiceItems(labels, btnOptions.indexOf(btnSecPref())) { d, which ->
                prefs().edit().putInt("btn_sec", btnOptions[which]).apply()
                d.dismiss()
                render()
            }
            .show()
    }

    /** [QR-2b] Pide confirmación antes de abrir la puerta: el respaldo es lo más delicado que sale del teléfono. */
    private fun confirmBackupQr() {
        AlertDialog.Builder(this)
            .setTitle("¿Enviar tu respaldo a otro teléfono?")
            .setMessage("Se abre una dirección con QR, solo para tu Wi-Fi y de un solo uso (5 minutos). " +
                "Quien la abra podrá bajar tus favoritos, listas M3U, historial y ajustes (sin claves Xtream). " +
                "Úsalo solo con un teléfono tuyo o de confianza.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Continuar") { _, _ -> startBackupQr() }
            .show()
    }

    /** [QR-2b] Comprueba que haya Wi-Fi y que el servidor de CASTV responda; si sí, abre el recuadro con el QR. */
    private fun startBackupQr() {
        val ip = CastvNet.localIpAddress(null)
        if (ip == null) { toast("Conéctate a un Wi-Fi para usar esto"); return }
        Thread {
            val ok = try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", ServerPort.port), 700) }
                true
            } catch (e: Exception) { false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) showBackupQr(ip) else toast("El servidor de CASTV no está activo. Abre la pantalla principal y vuelve a intentarlo.")
            }
        }.start()
    }

    /** [QR-2b] Recuadro con el QR y la dirección. Se cierra solo al entregar el respaldo, a los 5 minutos o con «Cerrar». */
    private fun showBackupQr(ip: String) {
        var dlg: AlertDialog? = null
        val tok = QrSend.openBackup({ Backup.build(applicationContext) }) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                dlg?.dismiss()
                toast("📤 Respaldo enviado")
            }
        }
        val addr = "http://$ip:${ServerPort.port}/send/$tok"
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val bmp = QrImage.make(addr, dp(240))
        if (bmp != null) {
            val img = android.widget.ImageView(this)
            img.setImageBitmap(bmp)
            box.addView(img, LinearLayout.LayoutParams(dp(240), dp(240)))
        }
        val t = TextView(this)
        t.text = "Con el otro teléfono del mismo Wi-Fi, escanea el QR o abre:\n$addr\n\n" +
            "Allí pulsa «Descargar respaldo» y, en CASTV de ese teléfono, usa Ajustes › Respaldo para importarlo.\n\n" +
            "Se cierra solo al entregar el respaldo o en 5 minutos."
        t.textSize = Tipo.SECUNDARIO
        t.setTextColor(mutedColor)
        t.setPadding(0, dp(12), 0, 0)
        t.setTextIsSelectable(true)
        box.addView(t)
        dlg = AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this, "📤 Enviar respaldo"))   // [ICONOS-13]
            .setView(box)
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { QrSend.close("recuadro cerrado") }
            .show()
        val d = dlg
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ if (d != null && d.isShowing) d.dismiss() }, 5L * 60_000L)
    }

    /** Cierra Ajustes y le pide a MainActivity que abra respaldo o redes. */
    private fun sendAction(action: String) {
        setResult(RESULT_OK, Intent().putExtra("action", action))
        finish()
    }
}
