package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.Locale

/**
 * [DEV-TABS-1] Pestañas «Servidor» y «Herramientas» de Desarrollo.
 * [DEV-PRO-2] «Servidor» pasa a ser un panel de estado (semáforo general, conexión, teléfono y registro, que se
 * refresca solo cada 2 s) con «Diagnóstico rápido»; «Herramientas» muestra título y explicación en cada botón.
 * Todo es lectura: no cambia la reproducción ni el servidor.
 */
class DevToolsActivity : CastvActivity() {

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private var tabId = 2
    private val vals = HashMap<String, TextView>()   // [DEV-PRO-2] valores del panel que se refrescan solos
    private var hero: TextView? = null
    private var heroSub: TextView? = null
    private var diagOut: TextView? = null
    private var diagBusy = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val tab = intent.getIntExtra("tab", 2)
        tabId = tab
        val txt = ContextCompat.getColor(this, R.color.vlc_text)
        val muted = ContextCompat.getColor(this, R.color.vlc_muted)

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

        root.addView(DevUi.header(this,
            if (tab == 2) "Desarrollo · servidor" else "Desarrollo · herramientas",
            if (tab == 2) "Estado y salud de la app, de un vistazo" else "Informes, limpieza y pruebas"))

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(12), dp(4), dp(12), dp(12))

        /** «Título\nexplicación»: la segunda línea más pequeña y apagada. */
        fun twoLines(label: String): CharSequence {
            val i = label.indexOf('\n')
            if (i < 0) return label
            val sb = SpannableStringBuilder(label)
            sb.setSpan(RelativeSizeSpan(0.82f), i + 1, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(muted), i + 1, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return sb
        }

        fun button(icon: Int, label: String, onClick: () -> Unit) {
            val t = TextView(this)
            t.text = twoLines(label)
            t.textSize = Tipo.FILA
            t.setTextColor(txt)
            t.gravity = Gravity.CENTER_VERTICAL
            t.minHeight = dp(56)
            t.setPadding(dp(18), dp(6), dp(18), dp(6))
            t.compoundDrawablePadding = dp(14)   // [DEV-ICONOS-1] icono vectorial en vez de emoji
            t.setCompoundDrawablesRelative(DevUi.icon(this, icon, Themes.accentNow(this), 22), null, null, null)
            t.background = DevUi.card(this)
            t.setOnClickListener { onClick() }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            box.addView(t, lp)
        }

        /** Tarjeta con título en el color de acento; devuelve su interior para añadir filas. */
        fun card(title: String): LinearLayout {
            val c = LinearLayout(this)
            c.orientation = LinearLayout.VERTICAL
            c.setPadding(dp(16), dp(12), dp(16), dp(12))
            c.background = DevUi.card(this)
            val t = TextView(this)
            t.text = title
            t.textSize = Tipo.METADATO
            t.setTypeface(null, Typeface.BOLD)
            t.setTextColor(Themes.accentNow(this))
            t.setPadding(0, 0, 0, dp(6))
            c.addView(t)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(10)
            box.addView(c, lp)
            return c
        }

        /** Fila «nombre … valor»; el valor se guarda en [vals] con la clave [key] para refrescarlo. */
        fun kv(c: LinearLayout, key: String, label: String) {
            val r = LinearLayout(this)
            r.orientation = LinearLayout.HORIZONTAL
            r.setPadding(0, dp(4), 0, dp(4))
            val l = TextView(this)
            l.text = label
            l.textSize = Tipo.SECUNDARIO
            l.setTextColor(muted)
            val v = TextView(this)
            v.textSize = Tipo.SECUNDARIO
            v.setTextColor(txt)
            v.gravity = Gravity.END
            v.setTextIsSelectable(true)
            r.addView(l, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f))
            r.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f))
            vals[key] = v
            c.addView(r)
        }

        if (tab == 2) {
            // Semáforo general
            val h = LinearLayout(this)
            h.orientation = LinearLayout.VERTICAL
            h.setPadding(dp(18), dp(16), dp(18), dp(16))
            h.background = DevUi.card(this)
            val ht = TextView(this)
            ht.textSize = Tipo.GRANDE
            ht.setTypeface(null, Typeface.BOLD)
            val hs = TextView(this)
            hs.textSize = Tipo.SECUNDARIO
            hs.setTextColor(muted)
            hs.setLineSpacing(0f, 1.2f)
            hs.setPadding(0, dp(4), 0, 0)
            h.addView(ht)
            h.addView(hs)
            hero = ht
            heroSub = hs
            val hlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            hlp.bottomMargin = dp(10)
            box.addView(h, hlp)

            button(R.drawable.ic_dev_pulse, "Diagnóstico rápido\nWi-Fi, servidor y TV en unos segundos") { quickDiag() }
            val d = TextView(this)
            d.textSize = Tipo.METADATO
            d.typeface = Typeface.MONOSPACE
            d.setTextColor(txt)
            d.setTextIsSelectable(true)
            d.setPadding(dp(14), dp(10), dp(14), dp(10))
            d.background = DevUi.card(this)
            d.visibility = View.GONE
            diagOut = d
            val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            dlp.bottomMargin = dp(10)
            box.addView(d, dlp)

            val c1 = card("CONEXIÓN")
            kv(c1, "tv", "TV elegida")
            kv(c1, "phone", "Teléfono")
            kv(c1, "guard", "Servidor protegido")
            kv(c1, "perfil", "Perfil de la TV")
            kv(c1, "calidad", "Calidad en vivo")
            val c2 = card("TELÉFONO")
            kv(c2, "sis", "Equipo")
            kv(c2, "app", "CASTV")
            kv(c2, "ram", "Memoria de la app")
            kv(c2, "hilos", "Hilos activos")
            kv(c2, "bat", "Batería")
            kv(c2, "disco", "Espacio libre")
            val s1 = card("SALUD")   // [SALUD-44] cierres, memoria, calor y red juntos
            kv(s1, "cierres", "Cierres inesperados")   // [CRASH-1]
            kv(s1, "memoria", "Memoria del teléfono")
            kv(s1, "usoapp", "CASTV en total")
            kv(s1, "calor", "Calor (batería)")
            kv(s1, "red", "Red")
            kv(s1, "datos", "Datos de CASTV")
            val c3 = card("REGISTRO")
            kv(c3, "lineas", "Líneas")
            kv(c3, "ultima", "Última falla")

            button(R.drawable.ic_dev_refresh, "Actualizar") { refresh() }
            button(R.drawable.ic_dev_tv, "Elegir TV") { TvElegir.mostrar(this) { refresh() } }
            button(R.drawable.ic_dev_copy, "Copiar datos técnicos") { copy(DevReport.resumen(this)) }
            button(R.drawable.ic_dev_pulse, "Cierres inesperados\nPor qué se cerró sola la app, con las claves tapadas") { showCrashes() }   // [CRASH-1]
        } else {
            button(R.drawable.ic_dev_copy, "Copiar informe completo\nRed, TVs y registro, para pegarlo") { copy(DevReport.build(this)) }
            button(R.drawable.ic_dev_share, "Compartir informe completo\nEnviarlo por otra app") { share(DevReport.build(this)) }
            button(R.drawable.ic_dev_copy, "Copiar solo los errores\nLas líneas con fallo del registro") {
                val errs = try { DebugLog.dump().lines().filter { it.isNotBlank() && DebugLog.isError(it) } } catch (e: Exception) { emptyList<String>() }
                if (errs.isEmpty()) toast("No hay errores en el registro") else copy(errs.joinToString("\n"))
            }
            button(R.drawable.ic_dev_clear, "Limpiar registro\nEmpezar de cero antes de una prueba") {
                AlertDialog.Builder(this)
                    .setTitle("Limpiar registro")
                    .setMessage("Se borrará el registro actual.")
                    .setPositiveButton("Limpiar") { _, _ -> DebugLog.clear(); toast("🧹 Registro limpio") }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            button(R.drawable.ic_dev_ai, "Pruebas de IA\nAudio, Whisper y transcripción") {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("dev_ai", true))
            }
        }

        val scroll = ScrollView(this)
        scroll.addView(box)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(DevTabs.bar(this, tab))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        handler.removeCallbacks(tick)
        if (tabId == 2) handler.postDelayed(tick, 2000L)   // [DEV-PRO-2] el panel se refresca solo mientras se ve
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    private fun set(k: String, s: String) {
        vals[k]?.text = s
    }

    private fun refresh() {
        val ht = hero ?: return
        val ip = TvController.tvIp
        val phone = try { CastvNet.localIpAddress(ip) } catch (e: Exception) { null }
        val tv = TvController.tvName.ifEmpty { "(ninguna)" }
        val st = DebugLog.stats()
        val err = ServerState.error

        // Semáforo: rojo = no puede funcionar; ámbar = funciona pero conviene mirar algo; verde = todo listo
        val problems = ArrayList<String>()
        val notes = ArrayList<String>()
        if (phone == null) problems.add("El teléfono no tiene Wi-Fi: la TV no podrá pedir nada.")
        if (err != null) problems.add("El servidor falló: $err")
        if (ip == null) notes.add("No hay TV elegida (Más › Elegir TV).")
        if (st.errors > 0) notes.add(st.errors.toString() + " errores en el registro (Registro › Errores).")
        val crashes = CrashLog.list(this)   // [CRASH-1]
        if (crashes.isNotEmpty()) notes.add("La app se cerró sola " + crashes.size + (if (crashes.size == 1) " vez" else " veces") + " (Cierres inesperados).")
        // [SALUD-44]
        val mem = memoryInfo()
        val heat = heatInfo()
        val net = netInfo()
        if (mem.second) notes.add("Al teléfono le queda poca memoria: cierra otras apps.")
        if (heat.second) notes.add("El teléfono está caliente: déjalo enfriar.")
        if (net.second) notes.add("La señal Wi-Fi es débil: acércate al router.")
        val level = if (problems.isNotEmpty()) 2 else if (notes.isNotEmpty()) 1 else 0
        ht.text = when (level) { 2 -> "● Hay un problema"; 1 -> "● Revisa esto"; else -> "● Todo en orden" }
        ht.setTextColor(when (level) { 2 -> DevUi.RED; 1 -> DevUi.AMBER; else -> DevUi.GREEN })
        heroSub?.text = (problems + notes).joinToString("\n").ifEmpty { "Wi-Fi, servidor y TV listos." }

        set("tv", if (ip == null) "⚪ $tv · sin conexión" else "🟢 " + DevUi.nombre(tv, ip) + " · $ip:" + TvController.tvPort)
        set("phone", (phone ?: "sin Wi-Fi") + " · puerto " + ServerPort.port)
        set("guard", if (NetGuard.isOn(this)) "Sí" else "No")
        set("perfil", try { TvProfile.current().id.toString() } catch (e: Exception) { "?" })
        set("calidad", DevUi.calidad(MediaServer.liveQuality))

        set("sis", "Android " + Build.VERSION.RELEASE + " · " + Build.MANUFACTURER + " " + Build.MODEL)
        set("app", appVersion())
        val rt = Runtime.getRuntime()
        set("ram", ((rt.totalMemory() - rt.freeMemory()) / 1048576L).toString() + " MB de " + (rt.maxMemory() / 1048576L) + " MB")
        set("hilos", Thread.activeCount().toString())
        set("bat", batteryText())
        set("disco", diskText())

        set("memoria", mem.first)
        set("usoapp", try { (android.os.Debug.getPss() / 1024L).toString() + " MB" } catch (e: Exception) { "?" })
        set("calor", heat.first)
        set("red", net.first)
        set("datos", trafficText())

        set("lineas", st.total.toString() + " desde " + TvMemoria.ago(st.since))
        set("ultima", if (st.errors == 0) "ninguna" else TvMemoria.ago(st.lastErrorAt) + " · " + st.lastError.take(90))
        set("cierres", if (crashes.isEmpty()) "ninguno" else crashes.size.toString() + " · el último " + TvMemoria.ago(crashes[0].at))   // [CRASH-1]
    }

    @Suppress("DEPRECATION")
    private fun appVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    private fun batteryText(): String = try {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val lvl = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (lvl < 0 || scale <= 0) "?" else (lvl * 100 / scale).toString() + " %" + (if (charging) " · cargando" else "")
    } catch (e: Exception) { "?" }

    // [SALUD-44] cada dato devuelve el texto y si hay que avisar

    private fun memoryInfo(): Pair<String, Boolean> = try {
        val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
        val m = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(m)
        Pair(String.format(Locale.getDefault(), "%.1f GB libres de %.1f", m.availMem / 1073741824.0, m.totalMem / 1073741824.0) +
            (if (m.lowMemory) " · poca" else ""), m.lowMemory)
    } catch (e: Exception) { Pair("?", false) }

    /** Los mismos umbrales del guardián: 42 °C o estado térmico grave. */
    private fun heatInfo(): Pair<String, Boolean> = try {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val t = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
        var state = ""
        var severe = false
        if (Build.VERSION.SDK_INT >= 29) {
            val s = (getSystemService(POWER_SERVICE) as android.os.PowerManager).currentThermalStatus
            severe = s >= android.os.PowerManager.THERMAL_STATUS_SEVERE
            state = if (severe) " · grave" else if (s >= android.os.PowerManager.THERMAL_STATUS_LIGHT) " · tibio" else " · normal"
        }
        Pair((if (t > 0) "$t °C" else "?") + state, severe || t >= 42)
    } catch (e: Exception) { Pair("?", false) }

    @Suppress("DEPRECATION")
    private fun netInfo(): Pair<String, Boolean> = try {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val c = cm.getNetworkCapabilities(cm.activeNetwork)
        if (c == null) Pair("sin red", false)
        else {
            val metered = if (c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) "" else " · uso medido"
            if (c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) {
                var signal = ""
                var weak = false
                try {
                    val w = (applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager).connectionInfo
                    if (w.rssi > -127 && w.linkSpeed > 0) {
                        weak = w.rssi <= -75
                        signal = " · ${w.rssi} dBm · ${w.linkSpeed} Mbps"
                    }
                } catch (e: Exception) { }
                Pair("Wi-Fi$signal$metered", weak)
            } else if (c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)) Pair("Datos móviles$metered", false)
            else Pair("Otra red$metered", false)
        }
    } catch (e: Exception) { Pair("?", false) }

    /** Lo enviado y recibido por la app desde que se encendió el teléfono. */
    private fun trafficText(): String = try {
        val uid = android.os.Process.myUid()
        val tx = android.net.TrafficStats.getUidTxBytes(uid)
        val rx = android.net.TrafficStats.getUidRxBytes(uid)
        if (tx < 0 || rx < 0) "?" else "↑ ${tx / 1048576L} MB · ↓ ${rx / 1048576L} MB"
    } catch (e: Exception) { "?" }

    private fun diskText(): String = try {
        val gb = StatFs(filesDir.absolutePath).availableBytes / 1073741824.0
        String.format(Locale.getDefault(), "%.1f GB libres", gb)
    } catch (e: Exception) { "?" }

    // ------------------------------------------------------------------ diagnóstico rápido

    private fun httpGet(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 2000
        c.readTimeout = 2000
        if (c.responseCode == 200) {
            val x = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            x
        } else {
            c.disconnect()
            null
        }
    } catch (e: Exception) { null }

    /**
     * [DEV-PRO-2] Comprobación sin sonido y sin tocar la reproducción: Wi-Fi del teléfono, servidor propio, TV elegida
     * (conexión y descripción UPnP, con milisegundos) y registro. Cada paso sale en pantalla y en el /log («DIAG RÁPIDO»).
     */
    private fun quickDiag() {
        val out = diagOut ?: return
        if (diagBusy) { toast("Ya hay un diagnóstico en marcha"); return }
        diagBusy = true
        out.visibility = View.VISIBLE
        out.text = "Comprobando…"
        DebugLog.add("DIAG RÁPIDO: empieza")
        Thread {
            val sb = StringBuilder()
            var bien = 0
            var mal = 0
            fun paso(r: Int, txt: String) {
                if (r > 0) bien++ else if (r < 0) mal++
                val mark = if (r > 0) "✅ " else if (r < 0) "❌ " else "ℹ️ "
                sb.append(mark).append(txt).append('\n')
                DebugLog.add("DIAG RÁPIDO: " + mark + txt)
                val t = sb.toString().trimEnd()
                runOnUiThread { if (!isFinishing && !isDestroyed) out.text = t }
            }
            try {
                val ip = TvController.tvIp
                val phone = try { CastvNet.localIpAddress(ip) } catch (e: Exception) { null }
                if (phone != null) paso(1, "Wi-Fi: el teléfono es $phone")
                else paso(-1, "Sin Wi-Fi: el teléfono no tiene dirección en la red")

                val port = ServerPort.port
                val t0 = System.nanoTime()
                val srv = try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 800) }; true } catch (e: Exception) { false }
                val srvMs = (System.nanoTime() - t0) / 1000000L
                if (srv) paso(1, "Servidor del teléfono: acepta conexiones en el puerto $port ($srvMs ms)")
                else paso(-1, "Servidor del teléfono: no responde en el puerto $port")

                paso(0, if (NetGuard.isOn(this)) "Servidor protegido: solo este teléfono y la TV elegida pueden pedir archivos"
                        else "Servidor sin protección: cualquier equipo de la Wi-Fi puede pedir archivos (Ajustes › Red)")

                if (ip == null) {
                    paso(0, "No hay TV elegida (Más › Elegir TV): se omite la prueba de la TV")
                } else {
                    val tvPort = TvController.tvPort
                    val nm = DevUi.nombre(TvController.tvName.ifEmpty { ip }, ip)
                    val t1 = System.nanoTime()
                    val ok = try { Socket().use { it.connect(InetSocketAddress(ip, tvPort), 1500) }; true } catch (e: Exception) { false }
                    val ms = (System.nanoTime() - t1) / 1000000L
                    if (ok) paso(1, "TV $nm contesta en $ms ms ($ip:$tvPort)")
                    else paso(-1, "La TV $nm no contesta en $ip:$tvPort (¿apagada, en espera o en otra red?)")
                    if (ok) {
                        val known = try { TvMemoria.all(this).firstOrNull { it.ip == ip } } catch (e: Exception) { null }
                        if (known == null) {
                            paso(0, "Sin ficha guardada de esta TV: se omite su descripción UPnP")
                        } else {
                            val p = if (known.path.startsWith("/")) known.path else "/" + known.path
                            val t2 = System.nanoTime()
                            val xml = httpGet("http://" + ip + ":" + known.port + p)
                            val ms2 = (System.nanoTime() - t2) / 1000000L
                            if (xml != null) paso(1, "Descripción UPnP: " + (TvController.friendlyOf(xml) ?: nm) + " ($ms2 ms)")
                            else paso(-1, "Descripción UPnP: la TV no la entrega")
                        }
                    }
                }

                val st = DebugLog.stats()
                if (st.errors == 0) paso(1, "Registro sin errores")
                else paso(0, st.errors.toString() + " errores en el registro; el último " + TvMemoria.ago(st.lastErrorAt))
            } catch (e: Exception) {
                DebugLog.err("DIAG RÁPIDO", e)
                paso(-1, "La comprobación se interrumpió")
            }
            paso(0, "Resultado: $bien bien, $mal con fallo")
            runOnUiThread {
                diagBusy = false
                if (!isFinishing && !isDestroyed) refresh()
            }
        }.start()
    }

    /** [CRASH-1] Los últimos cierres inesperados (traza con claves tapadas) y los que anotó Android, para copiar o borrar. */
    private fun showCrashes() {
        val txt = CrashLog.report(this)
        val tv = TextView(this)
        tv.text = txt
        tv.textSize = Tipo.METADATO
        tv.typeface = Typeface.MONOSPACE
        tv.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
        tv.setTextIsSelectable(true)
        tv.setPadding(dp(16), dp(8), dp(16), dp(8))
        val sv = ScrollView(this)
        sv.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("Cierres inesperados")
            .setView(sv)
            .setPositiveButton("Copiar") { _, _ -> copy(txt) }
            .setNeutralButton("Borrar") { _, _ -> CrashLog.clear(this); refresh(); toast("🧹 Borrado") }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun copy(text: String) {
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("CASTV", text))
            toast("📋 Copiado")
        } catch (e: Exception) { toast("No se pudo copiar") }
    }

    private fun share(text: String) {
        try {
            startActivity(Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir informe"))
        } catch (e: Exception) { toast("No se pudo compartir") }
    }
}
