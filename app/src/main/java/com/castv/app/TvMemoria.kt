package com.castv.app

import android.content.Context
import android.os.Build
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * [TV-MEMORIA-1] Memoria de la red: cada TV (DLNA) que la app ha visto se guarda con su IP, puerto, ruta, nombre, modelo,
 * identificador UPnP (UDN), primera y última vez vista; y cada equipo que ha salido en un barrido se guarda en un inventario.
 * Así una TV que se fue y vuelve a la Wi-Fi reaparece sola en «Elegir TV» (se le pregunta directo a su IP, sin barrido),
 * y si cambia de IP (DHCP) se reconoce por su UDN y conserva su receta. Solo lee y guarda; no cambia nada de lo que se manda.
 * Archivo de preferencias: `castv_tvmem`.
 */
object TvMemoria {

    private const val PREF = "castv_tvmem"
    private const val K_TVS = "tvs"
    private const val K_DEVS = "devs"
    private const val MAX_TVS = 24
    private const val MAX_DEVS = 120

    // [LOG-RUIDO-1] La última lista de TVs que contestaron sin barrido ya anotada en el /log: se vuelve a anotar solo si cambia
    @Volatile private var ultimasVivas: String = ""

    data class Conocida(
        val ip: String,
        val port: Int,
        val path: String,
        val name: String,
        val info: String,
        val udn: String,
        val first: Long,
        val last: Long,
        val seen: Int,
        val via: String
    )

    data class Equipo(
        val ip: String,
        val ports: String,
        val type: String,
        val name: String,
        val detail: String,
        val first: Long,
        val last: Long,
        val seen: Int
    )

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ ayudas de texto

    private fun tagOf(xml: String, t: String): String =
        Regex("<$t>\\s*([^<]*?)\\s*</$t>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1) ?: ""

    /** Fabricante y modelo sacados de la descripción UPnP. */
    fun infoOf(xml: String): String =
        listOf(tagOf(xml, "manufacturer"), tagOf(xml, "modelName")).filter { it.isNotEmpty() }.joinToString(" ")

    /** Identificador único de la TV (UDN): no cambia aunque la TV cambie de IP. */
    fun udnOf(xml: String): String = tagOf(xml, "UDN")

    /** «ahora», «hace 5 min», «hace 3 h», «hace 2 d». */
    fun ago(ms: Long): String {
        val s = (System.currentTimeMillis() - ms) / 1000L
        return when {
            s < 90L -> "ahora"
            s < 3600L -> "hace " + (s / 60L) + " min"
            s < 86400L -> "hace " + (s / 3600L) + " h"
            else -> "hace " + (s / 86400L) + " d"
        }
    }

    fun fecha(ms: Long): String = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date(ms))

    // ------------------------------------------------------------------ TVs

    private fun tvToJson(t: Conocida): JSONObject = JSONObject()
        .put("ip", t.ip).put("port", t.port).put("path", t.path).put("name", t.name).put("info", t.info)
        .put("udn", t.udn).put("first", t.first).put("last", t.last).put("seen", t.seen).put("via", t.via)

    private fun tvFromJson(o: JSONObject): Conocida = Conocida(
        o.optString("ip", ""), o.optInt("port", 0), o.optString("path", "/"), o.optString("name", ""),
        o.optString("info", ""), o.optString("udn", ""), o.optLong("first", 0L), o.optLong("last", 0L),
        o.optInt("seen", 1), o.optString("via", "")
    )

