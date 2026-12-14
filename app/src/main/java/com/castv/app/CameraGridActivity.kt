package com.castv.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * [CAMARAS-GRID-1] Todas las cámaras juntas, al mismo tiempo (Más › Cámaras › «▦ Ver todas juntas»). Cuadrícula de 2 columnas
 * (3 en horizontal) con el flujo ligero de cada cámara (el principal si la marca no tiene ligero) y sin sonido; tocar un cuadro abre
 * esa cámara a pantalla completa (`CameraViewActivity`). Se conecta de una en una (cada 400 ms) y todo se libera al salir de la pantalla.
 * [CAMARAS-GRID-2] Cada cámara anota en el `/log` cuándo tuvo imagen y, si no carga en 20 s o da error, se reintenta una vez.
 * Una sola instancia de libvlc para toda la cuadrícula. El decodificador por hardware se usa solo en las primeras 4 (el teléfono
 * tiene pocos): las demás se decodifican por programa.
 */
class CameraGridActivity : CastvActivity() {

    private class Tile(val cam: Cameras.Cam, val video: VLCVideoLayout, val status: TextView) {
        var player: MediaPlayer? = null
        var conImagen = false
        var timeout: Runnable? = null
        // [CAMARAS-GRID-2] para el /log y para reintentar una vez la cámara que no carga
        var hw = false
        var inicio = 0L
        var intentos = 0
        var gen = 0   // [CAMARAS-REMOTO-1] invalida una resolución de ruta en curso
    }

