package com.castv.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * [MAPA-CAMARAS-1] Plano de la casa con cada cámara en su sitio: tocar una para verla o mandarla a la TV. El plano es una
 * foto o dibujo del teléfono (o un fondo cuadriculado). Se guarda en `castv_mapa`, solo en el teléfono.
 */
object MapaCamaras {
    /** De un toque a la posición dentro del plano, de 0 a 1. */
    fun aPlano(toque: Float, inicio: Float, largo: Float): Float =
        if (largo <= 0f) 0f else ((toque - inicio) / largo).coerceIn(0f, 1f)

    private fun sp(c: Context) = c.getSharedPreferences("castv_mapa", Context.MODE_PRIVATE)

    fun plano(c: Context): String = sp(c).getString("plano", "") ?: ""
    fun ponerPlano(c: Context, nombre: String) = sp(c).edit().putString("plano", nombre).apply()

    fun posicion(c: Context, camId: String): Pair<Float, Float>? {
        val s = sp(c).getString("pos_$camId", null)?.split(",") ?: return null
        val x = s.getOrNull(0)?.toFloatOrNull() ?: return null
        val y = s.getOrNull(1)?.toFloatOrNull() ?: return null
        return x to y
    }

    fun poner(c: Context, camId: String, x: Float, y: Float) = sp(c).edit().putString("pos_$camId", "$x,$y").apply()
    fun quitar(c: Context, camId: String) = sp(c).edit().remove("pos_$camId").apply()
}

class MapaCamarasActivity : CastvActivity() {

    private lateinit var plano: Plano
    private lateinit var ayuda: TextView
    private var colocando: String? = null

