package com.castv.app

import android.content.Context
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.json.JSONObject

/**
 * [MANDO-UNIVERSAL-1c] Teclas de LG webOS (SSAP + canal de puntero) y Samsung Tizen (canal de control remoto).
 * Una conexión por pantalla de mando. Las claves siguen solo en `castv_tvtoken` y no van al /log (R9).
 * Se usa siempre desde un mismo hilo.
 */
class MandoMarca(private val ctx: Context, private val via: TvLista.Via, private val ip: String, private val aviso: (String) -> Unit) {

    private var canal: TvWebSocket? = null
    private var puntero: TvWebSocket? = null
    private var n = 0
    @Volatile var conectando = false
        private set

    private val lg: Boolean get() = via == TvLista.Via.LG

    fun cerrar() {
        puntero?.cerrar(); puntero = null
        canal?.cerrar(); canal = null
    }

    /** null = conectado; si no, el motivo. */
    private fun conectar(): String? {
        if (canal?.abierto == true && (!lg || puntero?.abierto == true)) return null
        cerrar()
        if (!TvWebSocket.esLan(ip)) return "la dirección no es de una red local"
        conectando = true
        try {
            return if (lg) conectarLg() else conectarSamsung()
        } finally { conectando = false }
    }

    private fun esperar(ws: TvWebSocket, ms: Long, sirve: (JSONObject) -> Boolean): JSONObject? {
        val fin = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < fin) {
            val m = ws.recibir(1000)
            if (m == null) {
                if (!ws.abierto) return null
                continue
            }
            val o = try { JSONObject(m) } catch (e: Exception) { continue }
            if (sirve(o)) return o
        }
        return null
    }

    private fun conectarLg(): String? {
        // La clave de antes del mando no trae permiso para las teclas: la primera vez la TV vuelve a preguntar
        val clave = if (TvMarcas.conPermisoDeMando(ctx, ip)) TvMarcas.token(ctx, ip) else null
        val ws = TvWebSocket.abrir(ip, 3000, false, "/", 3000) ?: TvWebSocket.abrir(ip, 3001, true, "/", 3000)
            ?: return "la TV no abre su canal de control (¿apagada o sin control por LAN?)"
        canal = ws
        aviso("Si la TV pregunta, acepta con su mando")
        ws.enviar(TvMarcas.registroLg(clave))
        val reg = esperar(ws, 35000) { it.optString("type") == "registered" || it.optString("type") == "error" }
        if (reg == null || reg.optString("type") == "error") { cerrar(); return "la TV no aceptó el emparejamiento" }
        val k = reg.optJSONObject("payload")?.optString("client-key", "") ?: ""
        if (k.isNotEmpty()) TvMarcas.guardarDeMando(ctx, ip, k)
        ws.enviar(JSONObject().put("type", "request").put("id", "ptr")
            .put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket").toString())
        val r = esperar(ws, 8000) { it.optString("id") == "ptr" }
        val dir = r?.optJSONObject("payload")?.optString("socketPath", "") ?: ""
        if (dir.isEmpty()) { cerrar(); return "la TV no permitió mandar teclas" }
        return try {
            val u = java.net.URI(dir)
            val seguro = u.scheme == "wss"
            val puerto = if (u.port > 0) u.port else if (seguro) 3001 else 3000
            puntero = TvWebSocket.abrir(ip, puerto, seguro, u.rawPath, 3000)   // siempre a la misma TV
            if (puntero == null) { cerrar(); "no se pudo abrir el canal de teclas" } else null
        } catch (e: Exception) { cerrar(); "la TV dio una dirección de teclas que no se entiende" }
    }

    private fun conectarSamsung(): String? {
        val nombre = java.net.URLEncoder.encode(android.util.Base64.encodeToString("CASTV".toByteArray(), android.util.Base64.NO_WRAP), "UTF-8")
        val previa = TvMarcas.token(ctx, ip)
        val base = "/api/v2/channels/samsung.remote.control?name=$nombre"
        val ruta = base + (if (previa != null) "&token=" + java.net.URLEncoder.encode(previa, "UTF-8") else "")
        val ws = TvWebSocket.abrir(ip, 8002, true, ruta, 3000) ?: TvWebSocket.abrir(ip, 8001, false, base, 3000)
            ?: return "la TV no abre su canal de control (¿apagada?)"
        canal = ws
        aviso("Si la TV pregunta, elige «Permitir»")
        val o = esperar(ws, 35000) { it.optString("event").startsWith("ms.channel.") }
        if (o?.optString("event") != "ms.channel.connect") { cerrar(); return "la TV no permitió el acceso" }
        val t = o.optJSONObject("data")?.optString("token", "") ?: ""
        if (t.isNotEmpty()) TvMarcas.guardar(ctx, ip, t)
        return null
    }

    /** Envía y, si la conexión estaba caída, reconecta una sola vez. */
    private fun conReintento(accion: () -> Boolean): String? {
        conectar()?.let { return it }
        if (accion()) return null
        cerrar()
        conectar()?.let { return it }
        return if (accion()) null else "no se pudo enviar"
    }

    private fun pedirLg(uri: String, datos: JSONObject?): String {
        var resp: JSONObject? = null
        val error = conReintento {
            val id = "m" + (++n)
            val msg = JSONObject().put("type", "request").put("id", id).put("uri", uri)
            if (datos != null) msg.put("payload", datos)
            val ws = canal
            if (ws == null || !ws.enviar(msg.toString())) false
            else { resp = esperar(ws, 5000) { it.optString("id") == id }; true }
        }
        if (error != null) return error
        val r = resp ?: return "enviado (la TV no contestó)"
        return if (r.optString("type") == "error" || r.optJSONObject("payload")?.optBoolean("returnValue", true) == false)
            "esta TV no lo admite" else "hecho"
    }

    /** [PUNTERO-1] Mueve el puntero de la TV. */
    fun mover(dx: Int, dy: Int) {
        conReintento {
            if (lg) puntero?.enviar("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n") == true
            else raton(JSONObject().put("Cmd", "Move").put("Position", JSONObject().put("x", dx).put("y", dy).put("Time", "0")))
        }
    }

    fun clic() {
        conReintento {
            if (lg) puntero?.enviar("type:click\n\n") == true
            else raton(JSONObject().put("Cmd", "LeftClick"))
        }
    }

    private fun raton(p: JSONObject): Boolean = canal?.enviar(JSONObject().put("method", "ms.remote.control")
        .put("params", p.put("TypeOfRemote", "ProcessMouseDevice")).toString()) == true

    /** Escribe en el campo que la TV tenga abierto. */
    fun texto(t: String): String {
        if (lg) return pedirLg("ssap://com.webos.service.ime/insertText", JSONObject().put("text", t).put("replace", 0))
        return conReintento {
            val b64 = android.util.Base64.encodeToString(t.toByteArray(), android.util.Base64.NO_WRAP)
            canal?.enviar(JSONObject().put("method", "ms.remote.control").put("params", JSONObject()
                .put("Cmd", b64).put("DataOfCmd", "base64").put("TypeOfRemote", "SendInputString")).toString()) == true
        } ?: "enviado"
    }

    fun tecla(nombre: String): String = conReintento {
        if (lg) puntero?.enviar("type:button\nname:$nombre\n\n") == true
        else canal?.enviar(JSONObject().put("method", "ms.remote.control").put("params", JSONObject()
            .put("Cmd", "Click").put("DataOfCmd", nombre).put("Option", "false").put("TypeOfRemote", "SendRemoteKey"))
            .toString()) == true
    } ?: "enviado"

    fun apagarLg(): String = pedirLg("ssap://system/turnOff", null)

    // ------------------------------------------------- [APPS-TV-1] apps y entradas

    /** Pide algo a la LG y devuelve lo que contesta (payload) o el motivo si no. */
    private fun consultarLg(uri: String): Pair<JSONObject?, String?> {
        var resp: JSONObject? = null
        val error = conReintento {
            val id = "m" + (++n)
            val msg = JSONObject().put("type", "request").put("id", id).put("uri", uri)
            val ws = canal
            if (ws == null || !ws.enviar(msg.toString())) false
            else { resp = esperar(ws, 6000) { it.optString("id") == id }; true }
        }
        if (error != null) return Pair(null, error)
        val r = resp ?: return Pair(null, "la TV no contestó")
        if (r.optString("type") == "error" || r.optJSONObject("payload")?.optBoolean("returnValue", true) == false) return Pair(null, "esta TV no lo admite")
        return Pair(r.optJSONObject("payload"), null)
    }

    private fun listarLg(): Pair<List<AppTv>, String?> {
        val out = ArrayList<AppTv>()
        val ent = consultarLg("ssap://tv/getExternalInputList")
        if (ent.first == null && ent.second != "esta TV no lo admite" && ent.second != "la TV no contestó") return Pair(emptyList(), ent.second)
        val devs = ent.first?.optJSONArray("devices")
        if (devs != null && devs.length() > 0) {
            for (i in 0 until devs.length()) {
                val o = devs.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty()) continue
                out.add(AppTv(id, o.optString("label", id).ifEmpty { id } + (if (o.optBoolean("connected", false)) " (conectada)" else ""), true))
            }
        } else {
            for (i in 1..4) out.add(AppTv("HDMI_$i", "HDMI $i", true))   // la TV no dio su lista de entradas: las de siempre
        }
        val ap = consultarLg("ssap://com.webos.applicationManager/listLaunchPoints")
        val lps = ap.first?.optJSONArray("launchPoints")
        if (lps == null) return Pair(out, ap.second ?: "la TV no dio su lista de apps")
        val apps = LinkedHashMap<String, String>()
        for (i in 0 until lps.length()) {
            val o = lps.optJSONObject(i) ?: continue
            val id = o.optString("id")
            val t = o.optString("title")
            if (id.isNotEmpty() && t.isNotEmpty()) apps[id] = t
        }
        out.addAll(apps.entries.sortedBy { it.value.lowercase() }.map { AppTv(it.key, it.value) })
        return Pair(out, null)
    }

    private fun lanzarSamsung(id: String): String = conReintento {
        canal?.enviar(JSONObject().put("method", "ms.channel.emit").put("params", JSONObject()
            .put("event", "ed.apps.launch").put("to", "host")
            .put("data", JSONObject().put("appId", id).put("action_type", "DEEP_LINK"))).toString()) == true
    } ?: "enviado"

    private val SAMSUNG_CONOCIDAS = listOf(
        AppTv("3201907018807", "Netflix"), AppTv("111299001912", "YouTube"), AppTv("3201910019365", "Prime Video"),
        AppTv("3201901017640", "Disney+"), AppTv("3201606009684", "Spotify"))

    private fun listarSamsung(): Pair<List<AppTv>, String?> {
        var resp: JSONObject? = null
        val error = conReintento {
            val ws = canal
            if (ws == null || !ws.enviar(JSONObject().put("method", "ms.channel.emit").put("params", JSONObject()
                    .put("event", "ed.installedApp.get").put("to", "host")).toString())) false
            else { resp = esperar(ws, 4000) { it.optString("event") == "ed.installedApp.get" }; true }
        }
        if (error != null) return Pair(emptyList(), error)
        val arr = resp?.optJSONObject("data")?.optJSONArray("data")
        val lista = ArrayList<AppTv>()
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("appId")
            val nombre = o.optString("name")
            if (id.isNotEmpty() && nombre.isNotEmpty()) lista.add(AppTv(id, nombre))
        }
        if (lista.isEmpty()) return Pair(SAMSUNG_CONOCIDAS, "Esta TV no da su lista de apps: va una corta de ejemplo (los ids varían según el modelo). Las entradas, con HDMI y Fuente")
        return Pair(lista.sortedBy { it.nombre.lowercase() }, null)
    }

    /** Apps y entradas de la TV (LG: las dos; Samsung: apps). El segundo valor es un aviso o el motivo si falla. */
    fun listar(): Pair<List<AppTv>, String?> = if (lg) listarLg() else listarSamsung()

    fun abrir(a: AppTv): String = when {
        lg && a.entrada -> pedirLg("ssap://tv/switchInput", JSONObject().put("inputId", a.id))
        lg -> pedirLg("ssap://system.launcher/launch", JSONObject().put("id", a.id))
        else -> lanzarSamsung(a.id)
    }

    fun entradaLg(num: Int): String = pedirLg("ssap://tv/switchInput", JSONObject().put("inputId", "HDMI_$num"))

    fun app(netflix: Boolean): String {
        if (lg) return pedirLg("ssap://system.launcher/launch", JSONObject().put("id", if (netflix) "netflix" else "youtube.leanback.v4"))
        val id = if (netflix) "3201907018807" else "111299001912"
        return conReintento {
            canal?.enviar(JSONObject().put("method", "ms.channel.emit").put("params", JSONObject()
                .put("event", "ed.apps.launch").put("to", "host")
                .put("data", JSONObject().put("appId", id).put("action_type", "DEEP_LINK"))).toString()) == true
        } ?: "enviado"
    }
}