    private var vlc: LibVLC? = null
    private val tiles = ArrayList<Tile>()
    private val reloj = Handler(Looper.getMainLooper())
    private val arranques = ArrayList<Runnable>()
    private val cells = ArrayList<FrameLayout>()   // [SECCIONES-10b] los cuadros se crean ya, pero se colocan cuando se sabe el tamaño de la pantalla
    private lateinit var grid: LinearLayout
    private var laidOut = false
    private var arrancarPendiente = false
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Themes.apply(this)
        CamCrash.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val cams = Cameras.all(this)
        if (cams.isEmpty()) { finish(); return }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(8), dp(4), dp(8), dp(4))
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
        title.text = "Todas las cámaras (" + cams.size + ")"
        title.textSize = Tipo.PANTALLA
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(Color.WHITE)
        top.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(top)

        grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        grid.gravity = Gravity.CENTER   // [SECCIONES-10b] los cuadros quedan centrados y usan el alto disponible
        for ((i, c) in cams.withIndex()) {
            val cell = FrameLayout(this)
            val bg = GradientDrawable()
            bg.cornerRadius = dp(10).toFloat()
            bg.setColor(0xFF111111.toInt())
            cell.background = bg
            cell.clipToOutline = true
            val v = VLCVideoLayout(this)
            cell.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val st = TextView(this)
            st.text = "Conectando…"
            st.textSize = Tipo.SECUNDARIO   // [SECCIONES-10b]
            st.setTextColor(Color.WHITE)
            st.gravity = Gravity.CENTER
            st.setPadding(dp(8), dp(8), dp(8), dp(8))
            cell.addView(st, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            val name = TextView(this)
            name.text = c.name
            name.textSize = Tipo.METADATO
            name.setTypeface(null, Typeface.BOLD)
            name.setTextColor(Color.WHITE)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            name.setBackgroundColor(0x88000000.toInt())
            name.setPadding(dp(8), dp(3), dp(8), dp(3))
            cell.addView(name, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            cell.setOnClickListener { startActivity(Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id)) }
            cells.add(cell)
            tiles.add(Tile(c, v, st))
        }
        val sv = ScrollView(this)
        sv.isFillViewport = true
        sv.addView(grid, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        sv.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            if (!laidOut && r - l > 0 && b - t > 0) sv.post { if (!laidOut && !isFinishing) arrange(r - l, b - t) }
        }
    }

    /** [SECCIONES-10b] Elige cuántas columnas dan el cuadro 16:9 más grande para el espacio que hay (pocas cámaras = cuadros grandes,
     *  antes quedaba media pantalla negra) y los coloca centrados. Si no caben, la pantalla se desliza como siempre. */
    private fun arrange(w: Int, h: Int) {
        laidOut = true
        val n = cells.size
        val gap = dp(4)
        val land = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var bestCols = 1
        var bestW = 0
        for (cols in 1..minOf(if (land) 4 else 3, n)) {
            val rows = (n + cols - 1) / cols
            val byW = (w - gap * (cols + 1)) / cols
            val byH = (h - gap * (rows + 1)) / rows * 16 / 9
            val tw = minOf(byW, byH)
            if (tw > bestW + dp(8)) { bestW = tw; bestCols = cols }   // gana más columnas solo si el cuadro crece de verdad
        }
        val tileW = bestW.coerceAtLeast(dp(120))
        val tileH = tileW * 9 / 16
        grid.setPadding(gap / 2, gap / 2, gap / 2, gap / 2)
        grid.removeAllViews()
        var row: LinearLayout? = null
        for ((i, cell) in cells.withIndex()) {
            if (i % bestCols == 0) {
                row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val lp = LinearLayout.LayoutParams(tileW, tileH)
            lp.setMargins(gap / 2, gap / 2, gap / 2, gap / 2)
            row!!.addView(cell, lp)
        }
        if (arrancarPendiente) { arrancarPendiente = false; arrancar() }
    }

    override fun onStart() {
        super.onStart()
        arrancar()
    }

    override fun onStop() {
        soltarTodo()
        super.onStop()
    }

    override fun onDestroy() {
        try { vlc?.release() } catch (e: Exception) { DebugLog.err("GRID liberar libvlc", e) }
        vlc = null
        super.onDestroy()
    }

    private fun arrancar() {
        if (!laidOut) { arrancarPendiente = true; return }   // [SECCIONES-10b] las cámaras se abren cuando los cuadros ya están colocados
        soltarTodo()
        DebugLog.add("CAMARAS-GRID: abriendo " + tiles.size + " cámaras")
        for ((i, t) in tiles.withIndex()) {
            t.conImagen = false
            t.intentos = 0
            t.status.visibility = View.VISIBLE
            t.status.text = "Conectando…"
            val r = Runnable { conectar(t, i < 4) }
            arranques.add(r)
            reloj.postDelayed(r, 400L * i)
        }
    }

    private fun conectar(t: Tile, hw: Boolean) {
        val c = t.cam
        t.hw = hw
        t.inicio = SystemClock.elapsedRealtime()
        // flujo ligero si la marca lo tiene (copia: no se cambia la calidad guardada de la cámara)
        val use = Cameras.Cam(c.id, c.name, c.ip, c.port, c.user, c.pass, c.brand, Cameras.hasSub(c), c.custom, c.extHost, c.extPort)
        val mi = ++t.gen
        // [CAMARAS-REMOTO-1] elegir ruta (casa o externa) en un hilo
        Thread {
            val r = Cameras.resolve(use)
            runOnUiThread {
                if (mi != t.gen || isFinishing) return@runOnUiThread
                conectarYa(t, hw, use, r)
            }
        }.start()
    }

    private fun conectarYa(t: Tile, hw: Boolean, use: Cameras.Cam, r: Cameras.Route) {
        val c = t.cam
        try {
            val lib = vlc ?: LibVLC(applicationContext, arrayListOf("--rtsp-tcp")).also { vlc = it }
            val p = MediaPlayer(lib)
            t.player = p
            p.attachViews(t.video, null, false, false)
            p.setEventListener(object : MediaPlayer.EventListener {
                override fun onEvent(event: MediaPlayer.Event) {
                    val tipo = event.type
                    val salidas = if (tipo == MediaPlayer.Event.Vout) event.voutCount else 0
                    runOnUiThread { alEvento(t, p, tipo, salidas) }
                }
            })
            val m = Media(lib, Uri.parse(Cameras.urlFor(use, r)))
            m.setHWDecoderEnabled(hw, false)
            m.addOption(":network-caching=300")
            m.addOption(":no-audio")
            if (c.user.isNotEmpty()) {
                m.addOption(":rtsp-user=" + c.user)
                m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
            }
            p.media = m
            m.release()
            p.play()
            val to = Runnable {
                if (t.player === p && !t.conImagen) {
                    DebugLog.add("CAMARAS-GRID: 20 s sin imagen en " + c.name + (if (t.intentos > 0) " (reintento)" else ""))
                    if (t.intentos == 0) reintentar(t) else t.status.text = "Sin respuesta"
                }
            }
            t.timeout = to
            reloj.postDelayed(to, 20_000L)
        } catch (e: Throwable) {
            DebugLog.add("CAMARAS-GRID abrir: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
            t.status.text = "No se pudo abrir"
        }
    }

    private fun alEvento(t: Tile, p: MediaPlayer, tipo: Int, salidas: Int) {
        if (t.player !== p) return
        if (tipo == MediaPlayer.Event.Vout && salidas > 0) {
            t.conImagen = true
            val seg = String.format(java.util.Locale.US, "%.1f", (SystemClock.elapsedRealtime() - t.inicio) / 1000.0)
            DebugLog.add("CAMARAS-GRID: " + t.cam.name + " con imagen en " + seg + " s" + (if (t.intentos > 0) " (reintento)" else ""))
            t.timeout?.let { reloj.removeCallbacks(it) }
            t.status.visibility = View.GONE
            // [CAMARAS-MINI-1] miniatura de la tarjeta (los cuadros fuera de pantalla no se copian)
            reloj.postDelayed({ if (!isFinishing && t.player === p && t.conImagen) CamThumbs.capture(this, t.cam.id, t.video) }, 2_500L)
        } else if (tipo == MediaPlayer.Event.EncounteredError) {
            t.timeout?.let { reloj.removeCallbacks(it) }
            DebugLog.add("CAMARAS-GRID: error de libvlc en " + t.cam.name + (if (t.intentos > 0) " (reintento)" else ""))
            if (t.intentos == 0) { reintentar(t); return }
            t.status.visibility = View.VISIBLE
            t.status.text = "Sin señal"
        } else if (tipo == MediaPlayer.Event.EndReached) {
            t.status.visibility = View.VISIBLE
            t.status.text = "La cámara cortó la señal"
        }
    }

    /** [CAMARAS-GRID-2] Una sola vez por cuadro: suelta el reproductor que no cargó y vuelve a conectar a los 1,5 s. */
    private fun reintentar(t: Tile) {
        soltarTile(t)
        t.intentos++
        DebugLog.add("CAMARAS-GRID: reintentando " + t.cam.name)
        t.status.visibility = View.VISIBLE
        t.status.text = "Reintentando…"
        val r = Runnable { conectar(t, t.hw) }
        arranques.add(r)
        reloj.postDelayed(r, 1_500L)
    }

    /** Suelta la imagen aquí y `stop` en un hilo aparte (puede tardar si la cámara no contesta). */
    private fun soltarTodo() {
        for (r in arranques) reloj.removeCallbacks(r)
        arranques.clear()
        for (t in tiles) soltarTile(t)
    }

    private fun soltarTile(t: Tile) {
        t.gen++
        t.timeout?.let { reloj.removeCallbacks(it) }
        val p = t.player ?: return
        t.player = null
        try {
            p.setEventListener(null)
            p.detachViews()
        } catch (e: Exception) { DebugLog.err("GRID soltar imagen", e) }
        Thread {
            try { p.stop(); p.release() } catch (e: Exception) { DebugLog.err("GRID liberar", e) }
        }.start()
    }
}