    private val elegirPlano = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val app = applicationContext
            Thread {
                val nombre = InventarioRed.copiarFoto(app, uri, 1280)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (nombre == null) aviso("No se pudo usar esa imagen") else {
                        val antes = MapaCamaras.plano(this)
                        if (antes.isNotEmpty()) InventarioRed.archivoFoto(this, antes).delete()
                        MapaCamaras.ponerPlano(this, nombre)
                        plano.cargar()
                    }
                }
            }.start()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun aviso(m: String) = CastvToast.makeText(this, m, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this) || Perms.blocks(this, 34)) { finish(); return }
        Store.init(this)
        Themes.apply(this)
        val texto = ContextCompat.getColor(this, R.color.vlc_text)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        fun boton(t: String, alTocar: () -> Unit): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = Tipo.SECUNDARIO
            v.setTypeface(null, Typeface.BOLD)
            v.setTextColor(texto)
            v.gravity = Gravity.CENTER
            v.minHeight = dp(48)
            v.setPadding(dp(12), 0, dp(12), 0)
            v.setOnClickListener { alTocar() }
            return v
        }

        val cabeza = LinearLayout(this)
        cabeza.gravity = Gravity.CENTER_VERTICAL
        cabeza.addView(boton("←") { finish() }.apply { contentDescription = "Atrás" })
        cabeza.addView(TextView(this).apply {
            text = "Plano de la casa"
            textSize = Tipo.PANTALLA
            setTypeface(null, Typeface.BOLD)
            setTextColor(texto)
        })
        root.addView(cabeza)

        ayuda = TextView(this)
        ayuda.textSize = Tipo.METADATO
        ayuda.setTextColor(texto)
        ayuda.setPadding(dp(16), dp(4), dp(16), dp(4))
        root.addView(ayuda)

        plano = Plano(this)
        root.addView(plano, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val barra = LinearLayout(this)
        barra.addView(boton("➕ Colocar cámara") { elegirCamara() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        barra.addView(boton("🖼 Cambiar plano") { menuPlano() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(barra)
        setContentView(root)
        plano.cargar()
        contar()
    }

    override fun onResume() {
        super.onResume()
        if (::plano.isInitialized) { plano.invalidate(); contar() }
    }

    private fun contar() {
        val puestas = Cameras.all(this).count { MapaCamaras.posicion(this, it.id) != null }
        ayuda.text = if (puestas == 0) "Toca «Colocar cámara» y luego el lugar del plano." else "Toca una cámara para verla o enviarla a la TV."
    }

    private fun elegirCamara() {
        val camaras = Cameras.all(this)
        if (camaras.isEmpty()) { aviso("Primero añade una cámara"); return }
        Hojas.menu(this, "¿Cuál colocas?", camaras.map {
            it.name to (if (MapaCamaras.posicion(this, it.id) == null) "Sin colocar" else "Ya está en el plano: se moverá")
        }) { i -> empezar(camaras[i].id, camaras[i].name) }
    }

    private fun empezar(id: String, nombre: String) {
        colocando = id
        ayuda.text = "Toca en el plano dónde está «$nombre»."
    }

    private fun menuPlano() {
        Hojas.menu(this, "Plano", listOf("Elegir una imagen" to "Foto o dibujo de tu casa", "Fondo cuadriculado" to "Sin imagen")) { i ->
            if (i == 0) {
                try { elegirPlano.launch("image/*") } catch (e: Exception) { aviso("No hay una app para elegir fotos") }
            } else {
                val antes = MapaCamaras.plano(this)
                if (antes.isNotEmpty()) InventarioRed.archivoFoto(this, antes).delete()
                MapaCamaras.ponerPlano(this, "")
                plano.cargar()
            }
        }
    }

    private fun abrir(id: String, aLaTv: Boolean) {
        startActivity(Intent(this, CameraViewActivity::class.java).putExtra("cam_id", id).putExtra("a_tv", aLaTv))
    }

    private fun menuCamara(c: Cameras.Cam) {
        Hojas.menu(this, c.name, listOf("▶ Ver" to "En el teléfono", "📺 Ver en la TV" to "", "Mover" to "", "Quitar del plano" to "La cámara no se borra")) { i ->
            when (i) {
                0 -> abrir(c.id, false)
                1 -> abrir(c.id, true)
                2 -> empezar(c.id, c.name)
                else -> { MapaCamaras.quitar(this, c.id); plano.invalidate(); contar() }
            }
        }
    }

    private inner class Plano(c: Context) : View(c) {
        private var imagen: Bitmap? = null
        private val caja = RectF()
        private val pintura = Paint(Paint.ANTI_ALIAS_FLAG)
        private val acento = Themes.accentNow(this@MapaCamarasActivity)
        private val fondo = Themes.color(this@MapaCamarasActivity, R.attr.castvSurface)
        private val linea = Themes.color(this@MapaCamarasActivity, R.attr.castvStroke)
        private val texto = ContextCompat.getColor(c, R.color.vlc_text)

        fun cargar() {
            val n = MapaCamaras.plano(context)
            imagen = if (n.isEmpty()) null else BitmapFactory.decodeFile(InventarioRed.archivoFoto(context, n).path)
            invalidate()
        }

        private fun medir() {
            val m = dp(12).toFloat()
            val w = width - 2 * m
            val h = height - 2 * m
            val prop = imagen?.let { it.width.toFloat() / it.height } ?: 1f
            var cw = w
            var ch = cw / prop
            if (ch > h) { ch = h; cw = ch * prop }
            caja.set((width - cw) / 2, (height - ch) / 2, (width + cw) / 2, (height + ch) / 2)
        }

        override fun onDraw(canvas: Canvas) {
            medir()
            val img = imagen
            pintura.style = Paint.Style.FILL
            if (img != null) canvas.drawBitmap(img, null, caja, pintura) else {
                pintura.color = fondo
                canvas.drawRect(caja, pintura)
                pintura.color = linea
                pintura.strokeWidth = dp(1).toFloat()
                for (i in 0..8) {
                    val x = caja.left + caja.width() * i / 8
                    val y = caja.top + caja.height() * i / 8
                    canvas.drawLine(x, caja.top, x, caja.bottom, pintura)
                    canvas.drawLine(caja.left, y, caja.right, y, pintura)
                }
            }
            pintura.textAlign = Paint.Align.CENTER
            pintura.textSize = dp(13).toFloat()
            for (cam in Cameras.all(context)) {
                val p = MapaCamaras.posicion(context, cam.id) ?: continue
                val x = caja.left + p.first * caja.width()
                val y = caja.top + p.second * caja.height()
                pintura.color = acento
                canvas.drawCircle(x, y, dp(14).toFloat(), pintura)
                val ancho = pintura.measureText(cam.name) / 2 + dp(6)
                pintura.color = fondo
                canvas.drawRoundRect(x - ancho, y + dp(17), x + ancho, y + dp(36), dp(8).toFloat(), dp(8).toFloat(), pintura)
                pintura.color = texto
                canvas.drawText(cam.name, x, y + dp(31), pintura)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_DOWN) return true
            if (e.action != MotionEvent.ACTION_UP) return false
            medir()
            val id = colocando
            if (id != null) {
                if (!caja.contains(e.x, e.y)) return true
                MapaCamaras.poner(context, id, MapaCamaras.aPlano(e.x, caja.left, caja.width()), MapaCamaras.aPlano(e.y, caja.top, caja.height()))
                colocando = null
                invalidate()
                contar()
                return true
            }
            val radio = dp(28).toFloat()
            val cerca = Cameras.all(context).mapNotNull { cam ->
                val p = MapaCamaras.posicion(context, cam.id) ?: return@mapNotNull null
                val dx = caja.left + p.first * caja.width() - e.x
                val dy = caja.top + p.second * caja.height() - e.y
                val d = dx * dx + dy * dy
                if (d <= radio * radio) cam to d else null
            }.minByOrNull { it.second }
            if (cerca != null) menuCamara(cerca.first)
            return true
        }
    }
}
