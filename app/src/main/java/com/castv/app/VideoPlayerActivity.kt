package com.castv.app

import android.app.PictureInPictureParams
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.util.Rational
import android.util.TypedValue
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.LoudnessEnhancer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import com.google.android.material.bottomsheet.BottomSheetDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.concurrent.thread
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Reproduce videos en el propio teléfono (pantalla completa).
 * Pasa solo al siguiente video, puede mandar el actual al TV y muestra subtítulos .srt / .vtt.
 */
class VideoPlayerActivity : CastvActivity() {   // [TEXTO-TAM-1]

    private class Cue(val start: Int, val end: Int, val text: String)

    private lateinit var video: SizedVideoView   // [UI-2c]
    private lateinit var subText: TextView
    private lateinit var topBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var favChip: TextView   // [FAV-REPRO-1] ★ del canal que se está viendo
    // [UI-2b] barra de control propia (reemplaza al MediaController del sistema)
    private lateinit var bottomBar: LinearLayout
    private var insetB = 0   // [INSETS-1] alto de la barra de navegación (aunque esté oculta)
    private lateinit var seek: SeekBar
    private lateinit var tvPos: TextView
    private lateinit var tvDur: TextView
    private lateinit var playBtn: ImageView
    private lateinit var backSkip: TextView
    private lateinit var fwdSkip: TextView
    private var dragging = false
    private var hideAt = 0L
    // [GESTOS-AJ-1] tiempo que tardan en esconderse los controles (Ajustes › Vídeo); por defecto 3,5 s
    private val hideControlsMs: Long
        get() = getSharedPreferences("castv", MODE_PRIVATE).getInt("hide_ms", 3500)
            .let { if (it in 2000..8000) it.toLong() else 3500L }