internal fun MainActivity.abrirMandoMarca(via: TvLista.Via, ip: String, nombre: String) {
    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    val lg = via == TvLista.Via.LG
    val hilo = java.util.concurrent.Executors.newSingleThreadExecutor()
    val sheet = BottomSheetDialog(this)
    val r = dp(20).toFloat()
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(24))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Themes.color(this@abrirMandoMarca, R.attr.castvSheetBg))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    root.addView(TextView(this).apply {
        text = "Mando · $nombre"
        textSize = Tipo.FILA
        setTextColor(col(R.color.vlc_text))
    })
    val estado = TextView(this).apply {
        text = via.etiqueta + ", por la red de tu casa"
        textSize = Tipo.SECUNDARIO
        setTextColor(col(R.color.vlc_muted))
        setPadding(0, dp(4), 0, dp(8))
    }
    root.addView(estado)
    val mando = MandoMarca(applicationContext, via, ip) { m -> runOnUiThread { estado.text = m } }

    fun boton(texto: String, orden: () -> String) = TextView(this).apply {
        text = texto
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        setTextColor(col(R.color.vlc_text))
        background = Tarjeta.fondo(this@abrirMandoMarca)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            // mientras empareja no se apilan toques que luego saldrían todos juntos
            if (!mando.conectando && !hilo.isShutdown) hilo.execute {
                val res = try { orden() } catch (e: Exception) { DebugLog.err("MANDO marca", e); "falló" }
                runOnUiThread { estado.text = "$texto: $res" }
            }
        }
    }
    fun k(texto: String, deLg: String, deSamsung: String) = boton(texto) { mando.tecla(if (lg) deLg else deSamsung) }
    fun hueco() = android.view.View(this)
    fun fila(vararg vistas: android.view.View) {
        val f = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in vistas) f.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        root.addView(f)
    }

    if (lg) {
        fila(boton("Apagar") { mando.apagarLg() })
        fila(boton("HDMI 1") { mando.entradaLg(1) }, boton("HDMI 2") { mando.entradaLg(2) },
             boton("HDMI 3") { mando.entradaLg(3) }, boton("HDMI 4") { mando.entradaLg(4) })
    } else {
        fila(boton("Apagar") { mando.tecla("KEY_POWER") }, boton("Fuente") { mando.tecla("KEY_SOURCE") })
        fila(boton("HDMI 1") { mando.tecla("KEY_HDMI1") }, boton("HDMI 2") { mando.tecla("KEY_HDMI2") },
             boton("HDMI 3") { mando.tecla("KEY_HDMI3") }, boton("HDMI 4") { mando.tecla("KEY_HDMI4") })
    }
    fila(k("Atrás", "BACK", "KEY_RETURN"), k("▲", "UP", "KEY_UP"), k("Inicio", "HOME", "KEY_HOME"))
    fila(k("◀", "LEFT", "KEY_LEFT"), k("OK", "ENTER", "KEY_ENTER"), k("▶", "RIGHT", "KEY_RIGHT"))
    fila(k("Info", "INFO", "KEY_INFO"), k("▼", "DOWN", "KEY_DOWN"), k("Salir", "EXIT", "KEY_EXIT"))
    fila(k("Vol −", "VOLUMEDOWN", "KEY_VOLDOWN"), k("Silencio", "MUTE", "KEY_MUTE"), k("Vol +", "VOLUMEUP", "KEY_VOLUP"))
    fila(k("Canal −", "CHANNELDOWN", "KEY_CHDOWN"), k("Subtítulos", "CC", "KEY_CAPTION"), k("Canal +", "CHANNELUP", "KEY_CHUP"))
    fila(k("⏪", "REWIND", "KEY_REWIND"), k("▶", "PLAY", "KEY_PLAY"), k("⏸", "PAUSE", "KEY_PAUSE"), k("⏩", "FASTFORWARD", "KEY_FF"))
    fila(k("⏹ Detener", "STOP", "KEY_STOP"))
    fila(boton("Netflix") { mando.app(true) }, boton("YouTube") { mando.app(false) })
    // [APPS-TV-1] lista de apps y entradas de esta TV (la lista corre en el hilo del mando; no usa «boton» porque abre un diálogo)
    fila(TextView(this).apply {
        text = "📱 Apps y entradas"
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        setTextColor(col(R.color.vlc_text))
        background = Tarjeta.fondo(this@abrirMandoMarca)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            if (!mando.conectando && !hilo.isShutdown)
                mostrarAppsTv(nombre, { b -> if (!hilo.isShutdown) hilo.execute { b() } }, { mando.listar() }) { a -> mando.abrir(a) }
        }
    })
    // [PUNTERO-1]
    fila(boton("🖱 Puntero y teclado") { runOnUiThread { panelPuntero(hilo, { x, y -> mando.mover(x, y) }, { mando.clic() }) { mando.texto(it) } }; "abierto" })
    for (desde in listOf(1, 4, 7)) fila(*(desde..desde + 2).map { k("$it", "$it", "KEY_$it") }.toTypedArray())
    fila(hueco(), k("0", "0", "KEY_0"), hueco())

    MandoMio.montar(this, if (lg) "lg" else "samsung", root, estado) { mando.conectando }
    sheet.setContentView(ScrollView(this).apply {
        addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    })
    sheet.setOnShowListener {
        sheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            com.google.android.material.bottomsheet.BottomSheetBehavior.from(it).apply {
                skipCollapsed = true
                this.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }
    sheet.setOnDismissListener {
        MandoMio.cortar()
        if (!hilo.isShutdown) { hilo.execute { mando.cerrar() }; hilo.shutdown() }
    }
    sheet.show()
}
