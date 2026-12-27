package com.castv.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * [MOSAICO-41] 2 a 4 canales ★ a la vez. Suena el que tiene el borde amarillo; tocar otro le pasa el sonido y tocarlo de
 * nuevo lo amplía. A la TV llega como UN solo video con «Duplicar pantalla» ([ScreenMirror]), así que este mosaico tiene que
 * seguir abierto en el teléfono. Los enlaces no van al `/log` (R9).
 */
class MosaicoActivity : CastvActivity() {

    private class Cuadro(val canal: M3uChannel, val caja: FrameLayout, val video: VLCVideoLayout, val estado: TextView, val marco: View) {
        var player: MediaPlayer? = null
    }

    private val cuadros = ArrayList<Cuadro>()
    private lateinit var fondo: FrameLayout
    private lateinit var botonTv: Button
    private var vlc: LibVLC? = null
    private var sonando = 0
    private var ampliado = -1
    private var visible = false
    private var duplicoYo = false
    private val ocultar = Runnable { botonTv.visibility = View.GONE }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        fondo = FrameLayout(this)
        fondo.setBackgroundColor(Color.BLACK)
        setContentView(fondo)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, fondo).let {
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsetsCompat.Type.systemBars())
        }
        botonTv = Button(this)
        DevUi.pill(botonTv)
        botonTv.setOnClickListener { alternarTv() }
        fondo.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) fondo.post { colocar() } }
        elegir()
    }

    private fun elegir() {
        val ocultos = Store.hiddenUrls()
        val favs = Store.chFavChannels().filter { !ocultos.contains(it.url) }
        if (favs.size < MosaicoLogica.MINIMO) {
            CastvToast.makeText(this, "Marca ★ al menos 2 canales para el mosaico", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val marcados = BooleanArray(favs.size)
        val orden = ArrayList<Int>()
        val dialogo = AlertDialog.Builder(this)
            .setTitle("Mosaico: elige de 2 a 4 canales ★")
            .setMultiChoiceItems(favs.map { it.name }.toTypedArray<CharSequence>(), marcados) { d, i, si ->
                if (si && orden.size >= MosaicoLogica.MAXIMO) {
                    (d as AlertDialog).listView.setItemChecked(i, false)
                    marcados[i] = false
                    CastvToast.makeText(this, "Máximo 4 canales", Toast.LENGTH_SHORT).show()
                } else if (si) orden.add(i) else orden.remove(i)
            }
            .setPositiveButton("Abrir", null)
            .setNegativeButton("Cancelar") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .create()
        dialogo.show()
        dialogo.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (orden.size < MosaicoLogica.MINIMO) {
                CastvToast.makeText(this, "Elige al menos 2", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            dialogo.dismiss()
            avisarDatos { armar(orden.map { favs[it] }) }
        }
    }

    private fun avisarDatos(seguir: () -> Unit) {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (!cm.isActiveNetworkMetered) { seguir(); return }
        AlertDialog.Builder(this)
            .setTitle("📶 Estás usando datos")
            .setMessage("El mosaico gasta datos por cada canal a la vez. ¿Seguir?")
            .setPositiveButton("Seguir") { _, _ -> seguir() }
            .setNegativeButton("Cancelar") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun armar(canales: List<M3uChannel>) {
        fondo.removeAllViews()
        cuadros.clear()
        for ((i, c) in canales.withIndex()) {
            val caja = FrameLayout(this)
            caja.setBackgroundColor(Color.BLACK)
            val video = VLCVideoLayout(this)
            caja.addView(video, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val estado = TextView(this)
            estado.setTextColor(Color.WHITE)
            estado.textSize = Tipo.SECUNDARIO
            estado.gravity = Gravity.CENTER
            caja.addView(estado, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val nombre = TextView(this)
            nombre.text = c.name
            nombre.textSize = Tipo.METADATO
            nombre.setTextColor(Color.WHITE)
            nombre.maxLines = 1
            nombre.setBackgroundColor(0x88000000.toInt())
            nombre.setPadding(dp(8), dp(3), dp(8), dp(3))
            caja.addView(nombre, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START))
            val marco = View(this)
            marco.background = GradientDrawable().apply { setStroke(dp(3), Color.YELLOW) }
            caja.addView(marco, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            caja.setOnClickListener { tocar(i) }
            fondo.addView(caja, FrameLayout.LayoutParams(1, 1))
            cuadros.add(Cuadro(c, caja, video, estado, marco))
        }
        fondo.addView(botonTv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END))
        sonando = 0
        ampliado = -1
        colocar()
        marcar()
        mostrarBoton()
        sendBroadcast(Intent(MainActivity.ACT_STOP_LOCAL).setPackage(packageName))
        if (visible) abrirTodos()
    }

    private fun colocar() {
        val w = fondo.width
        val h = fondo.height
        if (w == 0 || h == 0) { if (cuadros.isNotEmpty()) fondo.post { colocar() }; return }
        for ((i, c) in cuadros.withIndex()) {
            val r = MosaicoLogica.cuadro(i, cuadros.size, w, h, ampliado)
            val lp = FrameLayout.LayoutParams(r[2], r[3])
            lp.leftMargin = r[0]
            lp.topMargin = r[1]
            c.caja.layoutParams = lp
        }
        if (ampliado >= 0) cuadros[ampliado].caja.bringToFront()
        botonTv.bringToFront()
    }

    private fun tocar(i: Int) {
        if (ampliado >= 0) ampliado = -1
        else if (i == sonando) ampliado = i
        sonando = i
        colocar()
        marcar()
        mostrarBoton()
    }

    private fun marcar() {
        for ((i, c) in cuadros.withIndex()) {
            c.marco.visibility = if (i == sonando && ampliado < 0) View.VISIBLE else View.GONE
            sonido(i)
        }
    }

    private fun sonido(i: Int) {
        try { cuadros[i].player?.volume = if (i == sonando) 100 else 0 } catch (e: Exception) { DebugLog.err("MOSAICO sonido", e) }
    }

    private fun abrirTodos() {
        for ((i, c) in cuadros.withIndex()) {
            if (c.player != null) continue
            c.estado.text = "Conectando…"
            try {
                val lib = vlc ?: LibVLC(applicationContext).also { vlc = it }
                val p = MediaPlayer(lib)
                c.player = p
                p.attachViews(c.video, null, false, true)   // TextureView: así un cuadro ampliado tapa a los demás
                p.setEventListener(object : MediaPlayer.EventListener {
                    override fun onEvent(event: MediaPlayer.Event) {
                        val tipo = event.type
                        runOnUiThread {
                            if (c.player !== p) return@runOnUiThread
                            if (tipo == MediaPlayer.Event.Playing || tipo == MediaPlayer.Event.Vout) { c.estado.text = ""; sonido(i) }
                            else if (tipo == MediaPlayer.Event.EncounteredError || tipo == MediaPlayer.Event.EndReached)
                                c.estado.text = "No se pudo ver este canal"
                        }
                    }
                })
                val m = Media(lib, Uri.parse(c.canal.url))
                m.setHWDecoderEnabled(true, false)
                m.addOption(":network-caching=1500")
                p.media = m
                m.release()
                p.play()
            } catch (e: Throwable) {
                DebugLog.add("MOSAICO abrir: " + e.javaClass.simpleName)
                c.estado.text = "No se pudo ver este canal"
            }
        }
    }

    private fun soltarTodos() {
        for (c in cuadros) {
            val p = c.player ?: continue
            c.player = null
            try { p.setEventListener(null); p.stop(); p.detachViews(); p.release() } catch (e: Exception) { DebugLog.err("MOSAICO cerrar", e) }
        }
    }

    // ------------------------------------------------------------------ a la TV

    private fun mostrarBoton() {
        botonTv.text = if (ScreenMirror.active) "⏹ Quitar de la TV" else "📺 Ver en la TV"
        botonTv.visibility = View.VISIBLE
        botonTv.removeCallbacks(ocultar)
        botonTv.postDelayed(ocultar, 4000L)
    }

    private fun alternarTv() {
        if (ScreenMirror.active) {
            ScreenMirror.stop(this)
            duplicoYo = false
            botonTv.text = "📺 Ver en la TV"
            return
        }
        if (TvController.tvIp == null) {
            CastvToast.makeText(this, "Primero elige una TV: Más › Elegir TV", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), PIDE_AUDIO)
            return
        }
        pedirPantalla()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PIDE_AUDIO) pedirPantalla()   // sin permiso se duplica sin sonido
    }

    private fun pedirPantalla() {
        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), PIDE_PANTALLA)
        } catch (e: Exception) {
            DebugLog.err("MOSAICO permiso", e)
            CastvToast.makeText(this, "No se pudo pedir el permiso de pantalla", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PIDE_PANTALLA) return
        if (resultCode == RESULT_OK && data != null) {
            ScreenMirror.start(this, resultCode, data)
            duplicoYo = true
            botonTv.visibility = View.GONE
            CastvToast.makeText(this, "📺 Enviando el mosaico a la TV…", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStart() {
        super.onStart()
        visible = true
        if (cuadros.isNotEmpty()) abrirTodos()
    }

    override fun onStop() {
        visible = false
        soltarTodos()
        super.onStop()
    }

    override fun onDestroy() {
        if (duplicoYo && isFinishing && ScreenMirror.active) ScreenMirror.stop(this)
        soltarTodos()
        try { vlc?.release() } catch (e: Exception) { DebugLog.err("MOSAICO vlc", e) }
        vlc = null
        super.onDestroy()
    }

    companion object {
        private const val PIDE_AUDIO = 7501
        private const val PIDE_PANTALLA = 7502
    }
}