    @Synchronized
    private fun loadTvs(ctx: Context): MutableList<Conocida> {
        val out = ArrayList<Conocida>()
        val raw = prefs(ctx).getString(K_TVS, "") ?: ""
        if (raw.isEmpty()) return out
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val t = tvFromJson(o)
                if (t.ip.isNotEmpty() && t.port > 0) out.add(t)
            }
        } catch (e: Exception) {
            DebugLog.add("TV MEMORIA: lista de TVs ilegible (" + e.javaClass.simpleName + ")")
        }
        return out
    }

    @Synchronized
    private fun saveTvs(ctx: Context, list: List<Conocida>) {
        val a = JSONArray()
        for (t in list) a.put(tvToJson(t))
        prefs(ctx).edit().putString(K_TVS, a.toString()).apply()
    }

    /** Las TVs guardadas, la vista más reciente primero. */
    fun all(ctx: Context): List<Conocida> = loadTvs(ctx).sortedByDescending { it.last }

    /**
     * Guarda o actualiza una TV. Se reconoce por IP o, si cambió de IP, por su UDN (y se lleva su receta guardada).
     * [info] y [udn] vacíos no borran lo que ya se sabía.
     */
    @Synchronized
    fun remember(ctx: Context, ip: String, port: Int, path: String, name: String, info: String, udn: String, via: String) {
        if (ip.isEmpty() || port <= 0) return
        val now = System.currentTimeMillis()
        val p = if (path.isEmpty()) "/" else path
        val list = loadTvs(ctx)
        var idx = list.indexOfFirst { it.ip == ip }
        if (idx < 0 && udn.isNotEmpty()) idx = list.indexOfFirst { it.udn == udn && (name.isEmpty() || it.name == name) }   // [TV-ELEGIR-1] dos TVs con el mismo UDN no se pisan
        if (idx >= 0) {
            val o = list[idx]
            if (o.ip != ip) {
                DebugLog.add("TV MEMORIA: " + o.name.ifEmpty { o.ip } + " cambió de IP " + o.ip + " a " + ip)
                val rec = TvReceta.aprendida(ctx, o.ip)
                if (rec != null) TvReceta.guardar(ctx, ip, rec.id)
            }
            list[idx] = o.copy(
                ip = ip, port = port, path = p,
                name = name.ifEmpty { o.name }, info = info.ifEmpty { o.info }, udn = udn.ifEmpty { o.udn },
                last = now, seen = o.seen + 1, via = via
            )
        } else {
            list.add(Conocida(ip, port, p, name, info, udn, now, now, 1, via))
            DebugLog.add("TV MEMORIA: TV nueva guardada: " + name.ifEmpty { ip } + " " + ip + ":" + port + " (" + via + ")")
        }
        while (list.size > MAX_TVS) {
            val old = list.minByOrNull { it.last } ?: break
            list.remove(old)
        }
        saveTvs(ctx, list)
    }

    @Synchronized
    fun forget(ctx: Context, ip: String) {
        val list = loadTvs(ctx)
        val keep = list.filter { it.ip != ip }
        if (keep.size != list.size) {
            val quitada = list.firstOrNull { it.ip == ip }
            val nombre = quitada?.name
            val udn = quitada?.udn ?: ""
            saveTvs(ctx, keep)
            // [PREF-TV-1] [PREF-TV-2] sus preferencias se van, salvo las que otra TV guardada siga usando (mismo nombre, o mismo UDN y nombre)
            TvPrefs.olvidar(ctx, nombre, udn, keep.none { it.name == nombre }, keep.none { it.udn == udn && it.name == nombre })
            DebugLog.add("TV MEMORIA: TV olvidada: $ip")
        }
    }

    private fun fetch(url: String): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 1500
            c.readTimeout = 1500
            if (c.responseCode != 200) {
                c.disconnect()
                null
            } else {
                val x = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                x
            }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Pregunta directo (HTTP a su descripción UPnP, en paralelo, sin barrido) a las TVs guardadas cuya IP no está en [yaVistas].
     * Devuelve las que contestan: así una TV que volvió a la Wi-Fi reaparece sola. Como mucho 12 TVs, unos 2 s en total.
     */
    fun revive(ctx: Context, yaVistas: Set<String>): List<TvController.Tv> {
        val todas = all(ctx).filter { !yaVistas.contains(it.ip) }.take(12)
        if (todas.isEmpty()) { ultimasVivas = ""; return emptyList() }   // [LOG-RUIDO-1]
        val vivas = ConcurrentHashMap<String, String>()
        val hilos = ArrayList<Thread>()
        for (t in todas) {
            val th = Thread {
                val p = if (t.path.startsWith("/")) t.path else "/" + t.path
                val xml = fetch("http://" + t.ip + ":" + t.port + p)
                if (xml != null) vivas[t.ip] = xml
            }
            th.isDaemon = true
            th.start()
            hilos.add(th)
        }
        for (th in hilos) {
            try { th.join(2000L) } catch (e: InterruptedException) { }
        }
        val out = ArrayList<TvController.Tv>()
        for (t in todas) {
            val xml = vivas[t.ip] ?: continue
            val nombre = TvController.friendlyOf(xml) ?: t.name.ifEmpty { t.ip }
            out.add(TvController.Tv(nombre, t.ip, t.port, t.path))
            remember(ctx, t.ip, t.port, t.path, nombre, infoOf(xml), udnOf(xml), "recordada")
        }
        // [LOG-RUIDO-1] «Elegir TV» pregunta cada ~11 s: el aviso sale solo cuando cambia quién contesta (y si ninguna contesta, se olvida la lista)
        val clave = out.map { it.ip }.sorted().joinToString(",")
        if (clave != ultimasVivas) {
            ultimasVivas = clave
            if (out.isNotEmpty()) {
                DebugLog.add("TV MEMORIA: contestaron sin barrido: " + out.joinToString(", ") { it.name + " " + it.ip })
            }
        }
        return out
    }

    // ------------------------------------------------------------------ inventario de equipos (todo lo que sale en un barrido)

    private fun devToJson(d: Equipo): JSONObject = JSONObject()
        .put("ip", d.ip).put("ports", d.ports).put("type", d.type).put("name", d.name).put("detail", d.detail)
        .put("first", d.first).put("last", d.last).put("seen", d.seen)

    private fun devFromJson(o: JSONObject): Equipo = Equipo(
        o.optString("ip", ""), o.optString("ports", ""), o.optString("type", ""), o.optString("name", ""),
        o.optString("detail", ""), o.optLong("first", 0L), o.optLong("last", 0L), o.optInt("seen", 1)
    )

    @Synchronized
    private fun loadDevs(ctx: Context): MutableList<Equipo> {
        val out = ArrayList<Equipo>()
        val raw = prefs(ctx).getString(K_DEVS, "") ?: ""
        if (raw.isEmpty()) return out
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val d = devFromJson(o)
                if (d.ip.isNotEmpty()) out.add(d)
            }
        } catch (e: Exception) {
            DebugLog.add("TV MEMORIA: inventario ilegible (" + e.javaClass.simpleName + ")")
        }
        return out
    }

    /** Los equipos vistos en barridos, el más reciente primero. */
    fun devices(ctx: Context): List<Equipo> = loadDevs(ctx).sortedByDescending { it.last }

    /** Guarda TODO lo que salió en un barrido: cada equipo en el inventario y cada TV DLNA en la memoria de TVs. */
    @Synchronized
    fun rememberScan(ctx: Context, res: NetScan.Result) {
        val now = System.currentTimeMillis()
        val list = loadDevs(ctx)
        for (d in res.devices) {
            if (d.isPhone) continue
            val ports = d.ports.joinToString(",")
            val idx = list.indexOfFirst { it.ip == d.ip }
            if (idx >= 0) {
                val o = list[idx]
                list[idx] = o.copy(
                    ports = ports, type = d.type, name = d.name.ifEmpty { o.name },
                    detail = d.detail.ifEmpty { o.detail }, last = now, seen = o.seen + 1
                )
            } else {
                list.add(Equipo(d.ip, ports, d.type, d.name, d.detail, now, now, 1))
            }
        }
        while (list.size > MAX_DEVS) {
            val old = list.minByOrNull { it.last } ?: break
            list.remove(old)
        }
        val a = JSONArray()
        for (d in list) a.put(devToJson(d))
        prefs(ctx).edit().putString(K_DEVS, a.toString()).apply()
        for (d in res.devices) {
            if (d.dlna && d.dlnaPort > 0) remember(ctx, d.ip, d.dlnaPort, d.dlnaPath, d.name, d.detail, d.udn, "barrido")
        }
    }
}

