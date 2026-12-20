package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray

/** [JUEGOS-PC-1d] Paquete de Android de Moonlight (el mismo en el teléfono y en Google TV). */
private const val MOONLIGHT = "com.limelight"

/**
 * [NETSCAN-1] Ajustes › Avanzado › «Barrido de red»: lista los equipos de tu Wi-Fi (TVs, router, Chromecast…), con sus
 * puertos y de qué tipo parecen, marca los nuevos y los que ya no aparecen respecto al barrido anterior, y deja
 * «Usar como TV» en los que hablan DLNA. Solo lee la red local; el barrido es siempre manual.
 */
class NetScanActivity : CastvActivity() {

    private lateinit var infoView: TextView
    private lateinit var progressView: TextView
    private lateinit var scanBtn: TextView
    private var vigBtn: TextView? = null   // [VIGILANTE-RED-1]
    private lateinit var list: LinearLayout
    private lateinit var filterBar: LinearLayout   // [DEV-PRO-3] Todos, TVs, Cámaras, Otros
    private var filter = "todos"
    // [INTERFAZ-4] tres páginas a pantalla completa: principal, resultado del barrido y dispositivos vinculados
    private val PAG_MAIN = 0
    private val PAG_RES = 1
    private val PAG_VINC = 2
    private var pagActual = 0
    private lateinit var pagMain: View
    private lateinit var pagRes: View
    private lateinit var pagVinc: View
    private lateinit var resBtn: TextView
    private lateinit var vincBtn: TextView
    private lateinit var listVinc: LinearLayout
    private lateinit var volverCb: OnBackPressedCallback

