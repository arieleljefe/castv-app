package com.castv.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * [CAMARAS-1] Directo de una cámara RTSP a pantalla completa. Solo se reproduce mientras la pantalla está visible (al salir se
 * libera el reproductor). No se manda nada a la TV desde aquí.
 * [CAMARAS-6] Reproduce con libvlc (solo en esta pantalla): Media3 no leía la descripción (SDP) de algunas cámaras, como la Yoosee.
 */
class CameraViewActivity : CastvActivity() {

    private var vlc: LibVLC? = null
    private var player: MediaPlayer? = null
    private var conImagen = false
    private val reloj = Handler(Looper.getMainLooper())
    private val sinRespuesta = Runnable {
        if (player != null && !conImagen) {
            DebugLog.add("CAMARA: 20 s sin imagen")
            showStatus("La cámara no responde.\nRevisa la IP, el puerto y que estés en la misma Wi-Fi, y toca «Reintentar».")
        }
    }
    private var cam: Cameras.Cam? = null
    private lateinit var rootView: FrameLayout
    private lateinit var video: VLCVideoLayout
    private lateinit var status: TextView
    private lateinit var qualityBtn: TextView
    private lateinit var liveTag: TextView   // [CAMARAS-PULIDO-1]
    private lateinit var spinner: ProgressBar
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
        video = VLCVideoLayout(this)
        rootView.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        status = TextView(this)
        status.setTextColor(Color.WHITE)
        status.textSize = 16f
        status.gravity = Gravity.CENTER
        status.setPadding(dp(32), dp(16), dp(32), dp(16))
        val slp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        slp.topMargin = dp(64)
        rootView.addView(status, slp)
        spinner = ProgressBar(this)   // [CAMARAS-PULIDO-1] rueda mientras conecta
        spinner.isIndeterminate = true
        spinner.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        spinner.visibility = View.GONE
        rootView.addView(spinner, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))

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
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        liveTag = TextView(this)   // [CAMARAS-PULIDO-1] «En vivo» cuando ya hay imagen
        liveTag.text = "● En vivo"
        liveTag.textSize = 13f
        liveTag.setTypeface(null, Typeface.BOLD)
        liveTag.setTextColor(0xFF3DDC84.toInt())
        liveTag.setPadding(dp(8), 0, dp(12), 0)
        liveTag.visibility = View.GONE
        top.addView(liveTag)
        rootView.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.HORIZONTAL
        bottom.gravity = Gravity.CENTER
        bottom.setBackgroundColor(0x99000000.toInt())
        val retry = TextView(this)
        retry.text = "Reintentar"
        styleBtn(retry)
        retry.setOnClickListener { start() }
        bottom.addView(retry, btnLp())
        qualityBtn = TextView(this)
        styleBtn(qualityBtn)
        qualityBtn.setOnClickListener { toggleQuality() }
        bottom.addView(qualityBtn, btnLp())
        rootView.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        updateQualityLabel()

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            top.setPadding(b.left + dp(8), b.top + dp(4), b.right + dp(8), dp(4))
            bottom.setPadding(b.left + dp(8), dp(4), b.right + dp(8), b.bottom + dp(4))
            insets
        }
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
        val g = GradientDrawable()   // [CAMARAS-PULIDO-1] botones en píldora translúcida
        g.cornerRadius = dp(24).toFloat()
        g.setColor(0x33FFFFFF)
        t.background = g
    }

    private fun btnLp(): LinearLayout.LayoutParams {
        val l = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        l.setMargins(dp(6), dp(4), dp(6), dp(4))
        return l
    }

    override fun onStart() {
        super.onStart()
        if (cam != null) start()
    }

    override fun onStop() {
        release()
        super.onStop()
    }

    override fun onDestroy() {
        try { vlc?.release() } catch (e: Exception) { DebugLog.err("CAMARA liberar libvlc", e) }
        vlc = null
        super.onDestroy()
    }

    /** `stop` puede tardar si la cámara no contesta: se suelta la imagen aquí y el resto en un hilo aparte. */
    private fun release() {
        reloj.removeCallbacks(sinRespuesta)
        val p = player ?: return
        player = null
        try {
            p.setEventListener(null)
            p.detachViews()
        } catch (e: Exception) { DebugLog.err("CAMARA soltar imagen", e) }
        Thread {
            try {
                p.stop()
                p.release()
            } catch (e: Exception) { DebugLog.err("CAMARA liberar", e) }
        }.start()
    }

    private fun showStatus(text: String?, busy: Boolean = false) {
        spinner.visibility = if (busy) View.VISIBLE else View.GONE
        if (text == null) { status.visibility = View.GONE; return }
        liveTag.visibility = View.GONE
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

    private fun start() {
        val c = cam ?: return
        release()
        conImagen = false
        showStatus("Conectando…", true)
        DebugLog.add("CAMARA: conectando " + Cameras.safeUrl(c))   // sin usuario ni clave
        try {
            val lib = vlc ?: LibVLC(applicationContext, arrayListOf("--rtsp-tcp")).also { vlc = it }
            val p = MediaPlayer(lib)
            player = p
            p.attachViews(video, null, false, false)
            p.setEventListener(object : MediaPlayer.EventListener {
                override fun onEvent(event: MediaPlayer.Event) {
                    val tipo = event.type
                    val salidas = if (tipo == MediaPlayer.Event.Vout) event.voutCount else 0
                    runOnUiThread { alEvento(p, tipo, salidas) }
                }
            })
            // usuario y clave van como opciones, no dentro de la dirección
            val m = Media(lib, Uri.parse(Cameras.safeUrl(c)))
            m.setHWDecoderEnabled(true, false)
            m.addOption(":network-caching=600")
            if (c.user.isNotEmpty()) {
                m.addOption(":rtsp-user=" + c.user)
                m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
            }
            p.media = m
            m.release()
            p.play()
            reloj.postDelayed(sinRespuesta, 20_000L)
        } catch (e: Throwable) {   // también si la librería nativa no carga
            DebugLog.add("CAMARA abrir: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
            showStatus("No se pudo abrir la cámara")
        }
    }

    private fun alEvento(p: MediaPlayer, tipo: Int, salidas: Int) {
        if (p !== player) return   // un aviso de un intento anterior
        if (tipo == MediaPlayer.Event.Vout && salidas > 0) {
            conImagen = true
            reloj.removeCallbacks(sinRespuesta)
            showStatus(null)
            liveTag.visibility = View.VISIBLE
            DebugLog.add("CAMARA: con imagen")
        } else if (tipo == MediaPlayer.Event.EncounteredError) {
            reloj.removeCallbacks(sinRespuesta)
            DebugLog.add("CAMARA: error de libvlc")
            showStatus("No se pudo abrir el directo.\nRevisa usuario, contraseña, marca o ruta (Más › Cámaras › Editar) y que estés en la misma Wi-Fi.")
        } else if (tipo == MediaPlayer.Event.EndReached) {
            reloj.removeCallbacks(sinRespuesta)
            DebugLog.add("CAMARA: la cámara cerró la señal")
            showStatus(if (conImagen) "La cámara cortó la señal. Toca «Reintentar»."
                else "La cámara cerró la conexión sin enviar imagen.\nRevisa usuario, contraseña y ruta.")
        }
    }
}
