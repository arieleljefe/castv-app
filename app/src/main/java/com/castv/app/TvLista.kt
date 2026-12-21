package com.castv.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * [TV-UNIVERSAL-1] Una sola lista de TV, cada una con el camino (protocolo) que CASTV usará y lo que esa TV puede hacer.
 * Une lo que encuentra el SSDP de [TvController.scanAll] (DLNA, Roku) con dos descubrimientos nuevos que corren a la vez:
 * mDNS (Chromecast y AirPlay) y una sonda de puertos (Chromecast, LG webOS, Samsung). Una TV que sale por dos caminos
 * es una sola fila: se queda con el mejor camino que ya puede enviar (hoy DLNA o Roku) y los otros se anotan como «también».
 * Las TV sin camino de envío todavía (Chromecast, LG, Samsung, AirPlay) se ven en la lista pero no se pueden elegir
 * hasta sus puntos del plan. Todo se guarda aparte de [TvMemoria], en las preferencias `castv_tvlista`.
 * [TV-UNIVERSAL-5] Fire TV se reconoce por mDNS y sale con el camino «Navegador» (Silk, el navegador de la propia Fire TV). AirPlay se ve, se nombra
 * (Apple o TV de otra marca) y se explica; no se envía por él, porque es un protocolo cerrado y CASTV no copia protocolos cerrados.
 */
object TvLista {

    private const val PREF = "castv_tvlista"
    private const val K_EXTRAS = "extras"
    private const val MAX_EXTRAS = 12
    private val PUERTOS = intArrayOf(8009, 3000, 3001, 8001)

    /** [TV-UNIVERSAL-4b] Puerto de relleno de las TV con navegador y sin camino propio (no es un puerto de verdad: ninguna TV atiende DLNA ahí). */
    const val WEB_PORT = 1

    enum class Via(val clave: String, val etiqueta: String, val envia: Boolean) {
        DLNA("dlna", "DLNA", true),
        ROKU("roku", "Roku", true),
        CAST("cast", "Chromecast", true),   // [TV-UNIVERSAL-2] envía por Google Cast si el teléfono tiene Google Play Services (ver [envia])
        LG("lg", "LG webOS", true),   // [TV-UNIVERSAL-4] envía por el reproductor web (navegador de la TV, abierto con el emparejamiento)
        SAMSUNG("samsung", "Samsung", true),   // [TV-UNIVERSAL-4]
        AIRPLAY("airplay", "AirPlay", false),   // [TV-UNIVERSAL-5] sin envío a propósito: protocolo cerrado de Apple (ver [avisoSinEnvio])
        WEB("web", "Navegador", true)   // [TV-UNIVERSAL-4b] cualquier TV con navegador: se elige por su IP y se abre con el QR
    }

    /** Lo que una TV puede hacer por el camino elegido. [formatos] dice si salió de lo que la propia TV declara. */
    class Caps(
        val video: Boolean, val audio: Boolean, val foto: Boolean, val vivo: Boolean,
        val pausa: Boolean, val salto: Boolean, val volumen: Boolean, val formatos: Boolean = false
    ) {
        fun texto(): String {
            val l = ArrayList<String>()
            if (video) l.add("video")
            if (audio) l.add("audio")
            if (foto) l.add("fotos")
            if (vivo) l.add("canales en vivo")
            if (pausa) l.add("pausa")
            if (salto) l.add("saltar a un punto")
            if (volumen) l.add("volumen")
            return if (l.isEmpty()) "nada por ahora" else l.joinToString(", ")
        }

        fun json(): JSONObject = JSONObject()
            .put("video", video).put("audio", audio).put("foto", foto).put("vivo", vivo)
            .put("pausa", pausa).put("salto", salto).put("vol", volumen).put("fmt", formatos)
    }

    /** [TV-UNIVERSAL-1b] Aviso para la pantalla principal: las capacidades de la TV elegida cambiaron y hay que repintar los botones. */
    @Volatile var cambio: (() -> Unit)? = null

    class Extra(val ip: String, val port: Int, val name: String, val via: Via, val last: Long)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** Para el /log y los informes: solo el último número de la IP. */
    private fun corta(ip: String): String = "x.x.x." + ip.substringAfterLast('.')

    private fun viaDeClave(c: String): Via = Via.values().firstOrNull { it.clave == c } ?: Via.DLNA

    // ------------------------------------------------------------------ guardado

