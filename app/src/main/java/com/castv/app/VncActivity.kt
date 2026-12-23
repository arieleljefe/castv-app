package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * [VNC-50] Casa › «Controlar la PC»: ve la pantalla de una PC con servidor VNC y la maneja como un touchpad, con teclado.
 * La clave no se guarda. VNC no cifra la imagen ni las teclas: solo para la red de casa.
 */
class VncActivity : CastvActivity() {
    private lateinit var lienzo: Lienzo
    private lateinit var teclas: EditText
    private val envios = Executors.newSingleThreadExecutor()
    @Volatile private var proto: VncProto? = null
    private var socket: Socket? = null
    private var arrastrando = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lienzo = Lienzo(this)
        teclas = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            alpha = 0f
            setText(RELLENO)
        }
        teclas.addTextChangedListener(object : TextWatcher {
            private var antes = RELLENO
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { antes = s.toString() }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun afterTextChanged(s: Editable) {
                val ahora = s.toString()
                var igual = 0
                while (igual < antes.length && igual < ahora.length && antes[igual] == ahora[igual]) igual++
                repeat(antes.length - igual) { pulsar(0xFF08) }
                ahora.substring(igual).codePoints().forEach { c ->
                    pulsar(if (c == '\n'.code) 0xFF0D else if (c < 256) c else 0x01000000 + c)
                }
                if (ahora.length < 8 || ahora.length > 200) {   // que siempre quede algo que borrar
                    teclas.removeTextChangedListener(this)
                    teclas.setText(RELLENO)
                    teclas.setSelection(RELLENO.length)
                    teclas.addTextChangedListener(this)
                }
            }
        })
        val barra = LinearLayout(this)
        fun boton(t: String, f: (Button) -> Unit) {
            val b = Button(this)
            b.text = t
            b.isAllCaps = false
            b.setOnClickListener { f(b) }
            barra.addView(b)
        }
        boton("⌨") {
            teclas.requestFocus()
            teclas.setSelection(teclas.text.length)
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(teclas, 0)
        }
        boton("🔍") { lienzo.zoom = if (lienzo.zoom >= 3f) 1f else lienzo.zoom + 1f; lienzo.invalidate() }
        boton("Arrastrar") { b ->
            arrastrando = !arrastrando
            b.text = if (arrastrando) "Soltar" else "Arrastrar"
            raton(if (arrastrando) 1 else 0)
        }
        boton("Clic der.") { clic(4) }
        boton("Esc") { pulsar(0xFF1B) }
        boton("Tab") { pulsar(0xFF09) }
        boton("Win") { pulsar(0xFFEB) }
        boton("Alt+Tab") { combinar(0xFFE9, 0xFF09) }
        boton("Copiar") { combinar(0xFFE3, 'c'.code) }
        boton("Pegar") { combinar(0xFFE3, 'v'.code) }
        for ((t, k) in listOf("←" to 0xFF51, "↑" to 0xFF52, "↓" to 0xFF54, "→" to 0xFF53)) boton(t) { pulsar(k) }

        val raiz = LinearLayout(this)
        raiz.orientation = LinearLayout.VERTICAL
        raiz.setBackgroundColor(Color.BLACK)
        raiz.fitsSystemWindows = true
        raiz.addView(lienzo, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        raiz.addView(teclas, LinearLayout.LayoutParams(1, 1))
        raiz.addView(HorizontalScrollView(this).apply { addView(barra) })
        setContentView(raiz)
        pedirDatos()
    }

    private fun pedirDatos() {
        val sp = getSharedPreferences("castv_vnc", Context.MODE_PRIVATE)
        val caja = LinearLayout(this)
        caja.orientation = LinearLayout.VERTICAL
        val ip = Hojas.campo(this, "Dirección de la PC (192.168.…)", sp.getString("ip", "") ?: "")
        val puerto = Hojas.campo(this, "Puerto", sp.getString("puerto", "5900") ?: "5900")
        puerto.inputType = InputType.TYPE_CLASS_NUMBER
        val clave = Hojas.campo(this, "Clave VNC (no se guarda)")
        clave.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        caja.addView(ip)
        caja.addView(puerto)
        caja.addView(clave)
        Hojas.panel(this, "Controlar la PC", "La PC necesita un servidor VNC encendido. Úsalo solo en la red de casa.",
            Hojas.caja(this, caja), cancelable = false, foco = ip, botones = listOf(
                Hojas.Boton("Conectar") {
                    val h = ip.text.toString().trim()
                    val p = puerto.text.toString().toIntOrNull() ?: 5900
                    sp.edit().putString("ip", h).putString("puerto", p.toString()).apply()
                    conectar(h, p, clave.text.toString())
                },
                Hojas.Boton("Cancelar") { finish() }))
    }

    private fun conectar(host: String, puerto: Int, clave: String) {
        if (host.isEmpty()) { pedirDatos(); return }
        CastvToast.makeText(this, "Conectando…", android.widget.Toast.LENGTH_SHORT).show()
        thread {
            var error: String? = null
            try {
                val s = Socket()
                socket = s
                s.connect(InetSocketAddress(host, puerto), 8000)
                s.soTimeout = 15000
                val p = VncProto(DataInputStream(BufferedInputStream(s.getInputStream(), 65536)), s.getOutputStream())
                p.conectar(clave)
                s.soTimeout = 0   // una pantalla quieta no manda nada
                proto = p
                var imagen: Bitmap? = null
                while (!isDestroyed) {
                    if (!p.atender()) continue
                    var b = imagen
                    if (b == null || b.width != p.ancho || b.height != p.alto) {
                        b = Bitmap.createBitmap(p.ancho, p.alto, Bitmap.Config.ARGB_8888)
                        imagen = b
                    }
                    b.setPixels(p.pixeles, 0, p.ancho, 0, 0, p.ancho, p.alto)
                    val lista = b
                    lienzo.post { lienzo.mostrar(lista) }
                }
            } catch (e: Throwable) {
                DebugLog.add("VNC-50: " + e.javaClass.simpleName)
                error = if (e.javaClass == java.io.IOException::class.java) e.message else "No se pudo conectar o se cortó la conexión"
            }
            proto = null
            try { socket?.close() } catch (e: Exception) { }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) Hojas.panel(this, "Controlar la PC", error ?: "Conexión cerrada", cancelable = false,
                    botones = listOf(Hojas.Boton("Reintentar") { pedirDatos() }, Hojas.Boton("Salir") { finish() }))
            }
        }
    }

    private fun mandar(f: (VncProto) -> Unit) {
        if (envios.isShutdown) return
        envios.execute {
            try { proto?.let(f) } catch (e: Exception) { try { socket?.close() } catch (x: Exception) { } }
        }
    }

    private fun raton(botones: Int) {
        val x = lienzo.cx.toInt()
        val y = lienzo.cy.toInt()
        mandar { it.raton(botones, x, y) }
    }

    private fun clic(boton: Int) { raton(boton); raton(0); if (arrastrando) raton(1) }

    private fun pulsar(k: Int) = mandar { it.tecla(k, true); it.tecla(k, false) }

    private fun combinar(mod: Int, k: Int) = mandar { it.tecla(mod, true); it.tecla(k, true); it.tecla(k, false); it.tecla(mod, false) }

    override fun onDestroy() {
        try { socket?.close() } catch (e: Exception) { }
        envios.shutdown()
        super.onDestroy()
    }

    /** La pantalla de la PC. Un dedo mueve el puntero; toque = clic, mantener = clic derecho, dos dedos = rueda. */
    private inner class Lienzo(c: Context) : View(c) {
        private var img: Bitmap? = null
        var zoom = 1f
        var cx = 0f
        var cy = 0f
        private var escala = 1f
        private val pintura = Paint(Paint.FILTER_BITMAP_FLAG)
        private val marca = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3f }
        private var ux = 0f
        private var uy = 0f
        private var recorrido = 0f
        private var rueda = 0f
        private var dos = false
        private var hecho = false
        private val largo = Runnable { if (!dos && recorrido < 20f) { hecho = true; performHapticFeedback(0); clic(4) } }

        fun mostrar(b: Bitmap) {
            if (img == null) { cx = b.width / 2f; cy = b.height / 2f }
            img = b
            cx = cx.coerceIn(0f, b.width - 1f)
            cy = cy.coerceIn(0f, b.height - 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val b = img ?: return
            escala = minOf(width.toFloat() / b.width, height.toFloat() / b.height) * zoom
            val w = b.width * escala
            val h = b.height * escala
            val x = if (w <= width) (width - w) / 2 else (width / 2 - cx * escala).coerceIn(width - w, 0f)
            val y = if (h <= height) (height - h) / 2 else (height / 2 - cy * escala).coerceIn(height - h, 0f)
            canvas.drawBitmap(b, null, RectF(x, y, x + w, y + h), pintura)
            marca.color = Color.BLACK
            canvas.drawCircle(x + cx * escala, y + cy * escala, 11f, marca)
            marca.color = Color.WHITE
            canvas.drawCircle(x + cx * escala, y + cy * escala, 8f, marca)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val b = img ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    ux = e.x; uy = e.y; recorrido = 0f; rueda = 0f; dos = false; hecho = false
                    postDelayed(largo, 600)
                }
                MotionEvent.ACTION_POINTER_DOWN -> { dos = true; removeCallbacks(largo) }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - ux
                    val dy = e.y - uy
                    ux = e.x; uy = e.y
                    recorrido += kotlin.math.abs(dx) + kotlin.math.abs(dy)
                    if (dos) {
                        rueda += dy
                        while (kotlin.math.abs(rueda) > 40f) {
                            clic(if (rueda > 0) 8 else 16)   // botones 4 (arriba) y 5 (abajo)
                            rueda -= if (rueda > 0) 40f else -40f
                        }
                    } else if (recorrido >= 20f) {
                        cx = (cx + dx * 1.3f / escala).coerceIn(0f, b.width - 1f)
                        cy = (cy + dy * 1.3f / escala).coerceIn(0f, b.height - 1f)
                        raton(if (arrastrando) 1 else 0)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(largo)
                    if (!dos && !hecho && recorrido < 20f) clic(1)
                }
                MotionEvent.ACTION_CANCEL -> removeCallbacks(largo)
            }
            return true
        }
    }

    private companion object {
        const val RELLENO = "                "
    }
}
