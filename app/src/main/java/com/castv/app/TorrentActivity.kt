package com.castv.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

/** [MAGNET-53] Casa › «Magnet a la TV»: pegar un magnet, elegir el video y verlo en la TV mientras baja. */
class TorrentActivity : CastvActivity() {
    private lateinit var campo: EditText
    private lateinit var texto: TextView
    private lateinit var lista: LinearLayout
    @Volatile private var turno = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.blocks(this, 91) || Perms.blocks(this, 91)) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        campo = EditText(this).apply {
            hint = "magnet:?xt=urn:btih:…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        texto = TextView(this).apply {
            textSize = Tipo.FILA
            gravity = Gravity.CENTER
            text = "Solo contenido propio o libre. Mientras baja, también se comparte y tu IP es visible."
        }
        lista = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            setPadding(32, 32, 32, 32)
        }
        raiz.addView(campo)
        raiz.addView(boton("Buscar videos") { buscar() })
        raiz.addView(texto)
        raiz.addView(ScrollView(this).apply { addView(lista) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(boton("Parar y borrar") { parar(); texto.text = "Detenido y borrado" })
        setContentView(raiz)
        intent?.dataString?.let { campo.setText(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.dataString?.let { campo.setText(it) }
    }

    override fun onDestroy() {
        if (isFinishing) parar()
        super.onDestroy()
    }

    private fun boton(t: String, f: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { f() }
    }

    private fun parar() {
        turno++
        if (!::lista.isInitialized) return
        lista.removeAllViews()
        val c = applicationContext
        thread { TorrentStream.parar(c) }
    }

    private fun buscar() {
        val magnet = TorrentLogica.magnet(campo.text.toString())
        if (magnet == null) { texto.text = "Eso no es un enlace magnet"; return }
        lista.removeAllViews()
        texto.text = "Buscando quién lo comparte… (hasta 90 s)"
        val yo = ++turno
        val c = applicationContext
        thread {
            try {
                val videos = TorrentStream.abrir(c, magnet)
                runOnUiThread {
                    if (yo != turno) return@runOnUiThread
                    texto.text = if (videos.isEmpty()) "No trae ningún video" else "Elige el video:"
                    videos.forEach { v -> lista.addView(boton("${v.nombre} · ${v.bytes / (1024 * 1024)} MB") { reproducir(v) }) }
                }
            } catch (e: Throwable) { fallo(yo, e) }
        }
    }

    private fun fallo(yo: Int, e: Throwable) {
        DebugLog.add("MAGNET-53: ${e.javaClass.simpleName}: ${e.message}")
        runOnUiThread { if (yo == turno) texto.text = e.message ?: "No se pudo" }
    }

    private fun reproducir(v: TorrentStream.Video) {
        val ip = CastvNet.localIpAddress(TvController.tvIp)
        if (TvController.tvIp == null) { texto.text = "Elige primero la TV (Más › Elegir TV)"; return }
        if (ip == null || ServerState.error != null) { texto.text = "Sin Wi-Fi o sin servidor"; return }
        lista.removeAllViews()
        texto.text = "Empezando…"
        val yo = ++turno
        val c = applicationContext
        thread {
            try {
                val a = TorrentStream.empezar(c, v)
                while (yo == turno) {
                    val (pct, kbs) = TorrentStream.arranque(a)
                    runOnUiThread { if (yo == turno) texto.text = "Preparando: $pct % · $kbs KB/s" }
                    if (pct >= 100) break
                    Thread.sleep(1000)
                }
                if (yo != turno) return@thread
                val url = "http://$ip:${MediaServer.port()}/torrent/${a.clave}.${TorrentLogica.ext(a.nombre)}"
                val ok = TvController.setUriAndPlay(url, a.nombre, a.mime, false)
                runOnUiThread {
                    if (yo == turno) texto.text = if (ok) "📺 En la TV. Deja esta pantalla abierta." else "La TV no aceptó ese formato"
                }
            } catch (e: Throwable) { fallo(yo, e) }
        }
    }
}
