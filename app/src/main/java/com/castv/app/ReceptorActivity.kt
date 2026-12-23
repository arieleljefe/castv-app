package com.castv.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import java.net.URL
import kotlin.concurrent.thread

/** [RECEPTOR-52] Casa › «Recibir en este teléfono»: lo que manden se reproduce aquí o se pasa a la TV elegida. */
class ReceptorActivity : CastvActivity(), Receptor.Manos {
    private lateinit var video: VideoView
    private lateinit var foto: ImageView
    private lateinit var texto: TextView
    private var receptor: Receptor? = null
    private val permitidos = HashSet<String>()
    private var preguntando = ""
    private var pendiente: Pair<String, String>? = null   // dirección y datos a la espera de «Aceptar»
    @Volatile private var actual = ""
    private var datos = ""
    @Volatile private var situacion = "NO_MEDIA_PRESENT"
    @Volatile private var pos = 0
    @Volatile private var dur = 0

    private val reloj = object : Runnable {
        override fun run() {
            if (situacion == "PLAYING" || situacion == "PAUSED_PLAYBACK") {
                pos = video.currentPosition
                dur = maxOf(video.duration, 0)
            }
            video.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        video = VideoView(this)
        foto = ImageView(this)
        texto = TextView(this).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = Tipo.FILA
            text = "Esperando…\nElige «CASTV receptor» como destino desde otra app de la misma red."
        }
        val marco = FrameLayout(this)
        val centro = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        marco.addView(video, centro)
        marco.addView(foto, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        marco.addView(texto, FrameLayout.LayoutParams(centro))
        val aTv = Button(this)
        aTv.text = "📺 Pasar a la TV"
        aTv.isAllCaps = false
        aTv.setOnClickListener { pasarALaTv() }
        val raiz = LinearLayout(this)
        raiz.orientation = LinearLayout.VERTICAL
        raiz.setBackgroundColor(Color.BLACK)
        raiz.fitsSystemWindows = true
        raiz.addView(marco, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(aTv)
        setContentView(raiz)
        video.setMediaController(MediaController(this).also { it.setAnchorView(video) })
        video.setOnPreparedListener { texto.visibility = View.GONE; video.start(); situacion = "PLAYING" }
        video.setOnCompletionListener { situacion = "STOPPED" }
        video.setOnErrorListener { _, _, _ -> situacion = "STOPPED"; avisar("Este teléfono no pudo reproducirlo"); true }
        video.post(reloj)
        try { receptor = Receptor(applicationContext, this).also { it.encender() } }
        catch (e: Exception) { DebugLog.err("RECEPTOR-52", e); avisar("No se pudo encender el receptor") }
    }

    override fun onDestroy() {
        receptor?.apagar()
        video.removeCallbacks(reloj)
        super.onDestroy()
    }

    private fun avisar(m: String) { texto.visibility = View.VISIBLE; texto.text = m }

    /** La primera vez que alguien manda algo se pregunta; las órdenes de quien no está aceptado se ignoran. */
    override fun cargar(url: String, datos: String, de: String) = runOnUiThread {
        if (isFinishing) return@runOnUiThread
        if (de in permitidos) { poner(url, datos); return@runOnUiThread }
        pendiente = url to datos
        if (preguntando.isNotEmpty()) return@runOnUiThread
        preguntando = de
        Hojas.confirm(this, "¿Recibir de $de?", "Quiere reproducir algo en este teléfono. Acepta solo si conoces ese equipo.", "Aceptar",
            onCancel = { preguntando = ""; pendiente = null }) {
            permitidos.add(preguntando)
            preguntando = ""
            pendiente?.let { poner(it.first, it.second) }
            pendiente = null
        }
    }

    private fun mime(): String {
        val m = Regex("protocolInfo=\"[^:\"]*:[^:\"]*:([^:\"]+):").find(datos)?.groupValues?.get(1)
        if (m != null) return m
        return when (actual.substringBefore('?').substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "mp3" -> "audio/mpeg"
            "m3u8" -> "application/vnd.apple.mpegurl"
            else -> "video/mp4"
        }
    }

    private fun poner(url: String, meta: String) {
        actual = url
        datos = meta
        pos = 0
        dur = 0
        video.stopPlayback()
        foto.setImageDrawable(null)
        if (mime().startsWith("image/")) {
            video.visibility = View.GONE
            avisar("Cargando la foto…")
            thread {
                val b = try {
                    val c = URL(url).openConnection().apply { connectTimeout = 8000; readTimeout = 15000 }
                    val bytes = c.getInputStream().use { it.readBytes() }
                    val o = BitmapFactory.Options()
                    o.inSampleSize = if (bytes.size > 6_000_000) 4 else if (bytes.size > 2_000_000) 2 else 1
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                } catch (e: Throwable) { null }
                runOnUiThread {
                    if (actual != url) return@runOnUiThread
                    if (b == null) avisar("No se pudo abrir la foto")
                    else { texto.visibility = View.GONE; foto.setImageBitmap(b); situacion = "PLAYING" }
                }
            }
        } else {
            video.visibility = View.VISIBLE
            avisar("Cargando…")
            situacion = "TRANSITIONING"
            video.setVideoURI(Uri.parse(url))
        }
    }

    override fun orden(accion: String, ms: Int, de: String) = runOnUiThread {
        if (de !in permitidos || actual.isEmpty()) return@runOnUiThread
        when (accion) {
            "Play" -> if (situacion == "STOPPED") poner(actual, datos) else if (situacion == "PAUSED_PLAYBACK") { video.start(); situacion = "PLAYING" }
            "Pause" -> if (situacion == "PLAYING") { video.pause(); situacion = "PAUSED_PLAYBACK" }
            "Stop" -> { video.stopPlayback(); foto.setImageDrawable(null); situacion = "STOPPED"; pos = 0; avisar("Detenido") }
            "Seek" -> video.seekTo(ms)
        }
    }

    override fun estado(): String = situacion
    override fun posicion(): Pair<Int, Int> = pos to dur
    override fun url(): String = actual

    override fun volumen(nuevo: Int?): Int {
        val a = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (nuevo != null) a.setStreamVolume(AudioManager.STREAM_MUSIC, nuevo * max / 100, 0)
        return a.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun pasarALaTv() {
        val url = actual
        if (url.isEmpty()) { avisar("Todavía no ha llegado nada"); return }
        if (TvController.tvIp == null) { CastvToast.makeText(this, "Elige primero la TV (Más › Elegir TV)", android.widget.Toast.LENGTH_LONG).show(); return }
        val tipo = mime()
        thread {
            val ok = try { TvController.setUriAndPlay(url, "Recibido en CASTV", tipo, tipo.startsWith("audio/")) }
            catch (e: Exception) { DebugLog.err("RECEPTOR-52 TV", e); false }
            runOnUiThread {
                if (ok) { video.stopPlayback(); situacion = "STOPPED"; avisar("En la TV. Deja abierto el equipo que lo envió.") }
                else CastvToast.makeText(this, "La TV no lo aceptó", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}
