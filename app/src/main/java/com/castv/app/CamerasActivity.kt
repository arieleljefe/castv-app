package com.castv.app

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * [CAMARAS-1] Más › Cámaras: lista de cámaras RTSP (las que halló el barrido de red u otras). Tocar una abre el directo.
 * Los datos viven en `castv_cams` (fuera de los respaldos; la contraseña va cifrada, ver [CamVault]).
 */
class CamerasActivity : CastvActivity() {

    private lateinit var list: LinearLayout
    private var addBtn: TextView? = null   // [CAMARAS-PULIDO-3] relleno solo cuando aún no hay cámaras
    private var todasBtn: View? = null   // [CAMARAS-GRID-1] solo con 2 o más cámaras

    private var txtColor = Color.BLACK
    private var mutedColor = Color.GRAY
    private var accent = Color.BLUE
    private var surface = Color.WHITE
    private var line = Color.LTGRAY

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this)) {   // [INVITADO-17] ni desde un atajo, la búsqueda ni otra pantalla
            android.widget.Toast.makeText(this, "🔒 Modo invitado: no disponible", android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        Store.init(this)
        Themes.apply(this)
        CamCrash.install(this)   // [CAMARAS-4]

        txtColor = ContextCompat.getColor(this, R.color.vlc_text)
        mutedColor = ContextCompat.getColor(this, R.color.vlc_muted)
        accent = Themes.accentNow(this)
        surface = Themes.color(this, R.attr.castvSurface)
        line = Themes.color(this, R.attr.castvStroke)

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

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(8), dp(8), dp(16), dp(4))
        val back = TextView(this)
        back.text = "←"
        back.textSize = Tipo.GRANDE
        back.setTextColor(txtColor)
        back.gravity = Gravity.CENTER
        back.contentDescription = "Atrás"
        back.setPadding(dp(12), dp(4), dp(12), dp(4))
        back.minWidth = dp(48)   // [CAMARAS-PULIDO-1]
        back.minHeight = dp(48)
        back.setOnClickListener { finish() }
        header.addView(back)
        val title = TextView(this)
        title.text = "Cámaras"
        title.textSize = Tipo.PANTALLA
        title.setTypeface(null, Typeface.BOLD)
        title.setTextColor(txtColor)
        header.addView(title)
        // [MAPA-CAMARAS-1] a la derecha del título
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val mapa = TextView(this)
        mapa.text = "🗺 Plano"
        mapa.textSize = Tipo.SECUNDARIO
        mapa.setTextColor(txtColor)
        mapa.gravity = Gravity.CENTER
        mapa.minHeight = dp(48)
        mapa.setPadding(dp(12), 0, dp(4), 0)
        mapa.setOnClickListener { startActivity(Intent(this, MapaCamarasActivity::class.java)) }
        header.addView(mapa)
        root.addView(header)

        val info = TextView(this)
        info.textSize = Tipo.METADATO
        info.setTextColor(mutedColor)
        info.setPadding(dp(16), 0, dp(16), dp(8))
        // [CAMARAS-PULIDO-2] sombra suave del texto para leerlo sobre el fondo con imagen (la transparencia no se toca, R14)
        info.setShadowLayer(dp(3).toFloat(), 0f, dp(1).toFloat(), if (night) 0xCC000000.toInt() else 0xCCFFFFFF.toInt())
        info.text = "Toca una cámara para verla en directo; el ⋮ de cada una sirve para editarla o quitarla. Funcionan con la misma Wi-Fi o, fuera de casa, por una VPN (mira «Ver mis cámaras desde fuera»). La contraseña se guarda cifrada en este teléfono y no viaja en los respaldos."
        root.addView(info)

        val add = pill("＋ Añadir cámara", true) { editDialog(null, "", "") }
        addBtn = add
        val acciones = LinearLayout(this)   // [CAMARAS-PULIDO-4] «Añadir» y «Ver todas» en una sola fila
        acciones.orientation = LinearLayout.HORIZONTAL
        val alp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        acciones.addView(add, alp)
        val todas = pill("▦ Ver todas", false) { startActivity(Intent(this, CameraGridActivity::class.java)) }   // [CAMARAS-GRID-1]
        val tlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tlp.marginStart = dp(8)
        todas.visibility = if (Cameras.count(this) >= 2) View.VISIBLE else View.GONE
        todasBtn = todas
        acciones.addView(todas, tlp)
        val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        flp.setMargins(dp(12), 0, dp(12), dp(4))
        root.addView(acciones, flp)

        // [CAMARAS-REMOTO-1] asistente para verlas desde fuera de casa (por VPN)
        val fuera = pill("🌐 Ver mis cámaras desde fuera", false) { asistenteFuera() }
        val ulp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        ulp.setMargins(dp(12), dp(4), dp(12), dp(4))
        root.addView(fuera, ulp)

        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(8), dp(12), dp(8))
        val scroll = ScrollView(this)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        render()

        // Desde «Usar como cámara» (Barrido de red) o «Añadir cámara…» (Más)
        if (savedInstanceState == null) {
            val ip = intent.getStringExtra("add_ip")
            if (ip != null) list.post { editDialog(null, ip, intent.getStringExtra("add_name") ?: "") }
            else if (intent.getBooleanExtra("add", false)) list.post { editDialog(null, "", "") }
        }
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        list.removeAllViews()
        crashCard()   // [CAMARAS-4]
        val cams = Cameras.all(this)
        todasBtn?.visibility = if (cams.size >= 2) View.VISIBLE else View.GONE   // [CAMARAS-GRID-1]
        addBtn?.let { estilo(it, cams.isEmpty()); it.text = if (cams.size >= 2) "＋ Añadir" else "＋ Añadir cámara" }   // [CAMARAS-PULIDO-4] texto corto si comparte fila   // [CAMARAS-PULIDO-3] con cámaras, «Ver» manda y «Añadir» queda en contorno
        if (cams.isEmpty()) {
            list.addView(vacio())   // [UI-VACIOS-1]
            return
        }
        for (c in cams) list.addView(card(c))
    }

    /** [UI-VACIOS-1] Pantalla vacía con icono, título y pasos (antes una sola línea de texto). */
    private fun vacio(): View {
        return Estados.bloque(this, R.drawable.ic_mas_camera, "Aún no hay cámaras",
            "1. Toca «＋ Añadir cámara» y escribe su IP (puerto 554).\n2. ¿No la sabes? Búscala en Ajustes › Avanzado › Desarrollo › Red y TVs y toca «Usar como cámara».")
    }

    /** [CAMARAS-4] Si la app se cerró sola usando las cámaras, muestra el motivo para copiarlo. */
    private fun crashCard() {
        val txt = CamCrash.last(this) ?: return
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(10), dp(14), dp(10))
        val g = GradientDrawable()
        g.cornerRadius = dp(16).toFloat()
        g.setColor(surface)
        g.setStroke(dp(1), accent)
        box.background = g
        val t1 = TextView(this)
        t1.text = "⚠ La app se cerró sola la última vez"
        t1.textSize = Tipo.SECUNDARIO
        t1.setTypeface(null, Typeface.BOLD)
        t1.setTextColor(txtColor)
        box.addView(t1)
        val t2 = TextView(this)
        t2.text = txt.take(1500)
        t2.textSize = Tipo.METADATO
        t2.typeface = Typeface.MONOSPACE
        t2.setTextColor(mutedColor)
        t2.setTextIsSelectable(true)
        t2.setPadding(0, dp(6), 0, dp(6))
        box.addView(t2)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val copy = pill("Copiar", true) {
            try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Cierre", txt))
                toast("📋 Copiado")
            } catch (e: Exception) { toast("No se pudo copiar") }
        }
        copy.textSize = Tipo.SECUNDARIO
        row.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val drop = pill("Descartar", false) { CamCrash.clear(this); render() }
        drop.textSize = Tipo.SECUNDARIO
        val dl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        dl.marginStart = dp(8)
        row.addView(drop, dl)
        box.addView(row)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)
        list.addView(box, lp)
    }

    /** [CAMARAS-PULIDO-1] Tarjeta con icono, nombre, marca y calidad, IP y estado en la red (comprobado al abrir). */
    private fun card(c: Cameras.Cam): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(10), dp(8), dp(10))
        val g = GradientDrawable()
        g.cornerRadius = dp(16).toFloat()
        g.setColor(surface)
        g.setStroke(dp(1), line)
        box.background = g

        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val ic = android.widget.ImageView(this)
        ic.setImageResource(R.drawable.ic_mas_camera)
        ic.setColorFilter(accent)
        ic.setPadding(dp(10), dp(10), dp(10), dp(10))
        val bg = GradientDrawable()
        bg.shape = GradientDrawable.OVAL
        bg.setColor((accent and 0x00FFFFFF) or 0x26000000)
        ic.background = bg
        // [CAMARAS-MINI-1] con miniatura guardada, la imagen reemplaza al icono (16:9, esquinas redondeadas)
        val th = CamThumbs.load(this, c.id)
        if (th != null) {
            ic.setImageBitmap(th)
            ic.clearColorFilter()
            ic.setPadding(0, 0, 0, 0)
            ic.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            val tb = GradientDrawable()
            tb.cornerRadius = dp(10).toFloat()
            tb.setColor(0xFF111111.toInt())
            ic.background = tb
            ic.clipToOutline = true
            ic.contentDescription = "Última imagen de " + c.name
        }
        head.addView(ic, LinearLayout.LayoutParams(if (th != null) dp(88) else dp(44), if (th != null) dp(50) else dp(44)))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this)
        t1.text = c.name
        t1.textSize = Tipo.FILA
        t1.setTypeface(null, Typeface.BOLD)
        t1.setTextColor(txtColor)
        t1.maxLines = 1
        t1.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(t1)
        val t2 = TextView(this)
        t2.text = c.brand + (if (Cameras.hasSub(c)) (if (c.sub) " · calidad ligera" else " · calidad alta") else "")
        t2.textSize = Tipo.SECUNDARIO
        t2.setTextColor(mutedColor)
        t2.maxLines = 1
        t2.ellipsize = android.text.TextUtils.TruncateAt.END
        col.addView(t2)
        val t3 = TextView(this)
        t3.text = c.ip + ":" + c.port
        t3.textSize = Tipo.METADATO
        t3.typeface = Typeface.MONOSPACE
        t3.setTextColor(mutedColor)
        col.addView(t3)
        val st = TextView(this)
        st.text = "● Comprobando…"
        st.textSize = Tipo.METADATO
        st.setTextColor(mutedColor)
        st.setPadding(0, dp(2), 0, 0)
        col.addView(st)
        val cl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        cl.marginStart = dp(12)
        head.addView(col, cl)
        // [CAMARAS-PULIDO-2] Editar y Quitar pasan a un menú ⋮ (antes tres botones iguales por tarjeta)
        val more = TextView(this)
        more.text = "⋮"
        more.textSize = Tipo.GRANDE
        more.setTextColor(txtColor)
        more.gravity = Gravity.CENTER
        more.contentDescription = "Más opciones de " + c.name
        more.setOnClickListener { opciones(c) }
        head.addView(more, LinearLayout.LayoutParams(dp(48), dp(48)))
        box.addView(head)
        comprobar(c, st)

        // [CAMARAS-PULIDO-4] sin botón «Ver»: toda la tarjeta abre el directo (el texto de arriba lo explica)
        box.setOnClickListener { openCam(c) }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10)
        box.layoutParams = lp
        return box
    }

    /** [CAMARAS-PULIDO-2] Menú ⋮ de una cámara: Editar o Quitar (Quitar sigue pidiendo confirmación). */
    private fun opciones(c: Cameras.Cam) {
        val vigila = if (CamAlertaService.activa == c.id) "Dejar de vigilar" else "Vigilar movimiento"
        val graba = if (GrabacionService.graba(c.id)) "Dejar de grabar" else "Grabar en el teléfono"   // [PUENTE-1]
        val base = arrayListOf(vigila, graba, "Ver grabaciones", "Editar")
        if (CamThumbs.has(this, c.id)) base.add("Borrar miniatura")
        base.add("Quitar")
        val items = base.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(c.name)
            .setItems(items) { _, i ->
                when (items[i]) {
                    "Vigilar movimiento" -> pedirVigilar(c)
                    "Dejar de vigilar" -> CamAlertaService.stop(this)
                    "Grabar en el teléfono" -> pedirGrabar(c)
                    "Dejar de grabar" -> { GrabacionService.stopCam(this, c.id); toast("Dejó de grabar") }
                    "Ver grabaciones" -> lineaDeTiempo(c, null)   // [GRABAR-LINEA-1]
                    "Editar" -> editDialog(c, "", "")
                    "Borrar miniatura" -> { CamThumbs.remove(this, c.id); render() }
                    else -> askRemove(c)
                }
            }
            .show()
    }

    /** [CAMARAS-ALERTA-1a] Pide la sensibilidad (y el permiso de avisos) y arranca la vigilancia de una cámara. */
    private fun pedirVigilar(c: Cameras.Cam) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7311)
            toast("Permite los avisos y vuelve a tocar «Vigilar movimiento»")
            return
        }
        // [VIGILAR-RECORDAR-1] si esta cámara ya se vigiló, se ofrece repetir la misma elección
        val previa = AlertaReglas.decodificar(vigPrefs().getString("vig_" + c.id, null))
        if (previa != null) {
            AlertDialog.Builder(this)
                .setTitle("Vigilar " + c.name)
                .setMessage("La última vez:\n" + AlertaReglas.resumen(previa))
                .setPositiveButton("Usar esto") { _, _ -> vigilar(c, previa[0], previa[1], previa[2], previa[3], previa[4]) }
                .setNegativeButton("Elegir de nuevo") { _, _ -> pedirSensibilidad(c) }
                .setNeutralButton("Cancelar", null)
                .show()
            return
        }
        pedirSensibilidad(c)
    }

    private fun pedirSensibilidad(c: Cameras.Cam) {
        AlertDialog.Builder(this)
            .setTitle("Vigilar " + c.name)
            .setItems(AlertaReglas.sensibilidades) { _, i -> pedirModo(c, i) }
            .show()
    }

    /** [VIGILAR-RECORDAR-1] Lo último elegido para vigilar, por cámara; solo números, nada se manda a la red. */
    private fun vigPrefs() = getSharedPreferences("vigilar_cam", MODE_PRIVATE)

    /** [CAMARAS-ALERTA-2b] Avisar con cualquier movimiento o solo si es persona o vehículo. */
    private fun pedirModo(c: Cameras.Cam, sens: Int) {
        AlertDialog.Builder(this)
            .setTitle("Avisar con")
            .setItems(AlertaReglas.modos) { _, m -> pedirZona(c, sens, m) }
            .show()
    }

    /** [CAMARAS-ALERTA-2a] Qué parte de la imagen cuenta. */
    private fun pedirZona(c: Cameras.Cam, sens: Int, modo: Int) {
        AlertDialog.Builder(this)
            .setTitle("Zona")
            .setItems(AlertaReglas.zonas) { _, z -> pedirHorario(c, sens, modo, z) }
            .show()
    }

    /** [CAMARAS-ALERTA-2a] Cuándo avisa. */
    private fun pedirHorario(c: Cameras.Cam, sens: Int, modo: Int, zona: Int) {
        val opciones = arrayOf("Siempre", "De noche (19:00 a 06:00)", "De día (06:00 a 19:00)", "Elegir horas…")
        AlertDialog.Builder(this)
            .setTitle("Horario")
            .setItems(opciones) { _, i ->
                when (i) {
                    1 -> vigilar(c, sens, modo, zona, 19 * 60, 6 * 60)
                    2 -> vigilar(c, sens, modo, zona, 6 * 60, 19 * 60)
                    3 -> pedirHora("Avisar desde", 19) { d -> pedirHora("Avisar hasta", 6) { h -> vigilar(c, sens, modo, zona, d, h) } }
                    else -> vigilar(c, sens, modo, zona, 0, 0)
                }
            }
            .show()
    }

    private fun pedirHora(titulo: String, inicial: Int, listo: (Int) -> Unit) {
        val d = android.app.TimePickerDialog(this, { _, h, m -> listo(h * 60 + m) }, inicial, 0, true)
        d.setTitle(titulo)
        d.setMessage(titulo)
        d.show()
    }

    private fun vigilar(c: Cameras.Cam, sens: Int, modo: Int, zona: Int, desde: Int, hasta: Int) {
        try {
            CamAlertaService.start(this, c.id, sens, zona, desde, hasta, modo)
            try { vigPrefs().edit().putString("vig_" + c.id, AlertaReglas.codificar(sens, modo, zona, desde, hasta)).apply() }   // [VIGILAR-RECORDAR-1]
            catch (e: Exception) { DebugLog.err("VIGILAR-RECORDAR-1", e) }
            toast("Vigilando; detenlo desde la notificación")
        }
        catch (e: Exception) { DebugLog.err("CAMARA-ALERTA arrancar", e); toast("No se pudo iniciar la vigilancia") }
    }

    /** [PUENTE-1] Calidad (por defecto el subflujo) y espacio máximo, y arranca la grabación en el teléfono. */
    private fun pedirGrabar(c: Cameras.Cam) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7311)
            toast("Permite los avisos y vuelve a tocar «Grabar en el teléfono»")
            return
        }
        if (GrabacionService.cuenta() >= GrabacionService.MAX) { toast("Ya hay " + GrabacionService.MAX + " cámaras grabando"); return }
        if (!Cameras.hasSub(c)) { pedirEspacio(c, true); return }
        AlertDialog.Builder(this)
            .setTitle("Grabar " + c.name)
            .setItems(arrayOf("Subflujo (recomendada, ocupa poco)", "Principal (ocupa mucho espacio)")) { _, q -> pedirEspacio(c, q == 0) }
            .show()
    }

    private fun pedirEspacio(c: Cameras.Cam, ligera: Boolean) {
        val gb = intArrayOf(5, 10, 20, 50)
        AlertDialog.Builder(this)
            .setTitle("Espacio máximo (borra lo más viejo)")
            .setItems(arrayOf("Hasta 5 GB", "Hasta 10 GB", "Hasta 20 GB", "Hasta 50 GB")) { _, i -> pedirHorarioGrabar(c, ligera, gb[i]) }
            .show()
    }

    /** [GRABAR-HORARIO-1] Cuándo graba: siempre o solo en una franja del día (la misma lista que «Vigilar movimiento»). */
    private fun pedirHorarioGrabar(c: Cameras.Cam, ligera: Boolean, gb: Int) {
        val opciones = arrayOf("Siempre (sin parar)", "De noche (19:00 a 06:00)", "De día (06:00 a 19:00)", "Elegir horas…")
        AlertDialog.Builder(this)
            .setTitle("Cuándo grabar")
            .setItems(opciones) { _, i ->
                when (i) {
                    1 -> grabar(c, ligera, gb, 19 * 60, 6 * 60)
                    2 -> grabar(c, ligera, gb, 6 * 60, 19 * 60)
                    3 -> pedirHora("Grabar desde", 19) { d -> pedirHora("Grabar hasta", 6) { h -> grabar(c, ligera, gb, d, h) } }
                    else -> grabar(c, ligera, gb, 0, 0)
                }
            }
            .show()
    }

    private fun grabar(c: Cameras.Cam, ligera: Boolean, gb: Int, desde: Int, hasta: Int) {
        try {
            GrabacionService.start(this, c.id, ligera, gb, desde, hasta)
            toast("Grabando (" + GrabReglas.textoHorario(desde, hasta) + "); detenlo desde la notificación o este menú")
        } catch (e: Exception) { DebugLog.err("GRABAR arrancar", e); toast("No se pudo empezar a grabar") }
    }

    /** [GRABAR-LINEA-1] Botón de la línea de tiempo (tarjeta translúcida de [Tarjeta]); apagado si no hay a dónde ir. */
    private fun botonTl(t: String, activo: Boolean, onClick: () -> Unit): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = Tipo.SECUNDARIO
        v.gravity = Gravity.CENTER
        v.minHeight = dp(48)
        v.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
        v.background = Tarjeta.pulsable(this)
        v.alpha = if (activo) 1f else 0.35f
        if (activo) v.setOnClickListener { onClick() }
        return v
    }

    /**
     * [GRABAR-LINEA-1] Línea de tiempo de una cámara: un día a la vez (◀ ▶ para cambiar), una barra de 24 horas con lo grabado
     * y, debajo, los trozos de ese día. Tocar la barra abre el trozo más cercano (a 20 min o menos); tocar un trozo, igual.
     * «Ver lista completa» abre la lista de siempre.
     */
    private fun lineaDeTiempo(c: Cameras.Cam, dia0: String?) {
        val todas = Grabaciones.listar(this, c.id)
        if (todas.isEmpty()) { toast("Esta cámara no tiene grabaciones"); return }
        val dias = GrabReglas.dias(todas.map { it.name })
        if (dias.isEmpty()) { verGrabaciones(c); return }
        val dia = if (dia0 != null && dia0 in dias) dia0 else dias[0]
        val i = dias.indexOf(dia)
        val trozos = ArrayList<java.io.File>()
        val segs = ArrayList<Pair<Int, Int>>()
        for (f in todas.filter { GrabReglas.dia(it.name) == dia }.sortedBy { it.name }) {
            val s = GrabReglas.segmento(f.name, f.lastModified()) ?: continue
            trozos.add(f)
            segs.add(s)
        }
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val hoy = fmt.format(java.util.Date())
        val ayer = fmt.format(java.util.Date(System.currentTimeMillis() - 86_400_000L))
        lateinit var sheet: com.google.android.material.bottomsheet.BottomSheetDialog
        val reabrir: () -> Unit = { sheet.dismiss(); lineaDeTiempo(c, dia) }

        val root = Podcasts.sheetRoot(this)
        root.addView(Podcasts.title(this, c.name + " · grabaciones"))

        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.gravity = Gravity.CENTER_VERTICAL
        nav.setPadding(dp(16), 0, dp(16), dp(8))
        val ant = botonTl("◀", i + 1 < dias.size) { sheet.dismiss(); lineaDeTiempo(c, dias[i + 1]) }
        val sig = botonTl("▶", i > 0) { sheet.dismiss(); lineaDeTiempo(c, dias[i - 1]) }
        val et = TextView(this)
        et.text = GrabReglas.nombreDia(dia, hoy, ayer) + " · " + dia
        et.textSize = Tipo.FILA
        et.gravity = Gravity.CENTER
        et.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
        nav.addView(ant, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
        nav.addView(sig, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(nav)

        val resumen = TextView(this)
        resumen.text = trozos.size.toString() + " trozos · grabado " + GrabReglas.duracionTexto(GrabReglas.cubierto(segs)) +
            " · " + GrabReglas.tamano(trozos.sumOf { it.length() })
        resumen.textSize = Tipo.SECUNDARIO
        resumen.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
        resumen.setPadding(dp(20), 0, dp(20), dp(8))
        root.addView(resumen)

        val barra = LineaTiempoView(this)
        barra.datos(segs)
        barra.alTocar = { seg ->
            val k = GrabReglas.masCercano(segs, seg, 20 * 60)
            if (k < 0) toast("No hay grabación cerca de las " + GrabReglas.hora(seg))
            else accionesGrabacion(c, trozos[k], reabrir)
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72))
        lp.setMargins(dp(16), 0, dp(16), dp(8))
        root.addView(barra, lp)

        for (k in trozos.indices.reversed().take(30)) {
            val f = trozos[k]
            val s = segs[k]
            val fila = Podcasts.action(this, GrabReglas.hora(s.first) + " – " + GrabReglas.hora(s.second), GrabReglas.tamano(f.length())) {
                accionesGrabacion(c, f, reabrir)
            }
            root.addView(fila)
        }
        if (trozos.size > 30) {
            val mas = TextView(this)
            mas.text = "Se muestran los 30 últimos de este día; toca la barra para ver los demás."
            mas.textSize = Tipo.SECUNDARIO
            mas.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
            mas.setPadding(dp(20), dp(4), dp(20), dp(8))
            root.addView(mas)
        }
        val lista = Podcasts.action(this, "Ver lista completa", "Todas las grabaciones, una debajo de otra") { sheet.dismiss(); verGrabaciones(c) }
        root.addView(lista)
        sheet = Hojas.mostrar(this, root)
    }

    /** [PUENTE-1] Lista de las grabaciones terminadas de una cámara (la más nueva primero). */
    private fun verGrabaciones(c: Cameras.Cam) {
        val lista = Grabaciones.listar(this, c.id)
        if (lista.isEmpty()) { toast("Esta cámara no tiene grabaciones"); return }
        val vistas = lista.take(100)
        val nombres = vistas.map { it.name.removeSuffix(".ts").replace('_', ' ').replace('.', ':') + " · " + GrabReglas.tamano(it.length()) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(c.name + " · " + lista.size + " trozos · " + GrabReglas.tamano(lista.sumOf { it.length() }))
            .setItems(nombres) { _, i -> accionesGrabacion(c, vistas[i]) }
            .setNeutralButton("Borrar todas") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("¿Borrar todas las grabaciones de " + c.name + "?")
                    .setPositiveButton("Borrar") { _, _ -> toast("Borradas " + Grabaciones.borrarCamara(this, c.id)) }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun accionesGrabacion(c: Cameras.Cam, f: java.io.File, volver: () -> Unit = { verGrabaciones(c) }) {   // [GRABAR-LINEA-1] volver: qué pantalla se reabre tras borrar
        AlertDialog.Builder(this)
            .setTitle(f.name.removeSuffix(".ts").replace('_', ' ').replace('.', ':'))
            .setItems(arrayOf("Ver", "Compartir", "Mandar a la TV", "Borrar")) { _, i ->
                when (i) {
                    0 -> abrirGrabacion(f, false)
                    1 -> abrirGrabacion(f, true)
                    2 -> mandarGrabacionTv(f)   // [PUENTE-1b]
                    else -> { toast(if (f.delete()) "Borrada" else "No se pudo borrar"); volver() }
                }
            }
            .show()
    }

    /** [PUENTE-1b] Manda un trozo a la TV elegida; el envío corre en un hilo y el resultado se dice en un aviso. */
    private fun mandarGrabacionTv(f: java.io.File) {
        toast("Mandando a la TV…")
        val app = applicationContext
        Thread {
            val err = try { Grabaciones.mandarALaTv(app, f) } catch (e: Exception) { DebugLog.err("GRABAR a la TV", e); "No se pudo mandar" }
            runOnUiThread { toast(err ?: "Enviado a la TV") }
        }.start()
    }

    private fun abrirGrabacion(f: java.io.File, compartir: Boolean) {
        try {
            val u = Grabaciones.uri(this, f)
            val i = if (compartir) android.content.Intent(android.content.Intent.ACTION_SEND).setType("video/mp2t").putExtra(android.content.Intent.EXTRA_STREAM, u)
            else android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(u, "video/mp2t")
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(android.content.Intent.createChooser(i, if (compartir) "Compartir grabación" else "Ver grabación"))
        } catch (e: Exception) { DebugLog.err("GRABAR abrir", e); toast("No hay una app que abra este video") }
    }

    /**
     * [CAMARAS-PULIDO-1] ¿Contesta el puerto de la cámara? Un intento de conexión en un hilo; solo informa, no guarda nada.
     * [CAMARAS-REMOTO-1] Fuera de casa con la VPN activa espera más y dice «por la VPN»; con dirección externa, «por internet».
     */
    private fun comprobar(c: Cameras.Cam, st: TextView) {
        val app = applicationContext
        Thread {
            val r = try { CamRemoto.ruta(app, c, 1500) } catch (e: Throwable) { DebugLog.err("CAMARAS comprobar", e); null }
            val ok = r?.ok == true
            val texto = when {
                !ok -> "● No responde ahora"
                r!!.route.ext -> "● Responde por internet"
                r.porVpn -> "● Responde por la VPN"
                else -> "● Responde en la red"
            }
            runOnUiThread {
                if (isFinishing || !st.isAttachedToWindow) return@runOnUiThread
                st.text = texto
                st.setTextColor(if (ok) 0xFF2E9E5B.toInt() else 0xFFE0A030.toInt())
            }
        }.start()
    }

    /** [CAMARAS-REMOTO-1] Cómo ver las cámaras de casa desde fuera: hace falta una VPN hasta la Wi-Fi de casa. */
    private fun asistenteFuera() {
        val texto = "CASTV no tiene nube ni abre puertos en tu router. Para ver una cámara de casa desde fuera hace falta un túnel (VPN) hasta tu Wi-Fi de casa.\n\n" +
            "1. En casa, deja encendido un PC o un teléfono viejo (enchufado) conectado a tu Wi-Fi.\n" +
            "2. Instala en él Tailscale (el más fácil) o WireGuard. En Tailscale, anuncia tu red de casa (por ejemplo 192.168.1.0/24) como «subnet router» y apruébala en la consola web de Tailscale.\n" +
            "3. Instala la misma VPN en este teléfono, entra con la misma cuenta y actívala cuando estés fuera.\n" +
            "4. Vuelve aquí y toca «¿Llego a mis cámaras?».\n\n" +
            "Con la VPN activa, CASTV prueba la IP de casa con más paciencia y abre en calidad ligera para gastar menos datos. Si una cámara no llega, te dice por qué.\n\n" +
            "Límites: CASTV no crea el túnel. Android solo deja una VPN activa a la vez (otra VPN apagaría esta). Las cámaras Yoosee que van solo por su nube no se ven desde aquí. " +
            "El video de las cámaras (RTSP) no va cifrado, por eso se va por el túnel y no abriendo puertos. La «Dirección externa» de Editar exige abrir un puerto en el router: CASTV no lo hace ni lo recomienda."
        val d = AlertDialog.Builder(this)
            .setTitle("Ver mis cámaras desde fuera")
            .setMessage(texto)
            .setPositiveButton("¿Llego a mis cámaras?", null)
            .setNeutralButton("Abrir app de VPN", null)
            .setNegativeButton("Cerrar", null)
            .create()
        d.setOnShowListener {
            tint(d)
            try { d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent) } catch (e: Exception) { DebugLog.err("CAMARAS botones", e) }
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { d.dismiss(); probarDesdeAqui() }
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                if (!CamRemoto.abrirAppVpn(this)) {
                    toast("No encontré Tailscale ni WireGuard. Abro los ajustes de VPN de Android.")
                    CamRemoto.abrirAjustesVpn(this)
                }
            }
        }
        d.show()
    }

    /** [CAMARAS-REMOTO-1] «¿Llego a mis cámaras desde aquí?»: prueba cada cámara y deja un informe copiable (sin IPs ni claves). */
    private fun probarDesdeAqui() {
        val cams = Cameras.all(this)
        val cancelado = BooleanArray(1)
        val prog = AlertDialog.Builder(this)
            .setTitle("Comprobando…")
            .setMessage("Probando cada cámara desde donde estás. Con la VPN puede tardar unos segundos.")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado[0] = true }
            .create()
        prog.setOnShowListener { tint(prog) }
        prog.show()
        val app = applicationContext
        Thread {
            val d = try { CamRemoto.diagnosticar(app, cams) } catch (e: Throwable) { DebugLog.err("CAM-REMOTO probar", e); null }
            runOnUiThread {
                try { prog.dismiss() } catch (e: Exception) { }
                if (cancelado[0] || isFinishing) return@runOnUiThread
                if (d == null) { toast("No se pudo hacer la prueba"); return@runOnUiThread }
                val txt = CamRemoto.informe(d)
                val res = AlertDialog.Builder(this)
                    .setTitle("¿Llego a mis cámaras?")
                    .setMessage(txt)
                    .setPositiveButton("Copiar informe") { _, _ ->
                        try {
                            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Cámaras desde fuera", txt))
                            toast("📋 Copiado")
                        } catch (e: Exception) { toast("No se pudo copiar") }
                    }
                    .setNegativeButton("Cerrar", null)
                    .create()
                res.setOnShowListener { tint(res) }
                res.show()
            }
        }.start()
    }

    private fun openCam(c: Cameras.Cam) {
        startActivity(Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id))
    }

    private fun tint(d: AlertDialog) {
        try {
            d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
            d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
        } catch (e: Exception) { DebugLog.err("CAMARAS botones", e) }
    }

    private fun askRemove(c: Cameras.Cam) {
        val d = AlertDialog.Builder(this)
            .setTitle("¿Quitar «" + c.name + "»?")
            .setMessage("Se borra también su contraseña guardada.")
            .setPositiveButton("Quitar") { _, _ ->
                val all = Cameras.all(this)
                all.removeAll { it.id == c.id }
                Cameras.save(this, all)
                CamThumbs.remove(this, c.id)   // [CAMARAS-MINI-1]
                render()
            }
            .setNegativeButton("Cancelar", null)
            .create()
        d.setOnShowListener { tint(d) }
        d.show()
    }

    /** Añadir (old = null) o editar una cámara. Con contraseña vacía al editar se conserva la anterior. */
    private fun editDialog(old: Cameras.Cam?, ip0: String, name0: String) {
        val form = LinearLayout(this)
        form.orientation = LinearLayout.VERTICAL
        form.setPadding(dp(20), dp(8), dp(20), 0)

        fun label(t: String) {
            val v = TextView(this)
            v.text = t
            v.textSize = Tipo.METADATO
            v.setTextColor(mutedColor)
            v.setPadding(0, dp(10), 0, 0)
            form.addView(v)
        }
        fun field(hintText: String, value: String, type: Int): EditText {
            val e = EditText(this)
            e.setHint(hintText)
            e.setText(value)
            e.inputType = type
            e.setSingleLine(true)
            e.textSize = Tipo.FILA
            e.minHeight = dp(48)
            e.setTextColor(txtColor)
            e.setHintTextColor(mutedColor)
            form.addView(e)
            return e
        }

        label("Nombre")
        val etName = field("Cámara del patio", old?.name ?: name0, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        label("IP de la cámara")
        val etIp = field("192.168.1.20", old?.ip ?: ip0, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        label("Puerto")
        val etPort = field("554", (old?.port ?: 554).toString(), InputType.TYPE_CLASS_NUMBER)
        label("Dirección externa (opcional, para verla fuera de casa)")
        val etExt = field("micasa.duckdns.org", old?.extHost ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        label("Puerto externo")
        val etExtPort = field("8554", if ((old?.extPort ?: 0) > 0) old!!.extPort.toString() else "", InputType.TYPE_CLASS_NUMBER)
        label("Usuario")
        val etUser = field("admin", old?.user ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        label("Contraseña")
        val etPass = field(if (old != null && old.pass.isNotEmpty()) "Sin cambios (déjala vacía)" else "Contraseña de la cámara", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        var brand = old?.brand ?: Cameras.presets[0].name
        label("Marca (decide la ruta del video)")
        val brandBtn = TextView(this)
        brandBtn.textSize = Tipo.FILA
        brandBtn.setTextColor(accent)
        brandBtn.minHeight = dp(48)
        brandBtn.gravity = Gravity.CENTER_VERTICAL
        form.addView(brandBtn)
        val etPath = field("/ruta/del/video", old?.custom ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val cbSub = CheckBox(this)
        cbSub.text = "Usar la calidad ligera (más fluida, H.264)"
        cbSub.textSize = Tipo.SECUNDARIO
        cbSub.setTextColor(txtColor)
        cbSub.isChecked = old?.sub ?: false
        form.addView(cbSub)

        fun refresh() {
            brandBtn.text = brand + "  ▾"
            val other = brand == Cameras.OTHER
            etPath.visibility = if (other) View.VISIBLE else View.GONE
            cbSub.visibility = if (other) View.GONE else View.VISIBLE
        }
        refresh()
        brandBtn.setOnClickListener {
            val names = Cameras.presets.map { it.name }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Marca de la cámara")
                .setItems(names) { _, i -> brand = names[i]; refresh() }
                .show()
        }

        val sv = ScrollView(this)
        sv.addView(form)
        val d = AlertDialog.Builder(this)
            .setTitle(if (old == null) "Añadir cámara" else "Editar cámara")
            .setView(sv)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        d.setOnShowListener {
            tint(d)
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val ip = etIp.text.toString().trim()
                if (!Regex("[A-Za-z0-9._-]+").matches(ip)) {
                    toast("Escribe la IP de la cámara (por ejemplo 192.168.1.20)")
                    return@setOnClickListener
                }
                val port = etPort.text.toString().trim().toIntOrNull() ?: 554
                if (port < 1 || port > 65535) {
                    toast("El puerto debe estar entre 1 y 65535")
                    return@setOnClickListener
                }
                // [CAMARAS-REMOTO-1] dirección externa: vacía = sin ruta externa
                val extHost = etExt.text.toString().trim()
                var extPort = 0
                if (extHost.isNotEmpty()) {
                    if (!Regex("[A-Za-z0-9._-]+").matches(extHost)) {
                        toast("La dirección externa solo puede llevar letras, números, punto y guion")
                        return@setOnClickListener
                    }
                    extPort = etExtPort.text.toString().trim().toIntOrNull() ?: 0
                    if (extPort < 1 || extPort > 65535) {
                        toast("Escribe el puerto externo (entre 1 y 65535)")
                        return@setOnClickListener
                    }
                }
                val all = Cameras.all(this)
                var nm = etName.text.toString().trim()
                if (nm.isEmpty()) nm = "Cámara " + (all.size + 1)
                val pwTxt = etPass.text.toString()
                var sealed = old?.pass ?: ""
                if (pwTxt.isNotEmpty()) {
                    val s = CamVault.seal(pwTxt)
                    if (s == null) {
                        toast("Este teléfono no pudo guardar la contraseña de forma segura")
                        return@setOnClickListener
                    }
                    sealed = s
                }
                val cam = Cameras.Cam(
                    old?.id ?: Cameras.newId(), nm, ip, port, etUser.text.toString().trim(), sealed,
                    brand, cbSub.isChecked, etPath.text.toString().trim(), extHost, extPort
                )
                if (old == null) all.add(cam) else {
                    val i = all.indexOfFirst { it.id == old.id }
                    if (i >= 0) all[i] = cam else all.add(cam)
                }
                Cameras.save(this, all)
                DebugLog.add("CAMARA: guardada " + Cameras.safeUrl(cam))
                render()
                d.dismiss()
            }
        }
        d.show()
    }

    private fun pill(text: String, on: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.SECUNDARIO
        t.gravity = Gravity.CENTER
        t.minHeight = dp(48)
        t.setPadding(dp(16), 0, dp(16), 0)
        estilo(t, on)
        t.setOnClickListener { onClick() }
        return t
    }

    /** Relleno con el color de acento (on) o contorno (off). */
    private fun estilo(t: TextView, on: Boolean) {
        val g = GradientDrawable()
        g.cornerRadius = dp(24).toFloat()
        if (on) {
            g.setColor(accent)
            t.setTextColor(DevUi.onAccent(accent))
        } else {
            g.setColor(surface)
            g.setStroke(dp(1), line)
            t.setTextColor(txtColor)
        }
        t.background = g
    }
}
