package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** [FTP-1] Más › «Compartir con PC»: enciende el servidor FTP del teléfono mientras esta pantalla siga abierta. */
class FtpActivity : CastvActivity() {

    private var server: FtpServer? = null
    private lateinit var estado: TextView
    private lateinit var datos: TextView
    private lateinit var actividad: TextView
    private lateinit var boton: Button
    private var direccion = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val txt = ContextCompat.getColor(this, R.color.vlc_text)
        val muted = ContextCompat.getColor(this, R.color.vlc_muted)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        root.addView(DevUi.header(this, "Compartir con PC", "Pasa archivos por tu Wi-Fi con FTP"))

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16), dp(8), dp(16), dp(16))
        fun texto(size: Float, color: Int): TextView {
            val t = TextView(this)
            t.textSize = size
            t.setTextColor(color)
            return t
        }
        fun tarjeta(t: TextView) {
            t.background = DevUi.card(this)
            t.setPadding(dp(16), dp(14), dp(16), dp(14))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(10)
            body.addView(t, lp)
        }
        estado = texto(16f, txt)
        tarjeta(estado)
        datos = texto(15f, txt)
        datos.setTextIsSelectable(true)
        tarjeta(datos)

        boton = Button(this)
        DevUi.pill(boton)
        boton.setOnClickListener { if (server == null) encender() else apagar() }
        body.addView(boton)
        val copiar = Button(this)
        copiar.text = "Copiar dirección"
        DevUi.pill(copiar)
        copiar.setOnClickListener {
            if (direccion.isEmpty()) aviso("Primero enciende el servidor")
            else try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FTP", direccion))
                aviso("Dirección copiada")
            } catch (e: Exception) { aviso("No se pudo copiar") }
        }
        val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        clp.topMargin = dp(8)
        body.addView(copiar, clp)

        val ayuda = texto(13f, muted)
        ayuda.text = "En la PC: escribe la dirección en el Explorador de archivos (o usa FileZilla en modo pasivo).\n" +
            "Para enviar al teléfono, copia dentro de «Recibidos». CASTV no borra ni reemplaza nada.\n" +
            "FTP no cifra: úsalo solo en tu Wi-Fi. Se apaga al salir de esta pantalla."
        ayuda.setPadding(0, dp(12), 0, dp(12))
        body.addView(ayuda)
        actividad = texto(12f, muted)
        body.addView(actividad)

        val scroll = ScrollView(this)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        pintarApagado()
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        super.onDestroy()
    }

    private fun aviso(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun pintarApagado() {
        direccion = ""
        estado.text = "○ Apagado"
        datos.text = "Al encenderlo verás aquí la dirección, el usuario y la clave."
        boton.text = "Encender"
    }

    /** Carpeta de llegada: Download/CASTV si Android deja escribir ahí; si no, la carpeta propia de la app. */
    private fun carpetaRecibidos(): File {
        val publica = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CASTV")
        val sirve = try {
            publica.mkdirs()
            val prueba = File.createTempFile("castv", ".tmp", publica)
            prueba.delete()
            true
        } catch (e: Exception) { false }
        if (sirve) return publica
        val propia = File(getExternalFilesDir(null) ?: filesDir, "Recibidos")
        propia.mkdirs()
        return propia
    }

    private fun encender() {
        val ip = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
        if (ip == null) { aviso("Conecta el teléfono a un Wi-Fi"); return }
        val recibidos = carpetaRecibidos()
        val carpetas = LinkedHashMap<String, File>()
        for ((nombre, tipo) in listOf(
            "Musica" to Environment.DIRECTORY_MUSIC, "Videos" to Environment.DIRECTORY_MOVIES,
            "Camara" to Environment.DIRECTORY_DCIM, "Descargas" to Environment.DIRECTORY_DOWNLOADS)) {
            val f = Environment.getExternalStoragePublicDirectory(tipo)
            if (f.isDirectory) carpetas[nombre] = f
        }
        carpetas["Recibidos"] = recibidos
        val clave = (100000 + SecureRandom().nextInt(900000)).toString()
        val s = FtpServer(ip, "castv", clave, carpetas, "Recibidos") { m ->
            DebugLog.add("FTP: $m")
            runOnUiThread { if (!isDestroyed) anotar(m) }
        }
        val puerto = s.start()
        if (puerto == null) { aviso("No se pudo abrir el servidor"); return }
        server = s
        direccion = "ftp://$ip:$puerto"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        estado.text = "● Encendido"
        datos.text = "Dirección: $direccion\nUsuario: castv\nClave: $clave\n\nLos archivos que envíes llegan a:\n" +
            recibidos.absolutePath +
            (if (Build.VERSION.SDK_INT >= 30) "\n\nAndroid puede ocultar en estas carpetas archivos que no sean de audio o video." else "")
        boton.text = "Apagar"
    }

    private fun apagar() {
        server?.stop()
        server = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        pintarApagado()
    }

    private fun anotar(m: String) {
        val hora = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        actividad.text = (listOf("$hora  $m") + actividad.text.toString().split('\n').filter { it.isNotEmpty() })
            .take(30).joinToString("\n")
    }
}
