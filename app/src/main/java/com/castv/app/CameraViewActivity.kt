package com.castv.app

import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource

/**
 * [CAMARAS-1] Directo de una cámara RTSP a pantalla completa (Media3 RTSP, flujo por TCP). Solo se reproduce mientras la
 * pantalla está visible (al salir se libera el reproductor). No se manda nada a la TV desde aquí.
 */
class CameraViewActivity : CastvActivity() {

    private var player: ExoPlayer? = null
    private var cam: Cameras.Cam? = null
    private lateinit var rootView: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var status: TextView
    private lateinit var qualityBtn: TextView
    private var vw = 0f
    private var vh = 0f

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Themes.apply(this)
        CamCrash.install(this)   // [CAMARAS-4]
        val c = Cameras.find(this, intent.getStringExtra("cam_id"))
        if (c == null) { finish(); return }
        cam = c
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        rootView = FrameLayout(this)
        rootView.setBackgroundColor(Color.BLACK)
        surface = SurfaceView(this)
        rootView.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        status = TextView(this)
        status.setTextColor(Color.WHITE)
        status.textSize = 16f
        status.gravity = Gravity.CENTER
        status.setPadding(dp(32), dp(16), dp(32), dp(16))
        rootView.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setBackgroundColor(0x99000000.toInt())
        val back = TextView(this)
        back.text = "←"
        back.textSize = 26f
        back.setTextColor(Color.WHITE)
        back.gravity = Gravity.CENTER
        back.minWidth = dp(48)
        back.minHeight = dp(48)
        back.contentDescription = "Atrás"
        back.setOnClickListener { finish() }
        top.addView(back)
        val title = TextView(this)
        title.text = c.name
        title.textSize = 17f
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(Color.WHITE)
        title.maxLines = 1
        top.addView(title)
        rootView.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER
        bottom.setBackgroundColor(0x99000000.toInt())
        val retry = TextView(this)
        retry.text = "Reintentar"
        styleBtn(retry)
        retry.setOnClickListener { start() }
        bottom.addView(retry)
        qualityBtn = TextView(this)
        styleBtn(qualityBtn)
        qualityBtn.setOnClickListener { toggleQuality() }
        bottom.addView(qualityBtn)
        rootView.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        updateQualityLabel()

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            top.setPadding(b.left + dp(8), b.top + dp(4), b.right + dp(8), dp(4))
            bottom.setPadding(b.left + dp(8), dp(4), b.right + dp(8), b.bottom + dp(4))
            insets
        }
        rootView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
        setContentView(rootView)
        try {
            val ic = WindowInsetsControllerCompat(window, window.decorView)
            ic.hide(WindowInsetsCompat.Type.systemBars())
            ic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } catch (e: Exception) { DebugLog.err("CAMARA barras", e) }
    }

    private fun styleBtn(t: TextView) {
        t.textSize = 14f
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.minHeight = dp(48)
        t.setPadding(dp(20), 0, dp(20), 0)
    }

    override fun onStart() {
        super.onStart()
        guardPlaybackThread()
        if (cam != null) start()
    }

    override fun onStop() {
        release()
        Thread.setDefaultUncaughtExceptionHandler(prevHandler)   // [CAMARAS-5]
        super.onStop()
    }

    private var prevHandler: Thread.UncaughtExceptionHandler? = null

    /**
     * [CAMARAS-5] Con la descripción (SDP) de algunas cámaras, el lector RTSP de Media3 1.3.1 falla DENTRO de su hilo
     * («ExoPlayer:Playback») con una excepción que no se puede atrapar desde el reproductor y cerraba toda la app.
     * Mientras esta pantalla está visible, ese fallo se convierte en un aviso; cualquier otro error sigue el camino normal.
     */
    private fun guardPlaybackThread() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        prevHandler = prev
        Thread.setDefaultUncaughtExceptionHandler(Thread.UncaughtExceptionHandler { t, e ->
            if (t.name.startsWith("ExoPlayer") && !isFinishing && !isDestroyed) {
                DebugLog.add("CAMARA: fallo interno del lector RTSP · " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "").replace('\n', ' ').take(100)))
                runOnUiThread {
                    release()
                    showStatus("Esta cámara envía datos que el lector de video de CASTV no entiende (pasa con algunas Yoosee).\nPor ahora no se puede abrir su directo aquí.")
                }
            } else {
                prev?.uncaughtException(t, e)
            }
        })
    }

    private fun release() {
        try { player?.release() } catch (e: Exception) { DebugLog.err("CAMARA liberar", e) }
        player = null
    }

    private fun showStatus(text: String?) {
        if (text == null) { status.visibility = View.GONE; return }
        status.text = text
        status.visibility = View.VISIBLE
    }

    private fun updateQualityLabel() {
        val c = cam ?: return
        if (!Cameras.hasSub(c)) { qualityBtn.visibility = View.GONE; return }
        qualityBtn.visibility = View.VISIBLE
        qualityBtn.text = if (c.sub) "Calidad: ligera" else "Calidad: alta"
    }

    private fun toggleQuality() {
        val c = cam ?: return
        c.sub = !c.sub
        val all = Cameras.all(this)
        for (x in all) if (x.id == c.id) x.sub = c.sub
        Cameras.save(this, all)
        updateQualityLabel()
        start()
    }

    private fun fit() {
        if (vw <= 0f || vh <= 0f) return
        val pw = rootView.width.toFloat()
        val ph = rootView.height.toFloat()
        if (pw <= 0f || ph <= 0f) return
        val s = minOf(pw / vw, ph / vh)
        val nw = (vw * s).toInt()
        val nh = (vh * s).toInt()
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        if (lp.width != nw || lp.height != nh) {
            lp.width = nw
            lp.height = nh
            surface.layoutParams = lp
        }
    }

    private fun start() {
        val c = cam ?: return
        release()
        showStatus("Conectando…")
        DebugLog.add("CAMARA: conectando " + Cameras.safeUrl(c))   // sin usuario ni clave
        try {
            val lc = DefaultLoadControl.Builder().setBufferDurationsMs(500, 2000, 250, 500).build()
            val p = ExoPlayer.Builder(this).setLoadControl(lc).build()
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) showStatus(null)
                    else if (playbackState == Player.STATE_BUFFERING) showStatus("Conectando…")
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        vw = videoSize.width * (if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f)
                        vh = videoSize.height.toFloat()
                        fit()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val det = detail(error)   // [CAMARAS-2] sin usuario ni clave (DebugLog.redact)
                    DebugLog.add("CAMARA: error " + error.errorCodeName + " · " + det)
                    showStatus(explain(error) + "\n\n" + error.errorCodeName.removePrefix("ERROR_CODE_") + "\n" + det)
                }
            })
            p.setVideoSurfaceView(surface)
            val src = RtspMediaSource.Factory()
                .setForceUseRtpTcp(true)
                .setTimeoutMs(8000L)
                .createMediaSource(MediaItem.fromUri(Uri.parse(Cameras.playUrl(c))))
            p.setMediaSource(src)
            p.prepare()
            p.playWhenReady = true
            player = p
        } catch (e: Exception) {
            DebugLog.err("CAMARA abrir", e)
            showStatus("No se pudo abrir la cámara")
        }
    }

    /** [CAMARAS-2] Cadena de causas (clase y mensaje corto) para ver qué pasó; pasa por `DebugLog.redact`. */
    private fun detail(e: Throwable): String {
        val sb = StringBuilder()
        var t: Throwable? = e
        var n = 0
        while (t != null && n < 4) {
            if (sb.isNotEmpty()) sb.append(" ← ")
            sb.append(t.javaClass.simpleName)
            val m = t.message
            if (!m.isNullOrEmpty()) sb.append(": ").append(m.replace('\n', ' ').take(100))
            t = t.cause
            n++
        }
        return DebugLog.redact(sb.toString())
    }

    /** Mensaje claro según el error; nunca incluye la dirección con usuario y clave. */
    private fun explain(e: PlaybackException): String {
        val m = detail(e).lowercase()
        return when {
            m.contains("sprop") ->   // [CAMARAS-3] H.265 sin los datos de arranque en la descripción (SDP): Media3 1.3.1 no lo admite
                "La cámara conectó bien, pero envía H.265 sin los datos que esta app necesita.\nProbaré mejor con la calidad ligera, o pon la cámara en H.264 en su app."
            m.contains("401") || m.contains("unauthorized") || m.contains("authenticat") ->
                "Usuario o contraseña incorrectos.\nCámbialos en Más › Cámaras › Editar."
            m.contains("404") || m.contains("not found") ->
                "La cámara no tiene esa ruta.\nCambia la marca o usa «Otra ruta» en Editar."
            e.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                e.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                e.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ->
                "Este teléfono no puede reproducir ese formato (suele ser H.265).\nProbaré mejor con la calidad ligera (H.264)."
            e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                e.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                e.errorCode == PlaybackException.ERROR_CODE_TIMEOUT || m.contains("timeout") ->
                "La cámara no responde.\nRevisa la IP, el puerto y que estés en la misma Wi-Fi."
            else -> "No se pudo abrir el directo.\nToca «Reintentar» o revisa los datos de la cámara."
        }
    }
}