/**
 * [DEV-HUB-1] Informe de desarrollador: todo lo que sirve para diagnosticar, en un solo texto para copiar o compartir
 * (teléfono, red, servidor, TV elegida, TVs guardadas con su ficha, prueba y receta, equipos vistos, barridos y registro).
 * El registro ya sale sin claves (`DebugLog` las oculta al guardar cada línea).
 */
object DevReport {

    /** Teléfono, red, servidor y TV elegida (lo que muestra «Red y servidor»). */
    fun resumen(ctx: Context): String {
        val sb = StringBuilder()
        sb.append("Teléfono: Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT)
            .append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        val ip = try { CastvNet.localIpAddress(TvController.tvIp) } catch (e: Exception) { null }
        sb.append("IP del teléfono: ").append(ip ?: "sin Wi-Fi").append(" · puerto ").append(ServerPort.port).append('\n')
        val err = ServerState.error
        if (err != null) sb.append("⚠ Servidor: ").append(err).append('\n')
        sb.append("Servidor protegido (RED-1): ").append(if (NetGuard.isOn(ctx)) "sí" else "no").append('\n')
        sb.append("TV elegida: ").append(TvController.tvName.ifEmpty { "(ninguna)" }).append(" · ")
            .append(TvController.tvIp?.let { it + ":" + TvController.tvPort } ?: "sin conexión").append('\n')
        sb.append("Control: ").append(TvController.controlPath).append(" · volumen: ")
            .append(TvController.renderPath ?: "no publica").append('\n')
        val perfil = try { TvProfile.current().id } catch (e: Exception) { "?" }
        sb.append("Perfil de la TV: ").append(perfil).append(" · calidad en vivo: ").append(MediaServer.liveQuality)
        return sb.toString()
    }

    fun build(ctx: Context, logLines: Int = 150): String {
        val sb = StringBuilder()
        sb.append("INFORME DE DESARROLLADOR · CASTV\n")
            .append(SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date())).append("\n\n")
        sb.append("— Red, servidor y TV —\n").append(resumen(ctx)).append("\n\n")

        val tvs = try { TvMemoria.all(ctx) } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        sb.append("— TVs guardadas (").append(tvs.size).append(") —\n")
        if (tvs.isEmpty()) sb.append("ninguna\n")
        for (t in tvs) {
            sb.append(t.name.ifEmpty { t.ip }).append(" · ").append(t.ip).append(':').append(t.port)
            if (t.info.isNotEmpty()) sb.append(" · ").append(t.info)
            sb.append(" · visto ").append(TvMemoria.ago(t.last)).append(" · ").append(t.seen)
                .append(" veces · origen ").append(t.via).append('\n')
            try { sb.append("  ").append(TvLista.lineaInforme(ctx, t.ip, t.port, t.path, t.name)).append('\n') } catch (e: Exception) { }   // [TV-UNIVERSAL-1]
            val rec = TvReceta.aprendida(ctx, t.ip)
            if (rec != null) sb.append("  receta guardada: ").append(rec.texto).append(" (").append(rec.id).append(")\n")
            val ficha = TvFicha.loadFicha(ctx, t.ip)
            if (ficha != null) sb.append(ficha.prependIndent("  ")).append('\n')
            val prueba = TvFicha.loadTest(ctx, t.ip)
            if (prueba != null) sb.append(prueba.prependIndent("  ")).append('\n')
        }

        val devs = try { TvMemoria.devices(ctx) } catch (e: Exception) { emptyList<TvMemoria.Equipo>() }
        sb.append("\n— Equipos vistos en la red (").append(devs.size).append(") —\n")
        for (d in devs.take(60)) {
            sb.append(d.ip).append(" · ").append(d.name.ifEmpty { "(sin nombre)" }).append(" · ").append(d.type)
            if (d.detail.isNotEmpty()) sb.append(" · ").append(d.detail)
            sb.append(" · puertos ").append(d.ports.ifEmpty { "-" }).append(" · visto ").append(TvMemoria.ago(d.last)).append('\n')
        }

        val hist = try { NetScan.history(ctx) } catch (e: Exception) { emptyList<String>() }
        if (hist.isNotEmpty()) {
            sb.append("\n— Barridos anteriores —\n")
            for (h in hist) sb.append(h).append('\n')
        }

        sb.append("\n— Cierres inesperados —\n").append(CrashLog.report(ctx)).append('\n')   // [CRASH-1]

        val lines = try { DebugLog.dump().lines().filter { it.isNotBlank() } } catch (e: Exception) { emptyList<String>() }
        sb.append("\n— Registro (últimas ").append(minOf(logLines, lines.size)).append(" de ").append(lines.size).append(") —\n")
        for (l in lines.takeLast(logLines)) sb.append(l).append('\n')
        return sb.toString()
    }
}