    @Synchronized
    fun extras(ctx: Context): List<Extra> {
        val out = ArrayList<Extra>()
        val raw = prefs(ctx).getString(K_EXTRAS, "") ?: ""
        if (raw.isEmpty()) return out
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val ip = o.optString("ip", "")
                val port = o.optInt("port", 0)
                if (ip.isEmpty() || port <= 0) continue
                out.add(Extra(ip, port, o.optString("name", ""), viaDeClave(o.optString("via", "")), o.optLong("last", 0L)))
            }
        } catch (e: Exception) {
            DebugLog.add("TV LISTA: lista de TVs sin envío ilegible (" + e.javaClass.simpleName + ")")
        }
        return out
    }

    @Synchronized
    private fun guardarExtras(ctx: Context, list: List<Extra>) {
        val a = JSONArray()
        for (e in list) a.put(JSONObject().put("ip", e.ip).put("port", e.port).put("name", e.name).put("via", e.via.clave).put("last", e.last))
        prefs(ctx).edit().putString(K_EXTRAS, a.toString()).apply()
    }

    @Synchronized
    private fun recordarExtra(ctx: Context, e: Extra) {
        val list = extras(ctx).filter { it.ip != e.ip }.toMutableList()
        list.add(0, e)
        while (list.size > MAX_EXTRAS) list.removeAt(list.size - 1)
        guardarExtras(ctx, list)
    }

    @Synchronized
    private fun quitarExtra(ctx: Context, ip: String) {
        val list = extras(ctx)
        val keep = list.filter { it.ip != ip }
        if (keep.size != list.size) guardarExtras(ctx, keep)
    }

    /**
     * [TV-UNIVERSAL-4b] Anota una TV cualquiera con navegador, por su IP, con el camino «Navegador». Null si la dirección no es IPv4 de una red local
     * (nunca se manda nada fuera de casa). Una TV que ya sale por DLNA, Roku, Chromecast, LG o Samsung se sigue eligiendo por su camino de siempre.
     */
    fun agregarNavegador(ctx: Context, ipIn: String): TvController.Tv? {
        val ip = ipIn.trim()
        val partes = ip.split('.')
        val ipv4 = partes.size == 4 && partes.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() in 0..255 }
        if (!ipv4 || !TvWebSocket.esLan(ip)) return null
        val nombre = "TV con navegador (" + corta(ip) + ")"
        recordarExtra(ctx, Extra(ip, WEB_PORT, nombre, Via.WEB, System.currentTimeMillis()))
        DebugLog.add("TV LISTA: TV con navegador anotada (" + corta(ip) + ")")
        return TvController.Tv(nombre, ip, WEB_PORT, "/")
    }

    /** [TV-UNIVERSAL-4b] Olvida solo la fila «Navegador» de esta IP (la TV puede seguir en la lista por DLNA, que no se toca). */
    fun quitarNavegador(ctx: Context, ip: String) = quitarExtra(ctx, ip)

    /** [TV-UNIVERSAL-4b] ¿Contesta esta TV? Las de camino «Navegador» no tienen puerto: cuenta que su página esté abierta o que responda al ping. */
    fun contesta(ctx: Context, tv: TvController.Tv): Boolean {
        if (via(ctx, tv) == Via.WEB) {
            if (TvController.tvIp == tv.ip && WebPlayer.paginaViva()) return true
            return try { java.net.InetAddress.getByName(tv.ip).isReachable(1500) } catch (e: Exception) { false }
        }
        return try { Socket().use { s -> s.connect(InetSocketAddress(tv.ip, tv.port), 1500) }; true } catch (e: Exception) { false }
    }

    /** Las TV sin envío todavía que se vieron antes, como filas de «Elegir TV». */
    fun extrasComoTv(ctx: Context): List<TvController.Tv> =
        extras(ctx).map { TvController.Tv(it.name.ifEmpty { it.via.etiqueta }, it.ip, it.port, "/") }

    @Synchronized
    private fun otras(ctx: Context, ip: String): Set<String> =
        (prefs(ctx).getString("otras_$ip", "") ?: "").split(',').filter { it.isNotEmpty() }.toSet()

    /** [MANDO-UNIVERSAL-1c] Si la TV de esta IP es LG o Samsung (aunque envíe por DLNA), cuál. */
    fun marcaDe(ctx: Context, ip: String): Via? {
        val v = extras(ctx).filter { it.ip == ip }.map { it.via } + otras(ctx, ip).map { viaDeClave(it) }
        return v.firstOrNull { it == Via.LG || it == Via.SAMSUNG }
    }

    @Synchronized
    private fun sumarOtra(ctx: Context, ip: String, v: Via) {
        val s = otras(ctx, ip).toMutableSet()
        if (s.add(v.clave)) prefs(ctx).edit().putString("otras_$ip", s.joinToString(",")).apply()
    }

    @Synchronized
    private fun guardarCaps(ctx: Context, ip: String, via: Via, c: Caps) {
        prefs(ctx).edit().putString("caps_$ip", c.json().put("via", via.clave).toString()).apply()
    }

    @Synchronized
    private fun capsGuardadas(ctx: Context, ip: String): Caps? {
        val raw = prefs(ctx).getString("caps_$ip", null) ?: return null
        return try {
            val o = JSONObject(raw)
            Caps(o.optBoolean("video"), o.optBoolean("audio"), o.optBoolean("foto"), o.optBoolean("vivo"),
                o.optBoolean("pausa"), o.optBoolean("salto"), o.optBoolean("vol"), o.optBoolean("fmt"))
        } catch (e: Exception) { null }
    }

    /** Olvida todo lo anotado de esta IP (se llama junto con [TvMemoria.forget]). */
    @Synchronized
    fun olvidar(ctx: Context, ip: String) {
        quitarExtra(ctx, ip)
        TvCompat.olvidar(ctx, ip)   // [COMPAT-TV-2]
        prefs(ctx).edit().remove("otras_$ip").remove("caps_$ip").remove("apmodelo_$ip").apply()
        TvMarcas.olvidar(ctx, ip)   // [TV-UNIVERSAL-3a] la clave de emparejamiento (LG, Samsung) también se olvida
    }

    // ------------------------------------------------------------------ camino y capacidades

    /** Camino de esta TV: Roku por su puerto; una TV sin envío vista por la sonda o mDNS, con el suyo; todo lo demás es DLNA. */
    fun via(ctx: Context, tv: TvController.Tv): Via {
        if (tv.port == RokuEcp.PORT) return Via.ROKU
        val e = extras(ctx).firstOrNull { it.ip == tv.ip && it.port == tv.port }
        return e?.via ?: Via.DLNA
    }

    /** [TV-UNIVERSAL-2] ¿Hay camino de envío por [v] en este teléfono? Cast además necesita Google Play Services. */
    private fun envia(ctx: Context, v: Via): Boolean = v.envia && (v != Via.CAST || CastTv.disponible(ctx))

    fun puedeEnviar(ctx: Context, tv: TvController.Tv): Boolean = envia(ctx, via(ctx, tv))

    /** Línea de la fila: marca y modelo si se saben, camino, otros caminos y si todavía no hay envío directo. */
    fun insignia(ctx: Context, tv: TvController.Tv): String {
        val v = via(ctx, tv)
        val info = try { TvMemoria.all(ctx).firstOrNull { it.ip == tv.ip }?.info ?: "" } catch (e: Exception) { "" }
        val sb = StringBuilder()
        if (info.isNotEmpty()) sb.append(info).append(" · ")
        sb.append("Camino: ").append(v.etiqueta)
        val otros = otras(ctx, tv.ip).filter { it != v.clave }.map { viaDeClave(it).etiqueta }
        if (otros.isNotEmpty()) sb.append(" · también ").append(otros.joinToString(", "))
        if (!envia(ctx, v)) sb.append(" · sin envío directo todavía")
        return sb.toString()
    }

    /** [TV-UNIVERSAL-1b] Lo anotado de esta TV, o null si todavía no se sabe o si no hay envío por su camino (entonces no se recorta nada). */
    fun caps(ctx: Context, tv: TvController.Tv): Caps? {
        if (!envia(ctx, via(ctx, tv))) return null
        return capsGuardadas(ctx, tv.ip)
    }

    fun capacidades(ctx: Context, tv: TvController.Tv): String {
        val v = via(ctx, tv)
        if (!envia(ctx, v)) return "Envío directo: llega en los siguientes pasos de TV universal"
        val c = capsGuardadas(ctx, tv.ip) ?: return "Lo que puede hacer se comprueba al elegirla"
        return "Puede: " + c.texto()
    }

    private fun capsPor(via: Via): Caps = when (via) {
        Via.ROKU -> Caps(true, true, false, false, true, false, false)
        Via.DLNA -> Caps(true, true, true, true, true, true, true)
        Via.CAST -> Caps(true, true, true, true, true, true, true)   // [TV-UNIVERSAL-2] el receptor de Google acepta MP4, audio, fotos y HLS; MKV y TS solo según el modelo
        Via.LG, Via.SAMSUNG, Via.WEB -> Caps(true, true, true, true, true, true, true)   // [TV-UNIVERSAL-4] [TV-UNIVERSAL-4b] lo que acepte el navegador de la TV (MP4 H.264 y HLS)
        else -> Caps(false, false, false, false, false, false, false)
    }

    private fun capsDeFicha(f: TvFicha.Ficha): Caps {
        val sabe = f.mimes.isNotEmpty()
        return Caps(
            video = !sabe || f.acepta("mp4") || f.acepta("ts") || f.acepta("hls") || f.acepta("mkv"),
            audio = !sabe || f.acepta("mp3") || f.acepta("aac") || f.acepta("wav") || f.acepta("flac"),
            foto = !sabe || f.acepta("jpeg"),
            vivo = !sabe || f.acepta("ts") || f.acepta("hls"),
            pausa = f.tieneAvt, salto = f.tieneAvt, volumen = f.tieneVolumen, formatos = sabe
        )
    }

    /** Se llama al elegir una TV (desde [TvController.select]): anota su camino y lo que puede hacer. No frena la conexión. */
    fun alElegir(ctx: Context, tv: TvController.Tv) {
        val via = via(ctx, tv)
        Thread {
            try {
                var caps = capsPor(via)
                if (via == Via.ROKU) {
                    val rec = try { RokuReceptor.estado(tv.ip) == RokuReceptor.Estado.INSTALADO } catch (e: Exception) { false }
                    caps = Caps(true, true, rec, rec, true, false, false)
                } else if (via == Via.DLNA) {
                    val f = TvFicha.read(tv.ip, tv.port, tv.path)
                    if (f.leida && f.tieneAvt) caps = capsDeFicha(f)
                    TvCompat.alElegir(ctx, tv, f)   // [COMPAT-TV-2]
                }
                guardarCaps(ctx, tv.ip, via, caps)
                try { cambio?.invoke() } catch (e: Exception) { DebugLog.err("TV LISTA cambio", e) }   // [TV-UNIVERSAL-1b]
                DebugLog.add("TV LISTA: camino=" + via.etiqueta + " (" + corta(tv.ip) + ") puede: " + caps.texto())
            } catch (e: Exception) { DebugLog.err("TV LISTA alElegir", e) }
        }.apply { isDaemon = true }.start()
    }

    // ------------------------------------------------------------------ descubrimiento unificado

    /** Busca con todos los caminos a la vez y devuelve una sola lista, una fila por IP. Reemplaza a [TvController.scanAll] en «Buscar TV nueva». */
    fun buscarTodo(ctx: Context): List<TvController.Tv> {
        val extra = CopyOnWriteArrayList<Extra>()
        val hilo = Thread {
            try { extra.addAll(descubrirExtras(ctx)) } catch (e: Exception) { DebugLog.err("TV LISTA extras", e) }
        }
        hilo.isDaemon = true
        hilo.start()
        val dlna = try { TvController.scanAll() } catch (e: Exception) { emptyList<TvController.Tv>() }
        try { hilo.join(8000L) } catch (e: InterruptedException) { }
        return unir(ctx, dlna, ArrayList(extra))
    }

    /** Fusiona por IP: la TV que ya sale por DLNA o Roku conserva ese camino y lo demás queda como «también». */
    private fun unir(ctx: Context, dlna: List<TvController.Tv>, extras: List<Extra>): List<TvController.Tv> {
        val porIp = LinkedHashMap<String, TvController.Tv>()
        for (t in dlna) porIp[t.ip] = t
        var nuevas = 0
        for (e in extras) {
            if (porIp.containsKey(e.ip)) {
                sumarOtra(ctx, e.ip, e.via)
                if (extras(ctx).none { it.ip == e.ip && it.via == Via.WEB }) quitarExtra(ctx, e.ip)   // [TV-UNIVERSAL-4b] la fila «Navegador» escrita a mano no se borra al buscar
            } else {
                recordarExtra(ctx, e)
                porIp[e.ip] = TvController.Tv(e.name.ifEmpty { e.via.etiqueta }, e.ip, e.port, "/")
                nuevas++
            }
        }
        DebugLog.add("TV LISTA: " + porIp.size + " equipos en la lista única (" + dlna.size + " DLNA o Roku, " + nuevas + " por otros caminos)" +
            (if (extras.isNotEmpty()) ": " + extras.joinToString(", ") { it.via.etiqueta + " " + corta(it.ip) } else ""))
        return ArrayList(porIp.values)
    }

    /** mDNS (Chromecast y AirPlay) y sonda de puertos a la vez, unos 4 s en total. */
    private fun descubrirExtras(ctx: Context): List<Extra> {
        val myIp = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null } ?: return emptyList()
        val prefix = myIp.substringBeforeLast('.', "")
        if (prefix.isEmpty()) return emptyList()
        val puertos = ConcurrentHashMap<String, MutableSet<Int>>()
        val mdnsRes = ConcurrentHashMap<String, Pair<Via, String>>()
        val hMdns = Thread {
            try {
                for ((k, v) in mdns(ctx, 3500)) mdnsRes[k] = v
            } catch (e: Exception) { DebugLog.err("TV LISTA mdns", e) }
        }
        hMdns.isDaemon = true
        hMdns.start()
        val pool = Executors.newFixedThreadPool(128) { r -> Thread(r).also { it.isDaemon = true } }
        try {
            for (i in 1..254) {
                val ip = "$prefix.$i"
                if (ip == myIp) continue
                for (p in PUERTOS) {
                    pool.execute {
                        try {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(ip, p), 450)
                                synchronized(puertos) { puertos.getOrPut(ip) { HashSet<Int>() }.add(p) }
                            }
                        } catch (e: Exception) { }
                    }
                }
            }
        } finally {
            pool.shutdown()
            try { pool.awaitTermination(6000, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { }
            pool.shutdownNow()
        }
        try { hMdns.join(4500L) } catch (e: InterruptedException) { }

        val out = ArrayList<Extra>()
        val ips = HashSet<String>()
        ips.addAll(puertos.keys)
        ips.addAll(mdnsRes.keys)
        val ahora = System.currentTimeMillis()
        for (ip in ips) {
            val ps: Set<Int> = puertos[ip] ?: emptySet()
            val m = mdnsRes[ip]
            var via: Via? = null
            var port = 0
            var nombre = ""
            if (8009 in ps || m?.first == Via.CAST) {
                via = Via.CAST; port = 8009
                nombre = nombreCast(ip) ?: (m?.second ?: "")
            } else if (3000 in ps && 3001 in ps) {
                via = Via.LG; port = 3001
                nombre = "LG webOS"
            } else if (8001 in ps) {
                val n = nombreSamsung(ip)   // el puerto 8001 solo cuenta si contesta como Samsung
                if (n != null) { via = Via.SAMSUNG; port = 8001; nombre = n }
            } else if (m?.first == Via.WEB) {   // [TV-UNIVERSAL-5] Fire TV (mDNS): se maneja por el reproductor web en su navegador
                via = Via.WEB; port = WEB_PORT
                nombre = m?.second ?: ""
            } else if (m?.first == Via.AIRPLAY) {
                via = Via.AIRPLAY; port = 7000
                nombre = m?.second ?: ""
            }
            if (via == null) continue
            out.add(Extra(ip, port, nombre.ifEmpty { via.etiqueta }, via, ahora))
        }
        return out
    }

    private fun leer(url: String): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 1500
            c.readTimeout = 1500
            if (c.responseCode != 200) { c.disconnect(); null } else {
                val t = c.inputStream.bufferedReader().use { it.readText() }
                c.disconnect()
                t
            }
        } catch (e: Exception) { null }
    }

    /** Nombre de un Chromecast o Google TV por su puerto 8008 (eureka_info). */
    private fun nombreCast(ip: String): String? {
        return try {
            val t = leer("http://$ip:8008/setup/eureka_info?params=name") ?: return null
            JSONObject(t).optString("name", "").takeIf { it.isNotBlank() }
        } catch (e: Exception) { null }
    }

    /** Nombre de una Samsung Smart TV por su puerto 8001 (api/v2); null si ese puerto no es una Samsung. */
    private fun nombreSamsung(ip: String): String? {
        return try {
            val t = leer("http://$ip:8001/api/v2/") ?: return null
            val dev = JSONObject(t).optJSONObject("device")
            val n = dev?.optString("name", "") ?: ""
            if (dev == null) null else n.ifBlank { "Samsung Smart TV" }.replace("[TV] ", "")
        } catch (e: Exception) { null }
    }

    /** mDNS: servicios _googlecast._tcp, _airplay._tcp y _amzn-wplay._tcp (Fire TV) durante [ms] milisegundos. IP → (camino, nombre). */
    private fun mdns(ctx: Context, ms: Int): Map<String, Pair<Via, String>> {
        val nsd = ctx.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyMap()
        val out = ConcurrentHashMap<String, Pair<Via, String>>()
        val cola = LinkedBlockingQueue<NsdServiceInfo>()
        val oyentes = ArrayList<NsdManager.DiscoveryListener>()
        for (tipo in arrayOf("_googlecast._tcp.", "_airplay._tcp.", "_amzn-wplay._tcp.")) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) { }
                override fun onDiscoveryStopped(serviceType: String) { }
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { }
                override fun onServiceFound(serviceInfo: NsdServiceInfo) { cola.add(serviceInfo) }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) { }
            }
            try {
                nsd.discoverServices(tipo, NsdManager.PROTOCOL_DNS_SD, l)
                oyentes.add(l)
            } catch (e: Exception) { DebugLog.err("TV LISTA mdns iniciar", e) }
        }
        val fin = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < fin) {
            val s = try { cola.poll(200, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null } ?: continue
            val espera = CountDownLatch(1)
            try {
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { espera.countDown() }
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        try {
                            val ip = serviceInfo.host?.hostAddress
                            if (ip != null && !ip.contains(':')) {
                                val tipoSrv = serviceInfo.serviceType ?: ""
                                if (tipoSrv.contains("googlecast")) {
                                    val fn = serviceInfo.attributes?.get("fn")?.let { String(it, Charsets.UTF_8) } ?: ""
                                    out[ip] = Pair(Via.CAST, fn.ifEmpty { serviceInfo.serviceName ?: "" })
                                } else if (tipoSrv.contains("airplay")) {
                                    if (!out.containsKey(ip)) out[ip] = Pair(Via.AIRPLAY, serviceInfo.serviceName ?: "")
                                    // [TV-UNIVERSAL-5] el modelo que anuncia el equipo (campo «model» del mDNS) dice si es de Apple o una TV de otra marca
                                    val modelo = serviceInfo.attributes?.get("model")?.let { String(it, Charsets.UTF_8) } ?: ""
                                    if (modelo.isNotBlank()) prefs(ctx).edit().putString("apmodelo_$ip", modelo.take(40)).apply()
                                } else if (tipoSrv.contains("amzn-wplay")) {   // [TV-UNIVERSAL-5] Fire TV
                                    val base = serviceInfo.serviceName ?: ""
                                    val nom = if (base.contains("fire", ignoreCase = true)) base else "Fire TV" + (if (base.isBlank()) "" else " · " + base)
                                    if (!out.containsKey(ip)) out[ip] = Pair(Via.WEB, nom)
                                }
                            }
                        } catch (e: Exception) { }
                        espera.countDown()
                    }
                })
                espera.await(1500, TimeUnit.MILLISECONDS)
            } catch (e: Exception) { }
        }
        for (l in oyentes) { try { nsd.stopServiceDiscovery(l) } catch (e: Exception) { } }
        return out
    }

    // ------------------------------------------------------------------ elegir una TV sin envío

    /** [TV-UNIVERSAL-5] Modelo que anunció un equipo AirPlay, o vacío si no se vio. */
    private fun modeloAirplay(ctx: Context, ip: String): String = prefs(ctx).getString("apmodelo_$ip", "") ?: ""

    /** [TV-UNIVERSAL-5] Equipos de Apple (Apple TV, HomePod, Mac, iPhone, iPad) por el modelo que anuncian. */
    private fun esModeloApple(m: String): Boolean =
        m.startsWith("AppleTV") || m.startsWith("AudioAccessory") || m.startsWith("Mac") || m.startsWith("iMac") || m.startsWith("iPhone") || m.startsWith("iPad")

    /** [alElegir] es opcional: con él, una TV de otra marca que anuncia AirPlay puede pasarse al camino «Navegador» desde este mismo aviso. */
    fun avisoSinEnvio(act: Activity, tv: TvController.Tv, alElegir: (() -> Unit)? = null) {
        val v = via(act, tv)
        var ofrecerWeb = false
        val msg = when (v) {
            Via.CAST -> "Esta TV usa Chromecast / Google TV, pero este teléfono no tiene Google Play Services disponibles, y sin ellos CASTV no puede usar el SDK de Google Cast."
            Via.LG -> "Esta TV es LG webOS. El emparejamiento ya existe (mantenla pulsada y usa «Probar esta TV»); el envío llega con el reproductor web de TV universal. Si tu LG acepta DLNA, aparecerá sola con ese camino."
            Via.SAMSUNG -> "Esta TV es Samsung. El emparejamiento ya existe (mantenla pulsada y usa «Probar esta TV»); el envío llega con el reproductor web de TV universal. Si tu Samsung acepta DLNA, aparecerá sola con ese camino."
            Via.AIRPLAY -> {   // [TV-UNIVERSAL-5] límite dicho claro: AirPlay es un protocolo cerrado de Apple
                val modelo = modeloAirplay(act, tv.ip)
                if (esModeloApple(modelo)) {
                    "Este equipo es de Apple (" + modelo + "). AirPlay es un protocolo cerrado: Apple no lo publica para Android y CASTV no copia protocolos cerrados ni se salta su cifrado, así que no hay envío directo. Un Apple TV o un HomePod recibe desde un iPhone, iPad o Mac."
                } else {
                    ofrecerWeb = alElegir != null
                    "Esta TV anuncia AirPlay" + (if (modelo.isNotEmpty()) " (modelo " + modelo + ")" else "") + ", pero AirPlay es un protocolo cerrado de Apple y CASTV no lo copia. " +
                        "Casi todas estas TV también tienen navegador: CASTV puede mandarle el contenido con su reproductor web. Si además acepta DLNA o Chromecast, «Buscar TV nueva» la mostrará sola con ese camino."
                }
            }
            else -> "CASTV todavía no tiene un camino de envío para este equipo."
        }
        val b = HojaAlerta(act)
            .setTitle(tv.name)
            .setMessage(msg + "\n\nPuedes mantenerla pulsada y usar «Probar esta TV» para ver qué responde.")
            .setPositiveButton("Entendido", null)
        if (ofrecerWeb && alElegir != null) {
            b.setNeutralButton("Usar el navegador de la TV") { _, _ ->
                val t = agregarNavegador(act, tv.ip)   // la fila AirPlay de esta IP pasa a «Navegador»
                if (t == null) {
                    CastvToast.makeText(act, "Esa IP no es de una red local", Toast.LENGTH_LONG).show()
                } else {
                    act.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putString("tvIp", t.ip).apply()
                    WebPlayer.dialogoQr(act, t, alElegir)
                }
            }
        }
        b.show()
    }

    // ------------------------------------------------------------------ «Probar esta TV»

    /** Informe copiable de una TV, de cualquier camino. Las IP salen cortas (x.x.x.N) para poder compartirlo. */
    fun probar(act: Activity, tv: TvController.Tv) {
        CastvToast.makeText(act, "Probando " + tv.name + "…", Toast.LENGTH_SHORT).show()
        Thread {
            val texto = try { informe(act, tv) } catch (e: Exception) { "No se pudo completar la prueba: " + e.javaClass.simpleName }
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                HojaAlerta(act)
                    .setTitle("Prueba: " + tv.name)
                    .setMessage(texto)
                    .setPositiveButton("Copiar") { _, _ ->
                        try {
                            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("Prueba de TV", texto))
                            CastvToast.makeText(act, "Copiado", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) { DebugLog.err("TV LISTA copiar", e) }
                    }
                    .setNegativeButton("Cerrar", null)
                    .show()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun informe(ctx: Context, tv: TvController.Tv): String {
        val v = via(ctx, tv)
        val sb = StringBuilder()
        fun ln(s: String) { sb.append(s).append('\n'); DebugLog.add("TV PRUEBA: " + s) }
        ln("Camino: " + v.etiqueta + " · " + corta(tv.ip) + (if (v == Via.WEB) "" else ":" + tv.port))
        val t0 = System.currentTimeMillis()
        val alcanza = contesta(ctx, tv)   // [TV-UNIVERSAL-4b] el camino «Navegador» no tiene puerto
        ln("Alcanzable: " + (if (alcanza) "sí (" + (System.currentTimeMillis() - t0) + " ms)" else if (v == Via.WEB) "NO responde (puede estar con el navegador cerrado)" else "NO contesta en su puerto"))
        val miIp = try { CastvNet.localIpAddress(tv.ip) } catch (e: Exception) { null }
        val mismaRed = miIp != null && miIp.substringBeforeLast('.') == tv.ip.substringBeforeLast('.')
        ln("Misma red que el teléfono: " + (if (miIp == null) "?" else if (mismaRed) "sí" else "NO"))
        when (v) {
            Via.DLNA -> {
                val f = TvFicha.read(tv.ip, tv.port, tv.path)
                if (!f.leida) {
                    ln("Descripción UPnP: no se pudo leer")
                } else {
                    ln("Equipo: " + listOf(f.fabricante, f.modelo).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "?" })
                    ln("Servicios: " + (if (f.servicios.isEmpty()) "ninguno" else f.servicios.joinToString(", ")))
                    ln("Recibir por DLNA: " + (if (f.tieneAvt) "sí (AVTransport)" else "NO publica AVTransport"))
                    ln("Volumen: " + (if (f.tieneVolumen) "sí" else "no publica control de volumen"))
                    ln("Formatos: " + (if (f.mimes.isEmpty()) f.formatos else f.textoAcepta()))
                }
            }
            Via.ROKU -> {
                val inf = try { RokuEcp.info(tv.ip) } catch (e: Exception) { null }
                ln("Roku ECP: " + (if (inf != null) "responde (" + inf.nombre.ifEmpty { "sin nombre" } + ")" else "no responde"))
                val rec = try { RokuReceptor.estado(tv.ip).toString() } catch (e: Exception) { "?" }
                ln("Receptor CASTV: " + rec)
            }
            Via.CAST -> {
                val n = nombreCast(tv.ip)
                ln("Chromecast / Google TV: " + (if (n != null) "responde por el puerto 8008 (" + n + ")" else "puerto 8009 abierto; el 8008 no dio su nombre"))
                ln("Google Play Services: " + (if (CastTv.disponible(ctx)) "disponibles" else "NO disponibles (sin ellos no hay envío a Chromecast)"))
                if (CastTv.disponible(ctx)) ln("Google Cast ve esta TV: " + CastTv.diagnostico(tv.name))
            }
            Via.SAMSUNG -> {
                val n = nombreSamsung(tv.ip)
                ln("Samsung: " + (if (n != null) "responde por su API (" + n + ")" else "el puerto 8001 no contestó como Samsung"))
                ln(emparejarEnProbar(ctx, v, tv.ip))   // [TV-UNIVERSAL-3a]
                ln("Reproductor web: " + WebPlayer.resumen())   // [TV-UNIVERSAL-4]
            }
            Via.LG -> {
                ln("LG webOS: puertos 3000 y 3001 abiertos")
                ln(emparejarEnProbar(ctx, v, tv.ip))   // [TV-UNIVERSAL-3a]
                ln("Reproductor web: " + WebPlayer.resumen())   // [TV-UNIVERSAL-4]
            }
            Via.WEB -> {   // [TV-UNIVERSAL-4b]
                ln("Navegador: sin emparejamiento; se abre con el QR o escribiendo la dirección en el navegador de la TV")
                if (tv.name.contains("fire", ignoreCase = true)) {   // [TV-UNIVERSAL-5]
                    ln("Fire TV: abre Silk (el navegador de la Fire TV) y escribe la dirección de «Abrir el reproductor web (QR)»; CASTV no puede abrirlo solo (haría falta la depuración ADB, que no se usa)")
                }
                ln("Reproductor web: " + WebPlayer.resumen())
            }
            Via.AIRPLAY -> {   // [TV-UNIVERSAL-5]
                val modelo = modeloAirplay(ctx, tv.ip)
                ln("AirPlay: anunciado por mDNS" + (if (modelo.isNotEmpty()) " (modelo " + modelo + ")" else ""))
                ln(if (modelo.isEmpty()) "Equipo: no se sabe si es de Apple o una TV de otra marca" else if (esModeloApple(modelo)) "Equipo: de Apple (sin envío desde CASTV: protocolo cerrado)" else "Equipo: TV de otra marca (se puede probar el camino Navegador desde su aviso)")
            }
            else -> { }
        }
        ln("Encender sola al enviar: " + TvEncender.informe(ctx, tv))   // [ENCENDER-TV-1]
        val c = capsGuardadas(ctx, tv.ip)
        ln("Capacidades anotadas: " + (if (c != null) c.texto() else if (envia(ctx, v)) "aún no se anotan (elige la TV una vez)" else "sin envío directo todavía"))
        val otros = otras(ctx, tv.ip).filter { it != v.clave }.map { viaDeClave(it).etiqueta }
        if (otros.isNotEmpty()) ln("Otros caminos vistos: " + otros.joinToString(", "))
        return sb.toString().trimEnd()
    }

    /** [TV-UNIVERSAL-3a] Empareja dentro de «Probar esta TV»: la TV pide aceptar en su pantalla y se avisa con un mensaje breve. */
    private fun emparejarEnProbar(ctx: Context, v: Via, ip: String): String {
        val r = TvMarcas.emparejar(ctx, v, ip) { msg ->
            val a = ctx as? Activity
            if (a != null && !a.isFinishing && !a.isDestroyed) a.runOnUiThread { CastvToast.makeText(a, msg, Toast.LENGTH_LONG).show() }
        }
        return "Emparejamiento: " + r.texto + (if (r.ok) " · el envío abre el reproductor web en el navegador de la TV" else "")
    }

    /** Una línea para el informe de desarrollador ([DevReport]). */
    fun lineaInforme(ctx: Context, ip: String, port: Int, path: String, name: String): String {
        val tv = TvController.Tv(name, ip, port, path)
        return "camino: " + via(ctx, tv).etiqueta + " · " + capacidades(ctx, tv)
    }
}
