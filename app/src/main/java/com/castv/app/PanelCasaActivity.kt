package com.castv.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * [PANEL-CASA-31] Más › «Panel de la casa»: la TV elegida, las TVs guardadas, las cámaras y los equipos en una sola lista con
 * 🟢 (contesta) o 🔴 (no contesta). Tocar una fila abre lo suyo; en un equipo apagado con MAC guardada sale «⏻» (Wake-on-LAN).
 * Solo mira el puerto de cada uno (intento de conexión de 1,5 s, en paralelo) y se repite cada 15 s MIENTRAS la pantalla está
 * abierta: no hay servicio en segundo plano. Si algo que estaba 🟢 pasa a 🔴 se avisa con el nombre (nunca la IP ni la clave, R9).
 * No guarda nada; solo lee `castv_cams`, `castv_devices` y la memoria de TVs. Oculto en modo invitado ([Guest]).
 */
class PanelCasaActivity : CastvActivity() {

    companion object {
        const val EXTRA_ELEGIR_TV = "panel_elegir_tv"   // MainActivity lo lee y abre «Elegir TV»
        private const val CADA_MS = 15_000L
        private const val TV_CADA_MS = 30_000L   // [PANEL-TV-1]
        private const val TOPE_TVS = 6
        private const val GUIA_CADA_MS = 10 * 60_000L   // [PANEL-TV-2] releer las copias de la guía
        private const val TOPE_GUIA = 4
    }

    private class Fila(
        val clave: String,
        val icono: String,
        val nombre: String,
        val detalle: String,
        val host: String,
        val port: Int,
        val extHost: String,
        val extPort: Int,
        val mac: String,
        val alTocar: () -> Unit
    )

    private lateinit var list: LinearLayout
    private lateinit var estado: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val antes = ConcurrentHashMap<String, Boolean>()   // último resultado por fila (para avisar cuando se cae)
    @Volatile private var turno = 0
    @Volatile private var revisando = false
    private var vivo = false
    private var enTv = false   // [PANEL-TV-1] el panel se está mostrando en la TV
    @Volatile private var mandando = false
    private var btnTv: Button? = null
    private val tardanza = ConcurrentHashMap<String, Long>()   // [PANEL-TV-3] ms de las filas de Red

    // [PANEL-TV-2] favoritos con guía (nombre y programas)
    private var favGuia: List<Pair<String, List<Epg.Prog>>> = emptyList()
    private var guiaLeida = 0L
    private var leyendoGuia = false
    private var boxGuia: LinearLayout? = null

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun aviso(m: String) = CastvToast.makeText(this, m, Toast.LENGTH_LONG).show()

