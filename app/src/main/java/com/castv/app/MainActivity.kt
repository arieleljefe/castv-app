package com.castv.app

import android.Manifest
import android.app.NotificationManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.app.RecoverableSecurityException
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.content.res.ColorStateList
import android.net.Uri
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Equalizer
import android.view.KeyEvent
import android.widget.AbsListView
import android.widget.PopupMenu
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Button
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

class MainActivity : CastvActivity() {   // [TEXTO-TAM-1]

    private lateinit var listFiles: ListView
    private lateinit var adapter: FileAdapter
    private lateinit var tvStatus: TextView
    private lateinit var tvNowPlaying: TextView
    private lateinit var tvElapsed: TextView
    private lateinit var tvDuration: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var btnAuto: ImageButton
    private lateinit var btnMute: ImageButton
    private lateinit var volSeek: SeekBar

    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: TextView
    private lateinit var btnSearch: ImageButton
    private lateinit var btnMenu: ImageButton
    private lateinit var searchBar: View
    private lateinit var tabAll: TextView
    private lateinit var tabFavs: TextView
    private lateinit var tabResume: TextView
    private lateinit var tabWork: TextView   // [TALLER-1]
    private lateinit var tvIncog: TextView   // [INCOG-2]
    private lateinit var navVideo: TextView
    private lateinit var navAudio: TextView
    private lateinit var navFolders: TextView
    private lateinit var navQueue: TextView
    private lateinit var navMore: TextView   // [UI-1]
    private lateinit var btnQuick: ImageButton
    private lateinit var btnExpand: ImageButton
    private lateinit var playerExpanded: View
    private var lastQuickPlaying: Boolean? = null
    private lateinit var btnNowFav: Button
    private lateinit var btnOutput: ImageButton
    private var tvNowArtist: TextView? = null   // [PLAYER-ARTISTA-1] segunda línea del panel expandido
    private var tvOutputLabel: TextView? = null   // [SALIDA-ETIQUETA-1] puede faltar en otro layout
    private lateinit var nowThumbBox: FrameLayout
    private lateinit var nowIcon: ImageView
    private lateinit var nowThumb: ImageView
    private lateinit var nowBigArt: ImageView   // [UI-3a]
    private var fullDialog: android.app.Dialog? = null   // [UI-3b] pantalla completa "Reproduciendo"
    private val fullHandler = android.os.Handler(android.os.Looper.getMainLooper())   // [UI-3b]
    private lateinit var tvFilter: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var tvEmptyAction: TextView   // [VACIO-1]
    private lateinit var tvSearchChannels: TextView   // [BUSCA-1]
    private lateinit var btnPlay: ImageButton
    private lateinit var fab: View
    private lateinit var footerView: View
    private var footerAttached = true
    private var fabShown = true
    private var fabWanted = true    // [INTERFAZ-f] lo que pide la lista (al quedar quieta se muestra)
    private var fabBlocked = false  // [INTERFAZ-f] con el mini reproductor desplegado el botón 🔀 se esconde: tapaba filas y «+»

    private enum class Sort(val label: String) {
        NAME_ASC("↕ A-Z"), NAME_DESC("↕ Z-A"), NEWEST("↕ Recientes"),
        LONGEST("↕ Más largos"), SHORTEST("↕ Más cortos"),
        MOST_PLAYED("↕ Más reproducidas"), RECENT_PLAYED("↕ Reproducidas hace poco"),
        NEVER_PLAYED("↕ Sin reproducir primero"),   // [LISTAS-INTEL-1] al final, para no mover los números ya guardados
        MOST_MONTH("↕ Más escuchadas del mes")   // [MES-1] también al final
    }

    private enum class Repeat { OFF, ALL, ONE }

    private enum class ViewMode(val label: String) {
        ALL("Ver: Todos"), FAVS("Ver: ⭐ Favoritos"), RESUME("Ver: ⏩ Continuar"),
        GROUPS("Ver: Álbumes / carpetas"), LISTS("Ver: Listas"),   // [TABS-1]
        WORKSHOP("Ver: Taller")   // [TALLER-1]
    }

    // Salida de la música: false = TV, true = el propio teléfono (los videos siempre van al TV)
    private var outPhone = false
    // [SERVICIO-1a] El reproductor y su estado viven ahora en PlayerCore (fuera de la pantalla); aquí solo se leen y escriben.
    private var localPlayer: MediaPlayer?
        get() = PlayerCore.player
        set(v) { PlayerCore.player = v }
    private var localActive: Boolean
        get() = PlayerCore.active
        set(v) { PlayerCore.active = v }
    private var localPrepared: Boolean
        get() = PlayerCore.prepared
        set(v) { PlayerCore.prepared = v }
    private var pausedByFocus: Boolean
        get() = PlayerCore.pausedByFocus
        set(v) { PlayerCore.pausedByFocus = v }
    private lateinit var audioManager: AudioManager

    private val focusListener = PlayerCore.focusListener   // [SERVICIO-1a]

    // Controles de la notificación
    companion object {
        /** [MAS-VOLVER-1] true mientras una pantalla abierta desde «Más» sigue abierta: al volver con Atrás se reabre «Más». */
        @Volatile var moreReturn = false

        const val ACT_PREV = "com.castv.app.ACT_PREV"
        const val ACT_TOGGLE = "com.castv.app.ACT_TOGGLE"
        const val ACT_NEXT = "com.castv.app.ACT_NEXT"
        const val ACT_STOP_LOCAL = "com.castv.app.ACT_STOP_LOCAL"   // [LOCAL-1]
        const val ACT_CHANNEL_ON_TV = "com.castv.app.ACT_CHANNEL_ON_TV"   // [NOW-1]
        const val ACT_MIRROR_TILE = "com.castv.app.MIRROR_TILE"   // [ESPEJO-1d] llega del mosaico de ajustes rápidos
        const val ACT_FAV = "com.castv.app.ACT_FAV"   // [FAV-REPRO-3] ★ desde la notificación del canal
        const val SC_RESUME = "com.castv.app.SC_RESUME"       // [ATAJOS-1] atajos del icono
        const val SC_MUSIC = "com.castv.app.SC_MUSIC"
        const val SC_CHANNELS = "com.castv.app.SC_CHANNELS"
        const val SC_CAMERAS = "com.castv.app.SC_CAMERAS"   // [ATAJOS-2]
        const val CHANNEL_ID = "castv_channel"
        const val FB_URL = "https://www.facebook.com/share/19x6GMsWUM/"
        const val IG_URL = "https://www.instagram.com/arieldejesusbuen"
        const val TT_URL = "https://www.tiktok.com/@arieldejesusbueno0"
    }
    @Volatile private var tvPlaying = false
    private var lastNotifKey = ""
    private var notifReceiverRegistered = false
    // [FOCO-2] la música del teléfono se pausa al desconectar audífonos / Bluetooth
    private var noisyRegistered = false
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            if (localActive && localIsPlaying()) togglePlayPause()   // solo música del teléfono; el TV no se toca
        }
    }
    private var mediaSession: MediaSessionCompat? = null

    private val notifReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACT_PREV -> step(-1)
                ACT_NEXT -> step(+1)
                ACT_TOGGLE -> togglePlayPause()
                ACT_STOP_LOCAL -> if (localActive) stopCurrentPlayback()   // [LOCAL-1]
                ACT_FAV -> tvChannelNow()?.let { ch -> toggleTvChannelFav(ch) }   // [FAV-REPRO-3]
                ACT_CHANNEL_ON_TV -> {   // [NOW-1] un canal de Listas M3U acaba de empezar en el TV
                    if (playingItem != null) {   // había algo propio en el TV: el canal lo reemplaza (sin TvController.stop())
                        playingItem = null
                        manualStop = true
                        adapter.playingId = -1
                        adapter.notifyDataSetChanged()
                    }
                    val t = intent?.getStringExtra("title") ?: "Canal"
                    Zap.confirm(t)   // [ZAP-1]
                    linkOnTv = true; linkDurSec = 0; linkGen++
                    reSeenPlaying = false; reStopAt = 0L   // [AUTO-REENVIO-1] canal nuevo (o reenviado): se empieza a vigilar de cero
                    linkTitleNow = t
                    linkUrlNow = intent?.getStringExtra("url")   // [FAV-REPRO-3]
                    Zap.nowTitle = t; Zap.nowUrl = linkUrlNow   // [CANAL-MINI-1]
                    linkIsLive = intent?.getBooleanExtra("live", false) ?: false
                    resetProgress()
                    tvNowPlaying.text = t
                    setNowArtist(null)   // [PLAYER-ARTISTA-1]
                    nowBigArt.tag = null; nowBigArt.visibility = View.GONE   // [UI-3a] un canal no tiene carátula
                    lastNotifKey = ""
                    updateNowFav(); updateMiniCompact()   // [FAV-REPRO-3] la ★ del mini reproductor sigue al canal
                    intent?.getStringExtra("durSrc")?.let { readLinkDuration(it, linkGen) }   // [FTP-6] para poder adelantar
                    refreshNotification()
                }
            }
        }
    }

    private var viewMode = ViewMode.ALL
    private var groupReturn: ViewMode? = null   // [TABS-1] pestaña (Álbumes/Carpetas/Listas) a la que vuelve ✕ o Atrás
    private var showSingleAlbums = false   // [ALBUMES-14] mostrar los álbumes de 1 pista en la pestaña Álbumes (no se guarda)
    private var groupsShown = false             // [TABS-1] la lista muestra grupos y no archivos
    private val groupAdapter by lazy { GroupAdapter() }   // [TABS-1]
    private var onlyUnseen = false   // [NOVISTOS-1] filtro "solo no vistos" (solo videos; no se guarda)
    private var dupIds: Set<Long> = emptySet()               // copias repetidas (se conserva la más antigua)
    private val queue = ArrayList<MediaItem>()               // cola: suena antes de seguir con la lista
    private var playingFromQueue = false
    @Volatile private var pendingResume = 0                  // segundo al que saltar cuando el TV ya reproduce
    @Volatile private var resumeTries = 0
    private var allItems: List<MediaItem> = emptyList()    // todo lo escaneado de la pestaña
    private var sortMode = Sort.NAME_ASC
    private var selectedFolder: String? = null             // null = todas las carpetas
    private var query = ""
    private var currentList: List<MediaItem> = emptyList() // lo que se ve en pantalla
    private var playlist: List<MediaItem> = emptyList()    // lista con la que se avanza
    private var playIndex = -1
    private var unsupportedSkips = 0
    @Volatile private var playingItem: MediaItem? = null
    private val linkQueue = ArrayList<SendHistory.Sent>()   // [COLA-TV-1] enlaces que siguen, en orden
    @Volatile private var linkStartedAt = 0L   // [COLA-TV-1] cuándo aceptó el TV el enlace actual
    private var fromLinkQueue = false   // [COLA-TV-1] el próximo playLink viene de la cola (no la vacía)
    @Volatile private var linkOnTv = false   // [PAUSA-1] hay un enlace de video sonando en el TV (playingItem sigue en null)
    @Volatile private var linkDurSec = 0     // [PROG-1d] duración del enlace en el TV, leída por el teléfono (el TV siempre manda 0)
    @Volatile private var linkGen = 0        // [PROG-1d] número del enlace actual, para descartar lecturas viejas
    @Volatile private var linkTitleNow: String? = null   // [NOW-1] título del canal/enlace que está en el TV
    @Volatile private var linkIsLive = false             // [NOW-1] ese enlace es un canal en vivo (HLS)
    @Volatile private var linkUrlNow: String? = null     // [FAV-REPRO-3] enlace original del canal que está en el TV (para la ★)
    @Volatile private var tvFavNow = false               // [FAV-REPRO-3] ese canal es favorito (guardado aquí para no leer el disco en cada tic)
    private var showingMusic = false
    private var repeatMode = Repeat.OFF
    private var selectedArtist: String? = null
    private var selectedAlbum: String? = null
    private var selectedPlaylist: String? = null
    @Volatile private var sleepAtMs = 0L
    @Volatile private var sleepAfterTrack = false
    private var speed = 1.0f
    private var speedTouched = false
    private val speedValues = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    private val speedLabels = arrayOf("0.5x", "0.75x", "1x (normal)", "1.25x", "1.5x", "1.75x", "2x")
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var loudness: LoudnessEnhancer? = null   // [VOLUMEN-1]
    private var eqPreset = -1
    private var bassOn = false
    private var eqNames: List<String> = emptyList()
    @Volatile private var tvFails = 0
    @Volatile private var tvOnline = false
    private val nameKeyCache = HashMap<Long, String>()
    private var userSeeking = false
    private var volTouching = false
    private var muted = false
    private var pendingShortcut: String? = null   // [ATAJOS-1] atajo pulsado que aún no se aplicó
    private var volBeforeMute = -1   // [REMOTO-1b] volumen del TV antes de silenciarlo (-1 = no lo silenció la app)
    @Volatile private var lastPos = 0
    @Volatile private var lastDur = 0

    @Volatile private var manualStop = false
    @Volatile private var wasPlaying = false
    @Volatile private var playStartedAt = 0L
    // [AUTO-REENVIO-1] reenvío automático de un canal en vivo que la TV cortó tras un atasco
    @Volatile private var reSeenPlaying = false   // el canal actual ya llegó a sonar en la TV
    @Volatile private var reStopAt = 0L           // desde cuándo (ms) la TV lo muestra detenido; 0 = no
    @Volatile private var reBusy = false
    private val reTimes = ArrayList<Long>()       // cuándo se reenvió (solo lo toca el hilo del monitor)
    @Volatile private var monitoring = false

    private val requiredPermissions by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(
                Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.POST_NOTIFICATIONS
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    // ---------------------------------------------------------------- UI

    private fun col(id: Int): Int = ContextCompat.getColor(this, id)

    private var listBaseBg: android.graphics.drawable.Drawable? = null   // [LEGIBLE-1] fondo original de la lista, para no apilar velos

    /**
     * [LEGIBLE-1] INTERFAZ-PRO punto 2: velo degradado SOLO detrás de las filas de la lista, para que el texto se lea sobre
     * un fondo claro o recargado. Va encima del fondo translúcido de siempre (no lo cambia ni sube su opacidad, R14) y debajo
     * de las filas. Es oscuro si el texto del tema es claro y claro si el texto es oscuro; muy suave (15 % arriba, 35 % abajo).
     */
    private fun applyListVeil() {
        val base = listBaseBg ?: listFiles.background.also { listBaseBg = it }
        val lightText = androidx.core.graphics.ColorUtils.calculateLuminance(col(R.color.vlc_text)) > 0.5
        val rgb = if (lightText) 0x000000 else 0xFFFFFF
        val veil = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf((0x26 shl 24) or rgb, (0x59 shl 24) or rgb))
        listFiles.background = if (base != null) android.graphics.drawable.LayerDrawable(arrayOf(base, veil)) else veil
    }

    private fun accentColor(): Int {
        return Themes.accentNow(this)   // [TEMAS-8a-2] hex exacto si lo hay
    }

    /** Color de acento guardado (0 a 9, ver Themes.names). */
    private fun savedAccent(): Int = Themes.saved(this)   // [TEMAS-1]

    private val accentNames get() = Themes.names

    private fun pickAccent() {
        Themes.pick(this) { recreate() }   // [TEMAS-1] vuelve a dibujar la pantalla con el color elegido
    }

    /** Tema guardado: 0 = Sistema, 1 = Claro, 2 = Oscuro (por defecto Oscuro, como antes). */
    private fun savedTheme(): Int = getSharedPreferences("castv", MODE_PRIVATE).getInt("theme", 2)

    private fun themeLabel(): String = when (savedTheme()) {
        0 -> "Sistema"
        1 -> "Claro"
        else -> "Oscuro"
    }

    private fun applyThemeMode(mode: Int) {
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(when (mode) {
            0 -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            1 -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            else -> androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        })
    }

    private fun pickTheme() {
        val labels = arrayOf("Sistema", "Claro", "Oscuro")
        AlertDialog.Builder(this)
            .setTitle("Modo")
            .setSingleChoiceItems(labels, savedTheme()) { d, which ->
                getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("theme", which).apply()
                d.dismiss()
                applyThemeMode(which) // recrea la pantalla con el tema elegido
            }
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Themes.autoTick(this)   // [TEMAS-8d] tema de día o de noche según la hora
        Themes.dailyAccentTick(this)   // [TEMAS-8f] acento al azar una vez al día
        BgImage.galleryDailyTick(this)   // [FONDOS-1] fondo al azar una vez al día
        applyThemeMode(savedTheme())
        super.onCreate(savedInstanceState)
        Themes.apply(this)   // [TEMAS-1]
        accentAtStart = savedAccent()   // [UI-1b]
        bgAtStart = Themes.savedBg(this)   // [TEMAS-2]
        textAtStart = CastvTextSize.saved(this)   // [TEXTO-TAM-1]
        styleAtStart = Themes.styleKey(this)   // [TEMAS-3a]
        setContentView(R.layout.activity_main)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        Store.init(this)
        TvConvert.limpiar(applicationContext)   // [SEMAFORO-3] copias viejas para la TV
        MandoWeb.bridge = mandoBridge   // [MANDO-WEB-1]
        Party.onAdded = partyAdded   // [FIESTA-27a]
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val nf = IntentFilter().apply { addAction(ACT_PREV); addAction(ACT_TOGGLE); addAction(ACT_NEXT); addAction(ACT_STOP_LOCAL); addAction(ACT_CHANNEL_ON_TV); addAction(ACT_FAV) }   // [NOW-1b] [FAV-REPRO-3]
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(notifReceiver, nf, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(notifReceiver, nf)
        notifReceiverRegistered = true
        try {   // [FOCO-2]
            val nz = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisyReceiver, nz, Context.RECEIVER_EXPORTED)
            else registerReceiver(noisyReceiver, nz)
            noisyRegistered = true
        } catch (e: Exception) { DebugLog.err("MAIN receptor-ruido", e) }
        mediaSession = MediaSessionCompat(this, "CASTV").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { if (!currentlyPlaying()) togglePlayPause() }
                override fun onPause() { if (currentlyPlaying()) togglePlayPause() }
                override fun onStop() { if (currentlyPlaying()) togglePlayPause() }
                override fun onSkipToNext() { step(+1) }
                override fun onSkipToPrevious() { step(-1) }
                override fun onSeekTo(pos: Long) { seekToSec((pos / 1000).toInt()) }
            })
        }

        listFiles = findViewById(R.id.listFiles)
        // [VENT-1] espacio al final de la lista para que el botón 🔀 no tape el ⋮ de la última fila
        listFiles.clipToPadding = false
        listFiles.setPadding(listFiles.paddingLeft, listFiles.paddingTop, listFiles.paddingRight,
            maxOf(listFiles.paddingBottom, (88 * resources.displayMetrics.density).toInt()))
        applyListVeil()   // [LEGIBLE-1] velo suave detrás de las filas
        val inflater = LayoutInflater.from(this)
        val footer = inflater.inflate(R.layout.footer_credits, listFiles, false)
        // [PIE-2] el pie de redes vive solo en Acerca de (ya no ensucia Listas, Taller ni Favoritos)
        footerView = footer
        footerAttached = true

        tvStatus = findViewById(R.id.tvStatus)
        tvNowPlaying = findViewById(R.id.tvNowPlaying)
        // [MINIBARRA-2] sin nada cargado la barra del reproductor no ocupa sitio; aparece sola en cuanto hay un título
        val idleText = tvNowPlaying.text.toString()
        val miniBar = findViewById<View>(R.id.playerBarRoot)
        miniBar.visibility = View.GONE
        tvNowPlaying.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                miniBar.visibility = if (s?.toString() == idleText) View.GONE else View.VISIBLE
            }
        })
        tvElapsed = findViewById(R.id.tvElapsed)
        tvDuration = findViewById(R.id.tvDuration)
        seekBar = findViewById(R.id.seekBar)
        btnAuto = findViewById(R.id.btnAuto)
        btnMute = findViewById(R.id.btnMute)
        volSeek = findViewById(R.id.volSeek)
        etSearch = findViewById(R.id.etSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        btnNowFav = findViewById(R.id.btnNowFav)
        btnOutput = findViewById(R.id.btnOutput)
        tvNowArtist = findViewById(R.id.tvNowArtist)   // [PLAYER-ARTISTA-1]
        tvOutputLabel = findViewById(R.id.tvOutputLabel)   // [SALIDA-ETIQUETA-1]
        tvOutputLabel?.setOnClickListener { btnOutput.performClick() }
        nowThumbBox = findViewById(R.id.nowThumbBox)
        nowIcon = findViewById(R.id.nowIcon)
        nowThumb = findViewById(R.id.nowThumb)
        nowBigArt = findViewById(R.id.nowBigArt)   // [UI-3a]
        btnSearch = findViewById(R.id.btnSearch)
        btnMenu = findViewById(R.id.btnMenu)
        searchBar = findViewById(R.id.searchBar)
        tabAll = findViewById(R.id.tabAll)
        tabFavs = findViewById(R.id.tabFavs)
        tabResume = findViewById(R.id.tabResume)
        tabWork = findViewById(R.id.tabWork)   // [TALLER-1]
        tvIncog = findViewById(R.id.tvIncog)   // [INCOG-2]
        // [VERSION-2] La versión de la cabecera sale de la app instalada (ya no es un texto fijo)
        // [VERSION-5] en la cabecera solo el número (sin « (build N)»); Acerca de y Ajustes lo muestran completo
        findViewById<TextView>(R.id.tvVersion).text = try {
            (packageManager.getPackageInfo(packageName, 0).versionName ?: "").substringBefore(" ")
        } catch (e: Exception) { "" }
        navVideo = findViewById(R.id.navVideo)
        navAudio = findViewById(R.id.navAudio)
        navFolders = findViewById(R.id.navFolders)
        navQueue = findViewById(R.id.navQueue)
        navMore = findViewById(R.id.navMore)   // [UI-1]
        applyNavStyle()   // [INTERFAZ-2]
        paintExactAccent()   // [TEMAS-8a-2]
        btnQuick = findViewById(R.id.btnQuick)
        btnExpand = findViewById(R.id.btnExpand)
        playerExpanded = findViewById(R.id.playerExpanded)
        tvFilter = findViewById(R.id.tvFilter)
        tvEmpty = findViewById(R.id.tvEmpty)
        tvEmptyAction = findViewById(R.id.tvEmptyAction)   // [VACIO-1]
        tvSearchChannels = findViewById(R.id.tvSearchChannels)   // [BUSCA-1]
        tvSearchChannels.setOnClickListener { searchAll() }   // [BUSCA-UNIF-1] antes abría Canales directo
        btnPlay = findViewById(R.id.btnPlay)
        fab = findViewById(R.id.fabShuffle)
        window.decorView.postDelayed({ maybeWelcome() }, 900)   // [BIENVENIDA-1]

        sortMode = Sort.values().getOrElse(
            getSharedPreferences("castv", MODE_PRIVATE).getInt("sort", 0)) { Sort.NAME_ASC }

        // [SALIDA-INI-1] Salida al abrir la app: 0 = Teléfono (por defecto), 1 = TV, 2 = recordar la última
        val spOut = getSharedPreferences("castv", MODE_PRIVATE)
        outPhone = when (spOut.getInt("out_start", 0)) {
            1 -> false
            2 -> spOut.getBoolean("outPhone", false)
            else -> true
        }
        repeatMode = Repeat.values().getOrElse(
            getSharedPreferences("castv", MODE_PRIVATE).getInt("repeat", 0)) { Repeat.OFF }
        eqPreset = getSharedPreferences("castv", MODE_PRIVATE).getInt("eqPreset", -1)
        bassOn = getSharedPreferences("castv", MODE_PRIVATE).getBoolean("bassOn", false)
        tvIncog.setOnClickListener { toast("🕵️‍♂️ Incógnito activado. Para quitarlo: Más › Modo incógnito") }   // [INCOG-2]
        updateIncogBadge()
        updateOutputButton()
        btnOutput.setOnClickListener {
            // [LLEVAR-TV-1] pista sonando en el teléfono: se anota antes de cambiar la salida (stopLocal reinicia el punto)
            val carryItem = if (outPhone && localActive) playingItem?.takeIf { it.isMusic } else null
            val carryPos = if (lastDur > 0 && lastPos >= lastDur - 5) 0 else lastPos
            outPhone = !outPhone
            getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("outPhone", outPhone).apply()
            updateOutputButton()
            if (!outPhone && localActive) {
                stopLocal()
                adapter.playingLocal = false
                adapter.notifyDataSetChanged()
            }
            setStatus((if (outPhone) "📱 La música y los videos se verán en el teléfono"
                      else "📺 La música y los videos irán al TV") + tvPanelHint())   // [INTERFAZ-c]
            if (!outPhone) offerTvPicker(if (carryItem == null) moreBack() else null)   // [TV-2] [MAS-VOLVER-3]
            if (!outPhone && carryItem != null) offerSendToTv(carryItem, carryPos)   // [LLEVAR-TV-1]
            if (outPhone && !localActive && playingItem != null && !linkOnTv && Zap.nowTitle == null) offerBringToPhone()   // [TRAER-1]
        }
        // [INTERFAZ-c] mantener pulsado el chip de salida (icono o etiqueta) abre el panel «TV» con todo lo de la TV junto
        btnOutput.setOnLongClickListener { showTvPanel(); true }
        tvOutputLabel?.setOnLongClickListener { showTvPanel(); true }

        adapter = FileAdapter()
        listFiles.adapter = adapter

        navVideo.setOnClickListener { showMovies() }
        navAudio.setOnClickListener { showMusic() }
        navFolders.setOnClickListener { runMenuAction(16) }   // [UI-5] Canales
        navQueue.setOnClickListener { showQueue() }
        navMore.setOnClickListener { showMoreSheet() }   // [UI-1]
        tabAll.setOnClickListener { groupReturn = null; viewMode = ViewMode.ALL; applyFilters() }
        tabFavs.setOnClickListener { groupReturn = null; resetFilters(); workTool = null; viewMode = ViewMode.GROUPS; applyFilters() }   // [TABS-1] Álbumes / Carpetas
        tabResume.setOnClickListener { groupReturn = null; resetFilters(); workTool = null; viewMode = ViewMode.LISTS; applyFilters() }   // [TABS-1] Listas
        tabWork.setOnClickListener { groupReturn = null; resetFilters(); workTool = null; workLastScan = 0L; viewMode = ViewMode.WORKSHOP; applyFilters() }   // [TALLER-1]
        fab.setOnClickListener { shuffleAndPlay() }
        tvFilter.setOnClickListener { clearFilters() }
        setupAlphaIndex()   // [INDICE-AZ-1]
        listFiles.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {
                setFabShown(scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE && !groupsShown)
                alphaScrollState(scrollState)   // [INDICE-AZ-1]
            }
            override fun onScroll(view: AbsListView?, firstVisibleItem: Int, visibleItemCount: Int, totalItemCount: Int) {}
        })
        btnSearch.setOnClickListener { toggleSearch() }
        btnMenu.setOnClickListener { showAudioMenu() }   // [MAS-AUDIO-1] el ⋮ es el menú de audio; Ajustes vive en Más
        btnQuick.setOnClickListener { if (playingItem == null && !linkOnTv) step(+1) else togglePlayPause() }
        val toggleExpand = View.OnClickListener { setPlayerExpanded(!CastvMotion.isOpen(playerExpanded)) }   // [ANIM-1b]
        btnExpand.setOnClickListener(toggleExpand)
        tvNowPlaying.setOnClickListener(toggleExpand)
        nowThumbBox.setOnClickListener(toggleExpand)
        // [MINI-GESTOS-1] Deslizar sobre el título o la carátula del mini reproductor:
        // ← siguiente, → anterior, ↑ abre el panel, ↓ lo cierra. Los toques normales siguen igual.
        var swX = 0f; var swY = 0f
        val miniSwipe = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { swX = ev.x; swY = ev.y }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = ev.x - swX
                    val dy = ev.y - swY
                    val min = 80 * resources.displayMetrics.density
                    if (playingItem != null || linkOnTv) {
                        if (kotlin.math.abs(dx) > kotlin.math.abs(dy) && kotlin.math.abs(dx) > min) {
                            findViewById<View>(if (dx < 0) R.id.btnNext else R.id.btnPrev).performClick()
                        } else if (kotlin.math.abs(dy) > min) {
                            setPlayerExpanded(dy < 0)
                        }
                    }
                }
            }
            false
        }
        tvNowPlaying.setOnTouchListener(miniSwipe)
        nowThumbBox.setOnTouchListener(miniSwipe)
        // [VIBRA-1] Vibración suave al tocar ▶, ⏮ ⏭ y ★ del mini reproductor
        for (id in intArrayOf(R.id.btnPlay, R.id.btnPrev, R.id.btnNext, R.id.btnNowFav)) {
            findViewById<View>(id).setOnTouchListener { v, ev ->
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) haptic(v)
                false
            }
        }
        setPlayerExpanded(false)
        applySofa()   // [SOFA-1]
        updateMiniCompact()   // [PULIDO-2b]
        nowBigArt.setOnClickListener { showFullPlayer() }   // [UI-3b] tocar la carátula grande
        btnExpand.setOnLongClickListener { showFullPlayer(); true }   // [UI-3b] o mantener la flecha ˄

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim() ?: ""
                if (query.isNotEmpty()) recentPop?.dismiss()   // [BUSQ-RECIENTES-1]
                btnClearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                tvSearchChannels.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE   // [BUSCA-1]
                tvSearchChannels.text = CastvIcons.emoji(this@MainActivity, "🔎 Buscar «$query» en todo ›", tvSearchChannels.currentTextColor)   // [BUSCA-UNIF-1] [ICONOS-11]
                applyFilters()
            }
        })
        etSearch.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                Store.addRecentSearch(query)   // [BUSQ-RECIENTES-1]
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(v.windowToken, 0)
                v.clearFocus()
                true
            } else false
        }
        btnClearSearch.setOnClickListener { etSearch.setText("") }
        findViewById<View>(R.id.btnVoiceSearch).setOnClickListener { startVoiceSearch() }   // [VOZ-BIBLIOTECA-1]
        // [BUSQ-RECIENTES-1] Al tocar el buscador vacío salen las últimas búsquedas
        etSearch.setOnClickListener { showRecentSearches() }
        etSearch.setOnFocusChangeListener { _, has -> if (has) etSearch.post { showRecentSearches() } }

        btnNowFav.setOnClickListener {   // [FAV-REPRO-3] con un canal en el TV, la ★ marca el canal
            val cur = playingItem
            if (cur != null) toggleFav(cur) else tvChannelNow()?.let { ch -> toggleTvChannelFav(ch) }
            if (btnNowFav.text.toString() == "★") StarPop.pop(btnNowFav)   // [ANIM-1]
        }
        btnPlay.setOnClickListener {
            if (playingItem == null && !linkOnTv) step(+1) else togglePlayPause()
        }
        findViewById<View>(R.id.btnStop).setOnClickListener {
            manualStop = true
            saveProgress()
            if (localActive) {
                withLocal { it.pause(); it.seekTo(0) }
            } else {
                thread { TvController.stop() }
                resetProgress()
                Zap.nowTitle = null; linkOnTv = false; linkDurSec = 0   // [PAUSA-1] tras Detener ya no hay enlace que pausar
            }
            adapter.notifyDataSetChanged()
        }
        findViewById<View>(R.id.btnPrev).setOnClickListener { step(-1) }
        findViewById<View>(R.id.btnNext).setOnClickListener { step(+1) }
        findViewById<View>(R.id.btnShuffle).setOnClickListener { shuffleAndPlay() }
        btnAuto.setOnClickListener { cycleRepeat() }
        // [PLAYER-TIPS-1] mantener pulsado un botón del reproductor dice qué hace (btnExpand ya tiene su pulsación larga)
        for ((id, tip) in listOf(
            R.id.btnShuffle to "Mezclar y reproducir", R.id.btnPrev to "Anterior", R.id.btnPlay to "Reproducir o pausar",
            R.id.btnStop to "Detener", R.id.btnNext to "Siguiente", R.id.btnBack10 to "Atrás 10 segundos",
            R.id.btnFwd10 to "Adelantar 10 segundos", R.id.btnMute to "Silencio", R.id.btnQuick to "Reproducir o pausar",
            R.id.btnNowFav to "Favorito")) {
            findViewById<View>(id)?.let { androidx.appcompat.widget.TooltipCompat.setTooltipText(it, tip) }
        }

        findViewById<Button>(R.id.btnBack10).setOnClickListener {
            val t = maxOf(0, lastPos - 10)
            if (localActive) withLocal { it.seekTo(t * 1000) }
            else thread { TvController.seek(t) }
        }
        findViewById<Button>(R.id.btnFwd10).setOnClickListener {
            val t = if (lastDur > 0) minOf(lastDur, lastPos + 10) else lastPos + 10
            if (localActive) withLocal { it.seekTo(t * 1000) }
            else thread { TvController.seek(t) }
        }
        btnMute.setOnClickListener {
            muted = !muted
            btnMute.setImageResource(if (muted) R.drawable.ic_vol_off else R.drawable.ic_vol_on)
            val m = muted
            if (localActive) applyLocalVolume()
            else if (m) {   // [REMOTO-1b] la TV ignora SetMute: el silencio es volumen 0 y se guarda el anterior
                volBeforeMute = volSeek.progress
                volSeek.progress = 0
                thread { TvController.setVolume(0) }
            } else if (volBeforeMute >= 0) {
                val back = if (volBeforeMute > 0) volBeforeMute else 10
                volBeforeMute = -1
                volSeek.progress = back
                thread { TvController.setVolume(back) }
            }
        }
        volSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) { volTouching = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                val v = sb.progress
                volTouching = false
                if (localActive) {
                    val mx = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (v * mx + 50) / 100, 0)
                } else {
                    leaveMuteIfRaised(v)   // [REMOTO-1b]
                    thread { TvController.setVolume(v) }
                }
            }
        })

        val fbUrl = "https://www.facebook.com/share/19x6GMsWUM/"
        val igUrl = "https://www.instagram.com/arieldejesusbuen"
        val ttUrl = "https://www.tiktok.com/@arieldejesusbueno0"
        footer.findViewById<View>(R.id.fFb).setOnClickListener { openUrl(fbUrl) }
        footer.findViewById<View>(R.id.fIg).setOnClickListener { openUrl(igUrl) }
        footer.findViewById<View>(R.id.fTt).setOnClickListener { openUrl(ttUrl) }

        footer.findViewById<TextView>(R.id.tvWhatsapp).setOnClickListener {
            val url = "https://wa.me/18094480441?text=" +
                    Uri.encode("Hola Ariel, vi tu app CASTV 2.0 y está excelente!")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: Exception) { }
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) tvElapsed.text = fmt(progress)
            }
            override fun onStartTrackingTouch(sb: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                val target = sb.progress
                userSeeking = false
                if (localActive) withLocal { it.seekTo(target * 1000) }
                else thread { TvController.seek(target) }
            }
        })

        listFiles.setOnItemClickListener { _, _, position, _ ->
            val idx = position - listFiles.headerViewsCount
            if (groupsShown) {   // [TABS-1]
                if (!groupAdapter.grid) groupAdapter.rows.getOrNull(idx)?.let { openGroup(it) }   // [ALBUMES-2] en la cuadrícula toca cada tarjeta
                return@setOnItemClickListener
            }
            if (adapter.grid) return@setOnItemClickListener   // [VIDEO-GRID-1] cada tarjeta atiende su toque
            if (idx in currentList.indices) {
                if (workTool != null && !selecting) { workPicked(currentList[idx]); return@setOnItemClickListener }   // [TALLER-1]
                if (selecting) toggleSelect(currentList[idx]) else playFromList(idx)
            }
        }
        listFiles.setOnItemLongClickListener { _, _, position, _ ->
            val idx = position - listFiles.headerViewsCount
            if (groupsShown) {   // [TABS-1] mantener pulsada una lista: Abrir / Quitar lista
                groupAdapter.rows.getOrNull(idx)?.let { if (it.kind == 2) openPlaylistMenu(it.key) else if (it.kind == 5) workProjectMenu(it.key) }   // [TALLER-1]
                return@setOnItemLongClickListener true
            }
            if (adapter.grid) return@setOnItemLongClickListener true   // [VIDEO-GRID-1]
            if (idx in currentList.indices) {
                if (selecting) toggleSelect(currentList[idx]) else startSelection(currentList[idx])
            }
            true
        }
        setupRowSwipe()   // [DESLIZAR-1]

        updateRepeatButton()
        updateTabs()
        updateQueueBadge()
        if (savedInstanceState == null) {   // [ATAJOS-1] abierta desde un atajo del icono (no al recrearse)
            pendingShortcut = intent?.action?.takeIf { it.startsWith("com.castv.app.SC_") }
            handleReminderTap(intent)   // [AVISO-TV-1]
            handleShareIn(intent)   // [SHARE-IN-1]
            handleMirrorTile(intent)   // [ESPEJO-1d]
        }
        registerShortcuts()   // [ATAJOS-1]
        checkPermissionsAndStart()
    }

    // ------------------------------------------- [ATAJOS-1] Atajos al mantener pulsado el icono

    /** Registra los 4 atajos (Android 7.1+). Se hace al abrir la app; no cambia nada si falla. */
    @android.annotation.TargetApi(Build.VERSION_CODES.N_MR1)
    private fun registerShortcuts() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        try {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java) ?: return
            fun mk(id: String, short: Int, long: Int, icon: Int, act: String, rank: Int) =
                android.content.pm.ShortcutInfo.Builder(this, id)
                    .setShortLabel(getString(short))
                    .setLongLabel(getString(long))
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, icon))
                    .setIntent(Intent(this, MainActivity::class.java).setAction(act))
                    .setRank(rank)
                    .build()
            sm.dynamicShortcuts = listOf(
                mk("sc_resume", R.string.sc_resume_short, R.string.sc_resume_long, R.drawable.ic_sc_video, SC_RESUME, 0),
                mk("sc_music", R.string.sc_music_short, R.string.sc_music_long, R.drawable.ic_sc_music, SC_MUSIC, 1),
                mk("sc_channels", R.string.sc_live_short, R.string.sc_live_long, R.drawable.ic_sc_tv, SC_CHANNELS, 2),
                mk("sc_cameras", R.string.sc_cam_short, R.string.sc_cam_long, R.drawable.ic_sc_cam, SC_CAMERAS, 3)   // [ATAJOS-2]
            )
        } catch (e: Exception) {
            DebugLog.add("ATAJOS no se pudieron registrar: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Aplica el atajo pendiente: Continuar (lista "Continuar" de videos), Música, Canales (con PIN si lo hay) o Cámaras. */
    private fun applyPendingShortcut() {
        val a = pendingShortcut ?: return
        pendingShortcut = null
        when (a) {
            SC_RESUME -> { viewMode = ViewMode.RESUME; showMovies() }
            SC_MUSIC -> { viewMode = ViewMode.ALL; showMusic() }
            SC_CHANNELS -> runMenuAction(16)
            SC_CAMERAS -> runMenuAction(34)   // [ATAJOS-2]
        }
    }

    /** [AUTOMAT-28] Al conectar la TV abre la sección elegida, solo con la app a la vista y sin recuadros ni selección abiertos. */
    private fun autoTvConnected() {
        if (isFinishing || isDestroyed) return
        val online = !outPhone && tvOnline && TvController.tvIp != null
        when (Automations.onTv(this, online, hasWindowFocus() && actionMode == null)) {
            "video" -> { viewMode = ViewMode.ALL; showMovies() }
            "music" -> { viewMode = ViewMode.ALL; showMusic() }
            "channels" -> runMenuAction(16)   // respeta el PIN de Canales
            "radio" -> runMenuAction(45)
            "podcasts" -> runMenuAction(43)
            "cameras" -> runMenuAction(34)
        }
    }

    /** Con la app ya abierta, un atajo llega aquí (launchMode singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val a = intent.action
        if (a != null && a.startsWith("com.castv.app.SC_")) {
            pendingShortcut = a
            if (monitoring) applyPendingShortcut()
        }
        handleReminderTap(intent)   // [AVISO-TV-1]
        handleShareIn(intent)   // [SHARE-IN-1]
        handleMirrorTile(intent)   // [ESPEJO-1d]
    }

    /** [ESPEJO-1d] El mosaico «Duplicar pantalla» abre la app con esta acción: se arranca la duplicación (si ya está activa no hace nada). */
    private fun handleMirrorTile(i: Intent?) {
        if (i == null || i.action != ACT_MIRROR_TILE) return
        i.action = null   // que no se repita al girar o volver
        if (!ScreenMirror.active) toggleMirror()
    }

    /** [SHARE-IN-1] «Compartir › CASTV» desde otra app: toma el primer enlace http(s) del texto y deja elegir 📺 TV · 📱 teléfono ·
     *  🎵 A MP3 · ⬇ Descargar (estas dos solo si el enlace es un archivo directo, igual que «Enlace → MP3 / descargar»).
     *  Los enlaces con usuario y clave se rechazan y el enlace no se muestra entero ni va al /log (R9): el título solo lleva el sitio.
     *  [SHARE-IN-2] Si llegó por «Compartir › Enviar a la TV (CASTV)» (alias `.ShareToTv`) va directo a la TV, sin menú. */
    @Volatile private var noRecordUrl: String? = null   // [SHARE-IN-2b] enlace de «Enviar a la TV (CASTV)»: no entra a los historiales

    private fun handleShareIn(i: Intent?) {
        if (i == null || i.action != Intent.ACTION_SEND) return
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val direct = i.component?.className?.endsWith(".ShareToTv") == true   // [SHARE-IN-2] llegó por «Enviar a la TV (CASTV)»
        noRecordUrl = null   // [SHARE-IN-2b]
        i.action = null   // que no se repita al girar o volver
        val m = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)
        if (m == null) { toast("No encontré un enlace http(s) en lo compartido"); return }
        val url = m.value.trimEnd('.', ',', ';', ')', ']', '>', '"', '\'')
        val u = try { Uri.parse(url) } catch (e: Exception) { null }
        val host = u?.host
        if (u == null || host.isNullOrEmpty()) { toast("Enlace no válido"); return }
        if (!u.userInfo.isNullOrEmpty()) { toast("Los enlaces con usuario y clave no se admiten"); return }
        if (direct) {   // [SHARE-IN-2] sin menú: directo a la TV (si no hay TV elegida, el selector de siempre)
            DebugLog.add("COMPARTIR: enlace de $host directo al TV (no se anota en los historiales)")
            noRecordUrl = url   // [SHARE-IN-2b]
            TvElegir.antesDeEnviar(this) { playLink(url, true) }
            return
        }
        val opts = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        opts.add("📺 Al TV"); acts.add { TvElegir.antesDeEnviar(this) { playLink(url, true) } }
        opts.add("📱 En el teléfono"); acts.add { playLink(url, false) }
        if (LinkDownload.check(url) == null) {
            opts.add("🎵 A MP3"); acts.add { runLinkJob(url, true) }
            opts.add("⬇ Descargar"); acts.add { runLinkJob(url, false) }
        }
        AlertDialog.Builder(this)
            .setTitle("Enlace de $host")
            .setItems(CastvIcons.emojis(this@MainActivity, opts)) { _, which -> if (which in acts.indices) acts[which]() }   // [ICONOS-11]
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [AVISO-TV-1] Se tocó el aviso de un programa (EPG-RECORDA-1). Con la salida en TV el canal se manda al TV (si el TV
     *  no aparece en 6 s o no lo acepta, se abre en el teléfono y se avisa); con la salida en Teléfono, igual que antes. */
    private fun handleReminderTap(i: Intent?) {
        if (i == null) return
        val url = i.getStringExtra("remind_url") ?: return
        val ch = i.getStringExtra("remind_title") ?: "Canal"
        i.removeExtra("remind_url")   // que no se repita al girar o volver
        if (outPhone) { openReminderOnPhone(url, ch); return }
        toast("📺 Abriendo $ch en el TV…")
        thread {
            var tries = 0
            while (TvController.tvIp == null && tries < 12) { try { Thread.sleep(500) } catch (e: InterruptedException) { return@thread }; tries++ }
            val why = if (TvController.tvIp == null) "TV no encontrado" else Zap.sendUrl(applicationContext, ch, url)
            if (why != null) {
                DebugLog.add("AVISO-TV: $ch: $why")
                runOnUiThread { toast("⚠️ $why. Se abre en el teléfono"); openReminderOnPhone(url, ch) }
            }
        }
    }

    private fun openReminderOnPhone(url: String, ch: String) {
        try { startActivity(Intent(this, VideoPlayerActivity::class.java).putExtra("url", url).putExtra("urlTitle", ch)) } catch (e: Exception) { DebugLog.err("MAIN abrir-video", e) }
    }

    override fun onDestroy() {
        if (MandoWeb.bridge === mandoBridge) MandoWeb.bridge = null   // [MANDO-WEB-1]
        if (isFinishing) MandoWeb.turnOff()   // [MANDO-WEB-1] al cerrar la app el mando se apaga
        if (Party.onAdded === partyAdded) Party.onAdded = null   // [FIESTA-27a]
        if (isFinishing) Party.stop()
        cancelSleepFade()   // [FUNDIDO-1] que el reproductor no se quede con el volumen a medias al pasar a modo sin pantalla
        fullDialog?.dismiss()   // [UI-3b]
        monitoring = false
        // [SERVICIO-1b] con música del teléfono sonando, la música sigue sin pantalla (PlayerCore); si no, se detiene como siempre
        abReset()   // [AB-MUSICA-1] sin pantalla no hay A-B
        gapAbort()   // [GAPLESS-1] PlayerCore lleva su propio sin pausa y fundido
        var handedOff = false
        val curSong = playingItem
        if (localActive && localPrepared && localPlayer != null && curSong != null && curSong.isMusic) {
            try {
                saveProgress()
                releaseEffects()
                PlayerCore.handOff(
                    applicationContext, curSong, playlist, playIndex, queue,
                    repeatMode.ordinal, playingFromQueue, sleepAfterTrack, sleepAtMs,
                    speed, speedTouched   // [SINPANTALLA-1]
                )
                handedOff = true
            } catch (e: Exception) { DebugLog.err("MAIN pasar-al-servicio", e) }
        }
        if (!handedOff) stopLocal()
        if (noisyRegistered) {   // [FOCO-2]
            try { unregisterReceiver(noisyReceiver) } catch (e: Exception) { }
            noisyRegistered = false
        }
        if (notifReceiverRegistered) {
            try { unregisterReceiver(notifReceiver) } catch (e: Exception) { }
            notifReceiverRegistered = false
        }
        try { mediaSession?.isActive = false; mediaSession?.release() } catch (e: Exception) { }
        mediaSession = null
        if (!handedOff) postDefaultNotification() else CastvWidget.reset(this)   // [WIDGET-1]
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        // Primero se cierra lo que esté abierto; con música en el teléfono, "atrás" minimiza
        // en vez de cerrar y cortar la música
        when {
            selecting -> actionMode?.finish()
            searchBar.visibility == View.VISIBLE -> toggleSearch()
            CastvMotion.isOpen(playerExpanded) -> setPlayerExpanded(false)   // [ANIM-1b]
            hasActiveFilter() -> clearFilters()
            localActive -> moveTaskToBack(true)
            else -> super.onBackPressed()
        }
    }

    /** Con algo sonando en el TV (música o video del teléfono, o un canal o enlace), los botones de volumen del teléfono suben/bajan el volumen del TV. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) &&
            !localActive && TvController.tvIp != null && (playingItem != null || linkOnTv)) {   // [VOLUMEN-TV-1] linkOnTv
            val delta = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) 5 else -5
            val v = (volSeek.progress + delta).coerceIn(0, 100)
            volSeek.progress = v
            leaveMuteIfRaised(v)   // [REMOTO-1b]
            setStatus("🔊 Volumen del TV: $v")
            thread { TvController.setVolume(v) }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast("No se pudo abrir el enlace")
        }
    }

    private fun checkPermissionsAndStart() {
        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 100)
        } else {
            startEverything()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqMirrorAudio) { askMirrorCapture(); return }   // [ESPEJO-1b] el resultado (sí o no) solo decide si habrá sonido
        startEverything()
    }

    /** [SERVICIO-1b] Recoge la música que siguió sonando sin pantalla: lista, cola, repetir y temporizador. */
    private fun adoptHeadless() {
        val s = PlayerCore.adopt() ?: return
        val mp = PlayerCore.player ?: return
        outPhone = true
        updateOutputButton()
        playlist = s.list
        playIndex = s.index
        queue.clear(); queue.addAll(s.queue)
        updateQueueBadge()
        playingFromQueue = s.fromQueue
        repeatMode = Repeat.values().getOrElse(s.repeat) { Repeat.OFF }
        sleepAfterTrack = s.sleepAfter
        sleepAtMs = s.sleepAt
        speed = s.speed; speedTouched = s.speedTouched   // [SINPANTALLA-1]
        val item = s.current
        playingItem = item
        parejoApply(item)   // [VOLUMEN-2]
        Zap.nowTitle = null; linkOnTv = false; linkDurSec = 0
        manualStop = false
        wasPlaying = true
        tvNowPlaying.text = prettyTitle(item)
        bindNowPlaying(item)
        resetProgress()
        adapter.playingId = item.id
        adapter.playingMusic = true
        adapter.playingLocal = true
        adapter.notifyDataSetChanged()
        // los avisos del reproductor vuelven a esta pantalla
        mp.setOnPreparedListener { p ->
            if (localPlayer === p) {
                localPrepared = true
                if (parejoOn()) applyLocalVolume()   // [VOLUMEN-2]
                p.start()
                attachEffects(p)
                applySpeed()
                wasPlaying = true
            }
        }
        mp.setOnCompletionListener { p ->
            if (localPlayer === p) onLocalCompleted()
        }
        mp.setOnErrorListener { p, _, _ ->
            if (localPlayer === p) {
                stopLocal()
                adapter.playingLocal = false
                adapter.notifyDataSetChanged()
                setStatus("❌ No se pudo reproducir en el teléfono (formato no compatible o archivo dañado)")
            }
            true
        }
        if (localPrepared) { if (parejoOn()) applyLocalVolume(); attachEffects(mp); applySpeed(); gapStart() }   // [GAPLESS-1] [VOLUMEN-2]
        lastNotifKey = ""
        refreshNotification()
    }

    private fun startEverything() {
        if (monitoring) return
        val intent = Intent(this, CastvService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        if (getSharedPreferences("castv", MODE_PRIVATE).getBoolean("lastMusic", false)) showMusic()
        else showMovies()
        adoptHeadless()   // [SERVICIO-1b] si la música seguía sin pantalla, se recoge aquí
        monitoring = true
        applyPendingShortcut()   // [ATAJOS-1]
        thread { autoBackupNow() }   // [AUTORESPALDO-1]
        thread { try { WeeklyCheck.runIfNeeded(applicationContext) } catch (e: Exception) { DebugLog.err("MAIN revision-semanal", e) } }   // [REVISION-SEMANAL-1]
        thread { monitorLoop() }
        window.decorView.postDelayed({ warnIfPortBusy() }, 2000)
        window.decorView.postDelayed({ showWhatsNewOnce() }, 2600)   // [NOVEDADES-1]
    }

    /** [Etapa 14-C] El diálogo vive en PortDialog.kt. */
    private fun warnIfPortBusy() = PortDialog.showIfBusy(this)

    // ------------------------------------------------------------ [NOVEDADES-1] Novedades y consejos de gestos

    /** Súbelo cuando haya algo nuevo que contar: el cuadro vuelve a salir una sola vez. */
    private val whatsNewId = 1

    private fun showWhatsNewOnce() {
        if (isFinishing || isDestroyed) return
        val p = getSharedPreferences("castv", MODE_PRIVATE)
        if (p.getInt("whatsnew_seen", 0) >= whatsNewId) return
        p.edit().putInt("whatsnew_seen", whatsNewId).apply()   // se marca al mostrarlo: no vuelve a salir al girar la pantalla
        showGestureTips()
    }

    private fun showGestureTips() {
        AlertDialog.Builder(this)
            .setTitle("✨ Novedades y consejos")
            .setMessage(
                "En el reproductor de video:\n\n" +
                "• Desliza hacia los lados: adelantas o retrocedes.\n" +
                "• Desliza hacia arriba o abajo: a la derecha cambia el brillo y a la izquierda el volumen.\n" +
                "• Doble toque a los lados: salta unos segundos; en el centro: pausa o reanuda.\n" +
                "• Mantén pulsado: se ve al doble de velocidad hasta que sueltes.\n" +
                "• Pellizca con dos dedos: acercas la imagen.\n" +
                "• 😴 (barra de arriba): temporizador de apagado.\n\n" +
                "Puedes volver a verlo en Ajustes › Video › Consejos de gestos.")
            .setPositiveButton("Entendido", null)
            .show()
    }

    private var loadGen = 0
    private var hiddenSig = ""   // [CARPETAS-1] carpetas ocultas con las que se leyó la lista
    private var lastScanMs = 0L   // [BIBLIO-1] cuándo terminó la última lectura de la biblioteca

    /** Lee la lista en segundo plano para que la pantalla no se congele al abrir. */
    private fun loadMedia(music: Boolean, keepFilters: Boolean = false) {
        if (!keepFilters) actionMode?.finish()
        showingMusic = music
        getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("lastMusic", music).apply()
        nameKeyCache.clear()
        val gen = ++loadGen
        updateTabs()
        thread {
            val scanned = try {
                if (music) MediaScanner.scanMusic(this) else MediaScanner.scanVideos(this)
            } catch (e: Exception) {
                DebugLog.add("ERROR leyendo la lista: ${e.javaClass.simpleName}: ${e.message}")
                emptyList()
            }
            val hide = hiddenFolderSet()   // [CARPETAS-1] carpetas que Ariel ocultó
            hiddenSig = hide.sorted().joinToString("|")
            val items = (if (hide.isEmpty()) scanned else scanned.filter { it.folder !in hide }).map { Store.applyTag(it) }   // [EDITAR-TAG-1]
            val dups = computeDups(items)
            runOnUiThread {
                if (gen != loadGen || isFinishing) return@runOnUiThread
                allItems = items
                dupIds = dups
                lastScanMs = System.currentTimeMillis()
                if (!keepFilters) {   // [BIBLIO-1] el re-escaneo automático conserva carpeta/artista/álbum
                    selectedFolder = null
                    selectedArtist = null
                    selectedAlbum = null
                    groupReturn = null   // [TABS-1]
                }
                applyFilters()
                updateTabs()
            }
        }
    }

    private fun hiddenFolderSet(): Set<String> =
        getSharedPreferences("castv", MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()

    private fun showMovies() = loadMedia(false)

    private fun showMusic() = loadMedia(true)

    // ------------------------------------------- Buscar, ordenar, carpetas

    // [Etapa 14-A] la lógica vive en CastvUtils.kt
    private fun norm(s: String): String = CastvText.norm(s)

    private fun nameKey(m: MediaItem): String = nameKeyCache.getOrPut(m.id) { norm(m.name) }

    // [DUP-1] sufijos de copia al final del nombre: "_1" o " (1)"
    private val dupSuffixRe = Regex("(_\\d{1,2}|\\s\\(\\d{1,2}\\))$")

    private fun dupKey(name: String): String =
        norm(prettyTitle(name).replace(dupSuffixRe, "").trimEnd('_', '-', ' '))

    /** Mismo título (sin extensión, etiquetas tipo "(MP3_160K)" ni sufijo de copia "_1" / " (1)")
     *  y duración casi igual (±2 s) = copia del mismo archivo. Se conserva la más antigua. */
    private fun computeDups(items: List<MediaItem>): Set<Long> {
        val d = HashSet<Long>()
        for (g in items.groupBy { dupKey(it.name) }.values) {
            if (g.size < 2) continue
            val sorted = g.sortedBy { it.durationSec }
            var start = 0
            while (start < sorted.size) {
                var end = start + 1
                while (end < sorted.size && sorted[end].durationSec - sorted[end - 1].durationSec <= 2) end++
                if (end - start >= 2) {
                    val cluster = sorted.subList(start, end)
                    val keep = cluster.minWithOrNull(compareBy<MediaItem>({ it.dateAdded }, { it.id }))
                    if (keep != null) for (m in cluster) if (m.id != keep.id) d.add(m.id)
                }
                start = end
            }
        }
        return d
    }

    /** Compara "Cap 2" antes que "Cap 10" (números por valor, no letra a letra). */
    private fun naturalCompare(a: String, b: String): Int = CastvText.naturalCompare(a, b)

    private fun applyFilters() {
        if (viewMode == ViewMode.WORKSHOP) {   // [TALLER-1]
            // [FILTRO-TALLER-1] un filtro de la biblioteca (artista, álbum, carpeta, lista, no vistos) no se aplica al Taller: sale al listado con el filtro puesto
            if (selectedFolder != null || selectedArtist != null || selectedAlbum != null || selectedPlaylist != null || onlyUnseen) {
                viewMode = ViewMode.ALL
                workTool = null
            } else { showWorkshop(); return }
        }
        // [TABS-1] con un filtro elegido (artista, carpeta, lista…) se sale de las pestañas de grupos
        if (inGroups() && groupReturn == null &&
            (selectedFolder != null || selectedArtist != null || selectedAlbum != null || selectedPlaylist != null || onlyUnseen)) {
            viewMode = ViewMode.ALL
        }
        if (inGroups()) { showGroups(); return }
        if (groupsShown) {
            groupsShown = false
            listFiles.adapter = adapter
            setFabShown(true)
        }
        var list = allItems
        selectedFolder?.let { f -> list = list.filter { it.folder == f } }
        selectedArtist?.let { ar -> list = list.filter { it.artist == ar } }
        selectedAlbum?.let { al -> list = list.filter { it.album == al } }
        selectedPlaylist?.let { pl -> list = list.filter { Store.inList(pl, it) } }
        if (Store.hideDups) list = list.filter { it.id !in dupIds }
        if (onlyUnseen && !showingMusic) list = list.filter { !Store.isSeen(it) }   // [NOVISTOS-1]
        when (viewMode) {
            ViewMode.FAVS -> list = list.filter { Store.isFav(it) }
            ViewMode.RESUME -> list = list.filter { Store.resumeAt(it) >= 10 }
            else -> {}
        }
        if (query.isNotEmpty()) {
            val toks = norm(query).split(' ').filter { it.isNotEmpty() }
            list = list.filter { m ->
                val h = norm(m.name + " " + prettyTitle(m) + " " + m.artist + " " + m.album)
                toks.all { t -> h.contains(t) }
            }
        }
        currentList = when (sortMode) {
            Sort.NAME_ASC -> list.sortedWith { a, b -> naturalCompare(nameKey(a), nameKey(b)) }
            Sort.NAME_DESC -> list.sortedWith { a, b -> naturalCompare(nameKey(b), nameKey(a)) }
            Sort.NEWEST -> list.sortedByDescending { it.dateAdded }
            Sort.LONGEST -> list.sortedByDescending { it.durationSec }
            Sort.SHORTEST -> list.sortedBy { it.durationSec }
            Sort.MOST_PLAYED -> list.sortedWith(
                compareByDescending<MediaItem> { Store.playCount(it) }.thenBy { nameKey(it) })
            Sort.RECENT_PLAYED -> list.sortedByDescending { Store.lastPlayed(it) }
            // [LISTAS-INTEL-1] primero lo que nunca se ha reproducido (lo más nuevo arriba); después, lo ya reproducido
            Sort.NEVER_PLAYED -> list.sortedWith(
                compareBy<MediaItem> { Store.playCount(it) > 0 }.thenByDescending { it.dateAdded })
            // [MES-1] las más reproducidas este mes primero; a igualdad, las más reproducidas en total
            Sort.MOST_MONTH -> list.sortedWith(
                compareByDescending<MediaItem> { Store.monthPlays(it) }.thenByDescending { Store.playCount(it) }.thenBy { nameKey(it) })
        }
        refreshList()
        updateTabs()
        updateFilterChip()
        updateEmptyState()
    }

    private fun hasMediaPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            (if (showingMusic) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_MEDIA_VIDEO)
        else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }

    /** [VACIO-1] Muestra el botón bajo el mensaje de lista vacía. */
    private fun setEmptyAction(label: String, onClick: () -> Unit) {
        tvEmptyAction.text = CastvIcons.emoji(this@MainActivity, label, tvEmptyAction.currentTextColor)   // [ICONOS-11]
        tvEmptyAction.setOnClickListener { onClick() }
        tvEmptyAction.visibility = View.VISIBLE
    }

    /** [BUSCA-1] Abre Canales con lo que se escribió en el buscador (respeta el PIN de Canales). */
    private fun openChannelsSearch() {
        val q = query
        val open = { startActivityForResult(Intent(this, M3uActivity::class.java).putExtra("q", q), reqM3u) }
        if (ParentalPin.guardsChannels(this)) ParentalPin.ask(this, "PIN para abrir Canales") { open() } else open()
    }

    /** [BUSCA-UNIF-1] Pasa a la otra biblioteca (Música / Videos) conservando lo escrito en el buscador. */
    private fun switchLibraryKeepingQuery() {
        resetFilters()
        viewMode = ViewMode.ALL
        groupReturn = null
        if (showingMusic) showMovies() else showMusic()
    }

    /**
     * [BUSCA-UNIF-1] Resultado unificado de la 🔍: cuántas coincidencias hay aquí, en la otra biblioteca (Música / Videos) y en
     * Canales (solo en las copias ya guardadas de mis listas: no descarga nada; sin canales ocultos; con PIN de Canales no se mira).
     * Tocar una fila lleva a ese sitio con lo escrito.
     */
    private fun searchAll() {
        val q = query
        val toks = norm(q).split(' ').filter { it.isNotEmpty() }
        if (toks.isEmpty()) return
        val here = if (viewMode == ViewMode.ALL) currentList.size else -1
        val hereName = if (showingMusic) "🎵 Música" else "🎬 Videos"
        val otherName = if (showingMusic) "🎬 Videos" else "🎵 Música"
        val scanMusic = !showingMusic
        val app = applicationContext
        val guard = ParentalPin.guardsChannels(this)
        val hiddenFolders = getSharedPreferences("castv", MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()
        val hiddenCh = Store.hiddenUrls()
        val lists = Store.m3uLists()
        val cache = cacheDir
        toast("🔎 Buscando…")
        thread {
            val otherN = try {
                (if (scanMusic) MediaScanner.scanMusic(app) else MediaScanner.scanVideos(app)).count { m ->
                    val h = norm(m.name + " " + prettyTitle(m) + " " + m.artist + " " + m.album)
                    m.folder !in hiddenFolders && toks.all { h.contains(it) }
                }
            } catch (e: Exception) { 0 }
            val found = ArrayList<M3uChannel>()
            var total = 0
            if (!guard) {
                val seen = HashSet<String>()
                for (l in lists) {
                    val f = java.io.File(cache, "m3u_" + l.url.hashCode() + ".txt")
                    if (!f.exists()) continue
                    val parsed = try { M3uParser.parse(f.readText()) } catch (e: Exception) { continue }
                    for (c in parsed) {
                        if (c.url in hiddenCh) continue
                        val h = norm(c.name)
                        if (toks.all { h.contains(it) } && seen.add(c.url)) {
                            total++
                            if (found.size < 5) found.add(c)
                        }
                    }
                }
            }
            // [BUSCAR-UNICO-1] mis radios y mis podcasts guardados (solo lo ya guardado: sin red)
            val radioHits = try { RadioStore.favs(app).filter { f -> val h = norm(f.name + " " + f.info); toks.all { h.contains(it) } } } catch (e: Exception) { emptyList() }
            val podHits = try { PodStore.subs(app).filter { s -> val h = norm(s.title); toks.all { h.contains(it) } } } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                val labels = ArrayList<CharSequence>()
                val acts = ArrayList<() -> Unit>()
                if (here >= 0) {
                    labels.add("$hereName (aquí): " + countLabel(here, "resultado", "resultados"))
                    acts.add { }
                }
                labels.add("$otherName: " + countLabel(otherN, "resultado", "resultados") + (if (otherN > 0) " ›" else ""))
                acts.add { if (otherN > 0) switchLibraryKeepingQuery() }
                when {
                    guard -> { labels.add(CastvIcons.emoji(this@MainActivity, "📡 Canales (pide el PIN) ›")); acts.add { openChannelsSearch() } }
                    total == 0 -> { labels.add(CastvIcons.emoji(this@MainActivity, "📡 Canales: sin coincidencias en tus listas guardadas · abrir Canales ›")); acts.add { openChannelsSearch() } }
                    else -> {
                        labels.add(CastvIcons.emoji(this@MainActivity, "📡 Canales: " + countLabel(total, "coincidencia", "coincidencias") + " ›"))
                        acts.add { openChannelsSearch() }
                        for (c in found) { labels.add("      · " + c.name); acts.add { openChannelsSearch() } }
                    }
                }
                if (radioHits.isNotEmpty()) {   // [BUSCAR-UNICO-1]
                    labels.add(CastvIcons.emoji(this@MainActivity, "📻 Mis radios: " + countLabel(radioHits.size, "coincidencia", "coincidencias")))
                    acts.add { }
                    for (f in radioHits.take(5)) { labels.add("      · " + f.name + " ▶"); acts.add { radioPlay(f.url, f.name) } }
                }
                if (podHits.isNotEmpty()) {   // [BUSCAR-UNICO-1]
                    labels.add(CastvIcons.emoji(this@MainActivity, "🎙 Mis podcasts: " + countLabel(podHits.size, "coincidencia", "coincidencias")))
                    acts.add { }
                    for (p in podHits.take(5)) { labels.add("      · " + p.title + " ›"); acts.add { Podcasts.open(this@MainActivity, p.url) { u, t -> podcastPlay(u, t) } } }
                }
                AlertDialog.Builder(this)
                    .setTitle("Resultados de «$q»")
                    .setItems(labels.toTypedArray()) { _, which -> acts.getOrNull(which)?.invoke() }
                    .setNegativeButton("Cerrar", null)
                    .show()
            }
        }
    }

    /** [BUSCA-OTRA-1] Sin resultados: ofrece seguir la búsqueda en Canales o en la otra biblioteca (Música / Videos), conservando lo escrito. */
    private fun searchElsewhere() {
        val other = if (showingMusic) "🎬 Videos" else "🎵 Música"
        AlertDialog.Builder(this)
            .setTitle("Buscar «$query»")
            .setItems(arrayOf<CharSequence>(CastvIcons.emoji(this@MainActivity, "📡 En Canales"), "En $other")) { _, which ->
                if (which == 0) openChannelsSearch()
                else switchLibraryKeepingQuery()   // [BUSCA-UNIF-1]
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Mensaje en el centro de la lista cuando no hay nada que mostrar (ya no ensucia la línea de estado). */
    private fun updateEmptyState() {
        if (currentList.isNotEmpty()) {
            tvEmpty.visibility = View.GONE
            tvEmptyAction.visibility = View.GONE   // [VACIO-1]
            if (!footerAttached) {
                // [PIE-2] sin pie en las listas
                footerAttached = true
            }
            return
        }
        val msg = when {
            !hasMediaPermission() -> "Falta el permiso para leer tus archivos.\nActívalo en Ajustes › Apps › CASTV › Permisos."
            allItems.isEmpty() -> if (showingMusic) "No se encontró música en el teléfono." else "No se encontraron videos en el teléfono."
            (viewMode == ViewMode.FAVS || viewMode == ViewMode.RESUME) &&
                (selectedFolder != null || selectedArtist != null || selectedAlbum != null || selectedPlaylist != null) ->
                "Con estos filtros no hay nada.\nQuita alguno para ver más."   // [VACIO-2]
            viewMode == ViewMode.FAVS -> "Aún no hay favoritos.\nToca ⋮ en un archivo y elige ☆."
            viewMode == ViewMode.RESUME -> "Nada por continuar todavía.\nLo que veas o escuches aparecerá aquí."   // [VACIO-1]
            onlyUnseen && !showingMusic -> "Ya viste todos los videos.\nToca el filtro de arriba para quitarlo."   // [NOVISTOS-1]
            query.isNotEmpty() -> "Sin resultados para «$query»."
            selectedPlaylist != null -> "Esta lista no tiene " + (if (showingMusic) "audios" else "videos") +
                    ".\nToca ⋮ en un archivo y elige 📃 Añadir a lista."
            else -> "Sin resultados."
        }
        tvEmpty.text = Estados.conIcono(this, if (query.isNotEmpty()) R.drawable.ic_search
            else if (showingMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video, msg)   // [ESTADOS-6a]
        tvEmpty.visibility = View.VISIBLE
        // [VACIO-1] un botón con la salida más útil de cada caso
        if (hasMediaPermission() && allItems.isNotEmpty()) {
            when {
                (viewMode == ViewMode.FAVS || viewMode == ViewMode.RESUME) &&
                    (selectedFolder != null || selectedArtist != null || selectedAlbum != null || selectedPlaylist != null) ->
                    setEmptyAction("Quitar filtros") { clearFilters() }   // [VACIO-2]
                viewMode == ViewMode.FAVS -> setEmptyAction("Ver todos") { viewMode = ViewMode.ALL; applyFilters() }
                viewMode == ViewMode.RESUME -> setEmptyAction("📡 Abrir Canales") { runMenuAction(16) }
                onlyUnseen && !showingMusic -> tvEmptyAction.visibility = View.GONE
                query.isNotEmpty() -> setEmptyAction("🔎 Buscar en otro sitio…") { searchElsewhere() }   // [BUSCA-1] [BUSCA-OTRA-1]
                else -> tvEmptyAction.visibility = View.GONE
            }
        } else tvEmptyAction.visibility = View.GONE
        if (footerAttached) {
            listFiles.removeFooterView(footerView)
            footerAttached = false
        }
    }

    private fun hasActiveFilter(): Boolean =
        selectedFolder != null || selectedArtist != null || selectedAlbum != null || selectedPlaylist != null ||
            viewMode == ViewMode.FAVS || viewMode == ViewMode.RESUME || viewMode == ViewMode.WORKSHOP || workTool != null   // [TABS-1] [TALLER-1]

    private fun resetFilters() {
        selectedFolder = null
        selectedArtist = null
        selectedAlbum = null
        selectedPlaylist = null
        onlyUnseen = false   // [NOVISTOS-1]
    }

    private fun clearFilters() {
        resetFilters()
        workTool = null   // [TALLER-1]
        if (viewMode == ViewMode.FAVS || viewMode == ViewMode.RESUME || viewMode == ViewMode.WORKSHOP) viewMode = ViewMode.ALL   // [TABS-1] [TALLER-1]
        groupReturn?.let { viewMode = it }   // [TABS-1] volver a Álbumes / Carpetas / Listas
        groupReturn = null
        applyFilters()
    }

    // ------------------------------------------- [TABS-1] Álbumes, Carpetas y Listas

    private class GroupRow(val kind: Int, val title: String, val sub: String, val rep: MediaItem?, val key: String)

    private fun inGroups(): Boolean = viewMode == ViewMode.GROUPS || viewMode == ViewMode.LISTS

    private fun countLabel(n: Int, one: String, many: String): String = if (n == 1) "1 $one" else "$n $many"

    /** Arma las filas de la pestaña Álbumes (música), Carpetas (videos) o Listas. */
    private fun showGroups() {
        val base = if (Store.hideDups) allItems.filter { it.id !in dupIds } else allItems
        val unit1 = if (showingMusic) "pista" else "video"
        val unitN = if (showingMusic) "pistas" else "videos"
        var rows = ArrayList<GroupRow>()
        if (viewMode == ViewMode.LISTS) {
            for (n in Store.listNames()) {
                val members = base.filter { Store.inList(n, it) }
                rows.add(GroupRow(2, n, if (members.isEmpty()) "Vacía" else countLabel(members.size, unit1, unitN), members.firstOrNull(), n))
            }
        } else if (showingMusic) {
            val byAlbum = base.filter { it.album.isNotBlank() }.groupBy { it.album }
            val sortedNames = byAlbum.keys.sortedWith { a, b -> naturalCompare(norm(a), norm(b)) }
            // [ALBUMES-14] los álbumes de 1 pista (sencillos) van detrás de una fila que los muestra u oculta; solo con 5 o más y sin buscar
            val singleSet = sortedNames.filter { (byAlbum[it]?.size ?: 0) < 2 }.toHashSet()
            val split = singleSet.size >= 5 && singleSet.size < sortedNames.size && norm(query).trim().isEmpty()
            val ordered = if (split) sortedNames.filter { it !in singleSet } + (if (showSingleAlbums) sortedNames.filter { it in singleSet } else emptyList()) else sortedNames
            for (name in ordered) {
                val items = byAlbum[name] ?: continue
                val artists = items.map { it.artist }.filter { it.isNotBlank() }.distinct()
                val total = items.sumOf { it.durationSec }
                val parts = ArrayList<String>()
                if (artists.size == 1) parts.add(artists[0]) else if (artists.size > 1) parts.add("Varios artistas")
                parts.add(countLabel(items.size, unit1, unitN))
                if (total > 0) parts.add(fmt(total))
                rows.add(GroupRow(0, name, parts.joinToString("  ·  "), items.first(), name))
            }
            if (split) rows.add(sortedNames.size - singleSet.size, GroupRow(11,   // [ALBUMES-14]
                if (showSingleAlbums) "Ocultar sencillos" else "Sencillos: ${singleSet.size} álbumes de 1 pista",
                if (showSingleAlbums) "Solo álbumes completos" else "Toca para verlos", null, ""))
        } else {
            val byFolder = base.groupBy { it.folder }
            for (f in byFolder.keys.sortedWith { a, b -> naturalCompare(norm(a), norm(b)) }) {
                val items = byFolder[f] ?: continue
                rows.add(GroupRow(1, folderLabel(f), countLabel(items.size, unit1, unitN) + "  ·  " + folderPathPretty(f), items.first(), f))   // [CARPETA-RUTA-1]
            }
        }
        val q = norm(query).trim()
        if (q.isNotEmpty()) rows = ArrayList(rows.filter { norm(it.title + " " + it.sub).contains(q) })
        if (viewMode == ViewMode.LISTS && q.isEmpty()) rows.add(GroupRow(3, "＋ Nueva lista", "Crea una lista de reproducción", null, ""))

        if (!groupsShown) {
            groupsShown = true
            listFiles.adapter = groupAdapter
        }
        groupAdapter.rows = rows
        groupAdapter.grid = viewMode == ViewMode.GROUPS && showingMusic   // [ALBUMES-2] los álbumes van en cuadrícula de dos columnas
        groupAdapter.notifyDataSetChanged()
        tvEmptyAction.visibility = View.GONE
        if (rows.isEmpty()) {
            tvEmpty.text = when {
                !hasMediaPermission() -> "Falta el permiso para leer tus archivos.\nActívalo en Ajustes › Apps › CASTV › Permisos."
                q.isNotEmpty() -> "Sin resultados para «$query»."
                viewMode == ViewMode.GROUPS && showingMusic -> "Tus archivos no traen el dato del álbum."
                else -> "No se encontraron videos en el teléfono."
            }
            tvEmpty.text = Estados.conIcono(this, if (q.isNotEmpty()) R.drawable.ic_search
                else if (showingMusic) R.drawable.ic_mas_album else R.drawable.ic_nav_video, tvEmpty.text.toString())   // [ESTADOS-6a]
            tvEmpty.visibility = View.VISIBLE
            if (footerAttached) {
                listFiles.removeFooterView(footerView)
                footerAttached = false
            }
        } else {
            tvEmpty.visibility = View.GONE
            if (!footerAttached) {
                // [PIE-2] sin pie en las listas
                footerAttached = true
            }
        }
        setFabShown(false)
        updateTabs()
        updateFilterChip()
    }

    /** Toca una fila de grupo: abre sus archivos (Atrás o ✕ vuelve a la pestaña). */
    private fun openGroup(g: GroupRow) {
        if (g.kind == 11) { showSingleAlbums = !showSingleAlbums; applyFilters(); return }   // [ALBUMES-14]
        if (g.kind == 4) { workNew(); return }   // [TALLER-1]
        if (g.kind == 9) { workImagesPick(); return }   // [TALLER-IMG-1]
        if (g.kind == 5) { workProjectMenu(g.key); return }
        if (g.kind == 7) { workCleanPick(); return }   // [TALLER-LIMPIA-1]
        if (g.kind == 8) { workSharePick(); return }   // [TALLER-COMPARTIR-1]
        if (g.kind == 6) { Workshop.clearHidden(this); workLastScan = 0L; applyFilters(); return }
        when (g.kind) {
            0 -> selectedAlbum = g.key
            1 -> selectedFolder = g.key
            2 -> selectedPlaylist = g.key
            else -> {
                promptNewList { n ->
                    toast("Lista «$n» creada. Añade pistas con ⋮ › Añadir a lista")
                    applyFilters()
                }
                return
            }
        }
        groupReturn = viewMode
        viewMode = ViewMode.ALL
        applyFilters()
    }

    /** Etiqueta con los filtros activos; al tocarla se quitan todos. */
    private fun updateFilterChip() {
        val parts = ArrayList<String>()
        if (viewMode == ViewMode.FAVS) parts.add("⭐ Favoritos")   // [TABS-1]
        if (viewMode == ViewMode.RESUME) parts.add("⏩ Continuar")   // [TABS-1]
        selectedFolder?.let { parts.add("📁 " + folderLabel(it)) }   // [CARPETA-RUTA-1]
        selectedArtist?.let { parts.add("🎤 $it") }
        selectedAlbum?.let { parts.add("💿 $it") }
        selectedPlaylist?.let { parts.add("📃 $it") }
        if (onlyUnseen && !showingMusic) parts.add("👁 No vistos")   // [NOVISTOS-1]
        workTool?.let { parts.add(workToolLabel(it) + ": toca un archivo") }   // [TALLER-1]
        if (parts.isEmpty()) {
            tvFilter.visibility = View.GONE
        } else {
            val chip = android.text.SpannableStringBuilder()   // [ICONOS-11] icono vectorial en vez del emoji de cada filtro
            parts.forEachIndexed { i, p ->
                if (i > 0) chip.append("  ·  ")
                chip.append(CastvIcons.emoji(this@MainActivity, p, tvFilter.currentTextColor))
            }
            chip.append("   ✕")
            tvFilter.text = chip
            tvFilter.visibility = View.VISIBLE
        }
    }

    private fun setFabShown(wanted: Boolean) {
        fabWanted = wanted
        val show = wanted && !fabBlocked
        if (fabShown == show) return
        fabShown = show
        if (show) {
            fab.visibility = View.VISIBLE
            fab.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()
        } else {
            fab.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(150)
                .withEndAction { if (!fabShown) fab.visibility = View.INVISIBLE }
                .start()
        }
    }

    private fun pickArtist() {
        val counts = allItems.filter { it.artist.isNotBlank() }.groupingBy { it.artist }.eachCount()
        if (counts.isEmpty()) {
            toast("Tus archivos no traen el dato del artista")
            return
        }
        val names = counts.keys.sortedWith { a, b -> naturalCompare(norm(a), norm(b)) }
        val labels = ArrayList<String>()
        labels.add("🎤 Todos los artistas")
        names.forEach { labels.add("🎤 $it (${counts[it]})") }
        AlertDialog.Builder(this)
            .setTitle("Artista")
            .setItems(CastvIcons.emojis(this@MainActivity, labels)) { _, which ->
                selectedArtist = if (which == 0) null else names[which - 1]
                applyFilters()
            }
            .show()
    }

    private fun pickAlbum() {
        val counts = allItems.filter { it.album.isNotBlank() }.groupingBy { it.album }.eachCount()
        if (counts.isEmpty()) {
            toast("Tus archivos no traen el dato del álbum")
            return
        }
        // [VENT-1] los de más pistas primero (empate: por nombre), «?» sueltos fuera, y un buscador arriba
        val names = counts.keys.sortedWith(compareByDescending<String> { counts[it] ?: 0 }.thenComparator { a, b -> naturalCompare(norm(a), norm(b)) })
        // [ALBUM-2] los álbumes de 1 pista se agrupan en una fila «Sueltas» (solo si hay varios de más pistas y 5 o más sueltos)
        val multi = names.filter { (counts[it] ?: 0) >= 2 }
        val singles = names.filter { (counts[it] ?: 0) < 2 }
        val labels = ArrayList<String>()
        labels.add("💿 Todos los álbumes")
        if (multi.isNotEmpty() && singles.size >= 5) {
            multi.forEach { labels.add("💿 ${cleanQ(it)} (${counts[it]})") }
            labels.add("🗂 Sueltas: ${singles.size} álbumes de 1 pista…")
            // [ALBUM-3] al escribir en el buscador también salen los de 1 pista (van «escondidos» tras la lista y solo aparecen al filtrar)
            pickWithSearch("Álbum", labels, hidden = singles.map { "💿 ${cleanQ(it)}" }) { which ->
                when {
                    which == 0 -> { selectedAlbum = null; applyFilters() }
                    which <= multi.size -> { selectedAlbum = multi[which - 1]; applyFilters() }
                    which >= labels.size -> { selectedAlbum = singles[which - labels.size]; applyFilters() }   // [ALBUM-3]
                    else -> pickWithSearch("Álbumes de 1 pista", singles.map { "💿 ${cleanQ(it)}" }) { w ->
                        selectedAlbum = singles[w]
                        applyFilters()
                    }
                }
            }
            return
        }
        names.forEach { labels.add("💿 ${cleanQ(it)} (${counts[it]})") }
        pickWithSearch("Álbum", labels) { which ->
            selectedAlbum = if (which == 0) null else names[which - 1]
            applyFilters()
        }
    }

    /** [VENT-1] Quita los «?» seguidos (emojis que Android no pudo leer) y deja espacios normales. Solo para mostrar. */
    private fun cleanQ(s: String): String = s.replace(Regex("\\?{2,}"), " ").replace(Regex("\\s{2,}"), " ").trim().ifEmpty { s }

    /** [VENT-1] Lista de opciones con buscador arriba, filas de hasta 2 líneas y alto máximo de ~60 % de la pantalla.
     *  `onPick` recibe la posición en la lista ORIGINAL (aunque se esté filtrando).
     *  [ALBUM-3] `hidden`: filas extra que NO se ven al abrir y solo salen al escribir algo que las encuentre; `onPick` las recibe con
     *  la posición `labels.size + n` (n = su lugar en `hidden`). */
    private fun pickWithSearch(
        title: String,
        labels: List<String>,
        compact: Boolean = false,                          // [CARPETA-2] filas más juntas
        onLong: ((Int, AlertDialog) -> Unit)? = null,      // [CARPETA-2] pulsación larga (índice original, diálogo)
        hidden: List<String> = emptyList(),                // [ALBUM-3]
        back: (() -> Unit)? = null,                        // [MAS-VOLVER-2] Atrás o Cancelar vuelve a Más
        onPick: (Int) -> Unit
    ) {
        val all: List<String> = if (hidden.isEmpty()) labels else labels + hidden   // [ALBUM-3]
        val dp = resources.displayMetrics.density
        val box = EditText(this).apply { hint = "🔎 Buscar…"; setSingleLine(true) }
        val lv = ListView(this)
        var shown: List<Int> = labels.indices.toList()
        val ad = object : android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList(labels)) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val v = super.getView(position, convertView, parent)
                (v as? android.widget.TextView)?.apply {
                    text = CastvIcons.emoji(this@MainActivity, getItem(position) ?: "")   // [ICONOS-11]
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    if (compact) {   // [CARPETA-2]
                        minHeight = (40 * dp).toInt()
                        setPadding(paddingLeft, (6 * dp).toInt(), paddingRight, (6 * dp).toInt())
                    }
                }
                return v
            }
        }
        lv.adapter = ad
        val col = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            addView(box)
            addView(lv, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.6).toInt()))
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, title))   // [ICONOS-11]
            .setView(col)
            .setNegativeButton("Cancelar") { _, _ -> back?.invoke() }   // [MAS-VOLVER-2]
            .create()
        dlg.setOnCancelListener { back?.invoke() }
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val q = norm(e?.toString() ?: "")
                shown = if (q.isEmpty()) labels.indices.toList() else all.indices.filter { norm(all[it]).contains(q) }   // [ALBUM-3]
                ad.clear()
                ad.addAll(shown.map { all[it] })
                ad.notifyDataSetChanged()
            }
        })
        lv.setOnItemClickListener { _, _, pos, _ ->
            val idx = shown.getOrNull(pos) ?: return@setOnItemClickListener
            dlg.dismiss()
            onPick(idx)
        }
        lv.setOnItemLongClickListener { _, _, pos, _ ->   // [CARPETA-2]
            val idx = shown.getOrNull(pos)
            val ol = onLong
            if (idx != null && ol != null) { ol(idx, dlg); true } else false
        }
        dlg.show()
    }

    private fun pickFolder() {
        if (allItems.isEmpty()) return
        val counts = allItems.groupingBy { it.folder }.eachCount()
        // [CARPETA-RUTA-1] nombres legibles (la ruta cruda solo se usa por dentro para filtrar y ocultar)
        val folders = counts.keys.sortedWith { a, b -> naturalCompare(norm(folderLabel(a)), norm(folderLabel(b))) }
        val shown = folders.map { folderLabel(it) }
        // [CARPETA-3] con una sola carpeta no hay nada que elegir: «Todas» y esa carpeta serían lo mismo
        if (folders.size == 1) {
            toast("Todo está en una sola carpeta: ${shown[0]}")
            return
        }
        val repeated = shown.groupingBy { it }.eachCount()
        val labels = ArrayList<String>()
        labels.add("📁 Todas (${allItems.size})")
        folders.forEachIndexed { i, f ->
            val name = if ((repeated[shown[i]] ?: 0) > 1) folderPathPretty(f) else shown[i]   // dos con el mismo nombre: se ve la ruta
            labels.add("📁 $name (${counts[f]})")
        }
        // [CARPETA-2] filas más juntas y buscador; [CARPETAS-1] mantener pulsada una carpeta la oculta de la biblioteca
        pickWithSearch("Carpeta", labels, compact = true, back = moreBack(), onLong = { idx, dlg ->
            if (idx > 0) confirmHideFolder(folders[idx - 1], dlg)
        }) { which ->
            selectedFolder = if (which == 0) null else folders[which - 1]
            applyFilters()
        }
    }

    // [CARPETA-RUTA-1] Nombre legible de una carpeta. «Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Video»
    // se ve como «WhatsApp Business Video»; si termina en un nombre genérico (Sent, Private, Video…) se le suma lo que lo explica.
    private val folderGeneric = setOf("sent", "private", "enviados", "privado", "video", "videos", "audio", "audios", "media", "files", "archivos")

    private fun folderNiceName(seg: String): String = when (seg.lowercase()) {
        "com.whatsapp.w4b" -> "WhatsApp Business"
        "com.whatsapp" -> "WhatsApp"
        else -> seg
    }

    private fun folderLabel(path: String): String {
        val segs = path.split('/').filter { it.isNotBlank() }
        if (segs.isEmpty() || path.trim().trim('/') == "(raíz)") return "Raíz del almacenamiento"
        var i = segs.size - 1
        while (i > 0 && segs[i].lowercase() in folderGeneric) i--
        val base = folderNiceName(segs[i])
        val tail = segs.drop(i + 1).filter { it.lowercase() != "media" }
        return if (tail.isEmpty()) base else base + " › " + tail.joinToString(" › ")
    }

    /** Ruta completa pero legible (sin «Android/media», con «›»), para distinguir carpetas que se llaman igual. */
    private fun folderPathPretty(path: String): String {
        val segs = path.split('/').filter { it.isNotBlank() }.toMutableList()
        if (segs.isEmpty() || path.trim().trim('/') == "(raíz)") return "Raíz del almacenamiento"
        if (segs.size > 2 && segs[0] == "Android" && segs[1].lowercase() == "media") {
            segs.removeAt(0)
            segs.removeAt(0)
        }
        segs[0] = folderNiceName(segs[0])
        return segs.joinToString(" › ")
    }

    private fun confirmHideFolder(folder: String, picker: AlertDialog) {
        AlertDialog.Builder(this)
            .setTitle("¿Ocultar esta carpeta?")
            .setMessage("📁 ${folderLabel(folder)} dejará de salir en la biblioteca de CASTV. Los archivos no se borran. Se puede mostrar de nuevo en Ajustes › Biblioteca › Carpetas ocultas.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Ocultar") { _, _ ->
                val sp = getSharedPreferences("castv", MODE_PRIVATE)
                val now = HashSet(sp.getStringSet("hidden_folders", emptySet()) ?: emptySet())
                now.add(folder)
                sp.edit().putStringSet("hidden_folders", now).apply()
                picker.dismiss()
                selectedFolder = null
                loadMedia(showingMusic)
                toast("📁 Carpeta oculta")
            }
            .show()
    }

    private fun refreshList() {
        adapter.grid = RowStyle.grid(this) && !showingMusic   // [VIDEO-GRID-1]
        adapter.items = currentList
        adapter.notifyDataSetChanged()
    }

    /** [VIDEOS-12b] Franja «Continuar viendo» sobre la lista de Videos: hasta 8 videos a medias, el último visto primero.
     *  Solo en Videos, vista Todos, sin buscar ni filtrar ni elegir; tocar uno lo reproduce como desde la lista. */
    private fun updateResumeStrip() {
        val box = findViewById<View>(R.id.resumeStripBox) ?: return
        val strip = findViewById<android.widget.LinearLayout>(R.id.resumeStrip) ?: return
        val clean = !showingMusic && viewMode == ViewMode.ALL && query.isEmpty() && selectedFolder == null && selectedArtist == null &&
            selectedAlbum == null && selectedPlaylist == null && !onlyUnseen && !groupsShown && workTool == null && !selecting
        val items = if (!clean) emptyList() else allItems
            .filter { Store.resumeAt(it) >= 10 && it.durationSec > 0 && (!Store.hideDups || it.id !in dupIds) }
            .sortedByDescending { Store.lastPlayed(it) }.take(8)
        strip.removeAllViews()
        if (items.isEmpty()) { box.visibility = View.GONE; return }
        box.visibility = View.VISIBLE
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        for (item in items) {
            val card = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                background = Tarjeta.fila(this@MainActivity, false)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(148), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0x33888888)
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(136), dp(77))
            }
            bindThumb(item, thumb)
            thumb.visibility = View.VISIBLE
            val title = TextView(this).apply {
                text = prettyTitle(item)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                textSize = Tipo.METADATO
                setTextColor(col(R.color.vlc_text))
                setPadding(0, dp(4), 0, 0)
            }
            val sub = TextView(this).apply {
                text = "⏩ ${fmt(Store.resumeAt(item))} / ${fmt(item.durationSec)}"
                textSize = Tipo.METADATO
                setTextColor(accentColor())
            }
            card.addView(thumb); card.addView(title); card.addView(sub)
            card.setOnClickListener {
                val idx = currentList.indexOfFirst { it.id == item.id }
                if (idx >= 0) playFromList(idx)
            }
            strip.addView(card)
        }
    }

    private fun updateTabs() {
        updateResumeStrip()   // [VIDEOS-12b]
        val on = accentColor()
        val off = col(R.color.vlc_muted)
        fun nav(t: TextView, active: Boolean) {
            val c = if (active) on else off
            t.setTextColor(c)
            t.compoundDrawableTintList = ColorStateList.valueOf(c)
        }
        nav(navVideo, !showingMusic)
        nav(navAudio, showingMusic)
        nav(navFolders, false)   // [UI-5] ahora es "Canales"; el filtro de carpeta lo avisa tvFilter
        // [INTERFAZ-d] las pestañas inactivas se perdían sobre las flores claras del fondo: un gris menos apagado y una sombra suave
        // solo en el TEXTO (la transparencia de los paneles no se toca, R14)
        val tabOff = androidx.core.graphics.ColorUtils.blendARGB(off, col(R.color.vlc_text), 0.4f)
        fun tab(t: TextView, active: Boolean) {
            if (active) Themes.setBg(t, R.drawable.tab_active) else t.setBackgroundResource(R.drawable.tab_off)   // [TEMAS-8j]
            t.setTextColor(if (active) on else tabOff)
            t.setShadowLayer(5f, 0f, 1f, 0xCC000000.toInt())   // [INTERFAZ-d]
        }
        tabAll.text = if (showingMusic) "PISTAS" else "VIDEOS"
        tab(tabAll, viewMode == ViewMode.ALL)
        tabFavs.text = if (showingMusic) "ÁLBUMES" else "CARPETAS"   // [TABS-1] antes FAVORITOS
        tabResume.text = "LISTAS"                                     // [TABS-1] antes CONTINUAR
        tab(tabFavs, viewMode == ViewMode.GROUPS)
        tab(tabResume, viewMode == ViewMode.LISTS)
        tabWork.text = "TALLER"   // [TALLER-1]
        tab(tabWork, viewMode == ViewMode.WORKSHOP)
        updateWorkChips()   // [TALLER-FILTRO-1] se oculta fuera del Taller
    }

    private var recentPop: android.widget.ListPopupWindow? = null

    /** [BUSQ-RECIENTES-1] Lista flotante bajo el buscador con las últimas búsquedas y «Borrar historial». */
    private fun showRecentSearches() {
        if (searchBar.visibility != View.VISIBLE || etSearch.text.isNotEmpty()) return
        val list = Store.recentSearches()
        if (list.isEmpty()) return
        recentPop?.dismiss()
        val rows = list + "🗑 Borrar historial de búsquedas"
        val pop = android.widget.ListPopupWindow(this)
        pop.anchorView = etSearch
        pop.setAdapter(android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, rows))
        pop.isModal = true
        pop.inputMethodMode = android.widget.ListPopupWindow.INPUT_METHOD_NEEDED
        pop.setOnItemClickListener { _, _, pos, _ ->
            pop.dismiss()
            if (pos < list.size) {
                etSearch.setText(list[pos])
                etSearch.setSelection(etSearch.text.length)
            } else {
                Store.clearRecentSearches()
                toast("Historial de búsquedas borrado")
            }
        }
        recentPop = pop
        try { pop.show() } catch (e: Exception) { recentPop = null }
    }

    private fun toggleSearch() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        if (searchBar.visibility == View.VISIBLE) {
            Store.addRecentSearch(etSearch.text.toString())   // [BUSQ-RECIENTES-1]
            recentPop?.dismiss()
            etSearch.setText("")
            searchBar.visibility = View.GONE
            imm.hideSoftInputFromWindow(etSearch.windowToken, 0)
        } else {
            searchBar.visibility = View.VISIBLE
            etSearch.requestFocus()
            imm.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** [VIBRA-1] Vibración suave (si está activada en Ajustes › Interfaz y el teléfono permite vibrar al tocar). */
    private fun haptic(v: View) {
        if (!getSharedPreferences("castv", MODE_PRIVATE).getBoolean("haptic", true)) return
        v.performHapticFeedback(
            if (Build.VERSION.SDK_INT >= 23) android.view.HapticFeedbackConstants.CONTEXT_CLICK
            else android.view.HapticFeedbackConstants.VIRTUAL_KEY)
    }

    /** [SOFA-1] Botones del mini reproductor y del panel más grandes (×1,35) con «Botones grandes»; medidas base en dp, así se puede apagar sin acumular. */
    private fun applySofa() {
        val f = CastvSofa.scale(this)
        val d = resources.displayMetrics.density
        fun size(id: Int, w: Int, h: Int) {   // w = 0: el ancho lo da el peso y no se toca
            val v = findViewById<View>(id) ?: return
            val lp = v.layoutParams ?: return
            if (w > 0) lp.width = (w * d * f).toInt()
            lp.height = (h * d * f).toInt()
            v.layoutParams = lp
        }
        size(R.id.btnNowFav, 40, 40); size(R.id.btnQuick, 40, 40); size(R.id.btnExpand, 36, 40)
        size(R.id.btnShuffle, 0, 44); size(R.id.btnPrev, 0, 44); size(R.id.btnPlay, 52, 52)
        size(R.id.btnStop, 0, 44); size(R.id.btnNext, 0, 44); size(R.id.btnAuto, 0, 44)
        size(R.id.btnBack10, 56, 40); size(R.id.btnFwd10, 56, 40); size(R.id.btnMute, 40, 40)
    }

    /** [BARRAS-1] Barras animadas del panel expandido (solo se mueven con el panel abierto y algo sonando). */
    private val eqBars: EqBars by lazy { findViewById<EqBars>(R.id.eqBars) }

    private fun setPlayerExpanded(expanded: Boolean) {
        if (expanded) eqBars.color = accentColor()   // [BARRAS-1]
        // [ANIM-1b] el panel se despliega deslizando y la flecha gira; con «Quitar animaciones» de Android es inmediato
        CastvMotion.slide(playerExpanded, expanded)
        CastvMotion.rotate(btnExpand, if (expanded) 180f else 0f)
        fabBlocked = expanded   // [INTERFAZ-f]
        setFabShown(fabWanted)
    }

    private var trimSrc: android.graphics.Bitmap? = null
    private var trimOut: android.graphics.Bitmap? = null

    /** [INTERFAZ-f] Quita las barras negras que algunas carátulas traen dentro de la propia imagen (miniaturas 16:9 con la portada cuadrada en medio), para que llene el recuadro. Si no hay barras claras, o recortaría casi todo, devuelve la misma imagen. */
    private fun trimBars(b: android.graphics.Bitmap): android.graphics.Bitmap {
        if (b === trimSrc) return trimOut ?: b
        var out = b
        try {
            val w = b.width
            val h = b.height
            if (w >= 64 && h >= 64) {
                val row = IntArray(w)
                val colm = IntArray(h)
                fun dark(px: Int): Boolean = ((px ushr 16) and 0xFF) < 28 && ((px ushr 8) and 0xFF) < 28 && (px and 0xFF) < 28
                fun rowBlack(y: Int): Boolean { b.getPixels(row, 0, w, 0, y, w, 1); var n = 0; for (px in row) if (!dark(px)) n++; return n <= w / 50 }
                fun colBlack(x: Int): Boolean { b.getPixels(colm, 0, 1, x, 0, 1, h); var n = 0; for (px in colm) if (!dark(px)) n++; return n <= h / 50 }
                var top = 0
                while (top < h / 2 && rowBlack(top)) top++
                var bot = h - 1
                while (bot > h / 2 && rowBlack(bot)) bot--
                var left = 0
                while (left < w / 2 && colBlack(left)) left++
                var right = w - 1
                while (right > w / 2 && colBlack(right)) right--
                val nw = right - left + 1
                val nh = bot - top + 1
                // solo si sobra al menos un 3 % y no se pierde más de la mitad de ningún lado
                if (nw * nh < w * h * 0.97 && nw >= w / 2 && nh >= h / 2) out = android.graphics.Bitmap.createBitmap(b, left, top, nw, nh)
            }
        } catch (e: Exception) { DebugLog.err("PORTADA recorte", e) }
        trimSrc = b
        trimOut = out
        return out
    }

    // [PULIDO-2b] Mientras no haya sonado nada, el mini reproductor se compacta: sin barra de progreso ni ☆.
    @Volatile private var lastMiniIdle: Boolean? = null

    // [REC-5] punto rojo junto al título del mini reproductor mientras se graba un canal
    private val recDotHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var recDotOn = false
    private val recDotTick = object : Runnable {
        override fun run() {
            updateRecDot()
            recDotHandler.postDelayed(this, 2000L)
        }
    }

    private fun updateRecDot() {
        if (!::tvNowPlaying.isInitialized) return
        val on = LiveRecorder.running
        if (on == recDotOn) return
        recDotOn = on
        if (on) {
            val dens = resources.displayMetrics.density
            val d = android.graphics.drawable.GradientDrawable()
            d.shape = android.graphics.drawable.GradientDrawable.OVAL
            d.setColor(0xFFE53935.toInt())
            d.setSize((10 * dens).toInt(), (10 * dens).toInt())
            tvNowPlaying.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
            tvNowPlaying.compoundDrawablePadding = (6 * dens).toInt()
        } else {
            tvNowPlaying.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
        }
    }

    private fun updateMiniCompact() {
        val idle = playingItem == null && !linkOnTv && !localActive
        if (lastMiniIdle == idle) return
        lastMiniIdle = idle
        runOnUiThread {
            val v = if (idle) View.GONE else View.VISIBLE
            seekBar.visibility = v
            btnNowFav.visibility = v
        }
    }

    private fun pickSort() {
        val all = Sort.values()
        AlertDialog.Builder(this)
            .setTitle("Ordenar por")
            .setSingleChoiceItems(
                all.map { it.label.removePrefix("↕ ") }.toTypedArray(), sortMode.ordinal
            ) { d, which ->
                sortMode = all[which]
                getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("sort", sortMode.ordinal).apply()
                applyFilters()
                d.dismiss()
            }
            .show()
    }

    /** Rellena las opciones de la hoja "Más" y del menú de audio ⋮ ([MAS-AUDIO-1]: ids 1, 5, 6, 7, 8, 9 y 28 se muestran en el ⋮, no en Más). */
    private fun fillMainMenu(menu: Menu) {
        menu.add(0, 1, 0, "Ordenar: " + sortMode.label.removePrefix("↕ "))
        menu.add(0, 2, 1, when {
            dupIds.isEmpty() -> "Duplicados: ninguno"
            Store.hideDups -> "Mostrar duplicados (${dupIds.size})"
            else -> "Ocultar duplicados (${dupIds.size})"
        })
        menu.add(0, 3, 2, if (outPhone) "Salida: Teléfono" else "Salida: TV")
        menu.add(0, 4, 3, "Listas de reproducción")   // [LISTA-NOMBRE-1]
        if (showingMusic) {
            menu.add(0, 5, 4, "Filtrar por artista")
            menu.add(0, 6, 5, "Filtrar por álbum")
        }
        menu.add(0, 7, 6, sleepLabel())
        menu.add(0, 8, 7, "Velocidad: " + speedShort() + " (teléfono)")
        menu.add(0, 9, 8, "Ecualizador (teléfono)")
        if (showingMusic) menu.add(0, 28, 8, "Volumen extra: " + gainLabel())   // [VOLUMEN-1] [PULIDO-MAS-1] sin emoji: la hoja Más ya pone su icono
        menu.add(0, 10, 9, "Elegir TV")
        menu.add(0, 40, 9, "Duplicar pantalla: " + (if (ScreenMirror.active) "Activada" else "Apagada"))   // [ESPEJO-1]
        menu.add(0, 41, 9, "Calidad al duplicar: " + ScreenMirror.qualityLabel(this))   // [ESPEJO-1]
        menu.add(0, 48, 9, "Llenar la TV al duplicar: " + ScreenMirror.fillLabel(this))   // [ESPEJO-LLENAR-1]
        menu.add(0, 42, 9, "Fotos a la TV")   // [FOTOS-TV-1a]
        menu.add(0, 47, 9, "Ver fotos")   // [FOTOS-APP-1]
        menu.add(0, 49, 9, "Últimos envíos a la TV")   // [ENVIOS-TV-1]
        menu.add(0, 50, 9, "Modo fiesta")   // [FIESTA-27a]
        menu.add(0, 12, 10, "Modo: " + themeLabel())
        menu.add(0, 13, 11, "Color: " + accentNames[savedAccent()])
        if (Build.VERSION.SDK_INT >= 30) {
            menu.add(0, 14, 11, if (useTrash()) "Eliminado: a la papelera" else "Eliminado: permanente")
        }
        menu.add(0, 15, 11, "Reproducir enlace…")   // [Etapa 13-A]
        menu.add(0, 25, 11, "Enlace → MP3 / descargar…")   // [VIDEO-MP3-1b]
        menu.add(0, 16, 11, "Listas M3U (canales)…")   // [Etapa 13-B]
        menu.add(0, 17, 11, "Respaldo (exportar/importar)…")   // [Respaldo JSON]
        menu.add(0, 18, 11, "Carpetas…")   // [UI-5]
        menu.add(0, 19, 11, "Modo incógnito: " + (if (Store.incognito) "Activado" else "Desactivado"))   // [INCOG-1]
        if (!showingMusic) menu.add(0, 20, 11, "No vistos: " + (if (onlyUnseen) "Solo no vistos" else "Todos"))   // [NOVISTOS-1]
        if (!showingMusic) menu.add(0, 29, 11, "Videos en cuadrícula: " + (if (RowStyle.grid(this)) "Activada" else "Apagada"))   // [VIDEO-GRID-1]
        menu.add(0, 21, 11, "Lo más visto")   // [TOP-1]
        menu.add(0, 26, 11, "Tu resumen")   // [RESUMEN-1]
        menu.add(0, 32, 11, "Recién añadidas")   // [LISTAS-INT-1]
        menu.add(0, 33, 11, "Nunca reproducidas")   // [LISTAS-INT-1]
        menu.add(0, 22, 11, "Favoritos: " + allItems.count { Store.isFav(it) })   // [TABS-1]
        menu.add(0, 23, 11, "Continuar: " + allItems.count { Store.resumeAt(it) >= 10 })   // [TABS-1]
        menu.add(0, 31, 11, "Re-escanear biblioteca")   // [ORG-1] antes en Ajustes › Biblioteca
        val nCams = Cameras.count(this)   // [CAMARAS-1]
        menu.add(0, 34, 11, if (nCams > 0) "Cámaras: $nCams" else "Cámaras")   // [CAMARAS-1]
        menu.add(0, 35, 11, "Añadir cámara")   // [CAMARAS-1]
        menu.add(0, 37, 11, "Mis equipos")   // [FTP-3]
        menu.add(0, 36, 11, "Compartir con PC")   // [FTP-1]
        menu.add(0, 38, 11, "Navegador")   // [NAV-1]
        menu.add(0, 39, 11, "Navegación privada")   // [NAV-1]
        menu.add(0, 43, 11, "Podcasts")   // [PODCASTS-1a]
        menu.add(0, 44, 11, "Añadir podcast")   // [PODCASTS-1a]
        menu.add(0, 45, 11, "Radio")   // [RADIO-1a]
        menu.add(0, 46, 11, "Mis radios")   // [RADIO-1b]
        menu.add(0, 11, 12, "Mis redes y contacto")
    }

    /** [BIENVENIDA-1] Primer arranque guiado: solo en una instalación NUEVA (no al actualizar) y una sola vez.
     *  La marca vive en sus propias preferencias (`castv_welcome`), fuera de los respaldos. */
    private fun maybeWelcome() {
        if (isFinishing || isDestroyed) return
        val sp = getSharedPreferences("castv_welcome", MODE_PRIVATE)
        if (sp.getBoolean("seen", false)) return
        sp.edit().putBoolean("seen", true).apply()
        val fresh = try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            Math.abs(pi.lastUpdateTime - pi.firstInstallTime) < 10_000L
        } catch (e: Exception) { false }
        if (fresh) StartGuide.show(this, 0)   // [ORG-1] la guía vive en StartGuide.kt
    }

    /** Ejecuta la acción de una opción del menú principal por su id. */
    /** [MAS-VOLVER-2] true solo mientras `runMenuAction` corre desde una fila de «Más»: las funciones que abren un diálogo
     *  lo leen al entrar (`moreBack()`) y, si se cierra con Atrás, Cancelar o Cerrar, se reabre «Más» (como MAS-VOLVER-1). */
    private var fromMore = false
    private fun reopenMore() { window.decorView.post { if (!isFinishing && !isDestroyed) showMoreSheet() } }
    private fun moreBack(): (() -> Unit)? {
        val f: () -> Unit = { reopenMore() }
        return if (fromMore) f else null
    }

    private fun runMenuAction(id: Int) {
        when (id) {
            1 -> pickSort()
            2 -> if (dupIds.isNotEmpty()) {
                Store.hideDups = !Store.hideDups
                applyFilters()
            }
            3 -> btnOutput.performClick()
            4 -> showPlaylists()
            5 -> pickArtist()
            6 -> pickAlbum()
            7 -> pickSleepTimer()
            8 -> pickSpeed()
            9 -> showEqualizer()
            10 -> pickTv()
            40 -> toggleMirror()   // [ESPEJO-1]
            41 -> {   // [ESPEJO-1]
                ScreenMirror.cycleQuality(this)
                toast("Calidad al duplicar: " + ScreenMirror.qualityLabel(this) + (if (ScreenMirror.active) " (se aplica al duplicar de nuevo)" else ""))
            }
            48 -> {   // [ESPEJO-LLENAR-1] [ESPEJO-LLENAR-2] No › Centro 16:9 › Automático
                val m = ScreenMirror.cycleFill(this)
                toast(when (m) {
                    1 -> "Llenar la TV: centro 16:9 (en horizontal recorta el centro de la pantalla)"
                    2 -> "Llenar la TV: automático (en horizontal busca el video y lo ajusta a la TV)"
                    else -> "Llenar la TV: no"
                } + (if (ScreenMirror.active) " · se aplica al duplicar de nuevo" else ""))
            }
            42 -> pickFotosTv()   // [FOTOS-TV-1a]
            47 -> pickFotosVer()   // [FOTOS-APP-1]
            49 -> showSendHistory()   // [ENVIOS-TV-1]
            50 -> showParty()   // [FIESTA-27a]
            11 -> showSocials()
            12 -> pickTheme()
            13 -> pickAccent()
            14 -> toggleTrash()
            15 -> askLinkAndPlay()
            25 -> askLinkToMp3()   // [VIDEO-MP3-1b]
            16 -> {
                val open = { startActivityForResult(Intent(this, M3uActivity::class.java), reqM3u) }
                if (ParentalPin.guardsChannels(this)) {   // [PARENTAL-2]
                    ParentalPin.ask(this, "PIN para abrir Canales") { open() }
                } else {
                    open()
                }
            }
            17 -> showBackupMenu()
            18 -> pickFolder()   // [UI-5]
            19 -> {   // [INCOG-1]
                Store.incognito = !Store.incognito
                toast(if (Store.incognito) "🕵️‍♂️ Incógnito activado: no se guardan reproducciones, puntos de reanudación, historial de enlaces ni «visto»"
                      else "🕵️‍♂️ Incógnito desactivado")
                updateIncogBadge()   // [INCOG-2]
            }
            21 -> showTop()   // [TOP-1]
            32 -> showSmartList(true)    // [LISTAS-INT-1]
            33 -> showSmartList(false)   // [LISTAS-INT-1]
            26 -> showSummary()   // [RESUMEN-1]
            22 -> { groupReturn = null; viewMode = ViewMode.FAVS; applyFilters() }   // [TABS-1]
            23 -> { groupReturn = null; viewMode = ViewMode.RESUME; applyFilters() }   // [TABS-1]
            28 -> cycleGain()   // [VOLUMEN-1]
            34 -> startActivity(Intent(this, CamerasActivity::class.java))   // [CAMARAS-1]
            35 -> startActivity(Intent(this, CamerasActivity::class.java).putExtra("add", true))   // [CAMARAS-1]
            36 -> startActivity(Intent(this, FtpActivity::class.java))   // [FTP-1]
            37 -> startActivity(Intent(this, DevicesActivity::class.java))   // [FTP-3]
            38 -> startActivity(Intent(this, BrowserActivity::class.java))   // [NAV-1]
            39 -> startActivity(Intent(this, BrowserActivity::class.java).putExtra("private", true))   // [NAV-1]
            43 -> Podcasts.show(this, false, onBack = moreBack()) { u, t -> podcastPlay(u, t) }   // [PODCASTS-1a] [MAS-VOLVER-2]
            44 -> Podcasts.show(this, true, onBack = moreBack()) { u, t -> podcastPlay(u, t) }   // [PODCASTS-1a] [MAS-VOLVER-2]
            45 -> Radio.show(this, false, onBack = moreBack()) { u, t -> radioPlay(u, t) }   // [RADIO-1a] [MAS-VOLVER-2]
            46 -> Radio.show(this, true, onBack = moreBack()) { u, t -> radioPlay(u, t) }   // [RADIO-1b] [MAS-VOLVER-2]
            29 -> {   // [VIDEO-GRID-1]
                val on = !RowStyle.grid(this)
                RowStyle.setGrid(this, on)
                toast(if (on) "▦ Videos en cuadrícula" else "☰ Videos en lista")
                if (!showingMusic) applyFilters()
            }
            31 -> {   // [ORG-1] antes en Ajustes › Biblioteca › «Re-escanear ahora»
                toast("🔄 Actualizando la biblioteca…")
                loadMedia(showingMusic)
            }
            20 -> {   // [NOVISTOS-1]
                if (showingMusic) toast("«No vistos» solo sirve en videos")
                else { onlyUnseen = !onlyUnseen; applyFilters() }
            }
        }
    }

    /** [MAS-AUDIO-1] Menú del ⋮ de arriba: todo lo que tiene que ver con el audio (orden, filtros, ecualizador,
     *  volumen extra, velocidad y temporizador). Cada fila llama a la misma acción que antes tenía Más (`runMenuAction`). */
    private fun showAudioMenu() {
        val ids = ArrayList<Int>()
        val rows = ArrayList<Pair<Int, String>>()
        fun add(id: Int, icon: Int, text: String) { ids.add(id); rows.add(icon to text) }
        add(1, R.drawable.ic_mas_sort, "Ordenar: " + sortMode.label.removePrefix("↕ "))
        if (showingMusic) {
            add(5, R.drawable.ic_mas_person, "Filtrar por artista")
            add(6, R.drawable.ic_mas_album, "Filtrar por álbum")
        }
        add(9, R.drawable.ic_mas_eq, "Ecualizador (teléfono)")
        if (showingMusic) add(28, R.drawable.ic_vol_on, "Volumen extra: " + gainLabel())
        add(8, R.drawable.ic_mas_speed, "Velocidad: " + speedShort() + " (teléfono)")
        add(7, R.drawable.ic_mas_timer, sleepLabel())
        val bld = AlertDialog.Builder(this)
        val ic = bld.context
        bld
            .setTitle("Audio")
            .setItems(Array<CharSequence>(rows.size) { CastvIcons.item(ic, rows[it].first, rows[it].second) }) { _, which ->
                runMenuAction(ids[which])
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    // ------------------------------------------- Hoja "Más" [UI-1]

    private fun showMoreSheet() {
        fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

        // Lee las opciones de un menú auxiliar (sin mostrarlo) para no duplicar textos.
        val aux = PopupMenu(this, navMore)
        fillMainMenu(aux.menu)
        val titles = LinkedHashMap<Int, String>()
        for (i in 0 until aux.menu.size()) {
            val mi = aux.menu.getItem(i)
            titles[mi.itemId] = mi.title?.toString() ?: ""
        }

        val groups = ArrayList<Pair<String, List<Int>>>()
        // [ORG-1] Más = lo que haces ahora (acciones y vistas); lo que se configura una vez vive en Ajustes.
        // [UI-MAS-1] Primero lo más nuevo (Internet y equipos), «Biblioteca» partida en «Ver» y «Organizar»;
        // cada grupo se pliega tocando su título y la hoja tiene buscador. Ninguna opción está en dos grupos (R16).
        groups.add("Internet y equipos" to listOf(38, 39, 34, 37, 36, 45, 46, 43))   // [MAS-10] por uso; 35 y 44 (Añadir) viven dentro de Cámaras y Podcasts
        groups.add("Ver" to listOf(22, 23, 32, 33, 21, 26))   // [TABS-1] [LISTAS-INT-1] [TOP-1] [RESUMEN-1]
        groups.add("Reproducir y TV" to listOf(15, 25, 10, 3, 40, 41, 48, 42, 47, 49, 50, 19))   // [ESPEJO-1] 40 y 41 (pareja, R16) · [FOTOS-TV-1a] 42 · [ESPEJO-LLENAR-1] 48 (con 48 el grupo sigue en número par)
        // [MAS-AUDIO-1] «Reproductor» (7, 8, 9, 28) pasó al ⋮ de arriba; 19 (incógnito) quedó en «Reproducir y TV»
        groups.add("Organizar" to listOf(4, 18, 20, 29, 2, 31))   // [VIDEO-GRID-1] 29 · [ORG-1] 31 · [MAS-AUDIO-1] 1, 5 y 6 pasaron al ⋮
        // [MAS-10] sin nada que mostrar, la entrada no sale (el id sigue en su grupo y vuelve solo)
        if (allItems.none { Store.isFav(it) }) titles.remove(22)
        if (allItems.none { Store.resumeAt(it) >= 10 }) titles.remove(23)
        if (dupIds.isEmpty()) titles.remove(2)
        val known = groups.flatMap { it.second }.toSet()
        val inSettings = setOf(11, 12, 13, 14, 16, 17, 1, 5, 6, 7, 8, 9, 28, 35, 44)   // [UI-1b] viven en Ajustes · [MAS-AUDIO-1] 1, 5, 6, 7, 8, 9 y 28 viven en el ⋮
        val extra = titles.keys.filter { it !in known && it !in inSettings }.sorted()
        if (extra.isNotEmpty()) groups.add("Más" to extra)

        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val r = dp(20).toFloat()
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(20))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Themes.color(this@MainActivity, R.attr.castvSheetBg))   // [TEMAS-2] [FONDO-PANEL-1]
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val sel = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)

        // [UI-MAS-1] Qué grupos están abiertos se recuerda en sus propias preferencias (`castv_more`, fuera de los respaldos).
        val sp = getSharedPreferences("castv_more", MODE_PRIVATE)
        // [UI-MAS-2] Las funciones nuevas llevan la marca «NUEVO» las 3 primeras veces que se abre Más.
        val newIds = setOf(34, 35, 36, 37, 38, 39, 40, 42, 43, 44, 45, 46, 47, 49, 50)   // Cámaras, Añadir cámara, Compartir con PC, Mis equipos, Navegador, Navegación privada
        val opens = sp.getInt("opens", 0)
        if (opens < 3) sp.edit().putInt("opens", opens + 1).apply()
        val showNew = opens < 3
        val content = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun norm(t: String): String =
            java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

        var render: (String) -> Unit = { _ -> }
        render = { query: String ->
            content.removeAllViews()
            val q = norm(query.trim())
            val filtering = q.isNotEmpty()
            var any = false
            for ((name, ids) in groups) {
                val shown = ids.filter { titles.containsKey(it) && (!filtering || norm(titles[it] ?: "").contains(q)) }
                if (shown.isEmpty()) continue
                any = true
                val isOpen = sp.getBoolean("open_" + name, name != "Organizar")
                val head = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(28), dp(16), dp(24), dp(6))   // [MAS-CLAUDE-1]
                    if (!filtering) {
                        setBackgroundResource(sel.resourceId)
                        setOnClickListener {
                            sp.edit().putBoolean("open_" + name, !isOpen).apply()
                            render(query)
                        }
                    }
                }
                head.addView(TextView(this).apply {
                    text = if (!filtering && !isOpen) name + " · " + shown.size else name
                    textSize = Tipo.SECUNDARIO
                    setTextColor(col(R.color.vlc_muted))   // [MAS-CLAUDE-1] título gris, como en Claude
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (!filtering) {
                    head.addView(TextView(this).apply {
                        text = if (isOpen) "▾" else "▸"
                        textSize = Tipo.SECUNDARIO
                        setTextColor(col(R.color.vlc_muted))
                    })
                }
                content.addView(head)
                if (!filtering && !isOpen) continue
                // [MAS-CLAUDE-1] Una tarjeta redondeada por grupo, una opción por fila y línea fina entre filas.
                // El relleno sigue siendo translúcido (R14): mismo tono que el buscador.
                val card = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    background = Tarjeta.fondo(this@MainActivity)   // [TARJETA-1] receta única
                    clipToOutline = true
                }
                run {
                    for ((idx, id) in shown.withIndex()) {
                        if (idx > 0) {
                            card.addView(View(this).apply {
                                setBackgroundColor((col(R.color.vlc_muted) and 0x00FFFFFF) or 0x33000000)
                            }, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(56) })
                        }
                        // [MAS-1] Fila con icono propio, título y estado en texto gris pequeño debajo.
                        val full = (titles[id] ?: "").removePrefix("📁 ")
                        val cut = full.indexOf(": ")
                        val label = if (cut > 0) full.substring(0, cut) else full
                        val state = if (cut > 0) full.substring(cut + 2) else ""
                val iconRes = when (id) {
                    1 -> R.drawable.ic_mas_sort
                    2 -> R.drawable.ic_mas_copy
                    3 -> if (outPhone) R.drawable.ic_phone else R.drawable.ic_tv
                    4 -> R.drawable.ic_mas_list
                    5 -> R.drawable.ic_mas_person
                    6 -> R.drawable.ic_mas_album
                    7 -> R.drawable.ic_mas_timer
                    8 -> R.drawable.ic_mas_speed
                    9 -> R.drawable.ic_mas_eq
                    10 -> R.drawable.ic_tv
                    40 -> R.drawable.ic_mas_mirror   // [ESPEJO-1]
                    41 -> R.drawable.ic_mas_eq   // [ESPEJO-1]
                    48 -> R.drawable.ic_tv   // [ESPEJO-LLENAR-1]
                    42 -> R.drawable.ic_mas_album   // [FOTOS-TV-1a]
                    47 -> R.drawable.ic_mas_folder   // [FOTOS-APP-1]
                    49 -> R.drawable.ic_mas_refresh   // [ENVIOS-TV-1]
                    50 -> R.drawable.ic_nav_audio   // [FIESTA-27a]
                    15 -> R.drawable.ic_mas_link
                    25 -> R.drawable.ic_vp_mp3   // [VIDEO-MP3-1b]
                    18 -> R.drawable.ic_mas_folder
                    19 -> R.drawable.ic_mas_incognito   // [ICONOS-MAS-1]
                    20 -> R.drawable.ic_mn_visibility   // [ICONOS-MAS-1] No vistos
                    21 -> R.drawable.ic_mas_trending   // [TOP-1] [ICONOS-MAS-1]
                    32 -> R.drawable.ic_mas_timer   // [LISTAS-INT-1]
                    33 -> R.drawable.ic_mn_visibility   // [LISTAS-INT-1]
                    28 -> R.drawable.ic_vol_on   // [VOLUMEN-1]
                    29 -> R.drawable.ic_mas_album   // [VIDEO-GRID-1]
                    31 -> R.drawable.ic_mas_refresh   // [ORG-1] Re-escanear biblioteca
                    34 -> R.drawable.ic_mas_camera    // [CAMARAS-1]
                    35 -> R.drawable.ic_mas_cam_add   // [CAMARAS-1]
                    36 -> R.drawable.ic_mas_folder   // [FTP-1]
                    37 -> R.drawable.ic_phone   // [FTP-3]
                    38 -> R.drawable.ic_mas_globe   // [NAV-1]
                    39 -> R.drawable.ic_mas_incognito   // [NAV-1]
                    43 -> R.drawable.ic_vol_on   // [PODCASTS-1a]
                    44 -> R.drawable.ic_mas_link   // [PODCASTS-1a]
                    45 -> R.drawable.ic_mas_eq   // [RADIO-1a]
                    46 -> R.drawable.ic_mas_list   // [RADIO-1b]
                    26 -> R.drawable.ic_mas_chart   // [RESUMEN-1] [ICONOS-MAS-1]
                    22 -> R.drawable.ic_vp_star   // [TABS-1]
                    23 -> R.drawable.ic_vp_play   // [TABS-1]
                    else -> R.drawable.ic_nav_more
                }
                        val row = android.widget.LinearLayout(this).apply {
                            orientation = android.widget.LinearLayout.HORIZONTAL
                            gravity = android.view.Gravity.CENTER_VERTICAL
                            minimumHeight = dp(58)
                            setPadding(dp(16), dp(8), dp(14), dp(8))   // [MENUS-2] [MAS-CLAUDE-1]
                            setBackgroundResource(sel.resourceId)
                            setOnClickListener {
                                if (id in 34..39) moreReturn = true   // [MAS-VOLVER-1] pantallas que se abren desde Más
                                sheet.dismiss()
                                fromMore = true   // [MAS-VOLVER-2]
                                try { runMenuAction(id) } finally { fromMore = false }
                            }
                        }
                        row.addView(android.widget.ImageView(this).apply {
                            setImageResource(iconRes)
                            setColorFilter(col(R.color.vlc_muted))
                            layoutParams = android.widget.LinearLayout.LayoutParams(dp(24), dp(24))
                        })
                        val texts = android.widget.LinearLayout(this).apply {
                            orientation = android.widget.LinearLayout.VERTICAL
                            layoutParams = android.widget.LinearLayout.LayoutParams(
                                0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) }   // [MENUS-2] [MAS-CLAUDE-1]
                        }
                        texts.addView(TextView(this).apply {
                            text = label
                            textSize = Tipo.FILA   // [MENUS-2] [MAS-CLAUDE-1]
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setTextColor(col(R.color.vlc_text))
                        })
                        if (state.isNotEmpty()) {
                            texts.addView(TextView(this).apply {
                                text = state
                                textSize = Tipo.METADATO   // [MENUS-2][MAS-12SP]
                                maxLines = 1
                                ellipsize = android.text.TextUtils.TruncateAt.END
                                setTextColor(col(R.color.vlc_muted))
                            })
                        }
                        row.addView(texts)
                        if (showNew && id in newIds) {   // [UI-MAS-2] relleno de acento y letra oscura, 11 sp
                            row.addView(TextView(this).apply {
                                text = "NUEVO"
                                textSize = Tipo.METADATO
                                setTypeface(null, android.graphics.Typeface.BOLD)
                                setTextColor(0xFF111111.toInt())
                                setPadding(dp(6), dp(2), dp(6), dp(2))
                                background = android.graphics.drawable.GradientDrawable().apply {
                                    setColor(accentColor())
                                    cornerRadius = dp(8).toFloat()
                                }
                            })
                        }
                        card.addView(row, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))   // [MAS-CLAUDE-1]
                    }
                }
                content.addView(card, android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), 0, dp(16), dp(2)) })
            }
            // [MAS-AJUSTES-1] «Ajustes» casi al final, en su propia tarjeta [MAS-AUDIO-1] (mismo relleno translúcido, R14); pantalla Ajustes.
            if (!filtering || norm("Ajustes interfaz video tv respaldo red").contains(q)) {
                any = true
                val setCard = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    background = Tarjeta.fondo(this@MainActivity)   // [TARJETA-1] receta única
                    clipToOutline = true
                }
                val setRow = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minimumHeight = dp(58)
                    setPadding(dp(16), dp(8), dp(14), dp(8))
                    setBackgroundResource(sel.resourceId)
                    setOnClickListener {
                        moreReturn = true   // [MAS-VOLVER-1]
                        sheet.dismiss()
                        startActivityForResult(Intent(this@MainActivity, SettingsActivity::class.java), reqSettings)
                    }
                }
                setRow.addView(android.widget.ImageView(this).apply {
                    setImageResource(R.drawable.ic_mas_settings)
                    setColorFilter(col(R.color.vlc_muted))
                    layoutParams = android.widget.LinearLayout.LayoutParams(dp(24), dp(24))
                })
                val setTexts = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.VERTICAL
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) }
                }
                setTexts.addView(TextView(this).apply {
                    text = "Ajustes"
                    textSize = Tipo.FILA
                    setTextColor(col(R.color.vlc_text))
                })
                setTexts.addView(TextView(this).apply {
                    text = "Interfaz, video, TV, respaldo y más"
                    textSize = Tipo.METADATO
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(col(R.color.vlc_muted))
                })
                setRow.addView(setTexts)
                setCard.addView(setRow, android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                content.addView(setCard, android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(14), dp(16), dp(4)) })
            }
            if (!any) {
                content.addView(TextView(this).apply {
                    text = "No hay opciones con «" + query.trim() + "»"
                    textSize = Tipo.SECUNDARIO
                    setTextColor(col(R.color.vlc_muted))
                    setPadding(dp(20), dp(16), dp(20), dp(8))
                })
            }
        }

        // [UI-MAS-1] Buscador: relleno translúcido (R14), icono y sin teclado al abrir.
        val search = android.widget.EditText(this).apply {
            hint = "Buscar opción…"
            textSize = Tipo.SECUNDARIO
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setTextColor(col(R.color.vlc_text))
            setHintTextColor(col(R.color.vlc_muted))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(col(R.color.vlc_muted))
            compoundDrawablePadding = dp(8)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor((col(R.color.vlc_muted) and 0x00FFFFFF) or 0x26000000)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
            })
            setOnEditorActionListener { v, _, _ ->
                val imm = this@MainActivity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                true
            }
        }
        root.addView(search, android.widget.LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(2), dp(16), dp(4)) })
        root.addView(content)
        render("")

        val scroll = androidx.core.widget.NestedScrollView(this)
        scroll.addView(root)
        sheet.setContentView(scroll)
        (scroll.parent as? View)?.setBackgroundColor(0)   // deja ver las esquinas redondeadas
        sheet.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        sheet.setOnShowListener {
            sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        sheet.show()
    }

    // ------------------------------------------- [TOP-1] Lo más visto

    /** [TOP-1] Más › «Lo más visto»: los 10 de música y los 10 de video del teléfono con más reproducciones
     *  (`castv_stats`). Los canales no se cuentan. Tocar uno lo reproduce. */
    private fun showTop() {
        val back = moreBack()   // [MAS-VOLVER-2]
        toast("Buscando lo más visto…")
        thread {
            val hide = hiddenFolderSet()
            fun top(all: List<MediaItem>): List<MediaItem> = all
                .filter { it.folder !in hide && Store.playCount(it) > 0 }
                .distinctBy { Store.key(it) }
                .sortedWith(compareByDescending<MediaItem> { Store.playCount(it) }.thenByDescending { Store.watchSec(it) })
                .take(10)
            val m = try { top(MediaScanner.scanMusic(this)) } catch (e: Exception) { emptyList() }
            val v = try { top(MediaScanner.scanVideos(this)) } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (m.isEmpty() && v.isEmpty()) {
                    toast("Aún no hay reproducciones guardadas (en incógnito no se cuentan)")
                } else {
                    val startMusic = if (showingMusic) (m.isNotEmpty() || v.isEmpty()) else v.isEmpty()
                    showTopDialog(startMusic, m, v, back)
                }
            }
        }
    }

    // ------------------------------------------- [LISTAS-INT-1] Listas inteligentes

    /** [LISTAS-INT-1] Más › «Recién añadidas» (últimos 30 días, lo más nuevo primero) y «Nunca reproducidas»
     *  (sin ninguna reproducción guardada, las más nuevas primero). Usa lo que ya está cargado en la pestaña actual
     *  (música o video); no escanea de nuevo ni guarda nada. Tocar una la reproduce; «Reproducir todo» pone la lista en cola. */
    private fun showSmartList(recent: Boolean) {
        val back = moreBack()   // [MAS-VOLVER-2]
        val hide = hiddenFolderSet()
        val base = allItems.filter { it.folder !in hide }.distinctBy { Store.key(it) }
        val limit = System.currentTimeMillis() / 1000L - 30L * 86400L
        val found = (if (recent) base.filter { it.dateAdded >= limit } else base.filter { Store.playCount(it) <= 0 })
            .sortedByDescending { it.dateAdded }
        val kind = if (showingMusic) "canciones" else "videos"
        val title = if (recent) "Recién añadidas" else "Nunca reproducidas"
        if (found.isEmpty()) {
            toast(if (recent) "No hay $kind añadidos en los últimos 30 días" else "Ya reproduciste todos tus $kind")
            return
        }
        val shown = found.take(100)
        val titles = shown.mapIndexed { i, p -> "${i + 1}. ${topTitle(p)}" }
        val details = shown.map { p ->
            val d = if (p.dateAdded > 0) java.text.SimpleDateFormat("d MMM", java.util.Locale("es")).format(java.util.Date(p.dateAdded * 1000L)) else ""
            val t = if (p.durationSec > 0) fmt(p.durationSec) else ""
            listOf(if (showingMusic) p.artist else "", t, d).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val ad = object : android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_2, android.R.id.text1, titles) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<android.widget.TextView>(android.R.id.text1)?.apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                row.findViewById<android.widget.TextView>(android.R.id.text2)?.apply {
                    text = details[position]
                    alpha = 0.7f
                }
                return row
            }
        }
        val go = { idx: Int ->
            playlist = ArrayList(shown)
            playIndex = idx
            playingFromQueue = false
            if (outPhone) startPlayback(shown[idx], 0) else TvElegir.antesDeEnviar(this) { startPlayback(shown[idx], 0, true) }
        }
        AlertDialog.Builder(this)
            .setTitle(title + " · " + (if (found.size == 1) "1" else "${found.size}"))
            .setAdapter(ad) { _, idx -> go(idx) }
            .setPositiveButton("Reproducir todo") { _, _ -> go(0) }
            .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }   // [MAS-VOLVER-2]
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    // ------------------------------------------- [RESUMEN-1] Tu resumen

    /** [RESUMEN-1] Más › «Tu resumen»: lo escuchado y visto, el artista y el canal más abiertos y la racha de días.
     *  Lee `castv_stats` y `castv_top` sin cambiar lo guardado. El tiempo de música es un estimado (reproducciones × duración). */
    private fun showSummary() {
        val back = moreBack()   // [MAS-VOLVER-2]
        toast("Armando tu resumen…")
        thread {
            val hide = hiddenFolderSet()
            fun uniq(all: List<MediaItem>): List<MediaItem> = all.filter { it.folder !in hide }.distinctBy { Store.key(it) }
            val m = try { uniq(MediaScanner.scanMusic(this)) } catch (e: Exception) { emptyList() }
            val v = try { uniq(MediaScanner.scanVideos(this)) } catch (e: Exception) { emptyList() }
            fun dur(sec: Long): String {
                val h = sec / 3600
                val mi = (sec % 3600) / 60
                return if (h > 0) "$h h $mi min" else "$mi min"
            }
            val mp = m.filter { Store.playCount(it) > 0 }
            val mPlays = mp.sumOf { Store.playCount(it) }
            val mSec = mp.sumOf { Store.playCount(it).toLong() * it.durationSec.toLong() }
            val topArtist = mp.filter { it.artist.isNotBlank() }.groupBy { it.artist }
                .mapValues { e -> e.value.sumOf { Store.playCount(it) } }.maxByOrNull { it.value }
            val vp = v.filter { Store.playCount(it) > 0 || Store.watchSec(it) > 0 }
            val vSec = vp.sumOf { Store.watchSec(it).toLong() }
            val topVideo = vp.maxByOrNull { Store.watchSec(it) }?.takeIf { Store.watchSec(it) > 0 }
            val chTotal = Store.chViews().values.sum()
            val topCh = Store.topChannels(1, 1).firstOrNull()
            val days = Store.activeDays()
            val today = Store.today()
            val week = (0..6).count { (today - it) in days }
            val streak = Store.streakDays()
            // [MES-1] lo más reproducido este mes (solo cuenta desde que se activó el registro)
            val mMonth = m.map { it to Store.monthPlays(it) }.filter { it.second > 0 }.sortedByDescending { it.second }
            val vMonth = v.map { it to Store.monthPlays(it) }.filter { it.second > 0 }.sortedByDescending { it.second }
            val since = Store.monthSince()
            val sb = StringBuilder()
            if (mPlays > 0) {
                sb.append("🎵 Música\n• ").append(if (mPlays == 1) "1 reproducción" else "$mPlays reproducciones")
                    .append(" · ").append(if (mp.size == 1) "1 pista" else "${mp.size} pistas distintas").append("\n")
                sb.append("• ≈ ${dur(mSec)} escuchados (estimado)\n")
                topArtist?.let { sb.append("• Artista más escuchado: ${it.key} (${it.value}×)\n") }
                sb.append("\n")
            }
            if (vp.isNotEmpty()) {
                sb.append("🎬 Videos\n• ${if (vp.size == 1) "1 video visto" else "${vp.size} videos vistos"} · ${dur(vSec)} en total\n")
                topVideo?.let { sb.append("• Más visto: ${prettyTitle(it)}\n") }
                sb.append("\n")
            }
            if (chTotal > 0) {
                sb.append("📺 Canales\n• ${if (chTotal == 1) "1 apertura" else "$chTotal aperturas"}")
                topCh?.let { sb.append(" · más abierto: ${it.first.name} (${it.second}×)") }
                sb.append("\n\n")
            }
            if (mMonth.isNotEmpty() || vMonth.isNotEmpty()) {   // [MES-1]
                sb.append("📆 Este mes\n")
                if (mMonth.isNotEmpty()) {
                    sb.append("• Más escuchadas:\n")
                    mMonth.take(3).forEachIndexed { i, p -> sb.append("   ${i + 1}. ${prettyTitle(p.first)} (${p.second}×)\n") }
                }
                vMonth.firstOrNull()?.let { sb.append("• Video más visto: ${prettyTitle(it.first)} (${it.second}×)\n") }
                if (since > 0) sb.append("(se cuenta desde el ${java.text.SimpleDateFormat("d MMM", java.util.Locale("es")).format(java.util.Date(since))})\n")
                sb.append("\n")
            } else if (since == 0L) {
                sb.append("📆 «Más escuchadas del mes» se cuenta desde esta versión: se llena con el uso.\n\n")
            }
            if (streak > 0) sb.append("📅 Racha: $streak ${if (streak == 1) "día" else "días"} seguidos · activo $week de los últimos 7 días")
            else sb.append("📅 La racha se cuenta desde esta versión: usa la app hoy y mañana la verás.")
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (mPlays == 0 && vp.isEmpty() && chTotal == 0 && streak == 0) {
                    toast("Aún no hay datos para tu resumen (en incógnito no se cuentan)")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle(CastvIcons.emoji(this@MainActivity, "📊 Tu resumen"))
                        .setMessage(sb.toString().trim())
                        .setPositiveButton("Cerrar") { _, _ -> back?.invoke() }   // [MAS-VOLVER-2]
                        .setNeutralButton("Lo más visto") { _, _ -> showTop() }
                        .setOnCancelListener { back?.invoke() }
                        .show()
                }
            }
        }
    }

    /** [VENT-1] Título para «Lo más escuchado/visto»: sin «(Official Video)», «1080p», «_1» ni guiones bajos sueltos. Solo para mostrar. */
    private fun topTitle(p: MediaItem): String {
        var t = prettyTitle(p)
        t = t.replace(Regex("\\s*[\\(\\[](official|video oficial)[^\\)\\]]*[\\)\\]]", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("\\b(2160p|1440p|1080p|720p|480p|4k)\\b", RegexOption.IGNORE_CASE), "")
        t = t.replace(Regex("_\\d{1,2}$"), "")
        t = t.replace('_', ' ')
        t = t.replace(Regex("\\s{2,}"), " ").trim().trimEnd('-', ' ')
        return t.ifEmpty { prettyTitle(p) }
    }

    private fun showTopDialog(music: Boolean, m: List<MediaItem>, v: List<MediaItem>, back: (() -> Unit)? = null) {
        // [VENT-1] título limpio solo para mostrar; la misma canción con «_1», «_2»… se suma en una fila;
        // el conteo va en la misma línea («19 ×»); filas de hasta 2 líneas con «…»
        val raw = if (music) m else v
        val groups = LinkedHashMap<String, ArrayList<MediaItem>>()
        raw.forEach { p -> groups.getOrPut(topTitle(p).lowercase()) { ArrayList() }.add(p) }
        val merged = groups.values.sortedByDescending { g -> g.sumOf { Store.playCount(it) } }
        val list = merged.map { it[0] }
        // [TOP-FILAS-1] título arriba y, debajo en pequeño, las veces y el tiempo
        val titles = merged.mapIndexed { i, g -> "${i + 1}. ${topTitle(g[0])}" }
        val details = merged.map { g ->
            val n = g.sumOf { Store.playCount(it) }
            val w = g.sumOf { Store.watchSec(it) }
            (if (n == 1) "1 vez" else "$n veces") + (if (w > 0) " · ${fmt(w)}" else "")
        }
        val ad = object : android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_2, android.R.id.text1, titles) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                val row = super.getView(position, convertView, parent)
                row.findViewById<android.widget.TextView>(android.R.id.text1)?.apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                row.findViewById<android.widget.TextView>(android.R.id.text2)?.apply {
                    text = details[position]
                    alpha = 0.7f
                }
                return row
            }
        }
        val b = AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, if (music) "🎵 Lo más escuchado" else "🎬 Lo más visto"))
            .setAdapter(ad) { _, idx ->
                playlist = ArrayList(list)
                playIndex = idx
                playingFromQueue = false
                if (outPhone) startPlayback(list[idx], 0) else TvElegir.antesDeEnviar(this) { startPlayback(list[idx], 0, true) }
            }
            .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }   // [MAS-VOLVER-2]
            .setOnCancelListener { back?.invoke() }
        val other = if (music) v else m
        if (other.isNotEmpty()) b.setNeutralButton(if (music) "🎬 Videos" else "🎵 Música") { _, _ -> showTopDialog(!music, m, v, back) }
        b.show()
    }

    // ------------------------------------------- Respaldo (exportar / importar)

    @Suppress("DEPRECATION")
    private fun showBackupMenu() {
        Hojas.menu(this, "Respaldo", listOf(   // [INTERFAZ-e1]
            "⬆ Exportar respaldo" to "Guarda tus datos en un archivo",
            "⬇ Importar respaldo" to "Recupera tus datos desde un archivo",
            "📤 Compartir…" to "Enviarlo a otro teléfono o a la nube",
            "🕘 Restaurar copia automática…" to "Volver a una copia diaria")) { which ->
            when (which) {
                2 -> showShareMenu()        // [AUTORESPALDO-1]
                3 -> showAutoRestore()      // [AUTORESPALDO-1]
                else -> try {
                    if (which == 0) {
                        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                            .format(java.util.Date())
                        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/json")
                            .putExtra(Intent.EXTRA_TITLE, "castv_respaldo_$day.json")
                        startActivityForResult(i, reqBackupOut)
                    } else {
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*")
                        startActivityForResult(i, reqBackupIn)
                    }
                } catch (e: Exception) {
                    toast("No se pudo abrir el selector de archivos")
                }
            }
        }
    }

    private fun doExport(uri: Uri) {
        thread {
            val ok = try {
                val json = Backup.build(this)
                contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) } != null
            } catch (e: Exception) {
                DebugLog.add("RESPALDO: error al exportar: ${e.javaClass.simpleName}: ${e.message}")
                false
            }
            runOnUiThread { toast(if (ok) "✅ Respaldo guardado" else "❌ No se pudo guardar el respaldo") }
        }
    }

    /** Lee el archivo elegido (en un hilo) y pregunta antes de importarlo. */
    private fun confirmImport(uri: Uri) {
        thread {
            val text = try {
                contentResolver.openInputStream(uri)?.use { Backup.readLimited(it) }
            } catch (e: Exception) {
                DebugLog.add("RESPALDO: error al leer: ${e.javaClass.simpleName}: ${e.message}")
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text == null) toast("❌ No se pudo leer el archivo (o es demasiado grande).")
                else confirmImportText(text)
            }
        }
    }

    /** [AUTORESPALDO-1] El aviso dice si el archivo REEMPLAZA (respaldo completo) o AÑADE (parcial). */
    private fun confirmImportText(text: String) {
        val kind = Backup.describe(text)
        if (kind == null) {
            toast("❌ Este archivo no es un respaldo de CASTV.")
            return
        }
        val b = AlertDialog.Builder(this)
        if (kind == "full") {
            b.setTitle("¿Importar respaldo?")
                .setMessage("Esto REEMPLAZA tus favoritos, listas, historial de enlaces, listas M3U y ajustes actuales por los del archivo. Los puntos de reanudación, las estadísticas y el TV elegido no cambian. Si suena algo en el teléfono, se detendrá.")
                .setPositiveButton("Importar") { _, _ -> doImport(text) }
        } else {
            val what = when (kind) {
                "history" -> "el historial de enlaces y los canales vistos recientemente"
                "favs" -> "canales favoritos"
                else -> "datos parciales"
            }
            b.setTitle("¿Añadir lo recibido?")
                .setMessage("Este archivo trae solo $what. Se AÑADE a lo que ya tienes: no se borra nada y no se repite lo que ya esté. Tus listas, ajustes y demás datos no cambian.")
                .setPositiveButton("Añadir") { _, _ -> doImport(text) }
        }
        b.setNegativeButton("Cancelar", null).show()
    }

    private fun doImport(text: String) {
        thread {
            var err: String? = null
            try {
                err = Backup.restore(this, text)
            } catch (e: Exception) {
                DebugLog.add("RESPALDO: error al importar: ${e.javaClass.simpleName}: ${e.message}")
                err = "No se pudo leer el archivo."
            }
            val msg = err
            val partial = Backup.describe(text).let { it != null && it != "full" }   // [AUTORESPALDO-1]
            val note = Backup.lastNote
            runOnUiThread {
                if (msg != null) {
                    toast("❌ $msg")
                } else if (partial) {
                    Store.reload()
                    if (!isFinishing && !isDestroyed) {
                        AlertDialog.Builder(this)
                            .setTitle("✅ Listo")
                            .setMessage(note)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                } else {
                    Store.reload()
                    toast("✅ Respaldo importado")
                    recreate()   // aplica tema, color, orden y demás ajustes
                }
            }
        }
    }

    // ------------------------------------------- [AUTORESPALDO-1] Copia automática y compartir

    private fun autoBackupNow() {
        try {
            AutoBackup.runIfNeeded(applicationContext)?.let { DebugLog.add(it) }
        } catch (e: Exception) {
            DebugLog.add("RESPALDO-AUTO: error: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun showAutoRestore() {
        val copies = AutoBackup.list(this)
        if (copies.isEmpty()) {
            toast("Todavía no hay copias automáticas. Se crea una al abrir la app, una vez al día.")
            return
        }
        val labels = copies.map { "${it.day} · ${it.kb} KB" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, "🔁 Copias automáticas"))
            .setItems(labels) { _, i -> loadAutoCopy(copies[i]) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun loadAutoCopy(c: AutoBackup.Copy) {
        thread {
            val text = try { c.file.readText(Charsets.UTF_8) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text == null) toast("❌ No se pudo leer la copia") else confirmImportText(text)
            }
        }
    }

    private fun showShareMenu() {
        val bldSh = AlertDialog.Builder(this)   // [ICONOS-9]
        val icSh = bldSh.context
        bldSh
            .setTitle("📨 Compartir")
            .setItems(arrayOf<CharSequence>(
                CastvIcons.item(icSh, R.drawable.ic_mn_archive, "Respaldo completo"),
                CastvIcons.item(icSh, R.drawable.ic_mn_history, "Solo historial"),
                CastvIcons.item(icSh, R.drawable.ic_vp_star, "Solo canales favoritos"))) { _, which ->
                confirmShare(when (which) { 0 -> "full"; 1 -> "history"; else -> "favs" })
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun confirmShare(kind: String) {
        AlertDialog.Builder(this)
            .setTitle("Antes de compartir")
            .setMessage("El archivo puede traer enlaces con usuario o clave: compártelo solo con gente de confianza.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Compartir") { _, _ -> shareBackup(kind) }
            .show()
    }

    /** Arma el .json en la carpeta temporal y lo manda por la hoja de compartir de Android. */
    private fun shareBackup(kind: String) {
        thread {
            var uri: Uri? = null
            try {
                val json = if (kind == "full") Backup.build(this) else Backup.buildPart(this, kind)
                if (json != null) {
                    val dir = java.io.File(cacheDir, "share")
                    dir.mkdirs()
                    dir.listFiles()?.forEach { it.delete() }
                    val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                    val name = when (kind) {
                        "full" -> "castv_respaldo_$day.json"
                        "history" -> "castv_historial_$day.json"
                        else -> "castv_favoritos_$day.json"
                    }
                    val f = java.io.File(dir, name)
                    f.writeText(json, Charsets.UTF_8)
                    uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.shareprovider", f)
                }
            } catch (e: Exception) {
                DebugLog.add("RESPALDO: error al compartir: ${e.javaClass.simpleName}: ${e.message}")
                uri = null
            }
            val u = uri
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (u == null) {
                    toast("No hay nada para compartir")
                } else {
                    try {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("application/json")
                            .putExtra(Intent.EXTRA_STREAM, u)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        send.clipData = android.content.ClipData.newRawUri("", u)
                        startActivity(Intent.createChooser(send, "Compartir respaldo"))
                    } catch (e: Exception) {
                        toast("No se pudo abrir la hoja de compartir")
                    }
                }
            }
        }
    }

    private fun openWhatsapp() {
        val url = "https://wa.me/18094480441?text=" +
                Uri.encode("Hola Ariel, vi tu app CASTV 2.0 y está excelente!")
        openUrl(url)
    }

    private fun showSocials() {
        val items = arrayOf("Facebook", "Instagram", "TikTok", "WhatsApp: +1 (809) 448-0441")
        AlertDialog.Builder(this)
            .setTitle("Creado por Ariel De Jesus Bueno")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openUrl(FB_URL)
                    1 -> openUrl(IG_URL)
                    2 -> openUrl(TT_URL)
                    3 -> openWhatsapp()
                }
            }
            .show()
    }

    /** Letra de sección estilo VLC ("#" para números y símbolos). */
    private fun sectionLetter(name: String): String {
        val c = norm(name).firstOrNull { !it.isWhitespace() } ?: return "#"
        return if (c in 'a'..'z') c.uppercaseChar().toString() else "#"
    }

    // ------------------------------------------- [INDICE-AZ-1] Índice A–Z al desplazar
    // Al mover la lista de Pistas o Videos ordenada por nombre (40 o más archivos) sale una tira de letras en el borde derecho;
    // tocarla o arrastrarla salta a esa letra y un recuadro grande muestra cuál es. Se esconde sola 1,5 s después de parar.

    private var alphaIdx: AlphaIndex? = null
    private var alphaBubble: TextView? = null
    private var alphaFor: List<MediaItem>? = null
    private var alphaLetters: List<String> = emptyList()
    private var alphaFirst: IntArray = IntArray(0)
    private val alphaHide = Runnable { alphaIdx?.visibility = View.GONE }

    private fun alphaWanted(): Boolean =
        !groupsShown && workTool == null && (sortMode == Sort.NAME_ASC || sortMode == Sort.NAME_DESC) && currentList.size >= 40

    /** Letras que hay en la lista de ahora (en su orden) y la primera posición de cada una. */
    private fun alphaPrepare() {
        if (alphaFor === currentList) return
        val ls = ArrayList<String>()
        val first = ArrayList<Int>()
        var last = ""
        for (i in currentList.indices) {
            val l = sectionLetter(currentList[i].name)
            if (l != last) {
                last = l
                if (l !in ls) { ls.add(l); first.add(i) }
            }
        }
        alphaFor = currentList
        alphaLetters = ls
        alphaFirst = first.toIntArray()
    }

    private fun setupAlphaIndex() {
        val frame = listFiles.parent as? FrameLayout ?: return
        val d = resources.displayMetrics.density
        val idx = AlphaIndex(this)
        idx.visibility = View.GONE
        idx.textColor = col(R.color.vlc_muted)
        val lp = FrameLayout.LayoutParams((22 * d).toInt(), ViewGroup.LayoutParams.MATCH_PARENT)
        lp.gravity = android.view.Gravity.END
        lp.topMargin = (8 * d).toInt()
        lp.bottomMargin = (84 * d).toInt()
        frame.addView(idx, lp)
        val bubble = TextView(this)
        bubble.textSize = 34f
        bubble.setTypeface(null, android.graphics.Typeface.BOLD)
        bubble.gravity = android.view.Gravity.CENTER
        bubble.setTextColor(android.graphics.Color.WHITE)
        bubble.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 16 * d
            setColor(0xCC000000.toInt())
        }
        bubble.visibility = View.GONE
        val blp = FrameLayout.LayoutParams((76 * d).toInt(), (76 * d).toInt())
        blp.gravity = android.view.Gravity.CENTER
        frame.addView(bubble, blp)
        idx.onPick = { i, letter ->
            idx.removeCallbacks(alphaHide)
            val pos = alphaFirst.getOrNull(i)
            if (pos != null) listFiles.setSelectionFromTop((if (adapter.grid) pos / 2 else pos) + listFiles.headerViewsCount, 0)   // [VIDEO-GRID-1] en la cuadrícula, 2 videos por fila
            bubble.text = letter
            bubble.visibility = View.VISIBLE
        }
        idx.onRelease = {
            bubble.visibility = View.GONE
            idx.removeCallbacks(alphaHide)
            idx.postDelayed(alphaHide, 1500)
        }
        alphaIdx = idx
        alphaBubble = bubble
    }

    // ------------------------------------------- [DESLIZAR-1] Deslizar una fila para actuar
    // En la lista de Pistas o Videos (no en la cuadrícula): deslizar una fila → a la derecha la añade a la cola, ← a la izquierda
    // la marca o desmarca como favorita. Hay que pasar de 96 dp y el gesto tiene que ser claramente horizontal; la fila acompaña
    // al dedo y vuelve sola. Se apaga en Ajustes › Interfaz › «Deslizar filas». No actúa al marcar varios ni con una herramienta del Taller.

    private fun setupRowSwipe() {
        val d = resources.displayMetrics.density
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        val need = 96 * d
        var downX = 0f
        var downY = 0f
        var pos = -1
        var swiping = false
        var passed = false
        var row: View? = null
        listFiles.setOnTouchListener(View.OnTouchListener { _, ev ->
            var handled = false
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    swiping = false
                    passed = false
                    row = null
                    pos = if (RowStyle.swipe(this) && !groupsShown && !adapter.grid && !selecting && workTool == null)
                        listFiles.pointToPosition(ev.x.toInt(), ev.y.toInt()) else -1
                }
                android.view.MotionEvent.ACTION_MOVE -> if (pos >= 0) {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (!swiping && kotlin.math.abs(dx) > slop * 2 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 2f) {
                        swiping = true
                        val c = android.view.MotionEvent.obtain(ev)
                        c.action = android.view.MotionEvent.ACTION_CANCEL
                        listFiles.onTouchEvent(c)   // la lista suelta el toque para que no cuente como clic
                        c.recycle()
                        listFiles.parent?.requestDisallowInterceptTouchEvent(true)
                        row = listFiles.getChildAt(pos - listFiles.firstVisiblePosition)
                    }
                    if (swiping) {
                        row?.translationX = dx * 0.5f
                        val over = kotlin.math.abs(dx) > need
                        if (over && !passed) haptic(listFiles)
                        passed = over
                        handled = true
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> if (swiping) {
                    val dx = ev.x - downX
                    row?.animate()?.translationX(0f)?.setDuration(150)?.start()
                    if (ev.actionMasked == android.view.MotionEvent.ACTION_UP && kotlin.math.abs(dx) > need) {
                        val item = currentList.getOrNull(pos - listFiles.headerViewsCount)
                        if (item != null) {
                            if (dx > 0) {
                                queue.add(item)
                                updateQueueBadge()
                                toast("➕ En cola: ${prettyTitle(item)}")
                            } else {
                                toggleFav(item)
                                toast(if (Store.isFav(item)) "★ Favorito: ${prettyTitle(item)}" else "☆ Quitado de favoritos")
                            }
                        }
                    }
                    swiping = false
                    pos = -1
                    row = null
                    handled = true
                }
            }
            handled
        })
    }

    private fun alphaScrollState(state: Int) {
        val idx = alphaIdx ?: return
        if (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE && alphaWanted()) {
            alphaPrepare()
            idx.letters = alphaLetters
            idx.accent = accentColor()
            idx.textColor = col(R.color.vlc_muted)
            idx.removeCallbacks(alphaHide)
            idx.visibility = View.VISIBLE
        } else if (idx.visibility == View.VISIBLE && alphaBubble?.visibility != View.VISIBLE) {
            idx.removeCallbacks(alphaHide)
            idx.postDelayed(alphaHide, 1500)
        }
    }

    private fun updateQuickIcon(playing: Boolean) {
        if (lastQuickPlaying == playing) return
        lastQuickPlaying = playing
        runOnUiThread {
            eqBars.color = accentColor()   // [BARRAS-1]
            eqBars.playing = playing
            btnQuick.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play_w)
            btnPlay.setImageResource(if (playing) R.drawable.ic_pause_dark else R.drawable.ic_play)
        }
    }

    // [PULIDO-2a] El aviso de estado ya no queda fijo: aparece y se esconde solo a los 6 s.
    private val hideStatus = Runnable { tvStatus.visibility = View.GONE }
    @Volatile private var tvMissingShown = false

    // [AVISO-FIJO-1] El estado sale ahora como la pastilla de AVISO-MINI-1 (encima del mini reproductor): ya no empuja la
    // pantalla hacia abajo ni se lee en letra pequeña. `tvStatus` queda oculto en el layout (sin cambios de ids).
    private fun setStatus(msg: String) {
        toast(msg)
    }

    private fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            Repeat.OFF -> Repeat.ALL
            Repeat.ALL -> Repeat.ONE
            Repeat.ONE -> Repeat.OFF
        }
        getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("repeat", repeatMode.ordinal).apply()
        updateRepeatButton()
        setStatus(when (repeatMode) {
            Repeat.OFF -> "🔁 Repetición apagada: al terminar se detiene (la cola sigue)"
            Repeat.ALL -> "🔁 Auto-avance: sigue con la lista"
            Repeat.ONE -> "🔂 Repitiendo esta pista"
        })
    }

    private fun updateRepeatButton() {
        btnAuto.setImageResource(if (repeatMode == Repeat.ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
        btnAuto.setBackgroundResource(if (repeatMode == Repeat.OFF) R.drawable.ctrl_off else R.drawable.ctrl_on)
        btnAuto.alpha = if (repeatMode == Repeat.OFF) 0.5f else 1f
        val rep = when (repeatMode) {   // [PLAYER-TIPS-1] el texto del botón sigue el modo
            Repeat.OFF -> "Repetir: apagado"
            Repeat.ALL -> "Repetir: toda la lista"
            Repeat.ONE -> "Repetir: una pista"
        }
        btnAuto.contentDescription = rep
        androidx.appcompat.widget.TooltipCompat.setTooltipText(btnAuto, rep)
    }

    /** Qué hacer cuando termina una pista (siempre en el hilo principal). */
    private fun advanceAfterEnd() {
        if (consumeSleepAfterTrack()) return
        if (Party.isOn() && !outPhone) {   // [FIESTA-27a] manda la cola de la fiesta
            if (Party.hasNext()) { playPartyNext(); return }
            if (playingItem?.isMusic == true) { Party.now = ""; Party.waiting = true; return }
        }
        if (playingItem == null && linkOnTv && linkQueue.isNotEmpty()) {   // [COLA-TV-1]
            val played = SystemClock.elapsedRealtime() - linkStartedAt
            if (played >= 30_000L) playNextInLinkQueue()
            else DebugLog.add("COLA-TV: la TV se detuvo a los ${played / 1000} s; no se pasa al siguiente")   // parece un fallo, no un final
            return
        }
        val cur = playingItem
        if (repeatMode == Repeat.ONE && cur != null) {
            startPlayback(cur)
            return
        }
        if (repeatMode == Repeat.ALL || queue.isNotEmpty()) step(+1)
    }

    private fun fmt(totalSec: Int): String = CastvText.fmtTime(totalSec)

    private fun resetProgress() {
        seekBar.isEnabled = false
        seekBar.max = 100
        seekBar.progress = 0
        tvElapsed.text = "0:00"
        tvDuration.text = "--:--"
    }

    // ---------------------------------------------------------- Reproducción

    private fun step(delta: Int) {
        if (delta > 0 && !linkOnTv && !outPhone && Party.hasNext()) { playPartyNext(); return }   // [FIESTA-27a]
        // [ZAP-1] con un canal de una lista en el TV, ⏮ ⏭ cambian de canal (y no tocan la música ni el video)
        if (linkOnTv && Zap.matches(linkTitleNow)) {
            toast("Cambiando de canal…")
            Zap.zap(this, delta) { ch, msg ->
                runOnUiThread {
                    if (ch != null) {
                        Store.addLink(ch.url, ch.name)
                        Store.rememberRecentChannel(ch)
                    }
                    toast(msg)
                }
            }
            return
        }
        if (delta > 0 && queue.isNotEmpty()) {
            val next = queue.removeAt(0)
            updateQueueBadge()
            playingFromQueue = true
            startPlayback(next)
            return
        }
        if (delta < 0 && playingFromQueue && playIndex in playlist.indices) {
            // "Anterior" desde la cola: vuelve a lo que sonaba antes de entrar en ella
            playingFromQueue = false
            startPlayback(playlist[playIndex])
            return
        }
        playingFromQueue = false
        if (playlist.isEmpty()) {
            playlist = ArrayList(currentList)
            playIndex = -1
        }
        if (playlist.isEmpty()) {
            setStatus("⚠️ Lista vacía")
            return
        }
        playIndex = if (playIndex < 0) 0 else Math.floorMod(playIndex + delta, playlist.size)
        startPlayback(playlist[playIndex])
    }

    private fun shuffleAndPlay() {
        if (currentList.isEmpty()) {
            setStatus("⚠️ Lista vacía")
            return
        }
        currentList = currentList.shuffled()
        playlist = ArrayList(currentList)
        playIndex = 0
        playingFromQueue = false
        refreshList()
        if (outPhone) startPlayback(playlist[0]) else TvElegir.antesDeEnviar(this) { startPlayback(playlist[0]) }
    }

    /** Video con la salida en "Teléfono": se abre el reproductor a pantalla completa. */
    // ------------------------------------------- [Etapa 13-A] Reproducir enlace

    /** Pide una URL (mp4 o HLS .m3u8) y deja elegir destino: 📺 TV o 📱 móvil. */
    private fun askLinkAndPlay(back: (() -> Unit)? = moreBack()) {   // [MAS-VOLVER-2]
        val input = EditText(this).apply {
            hint = "http://…/video.mp4  o  …/lista.m3u8"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = PegarEnlace.caja(this, input)   // [AVISOS-21] el portapapeles se lee al tocar «Pegar», no solo al abrir
        AlertDialog.Builder(this)
            .setTitle("Reproducir enlace")
            .setView(box)
            .setPositiveButton("📺 Al TV") { _, _ -> val u = input.text.toString().trim(); TvElegir.antesDeEnviar(this) { playLink(u, true) } }
            .setNegativeButton("📱 En el teléfono") { _, _ -> playLink(input.text.toString().trim(), false) }
            .setNeutralButton("🕘 Historial") { _, _ -> showLinkHistory(back?.let { b -> { askLinkAndPlay(b) } }) }   // [MAS-VOLVER-3]
            .setOnCancelListener { back?.invoke() }   // [MAS-VOLVER-2]
            .show()
    }

    /** [PODCASTS-1a] Un episodio de Podcasts se reproduce según la Salida de arriba: teléfono, o TV (por el mismo camino que «Reproducir enlace»). */
    /** [RADIO-1a] Una radio se reproduce según la Salida de arriba (teléfono, o TV por el mismo camino que «Reproducir enlace»). */
    private fun radioPlay(url: String, title: String) {
        if (outPhone) playLink(url, false, title) else TvElegir.antesDeEnviar(this) { playLink(url, true, title) }
    }

    private var podNext: String? = null   // [PODCASTS-1d] enlace que viene de Podcasts: el reproductor guarda dónde te quedas y la velocidad

    private fun podcastPlay(url: String, title: String) {
        podNext = url
        if (outPhone) playLink(url, false, title) else TvElegir.antesDeEnviar(this) { playLink(url, true, title) }
    }

    // ------------------------------------------- [VIDEO-MP3-1b] Enlace → MP3 / descargar

    @Volatile private var linkCancel = false
    private var linkDialog: AlertDialog? = null

    /** Pide un enlace directo a un archivo y deja elegir: 🎵 convertirlo a MP3 o ⬇ descargarlo (los dos van a Descargas). */
    private fun askLinkToMp3() {
        val back = moreBack()   // [MAS-VOLVER-2]
        val input = EditText(this).apply {
            hint = "https://…/video.mp4"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val box = PegarEnlace.caja(this, input)   // [AVISOS-21]
        AlertDialog.Builder(this)
            .setTitle("Enlace → MP3 / descargar")
            .setMessage("Pega un enlace directo a un archivo (.mp4, .mkv, .mp3…). No sirve con YouTube ni redes, directos, listas .m3u8 ni enlaces con usuario y clave.")
            .setView(box)
            .setPositiveButton("🎵 A MP3") { _, _ -> runLinkJob(input.text.toString().trim(), true) }
            .setNegativeButton("⬇ Descargar") { _, _ -> runLinkJob(input.text.toString().trim(), false) }
            .setNeutralButton("Cancelar") { _, _ -> back?.invoke() }   // [MAS-VOLVER-2]
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    private fun runLinkJob(url: String, toMp3: Boolean) {
        val bad = LinkDownload.check(url)
        if (bad != null) { toast(bad); return }
        if (Mp3Converter.running.get() || LinkDownload.running.get()) { toast("Ya hay una conversión o descarga en curso"); return }
        val app = applicationContext
        val title = if (toMp3) "🎵 Enlace → MP3" else "⬇ Descargar enlace"
        linkCancel = false
        LinkJobNotifier.cancel = false   // [DESCARGA-BG-1]
        // [DESCARGA-BG-1] con las notificaciones permitidas va en segundo plano (notificación con % y Cancelar);
        // si Android las tiene apagadas para CASTV, queda el recuadro de siempre (dlg != null)
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Preparando…")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                linkCancel = true
                dlg.setMessage("Cancelando…")
            }
            linkDialog = dlg
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            toast("En segundo plano: mira la notificación para ver el avance o cancelar")
        }
        val isCancelled = { linkCancel || LinkJobNotifier.cancel }
        val name = LinkDownload.nameFromUrl(url)
        thread {
            var ok = false
            var cancelled = false
            var msg = ""
            var savedUri: Uri? = null   // [MP3-ABRIR-1]
            try {
                if (toMp3) {
                    val r = Mp3Converter.convert(app, Uri.parse(url), name, { pct ->
                        if (dlg == null) LinkJobNotifier.progress(app, title, "Convirtiendo… $pct %", pct)
                        else runOnUiThread { if (!isFinishing && linkDialog === dlg) dlg.setMessage("Convirtiendo… $pct %") }
                    }, isCancelled)
                    ok = r.ok; cancelled = r.cancelled; msg = if (r.ok) r.savedAs else r.message; savedUri = r.uri
                } else {
                    val r = LinkDownload.download(app, url, { pct, mb ->
                        val text = if (pct >= 0) "Descargando… $pct %" else "Descargando… $mb MB"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, pct)
                        else runOnUiThread { if (!isFinishing && linkDialog === dlg) dlg.setMessage(text) }
                    }, isCancelled)
                    ok = r.ok; cancelled = r.cancelled; msg = if (r.ok) r.savedAs else r.message; savedUri = r.uri
                }
            } catch (e: Throwable) {
                msg = "Error: " + e.javaClass.simpleName
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (dlg != null) {
                    try { if (linkDialog === dlg) dlg.dismiss() } catch (e: Exception) { }
                    if (linkDialog === dlg) linkDialog = null
                }
                val icon = if (toMp3) "🎵" else "⬇"
                if (ok && !cancelled) {
                    // [DESCARGA-BG-1] con la app a la vista sale el recuadro Abrir / Compartir; si no, la notificación final
                    val front = !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                    if (dlg != null || front) {
                        if (dlg == null) LinkJobNotifier.clear(app)
                        SavedFile.offer(this, icon, msg, savedUri)   // [MP3-ABRIR-1] Abrir / Compartir
                    } else {
                        LinkJobNotifier.done(app, "$icon Guardado en Descargas", msg, savedUri)
                    }
                } else {
                    val text = if (cancelled) "Cancelado" else "No se pudo: " + msg.replace(url, "(enlace)")   // R9: el enlace no se muestra
                    if (dlg == null) {
                        if (cancelled) LinkJobNotifier.clear(app)
                        else LinkJobNotifier.done(app, "$icon No se pudo completar", text.removePrefix("No se pudo: "), null)
                    }
                    Toast.makeText(app, text, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** Últimos enlaces usados y favoritos (★). */
    private fun showLinkHistory(back: (() -> Unit)? = null) {
        val saved = Store.links()
        if (saved.isEmpty()) {
            toast("Aún no hay enlaces guardados")
            back?.invoke()
            return
        }
        val labels = saved.map { (if (it.fav) "★ " else "") + it.title + "  ·  " + (Uri.parse(it.url).host ?: "") }
        AlertDialog.Builder(this)
            .setTitle("Historial de enlaces")
            .setItems(labels.toTypedArray()) { _, which -> showLinkActions(saved[which], back) }
            .setNeutralButton("Eliminar historial") { _, _ ->
                Store.clearRecentLinks()
                toast("Historial borrado (los favoritos se conservan)")
                back?.invoke()
            }
            .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    private fun showLinkActions(l: SavedLink, back: (() -> Unit)? = null) {
        val b = AlertDialog.Builder(this)   // [ICONOS-7]
        val ic = b.context
        val labels = arrayOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_tv, "Al TV"),
            CastvIcons.item(ic, R.drawable.ic_vp_phone, "En el teléfono"),
            if (l.fav) CastvIcons.item(ic, R.drawable.ic_vp_star_border, "Quitar de favoritos") else CastvIcons.item(ic, R.drawable.ic_vp_star, "Marcar favorito"),
            CastvIcons.item(ic, R.drawable.ic_vp_delete, "Quitar del historial"))
        b
            .setTitle(l.title)
            .setItems(labels) { _, which ->
                when (which) {
                    0 -> TvElegir.antesDeEnviar(this) { playLink(l.url, true) }
                    1 -> playLink(l.url, false)
                    2 -> { Store.toggleLinkFav(l.url); showLinkHistory(back) }
                    3 -> { Store.removeLink(l.url); showLinkHistory(back) }
                }
            }
            .setNegativeButton("Atrás") { _, _ -> showLinkHistory(back) }
            .setOnCancelListener { if (back != null) showLinkHistory(back) }
            .show()
    }

    private fun isHls(url: String) = url.substringBefore('?').lowercase().endsWith(".m3u8") || DashDiag.isDash(url)   // [DASH-2b]

    /** [ENVIOS-TV-1] Más › «Últimos envíos a la TV»: tocar uno lo vuelve a mandar a la TV. */
    private fun showSendHistory() {
        val back = moreBack()   // [MAS-VOLVER-2]
        val all = SendHistory.list(applicationContext)
        if (all.isEmpty()) {
            toast("Aún no has enviado nada al TV (se anota desde ahora)")
            back?.invoke()
            return
        }
        val labels = all.map { e ->
            val icon = when (e.kind) { SendHistory.KIND_MUSIC -> "🎵 "; SendHistory.KIND_VIDEO -> "🎬 "; else -> "🌐 " }
            val from = if (e.kind == SendHistory.KIND_LINK) (Uri.parse(e.url).host ?: "") else "del teléfono"
            icon + e.title + "  ·  " + from + "  ·  " + SendHistory.ago(e.t)
        }
        AlertDialog.Builder(this)
            .setTitle("Últimos envíos a la TV")
            .setItems(CastvIcons.emojis(this@MainActivity, labels)) { _, which -> resendToTv(all[which]) }   // [ICONOS-11]
            .setPositiveButton("➕ Armar cola") { _, _ -> pickLinkQueue(all, back) }   // [COLA-TV-1]
            .setNeutralButton("Borrar historial") { _, _ ->
                SendHistory.clear(applicationContext)
                toast("Historial de envíos borrado")
                back?.invoke()
            }
            .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    /** [COLA-TV-1] Elegir varios enlaces del historial, en el orden en que se tocan: el primero suena ya y los demás siguen solos al terminar cada uno. */
    private fun pickLinkQueue(all: List<SendHistory.Sent>, back: (() -> Unit)?) {
        val links = all.filter { it.kind == SendHistory.KIND_LINK }
        if (links.size < 2) {
            toast("Hacen falta al menos 2 enlaces en el historial")
            back?.invoke()
            return
        }
        val labels = links.map { it.title + "  ·  " + (Uri.parse(it.url).host ?: "") }
        val checked = BooleanArray(links.size)
        val order = ArrayList<Int>()   // el orden en que se marcan = el orden de la cola
        AlertDialog.Builder(this)
            .setTitle("Cola para la TV: toca en orden")
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, on -> if (on) order.add(i) else order.remove(i) }
            .setPositiveButton("▶ Empezar") { _, _ ->
                if (order.size < 2) { toast("Elige al menos 2 enlaces"); back?.invoke() }
                else startLinkQueue(order.map { links[it] })
            }
            .setNegativeButton("Cancelar") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    private fun startLinkQueue(list: List<SendHistory.Sent>) {
        linkQueue.clear()
        linkQueue.addAll(list.drop(1))
        val first = list.first()
        toast("Cola para la TV: " + list.size + " enlaces")
        TvElegir.antesDeEnviar(this) { fromLinkQueue = true; playLink(first.url, true, first.title) }
    }

    /** [COLA-TV-1] El enlace de la TV terminó: sigue el próximo de la cola, por el mismo `playLink` de siempre (R15). Sin enlaces en el /log (R9). */
    private fun playNextInLinkQueue() {
        if (linkQueue.isEmpty()) return
        val next = linkQueue.removeAt(0)
        DebugLog.add("COLA-TV: sigue «" + next.title + "», quedan " + linkQueue.size)
        setStatus("⏭ Cola: «" + next.title + "» (quedan " + linkQueue.size + ")")
        fromLinkQueue = true
        playLink(next.url, true, next.title)
    }

    // ------------------------------------------------- [FIESTA-27a] Modo fiesta

    private val partyAdded: () -> Unit = {
        runOnUiThread { if (!isFinishing && !isDestroyed && Party.waiting && !PartyScreen.active) playPartyNext() }   // [FIESTA-27b] con la letra en la TV la cola la lleva PartyScreen
    }

    /** Manda a la TV la siguiente de la cola de la fiesta, por el mismo camino de siempre (R15). */
    private fun playPartyNext() {
        if (PartyScreen.active) { PartyScreen.skip(); return }   // [FIESTA-27b] con la letra en la TV, saltar = pasar a la siguiente del flujo
        val song = Party.next() ?: return
        Party.waiting = false
        thread {
            val found = try { MediaScanner.scanMusic(this).firstOrNull { it.id == song.id } } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed || !Party.isOn()) return@runOnUiThread
                if (found == null) {
                    if (Party.hasNext()) playPartyNext() else Party.waiting = true
                    return@runOnUiThread
                }
                outPhone = false
                getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("outPhone", false).apply()
                updateOutputButton()
                playlist = listOf(found); playIndex = 0
                startPlayback(found)
            }
        }
    }

    private fun showParty() {
        if (Party.isOn()) { showPartyQr(); return }
        if (TvController.tvIp == null) { toast("Primero elige tu TV (Más › Elegir TV)"); return }
        AlertDialog.Builder(this)
            .setTitle("Modo fiesta")
            .setMessage("Quien tenga la clave podrá ver los títulos de tus canciones MP3 (no las de carpetas ocultas) y añadirlas a la cola. " +
                "No puede controlar la TV. Se apaga solo a las 6 horas.\n\n«Con letra en la TV» manda a la TV un video con la letra grande y lo que sigue en la cola (MP3 con letra .lrc).")
            .setPositiveButton("Empezar") { _, _ -> startParty() }
            .setNeutralButton("Con letra en la TV") { _, _ -> startParty(true) }   // [FIESTA-27b]
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun startParty(screen: Boolean = false) {
        Party.start()
        Party.waiting = !tvPlaying && !linkOnTv && !screen
        val hide = hiddenFolderSet()
        thread {
            try {
                val songs = MediaScanner.scanMusic(this)
                    .filter { it.folder !in hide && MediaScanner.extFor(it.name, true) == "mp3" }
                    .distinctBy { Store.key(it) }
                    .map { Party.Song(it.id, prettyTitle(it)) }
                    .sortedBy { norm(it.title) }
                if (Party.isOn()) Party.setSongs(songs)
            } catch (e: Exception) { DebugLog.err("FIESTA canciones", e) }
        }
        if (screen) startPartyScreen()   // [FIESTA-27b]
        showPartyQr()
    }

    /** [FIESTA-27b] Manda a la TV el video de la fiesta (letra grande, cola y QR). Lo que suene se para: la cola pasa a llevarla `PartyScreen`. */
    private fun startPartyScreen() {
        val ip = CastvNet.localIpAddress(TvController.tvIp)
        if (ip == null || ServerState.error != null) { toast("Sin Wi-Fi o sin servidor: no se puede mandar la fiesta a la TV"); return }
        if (ScreenMirror.active && !PartyScreen.active) { toast("Primero para «Duplicar pantalla»"); return }
        if (PartyScreen.active) return
        if (playingItem != null) stopCurrentPlayback()
        stopLocal()
        Party.waiting = false
        if (PartyScreen.start(this, "http://$ip:${ServerPort.port}/mando/fiesta")) toast("📺 Mandando la fiesta a la TV…")
        else toast("No se pudo empezar la pantalla de la fiesta")
    }

    private fun stopPartyScreen() {
        PartyScreen.stop()
        toast("Letra en la TV apagada; la cola sigue por audio")
    }

    private fun showPartyQr() {
        val ip = CastvNet.localIpAddress(TvController.tvIp)
        if (ip == null || ServerState.error != null) { toast("Sin Wi-Fi o sin servidor: no se puede mostrar la fiesta"); return }
        val addr = "http://$ip:${ServerPort.port}/mando/fiesta"
        val px = (220 * resources.displayMetrics.density).toInt()
        val box = android.widget.LinearLayout(this)
        box.orientation = android.widget.LinearLayout.VERTICAL
        box.gravity = android.view.Gravity.CENTER_HORIZONTAL
        box.setPadding(px / 11, px / 22, px / 11, 0)
        val bmp = QrImage.make(addr, px)
        if (bmp != null) {
            val img = android.widget.ImageView(this)
            img.setImageBitmap(bmp)
            box.addView(img, android.widget.LinearLayout.LayoutParams(px, px))
        }
        val t = android.widget.TextView(this)
        t.text = "Clave: ${Party.code()}\n$addr\n\nInvitados: ${Party.guestCount()} · En cola: ${Party.list().size}\nLetra en la TV: ${if (PartyScreen.active) "sí" else "no"}"
        t.textSize = Tipo.SECUNDARIO
        box.addView(t)
        AlertDialog.Builder(this)
            .setTitle("Modo fiesta")
            .setView(box)
            .setPositiveButton("Ver la cola") { _, _ -> showPartyQueue() }
            .setNegativeButton("Terminar fiesta") { _, _ -> Party.stop(); toast("Fiesta terminada") }
            .setNeutralButton(if (PartyScreen.active) "Quitar la letra" else "Letra en la TV") { _, _ -> if (PartyScreen.active) stopPartyScreen() else startPartyScreen() }   // [FIESTA-27b]
            .show()
    }

    private fun showPartyQueue() {
        val entries = Party.list()
        val b = AlertDialog.Builder(this)
            .setTitle("Cola de la fiesta (${entries.size})")
            .setPositiveButton("Saltar") { _, _ -> if (PartyScreen.active) PartyScreen.skip() else if (Party.hasNext()) playPartyNext() else toast("La cola está vacía") }   // [FIESTA-27b]
            .setNegativeButton("Pausar / seguir") { _, _ -> if (PartyScreen.active) toast("Con la letra en la TV no se puede pausar: usa «Saltar»") else togglePlayPause() }
            .setNeutralButton("Volver") { _, _ -> showParty() }
        if (entries.isEmpty()) b.setMessage("Aún no hay canciones.")
        else b.setItems(entries.map { it.song.title }.toTypedArray()) { _, i -> partyEntryMenu(entries[i]) }
        b.show()
    }

    private fun partyEntryMenu(e: Party.Entry) {
        AlertDialog.Builder(this)
            .setTitle(e.song.title)
            .setItems(arrayOf("Sonar ahora", "Subir", "Bajar", "Quitar")) { _, i ->
                when (i) {
                    0 -> { Party.toFront(e); if (PartyScreen.active) PartyScreen.skip(true) else playPartyNext() }   // [FIESTA-27b]
                    1 -> Party.move(e, -1)
                    2 -> Party.move(e, 1)
                    else -> Party.remove(e)
                }
                showPartyQueue()
            }
            .show()
    }

    /**
     * [MANDO-WEB-1] Órdenes del mando web. Cada una usa TvController y los mismos caminos de siempre (R15): pausa por `togglePlayPause`,
     * silencio por el botón de silencio, siguiente por `step`/cola, reenvío por `resendToTv` y enlaces por `playLink`.
     * Se llama desde un hilo del servidor; lo que toca la pantalla va por `runOnUiThread`. Nunca escribe enlaces en el /log (R9).
     */
    private val mandoBridge = object : MandoWeb.Bridge {
        private fun alive() = !isFinishing && !isDestroyed
        private fun tvReady() = alive() && TvController.tvIp != null && !localActive

        override fun status(): org.json.JSONObject {
            val o = org.json.JSONObject()
            val cur = playingItem
            val title = if (cur != null) prettyTitle(cur) else if (linkOnTv) (linkTitleNow ?: "") else ""
            o.put("title", title)
            o.put("playing", tvPlaying)
            o.put("pos", lastPos)
            o.put("dur", lastDur)
            o.put("live", linkOnTv && linkIsLive)
            o.put("hasTv", TvController.tvIp != null)
            o.put("tv", TvController.tvName.ifEmpty { TvController.tvIp ?: "" })
            o.put("vol", volSeek.progress)
            return o
        }

        override fun playPause(): Boolean {
            if (!tvReady() || (playingItem == null && !linkOnTv)) return false
            runOnUiThread { if (alive()) togglePlayPause() }
            return true
        }

        override fun stop(): Boolean {
            if (!tvReady() || (playingItem == null && !linkOnTv)) return false
            runOnUiThread { if (alive()) findViewById<View>(R.id.btnStop).performClick() }
            return true
        }

        override fun volume(delta: Int): Boolean {
            if (!tvReady()) return false
            val v = (volSeek.progress + delta).coerceIn(0, 100)
            runOnUiThread {
                if (!alive()) return@runOnUiThread
                volSeek.progress = v
                leaveMuteIfRaised(v)
            }
            TvController.setVolume(v)
            return true
        }

        override fun toggleMute(): Boolean {
            if (!tvReady()) return false
            runOnUiThread { if (alive()) btnMute.performClick() }
            return true
        }

        override fun seek(deltaSec: Int): Boolean {
            if (!tvReady() || (playingItem == null && !linkOnTv) || (linkOnTv && linkIsLive) || lastDur <= 0) return false
            return TvController.seek((lastPos + deltaSec).coerceIn(0, lastDur))
        }

        override fun next(): Boolean {
            if (!tvReady()) return false
            if (Party.hasNext()) {   // [FIESTA-27a]
                runOnUiThread { if (alive()) playPartyNext() }
                return true
            }
            if (linkOnTv && linkQueue.isNotEmpty()) {
                runOnUiThread { if (alive()) playNextInLinkQueue() }
                return true
            }
            if (playingItem != null || (linkOnTv && Zap.matches(linkTitleNow))) {
                runOnUiThread { if (alive()) step(+1) }
                return true
            }
            return false
        }

        /** El id es un resumen corto de la clave del envío: nunca el enlace (puede llevar usuario y clave, R9). */
        private fun idOf(e: SendHistory.Sent): String = Integer.toHexString(e.key.hashCode())

        override fun recent(): List<Pair<String, String>> {
            if (!alive()) return emptyList()
            return SendHistory.list(applicationContext).map { e ->
                val icon = when (e.kind) { SendHistory.KIND_MUSIC -> "🎵 "; SendHistory.KIND_VIDEO -> "🎬 "; else -> "🌐 " }
                Pair(idOf(e), icon + e.title)
            }
        }

        override fun resend(id: String): Boolean {
            if (!tvReady()) return false
            val e = SendHistory.list(applicationContext).firstOrNull { idOf(it) == id } ?: return false
            runOnUiThread { if (alive()) resendToTv(e) }
            return true
        }

        override fun sendLink(url: String): Boolean {
            if (!tvReady()) return false
            val name = try { Uri.parse(url).host } catch (ex: Exception) { null }
            val title = if (name.isNullOrBlank()) "Enlace del mando" else name
            runOnUiThread { if (alive()) TvElegir.antesDeEnviar(this@MainActivity) { playLink(url, true, title) } }
            return true
        }
    }

    /** [ENVIOS-TV-1] Vuelve a mandar un envío del historial: enlaces por `playLink` y archivos del teléfono por `startPlayback`, los mismos caminos de siempre (R15). */
    private fun resendToTv(e: SendHistory.Sent) {
        if (e.kind == SendHistory.KIND_LINK) {
            TvElegir.antesDeEnviar(this) { playLink(e.url, true, e.title) }
            return
        }
        val music = e.kind == SendHistory.KIND_MUSIC
        thread {
            val found = try {
                (if (music) MediaScanner.scanMusic(this) else MediaScanner.scanVideos(this)).firstOrNull { it.id == e.id }
            } catch (ex: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (found == null) {
                    SendHistory.remove(applicationContext, e.key)
                    toast("«" + e.title + "» ya no está en el teléfono")
                    return@runOnUiThread
                }
                outPhone = false
                getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("outPhone", false).apply()
                updateOutputButton()
                val pi = playlist.indexOfFirst { it.id == found.id && it.isMusic == found.isMusic }
                if (pi >= 0) playIndex = pi else { playlist = listOf(found); playIndex = 0 }
                TvElegir.antesDeEnviar(this) { startPlayback(found, 0, true) }
            }
        }
    }

    private fun linkTitle(url: String): String {
        val last = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
        return if (last.isBlank()) "Enlace" else last
    }

    /** [AVISO-HLS-2] El canal no se pudo preparar: se dice por qué y se ofrece verlo en el móvil o probar igual en el TV. */
    private fun warnLink(url: String, title: String, why: String, titleOverride: String?) {
        AlertDialog.Builder(this)
            .setTitle("⚠️ Este canal puede no verse en el TV")
            .setMessage("«$title»\n\n$why\n\nPuedes verlo en el teléfono o probar en el TV de todas formas.")
            .setPositiveButton("📱 En el teléfono") { _, _ -> playLink(url, false, titleOverride) }
            .setNeutralButton("📺 Enviar igual") { _, _ -> playLink(url, true, titleOverride, true) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [RED-1] true si la conexión activa es solo de datos móviles (no Wi-Fi). */
    private fun onMobileData(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return false
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null &&   // [RED-1b] también datos móviles con VPN encima
                !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) || cm.isActiveNetworkMetered)
        } catch (e: Exception) { false }
    }

    private fun playLink(url: String, toTv: Boolean, titleOverride: String? = null, skipCheck: Boolean = false) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            setStatus("⚠️ El enlace debe empezar con http:// o https://")
            return
        }
        val title = titleOverride?.takeIf { it.isNotBlank() } ?: linkTitle(url)
        // [RED-1] enlace en el móvil con datos móviles: se pregunta antes de gastar datos (Ajustes › Red)
        if (!toTv && !skipCheck && getSharedPreferences("castv", MODE_PRIVATE).getBoolean("warn_mobile", true) && onMobileData()) {
            AlertDialog.Builder(this)
                .setTitle("📶 Estás usando datos móviles")
                .setMessage("Reproducir \"$title\" en el teléfono gastará datos de tu plan. ¿Seguir?")
                .setPositiveButton("Reproducir") { _, _ -> playLink(url, false, titleOverride, true) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        // [AVISO-HLS-2] canal HLS al TV: antes de tocar nada (historial, lo que suena), se revisa que se pueda preparar
        if (toTv && !skipCheck && isHls(url)) {
            setStatus("🔎 Revisando el canal…")
            thread {
                val why = if (TvController.tvIp != null && getLocalIpAddress() != null) MediaServer.probeLive(url) else null
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (why == null) {
                        playLink(url, true, titleOverride, true)
                    } else {
                        DebugLog.add("AVISO-HLS: $title: $why")
                        setStatus("⚠️ $title: no se pudo preparar")
                        warnLink(url, title, why, titleOverride)
                    }
                }
            }
            return
        }
        // [SEMAFORO-1] MP4 al TV: se mira el índice antes de tocar nada; la cola no se detiene a preguntar
        if (toTv && !skipCheck && !isHls(url) && !fromLinkQueue) {
            setStatus("🔎 Revisando el video…")
            thread {
                val aviso = if (TvController.tvIp != null) SemaforoAviso.revisar(this, url) else null
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (aviso == null) playLink(url, true, titleOverride, true)
                    else {
                        setStatus("🟡 $title: puede que el TV no lo reproduzca")
                        SemaforoAviso.mostrar(this, aviso) { playLink(url, true, titleOverride, true) }
                    }
                }
            }
            return
        }
        if (url != noRecordUrl) Store.addLink(url, title)   // historial de enlaces [SHARE-IN-2b]
        if (!fromLinkQueue) linkQueue.clear()   // [COLA-TV-1] un envío nuevo reemplaza la cola
        Party.waiting = false; Party.now = ""   // [FIESTA-27a]
        val fromQueueNow = fromLinkQueue
        fromLinkQueue = false
        Zap.nowTitle = null; linkOnTv = false   // [PAUSA-1] se vuelve a marcar solo si el TV acepta este enlace
        linkDurSec = 0; val gen = ++linkGen   // [PROG-1d] enlace nuevo: duración en cero
        if (playingItem != null) stopCurrentPlayback()   // detiene lo que suene antes de cambiar de destino
        stopLocal()
        adapter.playingId = -1
        adapter.notifyDataSetChanged()
        if (!toTv) {
            val i = Intent(this, VideoPlayerActivity::class.java)
                .putExtra("url", url).putExtra("urlTitle", title).putExtra("pod", podNext == url)   // [PODCASTS-1d]
            @Suppress("DEPRECATION")
            startActivityForResult(i, reqVideo)
            return
        }
        val queued = fromQueueNow || linkQueue.isNotEmpty()   // [COMPAT-1] una cola no se detiene a preguntar
        resetProgress()   // [PROG-1] barra en cero para el enlace nuevo
        // Directo al TV por DLNA: no pasa por el servidor interno
        if (url.startsWith("https://")) setStatus("🚀 Enviando enlace https al TV (algunos TV lo rechazan)…")
        else setStatus("🚀 Enviando enlace al TV…")
        thread {
            if (TvController.tvIp == null) {
                runOnUiThread { setStatus("⚠️ TV no encontrado todavía. Espera unos segundos o usa Más › Elegir TV.") }
                return@thread
            }
            val live = isHls(url)   // [LIVE-1b] canal en vivo: el teléfono lo entrega como un solo flujo TS (/live)
            val mime = if (live) "video/mp2t" else "video/mp4"
            // [Etapa 13-A.2] mp4: el TV pide el video al teléfono (/relay) y el teléfono lo baja del enlace
            // (https, redirecciones).
            // [Etapa 13-A.3] HLS (.m3u8) también va por /relay: el teléfono reescribe la lista y sirve los
            // trozos, así el TV solo habla http con el teléfono. La extensión (.m3u8 o .mp4) le dice al relay qué es.
            val phoneIp = getLocalIpAddress()
            val sendUrl = if (phoneIp != null) (if (live) TvSend.liveUrl(phoneIp, url) else TvSend.relayUrl(phoneIp, url, false)) else url   // [Etapa 14-C] [LIVE-1b]
            DebugLog.add("ENLACE: $url -> $sendUrl")
            val ok = TvController.setUriAndPlay(sendUrl, title, mime, false)
            if (ok) linkOnTv = true   // [PAUSA-1] ⏸/▶ ahora controlan el enlace del TV
            if (ok && url != noRecordUrl) SendHistory.add(applicationContext, SendHistory.link(url, title))   // [ENVIOS-TV-1] [SHARE-IN-2b]
            noRecordUrl = null   // [SHARE-IN-2b] vale solo para este envío
            if (ok) linkStartedAt = SystemClock.elapsedRealtime()   // [COLA-TV-1]
            if (ok && !live) readLinkDuration(sendUrl, gen)   // [PROG-1d] (en vivo no hay duración: se evita abrir un segundo flujo)
            runOnUiThread {
                if (ok) {
                    tvNowPlaying.text = title   // [PROG-1] título del enlace en el reproductor
                    setNowArtist(null)   // [PLAYER-ARTISTA-1]
                    nowBigArt.tag = null; nowBigArt.visibility = View.GONE   // [UI-3a]
                    linkTitleNow = title; linkIsLive = live; lastNotifKey = ""   // [NOW-1] la notificación también lo muestra
                    linkUrlNow = url; updateNowFav(); updateMiniCompact()   // [FAV-REPRO-3]
                }
                setStatus(
                    if (ok) "✅ Enlace en el TV"
                    else "❌ El TV no aceptó el enlace. ¿Está encendido y en el mismo Wi-Fi? Prueba otro enlace mp4.")
                // [COMPAT-1] si la TV no lo reproduce, cadena de rescate
                if (phoneIp != null && !queued) {
                    LinkRescue.watch(this, url, title, live, ok, phoneIp, { gen == linkGen && (!ok || linkOnTv) }) {
                        linkOnTv = true; linkStartedAt = SystemClock.elapsedRealtime()
                        tvNowPlaying.text = title; linkTitleNow = title; linkIsLive = live; linkUrlNow = url; lastNotifKey = ""
                        updateNowFav(); updateMiniCompact()
                        setStatus("✅ Enlace en el TV")
                    }
                }
            }
        }
    }

    // [PROG-1d] El TV Hisense informa siempre 00:00:00 para los enlaces; el teléfono lee la duración
    // del mismo video (por el relay, que ya maneja redirecciones y rangos) sin librerías extra.
    private fun readLinkDuration(src: String, gen: Int) {
        thread {
            var secs = 0
            val mmr = android.media.MediaMetadataRetriever()
            try {
                mmr.setDataSource(src, HashMap<String, String>())
                val ms = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                secs = (ms / 1000).toInt()
            } catch (e: Exception) {
                DebugLog.add("DURACION enlace EXCEPCION ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                try { mmr.release() } catch (e: Exception) { }
            }
            if (gen != linkGen) return@thread   // ya hay otro enlace: se descarta
            DebugLog.add(if (secs > 0) "DURACION enlace: $secs s" else "DURACION enlace: no se pudo leer")
            if (secs > 0) linkDurSec = secs
        }
    }

    private fun playVideoOnPhone(item: MediaItem, resumeAt: Int) {
        Store.registerPlay(item)
        if (playingItem != null) stopCurrentPlayback()   // detiene lo que suene en el TV o en el teléfono
        adapter.playingId = -1
        adapter.notifyDataSetChanged()
        // Lista de videos desde éste en adelante (con algunos anteriores para el botón ⏮)
        val pl = playlist.filter { !it.isMusic }
        var idx = pl.indexOfFirst { it.id == item.id }
        val list: List<MediaItem>
        if (idx < 0) {
            list = listOf(item)
            idx = 0
        } else {
            val from = maxOf(0, idx - 100)
            list = pl.subList(from, minOf(pl.size, idx + 400))
            idx -= from
        }
        val i = Intent(this, VideoPlayerActivity::class.java)
            .putExtra("ids", LongArray(list.size) { list[it].id })
            .putExtra("names", Array(list.size) { list[it].name })
            .putExtra("durs", IntArray(list.size) { list[it].durationSec })
            .putExtra("index", idx)
            .putExtra("start", resumeAt)
        @Suppress("DEPRECATION")
        startActivityForResult(i, reqVideo)
    }

    override fun onResume() {
        super.onResume()
        recDotHandler.removeCallbacks(recDotTick)   // [REC-5]
        recDotHandler.post(recDotTick)
        val autoChanged = Themes.autoTick(this)   // [TEMAS-8d]
        val dailyChanged = Themes.dailyAccentTick(this)   // [TEMAS-8f]
        BgImage.galleryDailyTick(this)   // [FONDOS-1] si cambia, styleKey lo detecta más abajo y la pantalla se redibuja
        if (autoChanged || dailyChanged) { applyThemeMode(savedTheme()); recreate(); return }
        if (savedAccent() != accentAtStart) { recreate(); return }   // [UI-1b] color cambiado en Ajustes
        if (Themes.savedBg(this) != bgAtStart) { recreate(); return }   // [TEMAS-2] fondo cambiado en Ajustes
        if (Themes.styleKey(this) != styleAtStart) { recreate(); return }   // [TEMAS-3a] forma o letra cambiadas en Ajustes
        if (CastvTextSize.saved(this) != textAtStart) { recreate(); return }   // [TEXTO-TAM-1] tamaño de texto cambiado en Ajustes
        updateIncogBadge()   // [INCOG-2]
        applySofa()   // [SOFA-1] «Botones grandes» cambiado en Ajustes
        applyNavStyle()   // [INTERFAZ-2] estilo de la barra inferior cambiado en Ajustes
        if (::adapter.isInitialized) {   // refresca "Continuar" (y "No vistos") al volver del reproductor
            if (onlyUnseen && !showingMusic) applyFilters() else adapter.notifyDataSetChanged()
        }
        // [CARPETAS-1] si en Ajustes se mostraron carpetas de nuevo, relee la lista conservando los filtros
        if (lastScanMs != 0L && actionMode == null && hiddenFolderSet().sorted().joinToString("|") != hiddenSig) {
            loadMedia(showingMusic, keepFilters = true)
        }
        // [BIBLIO-1] re-escaneo opcional (Ajustes › Biblioteca): solo si pasó más de un minuto y no hay selección activa
        if (getSharedPreferences("castv", MODE_PRIVATE).getBoolean("rescan_resume", false) &&
            lastScanMs != 0L && actionMode == null &&
            System.currentTimeMillis() - lastScanMs > 60_000L) {
            loadMedia(showingMusic, keepFilters = true)
        }
        applyNavHandoff()   // [NAV-6]
        if (moreReturn) {   // [MAS-VOLVER-1] Atrás desde una pantalla abierta en Más vuelve a Más, no a la principal
            moreReturn = false
            window.decorView.post { if (!isFinishing && !isDestroyed) showMoreSheet() }
        }
        if (!updateAsked) { updateAsked = true; maybeAnnounceUpdate() }   // [UPDATE-2]
    }

    /** [NAV-6] El navegador mandó un video a la TV: se pone al día el reproductor igual que al enviar un enlace desde aquí
     *  (título, controles ⏸/▶, duración). No se manda nada a la TV: ya lo está reproduciendo. */
    private fun applyNavHandoff() {
        if (!::adapter.isInitialized) return
        val h = NavHandoff.take() ?: return
        if (!h.priv) {   // de una pestaña privada no se anota nada
            Store.addLink(h.url, h.title)
            SendHistory.add(applicationContext, SendHistory.link(h.url, h.title))   // [ENVIOS-TV-1]
        }
        Zap.nowTitle = null
        if (localActive) stopLocal()
        if (playingItem != null) { manualStop = true; playingItem = null }
        adapter.playingId = -1
        adapter.notifyDataSetChanged()
        resetProgress()
        lastNotifKey = ""
        linkOnTv = true
        linkDurSec = 0
        val gen = ++linkGen
        if (!h.live) readLinkDuration(h.sendUrl, gen)
        tvNowPlaying.text = h.title
        setNowArtist(null)
        nowBigArt.tag = null; nowBigArt.visibility = View.GONE
        linkTitleNow = h.title; linkIsLive = h.live
        linkUrlNow = h.url; updateNowFav(); updateMiniCompact()
        setStatus("✅ Video del navegador en el TV")
    }

    // ------------------------------------------------- [UPDATE-2] Aviso de versión nueva al abrir la app

    private var updateAsked = false

    /** Una vez al abrir la app (y como mucho cada 6 h) mira el último Release; si es más nuevo, avisa. Sin conexión: silencio. */
    private fun maybeAnnounceUpdate() {
        val sp = getSharedPreferences("castv", MODE_PRIVATE)
        if (!sp.getBoolean("upd_notify", true)) return
        val now = System.currentTimeMillis()
        if (now - sp.getLong("upd_last", 0L) < 6L * 3600_000L) return
        thread {
            val r = try { Updater.check(this) } catch (e: Exception) { return@thread }
            val rel = r.release
            runOnUiThread {
                if (isFinishing || isDestroyed || !r.ok || rel == null) return@runOnUiThread
                if (!r.newer) {
                    sp.edit().putLong("upd_last", now).apply()
                    return@runOnUiThread
                }
                // "Más tarde" reciente para esta misma versión: no molestar
                if (sp.getString("upd_later_tag", "") == rel.tag && now < sp.getLong("upd_later_until", 0L)) {
                    sp.edit().putLong("upd_last", now).apply()
                    return@runOnUiThread
                }
                // si ya se salió de esta pantalla (p. ej. a un video), no se muestra y se intenta en la próxima apertura
                if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@runOnUiThread
                sp.edit().putLong("upd_last", now).apply()
                showUpdateNotice(rel, sp)
            }
        }
    }

    private fun showUpdateNotice(rel: Updater.Release, sp: android.content.SharedPreferences) {
        val installed = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }
        val mb = String.format(java.util.Locale.US, "%.1f", rel.size / 1_000_000.0)
        val later = {
            sp.edit().putString("upd_later_tag", rel.tag)
                .putLong("upd_later_until", System.currentTimeMillis() + 24L * 3600_000L).apply()
        }
        AlertDialog.Builder(this)
            .setTitle("🆕 Hay una versión nueva")
            .setMessage("Instalada: $installed\nNueva: ${rel.tag} ($mb MB)\n\n¿Quieres actualizar ahora?")
            .setPositiveButton("Actualizar ahora") { _, _ ->
                // Ajustes abre directo la búsqueda de actualización (muestra tamaño, notas y aviso de datos móviles)
                startActivityForResult(
                    Intent(this, SettingsActivity::class.java).putExtra("autoUpdate", true), reqSettings)
            }
            .setNegativeButton("Más tarde") { _, _ -> later() }
            .setOnCancelListener { later() }
            .show()
    }

    private fun startPlayback(item: MediaItem, resumeAt: Int = 0, avisar: Boolean = false, copia: Int = 0) {
        if (!item.isMusic && outPhone) {
            playVideoOnPhone(item, resumeAt)
            return
        }
        // [SEMAFORO-2] video elegido a mano para el TV: se revisa antes de tocar lo que suena. El avance solo no pregunta
        val extTv = MediaScanner.extFor(item.name, item.isMusic)
        if (avisar && !item.isMusic && TvController.tvIp != null && (extTv == "mp4" || extTv == "m4v")) {
            thread {
                val aviso = SemaforoAviso.revisarLocal(this, Uri.parse(item.uriString))
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (aviso == null) startPlayback(item, resumeAt)
                    else {
                        val convertir = {
                            TvConvert.show(this, Uri.parse(item.uriString), prettyTitle(item)) { n ->
                                // si mientras convertía se cambió la salida al teléfono, no se manda nada
                                if (!outPhone) startPlayback(item, resumeAt, false, n)
                                else toast("La copia para la TV está lista: cambia la salida a TV y elige el video")
                            }
                        }
                        SemaforoAviso.mostrar(this, aviso, convertir) { startPlayback(item, resumeAt) }
                    }
                }
            }
            return
        }
        playingItem = item
        Party.waiting = false; Party.now = prettyTitle(item)   // [FIESTA-27a]
        Zap.nowTitle = null; linkOnTv = false; linkDurSec = 0   // [PAUSA-1] lo nuevo reemplaza al enlace
        Store.registerPlay(item)
        pendingResume = resumeAt
        resumeTries = 0
        manualStop = false
        wasPlaying = false
        playStartedAt = SystemClock.elapsedRealtime()
        tvNowPlaying.text = prettyTitle(item)
        bindNowPlaying(item)
        resetProgress()
        adapter.playingId = item.id
        adapter.playingMusic = item.isMusic
        adapter.playingLocal = item.isMusic && outPhone
        adapter.notifyDataSetChanged()
        if (item.isMusic && outPhone) {
            startLocal(item, resumeAt)
            return
        }
        // El TV solo lee mp3 y mp4: los demás formatos (.opus, .m4a, .mkv...) se saltan
        val tvExt = MediaScanner.extFor(item.name, item.isMusic)
        if (tvExt != "mp3" && tvExt != "mp4" && tvExt != "m4v") {
            if (unsupportedSkips < 10) {
                unsupportedSkips++
                step(1)
                setStatus("⚠️ El TV solo lee mp3 y mp4. Se saltó .$tvExt")
            } else {
                unsupportedSkips = 0
                setStatus("⚠️ El TV solo lee mp3 y mp4 (.$tvExt)")
            }
            return
        }
        unsupportedSkips = 0
        if (ServerState.error != null) {
            setStatus("⚠️ Sin puerto libre (8000-8010): el TV no podrá leer el archivo")
            warnIfPortBusy()
            return
        }
        stopLocal()
        setStatus("🚀 Enviando al TV...")

        thread {
            val phoneIp = getLocalIpAddress()
            if (TvController.tvIp == null) {
                runOnUiThread { setStatus("⚠️ TV no encontrado todavía. Espera unos segundos o usa Más › Elegir TV.") }
                return@thread
            }
            if (phoneIp == null) {
                runOnUiThread { setStatus("⚠️ No se pudo determinar la red. Conéctate al mismo Wi-Fi que el TV.") }
                return@thread
            }
            val kind = if (item.isMusic) "audio" else "video"
            val ext = MediaScanner.extFor(item.name, item.isMusic)
            val mime = if (copia > 0) "video/mp4" else MediaScanner.mimeFor(item.name, item.isMusic)
            val mediaUrl = if (copia > 0) TvSend.convUrl(phoneIp, copia)   // [SEMAFORO-3]
                else TvSend.mediaUrl(phoneIp, kind, item.id, ext)   // [Etapa 14-C]
            val ok = TvController.setUriAndPlay(mediaUrl, prettyTitle(item), mime, item.isMusic)
            if (ok) SendHistory.add(applicationContext, SendHistory.local(item.id, item.isMusic, prettyTitle(item)))   // [ENVIOS-TV-1]
            if (ok && copia == 0 && !item.isMusic) watchSubs(item)   // [TV-SUBS-2]
            playStartedAt = SystemClock.elapsedRealtime()
            runOnUiThread {
                setStatus(
                    if (!ok) "❌ No se pudo enviar al TV. ¿Está encendido y en el mismo Wi-Fi? Revisa Más › Elegir TV."
                    else if (resumeAt > 0) "⏩ Retomando en ${fmt(resumeAt)}"
                    else "✅ Reproduciendo en el TV"
                )
            }
        }
    }

    /** [TV-SUBS-2] Si el video salió con subtítulo y la TV no lo pidió en 14 s, ofrece una copia con los subtítulos pegados a la imagen. */
    private fun watchSubs(item: MediaItem) {
        val key = "/video/${item.id}."
        if (TvSubs.cuesFor(key) == null) return
        thread {
            var waited = 0
            while (waited < 14 && !TvSubs.wasFetched(key)) {
                try { Thread.sleep(1000) } catch (e: InterruptedException) { return@thread }
                waited++
            }
            if (TvSubs.wasFetched(key)) { DebugLog.add("TV SUBS: la TV pidió el subtítulo"); return@thread }
            val cues = TvSubs.cuesFor(key) ?: return@thread
            DebugLog.add("TV SUBS: la TV no pidió el subtítulo en 14 s")
            runOnUiThread {
                if (isFinishing || isDestroyed || outPhone || playingItem?.id != item.id) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("La TV no mostró los subtítulos")
                    .setMessage("Esta TV no los pide por DLNA. Puedo hacer una copia con los subtítulos pegados a la imagen y mandarla en su lugar (se convierte en el teléfono: tarda y gasta batería). El original no se toca.")
                    .setNegativeButton("Así está bien", null)
                    .setPositiveButton("Quemar y enviar") { _, _ ->
                        TvConvert.showBurn(this, Uri.parse(item.uriString), prettyTitle(item), cues) { n ->
                            if (!outPhone) startPlayback(item, lastPos, false, n)
                            else toast("La copia para la TV está lista: cambia la salida a TV y elige el video")
                        }
                    }
                    .show()
            }
        }
    }

    /** [LLEVAR-TV-1] Al cambiar la salida a TV con una pista sonando en el teléfono: ofrece seguir en el TV desde el mismo punto (lo contrario de TRAER-1). Solo si ya hay un TV elegido. */
    private fun offerSendToTv(item: MediaItem, pos: Int) {
        if (TvController.tvIp == null) return
        AlertDialog.Builder(this)
            .setTitle("¿Seguir escuchando en el TV?")
            .setMessage("«${prettyTitle(item)}» sonaba en el teléfono (${fmt(pos)}). ¿Pasarla al TV desde ese punto?")
            .setPositiveButton("Sí, pasar") { _, _ -> TvElegir.antesDeEnviar(this) { startPlayback(item, pos) } }
            .setNegativeButton("No", null)
            .show()
    }

    /** [TRAER-1] Al cambiar la salida a Teléfono con una pista o video sonando en el TV: ofrece seguir aquí desde el mismo punto. */
    private fun offerBringToPhone() {
        val item = playingItem ?: return
        val pos = if (lastDur > 0 && lastPos >= lastDur - 5) 0 else lastPos
        AlertDialog.Builder(this)
            .setTitle(if (item.isMusic) "¿Seguir escuchando aquí?" else "¿Seguir viendo aquí?")
            .setMessage("«${prettyTitle(item)}» está en el TV (${fmt(pos)}). ¿Pasarlo al teléfono desde ese punto?")
            .setPositiveButton("Sí, pasar") { _, _ ->
                // el video detiene el TV en playVideoOnPhone; la música, en startLocal
                if (item.isMusic) startPlayback(item, pos) else playVideoOnPhone(item, pos)
            }
            .setNegativeButton("No", null)
            .show()
    }

    /** IP del teléfono en la interfaz que realmente llega al TV (no la de datos móviles). */
    private fun getLocalIpAddress(): String? = CastvNet.localIpAddress(TvController.tvIp)

    // ------------------------------------------- Monitor: progreso + auto-avance

    private fun monitorLoop() {
        var tick = 0
        while (monitoring) {
            try {
                if (localActive) {
                    pollLocal(tick)
                } else if (TvController.tvIp == null) {
                    if (tick % 5 == 0) {
                        val pref = getSharedPreferences("castv", MODE_PRIVATE).getString("tvIp", null)
                        val found = TvController.discoverTv(preferIp = pref)
                        if (found) {
                            tvFails = 0
                            tvOnline = true
                            tvMissingShown = false
                        }
                        val label = if (TvController.tvName.isNotEmpty()) TvController.tvName
                                    else (TvController.tvIp ?: "")
                        // [PULIDO-2a] "No se encontró el TV" se avisa una sola vez, no cada 5 s.
                        // [SALIDA-INI-1] En modo Teléfono se sigue buscando el TV, pero sin avisos en pantalla.
                        val say = !outPhone && (found || !tvMissingShown)
                        if (!found && !outPhone) tvMissingShown = true
                        runOnUiThread {
                            if (found) updateOutputButton()
                            if (say) setStatus(
                                if (found) "✅ TV encontrado: $label"
                                else "⚠️ No se encontró el TV. Reintentando..."
                            )
                        }
                    }
                } else {
                    poll(tick)
                }
                updateMiniCompact()   // [PULIDO-2b]
                checkSleep()
                runOnUiThread { autoTvConnected() }   // [AUTOMAT-28]
            } catch (e: Exception) { DebugLog.err("MAIN poll", e) }
            tick++
            try { Thread.sleep(1000) } catch (e: InterruptedException) { return }
        }
    }

    private fun poll(tick: Int) {
        val info = TvController.getPositionInfo()
        if (info == null) {
            // Sin respuesta: ¿está apagado el TV / cambió de IP? Tras varios intentos se vuelve a buscar.
            if (TvController.isReachable()) {
                tvFails = 0
            } else {
                tvFails++
                if (tvOnline && tvFails >= 3) {
                    tvOnline = false
                    runOnUiThread { updateOutputButton() }
                }
                if (tvFails >= 8) {
                    tvFails = 0
                    TvController.tvIp = null
                    runOnUiThread { setStatus("⚠️ Se perdió la conexión con el TV. Buscándolo de nuevo...") }
                    return
                }
            }
        }
        if (info != null) {
            tvFails = 0
            if (!tvOnline) {
                tvOnline = true
                runOnUiThread { updateOutputButton() }
            }
            val (pos, rawDur) = info
            val dur = if (rawDur > 0) rawDur else (playingItem?.durationSec ?: (if (linkOnTv) linkDurSec else 0))   // [PROG-1d]
            lastPos = pos
            lastDur = dur
            runOnUiThread {
                if (!userSeeking && (playingItem != null || linkOnTv)) {   // [PROG-1] también con un enlace en el TV
                    if (dur > 0) {
                        seekBar.isEnabled = true
                        seekBar.max = dur
                        seekBar.progress = minOf(pos, dur)
                        tvDuration.text = fmt(dur)
                    } else {
                        seekBar.isEnabled = false
                        tvDuration.text = if (linkOnTv && linkIsLive) "En vivo" else "--:--"   // [NOW-1]
                    }
                    tvElapsed.text = fmt(pos)
                }
            }
        }

        if (tick % 4 == 1 && !volTouching) {
            val v = TvController.getVolume()
            if (v != null) runOnUiThread { if (!volTouching) volSeek.progress = v }
        }

        if (tick % 2 != 0) return
        val state = TvController.getTransportState()
        tvPlaying = state == "PLAYING"
        refreshNotification()
        checkAutoResend(state)   // [AUTO-REENVIO-1]

        // Retomar donde se dejó: en cuanto el TV ya está reproduciendo, salta al segundo guardado
        val resume = pendingResume
        if (resume > 0 && state == "PLAYING" &&
            SystemClock.elapsedRealtime() - playStartedAt > 1500) {
            val ok = TvController.seek(resume)
            if (ok || ++resumeTries >= 3) pendingResume = 0
        }

        if (SystemClock.elapsedRealtime() - playStartedAt < 4000) return

        if (state == "PLAYING") {
            wasPlaying = true
            if (tick % 6 == 0) saveProgress()
        } else if (state == "STOPPED" && wasPlaying) {
            wasPlaying = false
            if (!manualStop) {
                playingItem?.let { Store.clearResume(it) }   // terminó: ya no hay nada que continuar
                runOnUiThread {
                    adapter.notifyDataSetChanged()
                    advanceAfterEnd()
                }
            }
        }
    }

    /** [AUTO-REENVIO-1] Si un canal en vivo que sonaba en el TV se detiene justo después de un atasco del canal en el
     *  teléfono (corte de red, pantalla bloqueada…), se reenvía solo, una vez por corte (tope: 2 cada 10 min).
     *  No actúa si la TV se detuvo por otra razón (control remoto, cambio de entrada), si hay pausa, o si tú detuviste
     *  el canal. Se llama desde poll(), cada 2 s, en el hilo del monitor. */
    private fun checkAutoResend(state: String) {
        val url = linkUrlNow
        val title = linkTitleNow
        if (!linkOnTv || !linkIsLive || url.isNullOrEmpty() || title == null || outPhone || localActive) {
            reSeenPlaying = false; reStopAt = 0L
            return
        }
        if (state == "PLAYING") { reSeenPlaying = true; reStopAt = 0L; return }
        if (state != "STOPPED") { if (state != "UNKNOWN") reStopAt = 0L; return }   // pausa u otro estado: no se toca
        if (!reSeenPlaying || reBusy) return
        val nowMs = System.currentTimeMillis()
        if (reStopAt == 0L) reStopAt = nowMs
        if (nowMs - reStopAt < 3000L) return   // el instante entre Stop y Play de un cambio de canal no cuenta
        val stall = MediaServer.lastLiveStallMs
        if (stall == 0L || stall < reStopAt - 60_000L) {
            // sin atasco a la vista: se espera un poco por si el aviso llega después; pasado ese tiempo, se deja en paz
            if (nowMs - reStopAt > 45_000L) {
                DebugLog.add("AUTO-REENVIO: la TV se detuvo sin atasco del canal; no se reenvía")
                reSeenPlaying = false; reStopAt = 0L
            }
            return
        }
        val now = SystemClock.elapsedRealtime()
        reTimes.removeAll { now - it > 600_000L }
        if (reTimes.size >= 2) {
            DebugLog.add("AUTO-REENVIO: ya se reenvió 2 veces en 10 min; no se insiste")
            reSeenPlaying = false; reStopAt = 0L
            return
        }
        reTimes.add(now)
        reBusy = true; reSeenPlaying = false; reStopAt = 0L
        DebugLog.add("AUTO-REENVIO: la TV cortó '$title' tras un atasco del canal; se reenvía")
        runOnUiThread { setStatus("🔄 Reconectando el canal…") }
        thread {
            try {
                val why = Zap.sendUrl(this, title, url)
                if (why != null) {
                    DebugLog.add("AUTO-REENVIO: falló: $why")
                    runOnUiThread { setStatus("⚠️ No pude reconectar el canal: $why") }
                }
            } finally { reBusy = false }
        }
    }

    // ------------------------------------- Notificación con controles

    private fun localIsPlaying(): Boolean =
        try { localPlayer?.isPlaying == true } catch (e: Exception) { false }

    /** Pausa / reanuda, ya sea en el teléfono o en el TV. */
    private fun togglePlayPause() {
        cancelSleepFade()   // [FUNDIDO-1]
        if (localActive) {
            if (localIsPlaying()) {
                withLocal { it.pause() }
                saveProgress()
                updateQuickIcon(false)
            } else {
                pausedByFocus = false
                withLocal { it.start() }
                applySpeed()
                updateQuickIcon(true)
            }
        } else {
            val playingNow = tvPlaying
            manualStop = false
            thread { if (playingNow) TvController.pause() else TvController.play() }
            updateQuickIcon(!playingNow)
        }
        lastNotifKey = ""   // fuerza refrescar el botón en el próximo ciclo
    }

    private fun currentlyPlaying(): Boolean = if (localActive) localIsPlaying() else tvPlaying

    private fun seekToSec(t: Int) {
        if (localActive) withLocal { it.seekTo(t * 1000) } else thread { TvController.seek(t) }
    }

    /** Nombre sin extensión ni etiquetas tipo "(MP3_160K)". */
    private fun prettyTitle(name: String): String {
        var t = name.substringBeforeLast('.', name)
        t = t.replace(Regex("\\(?MP3_\\d+K\\)?", RegexOption.IGNORE_CASE), "")
        return t.trim().trimEnd('_', '-', ' ').ifEmpty { name }
    }

    private val monthsEs = arrayOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
    private val hashNameRe = Regex("^[0-9a-fA-F]{20,}$")
    private val waNameRe = Regex("^(VID|AUD|PTT)-(\\d{4})(\\d{2})(\\d{2})-WA(\\d+)$", RegexOption.IGNORE_CASE)

    private fun shortDate(sec: Long): String {
        val c = java.util.Calendar.getInstance().apply { timeInMillis = sec * 1000 }
        return "${c.get(java.util.Calendar.DAY_OF_MONTH)} ${monthsEs[c.get(java.util.Calendar.MONTH)]} ${c.get(java.util.Calendar.YEAR)}"
    }

    /** Nombre para mostrar: si el archivo se llama con un código largo (cámara, descargas) o es de WhatsApp,
     *  se muestra algo legible como "Video Camera 16 nov 2026 (8bc7)". */
    private fun prettyTitle(item: MediaItem): String {
        if (item.title.isNotBlank()) return item.title   // [EDITAR-TAG-1]
        val base = prettyTitle(item.name)
        waNameRe.matchEntire(base)?.let { m ->
            val kind = when (m.groupValues[1].uppercase()) {
                "VID" -> "Video"
                "PTT" -> "Nota de voz"
                else -> "Audio"
            }
            val mon = monthsEs.getOrElse((m.groupValues[3].toIntOrNull() ?: 0) - 1) { "?" }
            val day = m.groupValues[4].toIntOrNull() ?: 0
            return "WhatsApp $kind: $day $mon ${m.groupValues[2]} (${m.groupValues[5]})"
        }
        if (hashNameRe.matches(base)) {
            val kind = if (item.isMusic) "Audio" else "Video"
            val folder = item.folder.substringAfterLast('/')
            val where = if (folder.isNotBlank() && folder != "(raíz)") " $folder" else ""
            val date = if (item.dateAdded > 0) " " + shortDate(item.dateAdded) else ""
            return "$kind$where$date (${base.takeLast(4)})"
        }
        return base
    }

    private fun updateSessionState(playing: Boolean) {
        val st = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_SEEK_TO
        try {
            mediaSession?.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(actions)
                    .setState(st, lastPos * 1000L, if (playing) 1f else 0f)
                    .build()
            )
        } catch (e: Exception) { DebugLog.err("MAIN sesion-estado", e) }
    }

    private fun refreshNotification() {
        val item = playingItem
        if (item == null) {   // [NOW-1] canal o enlace en el TV: no hay MediaItem, pero la notificación debe mostrarlo
            if (linkOnTv) refreshLinkNotification()
            return
        }
        val playing = currentlyPlaying()
        updateQuickIcon(playing)
        updateSessionState(playing)
        val cover = Thumbs.cached(item)
        val dur = if (lastDur > 0) lastDur else item.durationSec
        val key = "${item.id}|${item.isMusic}|$playing|$localActive|${cover != null}|${dur > 0}"
        if (key == lastNotifKey) return
        lastNotifKey = key

        val title = prettyTitle(item)
        val where = if (localActive) "teléfono" else "TV"
        CastvWidget.push(this, title, if (playing) "Sonando en el $where" else "En pausa · $where", playing)   // [WIDGET-1]
        try {
            val md = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "CASTV · $where")
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, dur * 1000L)
            if (cover != null) md.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cover)
            mediaSession?.setMetadata(md.build())
            mediaSession?.isActive = true
        } catch (e: Exception) { DebugLog.err("MAIN sesion-datos", e) }

        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        fun act(action: String, req: Int) =
            PendingIntent.getBroadcast(this, req, Intent(action).setPackage(packageName), flags)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            flags
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setLargeIcon(cover)
            .setContentText(if (playing) "Sonando en el $where" else "En pausa · $where")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Anterior", act(ACT_PREV, 1))
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pausa" else "Reproducir", act(ACT_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "Siguiente", act(ACT_NEXT, 3))
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(1, n)
        } catch (e: Exception) { DebugLog.err("MAIN aviso", e) }
    }

    /** [NOW-1] Notificación de un canal o enlace que está en el TV (sin carátula; solo Pausa/Reproducir). */
    private fun refreshLinkNotification() {
        val playing = tvPlaying
        updateQuickIcon(playing)
        updateSessionState(playing)
        val title = linkTitleNow ?: "Enlace en el TV"
        val zapOn = Zap.matches(linkTitleNow)   // [ZAP-1] ⏮ ⏭ en la notificación del canal
        val hasCh = linkOnTv && linkUrlNow != null   // [FAV-REPRO-3]
        val key = "link|$title|$playing|$linkIsLive|$zapOn|$hasCh|$tvFavNow"
        if (key == lastNotifKey) return
        lastNotifKey = key
        CastvWidget.push(this, title, if (playing) (if (linkIsLive) "En vivo en el TV" else "Sonando en el TV") else "En pausa · TV", playing)   // [WIDGET-1]
        try {
            val md = MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "CASTV · TV")
            mediaSession?.setMetadata(md.build())
            mediaSession?.isActive = true
        } catch (e: Exception) { DebugLog.err("MAIN sesion-tv", e) }
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val toggle = PendingIntent.getBroadcast(this, 2, Intent(ACT_TOGGLE).setPackage(packageName), flags)
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            flags
        )
        val nb = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(if (playing) (if (linkIsLive) "En vivo en el TV" else "Sonando en el TV") else "En pausa · TV")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (zapOn) nb.addAction(android.R.drawable.ic_media_previous, "Anterior",
            PendingIntent.getBroadcast(this, 1, Intent(ACT_PREV).setPackage(packageName), flags))
        nb.addAction(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (playing) "Pausa" else "Reproducir", toggle
        )
        if (zapOn) nb.addAction(android.R.drawable.ic_media_next, "Siguiente",
            PendingIntent.getBroadcast(this, 3, Intent(ACT_NEXT).setPackage(packageName), flags))
        if (hasCh) nb.addAction(   // [FAV-REPRO-3] ★ en la notificación (cuarto botón; se ve al expandirla)
            if (tvFavNow) android.R.drawable.btn_star_big_on else android.R.drawable.btn_star_big_off,
            if (tvFavNow) "Quitar de favoritos" else "Favorito",
            PendingIntent.getBroadcast(this, 4, Intent(ACT_FAV).setPackage(packageName), flags))
        val n = nb.setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(*(if (zapOn) intArrayOf(0, 1, 2) else intArrayOf(0)))
            )
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(1, n)
        } catch (e: Exception) { DebugLog.err("MAIN aviso", e) }
    }

    /** Al cerrar la app, la notificación vuelve a ser la sencilla del servicio. */
    private fun postDefaultNotification() {
        CastvWidget.reset(this)   // [WIDGET-1]
        try {
            val n = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("CASTV activo")
                .setContentText("Listo para transmitir al TV")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build()
            getSystemService(NotificationManager::class.java).notify(1, n)
        } catch (e: Exception) { DebugLog.err("MAIN aviso", e) }
    }

    // ------------------------------------- Reproducción en el teléfono

    /** [INCOG-2] Muestra u oculta el 🕵️‍♂️ de la barra superior según el modo incógnito. */
    private fun updateIncogBadge() {
        if (::tvIncog.isInitialized) tvIncog.visibility = if (Store.incognito) View.VISIBLE else View.GONE
    }

    private fun updateOutputButton() {
        btnOutput.setImageResource(if (outPhone) R.drawable.ic_phone else R.drawable.ic_tv)
        // cian = teléfono · blanco = TV conectado · ámbar = buscando / sin conexión con el TV
        val outTint = when {
            outPhone -> accentColor()
            tvOnline -> col(R.color.vlc_text)
            else -> 0xFFFFB74D.toInt()
        }
        btnOutput.imageTintList = ColorStateList.valueOf(outTint)
        tvOutputLabel?.text = if (outPhone) "Teléfono" else "TV"   // [SALIDA-ETIQUETA-1] nombre corto de la salida, del mismo color que el icono
        tvOutputLabel?.setTextColor(outTint)
    }

    private fun withLocal(block: (MediaPlayer) -> Unit) {
        val mp = localPlayer
        if (!localActive || mp == null || !localPrepared) return
        try { block(mp) } catch (e: Exception) { }
    }

    /** [REMOTO-1b] Si se sube el volumen con el TV en silencio, se quita el silencio (el icono vuelve a 🔊). */
    private fun leaveMuteIfRaised(v: Int) {
        if (!localActive && muted && v > 0) {
            muted = false
            volBeforeMute = -1
            btnMute.setImageResource(R.drawable.ic_vol_on)
        }
    }

    private fun applyLocalVolume() {
        val v = if (muted) 0f else parejoVol   // [VOLUMEN-2]
        try { localPlayer?.setVolume(v, v) } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun startLocal(item: MediaItem, resumeAt: Int) {
        val xo = gapXfOld.takeIf { it != null && it === localPlayer }   // [GAPLESS-1] viene de un fundido
        gapXfOld = null
        val prevPv = parejoVol   // [VOLUMEN-2] con el que sonaba la pista anterior (para el fundido)
        parejoApply(item)
        val pre = if (resumeAt == 0) nextTrack.take(item, localPlayer) else { nextTrack.discard(localPlayer); null }   // [GAPLESS-1]
        stopLocal(if (pre != null) xo else null)
        // Si el TV estaba reproduciendo algo, se detiene: ahora suena en el teléfono
        thread { try { if (TvController.tvIp != null) TvController.stop() } catch (e: Exception) { } }
        audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        pausedByFocus = false
        pendingResume = 0   // el salto se hace aquí mismo, no hace falta esperar al TV

        if (pre != null) {   // [GAPLESS-1] sin pausa o fundido: la pista ya está preparada (y, sin pausa, ya sonando)
            localPlayer = pre
            localPrepared = true
            localActive = true
            try {
                pre.setOnCompletionListener { p -> if (localPlayer === p) onLocalCompleted() }
                pre.setOnErrorListener { p, _, _ ->
                    if (localPlayer === p) {
                        stopLocal()
                        adapter.playingLocal = false
                        adapter.notifyDataSetChanged()
                        setStatus("❌ No se pudo reproducir en el teléfono (formato no compatible o archivo dañado)")
                    }
                    true
                }
                if (xo != null) pre.setVolume(0f, 0f) else applyLocalVolume()
                if (!pre.isPlaying) pre.start()
                attachEffects(pre)
                applySpeed()
                wasPlaying = true
                if (xo != null) PlayerCore.startXfade(xo, pre, PlayerCore.xfadeSec(this) * 1000L, prevPv) { if (muted) 0f else parejoVol }   // [VOLUMEN-2]
                setStatus("✅ Reproduciendo en el teléfono")
                gapStart()
                return
            } catch (e: Exception) {
                try { pre.release() } catch (e2: Exception) { }
                localPlayer = null
                localPrepared = false
                localActive = false
                try { xo?.release() } catch (e2: Exception) { }
            }
        }

        val mp = MediaPlayer()
        localPlayer = mp
        localPrepared = false
        localActive = true
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
            mp.setDataSource(this, Uri.parse(item.uriString))
            mp.setOnPreparedListener { p ->
                if (localPlayer === p) {
                    localPrepared = true
                    if (resumeAt > 0) p.seekTo(resumeAt * 1000)
                    applyLocalVolume()
                    p.start()
                    attachEffects(p)
                    applySpeed()
                    wasPlaying = true
                    gapStart()   // [GAPLESS-1]
                    setStatus(if (resumeAt > 0) "⏩ Retomando en ${fmt(resumeAt)} (teléfono)"
                              else "✅ Reproduciendo en el teléfono")
                }
            }
            mp.setOnCompletionListener { p ->
                if (localPlayer === p) onLocalCompleted()
            }
            mp.setOnErrorListener { p, _, _ ->
                if (localPlayer === p) {
                    stopLocal()
                    adapter.playingLocal = false
                    adapter.notifyDataSetChanged()
                    setStatus("❌ No se pudo reproducir en el teléfono (formato no compatible o archivo dañado)")
                }
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            stopLocal()
            adapter.playingLocal = false
            adapter.notifyDataSetChanged()
            setStatus("❌ No se pudo abrir el archivo en el teléfono. Prueba con otro.")
        }
    }

    @Suppress("DEPRECATION")
    private fun stopLocal(keep: MediaPlayer? = null) {   // [GAPLESS-1] keep = el que baja en un fundido (lo suelta el fundido)
        abReset()   // [AB-MUSICA-1] cambiar de pista, detener o pasar al TV apaga el A-B
        gapStop()   // [GAPLESS-1]
        val mp = localPlayer
        nextTrack.discard(mp)   // [GAPLESS-1] la siguiente preparada (y su enlace) se sueltan antes que esta
        PlayerCore.cancelXfade()
        localPlayer = null
        localActive = false
        localPrepared = false
        pausedByFocus = false
        releaseEffects()
        if (mp != null && mp !== keep) {
            try { mp.release() } catch (e: Exception) { }
            audioManager.abandonAudioFocus(focusListener)
        }
    }

    private fun onLocalCompleted() {
        gapSettle()   // [GAPLESS-1]
        playingItem?.let { Store.clearResume(it) }
        wasPlaying = false
        adapter.notifyDataSetChanged()
        advanceAfterEnd()
    }

    private fun pollLocal(tick: Int) {
        val mp = localPlayer ?: return
        if (!localPrepared) return
        val pos = mp.currentPosition / 1000
        val rawDur = mp.duration / 1000
        val dur = if (rawDur > 0) rawDur else (playingItem?.durationSec ?: 0)
        lastPos = pos
        lastDur = dur
        runOnUiThread {
            if (!userSeeking && playingItem != null) {
                if (dur > 0) {
                    seekBar.isEnabled = true
                    seekBar.max = dur
                    seekBar.progress = minOf(pos, dur)
                    tvDuration.text = fmt(dur)
                } else {
                    seekBar.isEnabled = false
                    tvDuration.text = "--:--"
                }
                tvElapsed.text = fmt(pos)
            }
        }
        if (tick % 4 == 1 && !volTouching) {
            val mx = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (mx > 0) runOnUiThread { if (!volTouching) volSeek.progress = cur * 100 / mx }
        }
        if (mp.isPlaying) {
            wasPlaying = true
            if (tick % 6 == 0) saveProgress()
        }
        refreshNotification()
    }

    // ------------------------------------- Favoritos, continuar, cola

    private fun bindThumb(item: MediaItem, thumb: ImageView) {
        if (item.id < 0L) { bindPhotoThumb(item, thumb); return }   // [UNIR-6]
        val tkey = Thumbs.key(item)
        thumb.tag = tkey
        val cached = Thumbs.cached(item)
        if (cached != null) {
            thumb.setImageBitmap(cached)
            thumb.visibility = View.VISIBLE
        } else {
            thumb.setImageDrawable(null)
            thumb.visibility = View.GONE
            if (!Thumbs.isKnownMissing(item)) {
                Thumbs.load(this, item) { bmp ->
                    if (bmp != null && thumb.tag == tkey) {
                        thumb.setImageBitmap(bmp)
                        thumb.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    /** [UNIR-6] Miniatura de una foto de Unir: se lee pequeña en un hilo y se guarda para no repetirla. */
    private fun bindPhotoThumb(item: MediaItem, thumb: ImageView) {
        val key = "ph" + item.id
        thumb.tag = key
        val have = photoThumbs[item.id]
        if (have != null) {
            thumb.setImageBitmap(have)
            thumb.visibility = View.VISIBLE
            return
        }
        thumb.setImageDrawable(null)
        thumb.visibility = View.GONE
        val u = joinPhotos[item.id] ?: return
        thread {
            var bmp: android.graphics.Bitmap? = null
            try {
                val opt = android.graphics.BitmapFactory.Options()
                opt.inJustDecodeBounds = true
                contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opt) }
                var sample = 1
                while (maxOf(opt.outWidth, opt.outHeight) / sample > 400) sample *= 2
                val dec = android.graphics.BitmapFactory.Options()
                dec.inSampleSize = sample
                contentResolver.openInputStream(u)?.use { bmp = android.graphics.BitmapFactory.decodeStream(it, null, dec) }
            } catch (e: Throwable) { }
            val got = bmp
            if (got != null) runOnUiThread {
                photoThumbs[item.id] = got
                if (thumb.tag == key) {
                    thumb.setImageBitmap(got)
                    thumb.visibility = View.VISIBLE
                }
            }
        }
    }

    /** Carátula + estrella del mini reproductor de abajo. */
    private fun bindNowPlaying(item: MediaItem) {
        nowThumbBox.visibility = View.VISIBLE
        nowIcon.setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
        bindThumb(item, nowThumb)
        bindBigArt(item)   // [UI-3a]
        setNowArtist(item)   // [PLAYER-ARTISTA-1]
        updateNowFav()
    }

    /** [PLAYER-ARTISTA-1] Artista y álbum debajo de la carátula del panel expandido (solo música con datos; con `null` se oculta). */
    private fun setNowArtist(item: MediaItem?) {
        val tv = tvNowArtist ?: return
        val sub = if (item != null && item.isMusic) listOf(item.artist, item.album).filter { it.isNotBlank() }.joinToString(" · ") else ""
        tv.text = sub
        tv.visibility = if (sub.isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * [ARTE-DESENF-1] Con «Carátula con fondo desenfocado» encendido, la carátula ocupa todo el ancho y detrás se ve ella misma
     * borrosa y oscurecida (esquinas redondeadas); apagado, queda como antes: del ancho de la imagen, centrada, con su fondo de siempre.
     */
    private fun styleBigArt(art: android.graphics.Bitmap) {
        val lp = nowBigArt.layoutParams
        val back = if (ArtBlur.on(this)) ArtBlur.backdrop(art) else null
        if (back != null) {
            lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
            nowBigArt.adjustViewBounds = false
            nowBigArt.background = back
            val r = 12f * resources.displayMetrics.density
            nowBigArt.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
            }
            nowBigArt.clipToOutline = true
        } else {
            lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            nowBigArt.adjustViewBounds = true
            nowBigArt.setBackgroundResource(R.drawable.bg_thumb)
            nowBigArt.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            nowBigArt.clipToOutline = true
        }
        nowBigArt.layoutParams = lp
    }

    /** [UI-3a] Carátula grande del panel expandido: la nítida si ya está, o la miniatura mientras llega. */
    private fun bindBigArt(item: MediaItem) {
        val tkey = Thumbs.key(item)
        nowBigArt.tag = tkey
        val big = Thumbs.cachedBig(item)
        val first = big ?: Thumbs.cached(item)
        if (first != null) {
            val shown = trimBars(first)   // [INTERFAZ-f]
            nowBigArt.setImageBitmap(shown)
            styleBigArt(shown)   // [ARTE-DESENF-1]
            nowBigArt.visibility = View.VISIBLE
        } else {
            nowBigArt.setImageDrawable(null)
            nowBigArt.visibility = View.GONE
        }
        if (big != null) return
        Thumbs.loadBig(this, item) { bmp ->
            if (nowBigArt.tag != tkey) return@loadBig   // ya cambió la canción o llegó un canal
            val show = bmp ?: Thumbs.cached(item)
            if (show != null) {
                val shown = trimBars(show)   // [INTERFAZ-f]
                nowBigArt.setImageBitmap(shown)
                styleBigArt(shown)   // [ARTE-DESENF-1]
                nowBigArt.visibility = View.VISIBLE
            }
        }
    }

    /**
     * [UI-3b] Pantalla completa "Reproduciendo": una ventana propia que refleja el panel del mini reproductor
     * (título, carátula, progreso, ▶/⏸, ★, repetir) y manda sus toques a los mismos botones, así que la
     * reproducción no cambia. Se cierra con ⌄ o con "atrás".
     */
    private fun showFullPlayer() {
        if (playingItem == null && !linkOnTv) { toast("No hay nada reproduciéndose"); return }
        fullDialog?.dismiss()
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        val bgTv = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.colorBackground, bgTv, true)
        val ripple = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
        val lin = android.widget.LinearLayout.LayoutParams.MATCH_PARENT
        val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(bgTv.data)
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
            val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(20) + b.left, dp(12) + b.top, dp(20) + b.right, dp(20) + b.bottom)
            ins
        }

        fun imgBtn(res: Int, desc: String, h: Int, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(res)
            contentDescription = desc
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(ripple.resourceId)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = android.widget.LinearLayout.LayoutParams(0, dp(h), 1f)
            setOnClickListener { haptic(it); onClick() }   // [VIBRA-1]
        }
        fun txtBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
            text = t
            gravity = android.view.Gravity.CENTER
            textSize = Tipo.FILA
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(col(R.color.vlc_text))
            setBackgroundResource(ripple.resourceId)
            layoutParams = android.widget.LinearLayout.LayoutParams(0, dp(48), 1f)
            setOnClickListener { haptic(it); onClick() }   // [VIBRA-1]
        }

        val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar)

        // Arriba: ⌄ para cerrar
        val close = ImageButton(this).apply {
            setImageResource(R.drawable.ic_expand)
            rotation = 180f
            contentDescription = "Cerrar"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(ripple.resourceId)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(44), dp(44))
            setOnClickListener { dlg.dismiss() }
        }
        root.addView(close)

        // Carátula grande (ocupa el espacio que sobra)
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = null
            setBackgroundResource(R.drawable.bg_thumb)
            clipToOutline = true
        }
        // [LRC-1] La carátula y la letra comparten el mismo espacio: se ve una u otra
        val artBox = android.widget.FrameLayout(this)
        artBox.addView(art, android.widget.FrameLayout.LayoutParams(lin, lin))
        val lyrBox = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(8), dp(110), dp(8), dp(110))
        }
        val lyrScroll = android.widget.ScrollView(this).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = false
            setBackgroundResource(R.drawable.bg_thumb)
            clipToOutline = true
            addView(lyrBox, ViewGroup.LayoutParams(lin, wrap))
        }
        artBox.addView(lyrScroll, android.widget.FrameLayout.LayoutParams(lin, lin))
        root.addView(artBox, android.widget.LinearLayout.LayoutParams(lin, 0, 1f).apply { setMargins(0, dp(8), 0, dp(16)) })
        var lyrDoc: Lrc.Doc? = null
        var lyrKey: String? = null
        var lyrRev = -1
        var showLyr = false
        var lyrIdx = -2
        var tintAcc = accentColor()
        val lyrViews = ArrayList<TextView>()

        val title = TextView(this).apply {
            gravity = android.view.Gravity.CENTER
            textSize = Tipo.PANTALLA
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (Build.VERSION.SDK_INT >= 23) breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // [TITULO-BAL-1]
            setTextColor(col(R.color.vlc_text))
        }
        root.addView(title, android.widget.LinearLayout.LayoutParams(lin, wrap))

        // Progreso
        val seek = SeekBar(this).apply {
            max = 100
            isEnabled = false
            progressTintList = ColorStateList.valueOf(accentColor())
            thumbTintList = ColorStateList.valueOf(accentColor())
            progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
            setPadding(0, 0, 0, 0)
        }
        root.addView(seek, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(16) })
        val times = android.widget.RelativeLayout(this)
        val el = TextView(this).apply { text = "0:00"; textSize = Tipo.METADATO; setTextColor(col(R.color.vlc_muted)) }
        val du = TextView(this).apply { text = "--:--"; textSize = Tipo.METADATO; setTextColor(col(R.color.vlc_muted)) }
        times.addView(el, android.widget.RelativeLayout.LayoutParams(wrap, wrap).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_START) })
        times.addView(du, android.widget.RelativeLayout.LayoutParams(wrap, wrap).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_END) })
        root.addView(times, android.widget.LinearLayout.LayoutParams(lin, wrap))

        var dragging = false
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) el.text = fmt(progress)
            }
            override fun onStartTrackingTouch(sb: SeekBar) { dragging = true; userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                val target = sb.progress
                dragging = false
                userSeeking = false
                if (localActive) withLocal { it.seekTo(target * 1000) }
                else thread { TvController.seek(target) }
            }
        })

        // Fila 1: −10, anterior, ▶/⏸, siguiente, +10
        val row1 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        row1.addView(txtBtn("−10") { findViewById<View>(R.id.btnBack10).performClick() })
        row1.addView(imgBtn(R.drawable.ic_prev, "Anterior", 52) { findViewById<View>(R.id.btnPrev).performClick() })
        val play = ImageButton(this).apply {
            Themes.setBg(this, R.drawable.ctrl_play)   // [TEMAS-8j]
            contentDescription = "Reproducir o pausar"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(68), dp(68))
            setOnClickListener { haptic(it); btnPlay.performClick() }   // [VIBRA-1]
        }
        row1.addView(play)
        row1.addView(imgBtn(R.drawable.ic_next, "Siguiente", 52) { findViewById<View>(R.id.btnNext).performClick() })
        row1.addView(txtBtn("+10") { findViewById<View>(R.id.btnFwd10).performClick() })
        root.addView(row1, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

        // Fila 2: mezclar, detener, ★, repetir
        val row2 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        row2.addView(imgBtn(R.drawable.ic_shuffle, "Mezclar", 48) { findViewById<View>(R.id.btnShuffle).performClick() })
        row2.addView(imgBtn(R.drawable.ic_stop, "Detener", 48) {
            findViewById<View>(R.id.btnStop).performClick()
            dlg.dismiss()
        })
        val fav = txtBtn("☆") { }.apply { textSize = Tipo.GRANDE }
        row2.addView(fav)
        fav.setOnClickListener {   // [ANIM-1] igual que antes (vibración + ★ del mini reproductor), y la ★ grande también «late»
            haptic(it)
            btnNowFav.performClick()
            if (btnNowFav.text.toString() == "★") StarPop.pop(fav)
        }
        val auto = imgBtn(R.drawable.ic_repeat, "Auto-avance", 48) { btnAuto.performClick() }
        row2.addView(auto)
        val lyrBtn = txtBtn("🎤") { }.apply {   // [LRC-1] los toques se ponen más abajo, cuando ya existen las funciones de la letra
            textSize = Tipo.PANTALLA
            visibility = View.GONE
        }
        row2.addView(lyrBtn)
        val cutBtn = txtBtn("✂️") { }.apply {   // [CORTAR-1a] los toques se ponen más abajo; solo se ve con algo sonando
            textSize = Tipo.PANTALLA
            visibility = View.GONE
        }
        row2.addView(cutBtn)
        val abBtn = txtBtn("A-B") { }.apply {   // [AB-MUSICA-1] los toques se ponen más abajo; solo se ve con música en el teléfono
            textSize = Tipo.SECUNDARIO
            visibility = View.GONE
        }
        row2.addView(abBtn)
        root.addView(row2, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

        // [REMOTO-1a] Fila 3: silencio + volumen (reflejan y mandan lo mismo que el mini reproductor)
        val row3 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        val muteBtn = ImageButton(this).apply {
            setImageResource(if (muted) R.drawable.ic_vol_off else R.drawable.ic_vol_on)
            contentDescription = "Silenciar"
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundResource(ripple.resourceId)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            layoutParams = android.widget.LinearLayout.LayoutParams(dp(48), dp(48))
            setOnClickListener { btnMute.performClick() }
        }
        row3.addView(muteBtn)
        val volFull = SeekBar(this).apply {
            max = 100
            progress = volSeek.progress
            progressTintList = ColorStateList.valueOf(accentColor())
            thumbTintList = ColorStateList.valueOf(accentColor())
            progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
            layoutParams = android.widget.LinearLayout.LayoutParams(0, wrap, 1f)
        }
        volFull.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar) { volTouching = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                val v = sb.progress
                volSeek.progress = v
                volTouching = false
                if (localActive) {
                    val mx = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (v * mx + 50) / 100, 0)
                } else {
                    leaveMuteIfRaised(v)   // [REMOTO-1b]
                    thread { TvController.setVolume(v) }
                }
            }
        })
        row3.addView(volFull)
        root.addView(row3, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

        // [UI-ART-1] El fondo y las barras toman el color de la carátula (sin carátula, los de siempre)
        fun applyArtTint(bmp: android.graphics.Bitmap?) {
            val dom = if (bmp != null) dominantColor(bmp) else null
            val bg = if (dom != null) androidx.core.graphics.ColorUtils.blendARGB(bgTv.data, dom, 0.30f) else bgTv.data
            val img = BgImage.windowDrawable(this)   // [FONDO-PANEL-1] con imagen o arte de fondo, se ve detrás del color de la carátula
            if (img != null) {
                root.background = android.graphics.drawable.LayerDrawable(arrayOf(img,
                    android.graphics.drawable.ColorDrawable(androidx.core.graphics.ColorUtils.setAlphaComponent(bg, 0xB0))))
            } else {
                root.setBackgroundColor(bg)
            }
            val acc = if (dom != null) readableAccent(dom, bgTv.data) else accentColor()
            for (sb in arrayOf(seek, volFull)) {
                sb.progressTintList = ColorStateList.valueOf(acc)
                sb.thumbTintList = ColorStateList.valueOf(acc)
            }
            tintAcc = acc   // [LRC-1] la línea de la letra que suena usa el mismo color
            lyrIdx = -2
        }

        // [LRC-1] Letra sincronizada (.lrc): se ve en lugar de la carátula, con la línea que suena resaltada
        fun showLyrics(on: Boolean) {
            showLyr = on
            val vis = on && lyrDoc != null
            lyrScroll.visibility = if (vis) View.VISIBLE else View.GONE
            art.visibility = if (vis) View.GONE else View.VISIBLE
            lyrBtn.alpha = if (lyrDoc == null) 0.45f else if (vis) 1f else 0.75f
            lyrIdx = -2
        }

        fun buildLyrics() {
            lyrBox.removeAllViews()
            lyrViews.clear()
            val d = lyrDoc ?: return
            for (ln in d.lines) {
                val tv = TextView(this).apply {
                    text = if (ln.text.isEmpty()) "♪" else ln.text
                    gravity = android.view.Gravity.CENTER
                    textSize = Tipo.PANTALLA
                    setPadding(dp(6), dp(7), dp(6), dp(7))
                    setTextColor(col(R.color.vlc_muted))
                }
                lyrBox.addView(tv, android.widget.LinearLayout.LayoutParams(lin, wrap))
                lyrViews.add(tv)
            }
            lyrScroll.scrollTo(0, 0)
        }

        fun loadLyrics(item: MediaItem?) {
            lyrDoc = if (item != null && item.isMusic) Lrc.load(this, item) else null
            buildLyrics()
            showLyrics(showLyr)
        }

        fun paintLyrics(posMs: Int) {
            val d = lyrDoc ?: return
            if (lyrScroll.height == 0) return   // todavía no se dibujó: se reintenta en la próxima vuelta
            val i = Lrc.indexAt(d, posMs + 250)
            if (i == lyrIdx) return
            lyrIdx = i
            for (k in lyrViews.indices) lyrViews[k].setTextColor(if (k == i) tintAcc else col(R.color.vlc_muted))
            if (i >= 0 && i < lyrViews.size) {
                val tv = lyrViews[i]
                lyrScroll.smoothScrollTo(0, maxOf(tv.top + tv.height / 2 - lyrScroll.height / 2, 0))
            }
        }

        fun pickLrc() {
            val item = playingItem ?: return
            lrcPending = item
            try {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), reqLrc)
            } catch (e: Exception) {
                lrcPending = null
                toast("No pude abrir el selector de archivos")
            }
        }

        fun askLrc() {
            AlertDialog.Builder(this)
                .setTitle("Letra de la canción")
                .setMessage("Elige el archivo .lrc (letra con tiempos) de esta canción. CASTV guarda una copia y la muestra aquí, siguiendo la música.")
                .setPositiveButton("Elegir archivo…") { _, _ -> pickLrc() }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        fun onLyrTap() {
            if (playingItem?.isMusic != true) return
            if (lyrDoc != null) showLyrics(!showLyr) else askLrc()
        }

        fun onLyrMenu() {
            val item = playingItem ?: return
            if (!item.isMusic) return
            val opts = ArrayList<String>()
            opts.add("Elegir otro archivo .lrc…")
            if (Lrc.hasSaved(this, item)) opts.add("Quitar la letra guardada")
            AlertDialog.Builder(this)
                .setTitle("Letra")
                .setItems(opts.toTypedArray()) { _, which ->
                    if (which == 0) pickLrc()
                    else { Lrc.remove(this, item); lrcRev++; toast("Letra quitada") }
                }
                .show()
        }

        lyrBtn.setOnClickListener { haptic(it); onLyrTap() }
        lyrBtn.setOnLongClickListener { onLyrMenu(); true }
        cutBtn.setOnClickListener { haptic(it); cutPlaying() }   // [CORTAR-1a]
        fun paintAb() {   // [AB-MUSICA-1]
            abBtn.text = when (abMode) { 0 -> "A-B"; 1 -> "A·"; else -> "A⇄B" }
            abBtn.setTextColor(if (abMode == 0) col(R.color.vlc_text) else accentColor())
            val it0 = playingItem
            abBtn.visibility = if (it0 != null && it0.isMusic && localActive) View.VISIBLE else View.GONE
        }
        abBtn.setOnClickListener { haptic(it); abTap(); paintAb() }
        art.setOnClickListener { if (lyrDoc != null) showLyrics(true) }
        lyrScroll.setOnClickListener { showLyrics(false) }

        // Refleja el panel cada medio segundo mientras la ventana está abierta
        var shownKey: Any? = null
        val sync = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                title.text = tvNowPlaying.text
                val bmp = (nowBigArt.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                    ?.takeIf { nowBigArt.visibility == View.VISIBLE }
                val key: Any = bmp ?: (if (playingItem?.isMusic == true) "m" else "v")
                if (key != shownKey) {
                    shownKey = key
                    if (bmp != null) {
                        art.clearColorFilter()
                        art.setPadding(0, 0, 0, 0)
                        art.setImageBitmap(bmp)
                        applyArtTint(bmp)   // [UI-ART-1]
                    } else {
                        applyArtTint(null)   // [UI-ART-1]
                        art.setPadding(dp(64), dp(64), dp(64), dp(64))
                        art.setColorFilter(col(R.color.vlc_muted))
                        art.setImageResource(if (playingItem?.isMusic == true) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
                    }
                }
                // [LRC-1] letra: se carga al cambiar de canción (o al elegir/quitar el archivo) y se resalta la línea que suena
                val curLy = playingItem
                val lk = if (curLy != null && curLy.isMusic) Store.key(curLy) else null
                if (lk != lyrKey || lrcRev != lyrRev) {
                    lyrKey = lk
                    lyrRev = lrcRev
                    loadLyrics(curLy)
                    if (lyrDoc != null && lrcShowNext) { lrcShowNext = false; showLyrics(true) }
                }
                lyrBtn.visibility = if (lk != null) View.VISIBLE else View.GONE
                cutBtn.visibility = if (curLy != null) View.VISIBLE else View.GONE   // [CORTAR-1a]
                paintAb()   // [AB-MUSICA-1]
                if (lyrDoc != null && lyrScroll.visibility == View.VISIBLE) {
                    var posMs = seekBar.progress * 1000
                    withLocal { posMs = it.currentPosition }
                    paintLyrics(posMs)
                }
                if (!dragging) {
                    seek.isEnabled = seekBar.isEnabled
                    seek.max = seekBar.max
                    seek.progress = seekBar.progress
                    el.text = tvElapsed.text
                    du.text = tvDuration.text
                }
                btnPlay.drawable?.constantState?.newDrawable()?.let { play.setImageDrawable(it) }
                fav.text = btnNowFav.text
                fav.setTextColor(btnNowFav.currentTextColor)
                btnAuto.background?.constantState?.newDrawable()?.let { auto.background = it }
                muteBtn.setImageResource(if (muted) R.drawable.ic_vol_off else R.drawable.ic_vol_on)   // [REMOTO-1a]
                if (!volTouching) volFull.progress = volSeek.progress
                fullHandler.postDelayed(this, if (lyrScroll.visibility == View.VISIBLE) 250L else 500L)   // [LRC-1] con letra, más seguido
            }
        }

        dlg.setContentView(root)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dlg.setOnDismissListener {
            fullHandler.removeCallbacks(sync)
            if (fullDialog === dlg) fullDialog = null
        }
        fullDialog = dlg
        dlg.show()
        sync.run()
    }

    /** [LRC-1] Guarda como letra de [item] el .lrc elegido (con marcas de tiempo); si no las trae, avisa y no guarda nada. */
    private fun importLrc(u: Uri, item: MediaItem) {
        val text = try { contentResolver.openInputStream(u)?.use { Lrc.readText(it) } } catch (e: Exception) { null }
        val doc = if (text != null) Lrc.parse(text) else null
        if (text == null || doc == null) {
            toast("No encontré tiempos tipo [01:23.45] en ese archivo (¿es un .lrc?)")
            return
        }
        if (Lrc.save(this, item, text)) {
            lrcRev++
            lrcShowNext = true
            toast("🎤 Letra guardada (${doc.lines.size} líneas)")
        } else {
            toast("No pude guardar la letra")
        }
    }

    /** [UI-ART-1] Color dominante de una carátula: promedio de una versión de 24×24 donde los colores vivos pesan más. Null si es gris o no se puede leer. */
    private fun dominantColor(src: android.graphics.Bitmap): Int? {
        return try {
            val s = android.graphics.Bitmap.createScaledBitmap(src, 24, 24, true)
            var r = 0.0; var g = 0.0; var b = 0.0; var wSum = 0.0
            val hsv = FloatArray(3)
            for (y in 0 until 24) for (x in 0 until 24) {
                val p = s.getPixel(x, y)
                android.graphics.Color.colorToHSV(p, hsv)
                val w = (hsv[1] * hsv[2]).toDouble()
                r += android.graphics.Color.red(p) * w
                g += android.graphics.Color.green(p) * w
                b += android.graphics.Color.blue(p) * w
                wSum += w
            }
            if (wSum < 24 * 24 * 0.05) null
            else android.graphics.Color.rgb((r / wSum).toInt(), (g / wSum).toInt(), (b / wSum).toInt())
        } catch (e: Exception) { null }
    }

    /** [UI-ART-1] Aclara (fondo oscuro) u oscurece (fondo claro) el color para que las barras se vean. */
    private fun readableAccent(dom: Int, bg: Int): Int {
        val bgDark = androidx.core.graphics.ColorUtils.calculateLuminance(bg) < 0.5
        var c = dom
        var n = 0
        while (n < 8) {
            val lum = androidx.core.graphics.ColorUtils.calculateLuminance(c)
            if (if (bgDark) lum >= 0.35 else lum <= 0.35) break
            c = androidx.core.graphics.ColorUtils.blendARGB(c, if (bgDark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 0.15f)
            n++
        }
        return c
    }

    private fun updateNowFav() {
        val item = playingItem
        val chUrl = if (item == null && linkOnTv) linkUrlNow else null   // [FAV-REPRO-3] canal en el TV
        val fav = if (item != null) Store.isFav(item) else if (chUrl != null) Store.chFavs().contains(chUrl) else false
        tvFavNow = chUrl != null && fav
        btnNowFav.text = if (fav) "★" else "☆"
        btnNowFav.setTextColor(if (fav) 0xFFFFC107.toInt() else col(R.color.vlc_muted))
    }

    /** [FAV-REPRO-3] El canal que está en el TV (null si no hay, o si suena algo propio). Con logo y grupo si ya estaba en «Continuar». */
    private fun tvChannelNow(): M3uChannel? {
        if (!linkOnTv || playingItem != null) return null
        val u = linkUrlNow ?: return null
        return Store.recentChannels().firstOrNull { it.url == u } ?: M3uChannel(linkTitleNow ?: "Canal", u, "")
    }

    /** [FAV-REPRO-3] Marca o quita la ★ del canal del TV (mini reproductor, pantalla «Reproduciendo» y notificación). */
    private fun toggleTvChannelFav(c: M3uChannel) {
        val on = Store.toggleChFav(c.url)
        if (on) Store.rememberChFav(c) else Store.forgetChFav(c.url)
        updateNowFav()
        lastNotifKey = ""
        refreshNotification()
        toast(if (on) "★ En Favoritos: " + c.name else "☆ Quitado de Favoritos")
    }

    private fun toggleFav(item: MediaItem) {
        Store.toggleFav(item)
        updateNowFav()
        if (viewMode == ViewMode.FAVS) applyFilters() else adapter.notifyDataSetChanged()
    }

    /** [TEMAS-8a-2] Con un hex exacto elegido, pinta con él los textos y barras de progreso de esta pantalla que el XML ata al acento del tema. */
    private fun paintExactAccent() {
        if (Themes.exactHex(this) == 0) return
        val c = accentColor()
        for (id in intArrayOf(R.id.tvVersion, R.id.tvSearchChannels, R.id.tvFilter, R.id.tvEmptyAction)) {
            findViewById<TextView>(id)?.setTextColor(c)
        }
        for (id in intArrayOf(R.id.seekBar, R.id.volSeek)) {
            val pb = findViewById<View>(id) as? android.widget.ProgressBar ?: continue
            pb.progressTintList = ColorStateList.valueOf(c)
            (pb as? android.widget.SeekBar)?.thumbTintList = ColorStateList.valueOf(c)
        }
        // [TEMAS-8j] raya del mini reproductor y botón ▶ del mini: dibujos XML con la capa `castvAccentLayer`
        findViewById<View>(R.id.btnQuick)?.let { q ->
            Themes.tintBackground(q, c)
            var p: android.view.ViewParent? = q.parent
            while (p is View) {
                val pv: View = p   // [TEMAS-8k] sin esto `p.parent` era ambiguo (View.parent y ViewParent.getParent)
                if (Themes.tintBackground(pv, c)) break
                p = pv.parent
            }
        }
    }

    /** [INTERFAZ-2] Texto de «Cola» según el estilo de la barra: con solo iconos, solo el número (o nada si está vacía). */
    private fun queueLabel(): String =
        if (CastvNavStyle.saved(this) == 1) (if (queue.isEmpty()) "" else "${queue.size}")
        else if (queue.isEmpty()) "Cola" else "Cola (${queue.size})"

    /** [INTERFAZ-2] Barra inferior: iconos y texto / solo iconos / solo texto (Ajustes › Interfaz › Barra inferior). */
    private fun applyNavStyle() {
        val style = CastvNavStyle.saved(this)
        fun one(t: TextView, label: String, icon: Int) {
            t.contentDescription = label
            t.text = if (style == 1) "" else label
            t.setCompoundDrawablesWithIntrinsicBounds(0, if (style == 2) 0 else icon, 0, 0)
            t.textSize = if (style == 2) Tipo.SECUNDARIO else Tipo.METADATO
        }
        one(navVideo, "Video", R.drawable.ic_nav_video)
        one(navAudio, "Audio", R.drawable.ic_nav_audio)
        one(navFolders, "Canales", R.drawable.ic_nav_channels)
        one(navQueue, "Cola", R.drawable.ic_nav_queue)
        one(navMore, "Más", R.drawable.ic_nav_more)
        // vuelve a teñir iconos y texto con los colores de «activo» / «apagado» (sin tocar el resto de pestañas)
        val on = accentColor()
        val off = col(R.color.vlc_muted)
        fun tint(t: TextView, active: Boolean) {
            val c = if (active) on else off
            t.setTextColor(c)
            t.compoundDrawableTintList = ColorStateList.valueOf(c)
        }
        tint(navVideo, !showingMusic)
        tint(navAudio, showingMusic)
        tint(navFolders, false)
        tint(navMore, false)
        updateQueueBadge()   // «Cola» pone su propio color
    }

    private fun updateQueueBadge() {
        navQueue.text = queueLabel()   // [INTERFAZ-2]
        val c = if (queue.isEmpty()) col(R.color.vlc_muted) else accentColor()
        navQueue.setTextColor(c)
        navQueue.compoundDrawableTintList = ColorStateList.valueOf(c)
    }

    private var lastToast: Toast? = null   // [AVISO-COLA-1] el último aviso, para quitarlo al salir de esta pantalla

    // [AVISO-MINI-1] Aviso propio: una pastilla oscura con borde del color de acento que sale SIEMPRE justo encima del
    // mini reproductor (el Toast de Android se montaba sobre él). Se quita sola, o al tocarla.
    private var noteView: TextView? = null
    private val noteHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val noteHide = Runnable { hideNote() }

    private fun toast(msg: String) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { toast(msg) }
            return
        }
        val host: ViewGroup? = findViewById(android.R.id.content)
        val mini: View? = if (::nowThumbBox.isInitialized && ::navMore.isInitialized) (nowThumbBox.parent?.parent as? View) else null
        if (host == null || mini == null || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            // sin pantalla lista (arranque) o con la app detrás de otra: el aviso normal de Android, como antes
            val t = Toast.makeText(this, msg, Toast.LENGTH_SHORT)
            lastToast = t
            t.show()
            return
        }
        showNote(msg, host, mini)
    }

    private fun showNote(msg: String, host: ViewGroup, mini: View) {
        hideNote(false)
        val d = resources.displayMetrics.density
        val tv = TextView(this)
        tv.text = msg
        tv.setTextColor(0xFFF2F5F9.toInt())
        tv.textSize = Tipo.SECUNDARIO
        tv.maxLines = 3
        tv.ellipsize = android.text.TextUtils.TruncateAt.END
        tv.gravity = android.view.Gravity.CENTER
        tv.setPadding((18 * d).toInt(), (11 * d).toInt(), (18 * d).toInt(), (11 * d).toInt())
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(0xF2151A21.toInt())
        bg.cornerRadius = 24 * d
        bg.setStroke(maxOf(1, (1.2f * d).toInt()), accentColor())
        tv.background = bg
        tv.elevation = 12 * d
        tv.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        tv.setOnClickListener { hideNote() }
        if (host.width > 0) tv.maxWidth = host.width - (32 * d).toInt()
        // justo encima del mini reproductor (o de la barra de abajo si el mini no se ve)
        val ref: View = if (mini.isShown && mini.height > 0) mini else navMore
        val hp = IntArray(2)
        val rp = IntArray(2)
        host.getLocationOnScreen(hp)
        ref.getLocationOnScreen(rp)
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = if (host.height > 0) maxOf(0, host.height - (rp[1] - hp[1])) + (10 * d).toInt() else (150 * d).toInt()
        tv.alpha = 0f
        tv.translationY = 12 * d
        host.addView(tv, lp)
        tv.animate().alpha(1f).translationY(0f).setDuration(180).start()
        noteView = tv
        noteHandler.postDelayed(noteHide, (1800L + msg.length * 45L).coerceIn(2200L, 5000L))
    }

    private fun hideNote(animate: Boolean = true) {
        noteHandler.removeCallbacks(noteHide)
        val v = noteView ?: return
        noteView = null
        if (!animate) {
            (v.parent as? ViewGroup)?.removeView(v)
            return
        }
        v.animate().alpha(0f).translationY(8 * resources.displayMetrics.density).setDuration(160)
            .withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
    }

    /** [AVISO-COLA-1] Un aviso (ej. «La cola está vacía…») no se queda encima de otra pantalla (Ajustes, reproductor de video…). */
    override fun onPause() {
        lastToast?.cancel()
        lastToast = null
        hideNote(false)   // [AVISO-MINI-1]
        recDotHandler.removeCallbacks(recDotTick)   // [REC-5]
        super.onPause()
    }

    /** Guarda el punto de reproducción de videos largos / mezclas de audio. */
    private fun saveProgress() {
        val item = playingItem ?: return
        if (!wasPlaying) return
        val pos = lastPos
        val dur = lastDur
        val long = if (item.isMusic) dur >= 1200 else dur >= 300
        if (!long || pendingResume > 0) return
        if (pos >= 10 && pos < dur - 30) Store.saveResume(item, pos)
        else if (pos >= dur - 30) Store.clearResume(item)
    }

    private fun playFromList(idx: Int) {
        val item = currentList[idx]
        val saved = Store.resumeAt(item)
        fun go(startAt: Int) {
            playlist = ArrayList(currentList)
            playIndex = idx
            playingFromQueue = false
            if (outPhone) startPlayback(item, startAt) else TvElegir.antesDeEnviar(this) { startPlayback(item, startAt, true) }
        }
        if (saved >= 10) {
            val bldRs = AlertDialog.Builder(this)   // [ICONOS-10]
            val icRs = bldRs.context
            bldRs
                .setTitle(prettyTitle(item))
                .setItems(arrayOf<CharSequence>(
                    CastvIcons.item(icRs, R.drawable.ic_vp_play, "Continuar desde ${fmt(saved)}"),
                    CastvIcons.item(icRs, R.drawable.ic_mn_replay, "Desde el inicio"))) { _, which ->
                    go(if (which == 0) saved else 0)
                }
                .show()
        } else {
            go(0)
        }
    }

    // ---------------------------------------------- Selección y borrado

    private val reqDelete = 4711
    private val reqDeleteOne = 4712
    private val reqVideo = 4713
    private val reqM3u = 4714   // [Etapa 13-B] listas M3U
    private val reqBackupOut = 4716   // [Respaldo JSON] exportar
    private val reqBackupIn = 4717    // [Respaldo JSON] importar
    private val reqSettings = 4718    // [UI-1b] pantalla Ajustes
    private val reqLrc = 4719         // [LRC-1] elegir el archivo .lrc de la canción
    private val reqVoice = 4720       // [VOZ-BIBLIOTECA-1] dictado para el buscador de Pistas y Videos
    private val reqImage = 4721       // [IMG-1] elegir la foto para el editor de imágenes
    private val reqPhotos = 4722      // [UNIR-6] elegir fotos para unirlas en un video
    private val reqImgTool = 4723     // [IMG-4] [IMG-5] elegir fotos para reducirlas o pasarlas a PDF
    private var imgToolMode = 4       // [IMG-4] 4 = reducir fotos, 5 = fotos a PDF, 6 = collage, 7 = marca de agua
    private val reqLogo = 4724        // [IMG-7] elegir el logo de la marca de agua
    private val reqCover = 4725       // [ETIQUETAS-1] elegir la carátula propia de una pista
    private val reqMirror = 4726      // [ESPEJO-1] permiso de captura de pantalla
    private val reqMirrorAudio = 4727 // [ESPEJO-1b] permiso de micrófono para capturar el sonido interno
    private val reqFotosTv = 4728     // [FOTOS-TV-1a] elegir las fotos para mandarlas a la TV
    private val reqFotosVer = 4729    // [FOTOS-APP-1] elegir las fotos para verlas en el teléfono
    private val reqId3 = 4730         // [ETIQUETAS-2] permiso del sistema para modificar un MP3
    private var id3Pending: Id3Writer.Req? = null   // [ETIQUETAS-2] escritura que espera el permiso
    private var coverItem: MediaItem? = null   // [ETIQUETAS-1] pista que espera su carátula
    private var logoSink: ((Uri) -> Unit)? = null   // [IMG-7] quien espera el logo elegido
    private val joinPhotos = HashMap<Long, Uri>()   // [UNIR-6] id negativo de la foto en la lista de Unir a su uri
    private var photoSeq = 0L                        // [UNIR-6] contador para los ids negativos
    private var photoSink: ((List<MediaItem>) -> Unit)? = null   // [UNIR-6] quien espera las fotos elegidas
    private val photoThumbs = HashMap<Long, android.graphics.Bitmap>()   // [UNIR-6] miniaturas de las fotos

    /** [VOZ-BIBLIOTECA-1] Abre el dictado de Android (igual que VOZ-1 en Canales, sin permisos propios) y pone lo dicho en el buscador. */
    @Suppress("DEPRECATION")
    private fun startVoiceSearch() {
        recentPop?.dismiss()
        val i = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Di el nombre de la canción o el video")
        }
        try { startActivityForResult(i, reqVoice) } catch (e: Exception) { toast("Este teléfono no tiene dictado por voz") }
    }
    private var lrcPending: MediaItem? = null   // [LRC-1] canción a la que va el archivo que se está eligiendo
    private var lrcRev = 0                      // [LRC-1] sube al guardar o quitar una letra: «Reproduciendo» la vuelve a leer
    private var lrcShowNext = false             // [LRC-1] al guardar una letra, mostrarla enseguida
    private var accentAtStart = 0     // [UI-1b] color con el que se dibujó esta pantalla
    private var bgAtStart = 0         // [TEMAS-2] fondo con el que se dibujó esta pantalla
    private var styleAtStart = 0     // [TEMAS-3a] forma y letra con las que se dibujó esta pantalla
    private var textAtStart = 1       // [TEXTO-TAM-1] tamaño de texto con el que se dibujó esta pantalla
    private var selecting = false
    private val selectedIds = HashSet<Long>()
    private var actionMode: ActionMode? = null
    private var pendingDelete: List<MediaItem> = emptyList()   // Android 11+: todo el grupo
    private val deleteQueue = ArrayList<MediaItem>()           // Android 10 o menos: uno por uno
    private val deletedItems = ArrayList<MediaItem>()
    private var failedCount = 0
    private var lastWasTrash = false

    private fun updateSelectionTitle() {
        actionMode?.title = if (selectedIds.size == 1) "1 seleccionado" else "${selectedIds.size} seleccionados"
    }

    private fun toggleSelect(item: MediaItem) {
        if (!selectedIds.remove(item.id)) selectedIds.add(item.id)
        if (selectedIds.isEmpty()) {
            actionMode?.finish()
            return
        }
        updateSelectionTitle()
        actionMode?.invalidate()   // [SEL-1] actualiza el texto ★/☆ de la barra
        adapter.notifyDataSetChanged()
    }

    private fun startSelection(first: MediaItem) {
        selectedIds.clear()
        selectedIds.add(first.id)
        selecting = true
        actionMode = startSupportActionMode(object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.add(0, 1, 0, "Todo").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 2, 1, "🗑 Eliminar").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                // [SEL-1] acciones en bloque (van al menú ⋮ de la barra)
                menu.add(0, 6, 2, "▶ Reproducir selección").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)   // [SEL-2]
                menu.add(0, 3, 2, "➕ Añadir a la cola").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                menu.add(0, 4, 3, "★ Añadir a favoritos").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                menu.add(0, 5, 4, "📃 Añadir a lista…").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                menu.add(0, 7, 5, "📤 Compartir").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)   // [SEL-2]
                menu.add(0, 8, 6, "👁 Marcar como visto").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)   // [VISTO-1]
                menu.add(0, 9, 7, "🎵 Convertir a MP3").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)   // [MP3-LOTE-1]
                menu.add(0, 10, 8, "🔗 Unir").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)   // [UNIR-1]
                mode.title = "1 seleccionado"
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                // [SEL-1] ★ si falta alguno por marcar; ☆ solo cuando todos ya son favoritos
                val sel = selectedItems()
                val allFav = sel.isNotEmpty() && sel.all { Store.isFav(it) }
                menu.findItem(4)?.title = if (allFav) "☆ Quitar de favoritos" else "★ Añadir a favoritos"
                val vids = sel.filter { !it.isMusic }   // [VISTO-1]
                menu.findItem(8)?.title = if (vids.isNotEmpty() && vids.all { Store.isSeen(it) }) "👁 Marcar como no visto" else "👁 Marcar como visto"
                menu.findItem(9)?.isVisible = vids.isNotEmpty()   // [MP3-LOTE-1] solo si hay videos en la selección
                menu.findItem(10)?.isVisible = sel.size >= 2 && (sel.all { !it.isMusic } || sel.all { it.isMusic })   // [UNIR-1] 2 o más videos, o 2 o más audios
                return true
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                when (item.itemId) {
                    1 -> {
                        for (m in currentList) selectedIds.add(m.id)
                        updateSelectionTitle()
                        actionMode?.invalidate()
                        adapter.notifyDataSetChanged()
                    }
                    2 -> confirmDelete(currentList.filter { it.id in selectedIds })
                    3 -> bulkToQueue()   // [SEL-1]
                    4 -> bulkFav()       // [SEL-1]
                    5 -> bulkToList()    // [SEL-1]
                    6 -> bulkPlay()      // [SEL-2]
                    7 -> bulkShare()     // [SEL-2]
                    8 -> bulkSeen()      // [VISTO-1]
                    9 -> bulkMp3()       // [MP3-LOTE-1]
                    10 -> bulkJoin()     // [UNIR-1]
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) {
                selecting = false
                selectedIds.clear()
                actionMode = null
                adapter.notifyDataSetChanged()
            }
        })
        adapter.notifyDataSetChanged()
    }

    // ------------------------------------------- [SEL-1] Acciones en bloque

    /** Los seleccionados, en el orden en que se ven en la lista. */
    private fun selectedItems(): List<MediaItem> = currentList.filter { it.id in selectedIds }

    private fun countText(n: Int, one: String, many: String): String =
        if (n == 1) "1 $one" else "$n $many"

    private fun bulkToQueue() {
        val sel = selectedItems()
        if (sel.isEmpty()) return
        var added = 0
        for (m in sel) {
            if (queue.none { it.id == m.id && it.isMusic == m.isMusic }) {
                queue.add(m)
                added++
            }
        }
        val skipped = sel.size - added
        updateQueueBadge()
        actionMode?.finish()
        toast("➕ " + countText(added, "añadida", "añadidas") + " a la cola" +
            (if (skipped > 0) " · $skipped ya estaban" else ""))
    }

    // ------------------------------------------- [GAPLESS-1] Sin pausa y fundido entre canciones (música del teléfono)

    private val nextTrack = PlayerCore.NextTrack()
    private var gapXfOld: MediaPlayer? = null   // el reproductor que baja durante un fundido; startLocal lo recoge
    private var gapRunning = false
    private val gapHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val gapTick = object : Runnable {
        override fun run() {
            if (!gapRunning) return
            try { gapStep() } catch (e: Exception) { DebugLog.err("MAIN gapless-paso", e) }
            gapHandler.postDelayed(this, 300)
        }
    }

    /** Se vigila la pista siguiente solo si «Sin pausa» o el fundido están encendidos (los dos apagados por defecto). */
    private fun gapStart() {
        gapHandler.removeCallbacks(gapTick)
        if (!PlayerCore.gaplessOn(this) && PlayerCore.xfadeSec(this) == 0) { gapRunning = false; return }
        gapRunning = true
        gapHandler.postDelayed(gapTick, 300)
    }

    private fun gapStop() {
        gapRunning = false
        gapHandler.removeCallbacks(gapTick)
    }

    /** Al cerrar la pantalla con música sonando sin pantalla: PlayerCore lleva lo suyo, aquí no queda nada. */
    private fun gapAbort() {
        gapStop()
        nextTrack.discard(localPlayer)
        PlayerCore.cancelXfade()
    }

    /** Qué sonaría después, igual que step(+1) (cola primero, luego la lista si se repite todo). Null si no hay o si hay que parar. */
    private fun gapPeek(): MediaItem? {
        val cur = playingItem ?: return null
        if (!cur.isMusic || sleepAfterTrack || repeatMode == Repeat.ONE) return null
        if (queue.isNotEmpty()) return queue[0]
        if (repeatMode == Repeat.ALL && playlist.isNotEmpty()) {
            val i = if (playIndex < 0) 0 else Math.floorMod(playIndex + 1, playlist.size)
            val n = playlist[i]
            return if (n.isMusic) n else null
        }
        return null
    }

    private fun gapStep() {
        val mp = localPlayer
        val cur = playingItem
        if (!localActive || !localPrepared || mp == null || cur == null || !cur.isMusic) return
        nextTrack.tick(applicationContext, mp, gapPeek()) { gapCrossfade() }
    }

    /** Faltan N segundos: se pasa a la siguiente con las reglas de siempre (step); startLocal arranca la ya preparada con volumen 0 y empieza el fundido. */
    private fun gapCrossfade() {
        val old = localPlayer ?: return
        playingItem?.let { Store.clearResume(it) }
        gapXfOld = old
        try { step(+1) } catch (e: Exception) { DebugLog.err("MAIN siguiente", e) }
        gapXfOld = null
    }

    /** Al terminar una pista: si lo preparado ya no es lo que toca (cambió la cola, el modo repetir, el temporizador…), se suelta. */
    private fun gapSettle() {
        if (nextTrack.player == null) return
        val pk = gapPeek()
        if (pk == null || nextTrack.item?.uriString != pk.uriString) nextTrack.discard(null)
    }

    // ------------------------------------------- [AB-MUSICA-1] Repetir un tramo (A-B) de la música del teléfono

    private var abMode = 0      // 0 apagado · 1 marcado A · 2 repitiendo de A a B
    private var abA = 0         // ms
    private var abB = 0         // ms
    private val abHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val abTick = object : Runnable {
        override fun run() {
            if (abMode != 2) return
            val mp = localPlayer
            if (!localActive || mp == null) { abReset(); return }
            try { if (localPrepared && mp.currentPosition >= abB) seekMs(mp, abA) } catch (e: Exception) { }
            abHandler.postDelayed(this, 80)
        }
    }

    private fun seekMs(mp: MediaPlayer, ms: Int) {
        if (Build.VERSION.SDK_INT >= 26) mp.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST) else mp.seekTo(ms)
    }

    private fun abReset() {
        abMode = 0
        abHandler.removeCallbacks(abTick)
    }

    /** Un toque en «A-B»: 1.º marca A (donde va ahora), 2.º marca B y repite el tramo, 3.º lo apaga. */
    private fun abTap() {
        val item = playingItem
        if (item == null || !item.isMusic || !localActive || !localPrepared) {
            toast("A-B solo funciona con música en el teléfono")
            return
        }
        var pos = 0
        withLocal { pos = it.currentPosition }
        when (abMode) {
            0 -> {
                abA = pos
                abMode = 1
                toast("A marcado en ${fmt(pos / 1000)}. Toca A-B otra vez para marcar B")
            }
            1 -> {
                if (pos < abA + 1000) {
                    toast("B debe ir al menos 1 s después de A")
                    return
                }
                abB = pos
                abMode = 2
                withLocal { seekMs(it, abA) }
                abHandler.removeCallbacks(abTick)
                abHandler.post(abTick)
                toast("🔁 Repitiendo de ${fmt(abA / 1000)} a ${fmt(abB / 1000)}")
            }
            else -> {
                abReset()
                toast("A-B apagado")
            }
        }
    }

    // ------------------------------------------- [TALLER-1] Taller: todo lo que crea o altera archivos, en un solo lugar

    private var workTool: Int? = null            // herramienta elegida: el próximo archivo que se toque la usa (1 cortar, 2 dividir, 4 reducir, 5 quitar audio, 6 MP3, 7 tono, 8 editar video)
    private var workProjects: List<Workshop.Project> = emptyList()
    private var workScanning = false
    @Volatile private var workImages: List<Workshop.ImageDoc> = emptyList()   // [TALLER-IMG-1]

    // [TALLER-FILTRO-1] 0 = Todos; solo cambia lo que se ve
    private var workFilter = 0
    private val workFilterNames = arrayOf("Todos", "Cortes", "Partes", "Unidos", "MP3", "Descargas", "Otros")

    // [TALLER-ORDENAR-1] orden de las tarjetas; se recuerda en `castv_work`
    private val workSortNames = arrayOf("Recientes", "Antiguos", "Más pesados", "Nombre")

    private fun workSortMode(): Int =
        getSharedPreferences("castv_work", MODE_PRIVATE).getInt("sort", 0).coerceIn(0, workSortNames.size - 1)

    private fun workSorted(): List<Workshop.Project> = when (workSortMode()) {
        1 -> workProjects.sortedBy { workMs(it.newest) }
        2 -> workProjects.sortedByDescending { it.bytes }
        3 -> workProjects.sortedWith { a, b -> naturalCompare(norm(a.base), norm(b.base)) }
        else -> workProjects.sortedByDescending { workMs(it.newest) }
    }

    private fun workSortPick() {
        AlertDialog.Builder(this)
            .setTitle("↕ Ordenar proyectos")
            .setSingleChoiceItems(arrayOf<CharSequence>(*workSortNames), workSortMode()) { dialog, which ->
                getSharedPreferences("castv_work", MODE_PRIVATE).edit().putInt("sort", which).apply()
                dialog.dismiss()
                if (viewMode == ViewMode.WORKSHOP) { showWorkshop(); listFiles.setSelection(0) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun workCategory(p: Workshop.Project): Int = when (p.tool) {
        "✂️ Cortado" -> 1
        "📦 Dividido" -> 2
        "🔗 Unido" -> 3
        "🎵 MP3" -> 4
        "⬇ Descargado" -> 5
        else -> 6   // reducidos, sin audio y cualquier otro
    }

    private fun updateWorkChips() {
        val scroll = findViewById<View>(R.id.workChipsScroll)
        val show = viewMode == ViewMode.WORKSHOP && workProjects.isNotEmpty()
        scroll.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) return
        val box = findViewById<android.widget.LinearLayout>(R.id.workChips)
        val d = resources.displayMetrics.density
        if (box.childCount == 0) {
            // la posición 0 es «Ordenar»; los filtros van de la 1 en adelante
            for (i in -1 until workFilterNames.size) {
                val chip = TextView(this).apply {
                    textSize = Tipo.METADATO
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    gravity = android.view.Gravity.CENTER
                    minHeight = (36 * d).toInt()
                    setOnClickListener {
                        if (i < 0) workSortPick() else { workFilter = i; showWorkshop(); listFiles.setSelection(0) }
                    }
                }
                val lp = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.marginEnd = (8 * d).toInt()
                box.addView(chip, lp)
            }
        }
        val sortChip = box.getChildAt(0) as TextView
        sortChip.text = "↕ " + workSortNames[workSortMode()]
        sortChip.setBackgroundResource(R.drawable.bg_chip)
        sortChip.setTextColor(accentColor())
        sortChip.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
        for (i in workFilterNames.indices) {
            val chip = box.getChildAt(i + 1) as TextView
            val n = if (i == 0) workProjects.size else workProjects.count { workCategory(it) == i }
            val on = i == workFilter
            chip.text = workFilterNames[i] + " (" + n + ")"
            chip.isSelected = on
            if (on) {
                chip.background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = 18 * d
                    setColor(accentColor())
                }
                chip.setTextColor(android.graphics.Color.BLACK)
            } else {
                chip.setBackgroundResource(R.drawable.bg_chip)
                chip.setTextColor(col(R.color.vlc_muted))
            }
            chip.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)   // después del fondo, que puede cambiar el relleno
        }
    }
    private var workLastScan = 0L
    private var workGen = 0

    private fun workToolLabel(t: Int): String = when (t) {
        1 -> "Cortar"   // [PULIDO-TALLER-7] sin emoji; el icono va aparte (workToolIcon)
        2 -> "Dividir"
        3 -> "Unir"
        4 -> "Reducir peso"
        5 -> "Quitar audio"
        6 -> "Convertir a MP3"
        7 -> "Tono"
        8 -> "Editar video"   // [VED-1]
        9 -> "Video a GIF"   // [VID-2]
        10 -> "Velocidad del audio"   // [AUD-2]
        11 -> "Quitar silencios"   // [AUD-3]
        12 -> "Video a fotos"   // [VID-8]
        else -> "Taller"
    }

    /** [PULIDO-TALLER-7] Icono vectorial de cada herramienta del Taller. */
    private fun workToolIcon(t: Int): Int = when (t) {
        1 -> R.drawable.ic_tl_cut
        2 -> R.drawable.ic_tl_split
        3 -> R.drawable.ic_mas_link
        4 -> R.drawable.ic_tl_reduce
        5 -> R.drawable.ic_vol_off
        6 -> R.drawable.ic_vp_mp3
        7 -> R.drawable.ic_tl_bell
        9 -> R.drawable.ic_tl_gif   // [VID-2]
        10 -> R.drawable.ic_tl_convert   // [AUD-2]
        11 -> R.drawable.ic_tl_cut   // [AUD-3]
        12 -> R.drawable.ic_tl_image   // [VID-8]
        else -> R.drawable.ic_tl_video
    }

    /** [PULIDO-TALLER-7] Quita el emoji del principio del nombre de herramienta guardado («✂️ Cortado» pasa a «Cortado»); la categoría sigue usando el nombre original. */
    private fun workPlain(t: String): String = t.trimStart { !it.isLetterOrDigit() }.ifEmpty { t }

    private fun workWhen(added: Long): String {
        val ms = if (added < 100_000_000_000L) added * 1000L else added
        return android.text.format.DateUtils.getRelativeTimeSpanString(
            ms, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS).toString()
    }

    /** Pestaña Taller: «＋ Nuevo proyecto» y, debajo, lo que CASTV generó (se reconoce por el nombre; se busca en Videos y Audio). */
    private fun showWorkshop() {
        if (!groupsShown) {
            groupsShown = true
            listFiles.adapter = groupAdapter
        }
        groupAdapter.grid = false
        val q = norm(query).trim()
        val rows = ArrayList<GroupRow>()
        // [TALLER-MENU-3] sin proyectos ni imágenes (y ya escaneado): tarjetas de acceso rápido en vez de un texto suelto
        val quick = workProjects.isEmpty() && workImages.isEmpty() && q.isEmpty() && !(workScanning || workLastScan == 0L)
        rows.add(GroupRow(4, "＋ Nuevo proyecto", if (workProjects.isEmpty()) "Cortar, unir, convertir, editar y más"   // [PULIDO-TALLER-5] antes se cortaba en «editar vid…»
            else countLabel(workProjects.size, "proyecto", "proyectos") + " · ocupan " + android.text.format.Formatter.formatShortFileSize(this, workProjects.sumOf { it.bytes }), null, ""))   // [TALLER-2]
        if (quick) rows.add(GroupRow(10, "", "", null, ""))   // [TALLER-MENU-3]
        if (workImages.isNotEmpty() && q.isEmpty()) rows.add(GroupRow(9, "Imágenes editadas",   // [TALLER-IMG-1] [PULIDO-TALLER-3] sin emoji: ya tiene icono propio
            countLabel(workImages.size, "imagen", "imágenes") + " · del Editor de imágenes", null, ""))
        val nOld = workOld().size   // [TALLER-LIMPIA-1]
        if (nOld > 0 && q.isEmpty()) rows.add(GroupRow(7, "Limpiar antiguos",   // [PULIDO-TALLER-5] sin emoji: icono propio
            
            countLabel(nOld, "proyecto", "proyectos") + " de más de 30 días · tú eliges qué borrar", null, ""))
        if (workProjects.isNotEmpty() && q.isEmpty()) rows.add(GroupRow(8, "Compartir varios",   // [PULIDO-TALLER-5] sin emoji: icono propio
            
            "Marca varios proyectos y envíalos juntos", null, ""))   // [TALLER-COMPARTIR-1]
        for (p in workSorted()) {   // [TALLER-ORDENAR-1]
            if (workFilter != 0 && workCategory(p) != workFilter) continue   // [TALLER-FILTRO-1]
            val bits = ArrayList<String>()
            bits.add(workPlain(p.tool))   // [PULIDO-TALLER-7]
            if (p.parts.size > 1) {
                bits.add(if (p.parts.size == p.total) p.parts.size.toString() + " partes" else p.parts.size.toString() + " de " + p.total + " partes")
            } else if (p.parts[0].durationSec > 0) {
                bits.add(fmt(p.parts[0].durationSec))
            }
            if (p.bytes > 0) bits.add(android.text.format.Formatter.formatShortFileSize(this, p.bytes))   // [TALLER-2]
            bits.add(workWhen(p.newest))
            val sub = bits.joinToString("  ·  ")
            if (q.isNotEmpty() && !norm(p.base + " " + sub).contains(q)) continue
            rows.add(GroupRow(5, p.base, sub, p.parts.firstOrNull(), p.key))
        }
        val nHidden = Workshop.hidden(this).size
        if (nHidden > 0 && q.isEmpty()) rows.add(GroupRow(6, "Mostrar los quitados ($nHidden)", "Vuelven a la lista; los archivos nunca se borraron", null, ""))
        groupAdapter.rows = rows
        groupAdapter.notifyDataSetChanged()
        tvEmptyAction.visibility = View.GONE
        if (workProjects.isEmpty() && workImages.isEmpty()) {   // [TALLER-IMG-1]
            if (quick) {
                tvEmpty.visibility = View.GONE   // [TALLER-MENU-3] el aviso va dentro del panel de tarjetas
            } else {
                val buscando = workScanning || workLastScan == 0L
                tvEmpty.text = Estados.conIcono(this, if (buscando) R.drawable.ic_mas_refresh else R.drawable.ic_mas_folder,
                    if (buscando) "Buscando tus proyectos…"
                    else "Aún no hay proyectos.\nLo que cortes, unas, reduzcas o dividas con CASTV aparecerá aquí.")
                tvEmpty.visibility = View.VISIBLE
            }
        } else if (workFilter != 0 && workProjects.none { workCategory(it) == workFilter }) {   // [TALLER-FILTRO-1]
            tvEmpty.text = Estados.conIcono(this, R.drawable.ic_mas_folder, "No hay proyectos en «" + workFilterNames[workFilter] + "».")
            tvEmpty.visibility = View.VISIBLE
        } else {
            tvEmpty.visibility = View.GONE
        }
        if (workProjects.isEmpty()) {   // [PIE-1] sin proyectos manda el mensaje; el pie de redes queda en Acerca de
            if (footerAttached) {
                listFiles.removeFooterView(footerView)
                footerAttached = false
            }
        } else if (!footerAttached) {
            // [PIE-2] sin pie en las listas
            footerAttached = true
        }
        setFabShown(false)
        updateTabs()
        updateFilterChip()
        // se vuelve a buscar al entrar (no a cada letra del buscador)
        val now = System.currentTimeMillis()
        if (workScanning || now - workLastScan < 5000L) return
        workScanning = true
        workLastScan = now
        val gen = ++workGen
        thread {
            val found = try {
                val all = ArrayList<MediaItem>()
                all.addAll(MediaScanner.scanVideos(this))
                all.addAll(MediaScanner.scanMusic(this))
                val det = Workshop.detect(all, Workshop.hidden(this), Workshop.records(this))
                for (p in det) p.bytes = Workshop.sizeOf(this, p)   // [TALLER-2]
                workImages = Workshop.editedImages(this)   // [TALLER-IMG-1]
                det
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread {
                workScanning = false
                if (gen != workGen || isFinishing) return@runOnUiThread
                workProjects = found
                if (viewMode == ViewMode.WORKSHOP) showWorkshop()
            }
        }
    }

    // ------------------------------------------- [TALLER-IMG-1] imágenes editadas

    /** Lista de las imágenes que guardó el Editor de imágenes; tocar una ofrece Abrir o Compartir. No borra ni cambia nada. */
    private fun workImagesPick() {
        val list = workImages
        if (list.isEmpty()) { toast("Aún no hay imágenes editadas"); return }
        val builder = AlertDialog.Builder(this)   // [PULIDO-TALLER-3] filas con miniatura y nombre corto
        val ctx = builder.context
        val dens = resources.displayMetrics.density
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
        val textCol = ta.getColor(0, android.graphics.Color.WHITE)
        ta.recycle()
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = list.size
            override fun getItem(position: Int): Any = list[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding((20 * dens).toInt(), (8 * dens).toInt(), (20 * dens).toInt(), (8 * dens).toInt())
                    addView(ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setBackgroundColor(0x22888888)
                        layoutParams = android.widget.LinearLayout.LayoutParams((56 * dens).toInt(), (56 * dens).toInt())
                    })
                    addView(TextView(ctx).apply {
                        setTextColor(textCol)
                        textSize = Tipo.FILA
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = (14 * dens).toInt() }
                    })
                }
                val im = list[position]
                val iv = row.getChildAt(0) as ImageView
                val tv = row.getChildAt(1) as TextView
                val sub = android.text.format.Formatter.formatShortFileSize(ctx, im.bytes) + "  ·  " + workWhen(im.ms)
                val sp = android.text.SpannableStringBuilder(workImgShortName(im)).append("\n")
                val at = sp.length
                sp.append(sub)
                sp.setSpan(android.text.style.RelativeSizeSpan(0.82f), at, sp.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                sp.setSpan(android.text.style.ForegroundColorSpan(col(R.color.vlc_muted)), at, sp.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                tv.text = sp
                val key = im.uri.toString()
                iv.tag = key
                val hit = workImgThumbs.get(key)
                if (hit != null) iv.setImageBitmap(hit)
                else {
                    iv.setImageDrawable(null)
                    thread {
                        val bmp = workImgThumb(im.uri, (56 * dens).toInt())
                        if (bmp != null) {
                            workImgThumbs.put(key, bmp)
                            runOnUiThread { if (iv.tag == key) iv.setImageBitmap(bmp) }
                        }
                    }
                }
                return row
            }
        }
        builder
            .setTitle("Imágenes editadas")
            .setAdapter(adapter) { _, which -> workImageMenu(list[which]) }
            .setNeutralButton("Compartir varias…") { _, _ -> workImagesShareMany() }   // [TALLER-IMG-2]
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /** [PULIDO-TALLER-3] Miniaturas ya cargadas (máximo 60) para que la lista no parpadee al volver a abrirla. */
    private val workImgThumbs = android.util.LruCache<String, android.graphics.Bitmap>(60)

    /** [PULIDO-TALLER-3] Miniatura cuadrada de [px] píxeles; se llama fuera del hilo principal. Nunca cambia el archivo. */
    private fun workImgThumb(uri: Uri, px: Int): android.graphics.Bitmap? {
        return try {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            val side = minOf(bounds.outWidth, bounds.outHeight)
            while (side > 0 && side / (sample * 2) >= px * 2) sample *= 2
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
    }

    /** [PULIDO-TALLER-3] Nombre corto para mostrar: sin « (editado)» ni extensión; si es un código largo de letras y números, «Imagen» con su fecha. El archivo conserva su nombre real. */
    private fun workImgShortName(im: Workshop.ImageDoc): String {
        var stem = im.name.substringBeforeLast('.', im.name)
        stem = stem.replace(" (editado)", "").trim()
        if (stem.length >= 16 && stem.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
            val ms = if (im.ms < 100_000_000_000L) im.ms * 1000L else im.ms
            return "Imagen · " + android.text.format.DateFormat.format("d MMM, HH:mm", ms)
        }
        return stem.ifEmpty { im.name }
    }

    private fun workImageMenu(im: Workshop.ImageDoc) {
        val bldIm = AlertDialog.Builder(this)   // [PULIDO-TALLER-6]
        val icIm = bldIm.context
        bldIm
            .setTitle(workImgShortName(im))   // [PULIDO-TALLER-3]
            .setItems(arrayOf<CharSequence>(
                CastvIcons.item(icIm, R.drawable.ic_tl_image, "Abrir"),
                CastvIcons.item(icIm, R.drawable.ic_mn_share, "Compartir"),
                CastvIcons.item(icIm, R.drawable.ic_mn_edit, "Cambiar nombre"),
                CastvIcons.item(icIm, R.drawable.ic_vp_delete, "Borrar"))) { _, which ->
                if (which == 2) { workImageRename(im); return@setItems }   // [TALLER-IMG-2]
                if (which == 3) { workImageDelete(im); return@setItems }   // [TALLER-IMG-3]
                val i = if (which == 0) Intent(Intent.ACTION_VIEW).setDataAndType(im.uri, "image/*")
                        else Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, im.uri)
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    startActivity(if (which == 0) i else Intent.createChooser(i, "Compartir"))
                } catch (e: Exception) {
                    toast(if (which == 0) "No hay una app para abrir la imagen" else "No se pudo compartir")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------- [TALLER-IMG-2] cambiar nombre y compartir varias imágenes

    /** Cambia el nombre conservando « (editado)» y la extensión para que el Taller la siga reconociendo. */
    private fun workImageRename(im: Workshop.ImageDoc) {
        if (Build.VERSION.SDK_INT < 29) { toast("Cambiar el nombre necesita Android 10 o más"); return }
        val ext = im.name.substringAfterLast('.', "")
        val oldBase = im.name.substringBeforeLast(" (editado)", im.name.substringBeforeLast('.'))
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val side = (20 * resources.displayMetrics.density).toInt()
        val et = EditText(ctx).apply {
            setText(oldBase)
            setSingleLine(true)
            hint = "Nombre"
            setSelection(text.length)
        }
        val box = android.widget.LinearLayout(ctx).apply {
            setPadding(side, side / 2, side, 0)
            addView(et, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dlg = builder
            .setTitle("Cambiar el nombre")   // [PULIDO-TALLER-6]
            .setMessage("Se guardará como «nombre (editado)" + (if (ext.isNotEmpty()) "." + ext else "") + "».")
            .setView(box)
            .setPositiveButton("Cambiar") { _, _ ->
                var nb = et.text.toString().replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_").replace(workReservedRe, "").trim()
                if (ext.isNotEmpty() && nb.endsWith("." + ext, ignoreCase = true)) nb = nb.dropLast(ext.length + 1)
                nb = nb.trim().trimEnd('.', ' ').take(100).trim()
                if (nb.isEmpty()) { toast("Escribe un nombre"); return@setPositiveButton }
                if (nb == oldBase) { toast("Es el mismo nombre"); return@setPositiveButton }
                val full = nb + " (editado)" + (if (ext.isNotEmpty()) "." + ext else "")
                thread {
                    val err: String? = try {
                        val taken = contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID),
                            MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(full), null)?.use { c -> c.count > 0 } ?: false
                        if (taken) "Ya hay un archivo llamado «$full»" else {
                            val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, full) }
                            if (contentResolver.update(im.uri, v, null, null) <= 0) "No se pudo cambiar el nombre" else null
                        }
                    } catch (e: SecurityException) {
                        "Android no deja cambiar el nombre de este archivo (no lo creó CASTV)"
                    } catch (e: Exception) {
                        "No se pudo cambiar el nombre"
                    }
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        if (err != null) { toast(err); return@runOnUiThread }
                        toast("Nombre cambiado")
                        workLastScan = 0L
                        if (viewMode == ViewMode.WORKSHOP) showWorkshop()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
    }

    /** [TALLER-IMG-3] Borra una imagen editada, con confirmación. Es definitivo (no va a la papelera). Solo archivos que creó CASTV. */
    private fun workImageDelete(im: Workshop.ImageDoc) {
        AlertDialog.Builder(this)
            .setTitle("Borrar imagen")   // [PULIDO-TALLER-6]
            .setMessage("«" + im.name + "» se borra del teléfono para siempre. La imagen original no se toca.")
            .setPositiveButton("Borrar") { _, _ ->
                thread {
                    val err: String? = try {
                        if (contentResolver.delete(im.uri, null, null) > 0) null else "No se pudo borrar"
                    } catch (e: SecurityException) {
                        "Android no deja borrar este archivo (no lo creó CASTV)"
                    } catch (e: Exception) {
                        "No se pudo borrar"
                    }
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        toast(err ?: "Imagen borrada")
                        workLastScan = 0L
                        if (viewMode == ViewMode.WORKSHOP) showWorkshop()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Marca varias imágenes editadas y las envía juntas (máximo 50). No borra ni cambia nada. */
    private fun workImagesShareMany() {
        val list = workImages
        if (list.isEmpty()) { toast("Aún no hay imágenes editadas"); return }
        val names = Array<CharSequence>(list.size) { i -> workImgShortName(list[i]) }   // [PULIDO-TALLER-3]
        val on = BooleanArray(list.size)
        AlertDialog.Builder(this)
            .setTitle("Compartir imágenes")   // [PULIDO-TALLER-6]
            .setMultiChoiceItems(names, on) { _, i, checked -> on[i] = checked }
            .setPositiveButton("Compartir") { _, _ ->
                val uris = ArrayList<Uri>()
                for (i in list.indices) if (on[i]) uris.add(list[i].uri)
                if (uris.isEmpty()) { toast("No marcaste ninguna imagen"); return@setPositiveButton }
                if (uris.size > 50) { toast("Se pueden compartir hasta 50 a la vez"); return@setPositiveButton }
                val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, uris[0])
                           else Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try {
                    startActivity(Intent.createChooser(send, "Compartir"))
                } catch (e: Exception) {
                    toast("No se pudo compartir")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------- [TALLER-LIMPIA-1] limpiar proyectos antiguos

    /** Segundos o milisegundos → milisegundos. */
    private fun workMs(t: Long): Long = if (t < 100_000_000_000L) t * 1000L else t

    /** Proyectos de más de 30 días: cuentan la fecha del proyecto y la de TODOS sus archivos; sin fecha no cuenta. */
    private fun workOld(): List<Workshop.Project> {
        val limit = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        return workProjects.filter { p ->
            p.newest > 0 && workMs(p.newest) < limit &&
                p.parts.all { it.dateAdded > 0 && workMs(it.dateAdded) < limit }
        }
    }

    /** Lista sin nada marcado; el borrado pasa por `confirmDelete` (PIN, papelera y confirmación de siempre). */
    private fun workCleanPick() {
        val old = workOld().sortedBy { workMs(it.newest) }   // lo más antiguo primero
        if (old.isEmpty()) { toast("No hay proyectos de más de 30 días"); return }
        val chosen = LinkedHashSet<String>()
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val side = (16 * resources.displayMetrics.density).toInt()
        val summary = TextView(ctx).apply { text = "Nada marcado"; textSize = Tipo.SECUNDARIO }
        val rows = WorkCleanAdapter(old, chosen)
        val list = ListView(ctx).apply { adapter = rows }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(side, 0, side, 0)
            addView(summary)
            addView(list, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.5f).toInt(), 1f))
        }
        val dlg = builder
            .setTitle("Limpiar antiguos")   // [PULIDO-TALLER-6]
            .setView(box)
            .setPositiveButton("Borrar…", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        val ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
        ok.isEnabled = false
        fun picked() = old.filter { it.key in chosen }
        list.setOnItemClickListener { _, _, pos, _ ->
            val key = old[pos].key
            if (!chosen.remove(key)) chosen.add(key)
            rows.notifyDataSetChanged()
            val sel = picked()
            ok.isEnabled = sel.isNotEmpty()
            summary.text = if (sel.isEmpty()) "Nada marcado" else
                "Marcado: " + countLabel(sel.size, "proyecto", "proyectos") + " · " +
                countLabel(sel.sumOf { it.parts.size }, "archivo", "archivos") + " · " +
                android.text.format.Formatter.formatShortFileSize(this, sel.sumOf { it.bytes })
        }
        ok.setOnClickListener {
            val files = picked().flatMap { it.parts }
            if (files.isNotEmpty()) {
                dlg.dismiss()
                confirmDelete(files)
            }
        }
    }

    private inner class WorkCleanAdapter(private val items: List<Workshop.Project>, private val chosen: Set<String>) : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = parent.context
            fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
            val p = items[position]
            val first = p.parts[0]
            val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
                val pic = FrameLayout(ctx).apply {
                    setBackgroundResource(R.drawable.bg_thumb)
                    clipToOutline = true
                    addView(ImageView(ctx), FrameLayout.LayoutParams(dp(28), dp(28), android.view.Gravity.CENTER))
                    addView(ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                        FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                addView(pic, android.widget.LinearLayout.LayoutParams(dp(80), dp(56)))
                addView(TextView(ctx).apply { textSize = Tipo.SECUNDARIO; setPadding(dp(10), 0, dp(8), 0) },
                    android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(android.widget.CheckBox(ctx).apply {
                    isClickable = false
                    isFocusable = false
                })
            }
            val pic = row.getChildAt(0) as FrameLayout
            (pic.getChildAt(0) as ImageView).setImageResource(if (first.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
            bindThumb(first, pic.getChildAt(1) as ImageView)
            // nombre real del archivo y carpeta, para saber exactamente qué se borra
            val name = if (p.parts.size > 1) p.base + " (" + p.parts.size + " archivos)" else first.name
            var info = workPlain(p.tool) + "  ·  " + shortDate(workMs(p.newest) / 1000)
            if (p.bytes > 0) info += "  ·  " + android.text.format.Formatter.formatShortFileSize(this@MainActivity, p.bytes)
            val folders = p.parts.map { folderLabel(it.folder) }.distinct().joinToString(", ")   // [CARPETA-RUTA-1]
            (row.getChildAt(1) as TextView).text = name + "\n" + info + "\n📁 " + folders
            (row.getChildAt(2) as android.widget.CheckBox).isChecked = p.key in chosen
            return row
        }
    }

    /** [TALLER-MENU-3] Tarjeta de herramienta (icono en cuadro de acento, nombre y una línea): la usan el menú «Nuevo proyecto» y la pantalla vacía del Taller. */
    private fun workToolCard(ctx: android.content.Context, icon: Int, label: String, hint: String, onClick: () -> Unit): View {
        val dens = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
        val textCol = ta.getColor(0, android.graphics.Color.WHITE)
        val subCol = ta.getColor(1, 0xFFAAAAAA.toInt())
        ta.recycle()
        val acc = accentColor()
        return android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minimumHeight = dp(96)
            // [R14] relleno translúcido, como los chips: no se pone fondo sólido
            background = Tarjeta.pulsable(ctx)   // [TARJETA-1] receta única (antes relleno y borde fijos)
            isClickable = true
            isFocusable = true
            contentDescription = label + ". " + hint
            val badge = ImageView(ctx).apply {
                setImageResource(icon)
                setColorFilter(acc)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor((acc and 0x00FFFFFF) or 0x33000000)
                    cornerRadius = dp(12).toFloat()
                }
            }
            addView(badge, android.widget.LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(TextView(ctx).apply {
                text = label
                textSize = Tipo.SECUNDARIO
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(textCol)
                setPadding(0, dp(8), 0, 0)
            })
            addView(TextView(ctx).apply {
                text = hint
                textSize = Tipo.METADATO
                setTextColor(subCol)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            setOnClickListener { onClick() }
        }
    }

    /** [TALLER-MENU-3] Pantalla vacía del Taller: seis herramientas a un toque y el aviso de dónde aparecerá lo que hagas. */
    private fun buildWorkQuick(ctx: android.content.Context): View {
        val dens = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        class Q(val icon: Int, val label: String, val hint: String, val act: () -> Unit)
        val tools = listOf(
            Q(R.drawable.ic_tl_cut, "Cortar", "Un tramo de audio o video") { workStart(1) },
            Q(R.drawable.ic_mas_link, "Unir", "Videos o audios en uno solo") { workStart(3) },
            Q(R.drawable.ic_tl_convert, "Convertidor", "MP3, M4A, WAV o MP4") { workConvertPick() },
            Q(R.drawable.ic_vp_mp3, "Video a MP3", "Saca solo el audio") { workStart(6) },
            Q(R.drawable.ic_tl_video, "Editor de video", "Recortar, texto, color y más") { workStart(8) },
            Q(R.drawable.ic_tl_image, "Editor de imágenes", "Ajustes, recorte y texto") { workImagePick() })
        val root = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(16))
        }
        root.addView(TextView(ctx).apply {
            text = "EMPIEZA CON UNA HERRAMIENTA"
            textSize = Tipo.METADATO
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            letterSpacing = 0.1f
            setTextColor(accentColor())
            setPadding(dp(6), dp(4), dp(6), dp(6))
        })
        for (pair in tools.chunked(2)) {
            val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
            for (q in pair) {
                row.addView(workToolCard(ctx, q.icon, q.label, q.hint) { q.act() },
                    android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            root.addView(row, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(TextView(ctx).apply {
            text = "Lo que cortes, unas, reduzcas o dividas con CASTV aparecerá aquí.\nTodas las herramientas están en «＋ Nuevo proyecto»."
            textSize = Tipo.SECUNDARIO
            gravity = android.view.Gravity.CENTER
            setLineSpacing(0f, 1.15f)
            setTextColor(col(R.color.vlc_muted))
            setPadding(dp(12), dp(16), dp(12), 0)
        })
        return root
    }

    /** «＋ Nuevo proyecto»: elegir la herramienta. */
    private fun workNew() {   // [TALLER-MENU-2] tarjetas en 2 columnas por apartado · [UI-TALLER-1] apartados parejos y buscador
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        var dlg: AlertDialog? = null
        class Card(val icon: Int, val label: String, val hint: String, val act: () -> Unit)
        class Sec(val title: String, val cards: List<Card>)
        // [UI-TALLER-1] 20 herramientas en 4 apartados de 4 a 6 (antes «Editar» tenía 10); ninguna cambia de función.
        val secs = listOf(
            Sec("CORTAR Y UNIR", listOf(
                Card(R.drawable.ic_tl_cut, "Cortar", "Un tramo de audio o video") { workStart(1) },
                Card(R.drawable.ic_tl_split, "Dividir video", "Partirlo en varias partes") { workStart(2) },   // [VENT-1]
                Card(R.drawable.ic_mas_link, "Unir", "Videos o audios en uno solo") { workStart(3) },
                Card(R.drawable.ic_tl_silence, "Quitar silencios", "Del audio") { workStart(11) })),   // [AUD-3]
            Sec("VIDEO Y GRABACIONES", listOf(
                Card(R.drawable.ic_tl_video, "Editor de video", "Recortar, texto, color y más") { workStart(8) },   // [VED-1]
                Card(R.drawable.ic_tl_reduce, "Reducir video", "Que pese menos") { workStart(4) },
                Card(R.drawable.ic_vol_off, "Quitar el audio", "Video sin sonido") { workStart(5) },
                Card(R.drawable.ic_tl_gif, "Video a GIF", "Una animación corta") { workStart(9) },   // [VID-2]
                Card(R.drawable.ic_vp_mp3, "Video a MP3", "Saca solo el audio") { workStart(6) },
                Card(R.drawable.ic_ch_rec, "Mis grabaciones", "Canales que grabaste") { Recordings.show(this) })),   // [REC-3] [REC-2]
            Sec("AUDIO Y CONVERTIR", listOf(
                Card(R.drawable.ic_tl_convert, "Convertidor", "MP3, M4A, WAV o MP4") { workConvertPick() },   // [CONV-1][CONV-2]
                Card(R.drawable.ic_vp_speed, "Velocidad", "Del audio, sin cambiar el tono") { workStart(10) },   // [AUD-2]
                Card(R.drawable.ic_tl_bell, "Tono o alarma", "Para el teléfono") { workStart(7) },   // [VENT-1]
                Card(R.drawable.ic_mn_download, "Enlace a MP3", "Pega un enlace y descarga") { askLinkToMp3() })),
            Sec("FOTOS", listOf(
                Card(R.drawable.ic_tl_image, "Editor de imágenes", "Ajustes, recorte y texto") { workImagePick() },   // [IMG-1]
                Card(R.drawable.ic_tl_frames, "Video a fotos", "Cuadros del video") { workStart(12) },   // [VID-8]
                Card(R.drawable.ic_tl_reduce, "Reducir fotos", "Que pesen menos") { workImagesPick(4) },   // [IMG-4]
                Card(R.drawable.ic_tl_pdf, "Fotos a PDF", "Un solo documento") { workImagesPick(5) },   // [IMG-5]
                Card(R.drawable.ic_tl_collage, "Collage", "Varias fotos en una") { workImagesPick(6) },   // [IMG-6]
                Card(R.drawable.ic_tl_mark, "Marca de agua", "Tu texto en las fotos") { workImagesPick(7) })))   // [IMG-7]
        val dens = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val acc = accentColor()
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
        val textCol = ta.getColor(0, android.graphics.Color.WHITE)
        val subCol = ta.getColor(1, 0xFFAAAAAA.toInt())
        ta.recycle()
        val root = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        fun norm(t: String): String =
            java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
        fun render(query: String) {
            root.removeAllViews()
            val q = norm(query.trim())
            var first = true
            for (sec in secs) {
                val cards = sec.cards.filter { q.isEmpty() || norm(it.label + " " + it.hint).contains(q) }
                if (cards.isEmpty()) continue
                root.addView(TextView(ctx).apply {
                    text = sec.title
                    textSize = Tipo.METADATO
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    letterSpacing = 0.1f
                    setTextColor(acc)
                    setPadding(dp(6), dp(if (first) 4 else 18), dp(6), dp(6))
                })
                first = false
                for (pair in cards.chunked(2)) {
                    val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
                    for (c in pair) {
                        row.addView(workToolCard(ctx, c.icon, c.label, c.hint) { dlg?.dismiss(); c.act() }, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            setMargins(dp(4), dp(4), dp(4), dp(4))
                        })
                    }
                    if (pair.size == 1) {   // última fila con una sola tarjeta: hueco del mismo ancho para que no se estire
                        row.addView(View(ctx), android.widget.LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
                    }
                    root.addView(row, android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
            }
            if (first) {
                root.addView(TextView(ctx).apply {
                    text = "No hay herramientas con «" + query.trim() + "»"
                    textSize = Tipo.SECUNDARIO
                    setTextColor(subCol)
                    setPadding(dp(6), dp(16), dp(6), dp(8))
                })
            }
        }
        // [UI-TALLER-1] Buscador con relleno translúcido (R14), igual que las tarjetas.
        val search = android.widget.EditText(ctx).apply {
            hint = "Buscar herramienta…"
            textSize = Tipo.SECUNDARIO
            isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setTextColor(textCol)
            setHintTextColor(subCol)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(subCol)
            compoundDrawablePadding = dp(8)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x22888888)
                setStroke(dp(1), 0x33888888)
                cornerRadius = dp(14).toFloat()
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
            })
            setOnEditorActionListener { v, _, _ ->
                val imm = this@MainActivity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(v.windowToken, 0)
                true
            }
        }
        render("")
        val scroll = android.widget.ScrollView(ctx).apply { addView(root) }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(search, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(4), dp(16), dp(4)) })
            addView(scroll, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val d = builder
            .setTitle("＋ Nuevo proyecto")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg = d
        d.window?.setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        d.show()
    }

    /** Lleva a la biblioteca para elegir el archivo (un toque lo usa); «Unir» pide marcar varios con pulsación larga. */
    private fun workStart(tool: Int) {
        if (tool == 3) { workJoinPick(); return }   // [TALLER-2] Unir con lista para marcar
        workTool = tool
        groupReturn = null
        resetFilters()
        viewMode = ViewMode.ALL
        val needVideo = tool == 2 || tool == 4 || tool == 5 || tool == 6 || tool == 8 || tool == 9 || tool == 12   // [VED-1] [VID-2] [VID-8]
        when {
            needVideo && showingMusic -> showMovies()
            (tool == 7 || tool == 10 || tool == 11) && !showingMusic -> showMusic()   // [AUD-2] [AUD-3]
            else -> applyFilters()
        }
        // [DETALLES-1] sin aviso aparte: la etiqueta de arriba ya dice «…: toca un archivo» y tiene la ✕
    }

    /** Se tocó un archivo con una herramienta elegida en el Taller. */
    private fun workPicked(item: MediaItem) {
        val tool = workTool ?: return
        if (item.isMusic && (tool == 2 || tool == 4 || tool == 5 || tool == 6 || tool == 8 || tool == 9 || tool == 12)) {   // [VID-8]
            toast("Esta herramienta es para videos")
            return
        }
        workTool = null
        updateFilterChip()
        val uri = uriOf(item)
        val durMs = item.durationSec * 1000L
        val pos: () -> Long = { 0L }
        when (tool) {
            1 -> {
                if (item.isMusic) {
                    CutAudio.pauseHook = { pauseAll() }
                    CutAudio.show(this, uri, item.name, durMs, false, pos)
                } else {
                    val bldCt = AlertDialog.Builder(this)   // [PULIDO-TALLER-7]
                    val icCt = bldCt.context
                    bldCt
                        .setTitle("Cortar")
                        .setItems(arrayOf<CharSequence>(
                            CastvIcons.item(icCt, R.drawable.ic_vp_mp3, "Solo el audio → MP3"),
                            CastvIcons.item(icCt, R.drawable.ic_tl_video, "El video → MP4 (sin recodificar)"))) { _, which ->
                            CutAudio.pauseHook = { pauseAll() }
                            CutAudio.show(this, uri, item.name, durMs, which == 1, pos)
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            2 -> VideoSplit.show(this, uri, item.name)
            4 -> VideoReduce.show(this, uri, item.name)
            5 -> VideoMute.show(this, uri, item.name)
            8 -> VideoEdit.show(this, uri, item.name)   // [VED-1]
            9 -> VideoClips.gif(this, uri, item.name, 0L)   // [VID-2]
            10 -> AudioSpeed.show(this, uri, item.name)   // [AUD-2]
            11 -> AudioSilence.show(this, uri, item.name)   // [AUD-3]
            12 -> VideoFrames.show(this, uri, item.name, 0L, 0L)   // [VID-8]
            6 -> bulkMp3(listOf(item))
            7 -> {
                toast("En «Guardar en:» elige Tonos de llamada, Notificaciones o Alarmas")
                CutAudio.pauseHook = { pauseAll() }
                CutAudio.show(this, uri, item.name, durMs, false, pos)
            }
        }
    }

    /** Tarjeta de un proyecto: Reproducir · Compartir · Ubicación · Quitar de la lista (no borra el archivo). */
    private fun workProjectMenu(key: String) {
        val p = workProjects.firstOrNull { it.key == key } ?: return
        val many = p.parts.size > 1
        val bldPm = AlertDialog.Builder(this)   // [PULIDO-TALLER-6] iconos vectoriales en vez de emojis
        val icPm = bldPm.context
        bldPm
            .setTitle(p.base)
            .setItems(arrayOf<CharSequence>(
                CastvIcons.item(icPm, R.drawable.ic_vp_play, if (many) "Reproducir las partes en orden" else "Reproducir"),
                CastvIcons.item(icPm, R.drawable.ic_mn_share, if (many) "Compartir todas" else "Compartir"),
                CastvIcons.item(icPm, R.drawable.ic_mn_folder_open, "Ubicación"),
                CastvIcons.item(icPm, R.drawable.ic_tl_convert, "Usar con otra herramienta…"),
                CastvIcons.item(icPm, R.drawable.ic_mn_edit, "Cambiar el nombre…"),   // [RENOMBRAR-1]
                CastvIcons.item(icPm, R.drawable.ic_mn_remove, "Quitar de la lista"),
                CastvIcons.item(icPm, R.drawable.ic_vp_delete, if (many) "Eliminar los archivos…" else "Eliminar el archivo…"))) { _, which ->
                when (which) {
                    0 -> {
                        playlist = ArrayList(p.parts)
                        playIndex = 0
                        playingFromQueue = false
                        if (outPhone) startPlayback(p.parts[0]) else TvElegir.antesDeEnviar(this) { startPlayback(p.parts[0], 0, true) }
                    }
                    1 -> workShare(p)
                    2 -> workFolder(p)
                    3 -> workReuse(p)   // [TALLER-2]
                    4 -> workRename(p)   // [RENOMBRAR-1]
                    6 -> {   // [TALLER-2] usa la misma confirmación, papelera y PIN que Eliminar de siempre
                        workLastScan = 0L
                        confirmDelete(p.parts)
                    }
                    else -> {
                        Workshop.hide(this, p.key)
                        workProjects = workProjects.filter { it.key != p.key }
                        showWorkshop()
                        toast("Quitado de la lista (el archivo sigue en el teléfono)")
                    }
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /** [TALLER-2] Unir desde el Taller: lista de la biblioteca actual (videos o audios) para marcar 2 o más; se unen en el orden en que se marcan. */
    private fun workJoinPick() {
        val all = allItems.sortedByDescending { it.dateAdded }
        if (all.size < 2) { toast("No hay suficientes archivos para unir"); return }
        val recent = all.take(300)
        val chosen = ArrayList<MediaItem>()
        var shown: List<MediaItem> = recent
        // [BUSCA-UNIR-1] textos de búsqueda de toda la biblioteca (se preparan al escribir por 1.ª vez)
        val keys by lazy { all.map { norm(prettyTitle(it) + " " + it.name) } }
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val search = EditText(ctx).apply {
            hint = "🔎 Buscar · mantén para ver"   // [PULIDO-PRO-1b] más corto: no se corta
            textSize = Tipo.FILA
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val none = TextView(ctx).apply {
            text = "Sin resultados"
            gravity = android.view.Gravity.CENTER
            visibility = View.GONE
        }
        val rows = JoinPickAdapter(chosen)   // [UNIR-MINI-1]
        val photos = ArrayList<MediaItem>()   // [UNIR-6] fotos añadidas con «＋ Añadir fotos» (van aparte: se unen solas, sin videos)
        val photosNote = TextView(ctx).apply {
            textSize = Tipo.SECUNDARIO
            visibility = View.GONE
        }
        val list = ListView(ctx).apply { adapter = rows }
        // [DIALOGOS-12] «＋ Añadir fotos» va dentro del recuadro: con tres botones abajo se apilaban
        val addPhotos = if (showingMusic) null else android.widget.Button(ctx).apply {
            text = "＋ Añadir fotos"
            DevUi.pill(this)
        }
        val fill = {
            rows.items = shown
            rows.notifyDataSetChanged()
            none.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        }
        fill()
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val side = (16 * resources.displayMetrics.density).toInt()
            setPadding(side, 0, side, 0)
            addView(search)
            if (addPhotos != null) addView(addPhotos, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(photosNote)
            addView(none)
            addView(list, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.40f).toInt(), 1f))
        }
        val dlg = builder
            .setTitle(CastvIcons.emoji(this@MainActivity, if (showingMusic) "🔗 Unir audios" else "🔗 Unir videos"))
            .setView(box)
            .setPositiveButton("Siguiente", null)
            .setNegativeButton("Cancelar", null)
            .create()
        val refreshNext = {   // [UNIR-6] el botón y el aviso de fotos
            val total = chosen.size + photos.size
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).text = if (total == 0) "Siguiente" else "Siguiente ($total)"
            photosNote.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
            photosNote.text = countLabel(photos.size, "foto añadida", "fotos añadidas") + " (van al final; ordénalas en el paso siguiente). Toca aquí para quitarlas."
        }
        photosNote.setOnClickListener {
            photos.clear()
            refreshNext()
        }
        list.setOnItemClickListener { _, _, pos, _ ->
            val m = shown[pos]
            if (!chosen.remove(m)) chosen.add(m)
            rows.notifyDataSetChanged()   // [UNIR-MINI-1] renumera 1, 2, 3…
            refreshNext()
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->   // [UNIR-VER-1] no cambia las marcas
            workPreview(shown[pos])
            true
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = norm(s?.toString()?.trim() ?: "")
                shown = if (q.isEmpty()) recent else all.filterIndexed { i, _ -> keys[i].contains(q) }
                fill()
            }
        })
        dlg.show()
        addPhotos?.setOnClickListener {   // [UNIR-6] elegir fotos con el selector del sistema
            photoSink = { added ->
                val room = VideoJoin.MAX_FILES - photos.size
                photos.addAll(added.take(maxOf(0, room)))
                if (added.size > room) toast("Máximo ${VideoJoin.MAX_FILES} archivos a la vez")
                refreshNext()
            }
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("image/*")
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqPhotos)
            } catch (e: Exception) {
                toast("No se pudo abrir el selector de archivos")
            }
        }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val finalList: ArrayList<MediaItem> = if (photos.isNotEmpty()) ArrayList(chosen + photos) else chosen   // [UNIR-6b] videos y fotos juntos
            if (finalList.size < 2) { toast("Marca 2 o más, en el orden en que quieres unirlos"); return@setOnClickListener }
            if (finalList.size > VideoJoin.MAX_FILES) { toast("Máximo ${VideoJoin.MAX_FILES} archivos a la vez"); return@setOnClickListener }
            // [UNIR-4] los audios de cualquier formato se unen (si no son .m4a iguales, se recodifican a M4A)
            if (Mp3Converter.running.get() || LinkDownload.running.get()) { toast("Ya hay una conversión o descarga en curso"); return@setOnClickListener }
            // [UNIR-ORDEN-1] la lista de marcar sigue abierta detrás: «Volver» regresa sin perder las marcas
            workJoinOrder(finalList, onClose = { rows.notifyDataSetChanged() }) {
                if (Mp3Converter.running.get() || LinkDownload.running.get()) {
                    toast("Ya hay una conversión o descarga en curso")
                } else {
                    val vid = !showingMusic
                    val goName = { photoMs: Long ->
                        askJoinName(finalList[0], vid) { nm ->   // [UNIR-NOMBRE-1] si se cancela, la lista de marcar sigue abierta
                            dlg.dismiss()
                            runJoin(ArrayList(finalList), vid, nm, photoMs)
                        }
                    }
                    if (photos.isNotEmpty()) askPhotoSeconds { sec -> goName(sec * 1000L) } else goName(0L)   // [UNIR-6]
                }
            }
        }
    }

    /** [IMG-1] Abre el selector de archivos de Android para elegir la foto; el resultado llega a onActivityResult. */
    @Suppress("DEPRECATION")
    private fun workImagePick() {
        if (ImageEdit.running) { toast("Ya se está guardando una imagen"); return }
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
            startActivityForResult(i, reqImage)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** [IMG-4] [IMG-5] Abre el selector de archivos de Android para elegir una o varias fotos; el resultado llega a onActivityResult (reqImgTool). */
    @Suppress("DEPRECATION")
    private fun workImagesPick(mode: Int) {
        imgToolMode = mode
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqImgTool)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** [IMG-7] Elige el logo de la marca de agua (una sola imagen) y se lo da a [cb]. */
    @Suppress("DEPRECATION")
    private fun workLogoPick(cb: (Uri) -> Unit) {
        logoSink = cb
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*"), reqLogo)
        } catch (e: Exception) {
            logoSink = null
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** [CONV-1] Convertidor: marcar uno o varios archivos de la biblioteca actual (Pistas o Videos) y elegir el formato. */
    private fun workConvertPick() {
        val all = allItems.sortedByDescending { it.dateAdded }
        if (all.isEmpty()) { toast("No hay archivos para convertir"); return }
        val recent = all.take(300)
        val chosen = ArrayList<MediaItem>()
        var shown: List<MediaItem> = recent
        val keys by lazy { all.map { norm(prettyTitle(it) + " " + it.name) } }
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val search = EditText(ctx).apply {
            hint = "🔎 Buscar · mantén para ver"   // [PULIDO-PRO-1b] más corto: no se corta
            textSize = Tipo.FILA
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val none = TextView(ctx).apply {
            text = "Sin resultados"
            gravity = android.view.Gravity.CENTER
            visibility = View.GONE
        }
        val rows = JoinPickAdapter(chosen)
        val list = ListView(ctx).apply { adapter = rows }
        val fill = {
            rows.items = shown
            rows.notifyDataSetChanged()
            none.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        }
        fill()
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val side = (16 * resources.displayMetrics.density).toInt()
            setPadding(side, 0, side, 0)
            addView(search)
            addView(none)
            addView(list, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.45f).toInt(), 1f))
        }
        val dlg = builder
            .setTitle(CastvIcons.emoji(this@MainActivity, if (showingMusic) "🔄 Convertir audios" else "🔄 Convertir videos"))
            .setView(box)
            .setPositiveButton("Siguiente", null)
            .setNegativeButton("Cancelar", null)
            .create()
        list.setOnItemClickListener { _, _, pos, _ ->
            val m = shown[pos]
            if (!chosen.remove(m)) chosen.add(m)
            rows.notifyDataSetChanged()
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).text =
                if (chosen.isEmpty()) "Siguiente" else "Siguiente (${chosen.size})"
        }
        list.setOnItemLongClickListener { _, _, pos, _ ->
            workPreview(shown[pos])
            true
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = norm(s?.toString()?.trim() ?: "")
                shown = if (q.isEmpty()) recent else all.filterIndexed { i, _ -> keys[i].contains(q) }
                fill()
            }
        })
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (chosen.isEmpty()) { toast("Marca uno o más archivos"); return@setOnClickListener }
            if (chosen.size > AudioConvert.MAX_FILES) { toast("Máximo ${AudioConvert.MAX_FILES} archivos a la vez"); return@setOnClickListener }
            if (Mp3Converter.running.get() || LinkDownload.running.get() || AudioConvert.running.get()) {
                toast("Ya hay una conversión o descarga en curso")
                return@setOnClickListener
            }
            AudioConvert.show(this, chosen.map { uriOf(it) to it.name }, hasVideo = !showingMusic, onStart = { dlg.dismiss() },   // [CONV-2]
                onShown = { dlg.hide() }, onCancel = { dlg.show() })   // [PULIDO-TALLER-1] sin dos recuadros apilados: el de elegir archivos vuelve si se cancela
        }
    }

    /** [UNIR-ORDEN-1] Revisar y cambiar el orden con ↑ ↓ antes de unir. Cambia directamente la lista `order`. */
    private fun workJoinOrder(order: ArrayList<MediaItem>, onClose: () -> Unit, onJoin: () -> Unit) {
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        val rows = object : BaseAdapter() {
            override fun getCount() = order.size
            override fun getItem(position: Int) = order[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val adapterRef = this
                val item = order[position]
                // filas nuevas cada vez: son 20 como mucho y así los botones nunca apuntan a otra posición
                val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                val pic = FrameLayout(ctx).apply {
                    setBackgroundResource(R.drawable.bg_thumb)
                    clipToOutline = true
                    addView(ImageView(ctx).apply {
                        setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
                    }, FrameLayout.LayoutParams(dp(24), dp(24), android.view.Gravity.CENTER))
                    addView(thumb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                }
                bindThumb(item, thumb)
                val name = TextView(ctx).apply {
                    textSize = Tipo.SECUNDARIO
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(8), 0, dp(4), 0)
                    text = "${position + 1}. " + prettyTitle(item) +
                        (if (item.durationSec > 0) "  ·  " + fmt(item.durationSec) else "")
                }
                fun arrow(label: String, to: Int, desc: String) = TextView(ctx).apply {
                    text = label
                    textSize = Tipo.GRANDE
                    gravity = android.view.Gravity.CENTER
                    contentDescription = desc
                    setTextColor(accentColor())
                    val can = to >= 0 && to < order.size
                    isEnabled = can
                    alpha = if (can) 1f else 0.25f
                    setOnClickListener {
                        java.util.Collections.swap(order, position, to)
                        adapterRef.notifyDataSetChanged()
                    }
                }
                return android.widget.LinearLayout(ctx).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                    addView(pic, android.widget.LinearLayout.LayoutParams(dp(if (item.isMusic) 48 else 72), dp(48)))
                    addView(name, android.widget.LinearLayout.LayoutParams(0, wrap, 1f))
                    addView(arrow("↑", position - 1, "Subir"), android.widget.LinearLayout.LayoutParams(dp(44), dp(48)))
                    addView(arrow("↓", position + 1, "Bajar"), android.widget.LinearLayout.LayoutParams(dp(44), dp(48)))
                }
            }
        }
        val note = TextView(ctx).apply {
            text = if (order.all { it.id < 0L }) "Se unirán de arriba abajo, cada foto el mismo tiempo, sin sonido."   // [UNIR-6]
                   else if (order.any { it.id < 0L }) "Se unirán de arriba abajo, siempre recodificando (tarda más); las fotos duran todas lo mismo y no llevan sonido."   // [UNIR-6b]
                   else "Se unirán de arriba abajo. Sin recodificar: solo funciona si todos son iguales (mismo códec, tamaño y giro)."
            textSize = Tipo.SECUNDARIO
        }
        val list = ListView(ctx).apply { adapter = rows }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            addView(note)
            addView(list, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.5f).toInt(), 1f))
        }
        val d = builder
            .setTitle(CastvIcons.emoji(this@MainActivity, "🔗 Unir " + order.size + (if (showingMusic) " audios" else if (order.all { it.id < 0L }) " fotos" else if (order.any { it.id < 0L }) " archivos" else " videos")))   // [UNIR-6]
            .setView(box)
            .setPositiveButton("Unir") { _, _ -> onJoin() }
            .setNegativeButton("Volver", null)
            .create()
        d.setOnDismissListener { onClose() }
        d.show()
    }

    /** [UNIR-VER-1] Ver u oír un archivo sin salir de la lista de Unir (reproductor propio; se detiene al cerrar). */
    private fun workPreview(item: MediaItem) {
        if (localActive) pauseAll()   // solo lo que suena en el teléfono; el TV no se toca
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        val match = android.widget.LinearLayout.LayoutParams.MATCH_PARENT
        val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        val video = android.widget.VideoView(ctx)
        val stage = FrameLayout(ctx).apply {
            addView(video, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT, android.view.Gravity.CENTER))
        }
        val time = TextView(ctx).apply { text = "Cargando…"; gravity = android.view.Gravity.CENTER }
        val bar = SeekBar(ctx).apply { isEnabled = false }
        val play = Button(ctx).apply { text = "⏸ Pausa"; isEnabled = false }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
            addView(stage, android.widget.LinearLayout.LayoutParams(match, dp(if (item.isMusic) 64 else 260)))
            addView(bar, android.widget.LinearLayout.LayoutParams(match, wrap))
            addView(time, android.widget.LinearLayout.LayoutParams(match, wrap))
            addView(play, android.widget.LinearLayout.LayoutParams(match, wrap))
        }
        val d = builder.setTitle(prettyTitle(item)).setView(box).setNegativeButton("Cerrar", null).create()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var ready = false
        var touching = false
        val tick = object : Runnable {
            override fun run() {
                if (!d.isShowing) return
                if (ready) {
                    if (!touching) bar.progress = video.currentPosition
                    time.text = fmt(video.currentPosition / 1000) + " / " + fmt(maxOf(video.duration, 0) / 1000)
                    play.text = if (video.isPlaying) "⏸ Pausa" else "▶ Reproducir"
                }
                handler.postDelayed(this, 400)
            }
        }
        video.setOnPreparedListener {
            ready = true
            bar.max = maxOf(video.duration, 0)
            bar.isEnabled = true
            play.isEnabled = true
            video.start()
        }
        video.setOnErrorListener { _, _, _ ->
            ready = false
            bar.isEnabled = false
            play.isEnabled = false
            time.text = "No se puede reproducir este archivo aquí"
            true
        }
        play.setOnClickListener { if (video.isPlaying) video.pause() else video.start() }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) video.seekTo(p) }
            override fun onStartTrackingTouch(sb: SeekBar) { touching = true }
            override fun onStopTrackingTouch(sb: SeekBar) { touching = false }
        })
        d.setOnDismissListener {
            handler.removeCallbacks(tick)
            video.stopPlayback()
        }
        d.show()
        video.setVideoURI(uriOf(item))
        handler.post(tick)
    }

    /** [UNIR-MINI-1] Filas de «Unir»: miniatura con duración, nombre, carpeta y fecha, y el número de orden al marcar. */
    private inner class JoinPickAdapter(private val chosen: List<MediaItem>) : BaseAdapter() {
        var items: List<MediaItem> = emptyList()

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].id

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? android.widget.LinearLayout) ?: newRow(parent.context)
            val h = row.tag as JoinRow
            val item = items[position]
            h.icon.setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
            bindThumb(item, h.thumb)
            h.time.text = if (item.durationSec > 0) fmt(item.durationSec) else ""
            h.time.visibility = if (item.durationSec > 0) View.VISIBLE else View.GONE
            h.name.text = prettyTitle(item)
            val info = ArrayList<String>()
            if (item.folder != "(raíz)") info.add(folderLabel(item.folder))   // [CARPETA-RUTA-1]
            if (item.dateAdded > 0) info.add(shortDate(item.dateAdded))
            h.info.text = info.joinToString("  ·  ")
            val n = chosen.indexOf(item) + 1
            h.mark.text = if (n > 0) n.toString() else ""
            h.mark.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                if (n > 0) setColor(accentColor())
                else setStroke((2 * resources.displayMetrics.density).toInt(), col(R.color.vlc_muted))
            }
            row.contentDescription = h.name.text.toString() + if (n > 0) ", marcado, número $n" else ", sin marcar"
            return row
        }

        private fun newRow(ctx: Context): android.widget.LinearLayout {
            fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
            val match = FrameLayout.LayoutParams.MATCH_PARENT
            val wrap = FrameLayout.LayoutParams.WRAP_CONTENT
            val icon = ImageView(ctx)
            val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val time = TextView(ctx).apply {
                textSize = Tipo.METADATO
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(0xB0000000.toInt())
                setPadding(dp(4), 0, dp(4), 0)
            }
            val pic = FrameLayout(ctx).apply {
                setBackgroundResource(R.drawable.bg_thumb)
                clipToOutline = true
                addView(icon, FrameLayout.LayoutParams(dp(28), dp(28), android.view.Gravity.CENTER))
                addView(thumb, FrameLayout.LayoutParams(match, match))
                addView(time, FrameLayout.LayoutParams(wrap, wrap, android.view.Gravity.BOTTOM or android.view.Gravity.END))
            }
            val name = TextView(ctx).apply {
                textSize = Tipo.SECUNDARIO
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            val info = TextView(ctx).apply {
                textSize = Tipo.METADATO
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(col(R.color.vlc_muted))
            }
            val texts = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
                addView(name)
                addView(info)
            }
            val mark = TextView(ctx).apply {
                textSize = Tipo.SECUNDARIO
                gravity = android.view.Gravity.CENTER
                setTextColor(android.graphics.Color.BLACK)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            return android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                // los videos van con miniatura ancha; los audios, con carátula cuadrada
                addView(pic, android.widget.LinearLayout.LayoutParams(dp(if (showingMusic) 60 else 104), dp(60)))
                addView(texts, android.widget.LinearLayout.LayoutParams(0, wrap, 1f))
                addView(mark, android.widget.LinearLayout.LayoutParams(dp(28), dp(28)))
                tag = JoinRow(icon, thumb, time, name, info, mark)
            }
        }
    }

    private class JoinRow(val icon: ImageView, val thumb: ImageView, val time: TextView,
                          val name: TextView, val info: TextView, val mark: TextView)

    /** [TALLER-2] «Usar con otra herramienta»: el mismo archivo (la 1.ª parte, si hay varias) sin volver a buscarlo. */
    private fun workReuse(p: Workshop.Project) {
        val item = p.parts[0]
        val tools = if (item.isMusic) intArrayOf(1, 7) else intArrayOf(1, 2, 4, 5, 6, 8, 9, 12)   // [VED-1] [VID-2] [VID-8]
        val bldRu = AlertDialog.Builder(this)   // [PULIDO-TALLER-7]
        val icRu = bldRu.context
        bldRu
            .setTitle(p.base)
            .setItems(Array<CharSequence>(tools.size) { CastvIcons.item(icRu, workToolIcon(tools[it]), workToolLabel(tools[it])) }) { _, which ->
                workTool = tools[which]
                workPicked(item)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun workShare(p: Workshop.Project) {
        if (p.parts.size > 50) { toast("Se pueden compartir hasta 50 a la vez"); return }
        val uris = ArrayList<Uri>()
        for (m in p.parts) uris.add(uriOf(m))
        val type = if (p.parts.all { it.isMusic }) "audio/*" else "video/*"
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Compartir"))
        } catch (e: Exception) {
            toast("No se pudo compartir")
        }
    }

    // ------------------------------------------- [TALLER-COMPARTIR-1] compartir varios proyectos

    /** Lista sin nada marcado para elegir varios proyectos y enviarlos juntos (máximo 50 archivos en total). No borra ni cambia nada. */
    private fun workSharePick() {
        val all = workSorted()
        if (all.isEmpty()) { toast("Aún no hay proyectos"); return }
        val chosen = LinkedHashSet<String>()
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val side = (16 * resources.displayMetrics.density).toInt()
        val summary = TextView(ctx).apply { text = "Nada marcado"; textSize = Tipo.SECUNDARIO }
        val rows = WorkCleanAdapter(all, chosen)
        val list = ListView(ctx).apply { adapter = rows }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(side, 0, side, 0)
            addView(summary)
            addView(list, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.5f).toInt(), 1f))
        }
        val dlg = builder
            .setTitle(CastvIcons.emoji(this@MainActivity, "📤 Compartir varios"))
            .setView(box)
            .setPositiveButton("Compartir", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        val ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
        ok.isEnabled = false
        fun picked() = all.filter { it.key in chosen }
        list.setOnItemClickListener { _, _, pos, _ ->
            val key = all[pos].key
            if (!chosen.remove(key)) chosen.add(key)
            rows.notifyDataSetChanged()
            val sel = picked()
            val n = sel.sumOf { it.parts.size }
            ok.isEnabled = sel.isNotEmpty() && n <= 50
            summary.text = if (sel.isEmpty()) "Nada marcado" else
                "Marcado: " + countLabel(sel.size, "proyecto", "proyectos") + " · " +
                countLabel(n, "archivo", "archivos") + " · " +
                android.text.format.Formatter.formatShortFileSize(this, sel.sumOf { it.bytes }) +
                (if (n > 50) "\nMáximo 50 archivos a la vez: desmarca alguno" else "")
        }
        ok.setOnClickListener {
            val files = picked().flatMap { it.parts }
            if (files.isNotEmpty() && files.size <= 50) {
                dlg.dismiss()
                workShareFiles(files)
            }
        }
    }

    /** Envía varios archivos juntos con el menú de compartir de Android (audio y video mezclados: tipo genérico). */
    private fun workShareFiles(files: List<MediaItem>) {
        val uris = ArrayList<Uri>()
        for (m in files) uris.add(uriOf(m))
        val type = when {
            files.all { it.isMusic } -> "audio/*"
            files.none { it.isMusic } -> "video/*"
            else -> "*/*"
        }
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Compartir"))
        } catch (e: Exception) {
            toast("No se pudo compartir")
        }
    }

    // ------------------------------------------- [RENOMBRAR-1] cambiar el nombre de un proyecto

    private val workPartRe = Regex(" \\(parte (\\d+) de (\\d+)\\)")
    private val workReservedRe = Regex(" ?\\((corte|unido|reducido|sin audio)\\)| ?\\(parte \\d+ de \\d+\\)")

    /** Nombre nuevo de un archivo: la base nueva + lo que iba después de la base (sufijo y extensión, o « (parte N de M)»). null si no se puede calcular. */
    private fun workNewName(kind: String, oldBase: String, m: MediaItem, newBase: String): String? {
        val n = m.name
        val rest: String? = when (kind) {
            "p" -> workPartRe.find(n)?.let { n.substring(it.range.first) }
            "r" -> n.lastIndexOf('.').let { if (it > 0) n.substring(it) else null }
            else -> if (n.startsWith(oldBase) && n.length > oldBase.length) n.substring(oldBase.length) else null
        }
        return if (rest.isNullOrEmpty()) null else newBase + rest
    }

    /** ✏️ en la tarjeta: cambia el nombre del archivo (o de todas las partes). Conserva el sufijo que el Taller reconoce y la extensión. */
    private fun workRename(p: Workshop.Project) {
        if (Build.VERSION.SDK_INT < 29) { toast("Cambiar el nombre necesita Android 10 o más"); return }
        val cur = playingItem
        if (cur != null && p.parts.any { it.id == cur.id && it.isMusic == cur.isMusic }) {
            toast("Detén la reproducción de este archivo antes de cambiarle el nombre")
            return
        }
        val kind = p.key.substringBefore('|')
        val first = p.parts[0]
        val oldBase = if (kind == "r") first.name.substringBeforeLast('.') else p.base
        if (p.parts.any { workNewName(kind, oldBase, it, "x") == null }) { toast("No se puede cambiar el nombre de este proyecto"); return }
        val sample = workNewName(kind, oldBase, first, "") ?: ""
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val side = (20 * resources.displayMetrics.density).toInt()
        val et = EditText(ctx).apply {
            setText(oldBase)
            setSingleLine(true)
            hint = "Nombre"
            setSelection(text.length)
        }
        val box = android.widget.LinearLayout(ctx).apply {
            setPadding(side, side / 2, side, 0)
            addView(et, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dlg = builder
            .setTitle("Cambiar el nombre")   // [PULIDO-TALLER-6]
            .setMessage("Se guardará como «nombre" + sample + "»" +
                (if (p.parts.size > 1) " (y las otras " + (p.parts.size - 1) + " partes igual)." else ".") +
                "\nLa app conserva el final para reconocer el proyecto. Favoritos, listas y marcadores se mantienen.")
            .setView(box)
            .setPositiveButton("Cambiar") { _, _ ->
                var nb = et.text.toString().replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_").replace(workReservedRe, "").trim()
                val ext = first.name.substringAfterLast('.', "")
                if (ext.isNotEmpty() && nb.endsWith("." + ext, ignoreCase = true)) nb = nb.dropLast(ext.length + 1)
                nb = nb.trim().trimEnd('.', ' ').take(100).trim()
                if (nb.isEmpty()) { toast("Escribe un nombre"); return@setPositiveButton }
                if (nb == oldBase) { toast("Es el mismo nombre"); return@setPositiveButton }
                workRenameRun(p, kind, oldBase, nb)
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
    }

    private fun workRenameRun(p: Workshop.Project, kind: String, oldBase: String, newBase: String) {
        val pairs = ArrayList<Pair<MediaItem, String>>()
        for (m in p.parts) pairs.add(m to (workNewName(kind, oldBase, m, newBase) ?: return))
        val recUri = if (kind == "r") p.key.removePrefix("r|") else null
        thread {
            val err = workRenameFiles(pairs, recUri)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (err != null) { toast(err); return@runOnUiThread }
                toast("Nombre cambiado")
                workLastScan = 0L
                loadMedia(showingMusic, true)   // la biblioteca también ve el nombre nuevo
                if (viewMode == ViewMode.WORKSHOP) showWorkshop()
            }
        }
    }

    /** Renombra en MediaStore (Android 10+; solo archivos que CASTV creó) y pasa a la clave nueva lo guardado. null = bien; si no, el mensaje. Si uno falla, deshace los anteriores. */
    private fun workRenameFiles(pairs: List<Pair<MediaItem, String>>, recUri: String?): String? {
        for ((m, nn) in pairs) if (workNameTaken(m, nn)) return "Ya hay un archivo llamado «$nn» en esa carpeta"
        val done = ArrayList<MediaItem>()
        for ((m, nn) in pairs) {
            try {
                val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, nn) }
                if (contentResolver.update(uriOf(m), v, null, null) <= 0) throw IllegalStateException()
                done.add(m)
            } catch (e: Exception) {
                for (dm in done) {
                    try {
                        val b = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, dm.name) }
                        contentResolver.update(uriOf(dm), b, null, null)
                    } catch (x: Exception) { DebugLog.err("MAIN renombrar-deshacer", x) }
                }
                return if (e is SecurityException) "Android no deja cambiar el nombre de este archivo (no lo creó CASTV)"
                       else "No se pudo cambiar el nombre"
            }
        }
        for ((m, nn) in pairs) {
            val fin = workDisplayName(m) ?: nn
            val oldK = Store.key(m)
            val newK = Store.keyFor(m, fin)
            Store.renameKey(oldK, newK)
            Lrc.moveSaved(this, oldK, newK)
            if (recUri != null) Workshop.renameRecord(this, recUri, fin)
        }
        return null
    }

    /** ¿Ya hay otro archivo (de cualquier tipo) con ese nombre en la misma carpeta? */
    private fun workNameTaken(m: MediaItem, name: String): Boolean {
        if (name.equals(m.name, ignoreCase = true)) return false
        if (Build.VERSION.SDK_INT < 29) return false
        return try {
            val rel = if (m.folder == "(raíz)") "" else m.folder.trimEnd('/') + "/"
            contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID),
                MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                arrayOf(name, rel), null)?.use { it.count > 0 } ?: false
        } catch (e: Exception) { false }
    }

    /** Nombre que Android dejó al archivo tras renombrarlo (puede ajustarlo). */
    private fun workDisplayName(m: MediaItem): String? = try {
        contentResolver.query(uriOf(m), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) { null }

    private fun workFolder(p: Workshop.Project) {
        val folder = p.parts[0].folder
        if (!folder.contains("download", ignoreCase = true)) {
            toast("Está en la carpeta «" + folder.trimEnd('/').substringAfterLast('/') + "»")
            return
        }
        try {
            startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast("No hay una app de archivos para abrir la carpeta")
        }
    }

    // ------------------------------------------- [CORTAR-1a] Cortar audio de lo que suena

    /** ✂️ en «Reproduciendo»: elige inicio y fin de la pista (o video) actual y guarda ese tramo como MP3 en Descargas. */
    private fun cutPlaying() {
        val item = playingItem
        if (item == null) { toast("No hay nada reproduciéndose"); return }
        val uri = uriOf(item)
        val durMs = item.durationSec * 1000L
        val pos: () -> Long = {
            var p = seekBar.progress * 1000L
            withLocal { mp -> p = mp.currentPosition.toLong() }
            p
        }
        if (item.isMusic) {
            CutAudio.pauseHook = { pauseAll() }   // [CORTAR-2] «Oír el tramo» pausa antes lo que suene en CASTV
            CutAudio.show(this, uri, item.name, durMs, false, pos)
        } else {   // [CORTAR-1b] un video: audio a MP3 o el tramo de video en .mp4
            val bldCv = AlertDialog.Builder(this)   // [PULIDO-TALLER-7]
            val icCv = bldCv.context
            bldCv
                .setTitle("Cortar")
                .setItems(arrayOf<CharSequence>(
                    CastvIcons.item(icCv, R.drawable.ic_vp_mp3, "Solo el audio → MP3"),
                    CastvIcons.item(icCv, R.drawable.ic_tl_video, "El video → MP4 (sin recodificar)"),
                    CastvIcons.item(icCv, R.drawable.ic_tl_split, "Dividir por tamaño (partes de X MB)"),
                    CastvIcons.item(icCv, R.drawable.ic_tl_reduce, "Reducir peso (recodifica a X MB)"),
                    CastvIcons.item(icCv, R.drawable.ic_vol_off, "Quitar el audio (copia sin sonido)"),
                    CastvIcons.item(icCv, R.drawable.ic_tl_video, "Editar: recortar · girar · velocidad"))) { _, which ->
                    if (which == 2) {   // [DIVIDIR-1]
                        VideoSplit.show(this, uri, item.name)
                    } else if (which == 3) {   // [REDUCIR-1]
                        VideoReduce.show(this, uri, item.name)
                    } else if (which == 4) {   // [QUITAR-AUDIO-1]
                        VideoMute.show(this, uri, item.name)
                    } else if (which == 5) {   // [VED-1]
                        VideoEdit.show(this, uri, item.name)
                    } else {
                        CutAudio.pauseHook = { pauseAll() }   // [CORTAR-2]
                        CutAudio.show(this, uri, item.name, durMs, which == 1, pos)
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    // ------------------------------------------- [MP3-LOTE-1] Varios videos → MP3

    @Volatile private var batchCancel = false

    /** Convierte a MP3 los videos seleccionados, uno tras otro (Descargas). Si uno falla sigue con el siguiente; Cancelar corta el lote. */
    private fun bulkMp3(src: List<MediaItem> = selectedItems()) {   // [TALLER-1] el Taller lo llama con un solo video
        val vids = src.filter { !it.isMusic }
        if (vids.isEmpty()) { toast("Selecciona videos"); return }
        if (Mp3Converter.running.get() || LinkDownload.running.get()) { toast("Ya hay una conversión o descarga en curso"); return }
        val app = applicationContext
        val total = vids.size
        val uris = vids.map { uriOf(it) }
        val title = "🎵 Convertir a MP3"
        batchCancel = false
        LinkJobNotifier.cancel = false   // [DESCARGA-BG-2]
        actionMode?.finish()
        // [DESCARGA-BG-2] con las notificaciones permitidas va en segundo plano (notificación con % y Cancelar);
        // si Android las tiene apagadas para CASTV, queda el recuadro de siempre (dlg != null)
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Preparando… 1 de $total")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                batchCancel = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando… 1 de $total", -1)
            toast("En segundo plano: mira la notificación para ver el avance o cancelar")
        }
        val isCancelled = { batchCancel || LinkJobNotifier.cancel }
        thread {
            var okN = 0
            var failN = 0
            var cancelled = false
            var lastName = ""
            var lastUri: Uri? = null
            for ((k, m) in vids.withIndex()) {
                if (isCancelled()) { cancelled = true; break }
                val r = try {
                    Mp3Converter.convert(app, uris[k], m.name, { pct ->
                        val text = "Convirtiendo ${k + 1} de $total… $pct %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, (k * 100 + pct) / total)
                        else runOnUiThread { if (!isFinishing && dlg.isShowing && !batchCancel) dlg.setMessage(text) }
                    }, isCancelled)
                } catch (e: Throwable) {
                    Mp3Converter.Result(false, "Error: " + e.javaClass.simpleName)
                }
                if (r.cancelled) { cancelled = true; break }
                if (r.ok) { okN++; lastName = r.savedAs; lastUri = r.uri } else failN++
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
                val summary = "🎵 $okN de $total en Descargas" +
                    (if (failN > 0) " · $failN no se pudieron convertir (sin audio o formato no compatible)" else "") +
                    (if (cancelled) " · cancelado" else "")
                // [DESCARGA-BG-2] con la app a la vista, lo de siempre; en segundo plano, notificación final
                val front = !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                if (dlg != null || front || cancelled) {
                    if (dlg == null) LinkJobNotifier.clear(app)
                    if (okN == 1 && failN == 0 && !cancelled) {
                        SavedFile.offer(this, "🎵", lastName, lastUri)   // [MP3-ABRIR-1]
                    } else {
                        Toast.makeText(app, summary, Toast.LENGTH_LONG).show()
                    }
                } else if (okN == 1 && failN == 0) {
                    LinkJobNotifier.done(app, "🎵 Guardado en Descargas", lastName, lastUri)
                } else {
                    LinkJobNotifier.done(app, if (okN > 0) "🎵 Conversión terminada" else "🎵 No se pudo completar", summary.removePrefix("🎵 "), null, folder = okN > 0)   // [CARPETA-1]
                }
            }
        }
    }

    // ------------------------------------------- [UNIR-1] Varios videos (o audios) → uno solo

    /** Une los videos (o audios .m4a/AAC) seleccionados en un solo archivo en Descargas, en el orden de la lista y sin recodificar. */
    private fun bulkJoin() {
        val sel = selectedItems()
        val allVid = sel.all { !it.isMusic }
        val allMus = sel.all { it.isMusic }
        if (sel.size < 2 || (!allVid && !allMus)) { toast("Selecciona 2 o más videos, o 2 o más audios (no mezclados)"); return }
        if (sel.size > VideoJoin.MAX_FILES) { toast("Máximo ${VideoJoin.MAX_FILES} archivos a la vez"); return }
        if (Mp3Converter.running.get() || LinkDownload.running.get()) { toast("Ya hay una conversión o descarga en curso"); return }
        // [UNIR-4] los audios de cualquier formato se unen (si no son .m4a iguales, se recodifican a M4A)
        val order = sel.mapIndexed { i, m -> "${i + 1}. ${m.name}" }.joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, "🔗 Unir " + sel.size + (if (allVid) " videos" else " audios")))
            .setMessage("Se unirán en este orden (el de la lista; cámbialo con «Ordenar»):\n\n" + order +
                (if (allVid) "\n\nSi todos son iguales (mismo códec, tamaño y giro) se unen sin recodificar y sin perder calidad. Si no lo son, se recodifican a MP4 (H.264): tarda más, se ajustan al tamaño del primero y se pierde algo de calidad."   // [UNIR-3]
                 else "\n\nSi todos son .m4a (AAC) iguales se unen sin recodificar y sin perder calidad. Si no (MP3, WAV, FLAC, OGG…), se recodifican a M4A (AAC): tarda más y se pierde algo de calidad.")   // [UNIR-4]
                )
            .setPositiveButton("Unir") { _, _ -> askJoinName(sel[0], allVid) { nm -> runJoin(sel, allVid, nm) } }   // [UNIR-NOMBRE-1]
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [UNIR-6] Cuánto dura cada foto en el video unido. Cancelar no une nada. */
    private fun askPhotoSeconds(go: (Long) -> Unit) {
        val secs = longArrayOf(2L, 3L, 5L, 10L)
        AlertDialog.Builder(this)
            .setTitle("Duración de cada foto")
            .setItems(arrayOf("2 segundos", "3 segundos", "5 segundos", "10 segundos")) { _, which -> go(secs[which]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * [UNIR-NOMBRE-1] Pide el nombre del resultado antes de unir. Vacío = el de siempre (nombre del 1.º). La app añade « (unido)»
     * (así el Taller lo reconoce) y la extensión; los caracteres que no valen en un archivo se cambian por «_». Cancelar no une nada.
     * Entrega el nombre con extensión para que `Mp3Converter.cleanTitle` solo quite esa (un nombre como «Fiesta 12.30» no se corta).
     */
    private fun askJoinName(first: MediaItem, video: Boolean, go: (String?) -> Unit) {
        val ext = if (video) ".mp4" else ".m4a"
        val tail = Regex("\\s*\\(unido\\)\\s*$")
        val def = Mp3Converter.cleanTitle(first.name).replace(tail, "")
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val side = (20 * resources.displayMetrics.density).toInt()
        val et = EditText(ctx).apply {
            setText(def)
            setSingleLine(true)
            hint = "Nombre del archivo"
            setSelection(text.length)
        }
        // [VID-4b] fundido al empezar y al terminar toda la unión (obliga a recodificar)
        val fadeSp = android.widget.Spinner(ctx)
        fadeSp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, VideoExtras.FADE)
        val fadeLb = android.widget.TextView(ctx).apply { text = "Fundido al empezar y al terminar (se recodifica: tarda más)"; textSize = Tipo.SECUNDARIO }
        // [UNIR-7] fundido a negro entre clip y clip (también obliga a recodificar)
        val dipSp = android.widget.Spinner(ctx)
        dipSp.adapter = android.widget.ArrayAdapter(ctx, android.R.layout.simple_spinner_dropdown_item, arrayOf("Sin fundido", "Corto (0,5 s)", "Medio (1 s)", "Largo (1,5 s)"))
        val dipLb = android.widget.TextView(ctx).apply { text = "Fundido a negro entre clips (se recodifica: tarda más)"; textSize = Tipo.SECUNDARIO }
        val box = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(side, side / 2, side, 0)
            addView(et, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(fadeLb, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = side / 2 })
            addView(fadeSp, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(dipLb, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = side / 2 })
            addView(dipSp, android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dlg = builder
            .setTitle(CastvIcons.emoji(this@MainActivity, "🔗 Nombre del resultado"))
            .setMessage("Se guardará en Descargas como «nombre (unido)$ext». Déjalo vacío para usar el del primer archivo.")
            .setView(box)
            .setPositiveButton("Unir") { _, _ ->
                val typed = et.text.toString().trim().replace(tail, "").trim()
                joinFadeSec = fadeSp.selectedItemPosition   // [VID-4b]
                joinDipMs = longArrayOf(0L, 500L, 1000L, 1500L).getOrElse(dipSp.selectedItemPosition) { 0L }   // [UNIR-7]
                go(if (typed.isEmpty()) null else typed + ext)
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        et.requestFocus()
    }

    private var joinFadeSec = 0   // [VID-4b] lo pone askJoinName y lo toma runJoin
    private var joinDipMs = 0L   // [UNIR-7] fundido a negro entre clips (ms); lo pone askJoinName y lo toma runJoin

    private fun runJoin(sel: List<MediaItem>, video: Boolean, typedName: String? = null, photoMs: Long = 0L) {
        val app = applicationContext
        val fade = joinFadeSec   // [VID-4b] 0 = sin fundido
        joinFadeSec = 0
        val dip = joinDipMs   // [UNIR-7]
        joinDipMs = 0L
        val uris = sel.map { uriOf(it) }
        val names = if (typedName.isNullOrBlank()) sel.map { it.name } else listOf(typedName) + sel.drop(1).map { it.name }   // [UNIR-NOMBRE-1]
        if ((fade > 0 || dip > 0L) && !video) {   // [VID-4b] [UNIR-7] audios con fundido: se recodifican directo
            actionMode?.finish()
            VideoJoinRe.start(this, uris, names, false, fadeSec = fade, dipMs = dip)
            return
        }
        if (photoMs > 0L || ((fade > 0 || dip > 0L) && video)) {   // [UNIR-6] fotos (o [VID-4b] fundido): siempre se recodifican; antes se elige el formato como en UNIR-5
            actionMode?.finish()
            AlertDialog.Builder(this)
                .setTitle("Formato del video: ¿cuál?")
                .setItems(arrayOf(if (sel[0].id < 0L) "Como la primera foto" else "Como el primer video", "Vertical", "Horizontal")) { _, which ->
                    VideoJoinRe.start(this, uris, names, true, which, photoMs, sel.map { it.id < 0L }, false, fade, dip)   // [UNIR-6b] [VID-4b] [UNIR-7]
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        val title = "🔗 Unir"
        batchCancel = false
        LinkJobNotifier.cancel = false
        actionMode?.finish()
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Preparando…")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                batchCancel = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            toast("En segundo plano: mira la notificación para ver el avance o cancelar")
        }
        val isCancelled = { batchCancel || LinkJobNotifier.cancel }
        thread {
            val r = try {
                VideoJoin.join(app, uris, names, video, { pct ->
                    val text = "Uniendo… $pct %"
                    if (dlg == null) LinkJobNotifier.progress(app, title, text, pct)
                    else runOnUiThread { if (!isFinishing && dlg.isShowing && !batchCancel) dlg.setMessage(text) }
                }, isCancelled)
            } catch (e: Throwable) {
                VideoJoin.Result(false, "Error: " + e.javaClass.simpleName)
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
                val front = !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                if (r.cancelled) {
                    if (dlg == null) LinkJobNotifier.clear(app)
                    Toast.makeText(app, "Unión cancelada", Toast.LENGTH_LONG).show()
                } else if (r.ok) {
                    if (dlg != null || front) {
                        if (dlg == null) LinkJobNotifier.clear(app)
                        SavedFile.offer(this, "🔗", r.savedAs, r.uri)
                    } else {
                        LinkJobNotifier.done(app, "🔗 Guardado en Descargas", r.savedAs, r.uri)
                    }
                } else if (r.needsRecode) {   // [UNIR-3] [UNIR-4] no cuadran: se unen recodificando
                    if (dlg == null) LinkJobNotifier.clear(app)
                    if (video) {   // [UNIR-5] elegir el formato de salida antes de recodificar
                        AlertDialog.Builder(this)
                            .setTitle("Los videos no son iguales: ¿qué formato?")
                            .setItems(arrayOf("Como el primero", "Vertical", "Horizontal")) { _, which ->
                                toast("Se recodifican para unirlos (tarda más)")
                                VideoJoinRe.start(this, uris, names, true, which)
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    } else {
                        toast("Los archivos no son iguales: se recodifican para unirlos (tarda más)")
                        VideoJoinRe.start(this, uris, names, video)
                    }
                } else {
                    if (dlg == null) LinkJobNotifier.done(app, "🔗 No se pudo unir", r.message, null)
                    Toast.makeText(app, "No se pudo unir: " + r.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun bulkFav() {
        val sel = selectedItems()
        if (sel.isEmpty()) return
        val remove = sel.all { Store.isFav(it) }   // todos ya son favoritos -> se quitan
        var n = 0
        for (m in sel) {
            if (Store.isFav(m) == remove) {
                Store.toggleFav(m)
                n++
            }
        }
        actionMode?.finish()
        updateNowFav()
        if (viewMode == ViewMode.FAVS) applyFilters() else adapter.notifyDataSetChanged()
        toast(if (remove) "☆ " + countText(n, "quitada", "quitadas") + " de favoritos"
              else "★ " + countText(n, "añadida", "añadidas") + " a favoritos")
    }

    /** [NOVISTOS-1] Tras cambiar una marca "visto": con el filtro activo hay que volver a filtrar la lista. */
    private fun refreshSeen() {
        if (onlyUnseen && !showingMusic) applyFilters() else adapter.notifyDataSetChanged()
    }

    /** [VISTO-1] Marca (o desmarca) como vistos los videos seleccionados. */
    private fun bulkSeen() {
        val vids = selectedItems().filter { !it.isMusic }
        if (vids.isEmpty()) { toast("Selecciona al menos un video"); return }
        val unmark = vids.all { Store.isSeen(it) }
        for (m in vids) Store.markSeen(m, !unmark)
        actionMode?.finish()
        refreshSeen()   // [NOVISTOS-1]
        toast("👁 " + (if (unmark) countText(vids.size, "marcado como no visto", "marcados como no vistos")
                       else countText(vids.size, "marcado como visto", "marcados como vistos")))
    }

    private fun bulkToList() {
        val sel = selectedItems()
        if (sel.isEmpty()) return
        fun addAllTo(listName: String) {
            var added = 0
            for (m in sel) if (Store.addToList(listName, m)) added++
            val skipped = sel.size - added
            actionMode?.finish()
            toast("➕ " + countText(added, "añadida", "añadidas") + " a «$listName»" +
                (if (skipped > 0) " · $skipped ya estaban" else ""))
        }
        val names = Store.listNames()
        val bldAl = AlertDialog.Builder(this)   // [ICONOS-10]
        val icAl = bldAl.context
        val labels = ArrayList<CharSequence>()
        labels.addAll(names)
        labels.add(CastvIcons.item(icAl, R.drawable.ic_vp_add, "Nueva lista…"))
        bldAl
            .setTitle("Añadir ${sel.size} a lista")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == names.size) promptNewList { n -> addAllTo(n) }
                else addAllTo(names[which])
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [SEL-2] Suena la primera ya; las demás van al principio de la cola (suenan en orden aunque la repetición esté apagada). */
    private fun bulkPlay() {
        val sel = selectedItems()
        if (sel.isEmpty()) return
        val first = sel[0]
        val rest = sel.drop(1)
        actionMode?.finish()
        queue.removeAll { q -> rest.any { it.id == q.id && it.isMusic == q.isMusic } }   // sin repetidos en la cola
        queue.addAll(0, rest)
        updateQueueBadge()
        playlist = ArrayList(currentList)
        playIndex = currentList.indexOfFirst { it.id == first.id }
        playingFromQueue = false
        if (outPhone) startPlayback(first) else TvElegir.antesDeEnviar(this) { startPlayback(first, 0, true) }
        toast("▶ " + countText(sel.size, "elemento", "elementos") + " en reproducción" +
            (if (rest.isNotEmpty()) " (el resto, en la cola)" else ""))
    }

    /** [SEL-2] Comparte los archivos seleccionados con otra app (WhatsApp, Drive…), por su enlace de MediaStore. */
    private fun bulkShare() {
        val sel = selectedItems()
        if (sel.isEmpty()) return
        if (sel.size > 50) {
            toast("Se pueden compartir hasta 50 a la vez")
            return
        }
        val uris = ArrayList<Uri>()
        for (m in sel) uris.add(uriOf(m))
        val type = if (sel.all { it.isMusic }) "audio/*" else if (sel.none { it.isMusic }) "video/*" else "*/*"
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(Intent.createChooser(i, "Compartir " + countText(sel.size, "archivo", "archivos")))
            actionMode?.finish()
        } catch (e: Exception) {
            toast("No se pudo compartir: ${e.message}")
        }
    }

    private fun uriOf(item: MediaItem): Uri {
        if (item.id < 0L) joinPhotos[item.id]?.let { return it }   // [UNIR-6] foto elegida con «＋ Fotos»
        val base = if (item.isMusic) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                   else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return ContentUris.withAppendedId(base, item.id)
    }

    /** Android 11+: se puede mandar a la papelera del sistema (se recupera en Galería / Mis archivos). */
    private fun useTrash(): Boolean =
        Build.VERSION.SDK_INT >= 30 &&
            getSharedPreferences("castv", MODE_PRIVATE).getBoolean("trash", true)

    private fun toggleTrash() {
        val now = !useTrash()
        getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("trash", now).apply()
        toast(if (now) "🗑 Lo eliminado irá a la papelera de Android"
              else "⚠️ Lo eliminado se perderá para siempre")   // [VOCAB-4] igual que en Ajustes
    }

    private fun confirmDelete(items: List<MediaItem>, pinOk: Boolean = false) {
        if (items.isEmpty()) return
        if (!pinOk && ParentalPin.guardsDelete(this)) {   // [PARENTAL-2]
            ParentalPin.ask(this, "PIN para borrar") { confirmDelete(items, pinOk = true) }
            return
        }
        val trash = useTrash()
        val what = if (items.size == 1) "«${prettyTitle(items[0])}»" else "${items.size} archivos"
        val msg = if (trash) "$what irá a la papelera de Android. Se puede recuperar desde Galería o Mis archivos durante unos 30 días."
                  else "$what se eliminará del teléfono. No se puede deshacer."
        AlertDialog.Builder(this)
            .setTitle(if (trash) "¿Mover a la papelera?" else "¿Eliminar?")
            .setMessage(msg)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton(if (trash) "A la papelera" else "Eliminar") { _, _ -> deleteItems(items) }
            .show()
    }

    private fun stopCurrentPlayback() {
        manualStop = true
        if (localActive) stopLocal() else thread { TvController.stop() }
        playingItem = null
        Zap.nowTitle = null; linkOnTv = false; linkDurSec = 0   // [PAUSA-1]
        resetProgress()
        lastNotifKey = ""
        postDefaultNotification()
    }

    private fun deleteItems(items: List<MediaItem>) {
        val list = ArrayList(items)
        actionMode?.finish()
        val now = playingItem
        if (now != null && list.any { it.id == now.id && it.isMusic == now.isMusic }) stopCurrentPlayback()
        deletedItems.clear()
        failedCount = 0
        lastWasTrash = false
        if (Build.VERSION.SDK_INT >= 30) {
            // Una sola confirmación del sistema para todo el grupo
            pendingDelete = list
            lastWasTrash = useTrash()
            try {
                val uris = list.map { uriOf(it) }
                val pi = if (lastWasTrash) MediaStore.createTrashRequest(contentResolver, uris, true)
                         else MediaStore.createDeleteRequest(contentResolver, uris)
                startIntentSenderForResult(pi.intentSender, reqDelete, null, 0, 0, 0)
            } catch (e: Exception) {
                toast("No se pudo pedir el permiso: ${e.message}")
            }
        } else {
            deleteQueue.clear()
            deleteQueue.addAll(list)
            deleteNext()
        }
    }

    /** Android 10 o anterior: borra uno por uno; si el sistema pide permiso, se continúa en onActivityResult. */
    private fun deleteNext() {
        while (deleteQueue.isNotEmpty()) {
            val item = deleteQueue[0]
            try {
                contentResolver.delete(uriOf(item), null, null)
                deleteQueue.removeAt(0)
                deletedItems.add(item)
            } catch (e: SecurityException) {
                if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) {
                    try {
                        startIntentSenderForResult(
                            e.userAction.actionIntent.intentSender, reqDeleteOne, null, 0, 0, 0)
                        return
                    } catch (x: Exception) { DebugLog.err("MAIN borrar-permiso", x) }
                }
                deleteQueue.removeAt(0)
                failedCount++
            } catch (e: Exception) {
                deleteQueue.removeAt(0)
                failedCount++
            }
        }
        finishDelete()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            reqVoice -> {   // [VOZ-BIBLIOTECA-1]
                val said = data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
                if (resultCode == RESULT_OK && !said.isNullOrEmpty()) {
                    etSearch.setText(said)
                    etSearch.setSelection(etSearch.text.length)
                }
            }
            reqImage -> {   // [IMG-1]
                val u = data?.data
                if (resultCode == RESULT_OK && u != null) ImageEdit.open(this, u)
            }
            reqMirror -> {   // [ESPEJO-1]
                if (resultCode == RESULT_OK && data != null) {
                    if (playingItem != null) stopCurrentPlayback()   // lo que suene se para: la TV pasa a mostrar la pantalla
                    stopLocal()
                    ScreenMirror.start(this, resultCode, data)
                    toast("📺 Duplicando la pantalla en la TV…")
                } else toast("Duplicación cancelada")
            }
            reqFotosTv -> {   // [FOTOS-TV-1a]
                if (resultCode != RESULT_OK) moreReturn = true   // [MAS-VOLVER-3] cancelar el selector vuelve a Más
                if (resultCode == RESULT_OK && data != null) {
                    val got = ArrayList<Uri>()
                    val clip = data.clipData
                    if (clip != null) { for (k in 0 until clip.itemCount) got.add(clip.getItemAt(k).uri) }
                    else data.data?.let { got.add(it) }
                    if (got.isNotEmpty()) {
                        stopCurrentPlayback()   // lo que suene se para (y no se avanza solo a la siguiente pista); la TV pasa a mostrar las fotos
                        FotosTv.start(this, got)
                    }
                }
            }
            reqFotosVer -> {   // [FOTOS-APP-1]
                if (resultCode != RESULT_OK) moreReturn = true   // [MAS-VOLVER-3] cancelar el selector vuelve a Más
                if (resultCode == RESULT_OK && data != null) {
                    val got = ArrayList<Uri>()
                    val clip = data.clipData
                    if (clip != null) { for (k in 0 until clip.itemCount) got.add(clip.getItemAt(k).uri) }
                    else data.data?.let { got.add(it) }
                    if (got.isNotEmpty()) PhotoViewer.show(this, got, { reopenMore() }) { list -> fotosVerToTv(list) }   // lo que suene sigue sonando
                }
            }
            reqId3 -> {   // [ETIQUETAS-2]
                val r0 = id3Pending
                id3Pending = null
                if (resultCode == RESULT_OK && r0 != null) writeId3(r0) else if (r0 != null) toast("No se dio permiso para modificar el archivo")
            }
            reqCover -> {   // [ETIQUETAS-1]
                val it0 = coverItem
                coverItem = null
                val u = data?.data
                if (resultCode == RESULT_OK && u != null && it0 != null) {
                    val app = applicationContext
                    Thread {
                        val ok = Thumbs.setCustom(app, it0, u)
                        runOnUiThread {
                            if (ok) {
                                retagLive()
                                playingItem?.let { p0 -> if (Store.key(p0) == Store.key(it0)) bindNowPlaying(p0) }
                                toast("Carátula guardada (solo se ve en CASTV)")
                            } else toast("No se pudo usar esa imagen")
                        }
                    }.start()
                }
            }
            reqLogo -> {   // [IMG-7]
                val sink = logoSink
                logoSink = null
                val u = data?.data
                if (resultCode == RESULT_OK && u != null && sink != null) sink(u)
            }
            reqImgTool -> {   // [IMG-4] [IMG-5] [IMG-6] [IMG-7]
                if (resultCode == RESULT_OK && data != null) {
                    val got = ImageTools.urisFrom(data)
                    if (got.isNotEmpty()) {
                        when (imgToolMode) {
                            5 -> ImageTools.toPdf(this, got)
                            6 -> ImageTools.collage(this, got)
                            7 -> ImageTools.watermark(this, got) { cb -> workLogoPick(cb) }
                            else -> ImageTools.reduce(this, got)
                        }
                    }
                }
            }
            reqPhotos -> {   // [UNIR-6] fotos para unir: una o varias
                val sink = photoSink
                photoSink = null
                if (resultCode == RESULT_OK && data != null && sink != null) {
                    val got = ArrayList<Uri>()
                    val clip = data.clipData
                    if (clip != null) { for (k in 0 until clip.itemCount) got.add(clip.getItemAt(k).uri) }
                    else data.data?.let { got.add(it) }
                    val items = got.map { u ->
                        var nm = "foto"
                        try {
                            contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                                if (c.moveToFirst()) nm = c.getString(0) ?: "foto"
                            }
                        } catch (e: Exception) { }
                        photoSeq += 1L
                        val id = -photoSeq
                        joinPhotos[id] = u
                        MediaItem(id = id, name = nm, uriString = u.toString(), isMusic = false)
                    }
                    if (items.isNotEmpty()) sink(items)
                }
            }
            reqDelete -> {
                if (resultCode == RESULT_OK) deletedItems.addAll(pendingDelete)
                pendingDelete = emptyList()
                finishDelete()
            }
            reqBackupOut -> {
                val u = data?.data
                if (resultCode == RESULT_OK && u != null) doExport(u)
            }
            reqBackupIn -> {
                val u = data?.data
                if (resultCode == RESULT_OK && u != null) confirmImport(u)
            }
            reqLrc -> {   // [LRC-1]
                val u = data?.data
                val item = lrcPending
                lrcPending = null
                if (resultCode == RESULT_OK && u != null && item != null) importLrc(u, item)
            }
            reqSettings -> {
                if (data?.getStringExtra("action") != null) moreReturn = false   // [MAS-VOLVER-1] Ajustes pidió otra cosa: no reabrir Más encima
                // [UI-1b] Ajustes pide abrir el respaldo o las redes
                when (data?.getStringExtra("action")) {
                    "backup" -> showBackupMenu()
                    "socials" -> showSocials()
                    "rescan" -> loadMedia(showingMusic)   // [BIBLIO-1]
                    "equalizer" -> showEqualizer()   // [AUDIO-1]
                    "tips" -> showGestureTips()   // [NOVEDADES-1]
                }
            }
            reqM3u -> {
                // [Etapa 13-B] canal elegido en Listas M3U: se reproduce con "Reproducir enlace"
                if (resultCode == RESULT_OK && data != null && data.hasExtra("m3uUrl")) {
                    playLink(
                        data.getStringExtra("m3uUrl") ?: "",
                        data.getBooleanExtra("m3uTo", false),
                        data.getStringExtra("m3uTitle"))
                }
            }
            reqVideo -> {
                // 📺 TV desde el reproductor del teléfono: se manda ese video al TV desde el mismo punto
                // [Etapa 13-A] 📺 desde un enlace: se manda la misma URL al TV
                if (resultCode == RESULT_OK && data != null && data.hasExtra("tvUrl")) {
                    val u = data.getStringExtra("tvUrl") ?: ""
                    TvElegir.antesDeEnviar(this) { playLink(u, true) }
                } else
                if (resultCode == RESULT_OK && data != null && data.hasExtra("tvId")) {
                    val id = data.getLongExtra("tvId", 0L)
                    val base = MediaItem(
                        id = id, name = data.getStringExtra("tvName") ?: "", uriString = "",
                        isMusic = false, durationSec = data.getIntExtra("tvDur", 0))
                    val item = playlist.firstOrNull { it.id == id && !it.isMusic }
                        ?: base.copy(uriString = uriOf(base).toString())
                    outPhone = false
                    getSharedPreferences("castv", MODE_PRIVATE).edit().putBoolean("outPhone", false).apply()
                    updateOutputButton()
                    playIndex = playlist.indexOfFirst { it.id == id && !it.isMusic }
                    val tvPos = data.getIntExtra("tvPos", 0)
                    TvElegir.antesDeEnviar(this) { startPlayback(item, tvPos, true) }
                }
            }
            reqDeleteOne -> {
                val item = deleteQueue.firstOrNull()
                if (item != null) {
                    if (resultCode == RESULT_OK) {
                        try {
                            contentResolver.delete(uriOf(item), null, null)
                            deletedItems.add(item)
                        } catch (e: Exception) { failedCount++ }
                    } else {
                        failedCount++
                    }
                    deleteQueue.removeAt(0)
                }
                deleteNext()
            }
        }
    }

    private fun finishDelete() {
        val gone = ArrayList(deletedItems)
        deletedItems.clear()
        val failed = failedCount
        failedCount = 0
        if (gone.isNotEmpty()) afterDeleted(gone)
        toast(
            if (gone.isEmpty()) (if (lastWasTrash) "No se movió nada" else "No se eliminó nada")
            else if (failed > 0) "🗑 Eliminados: ${gone.size} · sin permiso: $failed"
            else if (lastWasTrash) "🗑 En la papelera: ${gone.size}"
            else "🗑 Eliminados: ${gone.size}"
        )
    }

    /** Quita los archivos borrados de la lista, la cola, favoritos, listas, puntos guardados y estadísticas. */
    private fun afterDeleted(gone: List<MediaItem>) {
        val ids = HashSet<String>()
        for (g in gone) ids.add((if (g.isMusic) "a" else "v") + g.id)
        fun isGone(m: MediaItem) = ids.contains((if (m.isMusic) "a" else "v") + m.id)
        queue.removeAll { isGone(it) }
        updateQueueBadge()
        playlist = playlist.filter { !isGone(it) }
        val cur = playingItem
        playIndex = if (cur == null) -1 else playlist.indexOfFirst { it.id == cur.id && it.isMusic == cur.isMusic }
        allItems = allItems.filter { !isGone(it) }
        // [TALLER-LIMPIA-1] el Taller quita ya lo borrado y vuelve a buscar
        workProjects = workProjects.filter { p -> p.parts.none { isGone(it) } }
        workLastScan = 0L
        for (g in gone) {
            if (allItems.none { Store.key(it) == Store.key(g) }) Store.forget(g)
        }
        dupIds = computeDups(allItems)
        applyFilters()
    }

    /** Menú de una fila (botón ⋮). */
    private fun showItemMenu(item: MediaItem) {
        val bldIt = AlertDialog.Builder(this)   // [ICONOS-10]
        val icIt = bldIt.context
        val labels = ArrayList<CharSequence>()
        val actions = ArrayList<() -> Unit>()
        labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_queue_add, "Añadir a la cola"))
        actions.add {
            queue.add(item); updateQueueBadge(); toast("➕ En cola: ${prettyTitle(item)}")
        }
        labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_skip_next, "Reproducir a continuación"))
        actions.add {
            queue.add(0, item); updateQueueBadge(); toast("⏭ Sonará después de este")
        }
        labels.add(if (Store.isFav(item)) CastvIcons.item(icIt, R.drawable.ic_vp_star_border, "Quitar de favoritos") else CastvIcons.item(icIt, R.drawable.ic_vp_star, "Añadir a favoritos"))
        actions.add { toggleFav(item) }
        labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_queue_music, "Añadir a lista…"))
        actions.add { addToListDialog(item) }
        if (item.isMusic) {   // [EDITAR-TAG-1]
            labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_edit, "Editar título, artista y álbum…"))
            actions.add { editTagDialog(item) }
        }
        selectedPlaylist?.let { pl ->
            labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_remove, "Quitar de «$pl»"))
            actions.add { Store.removeFromList(pl, item); applyFilters() }
        }
        labels.add(CastvIcons.item(icIt, R.drawable.ic_vp_delete, "Eliminar del teléfono…"))
        actions.add { confirmDelete(listOf(item)) }
        if (Store.resumeAt(item) >= 10) {
            labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_replay, "Olvidar el punto guardado"))
            actions.add { Store.clearResume(item); applyFilters() }
        }
        if (!item.isMusic) {   // [VISTO-1]
            val seen = Store.isSeen(item)
            labels.add(CastvIcons.item(icIt, R.drawable.ic_mn_visibility, if (seen) "Marcar como no visto" else "Marcar como visto"))
            actions.add { Store.markSeen(item, !seen); refreshSeen() }   // [NOVISTOS-1]
            val later = Store.isWatchLater(item)   // [VER-DESPUES-1]
            labels.add(CastvIcons.item(icIt, R.drawable.ic_mas_timer, if (later) "Quitar de «Ver más tarde»" else "Ver más tarde"))
            actions.add {
                val now = Store.toggleWatchLater(item)
                toast(if (now) "🕓 Guardado en «Ver más tarde» (Listas)" else "Quitado de «Ver más tarde»")
                applyFilters()
            }
        }
        bldIt
            .setTitle(prettyTitle(item))
            .setItems(labels.toTypedArray()) { _, which -> actions[which]() }
            .show()
    }

    /** Cola de reproducción: tocar = reproducir ya, ▲▼ = reordenar, ✕ = quitar. */
    private fun showQueue() {
        if (queue.isEmpty()) {
            toast("La cola está vacía. Mantén pulsado un archivo para añadirlo.")
            return
        }
        val lv = ListView(this)
        val qAdapter = object : BaseAdapter() {
            override fun getCount() = queue.size
            override fun getItem(position: Int) = queue[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = convertView ?: LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_queue, parent, false)
                v.findViewById<TextView>(R.id.qTitle).text = "${position + 1}. ${prettyTitle(queue[position])}"
                val up = v.findViewById<TextView>(R.id.qUp)
                val down = v.findViewById<TextView>(R.id.qDown)
                val rm = v.findViewById<TextView>(R.id.qRemove)
                up.alpha = if (position == 0) 0.3f else 1f
                down.alpha = if (position == queue.size - 1) 0.3f else 1f
                up.setOnClickListener {
                    if (position > 0) {
                        val it2 = queue.removeAt(position); queue.add(position - 1, it2)
                        notifyDataSetChanged()
                    }
                }
                down.setOnClickListener {
                    if (position < queue.size - 1) {
                        val it2 = queue.removeAt(position); queue.add(position + 1, it2)
                        notifyDataSetChanged()
                    }
                }
                rm.setOnClickListener {
                    queue.removeAt(position)
                    updateQueueBadge()
                    notifyDataSetChanged()
                }
                return v
            }
        }
        lv.adapter = qAdapter
        val dialog = AlertDialog.Builder(this)
            .setTitle("Cola de reproducción")
            .setView(lv)
            .setPositiveButton("Cerrar", null)
            .setNeutralButton("Vaciar") { _, _ -> queue.clear(); updateQueueBadge() }
            .setNegativeButton("Guardar como lista") { _, _ -> saveQueueAsList() }   // [COLA-LISTA-1]
            .create()
        lv.setOnItemClickListener { _, _, position, _ ->
            if (position in queue.indices) {
                val chosen = queue[position]
                dialog.dismiss()
                val go = {
                    queue.remove(chosen)
                    updateQueueBadge()
                    playingFromQueue = true
                    startPlayback(chosen, 0, !outPhone)
                }
                if (outPhone) go() else TvElegir.antesDeEnviar(this) { go() }
            }
        }
        dialog.setOnDismissListener { updateQueueBadge() }
        dialog.show()
    }

    /** [COLA-LISTA-1] Guarda lo que hay en la cola en una lista (nueva o existente). La cola no se vacía. */
    private fun saveQueueAsList() {
        if (queue.isEmpty()) { toast("La cola está vacía"); return }
        val snap = ArrayList(queue)
        fun addAllTo(listName: String) {
            var added = 0
            for (m in snap) if (Store.addToList(listName, m)) added++
            val skipped = snap.size - added
            toast("➕ " + countText(added, "añadida", "añadidas") + " a «$listName»" +
                (if (skipped > 0) " · $skipped ya estaban" else ""))
        }
        val names = Store.listNames()
        val labels = ArrayList<CharSequence>()
        labels.addAll(names)
        labels.add("＋ Nueva lista…")
        AlertDialog.Builder(this)
            .setTitle("Guardar ${snap.size} de la cola en una lista")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == names.size) promptNewList { n -> addAllTo(n) }
                else addAllTo(names[which])
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------- Temporizador de apagado

    private fun pauseAll() {
        if (localActive) {
            withLocal { it.pause() }
            saveProgress()
            updateQuickIcon(false)
        } else {
            thread { TvController.pause() }
        }
        lastNotifKey = ""
    }

    private fun checkSleep() {
        val t = sleepAtMs
        if (t > 0 && SystemClock.elapsedRealtime() >= t) {
            sleepAtMs = 0L
            runOnUiThread { sleepFadeAndPause() }   // [FUNDIDO-1]
        }
    }

    // ------------------------------------------- [FUNDIDO-1] El temporizador baja el volumen poco a poco antes de pausar

    private val fadeSecs = 10
    @Volatile private var fadeGen = 0          // cambia al cancelar: el hilo del fundido se detiene
    @Volatile private var fadeActive = false
    private var fadeTvVol = -1                 // volumen del TV al empezar el fundido (para devolverlo)

    /** Se cumplió el temporizador: ~10 s bajando el volumen (teléfono o TV) y luego pausa; después el volumen vuelve a como estaba. */
    private fun sleepFadeAndPause() {
        val phone = localActive
        val tvVol = volSeek.progress
        val canFade = if (phone) localIsPlaying() else (tvPlaying && tvVol > 0)
        if (!canFade) {   // sin nada sonando o volumen del TV desconocido: pausa directa, como siempre
            pauseAll()
            toast("😴 Temporizador: reproducción en pausa")
            return
        }
        val gen = ++fadeGen
        fadeActive = true
        fadeTvVol = if (phone) -1 else tvVol
        toast("😴 Temporizador: bajando el volumen…")
        thread {
            for (i in 1..fadeSecs) {
                try { Thread.sleep(1000) } catch (e: InterruptedException) { return@thread }
                if (gen != fadeGen) return@thread
                val f = 1f - i / fadeSecs.toFloat()
                if (phone) runOnUiThread { if (gen == fadeGen) try { localPlayer?.setVolume(f * parejoVol, f * parejoVol) } catch (e: Exception) { } }   // [VOLUMEN-2]
                else TvController.setVolume((tvVol * f).toInt())
            }
            if (gen != fadeGen) return@thread
            runOnUiThread {
                if (gen == fadeGen) {
                    pauseAll()
                    if (phone) applyLocalVolume()
                    toast("😴 Temporizador: reproducción en pausa")
                }
            }
            if (!phone) {   // el TV ya recibió la pausa: se devuelve el volumen para la próxima vez
                try { Thread.sleep(1500) } catch (e: InterruptedException) { }
                if (gen == fadeGen) TvController.setVolume(tvVol)
            }
            if (gen == fadeGen) fadeActive = false
        }
    }

    /** Si hay un fundido en marcha lo cancela y devuelve el volumen (pausar/reanudar a mano, nuevo temporizador, cerrar la pantalla). */
    private fun cancelSleepFade() {
        if (!fadeActive) return
        fadeGen++
        fadeActive = false
        if (localActive) applyLocalVolume()
        else { val v = fadeTvVol; if (v > 0) thread { TvController.setVolume(v) } }
    }

    /** true si había que parar al terminar la pista (y ya no se sigue con la siguiente). */
    private fun consumeSleepAfterTrack(): Boolean {
        if (!sleepAfterTrack) return false
        sleepAfterTrack = false
        runOnUiThread { toast("😴 Temporizador: terminó la pista") }
        return true
    }

    private fun sleepLabel(): String {
        if (sleepAfterTrack) return "Temporizador: al terminar la pista"
        val t = sleepAtMs
        if (t > 0) {
            val min = ((t - SystemClock.elapsedRealtime()) / 60000L).toInt() + 1
            return "Temporizador: $min min"
        }
        return "Temporizador de apagado"
    }

    private fun pickSleepTimer() {
        cancelSleepFade()   // [FUNDIDO-1]
        val labels = arrayListOf("15 minutos", "30 minutos", "45 minutos", "1 hora", "1 hora 30 min", "Al terminar la pista")
        val mins = intArrayOf(15, 30, 45, 60, 90)
        if (sleepAtMs > 0 || sleepAfterTrack) labels.add("✕ Cancelar temporizador")
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, "😴 Temporizador de apagado"))
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < mins.size -> {
                        sleepAfterTrack = false
                        sleepAtMs = SystemClock.elapsedRealtime() + mins[which] * 60000L
                        toast("😴 Se pausará en " + labels[which])
                    }
                    which == mins.size -> {
                        sleepAtMs = 0L
                        sleepAfterTrack = true
                        toast("😴 Se pausará al terminar esta pista")
                    }
                    else -> {
                        sleepAtMs = 0L
                        sleepAfterTrack = false
                        toast("Temporizador cancelado")
                    }
                }
            }
            .show()
    }

    // ------------------------------------------- Velocidad y ecualizador (teléfono)

    private fun speedShort(): String {
        val i = speedValues.indexOfFirst { it == speed }
        return if (i >= 0) speedLabels[i].substringBefore(' ') else "${speed}x"
    }

    /** Solo se toca el reproductor cuando ya está sonando (en pausa algunos teléfonos lo arrancan solo). */
    // [AUDIOLIBRO-1] Un audio largo (20 min o más) recuerda su velocidad; al cambiar de pista se pone la suya, o 1x si la anterior venía de la memoria
    private var speedMemoKey: String? = null
    private var speedFromMemo = false

    private fun memoSpeed() {
        val item = playingItem ?: return
        if (!item.isMusic) return
        val k = Store.key(item)
        if (k == speedMemoKey) return
        speedMemoKey = k
        val sv = Store.speedOf(item)
        if (sv > 0f) { speed = sv; speedTouched = true; speedFromMemo = true }
        else if (speedFromMemo) { speed = 1f; speedTouched = true; speedFromMemo = false }
    }

    private fun applySpeed() {
        memoSpeed()   // [AUDIOLIBRO-1]
        if (!speedTouched) return
        withLocal { mp ->
            if (mp.isPlaying) mp.playbackParams = PlaybackParams().setSpeed(speed)
        }
    }

    private fun pickSpeed() {
        if (!outPhone && !localActive) {
            toast("La velocidad solo funciona con la música en el teléfono")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Velocidad de reproducción")
            .setSingleChoiceItems(speedLabels, speedValues.indexOfFirst { it == speed }) { d, which ->
                speed = speedValues[which]
                speedTouched = true
                val it0 = playingItem   // [AUDIOLIBRO-1]
                if (it0 != null && it0.isMusic && lastDur >= 1200) {
                    speedMemoKey = Store.key(it0)
                    Store.saveSpeed(it0, speed)
                    speedFromMemo = speed != 1f
                    if (!Store.incognito) toast("Velocidad guardada para este audio")
                }
                applySpeed()
                d.dismiss()
            }
            .show()
    }

    // [VOLUMEN-1] Volumen extra de la música del teléfono: 0 / +3 / +6 / +9 dB (LoudnessEnhancer). Sube TODAS las pistas por igual.
    // [VOLUMEN-2] Quinto nivel «Parejo» (-1): cada pista se mide una vez (LoudMeter) y se deja al mismo nivel: las fuertes se bajan
    // (setVolume) y las flojas se suben hasta +6 dB (LoudnessEnhancer). Un toque pasa al siguiente nivel; vive en las preferencias `castv`.
    private val GAIN_PAREJO = -1
    private val gainSteps = intArrayOf(0, 300, 600, 900, GAIN_PAREJO)
    private fun musicGain(): Int = getSharedPreferences("castv", MODE_PRIVATE).getInt("music_gain", 0)
    private fun gainLabel(): String = when {
        musicGain() == GAIN_PAREJO -> "Parejo (cada pista)"
        musicGain() <= 0 -> "Apagado"
        else -> "+${musicGain() / 100} dB"
    }

    private var parejoVol = 1f        // [VOLUMEN-2] volumen (0–1) de la pista que suena en el teléfono
    private var parejoBoost = 0       // [VOLUMEN-2] refuerzo (milibelios) de la pista que suena
    private var parejoUri: String? = null

    private fun parejoOn(): Boolean = musicGain() == GAIN_PAREJO

    /** [VOLUMEN-2] Deja listo el volumen de [item] según su nivel medido. Sin medir aún: suena normal y se mide en segundo plano (~1 s). */
    private fun parejoApply(item: MediaItem) {
        parejoUri = item.uriString
        parejoVol = 1f
        parejoBoost = 0
        if (!parejoOn() || !item.isMusic) return
        val db = Store.loudDb(item)
        if (db != null) {
            val c = LoudMeter.compensation(db)
            parejoVol = c.vol
            parejoBoost = c.boostMb
            return
        }
        val uri = item.uriString
        val app = applicationContext
        thread {
            val m = LoudMeter.measureDb(app, uri)
            if (m != null) {
                Store.setLoudDb(item, m)
                runOnUiThread {
                    if (!isFinishing && parejoOn() && parejoUri == uri) {
                        parejoApply(item)
                        if (localActive && localPrepared) {
                            applyLocalVolume()
                            localPlayer?.let { attachEffects(it) }
                        }
                    }
                }
            }
        }
    }

    private fun cycleGain() {
        val i = gainSteps.indexOf(musicGain()).let { if (it < 0) 0 else it }
        val next = gainSteps[(i + 1) % gainSteps.size]
        getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("music_gain", next).apply()
        val cur = playingItem
        if (cur != null) parejoApply(cur) else { parejoVol = 1f; parejoBoost = 0 }   // [VOLUMEN-2]
        if (localActive && localPrepared) { applyLocalVolume(); localPlayer?.let { attachEffects(it) } }
        toast(when {
            next == GAIN_PAREJO -> "🔊 Volumen parejo: cada pista se mide una vez y se iguala (música del teléfono)"
            next == 0 -> "🔊 Volumen extra apagado"
            else -> "🔊 Volumen extra: +${next / 100} dB (música del teléfono). Si se oye distorsionado, baja un nivel"
        })
    }

    private fun releaseEffects() {
        try { equalizer?.release() } catch (e: Exception) { }
        try { bassBoost?.release() } catch (e: Exception) { }
        try { loudness?.release() } catch (e: Exception) { }   // [VOLUMEN-1]
        equalizer = null
        bassBoost = null
        loudness = null
    }

    private fun attachEffects(mp: MediaPlayer) {
        releaseEffects()
        try {
            val eq = Equalizer(0, mp.audioSessionId)
            val n = eq.numberOfPresets.toInt()
            eqNames = (0 until n).map { i -> eq.getPresetName(i.toShort()) }
            val up = activeUserPreset()   // [EQ-PRE-1] preset propio activo
            if (up != null) {
                eq.setEnabled(true)
                val lo = eq.bandLevelRange[0].toInt()
                val hi = eq.bandLevelRange[1].toInt()
                for (b in 0 until eq.numberOfBands.toInt()) {
                    if (b < up.second.size) eq.setBandLevel(b.toShort(), up.second[b].coerceIn(lo, hi).toShort())
                }
            } else if (eqPreset in 0 until n) {
                eq.usePreset(eqPreset.toShort())
                eq.setEnabled(true)
            } else {
                eq.setEnabled(false)
            }
            equalizer = eq
        } catch (e: Exception) {
            equalizer = null
        }
        try {
            val bb = BassBoost(0, mp.audioSessionId)
            if (bassOn && bb.strengthSupported) {
                bb.setStrength(800.toShort())
                bb.setEnabled(true)
            } else {
                bb.setEnabled(false)
            }
            bassBoost = bb
        } catch (e: Exception) {
            bassBoost = null
        }
        try {   // [VOLUMEN-1]
            val g = if (parejoOn()) parejoBoost else musicGain()   // [VOLUMEN-2]
            if (g > 0) {
                val le = LoudnessEnhancer(mp.audioSessionId)
                le.setTargetGain(g)
                le.setEnabled(true)
                loudness = le
            }
        } catch (e: Exception) {
            loudness = null
        }
    }

    private fun showEqualizer() {
        if (eqNames.isEmpty()) {
            toast("Pon una pista en el teléfono y vuelve a abrir el ecualizador")
            return
        }
        val labels = ArrayList<String>()
        labels.add("Sin ecualizador")
        labels.addAll(eqNames)
        val upName = activeUserPreset()?.first   // [EQ-PRE-1]
        labels.add("🎛 Mis presets" + (if (upName != null) ": $upName" else "") + "…")
        labels.add(if (bassOn) "🔊 Graves reforzados: SÍ (toca para quitar)" else "🔊 Reforzar graves")
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, "🎚 Ecualizador"))
            .setSingleChoiceItems(CastvIcons.emojis(this@MainActivity, labels), if (upName != null) eqNames.size + 1 else eqPreset + 1) { d, which ->
                if (which == labels.size - 1) {
                    bassOn = !bassOn
                } else if (which == labels.size - 2) {   // [EQ-PRE-1]
                    d.dismiss()
                    showUserPresets()
                    return@setSingleChoiceItems
                } else {
                    eqPreset = which - 1
                    getSharedPreferences("castv", MODE_PRIVATE).edit().putString("eq_user_on", "").apply()   // [EQ-PRE-1] uno del sistema apaga el propio
                }
                getSharedPreferences("castv", MODE_PRIVATE).edit()
                    .putInt("eqPreset", eqPreset).putBoolean("bassOn", bassOn).apply()
                if (localActive && localPrepared) localPlayer?.let { attachEffects(it) }
                d.dismiss()
            }
            .show()
    }

    // ------------------------------------------- [EQ-PRE-1] Presets propios del ecualizador

    private fun eqPrefs() = getSharedPreferences("castv", MODE_PRIVATE)

    /** Lee los presets propios: nombre y nivel (en milibelios) de cada banda. */
    private fun readUserPresets(): MutableList<Pair<String, IntArray>> {
        val out = ArrayList<Pair<String, IntArray>>()
        try {
            val arr = org.json.JSONArray(eqPrefs().getString("eq_user", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val l = o.getJSONArray("l")
                out.add(o.getString("n") to IntArray(l.length()) { j -> l.getInt(j) })
            }
        } catch (e: Exception) { DebugLog.err("MAIN leer-eq", e) }
        return out
    }

    private fun writeUserPresets(list: List<Pair<String, IntArray>>) {
        val arr = org.json.JSONArray()
        for (p in list) {
            val o = org.json.JSONObject()
            o.put("n", p.first)
            val la = org.json.JSONArray()
            for (v in p.second) la.put(v)
            o.put("l", la)
            arr.put(o)
        }
        eqPrefs().edit().putString("eq_user", arr.toString()).apply()
    }

    private fun activeUserPreset(): Pair<String, IntArray>? {
        val name = eqPrefs().getString("eq_user_on", "") ?: ""
        if (name.isEmpty()) return null
        return readUserPresets().firstOrNull { it.first == name }
    }

    private fun setActiveUserPreset(name: String) {
        eqPrefs().edit().putString("eq_user_on", name).apply()
        if (localActive && localPrepared) localPlayer?.let { attachEffects(it) }
    }

    private fun showUserPresets() {
        val list = readUserPresets()
        val on = activeUserPreset()?.first
        val bldPs = AlertDialog.Builder(this)   // [ICONOS-10]
        val icPs = bldPs.context
        val labels = ArrayList<CharSequence>()
        for (p in list) labels.add((if (p.first == on) "✓ " else "") + p.first)
        labels.add(CastvIcons.item(icPs, R.drawable.ic_vp_add, "Nuevo preset…"))
        if (on != null) labels.add(CastvIcons.item(icPs, R.drawable.ic_mn_stop, "Dejar de usar mi preset"))
        bldPs
            .setTitle(CastvIcons.emoji(this@MainActivity, "🎛 Mis presets"))
            .setItems(labels.toTypedArray()) { _, which ->
                when {
                    which < list.size -> userPresetMenu(list[which].first)
                    which == list.size -> editUserPreset(null)
                    else -> { setActiveUserPreset(""); toast("Mi preset desactivado") }
                }
            }
            .show()
    }

    private fun userPresetMenu(name: String) {
        val bldUp = AlertDialog.Builder(this)   // [ICONOS-9]
        val icUp = bldUp.context
        bldUp
            .setTitle(name)
            .setItems(arrayOf<CharSequence>(
                CastvIcons.item(icUp, R.drawable.ic_mn_check, "Usar"),
                CastvIcons.item(icUp, R.drawable.ic_mn_edit, "Editar"),
                CastvIcons.item(icUp, R.drawable.ic_vp_delete, "Eliminar"))) { _, which ->
                when (which) {
                    0 -> { setActiveUserPreset(name); toast("🎛 Usando «$name»") }
                    1 -> editUserPreset(name)
                    else -> {
                        writeUserPresets(readUserPresets().filter { it.first != name })
                        if (eqPrefs().getString("eq_user_on", "") == name) setActiveUserPreset("")
                        toast("Preset eliminado")
                    }
                }
            }
            .show()
    }

    /** Crea (name == null) o edita un preset propio con un deslizador por banda; se oye mientras lo mueves. */
    private fun editUserPreset(name: String?) {
        val eq = equalizer
        if (eq == null) {
            toast("Pon una pista en el teléfono y vuelve a abrir el ecualizador")
            return
        }
        val bands = eq.numberOfBands.toInt()
        val lo = eq.bandLevelRange[0].toInt()
        val hi = eq.bandLevelRange[1].toInt()
        val old = if (name != null) readUserPresets().firstOrNull { it.first == name }?.second else null
        val levels = IntArray(bands) { b ->
            old?.getOrNull(b) ?: try { eq.getBandLevel(b.toShort()).toInt() } catch (e: Exception) { 0 }
        }
        fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val nameEt = EditText(this)
        nameEt.hint = "Nombre del preset"
        nameEt.setSingleLine(true)
        nameEt.setText(name ?: "")
        box.addView(nameEt)
        for (b in 0 until bands) {
            val hz = try { eq.getCenterFreq(b.toShort()) / 1000 } catch (e: Exception) { 0 }
            val tv = TextView(this)
            tv.setPadding(0, dp(12), 0, 0)
            val upd = {
                val f = if (hz >= 1000) java.util.Locale.US.let { String.format(it, "%.1f kHz", hz / 1000.0) } else "$hz Hz"
                tv.text = f + "  ·  " + String.format(java.util.Locale.US, "%+.1f dB", levels[b] / 100.0)
            }
            val sb = SeekBar(this)
            sb.max = hi - lo
            sb.progress = (levels[b] - lo).coerceIn(0, hi - lo)
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    levels[b] = lo + p
                    upd()
                    if (fromUser) {
                        try { eq.setEnabled(true); eq.setBandLevel(b.toShort(), levels[b].toShort()) } catch (e: Exception) { }
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            upd()
            box.addView(tv)
            box.addView(sb)
        }
        val scroll = android.widget.ScrollView(this)
        scroll.addView(box)
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, if (name == null) "🎛 Nuevo preset" else "🎛 Editar preset"))
            .setView(scroll)
            .setPositiveButton("Guardar") { _, _ ->
                val n = nameEt.text.toString().trim()
                if (n.isEmpty()) {
                    toast("Escribe un nombre para guardarlo")
                } else {
                    val all = readUserPresets().filter { it.first != name && it.first != n }.toMutableList()
                    all.add(n to levels.copyOf())
                    writeUserPresets(all)
                    setActiveUserPreset(n)
                    toast("🎛 Preset «$n» guardado y activado")
                }
            }
            .setNegativeButton("Cancelar", null)
            .setOnDismissListener {
                // vuelve al sonido guardado (si se canceló, deshace lo que se oyó mientras se movían los deslizadores)
                if (localActive && localPrepared) localPlayer?.let { attachEffects(it) }
            }
            .show()
    }

    // ------------------------------------------- Listas de reproducción

    /** [EDITAR-TAG-1] Título, artista y álbum propios de una pista. Solo valen dentro de CASTV: el archivo no se toca. */
    private fun editTagDialog(item: MediaItem) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        fun field(hint: String, value: String): EditText {
            val et = EditText(this)
            et.hint = hint
            et.setSingleLine(true)
            et.setText(value)
            box.addView(et)
            return et
        }
        val had = Store.tagOf(item)
        val fileTitle = prettyTitle(item.name)
        val etT = field("Título (vacío = nombre del archivo)", prettyTitle(item))
        val etA = field("Artista (vacío = el del archivo)", item.artist)
        val etB = field("Álbum (vacío = el del archivo)", item.album)
        val hasCover = Thumbs.hasCustom(this, item)   // [ETIQUETAS-1]
        val btnCover = android.widget.Button(this)
        btnCover.text = if (hasCover) "Cambiar carátula…" else "Elegir carátula…"
        btnCover.setOnClickListener {
            coverItem = item
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), reqCover)
            } catch (e: Exception) { toast("No se pudo abrir el selector de imágenes") }
        }
        box.addView(btnCover)
        if (item.name.endsWith(".mp3", ignoreCase = true)) {   // [ETIQUETAS-2]
            val btnFile = android.widget.Button(this)
            btnFile.text = "Escribir en el archivo MP3…"
            btnFile.setOnClickListener {
                val t = etT.text.toString().trim()
                val req = Id3Writer.Req(item, t, etA.text.toString(), etB.text.toString(), Thumbs.customFile(this, item))
                AlertDialog.Builder(this)
                    .setTitle("Escribir en el archivo")
                    .setMessage("Se guardarán el título, el artista, el álbum y la carátula propia dentro del MP3 (el audio no cambia). Los demás datos de su etiqueta se conservan. Si algo falla, se restaura el original.")
                    .setPositiveButton("Escribir") { _, _ -> writeId3(req) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            box.addView(btnFile)
        }
        if (hasCover) {
            val btnNoCover = android.widget.Button(this)
            btnNoCover.text = "Quitar carátula"
            btnNoCover.setOnClickListener {
                Thumbs.removeCustom(this, item)
                retagLive()
                playingItem?.let { p0 -> if (Store.key(p0) == Store.key(item)) bindNowPlaying(p0) }
                btnNoCover.visibility = View.GONE
                btnCover.text = "Elegir carátula…"
                toast("↩ Carátula del archivo")
            }
            box.addView(btnNoCover)
        }
        val bld = AlertDialog.Builder(this)
            .setTitle("Editar pista")
            .setView(box)
            .setPositiveButton("Guardar") { _, _ ->
                val t = etT.text.toString().trim()
                Store.setTag(item, if (t == fileTitle) "" else t, etA.text.toString(), etB.text.toString())
                retagLive()
                toast("✏️ Guardado (solo se ve en CASTV)")
            }
            .setNegativeButton("Cancelar", null)
        if (had != null || hasCover) {
            bld.setNeutralButton("Restaurar original") { _, _ ->
                Store.clearTag(item)
                Thumbs.removeCustom(this, item)   // [ETIQUETAS-1]
                loadMedia(showingMusic, true)   // vuelve a leer los datos del archivo
                toast("↩ Datos originales")
            }
        }
        bld.show()
    }

    /** [ETIQUETAS-2] Escribe la etiqueta dentro del MP3 (hilo aparte). Si Android pide permiso, lo muestra y reintenta al volver. */
    private fun writeId3(req: Id3Writer.Req) {
        toast("Escribiendo en el archivo…")
        val app = applicationContext
        Thread {
            val r = Id3Writer.write(app, req)
            runOnUiThread {
                when (r) {
                    is Id3Writer.Result.Ok -> {
                        Thumbs.forget(req.item)
                        loadMedia(showingMusic, true)
                        toast("✅ Guardado dentro del archivo")
                    }
                    is Id3Writer.Result.NeedGrant -> {
                        id3Pending = req
                        try { startIntentSenderForResult(r.sender, reqId3, null, 0, 0, 0) }
                        catch (e: Exception) { id3Pending = null; toast("No se pudo pedir el permiso") }
                    }
                    is Id3Writer.Result.Fail -> toast("⚠️ " + r.msg)
                }
            }
        }.start()
    }

    /** [EDITAR-TAG-1] Pasa lo recién editado a la lista, la cola y la pista que suena. */
    private fun retagLive() {
        allItems = allItems.map { Store.applyTag(it) }
        playlist = playlist.map { Store.applyTag(it) }
        for (i in queue.indices) queue[i] = Store.applyTag(queue[i])
        playingItem = playingItem?.let { Store.applyTag(it) }
        applyFilters()
        updateQueueBadge()
    }

    private fun promptNewList(onBack: (() -> Unit)? = null, onCreated: (String) -> Unit) {
        val hoja = Hojas.input(this, "Nueva lista", "Nombre de la lista", "Crear") { txt ->   // [INTERFAZ-e2]
            val n = txt.trim()
            if (n.isEmpty()) {
                toast("Escribe un nombre")
            } else if (!Store.createList(n)) {
                toast("Ya existe una lista con ese nombre")
            } else {
                onCreated(n)
            }
        }
        if (onBack != null) hoja.setOnCancelListener { onBack() }   // [MAS-VOLVER-4]
    }

    private fun showPlaylists(back: (() -> Unit)? = moreBack()) {   // [MAS-VOLVER-2]
        val names = Store.listNames()
        val bldPl2 = AlertDialog.Builder(this)   // [ICONOS-10]
        val icPl2 = bldPl2.context
        val labels = ArrayList<CharSequence>()
        for (n in names) labels.add(CastvIcons.item(icPl2, R.drawable.ic_mn_queue_music, "$n (${Store.listSize(n)})"))
        labels.add(CastvIcons.item(icPl2, R.drawable.ic_vp_add, "Nueva lista…"))
        bldPl2
            .setTitle("Mis listas de reproducción")   // [LISTA-NOMBRE-1]
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == names.size) {
                    promptNewList(back?.let { b -> { showPlaylists(b) } }) { n -> toast("Lista «$n» creada. Añade pistas con ⋮ › Añadir a lista") }
                } else {
                    openPlaylistMenu(names[which], back?.let { b -> { showPlaylists(b) } })   // [MAS-VOLVER-3]
                }
            }
            .setOnCancelListener { back?.invoke() }   // [MAS-VOLVER-2]
            .show()
    }

    private fun openPlaylistMenu(name: String, onBack: (() -> Unit)? = null) {
        val bldPl = AlertDialog.Builder(this)   // [ICONOS-9]
        val icPl = bldPl.context
        bldPl
            .setTitle(name + " (" + Store.listSize(name) + ")")   // [LISTAS-1]
            .setItems(arrayOf<CharSequence>(
                CastvIcons.item(icPl, R.drawable.ic_mn_folder_open, "Abrir"),
                CastvIcons.item(icPl, R.drawable.ic_vp_play, "Reproducir"),
                CastvIcons.item(icPl, R.drawable.ic_shuffle, "Mezclar"),
                CastvIcons.item(icPl, R.drawable.ic_mn_queue_add, "Añadir a la cola"),
                CastvIcons.item(icPl, R.drawable.ic_mn_edit, "Renombrar…"),
                CastvIcons.item(icPl, R.drawable.ic_vp_delete, "Quitar lista"))) { _, which ->
                when (which) {
                    0 -> {
                        selectedPlaylist = name
                        groupReturn = if (inGroups()) viewMode else null   // [TABS-1]
                        viewMode = ViewMode.ALL
                        applyFilters()
                    }
                    1 -> playPlaylist(name, false)
                    2 -> playPlaylist(name, true)
                    3 -> queuePlaylist(name)
                    4 -> renamePlaylist(name)
                    else -> confirmRemovePlaylist(name)
                }
            }
            .setOnCancelListener { onBack?.invoke() }   // [MAS-VOLVER-3]
            .show()
    }

    /** [LISTAS-1] Abre la lista y la reproduce en orden (o mezclada). El orden es el de Ordenar. */
    private fun playPlaylist(name: String, shuffle: Boolean) {
        if (allItems.none { Store.inList(name, it) }) {
            toast("Esta lista no tiene " + (if (showingMusic) "audios" else "videos"))
            return
        }
        val back = if (inGroups()) viewMode else null   // [TABS-1]
        resetFilters()
        selectedPlaylist = name
        groupReturn = back
        viewMode = ViewMode.ALL
        applyFilters()
        if (currentList.isEmpty()) return
        if (shuffle) shuffleAndPlay() else playFromList(0)
    }

    /** [LISTAS-1] Pone todas las pistas de la lista en la cola (suenan después de la actual). */
    private fun queuePlaylist(name: String) {
        val items = allItems.filter { Store.inList(name, it) }
        if (items.isEmpty()) {
            toast("Esta lista no tiene " + (if (showingMusic) "audios" else "videos"))
            return
        }
        queue.addAll(items)
        updateQueueBadge()
        toast("➕ " + countText(items.size, "añadida", "añadidas") + " a la cola")
    }

    /** [LISTAS-1] Cambiar el nombre de una lista. */
    private fun renamePlaylist(old: String) {
        val et = EditText(this)
        et.setText(old)
        et.setSelection(old.length)
        et.setSingleLine(true)
        AlertDialog.Builder(this)
            .setTitle("Renombrar lista")
            .setView(et)
            .setPositiveButton("Guardar") { _, _ ->
                val n = et.text.toString().trim()
                if (n.isEmpty()) {
                    toast("Escribe un nombre")
                } else if (n != old) {
                    if (!Store.renameList(old, n)) {
                        toast("Ya existe una lista con ese nombre")
                    } else {
                        if (selectedPlaylist == old) selectedPlaylist = n
                        applyFilters()
                        toast("Lista renombrada a «$n»")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** [LISTAS-1] Antes se quitaba al instante; ahora se confirma (las pistas no se borran del teléfono). */
    private fun confirmRemovePlaylist(name: String) {
        AlertDialog.Builder(this)
            .setTitle("¿Quitar la lista «$name»?")
            .setMessage("Tiene " + Store.listSize(name) + " elementos. Los archivos no se borran del teléfono.")
            .setPositiveButton("Quitar") { _, _ ->
                Store.deleteList(name)
                if (selectedPlaylist == name) {
                    selectedPlaylist = null
                    applyFilters()
                } else if (groupsShown) {
                    applyFilters()   // [TABS-1] repinta la pestaña Listas
                }
                toast("Lista quitada")
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun addToListDialog(item: MediaItem) {
        val names = Store.listNames()
        val bldAd = AlertDialog.Builder(this)   // [ICONOS-10]
        val icAd = bldAd.context
        val labels = ArrayList<CharSequence>()
        for (n in names) labels.add((if (Store.inList(n, item)) "✓ " else "") + n)
        labels.add(CastvIcons.item(icAd, R.drawable.ic_vp_add, "Nueva lista…"))
        bldAd
            .setTitle("Añadir a lista")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == names.size) {
                    promptNewList { n ->
                        Store.addToList(n, item)
                        toast("➕ Añadida a «$n»")
                    }
                } else {
                    val n = names[which]
                    if (Store.addToList(n, item)) toast("➕ Añadida a «$n»") else toast("Ya estaba en «$n»")
                }
            }
            .show()
    }

    // ------------------------------------------- Panel «TV» [INTERFAZ-c]

    /** [INTERFAZ-c] Aviso corto (solo las 3 primeras veces que se cambia la salida) de que mantener pulsado el chip abre el panel «TV». */
    private fun tvPanelHint(): String {
        val sp = getSharedPreferences("castv_more", MODE_PRIVATE)
        val n = sp.getInt("tvpanel_hint", 0)
        if (n >= 3) return ""
        sp.edit().putInt("tvpanel_hint", n + 1).apply()
        return "\nMantén pulsado este botón para ver las opciones de TV"
    }

    /** [INTERFAZ-c] Hoja con todo lo de la TV junto: salida, elegir TV, duplicar pantalla (y su calidad), fotos y reproducir un enlace.
     *  Cada fila llama a la MISMA acción de «Más» (`runMenuAction` con el mismo id); aquí no hay lógica nueva de envío (R15). */
    private fun showTvPanel() {
        fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val r = dp(20).toFloat()
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(20))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Themes.color(this@MainActivity, R.attr.castvSheetBg))   // [TEMAS-2] [FONDO-PANEL-1] igual que «Más»; la transparencia no se toca (R14)
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
        }
        val sel = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
        val tvName = TvController.tvName.ifEmpty { TvController.tvIp ?: "" }
        val tvState = if (TvController.tvIp == null) "Sin TV elegida"
                      else tvName + (if (tvOnline) " · conectada" else " · sin respuesta")
        root.addView(TextView(this).apply {
            text = "TV"
            textSize = Tipo.PANTALLA
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(col(R.color.vlc_text))
            setPadding(dp(20), dp(4), dp(20), 0)
        })
        root.addView(TextView(this).apply {
            text = tvState
            textSize = Tipo.SECUNDARIO
            setTextColor(col(R.color.vlc_muted))
            setPadding(dp(20), 0, dp(20), dp(8))
        })
        fun row(icon: Int, label: String, state: String, id: Int) {
            val line = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(20), dp(8), dp(20), dp(8))
                setBackgroundResource(sel.resourceId)
                setOnClickListener {
                    sheet.dismiss()
                    runMenuAction(id)
                }
            }
            val ic = ImageView(this)
            ic.setImageResource(icon)
            ic.setColorFilter(col(R.color.vlc_text))
            line.addView(ic, android.widget.LinearLayout.LayoutParams(dp(24), dp(24)))
            val col1 = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
            col1.addView(TextView(this).apply {
                text = label
                textSize = Tipo.FILA
                setTextColor(col(R.color.vlc_text))
            })
            if (state.isNotEmpty()) col1.addView(TextView(this).apply {
                text = state
                textSize = Tipo.METADATO
                setTextColor(col(R.color.vlc_muted))
            })
            line.addView(col1, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
            root.addView(line)
        }
        row(if (outPhone) R.drawable.ic_phone else R.drawable.ic_tv, "Salida",
            if (outPhone) "Teléfono · tocar para pasar a la TV" else "TV · tocar para pasar al teléfono", 3)
        row(R.drawable.ic_tv, "Elegir TV", if (TvController.tvIp == null) "Ninguna elegida" else tvName, 10)
        row(R.drawable.ic_mas_mirror, "Duplicar pantalla", if (ScreenMirror.active) "Activada · tocar para parar" else "Apagada", 40)
        row(R.drawable.ic_mas_eq, "Calidad al duplicar", ScreenMirror.qualityLabel(this), 41)
        row(R.drawable.ic_tv, "Llenar la TV al duplicar", when (ScreenMirror.fillMode(this)) { 1 -> "Centro 16:9 · recorta el centro en horizontal"; 2 -> "Automático · busca el video en horizontal"; else -> "No" }, 48)   // [ESPEJO-LLENAR-1]
        row(R.drawable.ic_mas_album, "Fotos a la TV", "Elegir fotos y mostrarlas en la TV", 42)
        row(R.drawable.ic_mas_link, "Reproducir enlace…", "Un enlace de internet, al teléfono o a la TV", 15)
        val scroll = android.widget.ScrollView(this)
        scroll.addView(root)
        sheet.setContentView(scroll)
        sheet.show()
    }

    // ------------------------------------------- Fotos a la TV [FOTOS-TV-1a]

    /** [FOTOS-TV-1a] Más › Fotos a la TV: elegir fotos con el selector del sistema; al volver, `FotosTv` las manda una a una. */
    private fun pickFotosTv() {
        if (TvController.tvIp == null) {
            toast("Primero elige una TV: Más › Elegir TV")
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqFotosTv)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** [FOTOS-APP-1] Más › Ver fotos: elegir fotos con el selector del sistema; al volver se abren en el visor (`PhotoViewer`). */
    private fun pickFotosVer() {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqFotosVer)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }

    /** [FOTOS-APP-1] El 📺 del visor: manda a la TV las fotos que se estaban viendo, desde la actual (igual que Más › Fotos a la TV). */
    private fun fotosVerToTv(list: List<Uri>) {
        if (TvController.tvIp == null) {
            toast("Primero elige una TV: Más › Elegir TV")
            return
        }
        stopCurrentPlayback()
        FotosTv.start(this, ArrayList(list))
    }

    // ------------------------------------------- Duplicar pantalla [ESPEJO-1]

    /** [ESPEJO-1] Más › Duplicar pantalla: si ya está activa la para; si no, pide el permiso de captura del sistema
     *  (el servicio `MirrorService` arranca al volver, en `onActivityResult`). Hace falta una TV elegida. */
    private fun toggleMirror() {
        if (PartyScreen.active) {   // [FIESTA-27b] la pantalla de la fiesta usa el mismo canal que «Duplicar pantalla»: este botón la para
            PartyScreen.stop()
            toast("Letra de la fiesta detenida")
            return
        }
        if (ScreenMirror.active) {
            ScreenMirror.stop(this)
            toast("Duplicación detenida")
            return
        }
        if (TvController.tvIp == null) {
            toast("Primero elige una TV: Más › Elegir TV")
            return
        }
        // [ESPEJO-1b] el sonido del teléfono necesita el permiso de micrófono (Android 10 o más); se pide una sola vez
        val sp = getSharedPreferences("castv_mirror", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 29 && !sp.getBoolean("audio_asked", false) &&
            ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            sp.edit().putBoolean("audio_asked", true).apply()
            toast("Para mandar también el sonido a la TV, permite el micrófono (solo captura el sonido del teléfono)")
            ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.RECORD_AUDIO), reqMirrorAudio)
            return
        }
        askMirrorCapture()
    }

    /** [ESPEJO-1] Pide el permiso de captura de pantalla del sistema; al volver, `onActivityResult` arranca el servicio. */
    private fun askMirrorCapture() {
        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), reqMirror)
        } catch (e: Exception) {
            DebugLog.err("ESPEJO pedir permiso", e)
            toast("No se pudo pedir el permiso de pantalla")
        }
    }

    // ------------------------------------------- Elegir TV

    private fun pickTv() {
        // [TV-ELEGIR-1] el mismo selector que al enviar (TVs guardadas, buscar nueva, olvidar)
        TvElegir.mostrarDesdeMas(this, moreBack()) {   // [MAS-VOLVER-3]
            tvFails = 0
            tvOnline = true
            updateOutputButton()
            setStatus("✅ TV: " + TvController.tvName.ifEmpty { TvController.tvIp ?: "" })
        }
    }

    /** [TV-2] Usa el TV elegido: lo recuerda, lee sus rutas UPnP y actualiza el botón de salida. */
    private fun connectTv(tv: TvController.Tv) {
        getSharedPreferences("castv", MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
        setStatus("🔌 Conectando con ${tv.name}...")
        thread {
            TvController.select(tv)
            tvFails = 0
            tvOnline = true
            runOnUiThread {
                updateOutputButton()
                setStatus("✅ TV: " + TvController.tvName.ifEmpty { tv.ip })
            }
        }
    }

    // ------------------------------------------- [TV-2] Recuadro de TVs al activar el modo TV

    @Volatile private var tvScanBusy = false

    /**
     * Al pasar a modo TV busca los TVs del Wi-Fi.
     * Uno solo y aún sin TV elegido → se usa; el mismo ya elegido → solo se confirma;
     * varios (o uno distinto del elegido) → recuadro para elegir; ninguno → aviso con Reintentar
     * (si ya había un TV elegido, solo se avisa en la barra de estado y se sigue con ese).
     */
    private fun offerTvPicker(back: (() -> Unit)? = null) {
        if (tvScanBusy) return
        tvScanBusy = true
        setStatus("🔎 Buscando TVs en la red...")
        thread {
            val tvs = try { TvController.scanAll() } catch (e: Exception) { emptyList() }
            tvScanBusy = false
            runOnUiThread {
                if (isFinishing || isDestroyed || outPhone) return@runOnUiThread   // ya volvió a modo teléfono
                val cur = TvController.tvIp
                when {
                    tvs.isEmpty() -> {
                        if (cur != null) {
                            setStatus("⚠️ No se encontró ningún TV ahora; se sigue con " +
                                TvController.tvName.ifEmpty { cur })
                        } else {
                            showNoTvDialog(back)
                        }
                    }
                    tvs.size == 1 && cur == null -> connectTv(tvs[0])
                    tvs.size == 1 && tvs[0].ip == cur ->
                        setStatus("✅ TV: " + TvController.tvName.ifEmpty { tvs[0].name })
                    else -> showTvDialog(tvs, back)
                }
            }
        }
    }

    private fun showTvDialog(tvs: List<TvController.Tv>, back: (() -> Unit)? = null) {
        val labels = tvs.map { t ->
            (if (t.ip == TvController.tvIp) "✓ " else "") + t.name + "  (" + t.ip + ")"
        }
        setStatus("Elige el TV donde quieres reproducir")
        AlertDialog.Builder(this)
            .setTitle(CastvIcons.emoji(this@MainActivity, "📺 TVs en tu Wi-Fi"))
            .setItems(labels.toTypedArray()) { _, which -> connectTv(tvs[which]) }
            .setNeutralButton("Reintentar") { _, _ -> offerTvPicker(back) }
            .setNegativeButton("Cancelar") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    private fun showNoTvDialog(back: (() -> Unit)? = null) {
        setStatus("⚠️ No se encontró ningún TV en esta red")
        AlertDialog.Builder(this)
            .setTitle("No encontré TVs")
            .setMessage("Revisa que el TV esté encendido y en el mismo Wi-Fi que el teléfono.")
            .setPositiveButton("Reintentar") { _, _ -> offerTvPicker(back) }
            .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }
            .setOnCancelListener { back?.invoke() }
            .show()
    }

    // ---------------------------------------------------------- Adaptador

    private inner class FileAdapter : BaseAdapter() {
        var items: List<MediaItem> = emptyList()
        var playingId: Long = -1
        var playingMusic: Boolean = false
        var playingLocal: Boolean = false

        var grid = false   // [VIDEO-GRID-1] dos tarjetas por fila (solo Videos)

        override fun getCount() = if (grid) (items.size + 1) / 2 else items.size
        override fun getItem(position: Int): Any = if (grid) position else items[position]
        override fun getItemId(position: Int) = if (grid) position.toLong() else items[position].id
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (grid) 1 else 0

        /** [VIDEO-GRID-1] Una tarjeta de la cuadrícula ([idx] = lugar en la lista; [item] nulo = hueco al final). */
        private fun bindVideoCard(card: View, item: MediaItem?, idx: Int, boxId: Int, titleId: Int, subId: Int, thumbId: Int, moreId: Int) {
            if (item == null) {
                card.visibility = View.INVISIBLE
                card.setOnClickListener(null)
                card.setOnLongClickListener(null)
                card.isClickable = false
                return
            }
            card.visibility = View.VISIBLE
            val isPlaying = item.id == playingId && item.isMusic == playingMusic
            val sel = selecting && item.id in selectedIds
            card.background = Tarjeta.fila(this@MainActivity, isPlaying || sel)   // [TARJETA-3c] receta única (antes item_bg)
            val box = card.findViewById<View>(boxId)
            val m = resources.displayMetrics
            val cardW = m.widthPixels / 2f - 16 * m.density   // mitad de la pantalla menos márgenes y relleno
            val h = (cardW * 9f / 16f).toInt()
            val lp = box.layoutParams
            if (lp.height != h) { lp.height = h; box.layoutParams = lp }
            card.findViewById<TextView>(titleId).apply {
                text = (if (sel) "✓ " else "") + prettyTitle(item)
                if (Build.VERSION.SDK_INT >= 23) breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
            }
            val saved = Store.resumeAt(item)
            val parts = ArrayList<String>()
            if (Store.isFav(item)) parts.add("★")
            if (isPlaying) parts.add(if (playingLocal) "▶ Teléfono" else "▶ TV")
            else {
                if (saved >= 10 && item.durationSec > 0) parts.add("⏩ ${fmt(saved)} / ${fmt(item.durationSec)}")
                else if (item.durationSec > 0) parts.add(fmt(item.durationSec))
                if (item.dateAdded > 0 && !prettyTitle(item).contains(shortDate(item.dateAdded))) parts.add(shortDate(item.dateAdded))   // [VIDEOS-12a]
                if (Store.isSeen(item)) parts.add("✓ visto")
            }
            card.findViewById<TextView>(subId).apply {
                text = parts.joinToString("  ·  ")
                setTextColor(if (isPlaying || saved >= 10) accentColor() else col(R.color.vlc_muted))
            }
            val thumb = card.findViewById<ImageView>(thumbId)
            val tkey = Thumbs.key(item)
            thumb.tag = tkey
            val big = Thumbs.cachedBig(item)
            val first = big ?: Thumbs.cached(item)
            if (first != null) {
                thumb.setImageBitmap(first)
                thumb.visibility = View.VISIBLE
            } else {
                thumb.setImageDrawable(null)
                thumb.visibility = View.GONE
            }
            if (big == null && !Thumbs.isKnownMissing(item)) {
                Thumbs.loadBig(this@MainActivity, item) { bmp ->
                    if (thumb.tag != tkey) return@loadBig
                    val show = bmp ?: Thumbs.cached(item)
                    if (show != null) {
                        thumb.setImageBitmap(show)
                        thumb.visibility = View.VISIBLE
                    }
                }
            }
            val more = card.findViewById<ImageView>(moreId)
            more.setColorFilter(android.graphics.Color.WHITE)
            more.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x66000000)
            }
            more.setOnClickListener { showItemMenu(item) }
            card.setOnClickListener {
                if (idx !in currentList.indices) return@setOnClickListener
                if (workTool != null && !selecting) { workPicked(currentList[idx]); return@setOnClickListener }
                if (selecting) toggleSelect(currentList[idx]) else playFromList(idx)
            }
            card.setOnLongClickListener {
                if (idx in currentList.indices) {
                    if (selecting) toggleSelect(currentList[idx]) else startSelection(currentList[idx])
                }
                true
            }
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            if (grid) {   // [VIDEO-GRID-1]
                val gv = convertView ?: LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_video_grid, parent, false)
                bindVideoCard(gv.findViewById<View>(R.id.vcardA), items.getOrNull(position * 2), position * 2,
                    R.id.vBoxA, R.id.vTitleA, R.id.vSubA, R.id.vThumbA, R.id.vMoreA)
                bindVideoCard(gv.findViewById<View>(R.id.vcardB), items.getOrNull(position * 2 + 1), position * 2 + 1,
                    R.id.vBoxB, R.id.vTitleB, R.id.vSubB, R.id.vThumbB, R.id.vMoreB)
                return gv
            }
            val v = convertView ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.item_file, parent, false)
            v.translationX = 0f   // [DESLIZAR-1] una fila reciclada no queda corrida
            val item = items[position]
            val isPlaying = item.id == playingId && item.isMusic == playingMusic
            val sel = selecting && item.id in selectedIds
            v.findViewById<TextView>(R.id.itemName).apply {
                text = (if (sel) "✓ " else "") + prettyTitle(item)
                // [TITULO-BAL-1] reparte el título entre las líneas: no queda una palabra suelta en la segunda
                if (Build.VERSION.SDK_INT >= 23) breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
            }
            val section = v.findViewById<TextView>(R.id.itemSection)
            val byName = sortMode == Sort.NAME_ASC || sortMode == Sort.NAME_DESC
            val letter = sectionLetter(item.name)
            // [PULIDO-2e] La fila "#" (números y símbolos) no se muestra; las letras A-Z siguen igual.
            if (byName && letter != "#" && (position == 0 || sectionLetter(items[position - 1].name) != letter)) {
                section.text = letter
                section.visibility = View.VISIBLE
            } else {
                section.visibility = View.GONE
            }
            val icon = v.findViewById<ImageView>(R.id.itemIcon)
            val thumb = v.findViewById<ImageView>(R.id.itemThumb)
            icon.setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
            bindThumb(item, thumb)
            v.findViewById<View>(R.id.itemMore).setOnClickListener { showItemMenu(item) }
            val isFav = Store.isFav(item)
            val action = v.findViewById<TextView>(R.id.itemAction)
            if (isPlaying) {
                action.text = if (playingLocal) "▶ Reproduciendo en el teléfono" else "▶ Reproduciendo en el TV"
                action.setTextColor(accentColor())
            } else {
                val saved = Store.resumeAt(item)
                val parts = ArrayList<String>()
                val where = if (item.artist.isNotBlank()) item.artist else item.folder.substringAfterLast('/')
                if (item.isMusic) parts.add(where)   // [VIDEOS-12a] en Videos la carpeta pasa al final
                if (saved >= 10 && item.durationSec > 0) parts.add("⏩ ${fmt(saved)} / ${fmt(item.durationSec)}")
                else if (item.durationSec > 0) parts.add(fmt(item.durationSec))
                if (!item.isMusic) {   // [VIDEOS-12a] duración y fecha primero; la fecha no se repite si el título ya la lleva
                    if (item.dateAdded > 0 && !prettyTitle(item).contains(shortDate(item.dateAdded))) parts.add(shortDate(item.dateAdded))
                    if (where.isNotBlank()) parts.add(where)
                }
                if (!item.isMusic && Store.isSeen(item)) parts.add("✓ visto")   // [VISTO-1]
                if (item.id in dupIds) parts.add("duplicado")
                if (sortMode == Sort.MOST_PLAYED) {
                    val c = Store.playCount(item)
                    if (c > 0) parts.add("▶ ${c}×")
                }
                if (sortMode == Sort.NEVER_PLAYED && Store.playCount(item) == 0) parts.add("🆕 sin reproducir")   // [LISTAS-INTEL-1]
                if (sortMode == Sort.MOST_MONTH) {   // [MES-1]
                    val mc = Store.monthPlays(item)
                    if (mc > 0) parts.add("▶ ${mc}× este mes")
                }
                action.text = (if (isFav) "★ " else "") + parts.joinToString("  ·  ")
                action.setTextColor(if (saved >= 10) accentColor() else col(R.color.vlc_muted))
            }
            action.visibility = View.VISIBLE
            v.findViewById<View>(R.id.itemRow).background = Tarjeta.fila(this@MainActivity, isPlaying || sel)   // [TARJETA-3c] receta única (antes item_bg, [TEMAS-8j])
            val wide = RowStyle.wide(this@MainActivity) && !item.isMusic   // [TEMAS-4]
            applyCompactRow(v, CastvCompact.on(this@MainActivity), wide)   // [COMPACTO-1]
            v.findViewById<TextView>(R.id.itemAdd).apply {   // [TEMAS-4] ＋ = agregar a una lista
                visibility = if (wide && !selecting) View.VISIBLE else View.GONE
                setOnClickListener { addToListDialog(item) }
            }
            v.findViewById<TextView>(R.id.itemName).maxLines = if (wide) 1 else 2
            return v
        }
    }

    /** [COMPACTO-1] Fila de Pistas/Videos normal o compacta. Se pone en cada fila porque ListView reutiliza las vistas (y va después del fondo, que podría reiniciar el relleno). */
    private fun applyCompactRow(v: View, compact: Boolean, wide: Boolean = false) {
        fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
        val row = v.findViewById<View>(R.id.itemRow)
        row.minimumHeight = dp(if (compact) 50 else 68)
        row.setPadding(dp(16), dp(if (compact) 3 else 8), dp(4), dp(if (compact) 3 else 8))
        val box = v.findViewById<View>(R.id.itemThumbBox)
        val side = dp(if (compact) 40 else 52)
        val sideW = if (wide) side * 16 / 9 else side   // [TEMAS-4] miniatura ancha 16:9
        val lp = box.layoutParams
        if (lp.width != sideW || lp.height != side) {
            lp.width = sideW
            lp.height = side
            box.layoutParams = lp
        }
        v.findViewById<TextView>(R.id.itemSection).setPadding(dp(16), dp(if (compact) 8 else 14), 0, dp(if (compact) 2 else 4))
        v.findViewById<TextView>(R.id.itemName).textSize = if (compact) Tipo.SECUNDARIO else Tipo.FILA
        val act = v.findViewById<TextView>(R.id.itemAction)
        act.textSize = if (compact) Tipo.METADATO else Tipo.SECUNDARIO
        val alp = act.layoutParams as? ViewGroup.MarginLayoutParams
        val top = dp(if (compact) 0 else 2)
        if (alp != null && alp.topMargin != top) {
            alp.topMargin = top
            act.layoutParams = alp
        }
    }

    /** [TABS-1] Filas de Álbumes / Carpetas / Listas. */
    private inner class GroupAdapter : BaseAdapter() {
        var rows: List<GroupRow> = emptyList()
        var grid = false   // [ALBUMES-2] dos tarjetas por fila

        override fun getCount() = if (grid) (rows.size + 1) / 2 else rows.size
        override fun getItem(position: Int): Any = if (grid) position else rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 3
        override fun getItemViewType(position: Int) = if (grid) 1 else if (rows.getOrNull(position)?.kind == 10) 2 else 0   // [TALLER-MENU-3]
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = grid || rows.getOrNull(position)?.kind != 10   // [TALLER-MENU-3] el panel de tarjetas no es una fila tocable

        /** [ALBUMES-2] Lado de la carátula cuadrada: la mitad del ancho menos márgenes. */
        private fun albumSide(): Int {
            val m = resources.displayMetrics
            return ((m.widthPixels - 20 * m.density) / 2 - 12 * m.density).toInt()
        }

        private fun bindAlbumCard(card: View, g: GroupRow?) {
            if (g == null) {
                card.visibility = View.INVISIBLE
                card.setOnClickListener(null)
                card.isClickable = false
                return
            }
            card.visibility = View.VISIBLE
            card.background = Tarjeta.pulsable(this@MainActivity)   // [TARJETA-3c] receta única (antes item_bg en el XML)
            card.setOnClickListener { openGroup(g) }
            val cover = card.findViewById<View>(R.id.albCover)
            val lp = cover.layoutParams
            lp.height = albumSide()
            cover.layoutParams = lp
            card.findViewById<TextView>(R.id.albTitle).text = g.title
            card.findViewById<TextView>(R.id.albSub).text = g.sub
            card.findViewById<ImageView>(R.id.albIcon).setColorFilter(col(R.color.vlc_muted))
            val thumb = card.findViewById<ImageView>(R.id.albThumb)
            val rep = g.rep
            if (rep == null) {
                thumb.tag = null
                thumb.setImageDrawable(null)
                thumb.visibility = View.GONE
                return
            }
            val tkey = Thumbs.key(rep)
            thumb.tag = tkey
            val big = Thumbs.cachedBig(rep)
            val first = big ?: Thumbs.cached(rep)
            if (first != null) {
                thumb.setImageBitmap(first)
                thumb.visibility = View.VISIBLE
            } else {
                thumb.setImageDrawable(null)
                thumb.visibility = View.GONE
            }
            if (big == null) {
                Thumbs.loadBig(this@MainActivity, rep) { bmp ->
                    if (thumb.tag != tkey) return@loadBig
                    val show = bmp ?: Thumbs.cached(rep)
                    if (show != null) {
                        thumb.setImageBitmap(show)
                        thumb.visibility = View.VISIBLE
                    }
                }
            }
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            if (grid) {   // [ALBUMES-2]
                val gv = convertView ?: LayoutInflater.from(parent.context)
                    .inflate(R.layout.item_group_grid, parent, false)
                bindAlbumCard(gv.findViewById<View>(R.id.cardA), rows.getOrNull(position * 2))
                bindAlbumCard(gv.findViewById<View>(R.id.cardB), rows.getOrNull(position * 2 + 1))
                // [ANIM-1b] las tarjetas nuevas de la primera pantalla aparecen con fundido; las recicladas quedan como estaban
                if (convertView == null && position < 4) CastvMotion.fadeIn(gv, position) else CastvMotion.reset(gv)
                return gv
            }
            if (rows[position].kind == 10) return convertView ?: buildWorkQuick(parent.context)   // [TALLER-MENU-3]
            val v = convertView ?: LayoutInflater.from(parent.context)
                .inflate(R.layout.item_group, parent, false).also {
                    it.findViewById<View>(R.id.groupRow).background = Tarjeta.pulsable(this@MainActivity)   // [TARJETA-3c] receta única (antes item_bg en el XML)
                }
            val g = rows[position]
            v.findViewById<TextView>(R.id.groupTitle).text = g.title
            v.findViewById<TextView>(R.id.groupSub).text = g.sub
            val icon = v.findViewById<ImageView>(R.id.groupIcon)
            icon.setImageResource(when (g.kind) {
                0 -> R.drawable.ic_mas_album
                1 -> R.drawable.ic_mas_folder
                3, 4 -> R.drawable.ic_vp_add   // [TALLER-1]
                5 -> if (g.rep?.isMusic == true) R.drawable.ic_nav_audio else R.drawable.ic_nav_video
                9 -> R.drawable.ic_tl_image   // [PULIDO-TALLER-3]
                6 -> R.drawable.ic_mn_visibility   // [PULIDO-TALLER-5]
                7 -> R.drawable.ic_vp_delete   // [PULIDO-TALLER-5]
                8 -> R.drawable.ic_mn_share   // [PULIDO-TALLER-5]
                else -> R.drawable.ic_mas_list
            })
            icon.setColorFilter(if (g.kind == 3 || g.kind == 4) accentColor() else col(R.color.vlc_muted))
            val thumb = v.findViewById<ImageView>(R.id.groupThumb)
            val rep = g.rep
            if (rep != null) {
                bindThumb(rep, thumb)
            } else {
                thumb.tag = null
                thumb.setImageDrawable(null)
                thumb.visibility = View.GONE
            }
            return v
        }
    }
}