    private var items: List<MediaItem> = emptyList()
    private var index = 0
    private var pendingStart = 0
    private var podUrl: String? = null   // [PODCASTS-1d] episodio de Podcasts: guarda dónde te quedas y la velocidad
    private var podSpeedTouched = false
    private var subs: List<Cue> = emptyList()
    private var subOffset = 0          // ms; positivo = los subtítulos salen más tarde
    private var shownCue: Cue? = null
    private var resumeOnReturn = false
    // [FOCO-1] foco de audio: pausa con llamadas/alarmas y cuando otra app toma el sonido
    private var pausedByFocus = false
    // [FOCO-2] pausa al desconectar audífonos / Bluetooth (ACTION_AUDIO_BECOMING_NOISY)
    private var noisyRegistered = false
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            if (!::video.isInitialized) return
            resumeOnReturn = false
            pausedByFocus = false
            try { if (video.isPlaying) video.pause() } catch (e: Exception) { }
            updatePlayIcon()
        }
    }
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change -> onFocusChange(change) }
    private val handler = Handler(Looper.getMainLooper())
    private val reqSub = 5101
    // [IA-3] generación de subtítulos con IA
    @Volatile private var aiCancel = false
    private var aiDialog: BottomSheetDialog? = null
    private var previewing = false     // [UI-S1] muestra un subtítulo de ejemplo al cambiar el estilo
    private val hidePreview = Runnable {
        previewing = false
        shownCue = null
        if (::subText.isInitialized) subText.visibility = View.GONE
    }

    // Gestos: brillo (derecha), volumen (izquierda), doble toque lateral ±10 s
    private lateinit var hud: TextView
    private lateinit var gesture: GestureDetector
    private lateinit var audio: AudioManager
    private var gMode = 0          // 0 sin decidir, 1 brillo, 2 volumen, -1 ignorado
    private var gDownX = 0f
    private var gDownY = 0f
    private var gBright = 0.5f
    private var gVol = 0f
    private val hideHud = Runnable { if (::hud.isInitialized) hud.visibility = View.GONE }

    // [GESTO-2] deslizar horizontal (gMode 3), mantener pulsado = 2x (gMode 4) y pellizco = zoom
    private lateinit var scale: ScaleGestureDetector
    private var gSeekStart = 0
    private var gSeekTo = 0
    private var gZapDir = 0   // [ZAP-3] gMode 5: 0 aún nada, +1 siguiente canal, -1 anterior
    private var mpRef: MediaPlayer? = null
    private var enhancer: LoudnessEnhancer? = null   // [VOL-1] volumen extra (más de 100 %)
    private var voces: List<android.media.audiofx.AudioEffect> = emptyList()   // [SALA-1]
    private var abA = -1               // [AB-1] inicio de la repetición A-B (ms; -1 = sin marcar)
    private var abB = -1               // [AB-1] fin (ms; -1 = sin marcar)
    private var fastOn = false
    // [GESTO-2] temporizador de apagado
    private lateinit var sleepChip: TextView
    private var sleepAt = 0L           // uptimeMillis en que se detiene (0 = sin temporizador por tiempo)
    private var sleepEnd = false       // detener al terminar este video
    private var fadeStartAt = 0L       // [FUNDIDO-1] uptimeMillis en que empezó el fundido del temporizador (0 = sin fundido)

    // [UI-2a] bloqueo de controles y giro de pantalla
    private var locked = false
    private var sizeMode = 0       // [UI-2c] 0 ajustar, 1 llenar, 2 estirar, 3 16:9, 4 4:3
    private var rotMode = 0        // 0 automático, 1 horizontal, 2 vertical
    private lateinit var lockBtn: TextView
    private lateinit var backLock: OnBackPressedCallback
    private val hideLockBtn = Runnable { if (::lockBtn.isInitialized) lockBtn.visibility = View.GONE }

    // [TIEMPO-1] tiempo realmente reproducido (reloj de pared) de cada video del teléfono
    private var watchLastMs = 0L
    private var watchAccMs = 0L

    private fun trackWatch() {
        val playing = ::video.isInitialized && (try { video.isPlaying } catch (e: Exception) { false })
        val now = SystemClock.uptimeMillis()
        if (playing && watchLastMs > 0L) watchAccMs += minOf(now - watchLastMs, 1000L)
        watchLastMs = if (playing) now else 0L
        if (watchAccMs >= 10_000L) flushWatch()
    }

    private fun flushWatch() {
        val sec = (watchAccMs / 1000L).toInt()
        if (sec <= 0) return
        watchAccMs -= sec * 1000L
        val cur = items.getOrNull(index) ?: return
        if (cur.id != 0L && !Store.incognito) Store.addWatch(cur, sec)
    }

    private val tick = object : Runnable {
        override fun run() {
            val nowMs = SystemClock.uptimeMillis()
            if (sleepAt > 0L && nowMs >= sleepAt) startSleepFade()   // [GESTO-2] [FUNDIDO-1]
            if (fadeStartAt > 0L && sleepFadeStep(nowMs)) return   // [FUNDIDO-1]
            abLoop()   // [AB-1]
            trackWatch()   // [TIEMPO-1]
            juntosPublish()   // [JUNTOS-25]
            updateSub()
            saltoTick()   // [SALTAR-39a]
            if (controlsShowing()) {   // [UI-2b]
                updateSleepChip()   // [GESTO-2]
                updateProgress()
                updatePlayIcon()
                if (!dragging && !locked && video.isPlaying && SystemClock.uptimeMillis() > hideAt) hideControls()
            }
            handler.postDelayed(this, 250)
        }
    }

    /** [JUNTOS-25] Con «Ver juntos» encendido, dice qué video del teléfono suena y en qué punto (sin eso no hace nada). */
    private fun juntosPublish() {
        if (!Juntos.isOn()) return
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L || cur.isMusic) return
        try {
            Juntos.publish(cur.id, MediaScanner.mimeFor(cur.name, false), cur.name.substringBeforeLast('.'),
                video.currentPosition, video.duration, video.isPlaying)
        } catch (e: Exception) { }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(m: String) = castvAviso(m)   // [INTERFAZ-1b]

    private var songChip: View? = null   // [CANCION-20b] «Guardar canción» cuando suena una radio

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Themes.apply(this, false)   // [UI-2d] color de acento; [TEMAS-2] ahora los 10 colores y el fondo de los diálogos
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        Store.init(this)
        // [GESTO-2] brillo guardado del video (Ajustes › Vídeo › Recordar brillo)
        val cp = getSharedPreferences("castv", MODE_PRIVATE)
        if (cp.getBoolean("video_bright_on", true)) {
            val sb = cp.getFloat("video_bright", -1f)
            if (sb >= 0.01f) {
                val blp = window.attributes
                blp.screenBrightness = sb.coerceAtMost(1f)
                window.attributes = blp
            }
        }

        // [Etapa 13-A] Enlace directo (mp4 / HLS .m3u8): un solo "video" con id 0 y la URL en uriString
        val streamUrl = intent.getStringExtra("url")
        val zapChannels = Zap.takePhoneChannels(streamUrl)   // [ZAP-2] lista de canales para ⏮ ⏭ (null = un solo enlace)
        if (streamUrl != null && zapChannels != null) {
            zapList = zapChannels
            items = zapChannels.map { MediaItem(id = 0L, name = it.name, uriString = it.url, isMusic = false, durationSec = 0) }
        } else if (streamUrl != null) {
            items = listOf(
                MediaItem(
                    id = 0L, name = intent.getStringExtra("urlTitle") ?: "Enlace",
                    uriString = streamUrl, isMusic = false, durationSec = 0))
        } else {
            val ids = intent.getLongArrayExtra("ids") ?: LongArray(0)
            val names = intent.getStringArrayExtra("names") ?: emptyArray()
            val durs = intent.getIntArrayExtra("durs") ?: IntArray(0)
            if (ids.isEmpty() || names.size != ids.size) {
                finish()
                return
            }
            items = ids.indices.map { i ->
                MediaItem(
                    id = ids[i], name = names[i], uriString = uriFor(ids[i]).toString(),
                    isMusic = false, durationSec = durs.getOrElse(i) { 0 })
            }
        }
        index = intent.getIntExtra("index", 0).coerceIn(0, items.size - 1)
        if (zapList.size > 1) index = items.indexOfFirst { it.uriString == streamUrl }.coerceAtLeast(0)   // [ZAP-2]
        pendingStart = intent.getIntExtra("start", 0)
        // [PODCASTS-1d] un episodio de Podcasts continúa donde lo dejaste
        podUrl = if (streamUrl != null && zapChannels == null && intent.getBooleanExtra("pod", false)) streamUrl else null
        podUrl?.let { if (pendingStart == 0) pendingStart = PodResume.pos(this, it) }

        val root = FrameLayout(this)
        val bgImg = BgImage.windowDrawable(this)   // [FONDO-PANEL-1] las franjas libres dejan ver la imagen o el arte de fondo
        if (bgImg != null) root.background = bgImg else root.setBackgroundColor(Color.BLACK)
        video = SizedVideoView(this)   // [UI-2c]
        // [FOCO-1] el foco de audio lo maneja esta actividad (no el VideoView), para no pelearse con su propio pedido
        if (Build.VERSION.SDK_INT >= 26) { try { video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE) } catch (e: Exception) { } }
        video.onStartHook = { focusRequest() }
        root.addView(
            video,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        subText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = Tipo.PANTALLA
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(0xAA000000.toInt())
                cornerRadius = dp(6).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(
            subText,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(24), 0, dp(24), dp(72))
            })
        applySubStyle()   // [UI-S1] tamaño, negrita, color y fondo guardados

        // Barra superior: título + 💬 + 📺 (solo se ve cuando se muestran los controles)
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(20), dp(12), dp(10))
            setBackgroundColor(0x66000000)
            visibility = View.GONE
        }
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = Tipo.FILA
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topBar.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        favChip = chip("☆") { toggleChannelFav() }   // [FAV-REPRO-1]
        favChip.visibility = View.GONE
        topBar.addView(favChip)
        topBar.addView(chip("🔄") { rotate() }.apply {   // [UI-2a] [GIRO-1] un toque cambia entre horizontal y vertical; mantener pulsado = giro automático
            setOnLongClickListener {
                rotMode = 0
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
                toast("🔄 Giro automático")
                true
            }
        })
        sleepChip = chip("😴") { showSleepMenu() }   // [GESTO-2] ya no va en la barra: solo guarda el texto del temporizador para el menú ⋯
        topBar.addView(chip("⋯") { showMoreMenu() })   // [BARRA-1] 🔒 🖼 😴 🛠 💬 agrupados
        // [CANCION-20b] consulta qué suena y deja guardarlo; solo se ve con una radio
        songChip = chip("☆ Canción") {
            val cur = items[index]
            Radio.stationUrl(this, cur.uriString, cur.name)?.let { u -> Radio.whatsPlaying(this, cur.name, u) }
        }.apply { visibility = View.GONE }
        topBar.addView(songChip)
        topBar.addView(chip("📺 TV") { sendToTv() })
        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        // [UI-2a] botón 🔓 (solo aparece al tocar la pantalla mientras está bloqueado)
        lockBtn = TextView(this).apply {
            text = "🔓"
            textSize = Tipo.GRANDE
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(0x88000000.toInt())
                cornerRadius = dp(28).toFloat()
            }
            visibility = View.GONE
            setOnClickListener { unlock() }
        }
        root.addView(
            lockBtn,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(24) })
        backLock = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                toast("🔒 Desbloquea primero: toca la pantalla y pulsa 🔓")
            }
        }
        onBackPressedDispatcher.addCallback(this, backLock)
        setContentView(root)
        // [UI-2d] la barra de control nunca queda debajo de los botones de navegación ni del notch
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            // [INSETS-1] con las barras ocultas (pantalla completa) getInsets() da 0 y los controles quedaban
            // debajo de ☰ ○ < al deslizar; se mide el tamaño real aunque estén ocultas
            val b = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetB = b.bottom
            if (::bottomBar.isInitialized) bottomBar.setPadding(dp(16) + b.left, dp(24), dp(16) + b.right, dp(10) + b.bottom)
            if (::topBar.isInitialized) topBar.setPadding(dp(16) + b.left, dp(10) + b.top, dp(12) + b.right, dp(10))
            insets
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        val bars = WindowInsetsControllerCompat(window, window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())

        buildControls(root)   // [UI-2b]
        ViewCompat.requestApplyInsets(root)   // [INSETS-1] la barra se crea después del primer reparto de márgenes
        setupGestures(root)

        video.setOnPreparedListener { mp ->
            mpRef = mp   // [GESTO-2]
            items.getOrNull(index)?.let { if (it.id == 0L) Store.markChOk(it.uriString) }   // [FUENTES-1] el canal abrió bien
            applyBoost(mp)   // [VOL-1]
            voces.forEach { it.release() }; voces = AudioSala.voces(this, mp.audioSessionId)   // [SALA-1]
            fastOn = false
            video.setVideoDims(mp.videoWidth, mp.videoHeight)   // [UI-2c]
            val st = pendingStart
            pendingStart = 0
            if (st > 0 && getSharedPreferences("castv", MODE_PRIVATE).getBoolean("resume_ask", false)) {
                askResume(st)   // [CONFIRMAR-1] no arranca hasta que se elija
            } else {
                if (st > 0) video.seekTo(st * 1000)
                video.start()
                updatePlayIcon()
                podRestoreSpeed()   // [PODCASTS-1d]
            }
        }
        video.setOnCompletionListener {
            podUrl?.let { if (!Store.incognito) PodResume.markDone(this, it) }   // [PODCASTS-1d] episodio escuchado
            items[index].let { if (it.id != 0L && !Store.incognito) { Store.markSeen(it, true); Store.doneWatchLater(it) } }   // [VISTO-1] [VER-DESPUES-1]
            Store.clearResume(items[index])
            if (sleepEnd) {   // [GESTO-2] "al terminar este video"
                sleepEnd = false
                toast("😴 Temporizador: reproducción detenida")
                finish()
                return@setOnCompletionListener
            }
            if (zapList.size < 2 && index + 1 < items.size) playAt(index + 1, saveCurrent = false) else finish()   // [ZAP-2] con canales no se pasa solo al siguiente
        }
        video.setOnErrorListener { _, _, _ ->
            items.getOrNull(index)?.let { if (it.id == 0L) Store.markChFail(it.uriString) }   // [FUENTES-1] el canal falló
            if (zapList.size > 1) {   // [ZAP-2] se queda en el canal roto para elegir otro con ⏮ ⏭
                toast("No se pudo reproducir: ${items[index].name}. Prueba otro canal con ⏮ ⏭")
                return@setOnErrorListener true
            }
            toast("No se pudo reproducir: ${items[index].name}")
            if (index + 1 < items.size) playAt(index + 1, saveCurrent = false) else finish()
            true
        }
        playAt(index, startAt = pendingStart, saveCurrent = false)
        handler.post(tick)
    }

    // ------------------------------------------------------------ Gestos

    /** [GESTO-2] Con zoom la vista del video es más grande que la pantalla: los gestos se miden sobre la pantalla. */
    private fun gw(): Float = if (video.zoom > 1f) (video.parent as View).width.toFloat() else video.width.toFloat()
    private fun gh(): Float = if (video.zoom > 1f) (video.parent as View).height.toFloat() else video.height.toFloat()

    private fun inEdge(x: Float, y: Float): Boolean {
        val m = dp(32)   // márgenes seguros: evita toques accidentales y gestos del sistema
        return x < m || y < m || x > gw() - m || y > gh() - m
    }

    private fun showHud(text: String) {
        hud.text = text
        hud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHud)
        handler.postDelayed(hideHud, 800)
    }

    private fun currentBrightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0f) return b
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
        } catch (e: Exception) { 0.5f }
    }

    /** [GESTO-1] Segundos que salta el doble toque lateral (Ajustes › Vídeo); por defecto 10. */
    private fun dtapSec(): Int = getSharedPreferences("castv", MODE_PRIVATE).getInt("dtap_sec", 10).let { if (it in 5..30) it else 10 }

    /** [GESTOS-AJ-1] Gesto activado en Ajustes › Vídeo (todos vienen activados). [GESTOS-16] El interruptor general `g_all` apaga todos a la vez. */
    private fun gOn(key: String): Boolean {
        val sp = getSharedPreferences("castv", MODE_PRIVATE)
        return sp.getBoolean("g_all", true) && sp.getBoolean(key, true)
    }

    /** [GESTOS-AJ-1] Salto de los botones −N / +N; sin elegir, igual que el doble toque. */
    private fun btnSec(): Int =
        getSharedPreferences("castv", MODE_PRIVATE).getInt("btn_sec", 0).let { if (it in 5..30) it else dtapSec() }

    /** [GESTOS-AJ-1] Velocidad al mantener pulsado: 1.5x, 2x o 3x (por defecto 2x). */
    private val fastVals = floatArrayOf(1.5f, 2f, 3f)
    private val fastLabels = arrayOf("1.5x", "2x", "3x")
    private fun fastIdx(): Int = getSharedPreferences("castv", MODE_PRIVATE).getInt("fast_i", 1).coerceIn(0, 2)

    // [SPEED-1] Velocidad elegida en Herramientas (por video: vuelve a 1x al cambiar de video; no se guarda).
    private val speedVals = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val speedLabels = arrayOf("0.5×", "0.75×", "1× (normal)", "1.25×", "1.5×", "2×")
    private var curSpeed = 1f

    private fun speedText(): String = (if (curSpeed == 1f) "1" else curSpeed.toString().trimEnd('0').trimEnd('.')) + "×"

    /** [SPEED-1] Aplica la velocidad; si el video estaba en pausa lo deja en pausa (algunos teléfonos lo arrancan solos). */
    private fun applySpeed(sp: Float) {
        val dur = try { video.duration } catch (e: Exception) { -1 }
        if (dur <= 0) { toast("No disponible en canales en vivo"); return }
        val mp = mpRef ?: return
        val playing = try { video.isPlaying } catch (e: Exception) { false }
        try {
            curSpeed = sp
            podSpeedTouched = true   // [PODCASTS-1d]
            if (!fastOn) mp.playbackParams = PlaybackParams().setSpeed(sp)
            if (!playing) video.pause()
            showHud("⏩ Velocidad: " + speedText())
        } catch (e: Exception) { toast("Este teléfono no permite cambiar la velocidad") }
    }

    private fun showSpeedDialog() {
        val cur = speedVals.indexOfFirst { it == curSpeed }.let { if (it < 0) 2 else it }   // [SPEED-1b] FloatArray no tiene indexOf
        Hojas.una(this, "⏩ Velocidad del video", speedLabels, cur) { which ->
                applySpeed(speedVals[which])
            }
    }

    private fun seekBy(sec: Int) {
        val dur = try { video.duration } catch (e: Exception) { -1 }
        if (dur <= 0) return   // canal en vivo: no se puede adelantar
        val pos = try { video.currentPosition } catch (e: Exception) { return }
        video.seekTo((pos + sec * 1000).coerceIn(0, maxOf(dur - 500, 0)))
        showHud(if (sec > 0) "⏩ +$sec s" else "⏪ −${-sec} s")
    }

    /** [GESTO-2] Mensaje que se queda mientras el dedo sigue pulsado. */
    private fun showHudHold(text: String) {
        hud.text = text
        hud.visibility = View.VISIBLE
        handler.removeCallbacks(hideHud)
    }

    /** [GESTO-2] Velocidad 2x. Solo se activa con el video sonando (en pausa algunos teléfonos lo arrancan solo). */
    private fun setFast(on: Boolean) {
        val mp = mpRef ?: return
        val playing = try { video.isPlaying } catch (e: Exception) { false }
        if (on && !playing) return
        if (!on && !fastOn) return
        try {
            mp.playbackParams = PlaybackParams().setSpeed(if (on) fastVals[fastIdx()] else curSpeed)   // [SPEED-1] al soltar vuelve a la velocidad elegida
            if (!on && !playing) video.pause()
            fastOn = on
        } catch (e: Exception) { }
    }

    /** [GESTO-2] Al levantar el dedo: aplica el avance, guarda el brillo o vuelve a 1x. */
    private fun endGesture(up: Boolean) {
        when (gMode) {
            3 -> {
                if (up) {
                    video.seekTo(gSeekTo)
                    showHud(fmt(gSeekTo))
                } else {
                    hud.visibility = View.GONE
                }
            }
            1 -> {
                val p = getSharedPreferences("castv", MODE_PRIVATE)
                if (p.getBoolean("video_bright_on", true)) p.edit().putFloat("video_bright", gBright).apply()
            }
            4 -> {
                setFast(false)
                showHud("▶ 1x")
            }
            5 -> {   // [ZAP-3] al levantar el dedo se cambia de canal
                if (up && gZapDir != 0 && !locked) stepOrZap(gZapDir) else hud.visibility = View.GONE
                gZapDir = 0
            }
        }
        gMode = 0
    }

    private fun setupGestures(root: FrameLayout) {
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        hud = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = Tipo.PANTALLA
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                setColor(0xAA000000.toInt())
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(
            hud,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        gesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean {
                gMode = 0
                gDownX = e.x
                gDownY = e.y
                return true
            }

            // El VideoView ya no recibe el toque: mostrar/ocultar controles se hace aquí
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (locked) {   // [UI-2a] solo muestra el 🔓 unos segundos
                    lockBtn.visibility = View.VISIBLE
                    handler.removeCallbacks(hideLockBtn)
                    handler.postDelayed(hideLockBtn, 2500)
                    return true
                }
                if (controlsShowing()) hideControls() else showControls()   // [UI-2b]
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (locked) return true   // [UI-2a]
                if (!gOn("g_dtap")) return onSingleTapConfirmed(e)   // [GESTOS-AJ-1] sin doble toque: dos toques = uno
                if (inEdge(e.x, e.y)) return false
                val w = gw()
                if (e.x < w / 3f) seekBy(-dtapSec())
                else if (e.x > w * 2f / 3f) seekBy(dtapSec())
                else {   // [GESTO-2] centro: pausar / reanudar
                    togglePlay()
                    showHud(if (video.isPlaying) "▶ Continuar" else "⏸ Pausa")
                }
                return true
            }

            // [GESTO-2] mantener pulsado: velocidad 2x hasta soltar
            override fun onLongPress(e: MotionEvent) {
                if (locked || gMode != 0 || inEdge(e.x, e.y) || !gOn("g_hold")) return   // [GESTOS-AJ-1]
                val d = try { video.duration } catch (ex: Exception) { -1 }
                if (d <= 0) return   // canal en vivo
                setFast(true)
                if (fastOn) {
                    gMode = 4
                    showHudHold("⏩ " + fastLabels[fastIdx()])
                }
            }

            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (locked) return true   // [UI-2a]
                if (gMode == -1 || gMode == 4) return true   // [GESTO-2] 4 = mantener pulsado
                val h = gh()
                val w = gw()
                if (h <= 0f || w <= 0f) return true
                if (gMode == 0) {
                    if (inEdge(gDownX, gDownY)) { gMode = -1; return true }
                    val tx = e2.x - gDownX
                    val ty = e2.y - gDownY
                    if (abs(tx) < dp(12) && abs(ty) < dp(12)) return true   // aún no se decide
                    if (abs(ty) <= abs(tx)) {   // [GESTO-2] deslizar horizontal: adelantar / retroceder
                        val d = try { video.duration } catch (ex: Exception) { -1 }
                        if (d <= 0 || !gOn("g_seek")) { gMode = -1; return true }   // canal en vivo / [GESTOS-AJ-1] desactivado
                        gMode = 3
                        gSeekStart = try { video.currentPosition } catch (ex: Exception) { 0 }
                        gSeekTo = gSeekStart
                    } else if (zapList.size > 1 && gOn("g_zap") && gDownX >= w / 3f && gDownX <= w * 2f / 3f) {
                        gMode = 5   // [ZAP-3] franja central con canales: deslizar arriba = siguiente, abajo = anterior
                        gZapDir = 0
                    } else if (gDownX >= w / 2f) {
                        if (!gOn("g_bright")) { gMode = -1; return true }   // [GESTOS-AJ-1]
                        gMode = 1
                        gBright = currentBrightness()
                    } else {
                        if (!gOn("g_vol")) { gMode = -1; return true }   // [GESTOS-AJ-1]
                        gMode = 2
                        gVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    }
                }
                if (gMode == 3) {   // [GESTO-2] la pantalla completa equivale a 90 segundos
                    val d = try { video.duration } catch (ex: Exception) { -1 }
                    gSeekTo = (gSeekStart + ((e2.x - gDownX) / w * 90000f).toInt()).coerceIn(0, maxOf(d - 500, 0))
                    val diff = (gSeekTo - gSeekStart) / 1000
                    showHud((if (diff >= 0) "⏩ +$diff s" else "⏪ −${-diff} s") + "\n" + fmt(gSeekTo))
                    return true
                }
                if (gMode == 5) {   // [ZAP-3] hace falta recorrer 70 dp para que cuente
                    val up = gDownY - e2.y
                    gZapDir = if (up > dp(70)) 1 else if (up < -dp(70)) -1 else 0
                    showHud(when (gZapDir) { 1 -> "⏭ Canal siguiente"; -1 -> "⏮ Canal anterior"; else -> "↕ Cambiar de canal" })
                    return true
                }
                val frac = dy / (h * 0.8f)   // dy > 0: el dedo sube
                if (gMode == 1) {
                    gBright = (gBright + frac).coerceIn(0.01f, 1f)
                    val lp = window.attributes
                    lp.screenBrightness = gBright
                    window.attributes = lp
                    showHud("☀ ${(gBright * 100).toInt()} %")
                } else {
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    gVol = (gVol + frac * max).coerceIn(0f, max.toFloat())
                    val v = Math.round(gVol)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
                    showHud((if (v == 0) "🔇 " else "🔊 ") + "$v/$max")
                }
                return true
            }
        })
        // [GESTO-2] pellizco = zoom (se suma a los modos del 🖼); sin "zoom rápido" para no chocar con el doble toque
        scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                if (locked || !gOn("g_pinch")) return true   // [GESTOS-AJ-1]
                video.zoom = (video.zoom * d.scaleFactor).coerceIn(1f, 4f)
                video.requestLayout()
                showHud("🔍 " + String.format(Locale.US, "%.1f", video.zoom) + "x")
                return true
            }

            override fun onScaleEnd(d: ScaleGestureDetector) {
                if (video.zoom < 1.05f) {
                    video.zoom = 1f
                    video.requestLayout()
                }
            }
        })
        scale.isQuickScaleEnabled = false
        video.setOnTouchListener { _, ev ->
            // con zoom, las coordenadas se pasan a las de la pantalla (la vista es más grande que ella)
            if (video.zoom > 1f) ev.offsetLocation(video.left.toFloat(), video.top.toFloat())
            when (ev.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN -> { endGesture(false); gMode = -1 }   // segundo dedo: pellizco
                MotionEvent.ACTION_UP -> endGesture(true)
                MotionEvent.ACTION_CANCEL -> endGesture(false)
            }
            scale.onTouchEvent(ev)
            gesture.onTouchEvent(ev)
            true
        }
    }

    // ------------------------------------------------------------ [UI-2b] Barra de control propia

    private fun accent(): Int {
        return Themes.accentNow(this)   // [TEMAS-8a-2] hex exacto si lo hay
    }

    private fun fmt(ms: Int): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val ss = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, ss)
        else String.format(Locale.US, "%d:%02d", m, ss)
    }

    private fun controlsShowing(): Boolean = ::bottomBar.isInitialized && bottomBar.visibility == View.VISIBLE

    private fun keepControls() {
        hideAt = SystemClock.uptimeMillis() + hideControlsMs
    }

    private fun showControls() {
        if (locked) return
        backSkip.text = "−${btnSec()}"   // [GESTOS-AJ-1]
        fwdSkip.text = "+${btnSec()}"
        bottomBar.visibility = View.VISIBLE
        topBar.visibility = View.VISIBLE
        val radio = Radio.stationUrl(this, items[index].uriString, items[index].name)   // [CANCION-20b]
        songChip?.visibility = if (radio != null) View.VISIBLE else View.GONE
        keepControls()
        updateProgress()
        updatePlayIcon()
        moveSubtitles(up = true)
    }

    private fun hideControls() {
        bottomBar.visibility = View.GONE
        topBar.visibility = View.GONE
        moveSubtitles(up = false)
    }

    /** Sube los subtítulos mientras se ve la barra, para que no queden tapados. */
    private fun moveSubtitles(up: Boolean) {
        val lp = subText.layoutParams as FrameLayout.LayoutParams
        lp.bottomMargin = (if (up) dp(140) else dp(72)) + insetB   // [INSETS-1]
        subText.layoutParams = lp
    }

    // ------------------------------------------------------------ [FOCO-1] Foco de audio

    @Suppress("DEPRECATION")
    private fun focusRequest() {
        pausedByFocus = false
        try {
            (getSystemService(AUDIO_SERVICE) as AudioManager)
                .requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        } catch (e: Exception) { }
    }

    @Suppress("DEPRECATION")
    private fun focusAbandon() {
        pausedByFocus = false
        try { (getSystemService(AUDIO_SERVICE) as AudioManager).abandonAudioFocus(focusListener) } catch (e: Exception) { }
    }

    private fun onFocusChange(change: Int) {
        if (!::video.isInitialized) return
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {   // otra app de música o video: pausa y no reanuda sola
                resumeOnReturn = false
                pausedByFocus = false
                try { if (video.isPlaying) video.pause() } catch (e: Exception) { }
                updatePlayIcon()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {   // llamada, alarma: pausa y reanuda al volver el foco
                try { if (video.isPlaying) { pausedByFocus = true; video.pause() } } catch (e: Exception) { }
                updatePlayIcon()
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedByFocus) {
                    pausedByFocus = false
                    try { video.start() } catch (e: Exception) { }
                    updatePlayIcon()
                }
            }
        }
    }

    /** [LIMITE-1] Pausa sin alternar: la llama el límite de tiempo. */
    internal fun pausaPorLimite() {
        if (!::video.isInitialized) return
        resumeOnReturn = false
        try { if (video.isPlaying) { video.pause(); focusAbandon(); updatePlayIcon() } } catch (e: Exception) { DebugLog.err("LIMITE", e) }
    }

    private fun togglePlay() {
        cancelSleepFade()   // [FUNDIDO-1]
        pausedByFocus = false   // [FOCO-1] si pausa o reanuda a mano, el foco ya no decide
        if (video.isPlaying) { video.pause(); focusAbandon() } else video.start()
        updatePlayIcon()
        keepControls()
    }

    private fun updatePlayIcon() {
        if (!::playBtn.isInitialized) return
        playBtn.setImageResource(if (video.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_w)
    }

    private fun updateProgress() {
        val dur = try { video.duration } catch (e: Exception) { -1 }
        val pos = try { video.currentPosition } catch (e: Exception) { 0 }
        setLiveUi(dur <= 0 && items.getOrNull(index)?.id == 0L)   // [VIVO-1] canal o enlace en vivo: sin tiempo, barra ni −10/+10
        if (dur > 0) {
            seek.isEnabled = true
            if (!dragging) {
                seek.progress = (pos.toLong() * 1000 / dur).toInt()
                tvPos.text = fmt(pos)
            }
            tvDur.text = fmt(dur)
        } else {   // canal en vivo: sin barra de avance
            seek.isEnabled = false
            seek.progress = 0
            tvPos.text = fmt(pos)
            tvDur.text = if (seek.visibility == View.GONE) "● EN VIVO" else "EN VIVO"   // [VIVO-1]
        }
    }

    /** [VIVO-1] En vivo se esconden el tiempo, la barra y −10/+10; con video normal vuelven. */
    private fun setLiveUi(live: Boolean) {
        if (!::seek.isInitialized || !::tvPos.isInitialized || !::backSkip.isInitialized || !::fwdSkip.isInitialized) return
        val v = if (live) View.GONE else View.VISIBLE
        if (seek.visibility == v) return
        seek.visibility = v
        tvPos.visibility = v
        backSkip.visibility = v
        fwdSkip.visibility = v
    }

    private fun skipBtn(onClick: () -> Unit): TextView = TextView(this).apply {
        setTextColor(Color.WHITE)
        textSize = Tipo.FILA
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(10), dp(14), dp(10))
        minHeight = dp(48)   // [VISUAL-3]
        minWidth = dp(48)
        setOnClickListener { onClick(); keepControls() }
    }

    private fun iconBtn(res: Int, onClick: () -> Unit): ImageView = ImageView(this).apply {
        setImageResource(res)
        setColorFilter(Color.WHITE)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setOnClickListener { onClick(); keepControls() }
    }

    private fun buildControls(root: FrameLayout) {
        val acc = accent()
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xCC000000.toInt()))
            isClickable = true   // los toques sobre la barra no pasan al video
            visibility = View.GONE
        }
        // Fila 1: tiempo actual · barra · duración
        val timeRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tvPos = TextView(this).apply { setTextColor(Color.WHITE); textSize = Tipo.SECUNDARIO; text = "0:00" }
        tvDur = TextView(this).apply { setTextColor(Color.WHITE); textSize = Tipo.SECUNDARIO; text = "0:00" }
        seek = SeekBar(this).apply {
            max = 1000
            progressTintList = ColorStateList.valueOf(acc)
            thumbTintList = ColorStateList.valueOf(acc)
            progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val dur = try { video.duration } catch (e: Exception) { -1 }
                    if (dur > 0) tvPos.text = fmt((dur.toLong() * p / 1000).toInt())
                    if (dur > 0) thumbMove(dur.toLong() * p / 1000L)   // [SEEK-1]
                    keepControls()
                }
                override fun onStartTrackingTouch(sb: SeekBar) { dragging = true; thumbStart() }
                override fun onStopTrackingTouch(sb: SeekBar) {
                    dragging = false
                    thumbStop()   // [SEEK-1]
                    val dur = try { video.duration } catch (e: Exception) { -1 }
                    if (dur > 0) video.seekTo((dur.toLong() * sb.progress / 1000).toInt())
                    keepControls()
                }
            })
        }
        timeRow.addView(tvPos)
        timeRow.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(8); rightMargin = dp(8)
        })
        timeRow.addView(tvDur)
        bottomBar.addView(timeRow)

        // Fila 2: anterior · −N · play/pausa · +N · siguiente
        val btnRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val sf = CastvSofa.scale(this)   // [SOFA-1] «Botones grandes»: anterior, play, siguiente y ↩ más grandes
        btnRow.addView(iconBtn(R.drawable.ic_prev) { stepOrZap(-1) }, LinearLayout.LayoutParams(dp((48 * sf).toInt()), dp((48 * sf).toInt())))
        backSkip = skipBtn { seekBy(-btnSec()) }   // [GESTOS-AJ-1]
        btnRow.addView(backSkip)
        playBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_play_w)
            setColorFilter(Color.WHITE)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(acc) }
            setOnClickListener { togglePlay() }
        }
        btnRow.addView(playBtn, LinearLayout.LayoutParams(dp((56 * sf).toInt()), dp((56 * sf).toInt())).apply {
            leftMargin = dp(8); rightMargin = dp(8)
        })
        fwdSkip = skipBtn { seekBy(btnSec()) }   // [GESTOS-AJ-1]
        btnRow.addView(fwdSkip)
        btnRow.addView(iconBtn(R.drawable.ic_next) { stepOrZap(+1) }, LinearLayout.LayoutParams(dp((48 * sf).toInt()), dp((48 * sf).toInt())))
        backBtn = TextView(this).apply {   // [ANTERIOR-2] vuelve al canal de antes; pulsarlo otra vez regresa al de ahora
            text = "↩"
            textSize = Tipo.GRANDE
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener { backToPrevChannel(); keepControls() }
        }
        btnRow.addView(backBtn, LinearLayout.LayoutParams(dp((48 * sf).toInt()), dp((48 * sf).toInt())))   // [VISUAL-3] 40 a 48 dp
        bottomBar.addView(btnRow)

        root.addView(bottomBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        // [SEEK-1] miniatura del momento al arrastrar la barra (solo videos del teléfono); sobre la barra, centrada
        val tb = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        val tImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply { setColor(0xFF000000.toInt()); setStroke(dp(1), acc); cornerRadius = dp(6).toFloat() }
        }
        val tLb = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = Tipo.SECUNDARIO
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
            setShadowLayer(6f, 0f, 0f, 0xFF000000.toInt())
        }
        tb.addView(tImg, LinearLayout.LayoutParams(dp(160), dp(90)))
        tb.addView(tLb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(tb, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(170) })
        seekThumbBox = tb
        seekThumb = tImg
        seekThumbLb = tLb
    }

    // ------------------------------------------------------------ [SEEK-1] miniatura al arrastrar la barra

    private var seekThumbBox: LinearLayout? = null
    private var seekThumb: ImageView? = null
    private var seekThumbLb: TextView? = null
    private var thumbUri: Uri? = null
    @Volatile private var thumbGen = 0
    @Volatile private var thumbBusy = false
    @Volatile private var thumbWantMs = -1L

    /** Empieza el arrastre: solo con videos del teléfono (los enlaces y canales en vivo no tienen fotogramas que leer). */
    private fun thumbStart() {
        thumbGen++
        thumbUri = null
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) return
        thumbUri = try { Uri.parse(cur.uriString) } catch (e: Exception) { null }
    }

    /** El dedo está en [ms]: se enseña la hora y se pide el fotograma (un lector en un hilo; si el dedo sigue moviéndose, pide el último). */
    private fun thumbMove(ms: Long) {
        val u = thumbUri ?: return
        seekThumbBox?.visibility = View.VISIBLE
        seekThumbLb?.text = fmt(ms.toInt())
        thumbWantMs = ms
        if (thumbBusy) return
        thumbBusy = true
        val gen = thumbGen
        val app = applicationContext
        Thread {
            val mr = android.media.MediaMetadataRetriever()
            var ready = false
            try {
                mr.setDataSource(app, u)
                ready = true
            } catch (e: Throwable) { }
            try {
                while (ready && gen == thumbGen) {
                    val want = thumbWantMs
                    var bmp: android.graphics.Bitmap? = null
                    try {
                        bmp = if (Build.VERSION.SDK_INT >= 27) mr.getScaledFrameAtTime(want * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                        else mr.getFrameAtTime(want * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    } catch (e: Throwable) { }
                    val shown = bmp
                    runOnUiThread { if (gen == thumbGen && shown != null) seekThumb?.setImageBitmap(shown) }
                    if (thumbWantMs == want) break   // el dedo se quedó quieto: ya está el último
                }
            } catch (e: Throwable) { }
            try { mr.release() } catch (e: Exception) { }
            thumbBusy = false
        }.start()
    }

    /** Soltó la barra: se esconde la miniatura. */
    private fun thumbStop() {
        thumbGen++
        thumbUri = null
        seekThumbBox?.visibility = View.GONE
        seekThumb?.setImageDrawable(null)
    }

    // Teclas multimedia (audífonos, teclado): el VideoView solo las atendía con MediaController
    /** [MANDO-BT-1] Mando de juegos. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        Mando.key(event, { if (!locked) togglePlay() }, { d: Int -> if (!locked) stepOrZap(d) }, ::mandoVolume) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Mando.motion(ev, ::mandoVolume) || super.dispatchGenericMotionEvent(ev)

    private fun mandoVolume(dir: Int) { if (!locked) Mando.phoneVolume(this, dir) }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_SPACE -> {
                if (!locked) togglePlay()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (!locked && !video.isPlaying) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (!locked && video.isPlaying) togglePlay(); return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (zapList.size > 1) { if (!locked) stepOrZap(+1); return true } }   // [ZAP-2]
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (zapList.size > 1) { if (!locked) stepOrZap(-1); return true } }   // [ZAP-2]
        }
        return super.onKeyDown(keyCode, event)
    }

    // ------------------------------------------------------------ [UI-2a] Bloqueo y giro

    private fun lock() {
        locked = true
        hideControls()
        hud.visibility = View.GONE
        backLock.isEnabled = true
        toast("🔒 Controles bloqueados · toca la pantalla para ver 🔓")
    }

    private fun unlock() {
        locked = false
        handler.removeCallbacks(hideLockBtn)
        lockBtn.visibility = View.GONE
        backLock.isEnabled = false
        toast("🔓 Controles desbloqueados")
        showControls()
    }

    /** [GIRO-1] Un toque pasa a la otra orientación (horizontal ↔ vertical); mantener pulsado vuelve al giro automático. */
    private fun rotate() {
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (land) {
            rotMode = 2
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            toast("↕ Vertical")
        } else {
            rotMode = 1
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            toast("↔ Horizontal")
        }
    }

    // ------------------------------------------------------------ [GESTO-2] Temporizador de apagado

    private fun sleepLeftMin(): Long =
        ((sleepAt - SystemClock.uptimeMillis() + 59_999L) / 60_000L).coerceAtLeast(1L)

    private fun showSleepMenu() {
        val labels = arrayOf(
            "Desactivado", "En 15 minutos", "En 30 minutos", "En 45 minutos", "En 60 minutos",
            "Al terminar este video")
        val cur = if (sleepEnd) 5 else if (sleepAt > 0L) -1 else 0
        Hojas.una(this, if (sleepAt > 0L) "Se detiene en ${sleepLeftMin()} min" else "Temporizador de apagado", labels, cur) { which ->
                setSleep(which)
            }
    }

    private fun setSleep(which: Int) {
        cancelSleepFade()   // [FUNDIDO-1]
        sleepEnd = false
        sleepAt = 0L
        when (which) {
            0 -> toast("😴 Temporizador desactivado")
            5 -> {
                sleepEnd = true
                toast("😴 Se detendrá al terminar este video")
            }
            else -> {
                val min = which * 15
                sleepAt = SystemClock.uptimeMillis() + min * 60_000L
                toast("😴 Se detendrá en $min minutos")
            }
        }
        updateSleepChip()
        keepControls()
    }

    private fun updateSleepChip() {
        if (!::sleepChip.isInitialized) return
        val t = when {
            sleepEnd -> "😴 fin"
            sleepAt > 0L -> "😴 ${sleepLeftMin()}m"
            else -> "😴"
        }
        if (sleepChip.text.toString() != t) sleepChip.text = t
    }

    /** [FUNDIDO-1] Se cumplió el tiempo: ~10 s bajando el volumen y luego se cierra el video (si no suena nada, se cierra ya). */
    private fun startSleepFade() {
        sleepAt = 0L
        sleepEnd = false
        if (mpRef == null || !video.isPlaying) { sleepNow(); return }
        fadeStartAt = SystemClock.uptimeMillis()
        toast("😴 Temporizador: bajando el volumen…")
        updateSleepChip()
    }

    /** Un paso del fundido (cada 250 ms). true = terminó y se cerró el video. */
    private fun sleepFadeStep(now: Long): Boolean {
        val f = 1f - (now - fadeStartAt) / 10_000f
        if (f <= 0f) { sleepNow(); return true }
        try { mpRef?.setVolume(f, f) } catch (e: Exception) { }
        return false
    }

    /** Cancela el fundido y devuelve el volumen (pausar o reanudar a mano, nuevo temporizador). */
    private fun cancelSleepFade() {
        if (fadeStartAt == 0L) return
        fadeStartAt = 0L
        try { mpRef?.setVolume(1f, 1f) } catch (e: Exception) { }
    }

    /** Se acabó el tiempo: se cierra el video (onPause guarda el punto de reanudación). */
    private fun sleepNow() {
        fadeStartAt = 0L
        sleepAt = 0L
        sleepEnd = false
        toast("😴 Temporizador: reproducción detenida")
        finish()
    }

    // ------------------------------------------------------------ [UI-2c] Tamaño de pantalla

    /** [INTERFAZ-1c] Se elige en un panel; Atrás o tocar fuera vuelve al menú ⋯. */
    private fun pickSize() {
        val names = arrayOf("Ajustar", "Llenar (recorta los bordes)", "Estirar", "16:9", "4:3")
        Hojas.choice(this, "Tamaño de imagen", names, sizeMode, onCancel = { if (!isFinishing) showMoreMenu() }) { i ->
            sizeMode = i
            video.sizeMode = i
            video.requestLayout()
            toast("🖼 " + names[i])
            keepControls()
        }
    }

    /** VideoView que además puede llenar, estirar o forzar una proporción. Modo 0 = comportamiento de siempre. */
    private class SizedVideoView(ctx: android.content.Context) : VideoView(ctx) {
        var sizeMode = 0
        var zoom = 1f   // [GESTO-2] pellizco; se suma al modo de tamaño
        var onStartHook: (() -> Unit)? = null   // [FOCO-1] se llama antes de cada start()
        private var vw = 0
        private var vh = 0

        fun setVideoDims(w: Int, h: Int) {
            vw = w; vh = h
            requestLayout()
        }

        override fun start() {   // [FOCO-1]
            try { onStartHook?.invoke() } catch (e: Exception) { }
            super.start()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if ((sizeMode == 0 && zoom == 1f) || vw <= 0 || vh <= 0) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                return
            }
            val pw = View.MeasureSpec.getSize(widthMeasureSpec)
            val ph = View.MeasureSpec.getSize(heightMeasureSpec)
            var w = pw
            var h = ph
            when (sizeMode) {
                0 -> {   // ajustar (solo se llega aquí con zoom)
                    val sc = minOf(pw.toFloat() / vw, ph.toFloat() / vh)
                    w = (vw * sc).toInt()
                    h = (vh * sc).toInt()
                }
                1 -> {   // llenar: escala hasta cubrir todo y recorta lo que sobre
                    val sc = maxOf(pw.toFloat() / vw, ph.toFloat() / vh)
                    w = (vw * sc).toInt()
                    h = (vh * sc).toInt()
                }
                3, 4 -> {   // proporción fija dentro de la pantalla
                    val ar = if (sizeMode == 3) 16f / 9f else 4f / 3f
                    if (pw.toFloat() / ph > ar) { h = ph; w = (ph * ar).toInt() } else { w = pw; h = (pw / ar).toInt() }
                }
            }
            if (zoom != 1f) {   // [GESTO-2]
                w = (w * zoom).toInt()
                h = (h * zoom).toInt()
            }
            setMeasuredDimension(w, h)
        }
    }

    private fun chip(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(11), dp(8), dp(11))   // [SALTO-1] compactos de ancho; [BOTONES-2] más altos (~44 dp) para dedo
        minWidth = dp(48)   // [BOTONES-2] [VISUAL-3] 48 dp
        minHeight = dp(48)
        background = GradientDrawable().apply {
            setColor(0x99000000.toInt())   // [BOTONES-2] fondo oscuro: se lee sobre videos claros (antes blanco translúcido)
            setStroke(dp(1), 0x44FFFFFF)
            cornerRadius = dp(20).toFloat()
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(4)
        }
    }

    private fun uriFor(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)

    // ------------------------------------------------------------ Reproducción

    // ------------------------------------------------------------ [ZAP-2] ⏮ ⏭ entre canales

    /** Canales de la lista desde la que se abrió este canal (vacía si es un video o un enlace suelto). */
    private var zapList: List<M3uChannel> = emptyList()
    private var prevIdx = -1                  // [ANTERIOR-2] posición del canal que sonaba antes del actual
    private var backBtn: TextView? = null     // [ANTERIOR-2] «↩» (solo se ve con una lista de canales y un canal anterior)

    // ------------------------------------------------------------ [BARRA-1] menú ⋯

    /** Agrupa los botones menos usados de la barra para que el título del canal se lea completo. */
    private fun showMoreMenu() {
        val sl = if (::sleepChip.isInitialized) sleepChip.text.toString().removePrefix("😴").trim() else ""
        val ic = this   // [ICONOS-3]
        val labels = arrayListOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_lock, "Bloquear controles"),
            CastvIcons.item(ic, R.drawable.ic_vp_aspect, "Tamaño de imagen"),
            if (sl.isEmpty()) CastvIcons.item(ic, R.drawable.ic_vp_sleep, "Temporizador de apagado") else CastvIcons.item(ic, R.drawable.ic_vp_sleep, "Temporizador · $sl"),
            CastvIcons.item(ic, R.drawable.ic_vp_build, "Herramientas"),
            CastvIcons.item(ic, R.drawable.ic_vp_subs, "Subtítulos"))
        // [MENUS-2] Convertir a MP3, Cortar, Dividir, Reducir y Quitar audio (solo videos del teléfono) pasan a un submenú «Editar este video…»
        val editIdx = if (items.getOrNull(index)?.let { it.id != 0L } == true) labels.size else -1
        if (editIdx >= 0) labels.add(CastvIcons.item(ic, R.drawable.ic_tl_cut, "Editar este video…"))   // [PULIDO-VIDEO-1]
        val ch = currentChannel()   // [EPG-1] solo si la guía tiene este canal
        if (ch != null && Epg.nowNext(ch) != null) labels.add(CastvIcons.item(ic, R.drawable.ic_event, "Guía: ahora y lo que sigue"))
        val saltoIdx = if (editIdx >= 0) labels.size else -1   // [SALTAR-39a]
        if (saltoIdx >= 0) labels.add(CastvIcons.item(ic, R.drawable.ic_vp_build, "Saltar intro o anuncios…"))
        val fichaIdx = if (editIdx >= 0) labels.size else -1   // [CINE-44a]
        if (fichaIdx >= 0) labels.add(CastvIcons.item(ic, R.drawable.ic_vp_subs, "Ficha de cine y series…"))
        val buscaIdx = if (editIdx >= 0) labels.size else -1   // [BUSCA-45]
        if (buscaIdx >= 0) labels.add(CastvIcons.item(ic, R.drawable.ic_vp_subs, "Buscar en lo que se dice…"))
        Hojas.filas(this, "", labels) { which ->   // [INTERFAZ-1i] hoja inferior
                when (which) {
                    0 -> lock()
                    1 -> pickSize()
                    2 -> showSleepMenu()
                    3 -> showToolsMenu()
                    4 -> showSubtitleMenu()
                    else -> if (which == buscaIdx) buscarDicho() else if (which == fichaIdx) CineFicha.abrir(this, items[index].name) else if (which == saltoIdx) saltoMenu() else if (which == editIdx) showEditMenu() else showGuideNow()   // [MENUS-2] / [EPG-1]
                }
        }
        keepControls()
    }

    /** [MENUS-2] Submenú del ⋯: las herramientas que crean un archivo nuevo a partir de este video (el video no se toca). */
    private fun showEditMenu() {
        val ic = this
        val labels = arrayOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_mp3, "Convertir a MP3"),
            CastvIcons.item(ic, R.drawable.ic_tl_cut, "Cortar audio…"), CastvIcons.item(ic, R.drawable.ic_tl_cut, "Cortar video…"),   // [PULIDO-VIDEO-1] iconos en vez de emojis
            CastvIcons.item(ic, R.drawable.ic_tl_split, "Dividir por tamaño…"), CastvIcons.item(ic, R.drawable.ic_tl_reduce, "Reducir peso…"),
            CastvIcons.item(ic, R.drawable.ic_vol_off, "Quitar audio…"),
            CastvIcons.item(ic, R.drawable.ic_tl_image, "Foto de este momento"),   // [VID-1]
            CastvIcons.item(ic, R.drawable.ic_tl_gif, "Video a GIF…"),   // [VID-2]
            CastvIcons.item(ic, R.drawable.ic_tl_cut, "Clips destacados…"),   // [CLIPS-47a]
            CastvIcons.item(ic, R.drawable.ic_tl_cut, "Recortar a vertical…"))   // [CLIPS-47b]
        Hojas.filas(this, "Editar este video", labels.toList()) { which ->   // [INTERFAZ-1i]
                when (which) {
                    0 -> startMp3()
                    1 -> startCut(false)
                    2 -> startCut(true)
                    3 -> startSplit()
                    4 -> startReduce()
                    5 -> startMute()
                    6 -> startPhoto()   // [VID-1]
                    7 -> startGif()   // [VID-2]
                    8 -> startClips()   // [CLIPS-47a]
                    else -> startVertical()   // [CLIPS-47b]
                }
        }
        keepControls()
    }

    /** [CLIPS-47b] Copia 9:16 del video actual. Se pausa para dejar libres los decodificadores. */
    private fun startVertical() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        try { if (video.isPlaying) video.pause() } catch (e: Exception) { }
        updatePlayIcon()
        RecorteVertical.abrir(this, Uri.parse(cur.uriString), cur.name)
    }

    /** [CLIPS-47a] Momentos fuertes del video actual, para verlos y guardarlos. */
    private fun startClips() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        ClipsDestacados.abrir(this, Uri.parse(cur.uriString), cur.name, { items.getOrNull(index)?.id == cur.id }) { ms ->
            video.seekTo(ms)
            showHud("⏩ " + fmt(ms))
        }
    }

    // ------------------------------------------------------------ [CORTAR-1a] Cortar audio

    /** ✂️ Elige inicio y fin del video actual y guarda ese tramo como MP3 (o, con [asVideo], como .mp4 sin recodificar) en Descargas; el video no se toca. */
    private fun startCut(asVideo: Boolean) {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        val dur = try { video.duration } catch (e: Exception) { -1 }
        CutAudio.pauseHook = {   // [CORTAR-3] «Oír el tramo» pausa antes el video que suena
            pausedByFocus = false
            try { if (video.isPlaying) video.pause() } catch (e: Exception) { }
            updatePlayIcon()
        }
        CutAudio.show(this, Uri.parse(cur.uriString), cur.name, dur.toLong(), asVideo) {
            try { video.currentPosition.toLong() } catch (e: Exception) { 0L }
        }
    }

    /** [DIVIDIR-1] Parte el video actual en trozos que pesen menos de un tope en MB (sin recodificar). */
    private fun startSplit() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        VideoSplit.show(this, Uri.parse(cur.uriString), cur.name)
    }

    /** [QUITAR-AUDIO-1] Guarda una copia del video actual sin sonido (sin recodificar). */
    private fun startMute() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        VideoMute.show(this, Uri.parse(cur.uriString), cur.name)
    }

    /** [VID-1] Guarda en Descargas una foto del cuadro que se ve ahora. */
    private fun startPhoto() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        val pos = try { video.currentPosition.toLong() } catch (e: Exception) { 0L }
        VideoClips.photo(this, Uri.parse(cur.uriString), cur.name, pos)
    }

    /** [VID-2] Hace un GIF corto del video actual, empezando donde va ahora. */
    private fun startGif() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        val pos = try { video.currentPosition.toLong() } catch (e: Exception) { 0L }
        VideoClips.gif(this, Uri.parse(cur.uriString), cur.name, pos)
    }

    /** [REDUCIR-1] Recodifica el video actual para que pese cerca de un objetivo en MB (pierde algo de calidad). */
    private fun startReduce() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        VideoReduce.show(this, Uri.parse(cur.uriString), cur.name)
    }

    // ------------------------------------------------------------ [VIDEO-MP3-1] Convertir a MP3

    @Volatile private var mp3Cancel = false
    private var mp3Dialog: BottomSheetDialog? = null

    /** Convierte el audio del video actual a MP3 y lo guarda en Descargas (la conversión sigue aunque cambies de video). */
    private fun startMp3() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        if (Mp3Converter.running.get()) { toast("Ya hay una conversión en curso"); return }
        val app = applicationContext
        val title = "🎵 Convertir a MP3"
        mp3Cancel = false
        LinkJobNotifier.cancel = false   // [DESCARGA-BG-2]
        // [DESCARGA-BG-2] con las notificaciones permitidas va en segundo plano (notificación con % y Cancelar) y se puede
        // cerrar el reproductor; si Android las tiene apagadas para CASTV, queda el recuadro de siempre (dlg != null)
        var msgTv: TextView? = null
        val dlg: BottomSheetDialog? = if (LinkJobNotifier.enabled(app)) null else {   // [INTERFAZ-1i] hoja que no se cierra sola
            val tv = Hojas.texto(this, "Preparando… No cierres el reproductor.")
            msgTv = tv
            Hojas.panel(this, CastvIcons.emoji(this, title), view = tv, cancelable = false, botones = listOf(   // [ICONOS-14]
                Hojas.Boton("Cancelar", cierra = false) { mp3Cancel = true; tv.text = "Cancelando…" }))
        }
        if (dlg != null) {
            mp3Dialog = dlg
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            toast("En segundo plano: mira la notificación para ver el avance o cancelar")
        }
        val uri = Uri.parse(cur.uriString)
        val name = cur.name
        thread {
            val res = try {
                Mp3Converter.convert(app, uri, name, { pct ->
                    if (dlg == null) LinkJobNotifier.progress(app, title, "Convirtiendo… $pct %", pct)
                    else runOnUiThread { if (!isFinishing && mp3Dialog === dlg) msgTv?.text = "Convirtiendo… $pct %" }
                }, { mp3Cancel || LinkJobNotifier.cancel })
            } catch (e: Throwable) {
                Mp3Converter.Result(false, "Error: ${e.javaClass.simpleName}: ${e.message}")
            }
            Handler(Looper.getMainLooper()).post {
                if (dlg != null) {
                    try { if (mp3Dialog === dlg) dlg.dismiss() } catch (e: Exception) { }
                    if (mp3Dialog === dlg) mp3Dialog = null
                }
                // [DESCARGA-BG-2] con el reproductor a la vista, lo de siempre; si ya se cerró o está en segundo plano, notificación final
                val front = !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                if (dlg == null) {
                    when {
                        res.cancelled -> { LinkJobNotifier.clear(app); castvAviso("Conversión cancelada") }
                        res.ok && front -> { LinkJobNotifier.clear(app); SavedFile.offer(this, "🎵", res.savedAs, res.uri) }
                        res.ok -> LinkJobNotifier.done(app, "🎵 Guardado en Descargas", res.savedAs, res.uri)
                        else -> {
                            LinkJobNotifier.done(app, "🎵 No se pudo completar", res.message, null)
                            castvAviso("No se pudo convertir: " + res.message)
                        }
                    }
                } else when {
                    res.cancelled -> castvAviso("Conversión cancelada")
                    res.ok -> SavedFile.offer(this, "🎵", res.savedAs, res.uri)   // [MP3-ABRIR-1] Abrir / Compartir
                    !isFinishing && !isDestroyed -> Hojas.aviso(this, CastvIcons.emoji(this, "🎵 Convertir a MP3"), "No se pudo convertir: " + res.message, "OK")
                    else -> castvAviso("No se pudo convertir: " + res.message)
                }
            }
        }
    }

    /** [EPG-1] Qué dan ahora y qué viene después en el canal que se ve. */
    private fun showGuideNow() {
        val c = currentChannel() ?: return
        val nn = Epg.nowNext(c)
        if (nn == null) { toast("Sin guía para este canal"); return }
        val sb = StringBuilder()
        nn.first?.let { sb.append("▶ Ahora (").append(Epg.hhmm(it.start)).append("–").append(Epg.hhmm(it.stop)).append(")\n").append(it.title) }
        nn.second?.let {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append("⏭ Después (").append(Epg.hhmm(it.start)).append("–").append(Epg.hhmm(it.stop)).append(")\n").append(it.title)
        }
        // [EPG-AGENDA-1] y lo que sigue después de esos dos (hasta 6 más, una línea cada uno)
        val rest = Epg.upcoming(c, 8).filter { p -> p !== nn.first && p !== nn.second }
        if (rest.isNotEmpty()) {
            sb.append("\n\nMás tarde:")
            for (p in rest) sb.append("\n").append(Epg.hhmm(p.start)).append("  ").append(p.title)
        }
        val gb = ArrayList<Hojas.Boton>()   // [INTERFAZ-1i]
        // [EPG-RECORDA-1] con programas por venir, «⏰ Avisarme» deja elegir uno para que llegue un aviso a su hora
        val nowMs = System.currentTimeMillis()
        val future = (listOfNotNull(nn.second) + rest).filter { it.start > nowMs }
        if (future.isNotEmpty()) gb.add(Hojas.Boton("⏰ Avisarme") { showRemindPicker(c, future) })
        // [REC-4b] «⏺ Grabar»: el programa de ahora (desde ya hasta que acabe) o uno que viene (a su hora)
        val recList = (listOfNotNull(nn.first) + future).filter { it.stop > nowMs }
        if (recList.isNotEmpty()) gb.add(Hojas.Boton("⏺ Grabar") { showRecPicker(c, recList) })
        gb.add(Hojas.Boton("Cerrar"))
        Hojas.panel(this, c.name, sb.toString(), botones = gb)
        keepControls()
    }

    /** [EPG-RECORDA-1] Programas que vienen: al tocar uno se pone el aviso (⏰) o se quita si ya lo tenía. */
    private fun showRemindPicker(c: M3uChannel, progs: List<Epg.Prog>) {
        val labels = progs.map { p ->
            (if (Reminders.has(this, c.url, p.start)) "⏰ " else "      ") + Epg.hhmm(p.start) + "  " + p.title
        }.toTypedArray()
        Hojas.lista(this, "⏰ Avisarme · " + c.name, labels) { which -> remindToggle(c, progs[which]) }
        keepControls()
    }

    /** [REC-4b] Los canales con usuario y clave (Xtream) no se graban (R9). */
    private fun recBlocked(url: String): Boolean {
        val u = url.lowercase()
        return u.startsWith("xtream://") || u.contains("username=") || u.contains("password=") ||
            Regex("/(live|movie|series)/[^/?]+/[^/?]+/\\d+").containsMatchIn(u)
    }

    /** [REC-4b] Programas que se pueden grabar: «▶» el de ahora (graba ya), «⏺» el que ya está programado; tocar uno lo programa, o lo quita si ya lo estaba. */
    private fun showRecPicker(c: M3uChannel, progs: List<Epg.Prog>) {
        if (recBlocked(c.url)) { toast("Este canal no se puede grabar (lleva usuario y clave)"); return }
        val nowMs = System.currentTimeMillis()
        val sched = RecSchedule.find(this, c.url)
        val labels = progs.map { p ->
            val mark = if (p.start <= nowMs) "▶ " else if (sched != null && sched.at == p.start) "⏺ " else "      "
            mark + Epg.hhmm(p.start) + "  " + p.title
        }.toTypedArray()
        Hojas.lista(this, "⏺ Grabar · " + c.name, labels) { which -> recPick(c, progs[which]) }
        keepControls()
    }

    private fun recPick(c: M3uChannel, p: Epg.Prog) {
        val nowMs = System.currentTimeMillis()
        if (p.start <= nowMs) {   // ya está en el aire: graba desde ahora hasta que acabe (más 2 min de margen)
            val left = ((p.stop - nowMs) / 60000L).toInt() + 2
            val err = LiveRecorder.start(applicationContext, c.name, c.url, left)
            toast(if (err == null) "⏺ Grabando «" + p.title + "» hasta las " + Epg.hhmm(p.stop) else err)
            return
        }
        val old = RecSchedule.find(this, c.url)
        if (old != null && old.at == p.start) {
            RecSchedule.cancel(this, old.id)
            toast("Grabación quitada: " + p.title)
            return
        }
        val mins = (((p.stop - p.start) / 60000L).toInt() + 2).coerceIn(1, 480)
        if (RecSchedule.schedule(this, c.url, c.name, p.start, mins)) {
            val warn = if (androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) "" else " (activa las notificaciones de CASTV para ver el avance)"
            toast("⏺ Grabo «" + p.title + "» a las " + Epg.hhmm(p.start) + (if (old != null) " (reemplaza la otra de este canal)" else "") + warn)
        } else toast("No se pudo programar (máx. 10 grabaciones)")
    }

    private fun remindToggle(c: M3uChannel, p: Epg.Prog) {
        if (Reminders.has(this, c.url, p.start)) {
            Reminders.remove(this, c.url, p.start)
            toast("Aviso quitado: " + p.title)
            return
        }
        if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            if (Build.VERSION.SDK_INT >= 33) {
                androidx.core.app.ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 41)
            }
            toast("Activa las notificaciones de CASTV y vuelve a tocar el programa")
            return
        }
        if (Reminders.add(this, c.name, c.url, p.title, p.start)) toast("⏰ Te aviso a las " + Epg.hhmm(p.start) + ": " + p.title)
        else toast("No se pudo programar el aviso")
    }

    // ------------------------------------------------------------ [FAV-REPRO-1] ★ en el reproductor

    /** El canal que se está viendo (null si es un video del teléfono). [FAV-REPRO-2] Si se abrió sin lista (Continuar, Favoritos, Historial…), se arma con su título y enlace, y con logo y grupo si ya estaba en «Continuar». */
    private fun currentChannel(): M3uChannel? {
        if (zapList.isNotEmpty()) return zapList.getOrNull(index)
        val item = items.getOrNull(index) ?: return null
        if (item.id != 0L) return null   // video del teléfono
        val u = item.uriString
        return Store.recentChannels().firstOrNull { it.url == u } ?: M3uChannel(item.name, u, "")
    }

    /** Muestra la ★ solo con canales de lista; llena si ya es favorito. */
    private fun refreshFavChip() {
        if (!::favChip.isInitialized) return
        val c = currentChannel()
        if (c == null) { favChip.visibility = View.GONE; return }
        favChip.visibility = View.VISIBLE
        favChip.text = if (Store.chFavs().contains(c.url)) "★" else "☆"
    }

    private fun toggleChannelFav() {
        val c = currentChannel() ?: return
        val on = Store.toggleChFav(c.url)
        if (on) Store.rememberChFav(c) else Store.forgetChFav(c.url)   // igual que en la lista de canales
        refreshFavChip()
        if (on) StarPop.pop(favChip)   // [ANIM-1]
        toast(if (on) "★ En Favoritos: " + c.name else "☆ Quitado de Favoritos")
    }

    /** [ANTERIOR-2] «↩»: pasa al canal que sonaba antes del actual (playAt anota el anterior, así que otro toque regresa). */
    private fun backToPrevChannel() {
        val p = prevIdx
        if (zapList.size < 2 || p !in items.indices || p == index) return
        playAt(p)
        val c = zapList.getOrNull(index) ?: return
        Store.addLink(c.url, c.name)   // queda en el Historial
        Store.rememberRecentChannel(c)   // y en «Continuar»
        showHud("↩ " + c.name)
    }

    private fun updateBackBtn() {
        backBtn?.visibility = if (zapList.size > 1 && prevIdx in items.indices && prevIdx != index) View.VISIBLE else View.GONE
    }

    /** ⏮ ⏭: con una lista de canales pasan al vecino (dando la vuelta); con videos normales, como siempre. */
    private fun stepOrZap(delta: Int) {
        if (zapList.size < 2) { playAt(index + delta); return }
        playAt(Math.floorMod(index + delta, items.size))
        val c = zapList.getOrNull(index) ?: return
        Store.addLink(c.url, c.name)   // queda en el Historial
        Store.rememberRecentChannel(c)   // y en «Continuar»
        showHud("📺 " + c.name)
    }

    private fun playAt(i: Int, startAt: Int = 0, saveCurrent: Boolean = true) {
        if (i !in items.indices) return
        if (saveCurrent) saveProgress()
        flushWatch(); watchAccMs = 0L; watchLastMs = 0L   // [TIEMPO-1] lo visto va al video que termina
        if (SubtitleGen.running) { aiCancel = true; SubtitleGen.requestCancel() }   // [IA-3] cambia de video
        if (zapList.size > 1 && i != index) prevIdx = index   // [ANTERIOR-2]
        index = i
        updateBackBtn()   // [ANTERIOR-2]
        val it = items[i]
        pendingStart = startAt
        subs = emptyList()
        subsIdioma = null   // [DOBLAJE-1b] otro video: sin doblaje
        doblajeApagar()
        subOffset = 0
        shownCue = null
        subText.visibility = View.GONE
        titleView.text = it.name.substringBeforeLast('.')
        refreshFavChip()   // [FAV-REPRO-1]
        mpRef = null   // [GESTO-2]
        fastOn = false
        curSpeed = 1f   // [SPEED-1]
        abA = -1   // [AB-1]
        abB = -1
        video.setVideoURI(Uri.parse(it.uriString))
        loadSavedSub(it)
        loadChapters(it)   // [CAPITULOS-1]
        saltoLoad(it)   // [SALTAR-39a]
    }

    // ------------------------------------------------------------ [SALTAR-39a] Saltar intro y anuncios

    private var saltos: List<Salto> = emptyList()
    private var saltoInicio = -1
    private var saltoEsIntro = true
    private var saltoActual: Salto? = null
    private var saltoBtn: android.widget.Button? = null

    private fun saltoLoad(m: MediaItem) {
        saltoInicio = -1
        saltos = if (m.id == 0L) emptyList() else Saltos.de(this, m.uriString, m.name)
    }

    private fun saltoTick() {
        val s = if (locked) null else Saltos.en(saltos, curPos())
        saltoActual = s
        if (s == null) {
            saltoBtn?.visibility = View.GONE
            return
        }
        val b = saltoBtn ?: android.widget.Button(this).also { nuevo ->
            val d = resources.displayMetrics.density
            val lp = android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.END)
            lp.setMargins(0, 0, (24 * d).toInt(), (120 * d).toInt())
            addContentView(nuevo, lp)
            nuevo.setOnClickListener { saltoActual?.let { video.seekTo(it.hasta) } }
            saltoBtn = nuevo
        }
        b.text = if (s.intro) "Saltar intro ⏭" else "Saltar anuncio ⏭"
        b.visibility = View.VISIBLE
    }

    private fun saltoMenu() {
        val m = items.getOrNull(index) ?: return
        val pos = curPos()
        val filas = mutableListOf<CharSequence>("Aquí empieza la intro", "Aquí empieza un anuncio", "Borrar marcas de este video y su serie", "Buscar la intro automáticamente")
        if (saltoInicio >= 0 && pos > saltoInicio + 2000) filas.add("Aquí termina (guardar)")
        Hojas.filas(this, "Saltar intro o anuncios", filas) { w ->
            when (w) {
                0, 1 -> {
                    saltoInicio = pos
                    saltoEsIntro = w == 0
                    toast("Inicio marcado. Ve al final y elige «Aquí termina».")
                }
                2 -> {
                    Saltos.borrar(this, m.uriString, m.name)
                    saltoLoad(m)
                }
                3 -> saltoBuscar(m)
                else -> saltoGuardar(m, Salto(saltoInicio, pos, saltoEsIntro))
            }
        }
    }

    private var saltoBuscando = false

    /** [SALTAR-39b] Compara los primeros 8 minutos con otro episodio de la lista y marca la intro en los dos. */
    private fun saltoBuscar(m: MediaItem) {
        if (saltoBuscando) return
        val serie = Saltos.serie(m.name)
        val otro = items.indices.filter { it != index && items[it].id != 0L && serie != null && Saltos.serie(items[it].name) == serie }
            .minByOrNull { kotlin.math.abs(it - index) }?.let { items[it] }
        if (otro == null) {
            toast("Hace falta otro episodio en la lista, con el nombre parecido")
            return
        }
        saltoBuscando = true
        toast("Comparando con «${otro.name}»… puede tardar unos minutos")
        val app = applicationContext
        thread {
            fun huella(v: MediaItem): IntArray {
                val pcm = java.io.File(app.cacheDir, "saltar.pcm")
                try {
                    val res = AudioExtractor.extract(app, Uri.parse(v.uriString), pcm, { }, { false })
                    if (!res.ok) throw java.io.IOException(res.message)
                    val bytes = ByteArray(minOf(pcm.length(), 8L * 60 * 32000).toInt())
                    java.io.DataInputStream(pcm.inputStream()).use { it.readFully(bytes) }
                    val s = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    return HuellaAudio.huella(FloatArray(s.limit()) { s.get(it) / 32768f })
                } finally {
                    pcm.delete()
                }
            }
            val res = try { Result.success(HuellaAudio.comun(huella(m), huella(otro))) } catch (e: Throwable) { Result.failure(e) }
            runOnUiThread {
                saltoBuscando = false
                val t = res.getOrNull()
                if (t == null) {
                    DebugLog.add("SALTAR: sin intro " + (res.exceptionOrNull()?.message ?: ""))
                    toast(if (res.isFailure) "No se pudo leer el audio" else "No encontré una intro repetida")
                } else {
                    Saltos.anotar(app, m.uriString, m.name, Salto(t.desdeA, t.hastaA, true), false)
                    Saltos.anotar(app, otro.uriString, otro.name, Salto(t.desdeB, t.hastaB, true), false)
                    items.getOrNull(index)?.let { saltoLoad(it) }
                    toast("Intro marcada: del segundo ${t.desdeA / 1000} al ${t.hastaA / 1000}")
                }
            }
        }
    }

    private fun saltoGuardar(m: MediaItem, s: Salto) {
        fun guardar(todos: Boolean) {
            Saltos.anotar(this, m.uriString, m.name, s, todos)
            saltoLoad(m)
            toast("Marca guardada")
        }
        val serie = Saltos.serie(m.name)
        if (!s.intro || serie == null) guardar(false)
        else Hojas.filas(this, "¿Dónde saltar esta intro?",
            listOf<CharSequence>("Solo en este video", "En todos los que empiezan por «$serie»")) { guardar(it == 1) }
    }

    // ------------------------------------------------------------ [CAPITULOS-1] Capítulos

    private var chapters: List<Chapter> = emptyList()
    private var chapGen = 0

    /** Lee los capítulos del video en segundo plano (solo videos del teléfono). Si no hay o falla, no cambia nada. */
    private fun loadChapters(m: MediaItem) {
        chapters = emptyList()
        if (m.id == 0L) return
        val gen = ++chapGen
        val u = m.uriString
        thread {
            val list = try { Chapters.read(this, u) } catch (e: Exception) { emptyList() }
            runOnUiThread { if (gen == chapGen && !isFinishing) chapters = list }
        }
    }

    private fun showChapters() {
        val list = chapters
        if (list.isEmpty()) return
        val pos = curPos()
        var cur = 0
        for (i in list.indices) if (list[i].startMs <= pos) cur = i
        val labels = Array(list.size) { i ->
            val c = list[i]
            (if (i == cur) "▶ " else "") + fmt(c.startMs.toInt()) + " · " + c.title.ifBlank { "Capítulo " + (i + 1) }
        }
        Hojas.filas(this, "Capítulos", labels.toList(), seleccion = cur) { which ->   // [PULIDO-VIDEO-1] [INTERFAZ-1i] baja hasta el capítulo actual
            val c = list[which]
            video.seekTo(c.startMs.toInt())
            showHud("⏩ " + fmt(c.startMs.toInt()))
        }
    }

    // ------------------------------------------------------------ [TEMAS-1] Temas y resumen

    private var temasPendiente = false   // true = al terminar de generar y cargar los subtítulos, abrir los temas

    /** Temas y resumen del video, armados con los subtítulos cargados (ver [Temas]). Sin subtítulos, ofrece generarlos con IA. */
    private fun openTemas() {
        if (subs.isEmpty()) {
            val cur = items.getOrNull(index)
            if (cur == null || cur.id == 0L) { toast("Hacen falta subtítulos (.srt o .vtt) para armar los temas"); return }
            Hojas.confirm(this, "Temas y resumen", "Se arman con los subtítulos y este video no tiene. ¿Generarlos con IA? Tarda un rato y se hace en el teléfono.", "Generar") {
                    if (SubtitleGen.running) { toast("Ya hay una generación en curso"); return@confirm }
                    temasPendiente = true
                    startAiSubs()
                }
            return
        }
        val lineas = subs.map { Temas.Linea(it.start.toLong(), it.text) }
        val gen = index
        thread {
            val lista = try { Temas.calcular(lineas) } catch (e: Exception) { emptyList() }
            runOnUiThread { if (!isFinishing && gen == index) mostrarTemas(lista) }
        }
    }

    private fun mostrarTemas(lista: List<Temas.Tema>) {
        if (lista.isEmpty()) {
            Hojas.aviso(this, "Temas y resumen", "No hay texto suficiente para armar temas: hacen falta subtítulos con al menos 5 minutos de voz.", "OK")
            return
        }
        val pos = curPos()
        var cur = 0
        for (i in lista.indices) if (lista[i].startMs <= pos) cur = i
        val labels = lista.mapIndexed { i, t -> (if (i == cur) "▶ " else "") + fmt(t.startMs.toInt()) + " · " + t.titulo }   // [INTERFAZ-1i] el resumen va como detalle de la fila
        val detalles = lista.map { t -> t.resumen.joinToString("\n") { "— " + it } }
        Hojas.filas(this, "Temas y resumen (" + lista.size + ")", labels, detalles = detalles, seleccion = cur) { which ->
            val t = lista[which]
            video.seekTo(t.startMs.toInt())
            showHud("⏩ " + fmt(t.startMs.toInt()))
        }
    }

    // ------------------------------------------------------------ [BUSCA-45] Buscar en lo que se dice

    private var buscarPendiente = ""   // video que espera sus subtítulos para abrir la búsqueda
    private var ultimaBusqueda = ""

    /** Busca una frase en los subtítulos cargados y salta a ese momento. Sin subtítulos, ofrece generarlos con IA. */
    private fun buscarDicho() {
        val cur = items.getOrNull(index) ?: return
        if (subs.isEmpty()) {
            Hojas.confirm(this, "Buscar en lo que se dice", "Se busca en los subtítulos y este video no tiene ninguno cargado. ¿Generarlos con IA? Tarda un rato y se hace en el teléfono.", "Generar") {
                    if (SubtitleGen.running) { toast("Ya hay una generación en curso"); return@confirm }
                    buscarPendiente = cur.uriString
                    startAiSubs()
                }
            return
        }
        val campo = Hojas.campo(this, "Palabra o frase", ultimaBusqueda)
        Hojas.panel(this, "Buscar en lo que se dice", view = Hojas.caja(this, campo), foco = campo, botones = listOf(
            Hojas.Boton("Buscar") { mostrarDicho(campo.text.toString()) },
            Hojas.Boton("Cancelar")))
    }

    private fun mostrarDicho(consulta: String) {
        ultimaBusqueda = consulta.trim()
        val frases = subs
        val hallados = BuscaDicho.buscar(frases.map { it.text }, ultimaBusqueda)
        val otra = listOf(Hojas.Boton("Buscar otra cosa") { buscarDicho() })
        if (hallados.isEmpty()) {
            Hojas.panel(this, "Sin resultados", "No aparece «$ultimaBusqueda» en los subtítulos.", botones = otra)
            return
        }
        val tiempos = hallados.map { maxOf(frases[it.desde].start + subOffset, 0) }
        val labels = hallados.mapIndexed { i, h ->
            fmt(tiempos[i]) + " · " + (h.desde..h.hasta).joinToString(" ") { frases[it].text.replace('\n', ' ') }
        }
        val gen = index
        Hojas.filas(this, "«$ultimaBusqueda» (${hallados.size})", labels, extra = otra) { which ->
            if (gen != index) return@filas
            video.seekTo(tiempos[which])
            showHud("⏩ " + fmt(tiempos[which]))
        }
    }

    private fun saveProgress() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { savePodProgress(); return }   // [Etapa 13-A] los enlaces no guardan punto de reanudación [PODCASTS-1d] salvo los episodios de Podcasts
        if (!::video.isInitialized) return
        val pos = try { video.currentPosition / 1000 } catch (e: Exception) { 0 }
        val dur = if (cur.durationSec > 0) cur.durationSec
                  else try { video.duration / 1000 } catch (e: Exception) { 0 }
        if (dur > 0 && pos >= dur * 9 / 10 && !Store.incognito) { Store.markSeen(cur, true); Store.doneWatchLater(cur) }   // [VISTO-1] casi terminado = visto [VER-DESPUES-1]
        if (dur > 0 && pos >= dur - 10) Store.clearResume(cur)
        else if (pos >= 10) Store.saveResume(cur, pos)
    }

    /** [PODCASTS-1d] Episodio de Podcasts: guarda el punto (o lo marca escuchado) y, si la cambiaste tú, la velocidad. No guarda nada en incógnito. */
    private fun savePodProgress() {
        val u = podUrl ?: return
        if (Store.incognito || !::video.isInitialized) return
        val pos = try { video.currentPosition / 1000 } catch (e: Exception) { 0 }
        val dur = try { video.duration / 1000 } catch (e: Exception) { 0 }
        if (dur > 0 && pos >= dur - 10) PodResume.markDone(this, u)
        else if (pos >= 10) PodResume.savePos(this, u, pos)
        if (podSpeedTouched) PodResume.saveSpeed(this, u, curSpeed)
    }

    /** [PODCASTS-1d] Pone la velocidad guardada del episodio (o la última que elegiste en un podcast), ya con el audio sonando. */
    private fun podRestoreSpeed() {
        val u = podUrl ?: return
        val sp = PodResume.speed(this, u)
        val mp = mpRef ?: return
        if (sp <= 0f || sp == 1f) return
        try {
            curSpeed = sp
            if (!fastOn) mp.playbackParams = PlaybackParams().setSpeed(sp)
            showHud("⏩ Velocidad: " + speedText())
        } catch (e: Exception) { }
    }

    /** 📺 TV: vuelve a la lista y manda este video al TV desde el punto actual. */
    private fun sendToTv() {
        val cur = items[index]
        if (cur.id == 0L) {   // [Etapa 13-A] enlace: se manda la URL tal cual al TV
            val pos = try { video.currentPosition / 1000 } catch (e: Exception) { 0 }
            setResult(
                RESULT_OK,
                Intent().putExtra("tvUrl", cur.uriString).putExtra("tvName", cur.name)
                    .putExtra("tvPos", pos))
            finish()
            return
        }
        val ext = cur.name.substringAfterLast('.', "").lowercase()
        if (ext != "mp4" && ext != "m4v") {
            toast("⚠️ El TV solo lee mp4 (este es .$ext)")
            return
        }
        val pos = try { video.currentPosition / 1000 } catch (e: Exception) { 0 }
        // [TV-SUBS-1] los subtítulos cargados (con su retraso) viajan con el video; sin subtítulos no cambia nada
        if (subs.isNotEmpty()) {
            try { TvSubs.offer("/video/${cur.id}.", subs.map { TvSubs.Cue(it.start, it.end, it.text) }, subOffset) }
            catch (e: Exception) { DebugLog.err("TV SUBS", e) }
        }
        setResult(
            RESULT_OK,
            Intent().putExtra("tvId", cur.id).putExtra("tvName", cur.name)
                .putExtra("tvDur", cur.durationSec).putExtra("tvPos", pos))
        finish()
    }

    // ------------------------------------------------------------ Subtítulos

    private fun subPrefs() = getSharedPreferences("castv_subs", MODE_PRIVATE)

    private fun subKey(m: MediaItem) = "s|" + Store.key(m)

    private fun loadSavedSub(m: MediaItem) {
        if (m.id == 0L) return   // [Etapa 13-A] enlaces sin subtítulo recordado
        subOffset = subPrefs().getInt(offKey(m), 0)   // [SUB-DELAY-1] retraso recordado por video
        val u = subPrefs().getString(subKey(m), null) ?: return
        loadSub(Uri.parse(u), false)
    }

    // [SUB-DELAY-1] retraso de subtítulos recordado por video
    private fun offKey(m: MediaItem) = "d|" + Store.key(m)

    private fun saveOffset() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) return   // los enlaces no recuerdan nada
        if (subOffset == 0) subPrefs().edit().remove(offKey(cur)).apply()
        else subPrefs().edit().putInt(offKey(cur), subOffset).apply()
    }

    private fun offText(): String {
        val sign = if (subOffset > 0) "+" else ""
        return (sign + (subOffset / 1000.0).toString() + " s").replace('.', ',')
    }

    private fun changeOffset(deltaMs: Int, reset: Boolean = false) {
        subOffset = if (reset) 0 else subOffset + deltaMs
        saveOffset()
        shownCue = null
        updateSub()
    }

    private fun showDelayDialog() {
        fun mensaje() = "Actual: " + offText() + "\n(+ = salen más tarde, − = más temprano)"
        val tv = Hojas.texto(this, mensaje())
        // [INTERFAZ-1i] los botones no cierran la hoja, para poder tocar varias veces
        Hojas.panel(this, "Retraso de subtítulos", view = tv, botones = listOf(
            Hojas.Boton("−0,1 s", cierra = false) { changeOffset(-100); tv.text = mensaje() },
            Hojas.Boton("+0,1 s", cierra = false) { changeOffset(100); tv.text = mensaje() },
            Hojas.Boton("Reiniciar", cierra = false) { changeOffset(0, reset = true); tv.text = mensaje() },
            Hojas.Boton("Cerrar")))
    }

    private fun showSubtitleMenu() {
        val ic = this   // [ICONOS-5]
        val labels = arrayOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_folder, "Elegir archivo (.srt / .vtt)…"),
            CastvIcons.item(ic, R.drawable.ic_vp_timer, "Retraso de subtítulos…"),
            CastvIcons.item(ic, R.drawable.ic_vp_block, "Quitar subtítulos"),
            CastvIcons.item(ic, R.drawable.ic_vp_palette, "Estilo del subtítulo…"),
            CastvIcons.item(ic, R.drawable.ic_vp_ai, "Generar subtítulos con IA…"),
            CastvIcons.item(ic, R.drawable.ic_vp_timer, "Ajustar solos con el audio"),   // [SUBS-AUTO-1]
            CastvIcons.item(ic, R.drawable.ic_vp_ai, "Traducir subtítulos…"),   // [SUBS-TRADUCIR-1] al final: no mueve las posiciones de arriba
            CastvIcons.item(ic, R.drawable.ic_vp_ai, if (doblaje != null) "Doblaje con voz: quitar" else "Doblaje con voz…"),   // [DOBLAJE-1b]
            CastvIcons.item(ic, R.drawable.ic_vp_ai, "Guardar video doblado…"),   // [DOBLAJE-1c]
            CastvIcons.item(ic, R.drawable.ic_vp_folder, "Guardar subtítulos (.srt)…"),   // [SUBS-GUARDAR-1]
            CastvIcons.item(ic, R.drawable.ic_vp_subs, "Buscar en internet…"))   // [CINE-44b]
        Hojas.filas(this, "Subtítulos", labels.toList()) { which ->   // [INTERFAZ-1i]
                when (which) {
                    0 -> {
                        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*")
                        try { startActivityForResult(i, reqSub) } catch (e: Exception) { toast("No hay selector de archivos") }
                    }
                    1 -> showDelayDialog()
                    2 -> {
                        subs = emptyList()
                        subsIdioma = null   // [DOBLAJE-1b]
                        doblajeApagar()
                        shownCue = null
                        subText.visibility = View.GONE
                        subPrefs().edit().remove(subKey(items[index])).apply()
                        subOffset = 0
                        saveOffset()
                        toast("Subtítulos quitados")
                    }
                    3 -> { previewSub(); showStyleMenu() }
                    4 -> startAiSubs()   // [IA-3]
                    5 -> ajustarSubs()   // [SUBS-AUTO-1]
                    6 -> traducirSubs()   // [SUBS-TRADUCIR-1]
                    7 -> doblajeMenu()   // [DOBLAJE-1b]
                    8 -> doblajeGuardar()   // [DOBLAJE-1c]
                    9 -> guardarSubs()   // [SUBS-GUARDAR-1]
                    10 -> buscarSubs()   // [CINE-44b]
                }
        }
    }

    /** [CINE-44b] Baja un subtítulo de internet y lo deja elegido para este video. */
    private fun buscarSubs() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        SubsInternet.abrir(this, Uri.parse(cur.uriString), cur.name) { f ->
            if (items.getOrNull(index)?.id != cur.id) return@abrir
            subOffset = 0
            saveOffset()
            subsIdioma = null
            doblajeApagar()
            loadSub(Uri.fromFile(f), true)
        }
    }

    // ------------------------------------------------------------ [SUBS-AUTO-1] retraso automático

    private fun ajustarSubs() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        if (subs.isEmpty()) { toast("Primero carga o genera los subtítulos"); return }
        val frases = subs
        val empezo = SubsAjuste.empezar(this, Uri.parse(cur.uriString), IntArray(frases.size) { frases[it].start }, IntArray(frases.size) { frases[it].end }) { ms, motivo ->
            runOnUiThread {
                // si cambió el video o los subtítulos mientras analizaba, no se toca nada
                if (isFinishing || isDestroyed || items.getOrNull(index)?.id != cur.id || subs !== frases) return@runOnUiThread
                if (ms == null) { toast(motivo); return@runOnUiThread }
                changeOffset(ms - subOffset)
                toast("Subtítulos ajustados: " + offText())
            }
        }
        toast(if (empezo) "Analizando el audio… puede tardar unos minutos" else "Ya se está analizando")
    }

    // ------------------------------------------------------------ [DOBLAJE-1b] doblaje con la voz del sistema

    private var doblaje: DoblajeVoz? = null
    private var subsIdioma: String? = null   // idioma de las frases tras traducir; null = no se sabe

    private fun doblajeMenu() {
        if (doblaje != null) { doblajeApagar(); toast("Doblaje con voz apagado"); return }
        if (subs.isEmpty()) { toast("Primero carga o genera los subtítulos (y tradúcelos al idioma que quieres oír)"); return }
        val conocido = subsIdioma
        if (conocido != null) { doblajeEncender(conocido); return }
        val ids = SubsTraducir.IDIOMAS
        Hojas.lista(this, "¿En qué idioma están las frases?", ids.map { it.nombre }.toTypedArray<CharSequence>()) { i -> doblajeEncender(ids[i].codigo) }
    }

    /** [DOBLAJE-1c] Guarda una copia del video con la voz mezclada (ver [DoblajeVideo]). */
    private fun doblajeGuardar() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        if (subs.isEmpty()) { toast("Primero carga o genera los subtítulos (y tradúcelos al idioma que quieres oír)"); return }
        val frases = subs
        val off = subOffset
        fun lanzar(idioma: String) {
            val lista = frases.map { DoblajeVideo.Frase((it.start + off).toLong().coerceAtLeast(0L), (it.end + off).toLong().coerceAtLeast(0L), it.text) }
            DoblajeVideo.show(this, Uri.parse(cur.uriString), cur.name, lista, idioma)
        }
        val conocido = subsIdioma
        if (conocido != null) { lanzar(conocido); return }
        val ids = SubsTraducir.IDIOMAS
        Hojas.lista(this, "¿En qué idioma están las frases?", ids.map { it.nombre }.toTypedArray<CharSequence>()) { i -> lanzar(ids[i].codigo) }
    }

    private fun doblajeEncender(idioma: String) {
        doblajeApagar()
        doblaje = DoblajeVoz(this, idioma, { habla -> duckOriginal(habla) }) { motivo ->
            doblaje?.cerrar(); doblaje = null; duckOriginal(false); toast(motivo)
        }
        shownCue = null
        toast("🗣 Doblaje con voz encendido (voz del sistema)")
    }

    private fun doblajeApagar() {
        try { doblaje?.cerrar() } catch (e: Exception) { }
        doblaje = null
        duckOriginal(false)
    }

    /** Baja el volumen del audio original mientras habla la voz y lo devuelve al terminar (no pisa el fundido del temporizador). */
    private fun duckOriginal(habla: Boolean) {
        if (fadeStartAt != 0L) return
        val v = if (habla) 0.15f else 1f
        try { mpRef?.setVolume(v, v) } catch (e: Exception) { }
    }

    // ------------------------------------------------------------ [SUBS-TRADUCIR-1] traducir los subtítulos

    private fun traducirSubs() {
        if (subs.isEmpty()) { toast("Primero carga o genera los subtítulos"); return }
        if (SubsTraducir.ocupado) { toast("Ya se está traduciendo"); return }
        val ids = SubsTraducir.IDIOMAS
        val nombres = ids.map { it.nombre }.toTypedArray<CharSequence>()
        Hojas.lista(this, "¿En qué idioma están ahora?", nombres) { de ->
                Hojas.lista(this, "Traducir a…", nombres) { a ->   // [INTERFAZ-1i]
                    if (de == a) toast("Ya están en ese idioma") else traducirRun(ids[de].codigo, ids[a].codigo, ids[a].nombre)
                }
            }
    }

    private fun traducirRun(de: String, a: String, nombre: String) {
        val cur = items.getOrNull(index) ?: return
        val frases = subs
        toast("Traduciendo… la primera vez baja el idioma (unos 30 MB, con Wi-Fi)")
        SubsTraducir.traducir(frases.map { it.text }, de, a) { res, motivo ->
            // si cambió el video o los subtítulos mientras traducía, no se toca nada
            if (isFinishing || isDestroyed || items.getOrNull(index)?.id != cur.id || subs !== frases) return@traducir
            if (res == null) { toast(motivo); return@traducir }
            subs = frases.mapIndexed { i, c -> Cue(c.start, c.end, res.getOrElse(i) { c.text }) }
            shownCue = null
            subsIdioma = a   // [DOBLAJE-1b]
            toast("💬 Subtítulos en $nombre (${res.size} líneas)")
        }
    }

    // ------------------------------------------------------------ [SUBS-GUARDAR-1] guardar los subtítulos en un .srt

    /**
     * Guarda los subtítulos en pantalla (traducidos, de IA o cargados) como `nombre (Idioma).srt` en Descargas, con el
     * retraso ya aplicado. Pregunta si el video debe usar ese archivo al reabrirse; si sí, el retraso queda en 0 porque
     * ya va dentro del archivo. No manda nada a la red; el /log lleva solo conteos.
     */
    private fun guardarSubs() {
        val cur = items.getOrNull(index) ?: return
        if (subs.isEmpty()) { toast("Primero carga o genera los subtítulos"); return }
        val frases = subs
        val off = subOffset
        val idioma = SubsTraducir.IDIOMAS.firstOrNull { it.codigo == subsIdioma }?.nombre
        val nombre = Mp3Converter.cleanTitle(cur.name).ifEmpty { "subtitulos" } + (if (idioma != null) " ($idioma)" else "") + ".srt"
        val botones = ArrayList<Hojas.Boton>()   // [INTERFAZ-1i]
        if (cur.id != 0L) botones.add(Hojas.Boton("Guardar y usar aquí") { guardarSubsRun(cur, frases, off, nombre, true) })
        botones.add(Hojas.Boton("Solo guardar") { guardarSubsRun(cur, frases, off, nombre, false) })
        botones.add(Hojas.Boton("Cancelar"))
        Hojas.panel(this, "Guardar subtítulos", nombre + "\n\n" + frases.size + " líneas" + (if (off != 0) ", con el retraso de " + offText() + " ya aplicado" else "") + ".", botones = botones)
    }

    private fun guardarSubsRun(cur: MediaItem, frases: List<Cue>, off: Int, nombre: String, usar: Boolean) {
        thread {
            var sink: Mp3Converter.Sink? = null
            try {
                val srt = TvSubs.toSrt(frases.map { TvSubs.Cue(it.start, it.end, it.text) }, off)
                if (srt.isEmpty()) { runOnUiThread { toast("No hay líneas que guardar") }; return@thread }
                sink = Mp3Converter.openSink(this, nombre, "application/x-subrip")
                sink.stream.write(srt.toByteArray(Charsets.UTF_8))
                sink.stream.flush()
                val guardado = sink.commit()
                val uri = sink.savedUri()
                DebugLog.add("SUBS-GUARDAR-1: " + frases.size + " líneas, usar=" + usar)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    // solo se recuerda si es el mismo video y Android dio el archivo (Android 10 o más)
                    if (usar && uri != null && items.getOrNull(index)?.id == cur.id) {
                        subPrefs().edit().putString(subKey(cur), uri.toString()).apply()
                        subOffset = 0   // el retraso ya va dentro del archivo
                        saveOffset()
                        toast("Este video usará ese archivo al abrirse")
                    } else if (usar && uri == null) {
                        toast("Guardado, pero en este Android no se puede dejar elegido solo")
                    }
                    SavedFile.offer(this, "💬", guardado, uri)
                }
            } catch (e: Exception) {
                try { sink?.abort() } catch (e2: Exception) { }
                DebugLog.err("SUBS-GUARDAR-1", e)
                runOnUiThread { toast("No se pudo guardar el archivo de subtítulos") }
            }
        }
    }

    // ------------------------------------------------------------ [IA-3] Subtítulos con IA

    private fun startAiSubs() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Solo videos del teléfono"); return }
        if (SubtitleGen.running) { toast("Ya hay una generación en curso"); return }
        if (subs.isNotEmpty()) {
            Hojas.confirm(this, "Este video ya tiene subtítulos", "¿Reemplazarlos por los generados con IA?", "Reemplazar") { aiAskModel(cur) }
        } else aiAskModel(cur)
    }

    private fun aiAskModel(cur: MediaItem) {
        if (WhisperModel.isReady(this)) { aiRun(cur); return }
        Hojas.confirm(this, "Falta el modelo de voz", "Hay que bajar el modelo de Whisper (${WhisperModel.selected(this).sizeText}, una sola vez). Conviene estar con Wi-Fi.", "Descargar y generar") { aiRun(cur) }
    }

    private fun aiRun(cur: MediaItem) {
        if (!SubtitleGen.tryStart()) { toast("Ya hay una generación en curso"); return }
        val idx = index
        val app = applicationContext
        aiCancel = false
        val aiMsg = Hojas.texto(this, "Preparando…")   // [INTERFAZ-1i] hoja que no se cierra sola
        val dlg = Hojas.panel(this, "Subtítulos con IA", view = aiMsg, cancelable = false, botones = listOf(   // [PULIDO-VIDEO-1]
            Hojas.Boton("Cancelar", cierra = false) {
                aiCancel = true
                SubtitleGen.requestCancel()
                aiMsg.text = "Cancelando…"
            }))
        aiDialog = dlg
        val srt = File(File(filesDir, "subs"), "ia_" + Integer.toHexString(Store.key(cur).hashCode()) + ".srt")
        thread {
            var res: SubtitleGen.Out? = null
            try {
                if (!WhisperModel.isReady(app)) {
                    val d = WhisperModel.download(app, { pct, mb ->
                        val t = if (pct >= 0) "Descargando el modelo… $pct %" else "Descargando el modelo… $mb MB"
                        SubtitleGen.notifyProgress(app, if (pct >= 0) pct else 0, t)
                        runOnUiThread { if (!isFinishing && aiDialog === dlg) aiMsg.text = t }
                    }, { aiCancel })
                    if (!d.ok) res = SubtitleGen.Out(false, d.message, cancelled = d.cancelled)
                }
                if (res == null) {
                    res = SubtitleGen.run(app, Uri.parse(cur.uriString), srt) { pct, text ->
                        val t = "$text ($pct %)"
                        SubtitleGen.notifyProgress(app, pct, text)
                        runOnUiThread { if (!isFinishing && aiDialog === dlg) aiMsg.text = t }
                    }
                }
            } catch (e: Throwable) {
                res = SubtitleGen.Out(false, "Error: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                SubtitleGen.finish()
            }
            val out = res ?: SubtitleGen.Out(false, "Sin resultado")
            val msg = when {
                out.cancelled -> null
                out.ok -> "Subtítulos listos (${out.segments} frases)"
                else -> "No se pudieron generar: ${out.message}"
            }
            SubtitleGen.notifyDone(app, msg)
            runOnUiThread {
                try { if (aiDialog === dlg) dlg.dismiss() } catch (e: Exception) { }
                if (aiDialog === dlg) aiDialog = null
                val quiereTemas = temasPendiente   // [TEMAS-1] se pidió desde «Temas y resumen»
                temasPendiente = false
                if (isFinishing || isDestroyed) {
                    try { srt.delete() } catch (e: Exception) { }
                    return@runOnUiThread
                }
                if (out.cancelled || !out.ok || idx != index) buscarPendiente = ""   // [BUSCA-45]
                if (out.cancelled) {
                    toast("Generación cancelada")
                } else if (!out.ok) {
                    Hojas.aviso(this, "Subtítulos con IA", out.message, "OK")
                } else if (idx != index) {
                    try { srt.delete() } catch (e: Exception) { }   // cambió de video: no se aplica
                } else {
                    val min = out.audioSec / 60.0
                    toast("✨ ${out.segments} frases (" + String.format(Locale.US, "%.1f", min) + " min de audio)")
                    if (quiereTemas) temasPendiente = true   // [TEMAS-1]
                    loadSub(Uri.fromFile(srt), true)
                }
            }
        }
    }

    // ------------------------------------------------------------ [UI-S1] Estilo de subtítulos

    private val sizeNames = arrayOf("Pequeño", "Mediano", "Grande", "Muy grande")
    private val sizeSp = floatArrayOf(14f, 18f, 24f, 30f)       // Mediano = 18 (el de siempre)
    private val colorNames = arrayOf("Blanco", "Amarillo", "Cian", "Verde")
    private val colorVals = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFFFEB3B.toInt(), 0xFF00E5FF.toInt(), 0xFF69F0AE.toInt())
    private val bgNames = arrayOf("Semitransparente", "Opaco", "Sin fondo")
    private val bgVals = intArrayOf(0xAA000000.toInt(), 0xFF000000.toInt(), 0x00000000)

    private fun stSize() = subPrefs().getInt("style_size", 1).coerceIn(0, sizeNames.size - 1)
    private fun stColor() = subPrefs().getInt("style_color", 0).coerceIn(0, colorNames.size - 1)
    private fun stBg() = subPrefs().getInt("style_bg", 0).coerceIn(0, bgNames.size - 1)
    private fun stBold() = subPrefs().getBoolean("style_bold", false)

    private fun applySubStyle() {
        subText.textSize = sizeSp[stSize()]
        subText.setTextColor(colorVals[stColor()])
        subText.setTypeface(Typeface.DEFAULT, if (stBold()) Typeface.BOLD else Typeface.NORMAL)
        val bg = bgVals[stBg()]
        subText.background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(6).toFloat()
        }
        // Sin fondo: una sombra negra mantiene el texto legible
        if (stBg() == 2) subText.setShadowLayer(6f, 2f, 2f, Color.BLACK)
        else subText.setShadowLayer(0f, 0f, 0f, 0)
    }

    private fun previewSub() {
        previewing = true
        subText.text = "Así se verán los subtítulos"
        subText.visibility = View.VISIBLE
        handler.removeCallbacks(hidePreview)
        handler.postDelayed(hidePreview, 3000)
    }

    private fun styleChanged() {
        applySubStyle()
        previewSub()
        showStyleMenu()
    }

    private fun pickStyle(title: String, names: Array<String>, current: Int, key: String) {
        Hojas.una(this, title, names, current) { which ->
                subPrefs().edit().putInt(key, which).apply()
                styleChanged()
            }
    }

    private fun showStyleMenu() {
        val ic = this   // [ICONOS-5]
        val labels = arrayOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_textsize, "Tamaño: ${sizeNames[stSize()]}"),
            CastvIcons.item(ic, R.drawable.ic_vp_bold, "Negrita: ${if (stBold()) "sí" else "no"}"),
            CastvIcons.item(ic, R.drawable.ic_vp_palette, "Color del texto: ${colorNames[stColor()]}"),
            CastvIcons.item(ic, R.drawable.ic_vp_bg, "Fondo: ${bgNames[stBg()]}"),
            CastvIcons.item(ic, R.drawable.ic_vp_undo, "Restablecer estilo"))
        Hojas.filas(this, "Estilo del subtítulo", labels.toList()) { which ->   // [INTERFAZ-1i]
                when (which) {
                    0 -> pickStyle("Tamaño", sizeNames, stSize(), "style_size")
                    1 -> {
                        subPrefs().edit().putBoolean("style_bold", !stBold()).apply()
                        styleChanged()
                    }
                    2 -> pickStyle("Color del texto", colorNames, stColor(), "style_color")
                    3 -> pickStyle("Fondo", bgNames, stBg(), "style_bg")
                    4 -> {
                        subPrefs().edit().remove("style_size").remove("style_bold")
                            .remove("style_color").remove("style_bg").apply()
                        styleChanged()
                    }
                }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqSub && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) { }
            loadSub(uri, true)
        }
    }

    private fun loadSub(uri: Uri, remember: Boolean) {
        val idx = index
        thread {
            val cues = try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                var text = String(bytes, Charsets.UTF_8)
                if (text.contains('�')) text = String(bytes, Charsets.ISO_8859_1)
                parseSubs(text.removePrefix("﻿"))
            } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing || idx != index) { temasPendiente = false; return@runOnUiThread }
                val quiereTemas = temasPendiente   // [TEMAS-1]
                temasPendiente = false
                subs = cues
                shownCue = null
                if (cues.isEmpty()) {
                    toast("No se pudieron leer los subtítulos")
                } else {
                    toast("💬 Subtítulos cargados (${cues.size} líneas)")
                    if (remember) subPrefs().edit().putString(subKey(items[idx]), uri.toString()).apply()
                    if (quiereTemas) openTemas()   // [TEMAS-1]
                    val quiereBuscar = buscarPendiente == items[idx].uriString   // [BUSCA-45]
                    buscarPendiente = ""
                    if (quiereBuscar) buscarDicho()
                }
            }
        }
    }

    private val timeRe = Regex(
        """(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
    private val tagRe = Regex("<[^>]*>|\\{[^}]*\\}")

    private fun ms(h: String, m: String, s: String, f: String): Int =
        ((h.ifEmpty { "0" }.toInt() * 60 + m.toInt()) * 60 + s.toInt()) * 1000 +
            f.padEnd(3, '0').take(3).toInt()

    private fun parseSubs(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val text = raw.replace("\r\n", "\n").replace('\r', '\n')
        for (block in text.split(Regex("\n[ \t]*\n"))) {
            val lines = block.split('\n')
            var t = -1
            var m: MatchResult? = null
            for (k in lines.indices) {
                val r = timeRe.find(lines[k])
                if (r != null) { t = k; m = r; break }
            }
            if (m == null) continue
            val g = m.groupValues
            val body = lines.drop(t + 1).joinToString("\n") { it.trim() }
                .replace(tagRe, "").trim()
            if (body.isEmpty()) continue
            out.add(Cue(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), body))
        }
        out.sortBy { it.start }
        return out
    }

    private fun updateSub() {
        if (previewing) return
        if (subs.isEmpty() || !::video.isInitialized) return
        val pos = (try { video.currentPosition } catch (e: Exception) { 0 }) - subOffset
        val cue = subs.firstOrNull { pos >= it.start && pos <= it.end }
        if (cue === shownCue) return
        shownCue = cue
        if (cue == null) {
            subText.visibility = View.GONE
        } else {
            subText.text = cue.text
            subText.visibility = View.VISIBLE
            if (doblaje != null && (try { video.isPlaying } catch (e: Exception) { false })) doblaje?.decir(cue.text, cue.end - cue.start)   // [DOBLAJE-1b]
        }
    }

    // ------------------------------------------------------------ [SALTO-1] Herramientas del video

    private fun curPos(): Int = try { video.currentPosition } catch (e: Exception) { 0 }

    private fun showToolsMenu() {
        val nMarks = items.getOrNull(index)?.let { if (it.id != 0L) Store.marks(it).size else 0 } ?: 0   // [MARCAS-1]
        val ic = this   // [ICONOS-4]
        val baseLabels = arrayOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_vp_time, "Saltar a un tiempo…"),
            CastvIcons.item(ic, R.drawable.ic_vp_repeat, "Marcar A (inicio) aquí"),
            CastvIcons.item(ic, R.drawable.ic_vp_repeat, "Marcar B (fin) aquí"),
            CastvIcons.item(ic, R.drawable.ic_vp_close, "Quitar repetición A-B"),
            CastvIcons.item(ic, R.drawable.ic_vp_volume, "Volumen extra: " + boostPct() + " %"),
            CastvIcons.item(ic, R.drawable.ic_vp_info, "Información del video"),
            CastvIcons.item(ic, R.drawable.ic_vp_pip, "Ventana flotante (PiP)"),
            CastvIcons.item(ic, R.drawable.ic_vp_bookmark, "Marcadores (" + nMarks + ")…"),   // [MARCAS-1]
            CastvIcons.item(ic, R.drawable.ic_vp_speed, "Velocidad: " + speedText()))   // [SPEED-1]
        val withChap = if (chapters.isNotEmpty()) baseLabels + CastvIcons.item(ic, R.drawable.ic_vp_list, "Capítulos (" + chapters.size + ")…") else baseLabels   // [CAPITULOS-1]
        val nAudio = audioTrackIdx().size   // [AUDIO-PISTA-1] solo si el video trae 2 o más pistas de audio
        val labels = if (nAudio >= 2) withChap + CastvIcons.item(ic, R.drawable.ic_vp_volume, "Pista de audio (" + nAudio + ")…") else withChap
        val nBase = labels.size
        val conTemas = labels + CastvIcons.item(ic, R.drawable.ic_vp_list, "Temas y resumen…")   // [TEMAS-1] al final: no mueve las posiciones de arriba
        Hojas.filas(this, "Herramientas · " + abText(), conTemas.toList()) { which ->   // [INTERFAZ-1i]
                when (which) {
                    0 -> showJumpDialog()
                    1 -> markA()
                    2 -> markB()
                    3 -> clearAb()
                    4 -> showBoostDialog()
                    5 -> showInfo()
                    6 -> if (!enterPip()) toast("Este teléfono no permite la ventana flotante")
                    7 -> showMarks()   // [MARCAS-1]
                    8 -> showSpeedDialog()   // [SPEED-1]
                    9 -> if (chapters.isNotEmpty()) showChapters() else showAudioTracks()   // [CAPITULOS-1] [AUDIO-PISTA-1]
                    10 -> showAudioTracks()   // [AUDIO-PISTA-1]
                    else -> if (which == nBase) openTemas()   // [TEMAS-1]
                }
        }
    }

    // [AUDIO-PISTA-1] Pista de audio del video (idioma): posiciones, dentro de trackInfo, de las pistas de audio.
    private fun audioTrackIdx(): List<Int> {
        val mp = mpRef ?: return emptyList()
        return try {
            val ti = mp.trackInfo
            ti.indices.filter { ti[it].trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }
        } catch (e: Exception) { emptyList() }
    }

    private fun showAudioTracks() {
        val mp = mpRef ?: return
        val idx = audioTrackIdx()
        if (idx.size < 2) { toast("Este video no trae otras pistas de audio"); return }
        val ti = try { mp.trackInfo } catch (e: Exception) { return }
        val cur = try { mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) } catch (e: Exception) { -1 }
        val names = Array(idx.size) { n ->
            val code = try { ti[idx[n]].language ?: "" } catch (e: Exception) { "" }
            val lang = if (code.isBlank() || code == "und") "" else
                Locale(code).getDisplayLanguage(Locale("es")).let { if (it.isBlank() || it == code) code.uppercase() else it }
            if (lang.isEmpty()) "Pista de audio " + (n + 1) else lang.replaceFirstChar { it.uppercase() } + " (" + (n + 1) + ")"
        }
        val labels = Array<CharSequence>(idx.size) { n -> (if (idx[n] == cur) "✓ " else "") + names[n] }
        Hojas.lista(this, "Pista de audio", labels) { which ->
                try {
                    mp.selectTrack(idx[which])
                    toast("🔊 " + names[which])
                } catch (e: Exception) {
                    toast("Este teléfono no permite cambiar la pista de este video")
                }
            }
    }

    // [INFO-1] información del video (versión sencilla de "estadísticas")
    private fun showInfo() {
        flushWatch()   // [TIEMPO-1] incluye lo que va de esta sesión
        val mp = mpRef
        val w = try { mp?.videoWidth ?: 0 } catch (e: Exception) { 0 }
        val h = try { mp?.videoHeight ?: 0 } catch (e: Exception) { 0 }
        val dur = try { video.duration } catch (e: Exception) { -1 }
        val cur = items.getOrNull(index)
        val local = cur != null && cur.id != 0L
        // [STATS-2] tamaño del archivo, tasa de bits aproximada y estadísticas de uso (solo videos del teléfono)
        val size = if (cur != null && local) fileSize(cur.id) else -1L
        var txt = "Archivo: " + (cur?.name ?: "?") +
            "\nResolución: " + (if (w > 0 && h > 0) "$w × $h" else "?") +
            "\nDuración: " + (if (dur > 0) fmt(dur) else "?") +
            "\nPosición: " + fmt(curPos())
        if (size > 0) {
            txt += "\nTamaño: " + fmtSize(size)
            if (dur > 0) txt += "\nTasa de bits aprox.: " +
                String.format(Locale.US, "%.1f Mb/s", size * 8.0 / (dur / 1000.0) / 1_000_000.0)
        }
        txt += "\nVolumen extra: " + boostPct() + " %" +
            "\nRetraso de subtítulos: " + offText() +
            "\nRepetición: " + abText()
        if (cur != null && local) {
            val last = Store.lastPlayed(cur)
            txt += "\nVeces reproducido: " + Store.playCount(cur) +
                "\nÚltima vez: " + (if (last > 0L)
                    java.text.SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(java.util.Date(last))
                    else "—") +
                "\nTiempo total visto: " + fmtWatch(Store.watchSec(cur)) +
                "\nVisto: " + (if (Store.isSeen(cur)) "Sí" else "No")
        }
        Hojas.aviso(this, "ℹ️ Información del video", txt, "Cerrar")
    }

    /** [STATS-2] Tamaño en bytes de un video del teléfono, o -1 si no se pudo leer. */
    private fun fileSize(id: Long): Long = try {
        contentResolver.query(uriFor(id), arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        } ?: -1L
    } catch (e: Exception) { -1L }

    private fun fmtWatch(sec: Int): String = when {   // [TIEMPO-1]
        sec >= 3600 -> String.format(Locale.US, "%d h %02d min", sec / 3600, (sec % 3600) / 60)
        sec >= 60 -> String.format(Locale.US, "%d min %02d s", sec / 60, sec % 60)
        else -> "$sec s"
    }

    private fun fmtSize(b: Long): String =
        if (b >= 1_073_741_824L) String.format(Locale.US, "%.2f GB", b / 1_073_741_824.0)
        else String.format(Locale.US, "%.1f MB", b / 1_048_576.0)

    // [VOL-1] volumen extra con LoudnessEnhancer (100 / 150 / 200 / 300 %)
    private val boostVals = intArrayOf(100, 150, 200, 300)

    private fun boostPct(): Int =
        getSharedPreferences("castv", MODE_PRIVATE).getInt("vboost", 100).let { if (it in boostVals) it else 100 }

    private fun applyBoost(mp: MediaPlayer?) {
        try { enhancer?.release() } catch (e: Exception) { }
        enhancer = null
        val pct = boostPct()
        if (pct <= 100 || mp == null) return
        try {
            val e = LoudnessEnhancer(mp.audioSessionId)
            e.setTargetGain((2000 * Math.log10(pct / 100.0)).toInt())
            e.setEnabled(true)
            enhancer = e
        } catch (ex: Exception) {
            toast("Este teléfono no permite subir más el volumen")
        }
    }

    private fun showBoostDialog() {
        val labels = Array(boostVals.size) { i -> if (boostVals[i] == 100) "100 % (normal)" else boostVals[i].toString() + " %" }
        Hojas.una(this, "Volumen extra (puede distorsionar)", labels, boostVals.indexOf(boostPct())) { which ->
                getSharedPreferences("castv", MODE_PRIVATE).edit().putInt("vboost", boostVals[which]).apply()
                applyBoost(mpRef)
                showHud("🔊 Volumen extra: " + boostVals[which] + " %")
            }
    }

    // [AB-1] repetición A-B: al llegar a B vuelve a A
    private fun abLoop() {
        if (abA < 0 || abB <= abA || !::video.isInitialized) return
        val pos = try { video.currentPosition } catch (e: Exception) { return }
        if (pos >= abB) video.seekTo(abA)
    }

    private fun abText(): String = when {
        abA < 0 -> "A-B sin marcar"
        abB < 0 -> "A: " + fmt(abA) + " (falta B)"
        else -> "A: " + fmt(abA) + "  B: " + fmt(abB)
    }

    private fun markA() {
        abA = curPos()
        if (abB <= abA) abB = -1
        showHud("🔁 A: " + fmt(abA))
    }

    private fun markB() {
        if (abA < 0) { toast("Marca primero A"); return }
        val p = curPos()
        if (p <= abA + 500) { toast("B debe ir después de A"); return }
        abB = p
        showHud("🔁 " + fmt(abA) + " → " + fmt(abB))
    }

    private fun clearAb() {
        abA = -1
        abB = -1
        showHud("🔁 Repetición A-B quitada")
    }

    /** Acepta "90", "12:30" o "1:05:30". Devuelve milisegundos o null si no se entiende. */
    private fun parseTime(s: String): Int? {
        val parts = s.trim().split(":")
        if (parts.isEmpty() || parts.size > 3) return null
        var total = 0L
        for (p in parts) {
            val n = p.trim().toLongOrNull() ?: return null
            if (n < 0) return null
            total = total * 60 + n
        }
        return if (total > 172800L) null else (total * 1000).toInt()
    }

    /** [INTERFAZ-1i] Colores del campo de texto dentro de una hoja (los mismos que `Hojas.input`). */
    private fun estiloInput(et: EditText) {
        et.setTextColor(Podcasts.colr(this, R.color.vlc_text))
        et.setHintTextColor(Podcasts.colr(this, R.color.vlc_muted))
    }

    private fun showJumpDialog() {
        val dur = try { video.duration } catch (e: Exception) { -1 }
        val input = EditText(this).apply {
            hint = "Ej.: 12:30"
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
            setSingleLine(true)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        estiloInput(input)
        Hojas.panel(this, "Saltar a… (dura " + (if (dur > 0) fmt(dur) else "?") + ")", view = box, foco = input, botones = listOf(   // [INTERFAZ-1i]
            Hojas.Boton("Ir") {
                val ms = parseTime(input.text.toString())
                if (ms == null) {
                    toast("Escribe el tiempo como 12:30 o 1:05:00")
                } else {
                    val d2 = try { video.duration } catch (e: Exception) { -1 }
                    val target = if (d2 > 0) ms.coerceIn(0, maxOf(d2 - 500, 0)) else ms
                    video.seekTo(target)
                    showHud("⏩ " + fmt(target))
                }
            },
            Hojas.Boton("Cancelar")))
    }

    // ------------------------------------------------------------ [CONFIRMAR-1] Confirmar antes de reanudar

    private fun askResume(sec: Int) {
        val d = Hojas.panel(this, "Continuar", "¿Continuar desde " + fmt(sec * 1000) + "?", botones = listOf(   // [INTERFAZ-1i]
            Hojas.Boton("Continuar") {
                video.seekTo(sec * 1000)
                video.start()
                updatePlayIcon()
                podRestoreSpeed()   // [PODCASTS-1d]
            },
            Hojas.Boton("Desde el inicio") {
                video.start()
                updatePlayIcon()
                podRestoreSpeed()   // [PODCASTS-1d]
            }),
            onCancel = { finish() })   // Atrás en la pregunta: se sale del reproductor
        d.setCanceledOnTouchOutside(false)
    }

    // ------------------------------------------------------------ [MARCAS-1] Marcadores

    private fun showMarks() {
        val cur = items.getOrNull(index) ?: return
        if (cur.id == 0L) { toast("Los marcadores solo sirven en videos del teléfono"); return }
        val list = Store.marks(cur)
        val ic = this   // [ICONOS-8]
        val labels = ArrayList<CharSequence>()
        labels.add(CastvIcons.item(ic, R.drawable.ic_vp_add, "Añadir marcador aquí (" + fmt(curPos()) + ")"))
        for (m in list) labels.add(CastvIcons.item(ic, R.drawable.ic_vp_bookmark, fmt(m.sec * 1000) + (if (m.name.isNotBlank()) " · " + m.name else "")))
        Hojas.filas(this, "Marcadores", labels) { which ->   // [PULIDO-VIDEO-1] [INTERFAZ-1i]
            if (which == 0) askMarkName(cur) else markActions(cur, list[which - 1])
        }
    }

    private fun askMarkName(cur: MediaItem) {
        val sec = curPos() / 1000
        val input = EditText(this).apply {
            hint = "Nombre (opcional)"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
        }
        estiloInput(input)
        Hojas.panel(this, "Marcador en " + fmt(sec * 1000), view = box, foco = input, botones = listOf(   // [INTERFAZ-1i]
            Hojas.Boton("Guardar") {
                if (Store.addMark(cur, sec, input.text.toString().trim())) showHud("🔖 Marcador en " + fmt(sec * 1000))
                else toast(if (Store.incognito) "🕵️‍♂️ Incógnito: no se guardan marcadores"
                           else "Ya hay demasiados marcadores en este video (máximo 50)")
            },
            Hojas.Boton("Cancelar")))
    }

    private fun markActions(cur: MediaItem, m: VideoMark) {
        val ic = this   // [ICONOS-8]
        val filas = listOf<CharSequence>(CastvIcons.item(ic, R.drawable.ic_vp_play, "Saltar aquí"), CastvIcons.item(ic, R.drawable.ic_vp_bookmark, "Cambiar nombre"), CastvIcons.item(ic, R.drawable.ic_vp_delete, "Eliminar marcador"))   // [MARCAS-2]
        Hojas.filas(this, "🔖 " + fmt(m.sec * 1000) + (if (m.name.isNotBlank()) " · " + m.name else ""), filas) { which ->   // [INTERFAZ-1i]
            if (which == 0) {
                video.seekTo(m.sec * 1000)
                showHud("⏩ " + fmt(m.sec * 1000))
            } else if (which == 1) {
                val input = EditText(this).apply {
                    setText(m.name); setSelection(m.name.length)
                    hint = "Nombre (opcional)"
                    inputType = InputType.TYPE_CLASS_TEXT
                    setSingleLine(true)
                }
                estiloInput(input)
                val box = FrameLayout(this).apply {
                    setPadding(dp(20), dp(8), dp(20), 0)
                    addView(input)
                }
                Hojas.panel(this, "Nombre del marcador en " + fmt(m.sec * 1000), view = box, foco = input, botones = listOf(
                    Hojas.Boton("Guardar") {
                        if (Store.renameMark(cur, m.sec, input.text.toString().trim())) toast("🔖 Nombre guardado")
                        else toast("🕵️‍♂️ Incógnito: no se guardan cambios en los marcadores")
                    },
                    Hojas.Boton("Cancelar")))
            } else {
                Store.removeMark(cur, m.sec)
                toast("🗑 Marcador borrado")
            }
        }
    }

    // ------------------------------------------------------------ Ciclo de vida

    // [PIP-1] ventana flotante (picture-in-picture)
    private var inPip = false
    private var pipEntering = false

    private fun enterPip(): Boolean {
        if (Build.VERSION.SDK_INT < 26 || !::video.isInitialized) return false
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return try {
            val mp = mpRef
            var w = try { mp?.videoWidth ?: 0 } catch (e: Exception) { 0 }
            var h = try { mp?.videoHeight ?: 0 } catch (e: Exception) { 0 }
            if (w <= 0 || h <= 0) { w = 16; h = 9 }
            val ratio = (w.toFloat() / h).coerceIn(0.5f, 2.3f)
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
                .build()
            pipEntering = true
            enterPictureInPictureMode(params)
            true
        } catch (e: Exception) {
            pipEntering = false
            false
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val playing = try { video.isPlaying } catch (e: Exception) { false }
        // [PIP-2] se puede apagar en Ajustes › Vídeo (pip_auto; por defecto Sí, como antes)
        val auto = getSharedPreferences("castv", MODE_PRIVATE).getBoolean("pip_auto", true)
        if (playing && !locked && auto) enterPip()   // al salir con Inicio, el video sigue en una ventana flotante
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        pipEntering = false
        if (inPip) {
            hideControls()
            if (::hud.isInitialized) hud.visibility = View.GONE
        }
    }

    override fun onStart() {   // [FOCO-2]
        super.onStart()
        if (!noisyRegistered) {
            try {
                registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyRegistered = true
            } catch (e: Exception) { }
        }
    }

    override fun onStop() {
        // Si se cierra la ventana flotante (o se apaga la pantalla), se detiene el sonido
        if (inPip && ::video.isInitialized) { try { video.pause() } catch (e: Exception) { } }
        if (noisyRegistered) {   // [FOCO-2]
            try { unregisterReceiver(noisyReceiver) } catch (e: Exception) { }
            noisyRegistered = false
        }
        super.onStop()
    }

    override fun onPause() {
        try { doblaje?.callar() } catch (e: Exception) { }   // [DOBLAJE-1b]
        flushWatch()   // [TIEMPO-1]
        saveProgress()
        if (::video.isInitialized) {
            if (fastOn) setFast(false)   // [GESTO-2] vuelve a 1x antes de pausar
            resumeOnReturn = try { video.isPlaying } catch (e: Exception) { false }
            if (!(pipEntering || inPip)) {   // [PIP-1] en la ventana flotante sigue reproduciendo
                try { video.pause() } catch (e: Exception) { }
            }
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (resumeOnReturn && ::video.isInitialized) {
            resumeOnReturn = false
            try { video.start() } catch (e: Exception) { }
        }
    }

    override fun onDestroy() {
        try { doblaje?.cerrar() } catch (e: Exception) { }   // [DOBLAJE-1b]
        doblaje = null
        Juntos.clearSource()   // [JUNTOS-25]
        flushWatch()   // [TIEMPO-1]
        if (SubtitleGen.running) { aiCancel = true; SubtitleGen.requestCancel() }   // [IA-3]
        try { aiDialog?.dismiss() } catch (e: Exception) { }
        aiDialog = null
        if (mp3Dialog != null) { mp3Cancel = true; try { mp3Dialog?.dismiss() } catch (e: Exception) { }; mp3Dialog = null }   // [VIDEO-MP3-1]
        handler.removeCallbacks(tick)
        handler.removeCallbacks(hideHud)
        handler.removeCallbacks(hidePreview)
        handler.removeCallbacks(hideLockBtn)   // [UI-2a]
        try { enhancer?.release() } catch (e: Exception) { }   // [VOL-1]
        voces.forEach { it.release() }; voces = emptyList()   // [SALA-1]
        enhancer = null
        if (::video.isInitialized) {
            try { video.stopPlayback() } catch (e: Exception) { }
        }
        focusAbandon()   // [FOCO-1]
        super.onDestroy()
    }
}
