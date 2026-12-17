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
            explicarFallo("La cámara no responde.\nRevisa la IP, el puerto y que estés en la misma Wi-Fi o con la VPN activa, y toca «Reintentar».")
        }
    }
    private var cam: Cameras.Cam? = null
    private lateinit var rootView: FrameLayout
    private lateinit var video: VLCVideoLayout
    private lateinit var status: TextView
    private lateinit var qualityBtn: TextView
    private lateinit var liveTag: TextView   // [CAMARAS-PULIDO-1]
    private lateinit var soundBtn: TextView  // [CAMARAS-AUDIO-1]
    private var mudo = false
    private var autoLigera = false     // [CAMARAS-REMOTO-1] por la VPN se abre en calidad ligera solo esta vez (no se guarda)
    private var altaManual = false     // [CAMARAS-REMOTO-1] el usuario pidió calidad alta aun por la VPN
    private var porVpn = false         // [CAMARAS-REMOTO-1] la última apertura fue por la VPN
    private var explicando = false     // [CAMARAS-REMOTO-1] ya se está buscando el motivo del fallo
    private var vozPreguntada = false   // [CAMARAS-HABLAR-0]
    private lateinit var spinner: ProgressBar
    private var ptz: Onvif? = null                       // [CAMARAS-PTZ-1] control de movimiento (null = aún no encontrado)
    private var ptzBuscando = false
    private val ptzHilo = java.util.concurrent.Executors.newSingleThreadExecutor()   // los toques se mandan en orden
    private lateinit var pad: LinearLayout
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private var alHaberImagen: (() -> Unit)? = null   // [CAMARAS-ALERTA-1c]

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
        status.textSize = Tipo.FILA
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
        back.textSize = Tipo.GRANDE
        back.setTextColor(Color.WHITE)
        back.gravity = Gravity.CENTER
        back.minWidth = dp(48)
        back.minHeight = dp(48)
        back.contentDescription = "Atrás"
        back.setOnClickListener { finish() }
        top.addView(back)
        val title = TextView(this)
        title.text = c.name
        title.textSize = Tipo.PANTALLA
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(Color.WHITE)
        title.maxLines = 1
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        liveTag = TextView(this)   // [CAMARAS-PULIDO-1] «En vivo» cuando ya hay imagen
        liveTag.text = "● En vivo"
        liveTag.textSize = Tipo.SECUNDARIO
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
        soundBtn = TextView(this)   // [CAMARAS-AUDIO-1] silenciar o escuchar; se recuerda por cámara
        styleBtn(soundBtn)
        mudo = prefsSonido().getBoolean("mudo_" + c.id, false)
        soundBtn.setOnClickListener { alternarSonido() }
        updateSoundLabel()
        bottom.addView(soundBtn, btnLp())
        qualityBtn = TextView(this)
        styleBtn(qualityBtn)
        qualityBtn.setOnClickListener { toggleQuality() }
        bottom.addView(qualityBtn, btnLp())
        val mover = TextView(this)   // [CAMARAS-PTZ-1]
        mover.text = "Mover"
        styleBtn(mover)
        mover.setOnClickListener { alternarMover() }
        bottom.addView(mover, btnLp())
        val foto = TextView(this)   // [CAMARAS-FOTO-1] guarda la imagen de ahora como foto
        foto.text = "📷 Foto"
        foto.contentDescription = "Guardar una foto de esta cámara"
        styleBtn(foto)
        foto.setOnClickListener {
            val cv = cam ?: return@setOnClickListener
            if (!conImagen) { android.widget.Toast.makeText(this, "Aún no hay imagen para guardar", android.widget.Toast.LENGTH_SHORT).show(); return@setOnClickListener }
            CamThumbs.photo(this, cv.name, video) { msg -> if (!isFinishing) android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show() }
        }
        bottom.addView(foto, btnLp())
        val aTv = TextView(this)   // [CAMARAS-TV-1] ver esta cámara en la TV
        styleBtn(aTv)
        fun etiquetaTv() { aTv.text = if (CamRelay.camId == c.id) "📺 Quitar" else "📺 TV" }
        etiquetaTv()
        aTv.setOnClickListener {
            if (CamRelay.camId == c.id) {
                CamRelay.stopYTv()
                etiquetaTv()
            } else {
                aTv.text = "📺 …"
                CamRelay.send(applicationContext, c) { msg ->
                    runOnUiThread {
                        etiquetaTv()
                        android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        bottom.addView(aTv, btnLp())
        // [CAMARAS-ALERTA-1c] abierta desde «Ver en la TV» del aviso: se envía una sola vez, cuando ya hay imagen
        if (savedInstanceState == null && intent.getBooleanExtra("a_tv", false))
            alHaberImagen = { if (CamRelay.camId != c.id) aTv.performClick() }
        rootView.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        updateQualityLabel()

        // [CAMARAS-PTZ-1] cruceta para mover la cámara y zoom; se muestra con «Mover»
        pad = LinearLayout(this)
        pad.orientation = LinearLayout.HORIZONTAL
        pad.gravity = Gravity.CENTER
        pad.visibility = View.GONE
        pad.setPadding(dp(8), dp(8), dp(8), dp(8))
        val padBg = GradientDrawable()
        padBg.cornerRadius = dp(20).toFloat()
        padBg.setColor(0x88000000.toInt())
        pad.background = padBg
        val cruz = LinearLayout(this)
        cruz.orientation = LinearLayout.VERTICAL
        cruz.gravity = Gravity.CENTER
        val fila1 = LinearLayout(this); fila1.gravity = Gravity.CENTER
        fila1.addView(padBtn("▲", 0f, 0.5f, 0f), padLp())
        val fila2 = LinearLayout(this); fila2.gravity = Gravity.CENTER
        fila2.addView(padBtn("◀", -0.5f, 0f, 0f), padLp())
        fila2.addView(View(this), LinearLayout.LayoutParams(dp(56), dp(56)))
        fila2.addView(padBtn("▶", 0.5f, 0f, 0f), padLp())
        val fila3 = LinearLayout(this); fila3.gravity = Gravity.CENTER
        fila3.addView(padBtn("▼", 0f, -0.5f, 0f), padLp())
        cruz.addView(fila1); cruz.addView(fila2); cruz.addView(fila3)
        pad.addView(cruz)
        val zoomCol = LinearLayout(this)
        zoomCol.orientation = LinearLayout.VERTICAL
        zoomCol.gravity = Gravity.CENTER
        zoomCol.addView(padBtn("＋", 0f, 0f, 0.5f), padLp())
        zoomCol.addView(padBtn("－", 0f, 0f, -0.5f), padLp())
        val zl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        zl.marginStart = dp(12)
        pad.addView(zoomCol, zl)
        val plp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        plp.setMargins(dp(12), dp(12), dp(12), dp(88))
        rootView.addView(pad, plp)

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

    private fun padLp(): LinearLayout.LayoutParams {
        val l = LinearLayout.LayoutParams(dp(56), dp(56))
        l.setMargins(dp(2), dp(2), dp(2), dp(2))
        return l
    }

    /** [CAMARAS-PTZ-1] Botón de la cruceta: mientras se mantiene pulsado la cámara se mueve; al soltar, para. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun padBtn(txt: String, pan: Float, tilt: Float, zoom: Float): TextView {
        val b = TextView(this)
        b.text = txt
        b.textSize = Tipo.GRANDE
        b.gravity = Gravity.CENTER
        b.setTextColor(Color.WHITE)
        val g = GradientDrawable()
        g.cornerRadius = dp(28).toFloat()
        g.setColor(0x44FFFFFF)
        b.background = g
        b.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    g.setColor(0x88FFFFFF.toInt())
                    val o = ptz
                    if (o != null) ptzHilo.execute { o.move(pan, tilt, zoom) }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    g.setColor(0x44FFFFFF)
                    val o = ptz
                    if (o != null) ptzHilo.execute { o.stop() }
                    true
                }
                else -> true
            }
        }
        return b
    }

    /** [CAMARAS-PTZ-1] «Mover»: muestra u oculta la cruceta; la primera vez busca el control de movimiento de la cámara. */
    private fun alternarMover() {
        if (pad.visibility == View.VISIBLE) { pad.visibility = View.GONE; return }
        if (ptz != null) { pad.visibility = View.VISIBLE; return }
        val c = cam ?: return
        if (ptzBuscando) return
        ptzBuscando = true
        android.widget.Toast.makeText(this, "Buscando el control de movimiento…", android.widget.Toast.LENGTH_SHORT).show()
        Thread {
            val o = try { Onvif.connect(c) } catch (e: Throwable) { DebugLog.err("CAMARA PTZ", e); null }
            runOnUiThread {
                ptzBuscando = false
                if (isFinishing) return@runOnUiThread
                if (o != null) { ptz = o; pad.visibility = View.VISIBLE }
                else android.widget.Toast.makeText(this, "Esta cámara no se puede mover desde aquí. El motivo quedó en el registro (/log).", android.widget.Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun prefsSonido() = getSharedPreferences("castv_cam_sonido", MODE_PRIVATE)

    private fun alternarSonido() {
        mudo = !mudo
        cam?.let { prefsSonido().edit().putBoolean("mudo_" + it.id, mudo).apply() }
        updateSoundLabel()
        aplicarSonido()
    }

    private fun updateSoundLabel() {
        soundBtn.text = if (mudo) "🔇" else "🔊"
        soundBtn.contentDescription = if (mudo) "Activar sonido" else "Silenciar"
    }

    /** [CAMARAS-AUDIO-1] El volumen de libvlc solo prende cuando la salida de audio ya existe: se aplica al pulsar y con cada aviso. */
    private fun aplicarSonido() {
        val p = player ?: return
        try { p.volume = if (mudo) 0 else 100 } catch (e: Exception) { DebugLog.err("CAMARA sonido", e) }
    }

    private fun styleBtn(t: TextView) {
        t.textSize = Tipo.SECUNDARIO
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.minHeight = dp(48)
        t.setPadding(dp(14), 0, dp(14), 0)
        val g = GradientDrawable()   // [CAMARAS-PULIDO-1] botones en píldora translúcida
        g.cornerRadius = dp(24).toFloat()
        g.setColor(0x33FFFFFF)
        t.background = g
    }

    private fun btnLp(): LinearLayout.LayoutParams {
        val l = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        l.setMargins(dp(4), dp(4), dp(4), dp(4))
        return l
    }

    override fun onStart() {
        super.onStart()
        if (cam != null) start()
    }

    override fun onStop() {
        val o = ptz
        if (o != null) ptzHilo.execute { o.stop() }   // [CAMARAS-PTZ-1] que no quede moviéndose
        release()
        super.onStop()
    }

    override fun onDestroy() {
        ptzHilo.shutdown()   // [CAMARAS-PTZ-1] termina lo pendiente (incluido el último «parar»)
        try { vlc?.release() } catch (e: Exception) { DebugLog.err("CAMARA liberar libvlc", e) }
        vlc = null
        super.onDestroy()
    }

    /** `stop` puede tardar si la cámara no contesta: se suelta la imagen aquí y el resto en un hilo aparte. */
    private var arranque = 0   // [CAMARAS-REMOTO-1] invalida una resolución de ruta en curso

    private fun release() {
        arranque++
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
        qualityBtn.text = if (autoLigera) "Calidad: ligera (VPN)" else if (c.sub) "Calidad: ligera" else "Calidad: alta"
    }

    private fun toggleQuality() {
        val c = cam ?: return
        if (porVpn && !c.sub && Cameras.hasSub(c)) {   // [CAMARAS-REMOTO-1] por la VPN el cambio vale solo para esta sesión
            altaManual = !altaManual
            start()
            return
        }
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
        val mi = arranque
        // [CAMARAS-REMOTO-1] elegir ruta (casa, VPN o externa) en un hilo: prueba un socket y puede tardar unos segundos
        val app = applicationContext
        Thread {
            val r = try { CamRemoto.ruta(app, c, 1000) } catch (e: Throwable) { DebugLog.err("CAMARA ruta", e); Cameras.resolve(c).let { CamRemoto.Ruta(it, false, false) } }
            runOnUiThread {
                if (mi != arranque || isFinishing || cam == null) return@runOnUiThread
                val ligera = r.porVpn && Cameras.hasSub(c) && !c.sub && !altaManual
                porVpn = r.porVpn
                autoLigera = ligera
                updateQualityLabel()
                if (r.route.ext) showStatus("Conectando por internet…", true)
                else if (r.porVpn) showStatus(if (ligera) "Conectando por la VPN (calidad ligera)…" else "Conectando por la VPN…", true)
                abrir(if (ligera) CamRemoto.conCalidad(c, true) else c, r.route)
            }
        }.start()
    }

    private fun abrir(c: Cameras.Cam, r: Cameras.Route) {
        // sin usuario ni clave; la dirección externa NO se escribe en el /log (R9)
        DebugLog.add("CAMARA: conectando " + (if (r.ext) "por internet (dirección externa)" else Cameras.safeUrl(c)))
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
            val m = Media(lib, Uri.parse(Cameras.urlFor(c, r)))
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

    /**
     * [CAMARAS-REMOTO-1] Muestra [base] y, en un hilo, busca por qué no llega la cámara (sin VPN, la VPN no enruta la casa, cámara apagada,
     * puerto cerrado). Si la cámara sí contesta, el problema es usuario, clave o ruta y se deja [base]. Nada de IPs ni claves en el texto.
     */
    private fun explicarFallo(base: String) {
        showStatus(base)
        val c = cam ?: return
        if (explicando) return
        explicando = true
        val mi = arranque
        val app = applicationContext
        Thread {
            val msg = try { CamRemoto.porQue(app, c, Cameras.all(app)) } catch (e: Throwable) { DebugLog.err("CAMARA porque", e); null }
            runOnUiThread {
                explicando = false
                if (msg != null && mi == arranque && !isFinishing && !conImagen) showStatus(msg + "\n\nToca «Reintentar».")
            }
        }.start()
    }

    private fun alEvento(p: MediaPlayer, tipo: Int, salidas: Int) {
        if (p !== player) return   // un aviso de un intento anterior
        if (tipo == MediaPlayer.Event.Playing || tipo == MediaPlayer.Event.ESAdded ||
            tipo == MediaPlayer.Event.Vout || tipo == MediaPlayer.Event.TimeChanged) aplicarSonido()   // [CAMARAS-AUDIO-1]
        if (tipo == MediaPlayer.Event.Vout && salidas > 0) {
            conImagen = true
            reloj.removeCallbacks(sinRespuesta)
            showStatus(null)
            liveTag.visibility = View.VISIBLE
            alHaberImagen?.invoke()
            alHaberImagen = null
            DebugLog.add("CAMARA: con imagen")
            val cv = cam   // [CAMARAS-HABLAR-0] una vez por apertura, con la imagen ya estable
            if (cv != null && !vozPreguntada) {
                vozPreguntada = true
                reloj.postDelayed({ if (!isFinishing) Thread { CamBackchannel.probe(cv) }.start() }, 4_000L)
            }
            val cid = cam?.id   // [CAMARAS-MINI-1] miniatura de la tarjeta, a los 2,5 s de ver imagen
            if (cid != null) reloj.postDelayed({ if (!isFinishing && p === player && conImagen) CamThumbs.capture(this, cid, video) }, 2_500L)
        } else if (tipo == MediaPlayer.Event.EncounteredError) {
            reloj.removeCallbacks(sinRespuesta)
            DebugLog.add("CAMARA: error de libvlc")
            explicarFallo("No se pudo abrir el directo.\nRevisa usuario, contraseña, marca o ruta (Más › Cámaras › Editar) y que estés en la misma Wi-Fi o con la VPN activa.")
        } else if (tipo == MediaPlayer.Event.EndReached) {
            reloj.removeCallbacks(sinRespuesta)
            DebugLog.add("CAMARA: la cámara cerró la señal")
            if (conImagen) showStatus("La cámara cortó la señal. Toca «Reintentar».")
            else explicarFallo("La cámara cerró la conexión sin enviar imagen.\nRevisa usuario, contraseña y ruta.")
        }
    }
}