    private val repetir = object : Runnable {
        override fun run() {
            if (!vivo || isFinishing || isDestroyed) return
            revisar()
            leerGuia()
            pintarGuia()   // «ahora» y «sigue» avanzan solos
            ui.postDelayed(this, CADA_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this)) {   // [INVITADO-17] ni desde un atajo, la búsqueda ni otra pantalla
            CastvToast.makeText(this, "🔒 Modo invitado: no disponible", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        Store.init(this)
        if (Perms.blocks(this, 53)) {   // [PERMISOS-1] [PANEL-TV-1] un perfil sin «Equipos y panel de la casa» tampoco entra por un atajo
            CastvToast.makeText(this, "🔒 No disponible en este perfil", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        Themes.apply(this)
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
        root.addView(DevUi.header(this, "Panel de la casa", "TV, cámaras y equipos"))
        estado = TextView(this)
        estado.textSize = 13f
        estado.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
        estado.setPadding(dp(16), dp(2), dp(16), dp(4))
        root.addView(estado)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(4), dp(12), dp(8))
        val scroll = ScrollView(this)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val barra = LinearLayout(this)
        barra.orientation = LinearLayout.VERTICAL
        barra.setPadding(dp(12), dp(4), dp(12), dp(8))
        val b = Button(this)
        b.text = "↻ Actualizar"
        DevUi.pill(b)
        b.setOnClickListener { revisar() }
        barra.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val bt = Button(this)   // [PANEL-TV-1]
        bt.text = "📺 Ver en la TV"
        DevUi.pill(bt)
        bt.setOnClickListener { if (enTv) { pararTv(); aviso("Panel quitado de la TV") } else empezarTv() }
        btnTv = bt
        barra.addView(bt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(barra)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (Guest.isOn(this) || Perms.blocks(this, 53)) return
        vivo = true
        ui.removeCallbacks(repetir)
        guiaLeida = 0L   // pudo cambiar en Canales
        pintar()
        ui.post(repetir)   // revisa ya y luego cada 15 s
    }

    override fun onPause() {
        vivo = false
        ui.removeCallbacks(repetir)
        turno++   // lo que esté revisando se descarta
        if (enTv) { pararTv(); aviso("El panel dejó de mostrarse en la TV al salir de esta pantalla") }   // [PANEL-TV-1]
        super.onPause()
    }

    // ------------------------------------------------------------------ qué se vigila

    private fun filas(): List<Fila> {
        val out = ArrayList<Fila>()
        // [PANEL-TV-3] Red, vista desde el teléfono. El puerto solo sirve para preguntar; la dirección no se muestra.
        val medidor = { startActivity(Intent(this, NetScanActivity::class.java)); Unit }
        NetMeter.gateway(this, null)?.let { out.add(Fila("red:router", "📶", "Router", "Router de casa", it, 80, "", 0, "", medidor)) }
        out.add(Fila("red:internet", "🌐", "Internet", "Salida a internet", "1.1.1.1", 443, "", 0, "", medidor))
        // TV elegida
        val ip = TvController.tvIp
        val tvPuerto = TvController.tvPort.toString().toIntOrNull() ?: 0
        if (ip != null && tvPuerto > 0) {
            val n = TvController.tvName.ifEmpty { "TV elegida" }
            out.add(Fila("tv:$ip", "📺", n, "TV elegida", ip, tvPuerto, "", 0, "") { elegirTv() })
        } else {
            out.add(Fila("tv:ninguna", "📺", "Sin TV elegida", "Toca para elegir una", "", 0, "", 0, "") { elegirTv() })
        }
        // TVs guardadas (las demás), las vistas más recientemente primero
        try {
            for (t in TvMemoria.all(this).filter { it.ip != ip }.take(TOPE_TVS)) {
                out.add(Fila("tvm:" + t.ip, "📺", t.name.ifEmpty { "TV" }, "TV guardada", t.ip, t.port, "", 0, "") { elegirTv() })
            }
        } catch (e: Exception) { DebugLog.err("PANEL-CASA tvs", e) }
        // Cámaras
        for (c in Cameras.all(this)) {
            out.add(Fila("cam:" + c.id, "📷", c.name, c.brand, c.ip, c.port,
                if (Cameras.hasExt(c)) c.extHost else "", if (Cameras.hasExt(c)) c.extPort else 0, "") {
                startActivity(Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id))
            })
        }
        // Equipos (Mis equipos): se lee la lista tal cual está guardada; no se descifra ninguna clave
        try {
            val a = JSONArray(getSharedPreferences("castv_devices", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val nombre = o.optString("name")
                val host = o.optString("host")
                val port = o.optInt("port", 0)
                if (host.isEmpty() || port <= 0) continue
                val tipo = if (o.optString("tipo", "ftp") == "smb") "Carpetas de Windows" else "Equipo (FTP)"
                out.add(Fila("eq:$host:$port", "💻", nombre.ifEmpty { host }, tipo, host, port, "", 0, o.optString("mac")) {
                    startActivity(Intent(this, DevicesActivity::class.java).putExtra("open_equipo", nombre))
                })
            }
        } catch (e: Exception) { DebugLog.err("PANEL-CASA equipos", e) }
        return out
    }

    private fun elegirTv() {
        startActivity(Intent(this, MainActivity::class.java).putExtra(EXTRA_ELEGIR_TV, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    // ------------------------------------------------------------------ pintar y revisar

    private var puntos: HashMap<String, TextView> = HashMap()
    private var actuales: List<Fila> = emptyList()

    private fun pintar() {
        val fs = filas()
        actuales = fs
        puntos = HashMap()
        list.removeAllViews()
        antes.keys.retainAll(fs.map { it.clave }.toSet())   // lo que ya no existe no avisa
        var tipoPrevio = ""
        for (f in fs) {
            val grupo = f.clave.substringBefore(':')
            if (grupo != tipoPrevio && grupo != "tvm") {
                tipoPrevio = grupo
                val t = TextView(this)
                t.text = when (grupo) { "red" -> "Red"; "tv" -> "TV"; "cam" -> "Cámaras"; else -> "Equipos" }
                t.textSize = 14f
                t.setTypeface(null, android.graphics.Typeface.BOLD)
                t.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
                t.setPadding(dp(4), dp(10), dp(4), dp(4))
                list.addView(t)
            }
            list.addView(fila(f))
        }
        if (fs.none { it.clave.startsWith("cam:") || it.clave.startsWith("eq:") || (it.clave.startsWith("tv") && it.port > 0) }) {
            val t = TextView(this)
            t.text = "Aún no hay cámaras ni equipos guardados. Añádelos desde Más › Cámaras y Más › Mis equipos."
            t.textSize = 13f
            t.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
            t.setPadding(dp(4), dp(12), dp(4), dp(8))
            list.addView(t)
        }
        for (f in fs) antes[f.clave]?.let { marcar(f, it) }   // conserva el último estado mientras llega el nuevo
        val g = LinearLayout(this)   // [PANEL-TV-2] siempre al final
        g.orientation = LinearLayout.VERTICAL
        boxGuia = g
        list.addView(g)
        pintarGuia()
        estado.text = "Se actualiza solo cada 15 s mientras esta pantalla está abierta."
    }

    // ------------------------------------------------------------------ [PANEL-TV-2] próximo programa

    private fun leerGuia() {
        if (leyendoGuia || System.currentTimeMillis() - guiaLeida < GUIA_CADA_MS) return
        leyendoGuia = true
        Thread {
            val res = try {
                val ocultos = Store.hiddenUrls()
                val favs = Store.chFavChannels().filter { !ocultos.contains(it.url) }
                val guia = Epg.fromCaches(applicationContext, favs)
                favs.mapNotNull { c -> guia[c.url]?.let { c.name to it } }
            } catch (e: Exception) { DebugLog.err("PANEL-TV guia", e); emptyList() }
            runOnUiThread {
                leyendoGuia = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                guiaLeida = System.currentTimeMillis()
                favGuia = res
                pintarGuia()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun proximos(): List<PanelTv.Prox> {
        val now = System.currentTimeMillis()
        return favGuia.mapNotNull { (nombre, progs) ->
            val ahora = progs.firstOrNull { it.start <= now && it.stop > now }
            val sigue = progs.firstOrNull { it.start > now }
            if (ahora == null && sigue == null) null else PanelTv.Prox(nombre,
                ahora?.let { "Ahora: ${it.title} (hasta ${Epg.hhmm(it.stop)})" } ?: "",
                sigue?.let { "${Epg.hhmm(it.start)} ${it.title}" } ?: "")
        }.take(TOPE_GUIA)
    }

    private fun pintarGuia() {
        val box = boxGuia ?: return
        box.removeAllViews()
        val ps = proximos()
        if (ps.isEmpty()) return
        val t = TextView(this)
        t.text = "Próximo programa"
        t.textSize = 14f
        t.setTypeface(null, android.graphics.Typeface.BOLD)
        t.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
        t.setPadding(dp(4), dp(10), dp(4), dp(4))
        box.addView(t)
        for (p in ps) {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.background = DevUi.card(this)
            col.setPadding(dp(14), dp(10), dp(14), dp(10))
            val t1 = TextView(this)
            t1.text = p.canal
            t1.textSize = 16f
            t1.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
            col.addView(t1)
            val t2 = TextView(this)
            t2.text = listOf(p.ahora, p.sigue).filter { it.isNotEmpty() }.joinToString("\n")
            t2.textSize = 12f
            t2.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
            col.addView(t2)
            col.setOnClickListener { startActivity(Intent(this, M3uActivity::class.java)) }
            box.addView(col)
        }
    }

    private fun fila(f: Fila): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = DevUi.card(this)
        box.setPadding(dp(14), dp(10), dp(6), dp(10))
        box.minimumHeight = dp(56)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this)
        t1.text = f.icono + " " + f.nombre
        t1.textSize = 16f
        t1.maxLines = 1
        t1.ellipsize = android.text.TextUtils.TruncateAt.END
        t1.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
        col.addView(t1)
        val t2 = TextView(this)
        t2.text = f.detalle + (if (f.port > 0) " · ⚪ comprobando…" else "")
        t2.textSize = 12f
        t2.setTextColor(ContextCompat.getColor(this, R.color.vlc_muted))
        col.addView(t2)
        box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.setOnClickListener { f.alTocar() }
        if (f.mac.isNotEmpty()) {   // «⏻» solo se ve cuando el equipo no contesta (lo decide marcar)
            val on = TextView(this)
            on.text = "⏻"
            on.textSize = Tipo.GRANDE
            on.gravity = Gravity.CENTER
            on.visibility = View.GONE
            on.contentDescription = "Encender " + f.nombre
            on.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
            on.setOnClickListener { encender(f) }
            box.addView(on, LinearLayout.LayoutParams(dp(48), dp(48)))
            box.tag = on
        }
        puntos[f.clave] = t2
        puntosBox[f.clave] = box
        return box
    }

    private val puntosBox = HashMap<String, LinearLayout>()

    private fun marcar(f: Fila, ok: Boolean) {
        val t = puntos[f.clave] ?: return
        val ms = if (ok) tardanza[f.clave]?.let { " en $it ms" } ?: "" else ""
        t.text = f.detalle + (if (ok) " · 🟢 contesta$ms" else " · 🔴 no contesta")
        val on = puntosBox[f.clave]?.tag as? View
        on?.visibility = if (!ok && f.mac.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun abre(host: String, port: Int, ms: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), ms) }
        true
    } catch (e: Exception) { false }

    /** Revisa todas las filas a la vez (un hilo por fila) y pinta al terminar; el turno descarta respuestas viejas. */
    private fun revisar() {
        if (revisando) return
        val fs = actuales.filter { it.port > 0 }
        if (fs.isEmpty()) return
        revisando = true
        val mio = turno
        Thread {
            val res = ConcurrentHashMap<String, Boolean>()
            val hilos = ArrayList<Thread>()
            for (f in fs) {
                val th = Thread {
                    var ok = if (f.clave.startsWith("red:")) {
                        // Un rechazo también es respuesta; si el router calla en el 80 se prueba el 53.
                        var ms = NetMeter.ping(f.host, f.port, 1500)
                        if (ms < 0 && f.clave == "red:router") ms = NetMeter.ping(f.host, 53, 1500)
                        if (ms >= 0) tardanza[f.clave] = ms
                        ms >= 0
                    } else abre(f.host, f.port, 1500)
                    if (!ok && f.extHost.isNotEmpty()) ok = abre(f.extHost, f.extPort, 2500)   // cámara fuera de casa
                    res[f.clave] = ok
                }
                th.isDaemon = true
                th.start()
                hilos.add(th)
            }
            for (th in hilos) { try { th.join(4000L) } catch (e: InterruptedException) { } }
            runOnUiThread {
                revisando = false
                if (isFinishing || isDestroyed || mio != turno) return@runOnUiThread
                val caidos = ArrayList<String>()
                for (f in fs) {
                    val ok = res[f.clave] ?: continue   // sin respuesta a tiempo: se deja como estaba
                    if (antes[f.clave] == true && !ok) caidos.add(f.nombre)
                    antes[f.clave] = ok
                    marcar(f, ok)
                }
                if (caidos.isNotEmpty()) aviso("⚠ Dejó de responder: " + caidos.joinToString(", "))
            }
        }.start()
    }

    // ------------------------------------------------------------------ [PANEL-TV-1] el panel en la TV

    private val tvTick = object : Runnable {
        override fun run() {
            if (!enTv || !vivo || isFinishing || isDestroyed) return
            mandarATv()
            ui.postDelayed(this, TV_CADA_MS)
        }
    }

    private fun empezarTv() {
        if (TvController.tvIp == null) { aviso("Primero elige una TV (Más › Elegir TV)"); return }
        if (FotosTv.enMarcha()) { aviso("«Fotos a la TV» está en marcha: termínala primero"); return }
        enTv = true
        btnTv?.text = "⏹ Dejar de mostrar en la TV"
        revisar()   // estados al día antes del primer dibujo
        aviso("Mostrando el panel en la TV. Se renueva cada 30 s mientras esta pantalla esté abierta")
        ui.removeCallbacks(tvTick)
        ui.postDelayed(tvTick, 2500L)
    }

    /** Quita el panel de la TV y suelta la imagen. */
    private fun pararTv() {
        val estaba = enTv
        enTv = false
        ui.removeCallbacks(tvTick)
        btnTv?.text = "📺 Ver en la TV"
        if (estaba) {
            FotosTv.soltarJpeg()
            Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true }.start()
        }
    }

    /** Dibuja con lo que se sabe ahora (solo nombres y estado; ninguna IP) y lo manda; si falla, se para con el motivo. */
    private fun mandarATv() {
        if (mandando) return
        val lineas = actuales.map { f ->
            PanelTv.Linea(when (f.clave.substringBefore(':')) { "red" -> "Red"; "tv", "tvm" -> "TV"; "cam" -> "Cámaras"; else -> "Equipos" },
                f.icono, f.nombre + (if (antes[f.clave] == true) tardanza[f.clave]?.let { " · $it ms" } ?: "" else ""), if (f.port > 0) antes[f.clave] else null)
        }
        val prox = proximos()
        mandando = true
        Thread {
            var motivo: String? = null
            try {
                motivo = FotosTv.mandarJpeg(PanelTv.dibujar(lineas, System.currentTimeMillis(), prox), "Panel de la casa")
            } catch (e: Exception) {
                DebugLog.err("PANEL-TV", e)
                motivo = "No se pudo dibujar el panel"
            }
            mandando = false
            if (motivo != null) runOnUiThread {
                if (!isFinishing && !isDestroyed && enTv) { pararTv(); aviso("⚠ Panel en la TV: $motivo") }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun encender(f: Fila) {
        val mac = WakeOnLan.parse(f.mac)
        if (mac == null) {
            aviso("Falta la MAC de " + f.nombre + ". En Más › Mis equipos › ⋮ › Editar.")
            return
        }
        aviso("Enviando la señal de encendido…")
        Thread {
            val ok = try { WakeOnLan.send(f.host, mac) } catch (x: Exception) { DebugLog.err("PANEL-CASA encender", x); false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                aviso(if (ok) "Señal enviada a " + f.nombre + ". El panel lo marcará 🟢 cuando conteste."
                    else "No se pudo enviar la señal. ¿Estás conectado al Wi-Fi?")
            }
        }.start()
    }
}