    @Volatile private var cancelled = false
    private var running = false
    private var report = ""
    private var testing = false   // [TV-DIAG-1b] una sola prueba de TV a la vez
    // [INVENTARIO-RED-1] foto de un aparato; la clave se guarda por si Android recrea la pantalla mientras se elige
    private val elegirFoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) ponerFoto(uri)
    }
    // [COBERTURA-1] permiso de ubicación: Android lo pide para ver las redes Wi-Fi de alrededor
    private val pedirUbicacion = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) canalesWifi() else toast("Sin el permiso no se ven las redes de alrededor")
    }
    // [RADAR-BT-1] permiso de «Dispositivos cercanos» (Android 12 o más) o de ubicación (antes) para buscar aparatos Bluetooth
    private val pedirBluetooth = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.isNotEmpty() && r.values.all { it }) radarBt() else toast("Sin el permiso no se buscan aparatos cercanos")
    }
    // [COMPAT-TV-2] guardar y abrir perfiles de TV como archivo
    private var perfilPendiente = ""
    private val guardarPerfil = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) try {
            contentResolver.openOutputStream(uri)?.use { it.write(perfilPendiente.toByteArray(Charsets.UTF_8)) }
            toast("Perfil guardado")
        } catch (e: Exception) { DebugLog.err("TV COMPAT guardar", e); toast("No se pudo guardar") }
    }
    private val abrirPerfil = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) try {
            val texto = contentResolver.openInputStream(uri)?.use { s ->
                val b = CharArray(TvCompat.MAX_TEXTO + 1)
                val r = s.reader(Charsets.UTF_8)
                var n = 0
                while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }
                String(b, 0, n)
            } ?: ""
            revisarPerfil(texto)
        } catch (e: Exception) { DebugLog.err("TV COMPAT abrir", e); toast("No se pudo abrir") }
    }
    private val repintar = HashMap<String, MutableList<() -> Unit>>()

    private var gatewayIp: String? = null   // [FICHA-RED-1] el router: el que dice el DHCP (NetMeter.gateway)
    private val extras = LinkedHashMap<String, String>()   // [TV-DIAG-1] ficha y prueba que se ven en pantalla, por IP (van en Copiar/Compartir)

    private var txtColor = Color.BLACK
    private var mutedColor = Color.GRAY
    private var accent = Color.BLUE
    private var surface = Color.WHITE
    private var line = Color.LTGRAY

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    /** [INTERFAZ-4] Muestra una de las tres páginas; Atrás vuelve a la principal desde las otras dos. */
    private fun irA(n: Int) {
        pagActual = n
        pagMain.visibility = if (n == PAG_MAIN) View.VISIBLE else View.GONE
        pagRes.visibility = if (n == PAG_RES) View.VISIBLE else View.GONE
        pagVinc.visibility = if (n == PAG_VINC) View.VISIBLE else View.GONE
        volverCb.isEnabled = n != PAG_MAIN
    }

    /** [INTERFAZ-4] Márgenes de los botones de arriba: 2 dp por encima y por debajo (antes 4). */
    private fun lpBoton(): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(dp(12), dp(2), dp(12), dp(2))
        return lp
    }

    /** [INTERFAZ-4] Una fila con uno o dos botones del mismo alto; si es uno solo, ocupa todo el ancho. */
    private fun fila(a: TextView, b: TextView?): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.isBaselineAligned = false
        for ((i, t) in listOfNotNull(a, b).withIndex()) {
            t.setPadding(dp(8), 0, dp(8), 0)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            if (i == 1) lp.marginStart = dp(4)
            row.addView(t, lp)
        }
        row.layoutParams = lpBoton()
        return row
    }

    /** [INTERFAZ-4] Barra de arriba de las páginas a pantalla completa: «← Volver» y el título. */
    private fun barraVolver(titulo: String): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(4), dp(8), dp(2))
        val back = pill("← Volver", false) { irA(PAG_MAIN) }
        back.setPadding(dp(14), 0, dp(14), 0)
        row.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val t = sectionTitle(titulo)
        t.setPadding(dp(12), 0, dp(4), 0)
        row.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }
    /** [ROKU-34e] El Roku manda su nombre con entidades XML («40&quot; Hisense Roku TV»): se convierten a texto normal. */
    private fun limpio(s: String): String =
        s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)

        txtColor = ContextCompat.getColor(this, R.color.vlc_text)
        mutedColor = ContextCompat.getColor(this, R.color.vlc_muted)
        accent = Themes.accentNow(this)
        surface = Tarjeta.rellenoColor(this)   // [DESARROLLO-TRANSP-2] receta única de tarjeta (la de Ajustes)
        line = Tarjeta.bordeColor(this)   // [DESARROLLO-TRANSP-2]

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

        root.addView(DevUi.header(this, "Mi red", "Equipos de tu Wi-Fi y TVs guardadas"))   // [DEV-PRO-2]

        infoView = TextView(this)
        infoView.textSize = Tipo.METADATO
        infoView.setTextColor(mutedColor)
        DevUi.onImage(infoView)   // [DESARROLLO-TRANSP-1]
        infoView.setPadding(dp(16), 0, dp(16), dp(6))
        infoView.text = "Busca los equipos de tu Wi-Fi. Tarda unos 10 segundos y solo mira tu red local. Todo lo que ve se guarda: una TV que se va y vuelve reaparece sola."

        // [INTERFAZ-4] página principal: botones compactos (herramientas de 2 en 2) y los dos accesos a pantalla completa
        val mainCol = LinearLayout(this)
        mainCol.orientation = LinearLayout.VERTICAL
        mainCol.setPadding(0, 0, 0, dp(8))
        mainCol.addView(infoView)
        scanBtn = pill("Barrer la red", true) { startScan() }
        mainCol.addView(scanBtn, lpBoton())

        progressView = TextView(this)
        progressView.textSize = Tipo.METADATO
        progressView.setTextColor(mutedColor)
        DevUi.onImage(progressView)   // [DESARROLLO-TRANSP-1]
        progressView.setPadding(dp(16), dp(2), dp(16), dp(2))
        mainCol.addView(progressView)

        resBtn = pill("📋 Resultado del barrido", false) { irA(PAG_RES) }   // [INTERFAZ-4]
        mainCol.addView(resBtn, lpBoton())
        vincBtn = pill("🔗 Dispositivos vinculados", false) { irA(PAG_VINC) }   // [INTERFAZ-4]
        mainCol.addView(vincBtn, lpBoton())

        fun rotuloInternet() = if (AvisoInternet.encendido(this)) "🌐 Avisar si se cae internet: sí" else "🌐 Avisar si se cae internet: no"
        val netBtn = pill(rotuloInternet(), false) { }   // [INVENTARIO-RED-2]
        netBtn.setOnClickListener {
            val on = !AvisoInternet.encendido(this)
            AvisoInternet.poner(this, on)
            netBtn.text = rotuloInternet()
            toast(if (!on) "Ya no avisa"
                else if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) "Activa las notificaciones de CASTV para recibir el aviso"
                else "Revisa este Wi-Fi cada 15 min o algo más")
        }
        val vig = pill(if (VigilanteRed.encendido(this)) "🛡 Vigilante de red: sí" else "🛡 Vigilante de red: no", false) { vigilanteRed() }   // [VIGILANTE-RED-1]
        vigBtn = vig
        mainCol.addView(fila(pill("¿No aparece tu TV?", false) { TvDoctor.open(this) { } }, pill("Medidor de red", false) { openMeter() }))   // [DOCTOR-TV-1] [MEDIDOR-RED-1]
        mainCol.addView(fila(pill("🏠 Aparatos por cuarto", false) { porCuarto() }, pill("📶 Mapa de cobertura", false) { coberturaWifi() }))   // [INVENTARIO-RED-1] [COBERTURA-1]
        mainCol.addView(fila(pill("📡 Radar Bluetooth", false) { radarBt() }, netBtn))   // [RADAR-BT-1]
        mainCol.addView(fila(vig, null))
        val mainScroll = ScrollView(this)
        mainScroll.addView(mainCol)
        pagMain = mainScroll
        root.addView(mainScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // [INTERFAZ-4] página «Resultado del barrido»: filtros, lista a pantalla completa y barra de informe
        val resPage = LinearLayout(this)
        resPage.orientation = LinearLayout.VERTICAL
        resPage.addView(barraVolver("Resultado del barrido"))
        filterBar = LinearLayout(this)   // [DEV-PRO-3]
        filterBar.orientation = LinearLayout.HORIZONTAL
        filterBar.setPadding(dp(8), dp(2), dp(8), dp(2))
        filterBar.visibility = View.GONE
        resPage.addView(filterBar)

        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(4), dp(12), dp(8))
        val scroll = ScrollView(this)
        scroll.addView(list)
        resPage.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setPadding(dp(8), dp(6), dp(8), dp(6))
        addBarButton(bar, pill("Copiar informe", false) { copyReport() })
        addBarButton(bar, pill("Compartir informe", false) { shareReport() })
        resPage.addView(bar)
        resPage.visibility = View.GONE
        pagRes = resPage
        root.addView(resPage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // [INTERFAZ-4] página «Dispositivos vinculados»
        listVinc = LinearLayout(this)
        listVinc.orientation = LinearLayout.VERTICAL
        listVinc.setPadding(dp(12), dp(4), dp(12), dp(8))
        val vincScroll = ScrollView(this)
        vincScroll.addView(listVinc)
        val vincPage = LinearLayout(this)
        vincPage.orientation = LinearLayout.VERTICAL
        vincPage.addView(barraVolver("Dispositivos vinculados"))
        vincPage.addView(vincScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        vincPage.visibility = View.GONE
        pagVinc = vincPage
        root.addView(vincPage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        volverCb = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { irA(PAG_MAIN) }
        }
        onBackPressedDispatcher.addCallback(this, volverCb)

        setContentView(root)
        showHistoryOnly()
        // [TV-MEMORIA-1] al abrir: preguntar directo a las TVs guardadas cuáles siguen en la red (sin barrido)
        Thread {
            try { TvMemoria.revive(this, emptySet()) } catch (e: Exception) { DebugLog.err("TV MEMORIA", e) }
            runOnUiThread { if (!isFinishing && !isDestroyed && !running && report.isEmpty()) showHistoryOnly() }
        }.start()
    }

    override fun onDestroy() {
        cancelled = true
        super.onDestroy()
    }

    // ------------------------------------------------------------------ barrido

    private fun startScan() {
        if (running) return
        running = true
        cancelled = false
        scanBtn.text = "Barriendo…"
        styleChip(scanBtn, false)
        progressView.text = "Preparando…"
        Thread {
            val res = try {
                NetScan.scan({ cancelled }) { pct -> runOnUiThread { if (running) progressView.text = "Barriendo… $pct %" } }
            } catch (e: Exception) {
                DebugLog.err("BARRIDO", e)
                null
            }
            runOnUiThread {
                running = false
                if (isFinishing || isDestroyed || cancelled) return@runOnUiThread
                scanBtn.text = "Barrer la red"
                styleChip(scanBtn, true)
                if (res == null) {
                    progressView.text = "No se pudo barrer la red: ¿hay Wi-Fi? (el barrido solo funciona en tu red local)"
                } else {
                    showResult(res)
                }
            }
        }.start()
    }

    private fun showResult(res: NetScan.Result) {
        gatewayIp = try { NetMeter.gateway(this, res.phoneIp) } catch (e: Exception) { null }   // [FICHA-RED-1]
        val tvsVinculadas = tvIpsVinculadas()   // [VINCULADOS-1] antes de guardar este barrido: una TV recién vista sale como nueva
        val eqIps = equiposGuardados().map { it.host }.toSet()
        val before = NetScan.lastKnown(this)
        val hadBefore = before.isNotEmpty()
        val shown = res.devices.filter { !it.isPhone }
        val nowIps = shown.map { it.ip }.toSet()
        val news = if (hadBefore) shown.filter { !before.containsKey(it.ip) }.map { it.ip }.toSet() else emptySet()
        val gone = if (hadBefore) before.filter { !nowIps.contains(it.key) } else emptyMap()
        NetScan.save(this, res, news.size, gone.size)
        try { InventarioRed.visto(this, res.devices) } catch (e: Exception) { DebugLog.err("INVENTARIO", e) }   // [INVENTARIO-RED-1]
        try { LocalNotices.redBarrido(this, res) } catch (e: Exception) { DebugLog.err("AVISO-NUEVO-1", e) }   // [AVISO-NUEVO-1] el primer barrido de cada red es la base
        try { VigilanteRed.registrar(this, res) } catch (e: Exception) { DebugLog.err("VIGILANTE-RED-1", e) }   // [VIGILANTE-RED-1] quién entra y quién sale
        try { TvMemoria.rememberScan(this, res) } catch (e: Exception) { DebugLog.err("TV MEMORIA", e) }   // [TV-MEMORIA-1] guardar todo el barrido

        progressView.text = "${shown.size} equipos en ${res.prefix}.x · ${res.seconds} s" +
            (if (hadBefore) " · 🆕 ${news.size} nuevos · ✖ ${gone.size} ya no aparecen" else " · primer barrido: la próxima vez se compara")
        infoView.text = "Tu teléfono: ${res.phoneIp}. Toca «Usar como TV» en los equipos DLNA para elegirlos sin pasar por Elegir TV."

        list.removeAllViews()
        // [DEV-PRO-3] orden por actividad: TVs, cámaras y el resto; dentro, los nuevos y los de más puertos; el teléfono al final
        val ordered = res.devices.sortedWith(compareBy<NetScan.Device>(
            { if (it.isPhone) 3 else when (category(it)) { "tv" -> 0; "cam" -> 1; else -> 2 } },
            { if (it.dlna) 0 else 1 },
            { if (news.contains(it.ip)) 0 else 1 },
            { -it.ports.size },
            { it.ip.substringAfterLast('.').toIntOrNull() ?: 0 }))
        // [VINCULADOS-1] arriba solo lo que aún no tienes guardado; lo vinculado va aparte, abajo
        val sinVincular = ordered.filter { it.isPhone || !(tvsVinculadas.contains(it.ip) || eqIps.contains(it.ip)) }
        val cuenta = sinVincular.count { !it.isPhone }
        list.addView(sectionTitle("Sin vincular · $cuenta"))
        if (cuenta == 0) list.addView(plain("Todo lo que apareció ya está vinculado (ver «Dispositivos vinculados»).", mutedColor))
        for (d in sinVincular) {
            val v = card(d, news.contains(d.ip))
            v.tag = if (d.isPhone) null else category(d)
            list.addView(v)
        }
        addVinculados(nowIps, sinVincular.map { it.ip }.toSet())   // [TV-MEMORIA-1] + [VINCULADOS-1]
        if (gone.isNotEmpty()) {
            list.addView(sectionTitle("Ya no aparecen (estaban en el barrido anterior)"))
            for ((ip, label) in gone) list.addView(plain("✖ $ip · $label", mutedColor))
        }
        addHistory()
        applyFilter()   // [DEV-PRO-3]

        val sb = StringBuilder()
        sb.append("Barrido de red ").append(res.prefix).append(".x · ")
            .append(SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())).append('\n')
        for (d in res.devices) {
            sb.append(d.ip).append(" · ").append(limpio(d.name).ifEmpty { "(sin nombre)" }).append(" · ").append(d.type)
            if (d.detail.isNotEmpty()) sb.append(" · ").append(d.detail)
            sb.append(" · puertos: ").append(if (d.ports.isEmpty()) "-" else d.ports.joinToString(", ") { portName(it) })
            if (d.dlna) sb.append(" · DLNA ").append(d.dlnaPort)
            if (news.contains(d.ip)) sb.append(" · NUEVO")
            if (tvsVinculadas.contains(d.ip) || eqIps.contains(d.ip)) sb.append(" · VINCULADO")
            sb.append('\n')
        }
        for ((ip, label) in gone) sb.append(ip).append(" · YA NO APARECE · ").append(label).append('\n')
        report = sb.toString()
        resBtn.text = "📋 Resultado del barrido · ${shown.size}"   // [INTERFAZ-4]
        if (pagActual == PAG_MAIN) irA(PAG_RES)   // [INTERFAZ-4] al terminar el barrido se abre el resultado a pantalla completa
    }

    private fun showHistoryOnly() {
        filterBar.visibility = View.GONE   // [DEV-PRO-3] los filtros salen al barrer
        resBtn.text = "📋 Resultado del barrido"   // [INTERFAZ-4]
        list.removeAllViews()
        list.addView(plain("Aún no has barrido en esta sesión. Toca «Barrer la red».", mutedColor))
        addVinculados(null, emptySet())   // [TV-MEMORIA-1] + [VINCULADOS-1]
        addHistory()
    }

    private class EquipoVinc(val name: String, val host: String, val port: Int, val tipo: String)

    /** [VINCULADOS-1] Los equipos de Más › Mis equipos (FTP y carpetas de Windows). Solo lee; se edita en Mis equipos. */
    private fun equiposGuardados(): List<EquipoVinc> {
        val out = ArrayList<EquipoVinc>()
        try {
            val a = JSONArray(getSharedPreferences("castv_devices", MODE_PRIVATE).getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(EquipoVinc(o.optString("name"), o.optString("host"), o.optInt("port", 2121), o.optString("tipo", "ftp")))
            }
        } catch (e: Exception) { DebugLog.err("VINCULADOS-1 equipos", e) }
        return out
    }

    private fun tvIpsVinculadas(): Set<String> =
        try { TvMemoria.all(this).map { it.ip }.toSet() } catch (e: Exception) { emptySet() }

    /**
     * [VINCULADOS-1] «Dispositivos vinculados»: lo que ya tienes guardado, aparte de lo que sale en el barrido.
     * TVs guardadas (con «Olvidar») y equipos de Mis equipos. [nowIps] = quién contestó en el último barrido
     * (null = aún sin barrer); [skip] = IPs que ya se muestran arriba como nuevas.
     */
    private fun addVinculados(nowIps: Set<String>?, skip: Set<String>) {
        listVinc.removeAllViews()   // [INTERFAZ-4] la lista vive en su propia página a pantalla completa
        val tvs = try { TvMemoria.all(this).filter { !skip.contains(it.ip) } } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        val eqs = equiposGuardados()
        val total = tvs.size + eqs.size
        vincBtn.text = if (total == 0) "🔗 Dispositivos vinculados" else "🔗 Dispositivos vinculados · $total"
        if (total == 0) {
            listVinc.addView(plain("Aún no tienes dispositivos vinculados. Aquí salen las TVs que guardes y los equipos de Más › Mis equipos.", mutedColor))
            return
        }
        // [RED-TV-1] cada tarjeta queda compacta y su punto se pone verde si responde ahora
        for (k in tvs) {
            val v = knownCard(k, nowIps?.contains(k.ip) == true)
            v.tag = "tv"   // [DEV-PRO-3]
            compactar(v, k.ip, k.port)
            listVinc.addView(v)
        }
        for (e in eqs) {
            val v = equipoCard(e, nowIps?.contains(e.host) == true)
            v.tag = "otro"
            compactar(v, e.host, e.port)
            listVinc.addView(v)
        }
    }

    // ------------------------------------------------------------------ [RED-TV-1]

    /** Deja a la vista el nombre y el tipo; lo demás sale al tocar la tarjeta. */
    private fun compactar(v: View, ip: String, port: Int) {
        val box = v as LinearLayout
        val extra = LinearLayout(this)
        extra.orientation = LinearLayout.VERTICAL
        while (box.childCount > 2) {
            val c = box.getChildAt(2)
            box.removeViewAt(2)
            extra.addView(c)
        }
        extra.visibility = View.GONE
        box.addView(extra)
        box.setOnClickListener { extra.visibility = if (extra.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        val title = box.getChildAt(0) as TextView
        Thread {
            val vivo = try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress(ip, port), 1500) }
                true
            } catch (e: Exception) { false }
            if (vivo) runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val t = android.text.SpannableString(title.text.toString())
                t.setSpan(android.text.style.ForegroundColorSpan(DevUi.GREEN), 0, 1, 0)
                title.text = t
                title.contentDescription = t.toString().drop(3) + ", en la red"
            }
        }.start()
    }

    /** [VINCULADOS-1] Un equipo de Mis equipos: estado, tipo y atajo para editarlo o quitarlo allá. */
    private fun equipoCard(e: EquipoVinc, present: Boolean): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(10), dp(14), dp(10))
        val g = GradientDrawable()
        g.cornerRadius = dp(16).toFloat()
        g.setColor(surface)
        g.setStroke(dp(1), line)
        box.background = g

        val t1 = TextView(this)
        val title = android.text.SpannableString("●  " + e.name.ifEmpty { e.host })
        title.setSpan(android.text.style.ForegroundColorSpan(if (present) DevUi.GREEN else mutedColor), 0, 1, 0)
        t1.text = title
        t1.contentDescription = e.name.ifEmpty { e.host } + (if (present) ", en la red" else ", guardado")
        t1.textSize = Tipo.FILA
        t1.setTypeface(null, Typeface.BOLD)
        t1.setTextColor(txtColor)
        box.addView(t1)

        val t2 = TextView(this)
        t2.text = if (e.tipo == "smb") "Carpetas de Windows (SMB) · Mis equipos" else "Servidor FTP · Mis equipos"
        t2.textSize = Tipo.SECUNDARIO
        t2.setTextColor(txtColor)
        box.addView(t2)

        val t3 = TextView(this)
        t3.text = e.host + ":" + e.port
        t3.textSize = Tipo.METADATO
        t3.typeface = Typeface.MONOSPACE
        t3.setTextColor(mutedColor)
        box.addView(t3)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(0, dp(6), 0, 0)
        val edit = pill("Editar o quitar", true) { startActivity(Intent(this, DevicesActivity::class.java)) }
        edit.textSize = Tipo.SECUNDARIO
        row.addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val copy = pill("Copiar IP", false) {
            try {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("IP", e.host))
                toast("📋 ${e.host} copiada")
            } catch (x: Exception) { toast("No se pudo copiar") }
        }
        copy.textSize = Tipo.SECUNDARIO
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        clp.marginStart = dp(8)
        row.addView(copy, clp)
        box.addView(row)

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)
        box.layoutParams = lp
        return box
    }

    override fun onRestart() {   // [VINCULADOS-1] al volver de Mis equipos, repintar lo vinculado (si aún no hay barrido en pantalla)
        super.onRestart()
        if (!running && report.isEmpty()) showHistoryOnly()
    }

    // ------------------------------------------------------------------ [DEV-PRO-3] filtros, puertos y estado

    private fun category(d: NetScan.Device): String {
        val tv = d.dlna || listOf("Chromecast", "Roku", "LG webOS", "Samsung", "TV con DLNA").any { d.type.startsWith(it) }
        return if (tv) "tv" else if (554 in d.ports) "cam" else "otro"
    }

    private fun portName(p: Int): String {
        val n = when (p) {
            80 -> "web"; 443 -> "web segura"; 8008, 8009 -> "Cast"; 8060 -> "Roku"; 3000 -> "LG"
            8001, 9197, 55000 -> "Samsung"; 38400, 16502, 16955 -> "DLNA"; 554 -> "RTSP"
            445 -> "archivos"; 22 -> "SSH"; 5555 -> "ADB"; else -> ""
        }
        return if (n.isEmpty()) p.toString() else "$p $n"
    }

    /** Muestra solo lo del filtro elegido y pone en cada chip cuántas tarjetas hay. */
    private fun applyFilter() {
        val views = (0 until list.childCount).map { list.getChildAt(it) }
        filterBar.removeAllViews()
        for ((key, name) in listOf("todos" to "Todos", "tv" to "TVs", "cam" to "Cámaras", "otro" to "Otros")) {
            // las tarjetas son LinearLayout; los títulos de sección no se cuentan
            val n = views.count { it is LinearLayout && (key == "todos" || it.tag == key) }
            val chip = pill("$name $n", filter == key) { filter = key; applyFilter() }
            chip.textSize = Tipo.METADATO
            chip.setPadding(dp(2), 0, dp(2), 0)
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = dp(3)
            lp.marginEnd = dp(3)
            filterBar.addView(chip, lp)
        }
        filterBar.visibility = View.VISIBLE
        for (v in views) v.visibility = if (filter == "todos" || v.tag == filter) View.VISIBLE else View.GONE
    }

    /** Una TV guardada: mismas acciones que una del barrido (Usar como TV, Ficha, Probar), más «Olvidar». */
    private fun knownCard(k: TvMemoria.Conocida, present: Boolean = false): View {
        val roku = k.port == RokuEcp.PORT   // [RED-TV-1] un Roku no se maneja por DLNA
        val dev = NetScan.Device(k.ip, listOf(k.port), if (roku) "Roku guardado (ECP)" else "TV guardada (DLNA)", k.name, k.info, !roku, k.port, k.path, false, k.udn)
        val v = card(dev, false, present)   // [VINCULADOS-1] punto verde si contestó en este barrido
        val box = v as LinearLayout
        val seen = TextView(this)
        seen.text = "Vista " + TvMemoria.ago(k.last) + " (" + TvMemoria.fecha(k.last) + ") · " + k.seen + " veces · " + k.via
        seen.textSize = Tipo.METADATO
        seen.setTextColor(mutedColor)
        box.addView(seen, 2)
        val forget = pill("Olvidar esta TV", false) {
            TvMemoria.forget(this, k.ip)
            toast("TV olvidada: " + k.name.ifEmpty { k.ip })
            (v.parent as? ViewGroup)?.removeView(v)
            if (listVinc.childCount == 0) addVinculados(null, emptySet())   // [INTERFAZ-4]
            else vincBtn.text = "🔗 Dispositivos vinculados · " + listVinc.childCount
            if (filterBar.visibility == View.VISIBLE) applyFilter()   // [DEV-PRO-3]
        }
        forget.textSize = Tipo.SECUNDARIO
        val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        flp.topMargin = dp(6)
        box.addView(forget, flp)
        return v
    }

    private fun addHistory() {
        val h = NetScan.history(this)
        if (h.isEmpty()) return
        list.addView(sectionTitle("Barridos anteriores"))
        for (ln in h) list.addView(plain(ln, mutedColor))
    }

    // ------------------------------------------------------------------ tarjetas

    private fun card(d: NetScan.Device, isNew: Boolean, present: Boolean = true): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(14), dp(10), dp(14), dp(10))
        val g = GradientDrawable()
        g.cornerRadius = dp(16).toFloat()
        g.setColor(surface)
        g.setStroke(dp(1), if (d.dlna) accent else line)
        box.background = g

        val t1 = TextView(this)
        // [DEV-PRO-3] punto de estado: verde = contestó en este barrido; apagado = guardada, sin ver en este momento
        val title = android.text.SpannableString("●  " + limpio(DevUi.nombre(d.name, d.ip)) + (if (isNew) "  🆕" else ""))
        title.setSpan(android.text.style.ForegroundColorSpan(if (present) DevUi.GREEN else mutedColor), 0, 1, 0)
        t1.text = title
        t1.contentDescription = limpio(DevUi.nombre(d.name, d.ip)) + (if (present) ", en la red" else ", guardada") + (if (isNew) ", nuevo" else "")
        t1.textSize = Tipo.FILA
        t1.setTypeface(null, Typeface.BOLD)
        t1.setTextColor(txtColor)
        box.addView(t1)

        val t2 = TextView(this)
        t2.text = d.type + (if (d.detail.isNotEmpty()) " · " + d.detail else "")
        t2.textSize = Tipo.SECUNDARIO
        t2.setTextColor(txtColor)
        box.addView(t2)

        if (!d.isPhone) {
            val t3 = TextView(this)
            t3.text = d.ip + if (d.ports.isEmpty()) " · sin puertos conocidos" else " · " + d.ports.joinToString(" · ") { portName(it) }
            t3.textSize = Tipo.METADATO
            t3.typeface = Typeface.MONOSPACE
            t3.setTextColor(mutedColor)
            box.addView(t3)

            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, dp(6), 0, 0)
            if (d.dlna) {
                val use = pill("Usar como TV", true) { useAsTv(d) }
                use.textSize = Tipo.SECUNDARIO
                row.addView(use, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            // [ROKU-34e] «Usar como TV» también en un Roku (ECP, puerto 8060): queda elegido como salida
            val esRokuCard = d.type.startsWith("Roku")
            if (esRokuCard) {
                val useR = pill("Usar como TV", true) { useAsRoku(d) }
                useR.textSize = Tipo.SECUNDARIO
                row.addView(useR, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            // [CAMARAS-1] equipos con el puerto 554 (RTSP): cámaras o grabadores
            val hasCam = d.ports.any { it.toString() == "554" }
            if (hasCam) {
                val camBtn = pill("Usar como cámara", !d.dlna) {
                    startActivity(Intent(this, CamerasActivity::class.java)
                        .putExtra("add_ip", d.ip).putExtra("add_name", limpio(DevUi.nombre(d.name, d.ip))))
                }
                camBtn.textSize = Tipo.SECUNDARIO
                val cblp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (d.dlna) cblp.marginStart = dp(8)
                row.addView(camBtn, cblp)
            }
            // [ROUTER-PANEL-1] el router: su panel se abre en el navegador del teléfono (CASTV no guarda ni pide usuario ni clave)
            val esRouterCard = RedFicha.esRouter(d, gatewayIp) && RedFicha.panelUrl(d) != null
            if (esRouterCard) {
                val panelBtn = pill("Abrir panel del router", true) { abrirPanelRouter(d) }
                panelBtn.textSize = Tipo.SECUNDARIO
                row.addView(panelBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            val copy = pill("Copiar IP", false) {
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("IP", d.ip))
                    toast("📋 ${d.ip} copiada")
                } catch (e: Exception) { toast("No se pudo copiar") }
            }
            copy.textSize = Tipo.SECUNDARIO
            val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (d.dlna || hasCam || esRokuCard || esRouterCard) clp.marginStart = dp(8)   // [CAMARAS-1] [ROKU-34e] [ROUTER-PANEL-1]
            row.addView(copy, clp)
            box.addView(row)

            // [FICHA-RED-1] ficha de cualquier equipo: qué es, qué puede y qué no puede hacer CASTV con él, y con qué botón
            val fichaRedOut = TextView(this)
            fichaRedOut.textSize = Tipo.METADATO
            fichaRedOut.typeface = Typeface.MONOSPACE
            fichaRedOut.setTextColor(txtColor)
            fichaRedOut.setTextIsSelectable(true)
            fichaRedOut.setPadding(dp(2), dp(8), dp(2), 0)
            fichaRedOut.text = RedFicha.texto(d, gatewayIp)
            fichaRedOut.visibility = View.GONE
            val fichaRedBtn = pill("▸ Ficha completa", false) { }
            fichaRedBtn.textSize = Tipo.SECUNDARIO
            fichaRedBtn.setOnClickListener {
                val ver = fichaRedOut.visibility != View.VISIBLE
                fichaRedOut.visibility = if (ver) View.VISIBLE else View.GONE
                fichaRedBtn.text = if (ver) "▾ Ocultar ficha" else "▸ Ficha completa"
            }
            val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            flp.topMargin = dp(6)
            box.addView(fichaRedBtn, flp)
            box.addView(fichaRedOut)

            // [VPN-DNS-TV-1] TV: qué sale por la VPN del teléfono y asistente para filtrar anuncios con un DNS (el teléfono no puede darle a la TV su VPN)
            if (d.dlna || esRokuCard) {
                DnsTv.avisoVpn(CamRemoto.estado(applicationContext).vpn)?.let { txt ->
                    val av = TextView(this)
                    av.text = txt
                    av.textSize = Tipo.METADATO
                    av.setTextColor(mutedColor)
                    av.setPadding(dp(2), dp(6), dp(2), 0)
                    box.addView(av)
                }
                val dnsBtn = pill("🛡 Filtrar anuncios (DNS)", false) { asistenteDns() }
                dnsBtn.textSize = Tipo.SECUNDARIO
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                dlp.topMargin = dp(6)
                box.addView(dnsBtn, dlp)
            }

            // [TV-DIAG-1] ficha y prueba de las TVs DLNA
            if (d.dlna) {
                val out = TextView(this)
                out.textSize = Tipo.METADATO
                out.typeface = Typeface.MONOSPACE
                out.setTextColor(txtColor)
                out.setTextIsSelectable(true)
                out.setPadding(dp(2), dp(8), dp(2), 0)
                out.visibility = View.GONE
                val saved = listOfNotNull(TvFicha.loadFicha(this, d.ip), TvFicha.loadTest(this, d.ip), recetaTexto(d.ip)).joinToString("\n\n")
                if (saved.isNotEmpty()) { out.text = saved; extras[d.ip] = saved }   // [VISUAL-1] plegado hasta pedirlo

                val row2 = LinearLayout(this)
                row2.orientation = LinearLayout.HORIZONTAL
                row2.setPadding(0, dp(6), 0, 0)
                val fichaBtn = pill("Ficha de la TV", false) { readFicha(d, out) }
                fichaBtn.textSize = Tipo.SECUNDARIO
                row2.addView(fichaBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val probar = pill("Probar esta TV", true) { runTest(d, out) }
                probar.textSize = Tipo.SECUNDARIO
                val plp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                plp.marginStart = dp(8)
                row2.addView(probar, plp)
                box.addView(row2)
                // [COMPAT-TV-2]
                val row3 = LinearLayout(this)
                row3.orientation = LinearLayout.HORIZONTAL
                row3.setPadding(0, dp(6), 0, 0)
                val compartir = pill("Compartir perfil", false) { compartirPerfil(d) }
                compartir.textSize = Tipo.SECUNDARIO
                row3.addView(compartir, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val importar = pill("Importar perfil", false) { importarPerfil() }
                importar.textSize = Tipo.SECUNDARIO
                val ilp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                ilp.marginStart = dp(8)
                row3.addView(importar, ilp)
                box.addView(row3)
                if (saved.isNotEmpty()) {
                    val ver = TextView(this)
                    ver.text = "▾ Ver u ocultar detalles"
                    ver.textSize = Tipo.SECUNDARIO
                    ver.setTextColor(mutedColor)
                    ver.gravity = Gravity.CENTER
                    ver.minHeight = dp(48)
                    ver.setOnClickListener { out.visibility = if (out.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
                    box.addView(ver)
                }
                box.addView(out)
            }

            // [ROKU-34a] ficha, prueba y mini mando de un Roku (ECP, puerto 8060)
            if (d.type.startsWith("Roku")) {
                val out = TextView(this)
                out.textSize = Tipo.METADATO
                out.typeface = Typeface.MONOSPACE
                out.setTextColor(txtColor)
                out.setTextIsSelectable(true)
                out.setPadding(dp(2), dp(8), dp(2), 0)
                out.visibility = View.GONE
                val nmR = limpio(d.name).ifEmpty { d.ip }

                val rowP = LinearLayout(this)
                rowP.orientation = LinearLayout.HORIZONTAL
                rowP.setPadding(0, dp(6), 0, 0)
                val probarR = pill("Probar este Roku", true) {
                    if (testing) { toast("Ya hay una prueba en marcha") } else {
                        testing = true
                        showOut(out, d.ip, "Probando $nmR…")
                        Thread {
                            val fin = try {
                                RokuEcp.prueba(nmR, d.ip) { t -> runOnUiThread { if (!isFinishing && !isDestroyed) showOut(out, d.ip, "Probando $nmR…\n$t") } }
                            } catch (e: Exception) {
                                DebugLog.err("ROKU-34 prueba", e)
                                "La prueba se interrumpió"
                            }
                            runOnUiThread {
                                testing = false
                                if (!isFinishing && !isDestroyed) showOut(out, d.ip, fin)
                            }
                        }.start()
                    }
                }
                probarR.textSize = Tipo.SECUNDARIO
                rowP.addView(probarR, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                box.addView(rowP)

                // [ROKU-RECEPTOR-2] estado del receptor CASTV e instalación guiada
                val recep = TextView(this)
                recep.textSize = Tipo.SECUNDARIO
                recep.setTextColor(txtColor)
                recep.setPadding(dp(2), dp(8), dp(2), 0)
                recep.text = "Receptor CASTV: comprobando…"
                box.addView(recep)
                val rowR = LinearLayout(this)
                rowR.orientation = LinearLayout.HORIZONTAL
                rowR.setPadding(0, dp(6), 0, 0)
                val instalar = pill("Instalar receptor CASTV", false) { guiaReceptor(d.ip, recep) }
                instalar.textSize = Tipo.SECUNDARIO
                rowR.addView(instalar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val comprobar = pill("Comprobar", false) { comprobarReceptor(d.ip, recep) }
                comprobar.textSize = Tipo.SECUNDARIO
                val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                rlp.marginStart = dp(8)
                rowR.addView(comprobar, rlp)
                box.addView(rowR)
                comprobarReceptor(d.ip, recep)

                // [ROKU-34f] «Play on Roku» ya no existe en los Roku nuevos: se abre Roku Media Player (ve la biblioteca DLNA de CASTV)
                val rowB = LinearLayout(this)
                rowB.orientation = LinearLayout.HORIZONTAL
                rowB.setPadding(0, dp(6), 0, 0)
                val biblio = pill("Abrir biblioteca en el Roku", false) {
                    if (!TvController.esRoku || TvController.tvIp != d.ip) {   // la biblioteca solo se muestra a la TV elegida (RED-1)
                        toast("Primero toca «Usar como TV» en este Roku: la biblioteca solo se muestra a la TV elegida")
                    } else Thread {
                        val res = TvController.rokuBiblioteca(d.ip)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) Toast.makeText(this, res.second + (if (res.first) " Usa las flechas de abajo." else ""), Toast.LENGTH_LONG).show()
                        }
                    }.start()
                }
                biblio.textSize = Tipo.SECUNDARIO
                rowB.addView(biblio, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                box.addView(rowB)

                val rowM = LinearLayout(this)
                rowM.orientation = LinearLayout.HORIZONTAL
                rowM.setPadding(0, dp(6), 0, 0)
                for ((rot, key) in listOf("⏻" to "Power", "🏠" to "Home", "↩" to "Back", "🔉" to "VolumeDown", "🔊" to "VolumeUp", "🔇" to "VolumeMute")) {
                    val b = pill(rot, false) {
                        Thread {
                            val r = RokuEcp.tecla(d.ip, key)
                            runOnUiThread { if (!isFinishing && !isDestroyed && r.code !in 200..299) toast("No se pudo: " + RokuEcp.motivo(r)) }
                        }.start()
                    }
                    b.textSize = Tipo.SECUNDARIO
                    val blp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    if (key != "Power") blp.marginStart = dp(4)
                    rowM.addView(b, blp)
                }
                box.addView(rowM)

                // [ROKU-34f] flechas y OK para moverse por Roku Media Player sin el mando físico
                val rowF = LinearLayout(this)
                rowF.orientation = LinearLayout.HORIZONTAL
                rowF.setPadding(0, dp(6), 0, 0)
                for ((rot, key) in listOf("◀" to "Left", "▲" to "Up", "▼" to "Down", "▶" to "Right", "OK" to "Select")) {
                    val b = pill(rot, false) {
                        Thread {
                            val r = RokuEcp.tecla(d.ip, key)
                            runOnUiThread { if (!isFinishing && !isDestroyed && r.code !in 200..299) toast("No se pudo: " + RokuEcp.motivo(r)) }
                        }.start()
                    }
                    b.textSize = Tipo.SECUNDARIO
                    val flp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    if (key != "Left") flp.marginStart = dp(4)
                    rowF.addView(b, flp)
                }
                box.addView(rowF)
                box.addView(out)
            }
        }

        // [JUEGOS-PC-1b] equipos que no son TV, Roku ni cámara: ¿es una PC con Sunshine para jugar en la TV?
        if (!d.isPhone && !d.dlna && !d.type.startsWith("Roku") && category(d) == "otro") {
            val rowJ = LinearLayout(this)
            rowJ.orientation = LinearLayout.HORIZONTAL
            rowJ.setPadding(0, dp(6), 0, 0)
            val juegos = pill("🎮 Juegos de la PC", false) { juegosPc(d) }
            juegos.textSize = Tipo.SECUNDARIO
            rowJ.addView(juegos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            // [JUEGOS-PC-1d] atajo a Moonlight en la misma tarjeta (Copiar IP y Encender la PC siguen en el recuadro de Juegos de la PC)
            val luna = pill("🌙 Abrir Moonlight", false) { abrirMoonlight(d) }
            luna.textSize = Tipo.SECUNDARIO
            val lpL = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lpL.leftMargin = dp(8)
            rowJ.addView(luna, lpL)
            box.addView(rowJ)
        }

        if (!d.isPhone) addInventario(box, d)   // [INVENTARIO-RED-1]

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)
        box.layoutParams = lp
        return box
    }

    // ------------------------------------------------------------------ [JUEGOS-PC-1b] juegos de la PC en la TV

    /** Busca Sunshine en [d] con [JuegosPc.buscar] y explica qué hacer. Solo lee la red local. */
    private fun juegosPc(d: NetScan.Device) {
        toast("Buscando Sunshine en " + d.ip + "…")
        Thread {
            val pc = try { JuegosPc.buscar(d.ip) } catch (e: Exception) { null }
            if (pc != null) JuegosPc.recordarMac(this, d.ip)   // [JUEGOS-PC-1c] con la PC encendida se aprende su MAC
            DebugLog.add("JUEGOS-PC: " + d.ip + " Sunshine " + (if (pc != null) "sí" else "no"))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val limite = "\n\nLímite: por DLNA el retraso es de segundos y no sirve para jugar. Para jugar con poca demora se usa Sunshine en la PC y Moonlight en una TV que lo admita (por ejemplo Google TV) o en el teléfono."
                val sabeMac = JuegosPc.macGuardada(this, d.ip).isNotEmpty()
                val texto = if (pc != null)
                    "Esta PC tiene Sunshine: " + pc.nombre + " (" + d.ip + "). " + (if (pc.ocupada) "Ahora hay alguien jugando en ella." else "Está libre.") +
                        "\n\n1. Abre Moonlight en la TV o en el teléfono.\n2. Agrega la PC con la IP " + d.ip + ".\n3. Escribe el PIN que te pida en la página de Sunshine de la PC.\n4. Conecta un mando Bluetooth y elige el juego." + limite
                else
                    "No encontré Sunshine en " + d.ip + ".\n\n" +
                        (if (sabeMac) "Si la PC está apagada, toca «Encender la PC»: CASTV la despierta por red (Wake-on-LAN) y espera a Sunshine.\n\n"
                        else "Si es una PC con juegos: instala Sunshine y déjala encendida en la misma Wi-Fi. Toca este botón una vez con la PC encendida y CASTV aprende cómo despertarla después.\n\n") +
                        "Si Sunshine ya está, revisa que el firewall de Windows lo permita." + limite
                val b = AlertDialog.Builder(this).setTitle("Juegos de la PC").setMessage(texto)
                    .setPositiveButton("Copiar IP") { _, _ ->
                        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("IP", d.ip))
                        toast("IP copiada")
                    }
                    .setNegativeButton("Cerrar", null)
                if (pc == null && sabeMac) b.setNeutralButton("Encender la PC") { _, _ -> encenderPc(d) }
                else if (pc != null) b.setNeutralButton("Abrir Moonlight") { _, _ -> abrirMoonlight(d) }   // [JUEGOS-PC-1d]
                b.show()
            }
        }.start()
    }

    /**
     * [JUEGOS-PC-1d] Abre Moonlight (com.limelight) en este teléfono. Antes copia la IP de la PC para pegarla al agregarla
     * (Moonlight no recibe la IP desde otra app). Si no está instalado, abre su página de la tienda. No manda nada a la red.
     */
    private fun abrirMoonlight(d: NetScan.Device) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("IP", d.ip))
        } catch (e: Exception) { DebugLog.err("JUEGOS-PC-1d copiar IP", e) }
        val abrir = packageManager.getLaunchIntentForPackage(MOONLIGHT)
        if (abrir != null) {
            try {
                startActivity(abrir)
                toast("IP copiada: pégala en Moonlight al agregar la PC")
                DebugLog.add("JUEGOS-PC-1d: Moonlight abierto")
                return
            } catch (e: Exception) { DebugLog.err("JUEGOS-PC-1d abrir", e) }
        }
        DebugLog.add("JUEGOS-PC-1d: Moonlight no está instalado, se abre la tienda")
        toast("Moonlight no está instalado. IP copiada; instálalo y agrégala.")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + MOONLIGHT)))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=" + MOONLIGHT)))
            } catch (e2: Exception) { DebugLog.err("JUEGOS-PC-1d tienda", e2) }
        }
    }

    /** [JUEGOS-PC-1c] Despierta la PC por red y avisa cuando Sunshine contesta (hasta [JuegosPc.ESPERA_MS]). */
    private fun encenderPc(d: NetScan.Device) {
        Toast.makeText(this, "⏻ Encendiendo la PC… (hasta " + JuegosPc.ESPERA_MS / 1000 + " s)", Toast.LENGTH_LONG).show()
        Thread {
            val r = try { JuegosPc.encender(this, d.ip) } catch (e: Exception) { DebugLog.err("JUEGOS-PC-1c", e); false }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val msg = when (r) {
                    true -> "La PC ya está lista: abre Moonlight"
                    false -> "La PC no respondió en " + JuegosPc.ESPERA_MS / 1000 + " s. Revisa que tenga activado Wake-on-LAN (BIOS y tarjeta de red) y que esté por cable; algunas PC solo despiertan así."
                    null -> "CASTV no tiene la MAC de esta PC"
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    // ------------------------------------------------------------------ [INVENTARIO-RED-1] nombre, cuarto y foto

    private fun addInventario(box: LinearLayout, d: NetScan.Device) {
        val zona = LinearLayout(this)
        zona.orientation = LinearLayout.VERTICAL
        fun pintar() {
            zona.removeAllViews()
            val f = InventarioRed.de(this, d.ip, d.udn)
            val rotulo = listOf(f.cuarto, f.nombre).filter { it.isNotEmpty() }.joinToString(" · ")
            if (rotulo.isNotEmpty()) {
                val t = TextView(this)
                t.text = "📍 " + rotulo
                t.textSize = Tipo.SECUNDARIO
                t.setTextColor(txtColor)
                t.setPadding(dp(2), dp(6), dp(2), 0)
                zona.addView(t)
            }
            if (f.foto.isNotEmpty()) {
                val bmp = android.graphics.BitmapFactory.decodeFile(InventarioRed.archivoFoto(this, f.foto).path)
                if (bmp != null) {
                    val iv = android.widget.ImageView(this)
                    iv.setImageBitmap(bmp)
                    iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    iv.contentDescription = "Foto de " + rotulo.ifEmpty { d.ip }
                    val ilp = LinearLayout.LayoutParams(dp(96), dp(96))
                    ilp.topMargin = dp(6)
                    zona.addView(iv, ilp)
                }
            }
            val b = pill("✏️ Nombre, cuarto y foto", false) { editarAparato(d.ip, d.udn) }
            b.textSize = Tipo.SECUNDARIO
            val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            blp.topMargin = dp(6)
            zona.addView(b, blp)
        }
        pintar()
        repintar.getOrPut(d.ip) { ArrayList() }.add { pintar() }
        box.addView(zona)
    }

    private fun refrescar(ip: String) { repintar[ip]?.forEach { it() } }

    private fun editarAparato(ip: String, udn: String) {
        val f = InventarioRed.de(this, ip, udn)
        fun poner(campo: String, valor: String) {
            InventarioRed.anotar(this, f.key, ip, campo, valor)
            refrescar(ip)
            editarAparato(ip, udn)
        }
        Hojas.menu(this, f.nombre.ifEmpty { ip }, listOf(
            "Nombre" to f.nombre.ifEmpty { "Sin nombre" },
            "Cuarto" to f.cuarto.ifEmpty { "Sin cuarto" },
            "Foto" to (if (f.foto.isEmpty()) "Sin foto" else "Cambiar"),
            "Quitar la foto" to "",
            "Historial" to historial(f))) { i ->
            when (i) {
                0 -> Hojas.input(this, "Nombre del aparato", f.nombre.ifEmpty { "Tele de la sala" }, "Guardar") { poner("n", it) }
                1 -> {
                    val cuartos = (InventarioRed.todas(this).map { it.cuarto }.filter { it.isNotEmpty() } +
                        listOf("Sala", "Cocina", "Habitación")).distinct()
                    Hojas.choice(this, "Cuarto", (cuartos + listOf("Otro…", "Sin cuarto")).toTypedArray(), cuartos.indexOf(f.cuarto)) { c ->
                        when {
                            c < cuartos.size -> poner("r", cuartos[c])
                            c == cuartos.size -> Hojas.input(this, "Cuarto", "Patio", "Guardar") { poner("r", it) }
                            else -> poner("r", "")
                        }
                    }
                }
                2 -> {
                    getSharedPreferences("castv_inventario", MODE_PRIVATE).edit().putString("fotoPara", f.key + "\n" + ip).apply()
                    try { elegirFoto.launch("image/*") } catch (e: Exception) { toast("No hay una app para elegir fotos") }
                }
                3 -> {
                    if (f.foto.isNotEmpty()) InventarioRed.archivoFoto(this, f.foto).delete()
                    poner("f", "")
                }
                else -> { }
            }
        }
    }

    private fun ponerFoto(uri: android.net.Uri) {
        val sp = getSharedPreferences("castv_inventario", MODE_PRIVATE)
        val para = (sp.getString("fotoPara", "") ?: "").split("\n")
        if (para.size != 2) return
        val app = applicationContext
        Thread {
            val nombre = InventarioRed.copiarFoto(app, uri)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (nombre == null) { toast("No se pudo usar esa foto"); return@runOnUiThread }
                val antes = InventarioRed.todas(this).firstOrNull { it.key == para[0] }?.foto ?: ""
                if (antes.isNotEmpty()) InventarioRed.archivoFoto(this, antes).delete()
                InventarioRed.anotar(this, para[0], para[1], "f", nombre)
                refrescar(para[1])
                toast("Foto guardada")
            }
        }.start()
    }

    private fun historial(f: InventarioRed.Ficha): String =
        if (f.ultimo == 0L) "Aparece tras el próximo barrido"
        else "Visto " + f.veces + " veces · desde " + TvMemoria.fecha(f.primero) + " · última " + TvMemoria.ago(f.ultimo)

    private fun porCuarto() {
        val l = InventarioRed.todas(this).filter { it.nombre.isNotEmpty() || it.cuarto.isNotEmpty() }
            .sortedWith(compareBy<InventarioRed.Ficha>({ it.cuarto.ifEmpty { "~" }.lowercase() }, { it.nombre.lowercase() }))
        if (l.isEmpty()) { toast("Aún no has puesto nombre ni cuarto: barre la red y toca «✏️» en un aparato"); return }
        val filas = l.map { (it.cuarto.ifEmpty { "Sin cuarto" } + " · " + it.nombre.ifEmpty { it.ip }) to (it.ip + " · " + historial(it)) }
        Hojas.menu(this, "Aparatos por cuarto", filas) { i ->
            val x = l[i]
            editarAparato(x.ip, if (x.key == x.ip) "" else x.key)
        }
    }

    // ------------------------------------------------------------------ [VIGILANTE-RED-1] vigilante de red

    /** Mi red › «🛡 Vigilante de red»: encender o apagar, ver quién se conectó y cuándo, y borrar el historial. */
    private fun vigilanteRed() {
        val on = VigilanteRed.encendido(this)
        val items = listOf(
            (if (on) "🛡 Vigilando: sí (toca para apagar)" else "🛡 Vigilando: no (toca para encender)") to "Cada ~30 min en un Wi-Fi sin límite de datos",
            "📜 Quién se conectó y cuándo" to VigilanteRed.resumen(this),
            "🗑 Borrar el historial" to "")
        Hojas.menu(this, "Vigilante de red", items) { i ->
            when (i) {
                0 -> {
                    VigilanteRed.poner(this, !on)
                    toast(if (on) "Vigilante apagado"
                        else if (!LocalNotices.avisoNuevoActivo(this)) "Encendido: anota quién entra y sale. Para recibir aviso de un equipo nuevo, activa «Equipo nuevo» en Ajustes › Red › Avisos locales"
                        else "Encendido: el primer barrido toma la base y no avisa de lo que ya estaba")
                    vigBtn?.text = if (VigilanteRed.encendido(this)) "🛡 Vigilante de red: sí" else "🛡 Vigilante de red: no"
                }
                1 -> AlertDialog.Builder(this)
                    .setTitle("Quién se conectó y cuándo")
                    .setMessage(VigilanteRed.historialTexto(this) + "\n\nSolo ve lo que contesta al barrido: un teléfono que ignora todo no sale.")
                    .setPositiveButton("Cerrar", null)
                    .show()
                else -> AlertDialog.Builder(this)
                    .setTitle("¿Borrar el historial?")
                    .setPositiveButton("Borrar") { _, _ -> VigilanteRed.borrarHistorial(this); toast("Historial borrado") }
                    .setNegativeButton("Cancelar") { _, _ -> vigilanteRed() }
                    .show()
            }
        }
    }

    // ------------------------------------------------------------------ [RADAR-BT-1] radar Bluetooth

    /**
     * Mi red › «📡 Radar Bluetooth»: lista los aparatos Bluetooth de bajo consumo que se oyen, del más fuerte al más débil, y al tocar uno lo sigue
     * con «caliente» (te acercas) o «frío» (te alejas). Se detiene al cerrar y a los 5 minutos. Solo escucha: no conecta ni empareja.
     */
    private fun radarBt() {
        if (!RadarBt.disponible(this)) { toast("Este teléfono no tiene Bluetooth de bajo consumo"); return }
        if (!RadarBt.hayPermisos(this)) {
            AlertDialog.Builder(this)
                .setTitle("Permiso para buscar aparatos")
                .setMessage("Android lo llama «Dispositivos cercanos» (en versiones anteriores, la ubicación). CASTV solo escucha los anuncios Bluetooth para ordenarlos por señal: no se conecta, no empareja y no guarda nada.")
                .setPositiveButton("Dar permiso") { _, _ -> pedirBluetooth.launch(RadarBt.permisos()) }
                .setNegativeButton("Ahora no", null)
                .show()
            return
        }
        val ses = RadarBt.Sesion(this)
        if (!ses.iniciar()) {
            if (ses.error == "apagado") {
                AlertDialog.Builder(this)
                    .setTitle("Bluetooth apagado")
                    .setMessage("Enciéndelo para buscar aparatos cercanos.")
                    .setPositiveButton("Abrir ajustes") { _, _ ->
                        try { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) { toast("No se pudo abrir los ajustes") }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            } else toast("No se pudo iniciar la búsqueda: " + ses.error)
            return
        }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val t0 = System.currentTimeMillis()
        var sigue: String? = null
        var sigueNombre = ""
        var parado = false
        val cab = TextView(this)
        cab.textSize = Tipo.SECUNDARIO
        cab.setTextColor(txtColor)
        cab.setPadding(dp(20), dp(10), dp(20), dp(6))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val sv = ScrollView(this)
        sv.addView(col)
        val raiz = LinearLayout(this)
        raiz.orientation = LinearLayout.VERTICAL
        raiz.addView(cab)
        raiz.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)))
        val dlg = AlertDialog.Builder(this).setTitle("Radar Bluetooth").setView(raiz).setNegativeButton("Cerrar", null).create()

        fun fila(texto: String, grande: Boolean, alTocar: () -> Unit): TextView {
            val t = TextView(this)
            t.text = texto
            t.textSize = if (grande) Tipo.FILA else Tipo.SECUNDARIO
            t.setTextColor(txtColor)
            t.minHeight = dp(48)
            t.gravity = Gravity.CENTER_VERTICAL
            t.setPadding(dp(20), dp(6), dp(20), dp(6))
            t.isClickable = true
            t.setOnClickListener { alTocar() }
            return t
        }

        val tick = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed || !dlg.isShowing) { ses.detener(); return }
                val ahora = System.currentTimeMillis()
                if (!parado && ahora - t0 > RadarBtLogica.MAX_MS) { parado = true; ses.detener() }
                val lista = ses.lista(ahora)
                col.removeAllViews()
                val id = sigue
                if (id != null) {
                    val foco = lista.firstOrNull { it.id == id }
                    cab.textSize = Tipo.FILA
                    cab.setTypeface(null, Typeface.BOLD)
                    cab.text = if (foco == null) "Buscando «$sigueNombre»…\nNo se oye ahora" else RadarBtLogica.textoSeguimiento(foco)
                    col.addView(fila("◀ Ver todos", false) { sigue = null })
                } else {
                    cab.textSize = Tipo.SECUNDARIO
                    cab.setTypeface(null, Typeface.NORMAL)
                    cab.text = when {
                        parado -> "Se detuvo a los 5 minutos para cuidar la batería. Ciérralo y ábrelo para seguir."
                        lista.isEmpty() -> "Buscando aparatos cerca…" + (if (ses.error.isNotEmpty()) " (" + ses.error + ")" else "")
                        else -> lista.size.toString() + " aparatos cerca. Toca uno para seguirlo: caliente = más cerca."
                    }
                    for (v in lista.take(40)) col.addView(fila(RadarBtLogica.fila(v), false) { sigue = v.id; sigueNombre = RadarBtLogica.nombreVisible(v) })
                }
                h.postDelayed(this, 700L)
            }
        }
        dlg.setOnDismissListener { parado = true; h.removeCallbacks(tick); ses.detener() }
        dlg.show()
        h.post(tick)
    }

    // ------------------------------------------------------------------ [COBERTURA-1] mapa de cobertura Wi-Fi

    /** Mi red › «📶 Mapa de cobertura»: los cuartos medidos (del mejor al peor), «Medir aquí», los canales y borrar. */
    private fun coberturaWifi() {
        val ps = CoberturaLogica.ordenados(Cobertura.todos(this))
        val items = ArrayList<Pair<String, String>>()
        for (p in ps) items.add((CoberturaLogica.emoji(CoberturaLogica.gravedad(p)) + " " + p.cuarto) to CoberturaLogica.detalle(p))
        items.add("＋ Medir aquí…" to (if (ps.isEmpty()) "Ponte en un cuarto y toca aquí" else CoberturaLogica.resumen(ps)))
        items.add("📡 Canales de Wi-Fi" to "Cuál está menos cargado")
        if (ps.isNotEmpty()) items.add("🗑 Borrar el mapa" to "")
        if (ps.isEmpty()) extras.remove("Mapa de cobertura") else extras["Mapa de cobertura"] = CoberturaLogica.textoMapa(ps)
        Hojas.menu(this, "Mapa de cobertura", items) { i ->
            when {
                i < ps.size -> puntoCobertura(ps[i])
                i == ps.size -> pedirCuarto()
                i == ps.size + 1 -> canalesWifi()
                else -> AlertDialog.Builder(this)
                    .setTitle("¿Borrar el mapa?")
                    .setMessage("Se quitan los " + ps.size + " cuartos medidos de este teléfono.")
                    .setPositiveButton("Borrar") { _, _ -> Cobertura.borrarTodo(this); extras.remove("Mapa de cobertura"); toast("Mapa borrado") }
                    .setNegativeButton("Cancelar") { _, _ -> coberturaWifi() }
                    .show()
            }
        }
    }

    private fun puntoCobertura(p: CoberturaLogica.Punto) {
        AlertDialog.Builder(this)
            .setTitle(p.cuarto)
            .setItems(arrayOf<CharSequence>("Medir otra vez aquí", "Quitar este cuarto")) { _, w ->
                if (w == 0) medirAqui(p.cuarto) else { Cobertura.quitar(this, p.cuarto); coberturaWifi() }
            }
            .setNegativeButton("Volver") { _, _ -> coberturaWifi() }
            .show()
    }

    /** Elegir el cuarto entre los que ya tienen nombre en «Aparatos por cuarto», o escribir otro. */
    private fun pedirCuarto() {
        val sug = InventarioRed.todas(this).map { it.cuarto.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
        if (sug.isEmpty()) { escribirCuarto(); return }
        val labels = ArrayList<CharSequence>()
        for (s in sug) labels.add(s)
        labels.add("Escribir otro nombre…")
        AlertDialog.Builder(this)
            .setTitle("¿En qué cuarto estás?")
            .setItems(labels.toTypedArray()) { _, w -> if (w < sug.size) medirAqui(sug[w]) else escribirCuarto() }
            .setNegativeButton("Volver") { _, _ -> coberturaWifi() }
            .show()
    }

    private fun escribirCuarto() {
        val et = android.widget.EditText(this)
        et.hint = "Cuarto, por ejemplo: Sala"
        et.setSingleLine(true)
        val caja = android.widget.FrameLayout(this)
        caja.setPadding(dp(20), dp(10), dp(20), 0)
        caja.addView(et)
        AlertDialog.Builder(this)
            .setTitle("¿En qué cuarto estás?")
            .setView(caja)
            .setPositiveButton("Medir") { _, _ ->
                val n = CoberturaLogica.limpiarNombre(et.text.toString())
                if (n.isEmpty()) { toast("Escribe el nombre del cuarto"); coberturaWifi() } else medirAqui(n)
            }
            .setNegativeButton("Cancelar") { _, _ -> coberturaWifi() }
            .show()
    }

    /** Mide aquí (unos 5 segundos) y guarda el punto; después reabre el mapa. */
    private fun medirAqui(cuarto: String) {
        val msg = TextView(this)
        msg.textSize = Tipo.SECUNDARIO
        msg.setTextColor(txtColor)
        msg.setPadding(dp(20), dp(12), dp(20), dp(8))
        msg.text = "Midiendo en «$cuarto»… quédate en el cuarto"
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val dlg = AlertDialog.Builder(this)
            .setTitle("Midiendo")
            .setView(msg)
            .setNegativeButton("Cancelar") { _, _ -> stop.set(true) }
            .setCancelable(false)
            .create()
        dlg.show()
        Thread {
            val p = try {
                Cobertura.medir(this, cuarto, { stop.get() }) { t -> runOnUiThread { if (!stop.get()) msg.text = t } }
            } catch (e: Exception) {
                DebugLog.err("COBERTURA medir", e)
                null
            }
            runOnUiThread {
                try { dlg.dismiss() } catch (e: Exception) { }
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (!stop.get()) {
                    if (p == null) toast("No se pudo medir: ¿estás conectado al Wi-Fi?")
                    else when (Cobertura.guardarPunto(this, p)) {
                        2 -> toast("Ya hay ${CoberturaLogica.MAX_PUNTOS} cuartos (el máximo): quita alguno")
                        else -> toast(CoberturaLogica.emoji(CoberturaLogica.gravedad(p)) + " " + p.cuarto + ": " + p.rssi + " dBm")
                    }
                }
                coberturaWifi()
            }
        }.start()
    }

    /** Qué canal de Wi-Fi está menos cargado según las redes de alrededor. Pide el permiso de ubicación si falta. */
    private fun canalesWifi() {
        if (!Cobertura.hayPermiso(this)) {
            AlertDialog.Builder(this)
                .setTitle("Permiso de ubicación")
                .setMessage("Android exige el permiso de ubicación para ver las redes Wi-Fi de alrededor. CASTV solo cuenta cuántas hay y en qué canal están: no guarda sus nombres ni tu posición.")
                .setPositiveButton("Dar permiso") { _, _ -> pedirUbicacion.launch(android.Manifest.permission.ACCESS_FINE_LOCATION) }
                .setNegativeButton("Ahora no") { _, _ -> coberturaWifi() }
                .show()
            return
        }
        val msg = TextView(this)
        msg.textSize = Tipo.SECUNDARIO
        msg.setTextColor(txtColor)
        msg.setPadding(dp(20), dp(12), dp(20), dp(8))
        msg.text = "Buscando redes de alrededor… unos 4 segundos"
        val espera = AlertDialog.Builder(this).setTitle("Canales de Wi-Fi").setView(msg).setCancelable(false).create()
        espera.show()
        Thread {
            val redes = try { Cobertura.escanear(this) } catch (e: Exception) { DebugLog.err("COBERTURA canales", e); null }
            val w = try { NetMeter.readWifi(this) } catch (e: Exception) { null }
            runOnUiThread {
                try { espera.dismiss() } catch (e: Exception) { }
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (redes == null) { toast("Falta el permiso de ubicación"); return@runOnUiThread }
                val txt = CoberturaLogica.textoCanales(redes, w?.freqMhz ?: 0, w?.rssi ?: 0)
                extras["Canales de Wi-Fi"] = txt
                val out = TextView(this)
                out.textSize = Tipo.METADATO
                out.typeface = Typeface.MONOSPACE
                out.setTextColor(txtColor)
                out.setTextIsSelectable(true)
                out.setPadding(dp(20), dp(12), dp(20), dp(8))
                out.text = txt
                val sv = ScrollView(this)
                sv.addView(out)
                AlertDialog.Builder(this)
                    .setTitle("Canales de Wi-Fi")
                    .setView(sv)
                    .setPositiveButton("Copiar") { _, _ ->
                        try {
                            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Canales de Wi-Fi", txt))
                            toast("📋 Copiado")
                        } catch (e: Exception) { toast("No se pudo copiar") }
                    }
                    .setNegativeButton("Volver") { _, _ -> coberturaWifi() }
                    .show()
            }
        }.start()
    }

    /**
     * [ROUTER-PANEL-1] Abre el panel del router en el navegador del teléfono, sin guardar ni pedir usuario ni clave.
     * Si solo ofrece http, avisa antes: lo que se escriba viaja sin cifrar por el Wi-Fi.
     */
    private fun abrirPanelRouter(d: NetScan.Device) {
        val par = RedFicha.panelUrl(d) ?: run { toast("Este equipo no abrió un puerto web"); return }
        val url = par.first
        val http = par.second
        fun abrir() {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                DebugLog.add("PANEL ROUTER: abierto por " + (if (http) "http" else "https"))
            } catch (e: Exception) {
                toast("No hay navegador para abrirlo")
                DebugLog.err("PANEL ROUTER", e)
            }
        }
        if (!http) { abrir(); return }
        AlertDialog.Builder(this)
            .setTitle("El panel va por http")
            .setMessage("Este router solo ofrece http: el usuario y la clave que escribas viajan sin cifrar por tu Wi-Fi. Ábrelo solo en tu casa. CASTV no guarda ni pide usuario ni clave.")
            .setPositiveButton("Abrir igual") { _, _ -> abrir() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * [VPN-DNS-TV-1] Cómo filtrar anuncios en la TV con un DNS, con la advertencia de que puede romper apps y cómo volver atrás.
     * El teléfono no puede darle a la TV su VPN ni su DNS (Android lo impide sin root): el cambio se hace en el router o en la TV.
     */
    private fun asistenteDns() {
        val texto = "Android no deja que el teléfono le dé a la TV su VPN ni su DNS. Lo que sí sirve es un DNS filtrado en el router (cubre todas las TV) o en los ajustes de red de la TV.\n\n" +
            "Opciones: AdGuard DNS (94.140.14.14 y 94.140.15.15, bloquea anuncios y rastreadores) o Quad9 (9.9.9.9, bloquea sitios peligrosos, no anuncios).\n\n" +
            "Router: Ajustes › Avanzado › Desarrollo › Red y TVs › tarjeta del router › «Abrir panel del router» y busca DNS. TV: Ajustes de red, IP manual, DNS (no todas las TV, y puede que la Roku no, lo dejan cambiar).\n\n" +
            DnsTv.ADVERTENCIA + "\n\n" + DnsTv.VOLVER
        val d = AlertDialog.Builder(this)
            .setTitle("Filtrar anuncios en la TV")
            .setMessage(texto)
            .setPositiveButton("Probar un DNS", null)
            .setNegativeButton("Cerrar", null)
            .create()
        d.setOnShowListener {
            try { d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent); d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent) } catch (e: Exception) { }
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { d.dismiss(); elegirDns() }
        }
        d.show()
    }

    /** [VPN-DNS-TV-1] Elegir qué DNS probar: uno conocido, el de la red del teléfono u otro escrito a mano. */
    private fun elegirDns() {
        val items = arrayOf(DnsTv.ADGUARD, DnsTv.QUAD9, DnsTv.CLOUDFLARE + " (sin filtro)", DnsTv.DE_MI_RED, "Otro (escribir la dirección)…")
        AlertDialog.Builder(this)
            .setTitle("¿Qué DNS pruebo?")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> probarDns(DnsTv.ADGUARD, DnsTv.direccion(DnsTv.ADGUARD))
                    1 -> probarDns(DnsTv.QUAD9, DnsTv.direccion(DnsTv.QUAD9))
                    2 -> probarDns(DnsTv.CLOUDFLARE, DnsTv.direccion(DnsTv.CLOUDFLARE))
                    3 -> {
                        val ip = DnsTv.dnsDeLaRed(this)
                        if (ip == null) toast("No pude leer el DNS de tu red") else probarDns(DnsTv.DE_MI_RED, ip)
                    }
                    else -> {
                        val et = android.widget.EditText(this)
                        et.hint = "Por ejemplo 9.9.9.9"
                        et.setSingleLine(true)
                        et.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                        et.setTextColor(txtColor)
                        et.setHintTextColor(mutedColor)
                        val box = LinearLayout(this)
                        box.setPadding(dp(20), dp(8), dp(20), 0)
                        box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                        AlertDialog.Builder(this)
                            .setTitle("Dirección del DNS")
                            .setView(box)
                            .setPositiveButton("Probar") { _, _ ->
                                val ip = et.text.toString().trim()
                                if (CamRemoto.aEntero(ip) == null) toast("Escribe una dirección IPv4, por ejemplo 9.9.9.9") else probarDns(DnsTv.OTRO, ip)
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
            }
            .show()
    }

    /** [VPN-DNS-TV-1] Prueba el DNS en un hilo y enseña el informe copiable (sin IPs). */
    private fun probarDns(nombre: String, ip: String?) {
        if (ip == null) return
        val cancelado = BooleanArray(1)
        val prog = AlertDialog.Builder(this)
            .setTitle("Probando el DNS…")
            .setMessage("Unos segundos.")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado[0] = true }
            .create()
        prog.show()
        val app = applicationContext
        Thread {
            val r = try { DnsTv.probar(nombre, ip) } catch (e: Throwable) { DebugLog.err("VPN-DNS-TV probar", e); null }
            val vpn = try { CamRemoto.estado(app).vpn } catch (e: Throwable) { false }
            runOnUiThread {
                try { prog.dismiss() } catch (e: Exception) { }
                if (cancelado[0] || isFinishing) return@runOnUiThread
                if (r == null) { toast("No se pudo hacer la prueba"); return@runOnUiThread }
                val txt = DnsTv.informe(r, vpn)
                AlertDialog.Builder(this)
                    .setTitle("Resultado")
                    .setMessage(txt)
                    .setPositiveButton("Copiar informe") { _, _ ->
                        try {
                            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("DNS de la TV", txt))
                            toast("📋 Copiado")
                        } catch (e: Exception) { toast("No se pudo copiar") }
                    }
                    .setNegativeButton("Cerrar", null)
                    .show()
            }
        }.start()
    }

    private fun sectionTitle(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.SECUNDARIO
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(txtColor)
        t.setPadding(dp(4), dp(12), dp(4), dp(4))
        return DevUi.onImage(t)   // [DESARROLLO-TRANSP-1]
    }

    private fun plain(text: String, color: Int): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.METADATO
        t.setTextColor(color)
        t.setPadding(dp(4), dp(2), dp(4), dp(2))
        return DevUi.onImage(t)   // [DESARROLLO-TRANSP-1]
    }

    /** Elige este equipo como TV (como «Elegir TV»): lo recuerda, lee sus rutas UPnP y queda como salida. */
    private fun useAsTv(d: NetScan.Device) {
        val nm = limpio(d.name).ifEmpty { d.ip }
        toast("Conectando con $nm…")
        Thread {
            try {
                getSharedPreferences("castv", MODE_PRIVATE).edit().putString("tvIp", d.ip).apply()
                TvController.select(TvController.Tv(nm, d.ip, d.dlnaPort, d.dlnaPath))
                DebugLog.add("BARRIDO: TV elegida " + d.ip + ":" + d.dlnaPort)
                runOnUiThread { toast("✅ TV elegida: $nm. Vuelve a CASTV y pasa a modo TV.") }
            } catch (e: Exception) {
                DebugLog.err("BARRIDO usar TV", e)
                runOnUiThread { toast("No se pudo elegir esa TV") }
            }
        }.start()
    }

    /** [ROKU-34e] Elige un Roku como TV: lo recuerda y queda como salida (se maneja por ECP, no por DLNA). */
    private fun useAsRoku(d: NetScan.Device) {
        val nm = limpio(d.name).ifEmpty { d.ip }
        toast("Conectando con $nm…")
        Thread {
            try {
                getSharedPreferences("castv", MODE_PRIVATE).edit().putString("tvIp", d.ip).apply()
                TvController.select(TvController.Tv(nm, d.ip, RokuEcp.PORT, "/"))
                DebugLog.add("BARRIDO: Roku elegido " + d.ip + ":" + RokuEcp.PORT)
                runOnUiThread { toast("✅ TV elegida: $nm. Vuelve a CASTV y pasa a modo TV.") }
            } catch (e: Exception) {
                DebugLog.err("BARRIDO usar Roku", e)
                runOnUiThread { toast("No se pudo elegir ese Roku") }
            }
        }.start()
    }

    // ------------------------------------------------------------------ [TV-DIAG-1] ficha y prueba

    private fun fullReport(): String =   // [DEV-HUB-1] informe completo de desarrollador + último barrido + fichas y pruebas en pantalla
        DevReport.build(this) + (if (report.isNotEmpty()) "\n\n— Último barrido (esta sesión) —\n" + report else "") +
            extras.entries.joinToString("") { "\n" + it.key + ":\n" + it.value + "\n" }

    private fun recetaTexto(ip: String): String? =
        TvReceta.aprendida(this, ip)?.let { "Receta guardada para esta TV: " + it.texto + " (" + it.id + ")" }

    /** [ROKU-RECEPTOR-2] Pregunta si el receptor está instalado y lo escribe en la ficha del Roku. */
    private fun comprobarReceptor(ip: String, t: TextView) {
        t.text = "Receptor CASTV: comprobando…"
        Thread {
            val e = RokuReceptor.estado(ip)
            runOnUiThread { if (!isFinishing && !isDestroyed) t.text = RokuReceptor.texto(e) }
        }.start()
    }

    /** [ROKU-RECEPTOR-2] Pasos para instalar el receptor. Los botones no cierran el cuadro, para seguirlo leyendo. */
    private fun guiaReceptor(ip: String, estado: TextView) {
        val pasos = "1. Toca «Guardar zip». Queda en Descargas › CASTV.\n\n" +
            "2. En el mando del Roku: Inicio 3 veces, Arriba 2, Derecha, Izquierda, Derecha, Izquierda, Derecha. " +
            "Activa el modo desarrollador y pon la clave que tú quieras (CASTV no la pide ni la guarda).\n\n" +
            "3. Toca «Abrir página» (http://$ip). Usuario: rokudev, con tu clave. Toca Upload, elige castv-receptor.zip " +
            "y luego «Install with zip».\n\n" +
            "4. Toca «Cerrar» y después «Comprobar».\n\n" +
            "Si el navegador solo te ofrece fotos y cámara, abre esa dirección con otro navegador o desde una PC."
        val dlg = AlertDialog.Builder(this)
            .setTitle("Instalar receptor CASTV")
            .setMessage(pasos)
            .setPositiveButton("Guardar zip", null)
            .setNeutralButton("Abrir página", null)
            .setNegativeButton("Cerrar") { _, _ -> comprobarReceptor(ip, estado) }
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            Thread {
                val nombre = RokuReceptor.guardarZip(applicationContext)
                runOnUiThread {
                    toast(if (nombre != null) "Guardado en Descargas/CASTV: $nombre" else "No se pudo guardar el zip")
                }
            }.start()
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            try {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://$ip")), "Abrir con"))
            } catch (e: Exception) { toast("Abre http://$ip en un navegador") }
        }
    }

    private fun showOut(out: TextView, ip: String, text: String) {
        out.text = text
        out.visibility = View.VISIBLE
        extras[ip] = text
    }

    /** Lee la ficha de la TV (UPnP + formatos que dice aceptar) y la deja en pantalla. No cambia la TV elegida. */
    // ------------------------------------------------------------------ [COMPAT-TV-2] perfiles de TV

    private fun compartirPerfil(d: NetScan.Device) {
        toast("Leyendo el modelo de la TV…")
        Thread {
            val t = try { TvCompat.exportar(this, d.ip, d.dlnaPort, d.dlnaPath) } catch (e: Exception) { DebugLog.err("TV COMPAT", e); null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (t == null) { toast("La TV no dice su modelo: no hay perfil que compartir"); return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("Esto es todo lo que se comparte").setMessage(t)
                    .setPositiveButton("Guardar archivo") { _, _ -> perfilPendiente = t; guardarPerfil.launch("perfil-tv.json") }
                    .setNeutralButton("Ver QR") { _, _ -> qrPerfil(t) }
                    .setNegativeButton("Cerrar", null).show()
            }
        }.start()
    }

    private fun qrPerfil(t: String) {
        val bmp = QrImage.make(t, dp(280))
        if (bmp == null) { toast("No se pudo crear el QR"); return }
        val img = android.widget.ImageView(this)
        img.setImageBitmap(bmp)
        img.adjustViewBounds = true
        img.setPadding(dp(16), dp(16), dp(16), dp(8))
        AlertDialog.Builder(this).setView(img)
            .setMessage("El otro teléfono lo lee con su cámara, copia el texto y usa Importar perfil › Pegar texto.")
            .setPositiveButton("Cerrar", null).show()
    }

    private fun importarPerfil() {
        AlertDialog.Builder(this).setTitle("Importar perfil")
            .setItems(arrayOf("Desde un archivo", "Pegar texto")) { _, i ->
                if (i == 0) abrirPerfil.launch("*/*")
                else {
                    val campo = android.widget.EditText(this)
                    campo.maxLines = 8
                    AlertDialog.Builder(this).setTitle("Pega el perfil").setView(campo)
                        .setPositiveButton("Revisar") { _, _ -> revisarPerfil(campo.text.toString()) }
                        .setNegativeButton("Cancelar", null).show()
                }
            }.show()
    }

    private fun revisarPerfil(texto: String) {
        val o = TvCompat.leer(texto)
        if (o == null) { toast("Ese texto no es un perfil de TV válido"); return }
        AlertDialog.Builder(this).setTitle("Guardar este perfil")
            .setMessage("Marca: " + o.optString("marca") + "\nModelo: " + o.optString("modelo") +
                "\nPerfil: " + o.optString("perfil") + "\nReceta: " + o.optString("receta") +
                "\nPrueba: " + o.optString("prueba"))
            .setPositiveButton("Guardar") { _, _ -> TvCompat.guardar(this, o); toast("Guardado. Vuelve a elegir la TV para aplicarlo") }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun readFicha(d: NetScan.Device, out: TextView) {
        showOut(out, d.ip, "Leyendo la ficha de ${d.ip}…")
        Thread {
            val f = try { TvFicha.read(d.ip, d.dlnaPort, d.dlnaPath) } catch (e: Exception) { DebugLog.err("FICHA TV", e); null }
            if (f != null) TvFicha.save(this, f)
            val txt = if (f == null) "No se pudo leer la ficha" else (TvFicha.loadFicha(this, d.ip) ?: f.texto())
            runOnUiThread { if (!isFinishing && !isDestroyed) showOut(out, d.ip, txt) }
        }.start()
    }

    /** Prueba paso a paso (ver TvPrueba). La TV probada queda elegida como salida, igual que con «Usar como TV». */
    private fun runTest(d: NetScan.Device, out: TextView) {
        if (testing) { toast("Ya hay una prueba en marcha"); return }
        testing = true
        val nm = d.name.ifEmpty { d.ip }
        showOut(out, d.ip, "Probando $nm… se oirá un tono suave en la TV unos segundos.")
        Thread {
            val sb = StringBuilder()
            val fin = try {
                TvPrueba.run(this, nm, d.ip, d.dlnaPort, d.dlnaPath) { paso ->
                    sb.append(paso.linea()).append('\n')
                    val txt = "Probando $nm…\n$sb"
                    runOnUiThread { if (!isFinishing && !isDestroyed) showOut(out, d.ip, txt) }
                }
            } catch (e: Exception) {
                DebugLog.err("PRUEBA TV", e)
                "La prueba se interrumpió"
            }
            val ficha = TvFicha.loadFicha(this, d.ip)
            val rect = recetaTexto(d.ip)
            val all = (if (ficha != null) ficha + "\n\n" + fin else fin) + (if (rect != null) "\n\n" + rect else "")
            runOnUiThread {
                testing = false
                if (!isFinishing && !isDestroyed) showOut(out, d.ip, all)
            }
        }.start()
    }

    // ------------------------------------------------------------------ [MEDIDOR-RED-1] medidor de red

    /** Mide Wi-Fi, router y TV elegida (ver NetMeter) y lo muestra en un diálogo con «Copiar», «Medir otra vez» y «Cerrar». */
    private fun openMeter() {
        val out = TextView(this)
        out.textSize = Tipo.METADATO
        out.typeface = Typeface.MONOSPACE
        out.setTextColor(txtColor)
        out.setTextIsSelectable(true)
        out.setPadding(dp(20), dp(12), dp(20), dp(8))
        out.text = "Preparando…"
        val sv = ScrollView(this)
        sv.addView(out)
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val busy = java.util.concurrent.atomic.AtomicBoolean(false)
        var last = ""
        val dlg = AlertDialog.Builder(this)
            .setTitle("Medidor de red")
            .setView(sv)
            .setPositiveButton("Copiar", null)
            .setNeutralButton("Medir otra vez", null)
            .setNegativeButton("Cerrar", null)
            .create()
        fun go() {
            if (!busy.compareAndSet(false, true)) return
            last = ""
            out.text = "Midiendo…"
            Thread {
                val res = try {
                    NetMeter.run(this, { stop.get() }) { p -> runOnUiThread { if (busy.get() && !stop.get()) out.text = p } }
                } catch (e: Exception) {
                    DebugLog.err("MEDIDOR-RED", e)
                    null
                }
                runOnUiThread {
                    busy.set(false)
                    if (stop.get() || isFinishing || isDestroyed) return@runOnUiThread
                    last = res?.text() ?: ""
                    out.text = if (res == null) "No se pudo medir." else last
                    if (res != null) extras["Medidor de red"] = last   // va en Copiar y Compartir informe
                }
            }.start()
        }
        dlg.setOnShowListener {
            dlg.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (last.isEmpty()) toast("Aún no hay resultado") else try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Medidor de red", last))
                    toast("📋 Resultado copiado")
                } catch (e: Exception) { toast("No se pudo copiar") }
            }
            dlg.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener { go() }
        }
        dlg.setOnDismissListener { stop.set(true) }
        dlg.show()
        go()
    }

    // ------------------------------------------------------------------ botones

    private fun addBarButton(bar: LinearLayout, b: TextView) {
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.marginStart = dp(3)
        lp.marginEnd = dp(3)
        b.textSize = Tipo.SECUNDARIO
        b.setPadding(dp(4), 0, dp(4), 0)
        bar.addView(b, lp)
    }

    private fun pill(text: String, on: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = Tipo.SECUNDARIO
        t.gravity = Gravity.CENTER
        t.minHeight = dp(48)   // objetivo táctil de 48 dp
        t.setPadding(dp(16), 0, dp(16), 0)
        styleChip(t, on)
        t.setOnClickListener { onClick() }
        return t
    }

    private fun styleChip(t: TextView, on: Boolean) {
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

    private fun copyReport() {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Informe CASTV", fullReport()))
            toast("📋 Informe copiado")
        } catch (e: Exception) {
            toast("No se pudo copiar")
        }
    }

    private fun shareReport() {
        try {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, fullReport()),
                "Compartir informe"))
        } catch (e: Exception) {
            toast("No se pudo abrir el selector para compartir")
        }
    }
}
