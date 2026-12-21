package com.castv.app

import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.regex.Pattern

object TvController {

    var tvIp: String? = null
    var tvPort: Int = 38400
    var controlPath: String = "/upnp/control/mingusavtr"
    var renderPath: String? = null

    var tvName: String = ""

    /** [ROKU-34b] La TV elegida es un Roku (control externo ECP, puerto 8060): no tiene AVTransport y se maneja con [RokuEcp]. */
    val esRoku: Boolean get() = tvIp != null && tvPort == RokuEcp.PORT

    /** [TV-UNIVERSAL-2] La TV elegida es un Chromecast o Google TV (puerto 8009): se maneja con [CastTv], sin AVTransport. */
    val esCast: Boolean get() = tvIp != null && tvPort == CastTv.PORT

    /** [TV-UNIVERSAL-4] La TV elegida es una LG webOS o Samsung Tizen (o un navegador): se maneja por el reproductor web ([WebPlayer]), sin AVTransport. Se calcula al elegirla. */
    @Volatile var esWeb: Boolean = false
        private set

    private fun calcularWeb(tv: Tv): Boolean {
        if (tv.port == RokuEcp.PORT || tv.port == CastTv.PORT) return false
        val mc = MediaServer.appContext() ?: return false
        return try {
            val v = TvLista.via(mc, tv)
            v == TvLista.Via.LG || v == TvLista.Via.SAMSUNG || v == TvLista.Via.WEB
        } catch (e: Exception) { false }
    }

    /** [TV-UNIVERSAL-1b] Lo que puede hacer la TV elegida (anotado al elegirla), o null si no se sabe: entonces nada se recorta. */
    fun caps(): TvLista.Caps? {
        val ip = tvIp ?: return null
        val ctx = MediaServer.appContext() ?: return null
        return try { TvLista.caps(ctx, Tv(tvName, ip, tvPort, controlPath)) } catch (e: Exception) { null }
    }

    // [COMPAT-TV-1] diagnóstico de la TV (solo escribe en el /log; no cambia nada de lo que se envía)
    var connPath: String? = null             // controlURL de ConnectionManager (para GetProtocolInfo)
    private var diagIp: String? = null       // TV de la que ya se anotó el diagnóstico
    @Volatile private var watchGen = 0       // cancela la vigilancia anterior al mandar algo nuevo

    data class Tv(val name: String, val ip: String, val port: Int, val path: String)

    /** [TRASPASO-TV-1] Segundo de arranque para el PRÓXIMO envío al receptor del Roku (ECP no tiene «ir a un punto»). Se gasta en un solo envío. */
    @Volatile var inicioSeg: Int = 0

    /** [TRASPASO-TV-1] Foto completa de la TV elegida (todo lo que `select` cambia), para volver a ella sin tocar la red. */
    class Guardada(val tv: Tv, val controlPath: String, val renderPath: String?, val connPath: String?, val web: Boolean) {
        val esCast: Boolean get() = tv.port == CastTv.PORT
        val esRoku: Boolean get() = tv.port == RokuEcp.PORT
    }

    /** [TRASPASO-TV-1] Guarda la TV elegida antes de pasar a otra. Null si no hay ninguna. */
    fun guardar(): Guardada? {
        val ip = tvIp ?: return null
        return Guardada(Tv(tvName, ip, tvPort, controlPath), controlPath, renderPath, connPath, esWeb)
    }

    /** [TRASPASO-TV-1] Vuelve a dejar [g] como la TV elegida (la nueva rechazó el envío). No lee ni manda nada por la red y NO pausa nada. */
    fun restaurar(g: Guardada) {
        tvIp = g.tv.ip
        tvPort = g.tv.port
        tvName = g.tv.name
        controlPath = g.controlPath
        renderPath = g.renderPath
        connPath = g.connPath
        esWeb = g.web
        DebugLog.add("TRASPASO-TV: la TV vieja vuelve a ser la elegida")
    }

    /** [TRASPASO-TV-1] Pausa la TV vieja DIRECTO por su IP y su camino, sin pasar por `select` (eso cerraría sesiones y perdería la nueva).
     *  DLNA: Pause por SOAP. Roku: tecla Play solo si está sonando. Chromecast y navegador: su sesión es única y ya se cerró al elegir la nueva, no hay nada que pausar (false). */
    fun pausarEn(g: Guardada): Boolean {
        if (g.web || g.esCast) return false
        if (g.esRoku) {
            val p = RokuEcp.reproductor(g.tv.ip) ?: return false
            if (p.estado != "play") return true
            return RokuEcp.tecla(g.tv.ip, "Play").code in 200..299
        }
        return sendSoapA(g.tv.ip, g.tv.port, g.controlPath, "Pause", "<InstanceID>0</InstanceID>")
    }

    private const val DEFAULT_CONTROL = "/upnp/control/mingusavtr"

    private val locPattern: Pattern =
        Pattern.compile("LOCATION:\\s*http://([^:/\\s]+)(?::(\\d+))?(/\\S*)?", Pattern.CASE_INSENSITIVE)   // [TV-BUSCAR-1] el puerto es opcional (sin puerto = 80)

    private fun ssdpMsgFor(st: String, mx: Int) = "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $mx\r\n" +
            "ST: $st\r\n\r\n"

    private const val ST_AVT = "urn:schemas-upnp-org:service:AVTransport:1"
    private const val ST_ROKU = "roku:ecp"   // [ROKU-34b] los Roku contestan a esta búsqueda con Location http://IP:8060/
    private const val ST_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"   // [TV-BUSCAR-1] segunda pregunta, por si una TV no contesta a la primera

    private val ssdpMsg = ssdpMsgFor(ST_AVT, 3)

    private fun sendSsdp(socket: DatagramSocket, msg: String = ssdpMsg) {
        val bytes = msg.toByteArray()
        val packet = DatagramPacket(bytes, bytes.size, InetSocketAddress("239.255.255.250", 1900))
        socket.send(packet)
    }

    /** Usa un TV ya encontrado (lee su descripción UPnP para sacar las rutas de control). */
    fun select(tv: Tv) {
        val eraCast = esCast   // [TV-UNIVERSAL-2]
        val eraWeb = esWeb   // [TV-UNIVERSAL-4]
        esWeb = calcularWeb(tv)
        if (eraWeb && !esWeb) WebPlayer.detener()
        tvIp = tv.ip
        tvPort = tv.port
        tvName = tv.name
        controlPath = DEFAULT_CONTROL
        renderPath = null
        connPath = null
        if (tv.port == RokuEcp.PORT) {   // [ROKU-34b] Roku: sin AVTransport; solo se lee el nombre
            controlPath = ""
            try {
                fetchDescription("http://${tv.ip}:${tv.port}${tv.path}")?.let { x -> friendlyOf(x)?.let { n -> tvName = limpiaNombre(n) } }
            } catch (e: Exception) { DebugLog.err("ROKU leer-nombre", e) }
            DebugLog.add("ROKU-34: Roku elegido (se maneja por ECP, no por DLNA)")
        } else if (tv.port == CastTv.PORT) {   // [TV-UNIVERSAL-2] Chromecast / Google TV: sin AVTransport; se maneja por Google Cast
            controlPath = ""
            DebugLog.add("CAST: Chromecast elegida (se maneja por Google Cast, no por DLNA)")
        } else if (esWeb) {   // [TV-UNIVERSAL-4] LG / Samsung: sin AVTransport; se maneja por el reproductor web
            controlPath = ""
            DebugLog.add("WEB: TV elegida (se maneja por el reproductor web, no por DLNA)")
        } else fetchControlPath("http://${tv.ip}:${tv.port}${tv.path}")
        if (eraCast && tv.port != CastTv.PORT) CastTv.soltar()   // [TV-UNIVERSAL-2] al cambiar de TV se cierra la sesión de Cast
        // [TV-MEMORIA-1] recordar toda TV que se elige (para que reaparezca sola al volver a la red)
        try {
            val mc = MediaServer.appContext()
            if (mc != null && tv.port != CastTv.PORT && !esWeb) TvMemoria.remember(mc, tv.ip, tv.port, tv.path, tvName.ifEmpty { tv.name }, "", "", "elegida")   // [TV-UNIVERSAL-2] una Chromecast no va a TvMemoria (nunca se elige como DLNA)
        } catch (e: Exception) { DebugLog.err("TV MEMORIA", e) }
        // [TV-UNIVERSAL-1] anotar el camino (DLNA, Roku…) y lo que esta TV puede hacer
        try {
            val ml = MediaServer.appContext()
            if (ml != null) TvLista.alElegir(ml, tv)
        } catch (e: Exception) { DebugLog.err("TV LISTA", e) }
        // [PREF-TV-1] cada TV recuerda sus ajustes: al elegirla se ponen solos
        try { MediaServer.appContext()?.let { TvPrefs.alElegir(it, tvName.ifEmpty { tv.name }) } } catch (e: Exception) { DebugLog.err("PREF-TV", e) }
        // [ENCENDER-TV-1] aprender la MAC de la TV elegida para poder encenderla después (en segundo plano, no frena la conexión)
        try {
            val me = MediaServer.appContext()
            if (me != null) Thread {
                try { TvEncender.aprender(me, tv) } catch (e: Exception) { DebugLog.err("ENCENDER-TV-1 aprender", e) }
            }.apply { isDaemon = true }.start()
        } catch (e: Exception) { DebugLog.err("ENCENDER-TV-1", e) }
    }

    /** Busca el TV en la red local por SSDP (igual que hicimos con el script ssdp.py),
     *  para no tener que hardcodear la IP del televisor.
     *  Si hay varios aparatos, prefiere el de [preferIp] (el último que elegiste). */
    fun discoverTv(timeoutMs: Int = 4000, preferIp: String? = null): Boolean {
        val socket = DatagramSocket()
        socket.soTimeout = 1000
        var fallback: Tv? = null
        // [TV-ELEGIR-1] con una TV preferida no se cambia a otra: solo vale esa IP o la misma TV con IP nueva (UDN y nombre)
        val prefTv = if (preferIp == null) null else
            MediaServer.appContext()?.let { c -> TvMemoria.all(c).firstOrNull { it.ip == preferIp } }
        try {
            sendSsdp(socket)
            val buf = ByteArray(2048)
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < timeoutMs) {
                val resp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(resp)
                } catch (e: java.net.SocketTimeoutException) {
                    if (fallback != null) break
                    continue
                }
                val text = String(resp.data, 0, resp.length)
                val m = locPattern.matcher(text)
                if (!m.find()) continue
                val ip = m.group(1) ?: continue
                val port = m.group(2)?.toIntOrNull() ?: 80
                val path = m.group(3) ?: "/"
                val tv = Tv(ip, ip, port, path)
                if (preferIp == null || preferIp == ip) {
                    if (tvIp == null) select(tv)   // si mientras tanto elegiste una a mano, se respeta
                    return true
                }
                if (prefTv != null && prefTv.udn.isNotEmpty() && fallback == null) {
                    val xml = fetchDescription("http://$ip:$port$path")
                    if (xml != null && TvMemoria.udnOf(xml) == prefTv.udn && friendlyOf(xml) == prefTv.name) fallback = tv
                }
            }
            val fb = fallback
            if (fb != null) {
                if (tvIp == null) select(fb)
                return true
            }
            // [TV-MEMORIA-2] el multicast no encontró nada: hay TVs que no contestan al multicast (la del .79), así que se
            // pregunta directo a las TVs guardadas; si alguna contesta se elige (la de [preferIp] primero)
            val mc = MediaServer.appContext()
            if (mc != null) {
                val back = TvMemoria.revive(mc, emptySet())
                val pick = if (preferIp == null) back.firstOrNull() else back.firstOrNull { it.ip == preferIp }
                if (pick != null) {
                    if (tvIp == null) select(pick)
                    return true
                }
            }
            return false
        } catch (e: Exception) {
            return false
        } finally {
            if (!socket.isClosed) socket.close()
        }
    }

    /** ¿Responde el TV en su puerto? (más fiable que un SOAP, que puede dar error si no hay nada cargado). */
    fun isReachable(timeoutMs: Int = 1500): Boolean {
        val ip = tvIp ?: return false
        if (esWeb && tvPort == TvLista.WEB_PORT) {   // [TV-UNIVERSAL-4b] TV con navegador: sin puerto; cuenta su página abierta o el ping
            if (WebPlayer.paginaViva()) return true
            return try { java.net.InetAddress.getByName(ip).isReachable(timeoutMs) } catch (e: Exception) { false }
        }
        return try {
            java.net.Socket().use { sk ->
                sk.connect(InetSocketAddress(ip, tvPort), timeoutMs)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Lista todos los aparatos de la red que aceptan reproducir (TVs, bocinas, etc.).
     *  [TV-BUSCAR-1] Antes la pregunta SSDP se mandaba una sola vez (UDP puede perderse), el nombre de cada TV se pedía
     *  dentro del mismo bucle que escucha (se perdían respuestas) y una TV cuyo LOCATION no traía puerto se descartaba.
     *  Ahora: se pregunta 3 veces (la última con otro tipo de búsqueda), se escucha primero y los nombres se leen después,
     *  en paralelo; y cada respuesta queda en el /log («TV BUSCAR: …») para saber quién contestó y quién no.
     *  [TV-BUSCAR-2] Además se pregunta directo a cada IP de la red (ver «barrido directo» abajo). */
    fun scanAll(timeoutMs: Int = 5000): List<Tv> {
        class Hit(val ip: String, val port: Int, val path: String, val st: String)
        val hits = LinkedHashMap<String, Hit>()
        var replies = 0
        var noLoc = 0
        val socket = DatagramSocket()
        socket.soTimeout = 300
        try {
            val msgs = arrayOf(ssdpMsgFor(ST_AVT, 2), ssdpMsgFor(ST_ROKU, 2), ssdpMsgFor(ST_AVT, 2), ssdpMsgFor(ST_RENDERER, 2))   // [ROKU-34b]
            // [TV-BUSCAR-2] Barrido directo: algunas TVs (comprobado con una de 192.168.100.79) NO contestan a la pregunta
            // por multicast pero SÍ a la misma pregunta mandada directo a su IP. Se manda a las 254 direcciones de la red del teléfono.
            val myIp = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
            val prefix = myIp?.substringBeforeLast('.', "")?.takeIf { it.isNotEmpty() }
            val direct = ssdpMsgFor(ST_AVT, 1).toByteArray()
            val directRoku = ssdpMsgFor(ST_ROKU, 1).toByteArray()   // [ROKU-34b]
            fun sweep() {
                if (prefix == null) return
                for (i in 1..254) {
                    val ip = "$prefix.$i"
                    if (ip == myIp) continue
                    try {
                        val dest = InetSocketAddress(java.net.InetAddress.getByName(ip), 1900)
                        socket.send(DatagramPacket(direct, direct.size, dest))
                        socket.send(DatagramPacket(directRoku, directRoku.size, dest))   // [ROKU-34b]
                    } catch (e: Exception) { }
                }
            }
            if (prefix == null) DebugLog.add("TV BUSCAR: sin IP del teléfono, no se hace el barrido directo")
            val buf = ByteArray(2048)
            val start = System.currentTimeMillis()
            var sent = 0
            while (System.currentTimeMillis() - start < timeoutMs) {
                if (sent < msgs.size && System.currentTimeMillis() - start >= sent * 1000L) {
                    try { sendSsdp(socket, msgs[sent]) } catch (e: Exception) { DebugLog.err("TV-BUSCAR enviar", e) }
                    if (sent == 0 || sent == 2) sweep()
                    sent++
                }
                val resp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(resp)
                } catch (e: java.net.SocketTimeoutException) {
                    continue
                }
                replies++
                val text = String(resp.data, 0, resp.length)
                val m = locPattern.matcher(text)
                if (!m.find()) { noLoc++; continue }
                val ip = m.group(1) ?: continue
                if (hits.containsKey(ip)) continue
                val port = m.group(2)?.toIntOrNull() ?: 80
                val path = m.group(3) ?: "/"
                val st = Regex("(?im)^ST:\\s*(\\S+)").find(text)?.groupValues?.get(1) ?: "?"
                hits[ip] = Hit(ip, port, path, st)
                DebugLog.add("TV BUSCAR: contestó $ip:$port (${st.substringAfterLast(':', st).take(40)})")
            }
        } catch (e: Exception) {
            DebugLog.err("TV-BUSCAR", e)
        } finally {
            if (!socket.isClosed) socket.close()
        }
        // [ROKU-34d] Si el SSDP no encontró el Roku, se le pregunta directo por su puerto 8060 (ECP) a cada IP de la red
        val rokuNom = HashMap<String, String>()
        try {
            val myIp2 = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
            val pre2 = myIp2?.substringBeforeLast('.', "")?.takeIf { it.isNotEmpty() }
            if (pre2 != null) {
                val hallados = sondearRokus(pre2, myIp2, hits.keys)
                for ((ip, nom) in hallados) {
                    rokuNom[ip] = nom
                    hits[ip] = Hit(ip, RokuEcp.PORT, "/", "roku:ecp")
                    DebugLog.add("TV BUSCAR: contestó $ip:${RokuEcp.PORT} (ROKU-34d, sonda directa)")
                }
                DebugLog.add("ROKU-34d: sonda directa al puerto ${RokuEcp.PORT} en $pre2.x: ${hallados.size} Roku nuevos")
            }
        } catch (e: Exception) { DebugLog.err("ROKU-34d", e) }
        // Nombres: una descarga por TV, todas a la vez
        val list = ArrayList(hits.values)
        val names = arrayOfNulls<String>(list.size)
        val infos = arrayOfNulls<String>(list.size)   // [TV-MEMORIA-1] fabricante y modelo
        val udns = arrayOfNulls<String>(list.size)    // [TV-MEMORIA-1] identificador único de la TV
        val threads = ArrayList<Thread>()
        for (i in list.indices) {
            val h = list[i]
            val t = Thread {
                val xml = fetchDescription("http://${h.ip}:${h.port}${h.path}")
                names[i] = if (xml != null) friendlyOf(xml) else null
                if (xml != null) {
                    infos[i] = TvMemoria.infoOf(xml)
                    udns[i] = TvMemoria.udnOf(xml)
                }
            }
            t.isDaemon = true
            t.start()
            threads.add(t)
        }
        for (t in threads) { try { t.join(3500L) } catch (e: InterruptedException) { } }
        val out = ArrayList<Tv>()
        for (i in list.indices) {
            val h = list[i]
            out.add(Tv(limpiaNombre(names[i] ?: rokuNom[h.ip] ?: h.ip), h.ip, h.port, h.path))   // [ROKU-34d] el nombre de la sonda sirve si la ficha no se leyó
        }
        // [TV-MEMORIA-1] guardar lo que contestó y sumar las TVs guardadas que no contestaron al SSDP pero siguen en la red
        try {
            val mc = MediaServer.appContext()
            if (mc != null) {
                for (i in list.indices) {
                    val h = list[i]
                    TvMemoria.remember(mc, h.ip, h.port, h.path, limpiaNombre(names[i] ?: rokuNom[h.ip] ?: ""), infos[i] ?: "", udns[i] ?: "", "búsqueda")
                }
                val vistas = HashSet<String>()
                for (t in out) vistas.add(t.ip)
                out.addAll(TvMemoria.revive(mc, vistas))
            }
        } catch (e: Exception) { DebugLog.err("TV MEMORIA", e) }
        DebugLog.add("TV BUSCAR: $replies respuestas, ${out.size} equipos" + (if (noLoc > 0) ", $noLoc sin dirección usable" else "") +
            (if (out.isNotEmpty()) ": " + out.joinToString(", ") { it.name + " " + it.ip } else ""))
        return out
    }

    /** [ROKU-34d] Pregunta directo al puerto 8060 de las 254 IP de la red (hasta 48 a la vez, tope de unos 4 s) y devuelve
     *  ip → nombre de cada Roku que contesta a «device-info». Salta la IP del teléfono y las que el SSDP ya trajo. */
    private fun sondearRokus(prefix: String, myIp: String?, yaVistos: Set<String>): Map<String, String> {
        val out = java.util.concurrent.ConcurrentHashMap<String, String>()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(48) { r -> Thread(r).also { it.isDaemon = true } }
        try {
            for (i in 1..254) {
                val ip = "$prefix.$i"
                if (ip == myIp || yaVistos.contains(ip)) continue
                pool.execute {
                    try {
                        val s = java.net.Socket()
                        try { s.connect(InetSocketAddress(ip, RokuEcp.PORT), 700) } finally { try { s.close() } catch (e: Exception) { } }
                        val inf = RokuEcp.info(ip)
                        if (inf != null) out[ip] = inf.nombre.ifEmpty { ip }
                    } catch (e: Exception) { }
                }
            }
        } finally {
            pool.shutdown()
            try { pool.awaitTermination(4000, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { }
            pool.shutdownNow()
        }
        return HashMap(out)
    }

    private fun fetchDescription(descUrl: String): String? {
        return try {
            val conn = URL(descUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            val xml = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            xml
        } catch (e: Exception) {
            null
        }
    }

    /** [ROKU-34d2] El Roku manda su nombre con entidades XML («40&quot; Hisense Roku TV»): se convierten a texto normal. */
    private fun limpiaNombre(s: String): String =
        s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    internal fun friendlyOf(xml: String): String? =
        Regex("<friendlyName>\\s*([^<]*?)\\s*</friendlyName>", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }

    /** Lee la descripción UPnP del TV y saca el controlURL de AVTransport.
     *  Si falla, se queda con la ruta por defecto. */
    private fun fetchControlPath(descUrl: String) {
        try {
            val xml = fetchDescription(descUrl) ?: return
            friendlyOf(xml)?.let { tvName = it }
            val m = Pattern.compile(
                "<service>(?:(?!</service>).)*?AVTransport(?:(?!</service>).)*?<controlURL>\\s*([^<\\s]+)\\s*</controlURL>",
                Pattern.DOTALL
            ).matcher(xml)
            if (m.find()) {
                var path = m.group(1) ?: return
                if (path.startsWith("http://")) path = path.substringAfter("://").substringAfter("/").let { "/$it" }
                if (!path.startsWith("/")) path = "/$path"
                controlPath = path
            }
            val r = Pattern.compile(
                "<service>(?:(?!</service>).)*?RenderingControl(?:(?!</service>).)*?<controlURL>\\s*([^<\\s]+)\\s*</controlURL>",
                Pattern.DOTALL
            ).matcher(xml)
            if (r.find()) {
                var rp = r.group(1) ?: return
                if (rp.startsWith("http://")) rp = rp.substringAfter("://").substringAfter("/").let { "/$it" }
                if (!rp.startsWith("/")) rp = "/$rp"
                renderPath = rp
            }
            // [COMPAT-TV-1] ruta de ConnectionManager y diagnóstico de esta TV
            val cmm = Pattern.compile(
                "<service>(?:(?!</service>).)*?ConnectionManager(?:(?!</service>).)*?<controlURL>\\s*([^<\\s]+)\\s*</controlURL>",
                Pattern.DOTALL
            ).matcher(xml)
            if (cmm.find()) {
                var cp = cmm.group(1) ?: ""
                if (cp.startsWith("http://")) cp = cp.substringAfter("://").substringAfter("/").let { "/$it" }
                if (cp.isNotEmpty() && !cp.startsWith("/")) cp = "/$cp"
                if (cp.isNotEmpty()) connPath = cp
            }
            diagnoseTv(xml)
        } catch (e: Exception) { DebugLog.err("TV leer-descripcion", e) }
    }

    /** [COMPAT-TV-1] Anota en el /log qué TV es, si está en la misma red que el teléfono y qué formatos dice aceptar.
     *  Una sola vez por TV y por sesión. Solo lee; no cambia nada de lo que se manda. */
    private fun diagnoseTv(xml: String) {
        val ip = tvIp ?: return
        if (diagIp == ip) return
        diagIp = ip
        fun f(t: String): String =
            Regex("<$t>\\s*([^<]*?)\\s*</$t>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1) ?: "?"
        DebugLog.add("TV INFO: nombre='${f("friendlyName")}' fabricante='${f("manufacturer")}' modelo='${f("modelName")}' numero='${f("modelNumber")}' ip=$ip:$tvPort")
        val phoneIp = try { CastvNet.localIpAddress(ip) } catch (e: Exception) { null }
        val same24 = phoneIp != null && phoneIp.substringBeforeLast('.') == ip.substringBeforeLast('.')
        DebugLog.add("TV RED: telefono=${phoneIp ?: "?"} TV=$ip misma red /24=${if (phoneIp == null) "?" else if (same24) "si" else "NO"}")
        val cp = connPath
        if (cp == null) {
            DebugLog.add("TV FORMATOS: la TV no publica ConnectionManager")
            return
        }
        Thread {
            try {
                val body = cmCall("GetProtocolInfo", "", cp)
                if (body == null) {
                    DebugLog.add("TV FORMATOS: GetProtocolInfo sin respuesta")
                    return@Thread
                }
                val entries = (tag(body, "Sink") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (entries.isEmpty()) {
                    DebugLog.add("TV FORMATOS: la TV no informó formatos (Sink vacío)")
                    return@Thread
                }
                val mimes = LinkedHashSet<String>()
                val profiles = LinkedHashSet<String>()
                for (e in entries) {
                    val parts = e.split(':')
                    if (parts.size >= 3) mimes.add(parts[2].lowercase())
                    Regex("DLNA\\.ORG_PN=([^;:,]+)").find(e)?.let { profiles.add(it.groupValues[1]) }
                }
                DebugLog.add("TV FORMATOS: ${entries.size} entradas; tipos: ${mimes.joinToString(", ").take(600)}")
                if (profiles.isNotEmpty()) DebugLog.add("TV PERFILES DLNA: ${profiles.joinToString(", ").take(600)}")
                val ts = mimes.any { it.contains("mp2t") || it.contains("mpeg-tts") }
                val hls = mimes.any { it.contains("mpegurl") }
                val mp4 = mimes.any { it.contains("mp4") }
                DebugLog.add("TV ACEPTA: ts=${if (ts) "si" else "NO"} hls=${if (hls) "si" else "NO"} mp4=${if (mp4) "si" else "NO"}")
            } catch (e: Exception) {
                DebugLog.add("TV FORMATOS EXCEPCION ${e.javaClass.simpleName}: ${e.message}")
            }
        }.apply { isDaemon = true }.start()
    }

    /** [COMPAT-TV-1] Llamada SOAP a ConnectionManager (solo para el diagnóstico). */
    private fun cmCall(action: String, inner: String, path: String): String? {
        val ip = tvIp ?: return null
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="urn:schemas-upnp-org:service:ConnectionManager:1">$inner</u:$action></s:Body>
</s:Envelope>"""
        return try {
            val conn = URL("http://$ip:$tvPort$path").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPAction", "\"urn:schemas-upnp-org:service:ConnectionManager:1#$action\"")
            conn.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) {
                DebugLog.add("TV FORMATOS: $action -> HTTP ${conn.responseCode}")
                conn.disconnect()
                null
            } else {
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                body
            }
        } catch (e: Exception) {
            DebugLog.add("TV FORMATOS: $action EXCEPCION ${e.javaClass.simpleName}: ${e.message}")
            null
        }
    }

    /** [COMPAT-TV-1] Tras mandar un canal o enlace, mira 12 s qué dice la TV (estado y error) y lo anota solo cuando cambia. */
    private fun watchAfterPlay() {
        val gen = ++watchGen
        Thread {
            var last = ""
            for (t in 1..12) {
                try { Thread.sleep(1000) } catch (e: InterruptedException) { return@Thread }
                if (gen != watchGen) return@Thread
                val body = soapCall("GetTransportInfo", "<InstanceID>0</InstanceID>")
                val st = if (body == null) "sin respuesta" else
                    (tag(body, "CurrentTransportState") ?: "?") + " / " + (tag(body, "CurrentTransportStatus") ?: "?")
                if (st != last) {
                    last = st
                    DebugLog.add("TV ESTADO t+${t}s: $st")
                }
            }
        }.apply { isDaemon = true }.start()
    }

    internal fun xmlEscape(t: String): String =
        t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

    private fun sendSoap(action: String, innerXml: String): Boolean {
        val ip = tvIp ?: return false
        return sendSoapA(ip, tvPort, controlPath, action, innerXml)
    }

    /** [TRASPASO-TV-1] Igual que [sendSoap] pero a una TV concreta (la vieja, ya sin ser la elegida). Mismo envelope, mismo registro en el /log. */
    private fun sendSoapA(ip: String, port: Int, path: String, action: String, innerXml: String): Boolean {
        val url = URL("http://$ip:$port$path")
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body>
<u:$action xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
$innerXml
</u:$action>
</s:Body>
</s:Envelope>"""
        return try {
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPAction", "\"urn:schemas-upnp-org:service:AVTransport:1#$action\"")
            val os: OutputStream = conn.outputStream
            os.write(envelope.toByteArray(Charsets.UTF_8))
            os.flush()
            os.close()
            val code = conn.responseCode
            if (code == 200) {
                DebugLog.add("SOAP $action -> 200 OK")
            } else {
                val err = try { conn.errorStream?.bufferedReader()?.readText() } catch (e: Exception) { null }
                DebugLog.add("SOAP $action -> HTTP $code ${err?.replace(Regex("\\s+"), " ")?.take(400) ?: ""}")
            }
            conn.disconnect()
            code == 200
        } catch (e: Exception) {
            DebugLog.add("SOAP $action EXCEPCION ${e.javaClass.simpleName}: ${e.message}")
            false
        }
    }

    /** Hace una llamada SOAP y devuelve el cuerpo de la respuesta (o null si falla). */
    private fun soapCall(action: String, innerXml: String): String? {
        val ip = tvIp ?: return null
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">$innerXml</u:$action></s:Body>
</s:Envelope>"""
        return try {
            val conn = URL("http://$ip:$tvPort$controlPath").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPAction", "\"urn:schemas-upnp-org:service:AVTransport:1#$action\"")
            conn.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) {
                conn.disconnect()
                null
            } else {
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                body
            }
        } catch (e: Exception) {
            null
        }
    }

    internal fun tag(body: String, name: String): String? =
        Regex("<$name>([^<]*)</$name>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)

    /** PLAYING, PAUSED, STOPPED (incluye NO_MEDIA_PRESENT) o UNKNOWN. */
    fun getTransportState(): String {
        if (esCast) return CastTv.estado()   // [TV-UNIVERSAL-2]
        if (esWeb) return WebPlayer.estado()   // [TV-UNIVERSAL-4]
        if (esRoku) {   // [ROKU-34b]
            val p = RokuEcp.reproductor(tvIp ?: return "UNKNOWN") ?: return "UNKNOWN"
            return when (p.estado) {
                "play", "buffer", "startup" -> "PLAYING"
                "pause" -> "PAUSED"
                "close", "none", "stop" -> "STOPPED"
                else -> "UNKNOWN"
            }
        }
        val body = soapCall("GetTransportInfo", "<InstanceID>0</InstanceID>") ?: return "UNKNOWN"
        return when (tag(body, "CurrentTransportState")?.uppercase()) {
            "PLAYING" -> "PLAYING"
            "PAUSED_PLAYBACK" -> "PAUSED"
            "STOPPED", "NO_MEDIA_PRESENT" -> "STOPPED"
            else -> "UNKNOWN"
        }
    }

    internal fun parseTime(t: String?): Int {
        if (t == null) return -1
        val parts = t.trim().substringBefore('.').split(":")
        if (parts.size != 3) return -1
        val h = parts[0].toIntOrNull() ?: return -1
        val m = parts[1].toIntOrNull() ?: return -1
        val sec = parts[2].toIntOrNull() ?: return -1
        return h * 3600 + m * 60 + sec
    }

    private var lastPosRaw: String? = null

    /** Devuelve (posición, duración) en segundos, o null si el TV no responde. */
    fun getPositionInfo(): Pair<Int, Int>? {
        if (esCast) return CastTv.posicion()   // [TV-UNIVERSAL-2]
        if (esWeb) return WebPlayer.posicion()   // [TV-UNIVERSAL-4]
        if (esRoku) {   // [ROKU-34b]
            val p = RokuEcp.reproductor(tvIp ?: return null) ?: return null
            return Pair((p.posMs / 1000).toInt(), (p.durMs / 1000).toInt())
        }
        val body = soapCall("GetPositionInfo", "<InstanceID>0</InstanceID>") ?: return null
        val pos = parseTime(tag(body, "RelTime"))
        val dur = parseTime(tag(body, "TrackDuration"))
        // PROG-1c (diagnóstico): dato crudo de duración, solo cuando cambia
        val rawDur = tag(body, "TrackDuration")
        val rawMeta = tag(body, "TrackMetaData")?.take(200)
        val rawKey = "$rawDur|$rawMeta"
        if (rawKey != lastPosRaw) {
            lastPosRaw = rawKey
            val extra = if (rawDur == null) " cuerpo='${body.replace(Regex("\\s+"), " ").take(300)}'" else ""
            DebugLog.add("POS crudo: dur='$rawDur' meta='$rawMeta'$extra")
        }
        return Pair(maxOf(pos, 0), maxOf(dur, 0))
    }

    /** Salta a un segundo concreto de la pista (si el TV lo soporta). */
    fun seek(seconds: Int): Boolean {
        if (esCast) return CastTv.saltar(seconds)   // [TV-UNIVERSAL-2]
        if (esWeb) return WebPlayer.saltar(seconds)   // [TV-UNIVERSAL-4]
        if (esRoku) {   // [ROKU-34b] ECP no tiene «ir a un punto»
            DebugLog.add("ROKU-34: saltar a un punto no existe en el Roku")
            return false
        }
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val target = String.format("%d:%02d:%02d", h, m, s)
        return sendSoap("Seek", "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$target</Target>")
    }

    /** [TV-DIAG-1 C] Manda [mediaUrl] a la TV. Sin [receta]: usa la guardada para esta TV (si hay) o la normal de siempre.
     *  Si la TV RECHAZA el envío y NO es de perfil «clásico» (la Hisense verificada no cambia nunca), prueba hasta 3 recetas
     *  más; si una arranca (PLAYING en 6 s) la guarda para esa TV. No reintenta si la TV no responde ni cuando solo tarda en arrancar. */
    fun setUriAndPlay(mediaUrl: String, title: String, mime: String, isMusic: Boolean, receta: TvReceta.Receta? = null): Boolean {
        Retroceso.enviado(mediaUrl, title, mime)   // [PAUSA-VIVO-40b]
        Anuncio.alEnviar(mediaUrl)   // [ANUNCIO-TV-1a] cualquier otro envío cancela el «quitar solo» del anuncio
        // [ENCENDER-TV-1] si la TV está apagada y hay camino para encenderla, se espera a que encienda (cancelable); las pruebas de receta no esperan. Si no enciende, el envío falla como siempre
        val ok = try {
            if (receta == null && !TvEncender.antesDeEnviar()) false else enviarAlTv(mediaUrl, title, mime, isMusic, receta)   // [TRASPASO-TV-1] el minuto de arranque vale para un solo envío
        } finally { inicioSeg = 0 }
        // [GRAFICAS-38b] «Envíos a la TV» de Tu resumen: se suma aquí, en el momento de enviar (todo envío pasa por esta función, R15).
        // No cuenta las pruebas de receta (Doctor de TV) ni las fotos (una presentación mandaría decenas); en incógnito Store no suma.
        if (ok && receta == null && !mime.startsWith("image/")) Store.countSend()
        if (ok && isMusic) ultimaMusica = mediaUrl   // [CUARTOS-1]
        return ok
    }

    /** [CUARTOS-1] Última música aceptada por la TV elegida: es lo que se copia a los parlantes. */
    @Volatile var ultimaMusica: String? = null

    /** [CUARTOS-1] Ruta de control de un equipo DLNA, o null si no reproduce por AVTransport. */
    fun rutaDe(tv: Tv): String? {
        val xml = try { fetchDescription("http://${tv.ip}:${tv.port}${tv.path}") } catch (e: Exception) { null } ?: return null
        val m = Pattern.compile("<service>(?:(?!</service>).)*?AVTransport(?:(?!</service>).)*?<controlURL>\\s*([^<\\s]+)\\s*</controlURL>", Pattern.DOTALL).matcher(xml)
        if (!m.find()) return null
        var p = m.group(1) ?: return null
        if (p.startsWith("http://")) p = "/" + p.substringAfter("://").substringAfter("/")
        return if (p.startsWith("/")) p else "/$p"
    }

    /** [CUARTOS-1] Toca [url] en un parlante sin cambiar la TV elegida. */
    fun parlanteTocar(tv: Tv, ruta: String, url: String): Boolean {
        MediaServer.appContext()?.let { NetGuard.noteTv(it, tv.ip) }   // R15: antes de darle la dirección
        val u = url.replace("&", "&amp;").replace("<", "&lt;")
        return sendSoapA(tv.ip, tv.port, ruta, "SetAVTransportURI", "<InstanceID>0</InstanceID><CurrentURI>$u</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>") &&
            sendSoapA(tv.ip, tv.port, ruta, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    }

    fun parlanteSaltar(tv: Tv, ruta: String, seg: Int): Boolean = sendSoapA(tv.ip, tv.port, ruta, "Seek",
        "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>%d:%02d:%02d</Target>".format(seg / 3600, seg / 60 % 60, seg % 60))

    fun parlanteParar(tv: Tv, ruta: String): Boolean = sendSoapA(tv.ip, tv.port, ruta, "Stop", "<InstanceID>0</InstanceID>")

    private fun enviarAlTv(mediaUrl: String, title: String, mime: String, isMusic: Boolean, receta: TvReceta.Receta?): Boolean {
        if (esRoku) return rokuEnviar(mediaUrl, title, mime, isMusic)   // [ROKU-34b]
        if (esWeb) return WebPlayer.enviar(mediaUrl, title, mime, isMusic)   // [TV-UNIVERSAL-4]
        if (esCast) return CastTv.enviar(tvName, mediaUrl, title, mime, isMusic, TvSubs.urlFor(mediaUrl)?.replace(".srt", ".vtt"), CastArt.urlFor(mediaUrl))   // [TV-UNIVERSAL-2] [TV-UNIVERSAL-2c] [TV-UNIVERSAL-2b] con subtítulo, si el video lo trae
        if (receta != null) return sendOnce(mediaUrl, title, mime, isMusic, receta)
        val ip = tvIp
        val ctx = MediaServer.appContext()
        val learned = if (ip != null) TvReceta.aprendida(ctx, ip) else null
        if (sendOnce(mediaUrl, title, mime, isMusic, learned)) return true
        if (ip == null || TvProfile.current().id == "clasico") return false
        if (!isReachable(1500)) return false
        var tried = 0
        for (r in TvReceta.LADDER) {
            if (r.id == "base" || r.id == learned?.id) continue
            if (r.alt && r.mimeFor(mime) == mime) continue
            if (tried >= 3) break
            tried++
            DebugLog.add("TV RECETA: la TV rechazó el envío; reintento con «${r.id}» (${r.texto})")
            if (sendOnce(mediaUrl, title, mime, isMusic, r)) {
                var playing = false
                for (i in 1..6) {
                    try { Thread.sleep(1000) } catch (e: InterruptedException) { break }
                    if (getTransportState() == "PLAYING") { playing = true; break }
                }
                if (playing) TvReceta.guardar(ctx, ip, r.id)
                return true
            }
        }
        return false
    }

    /** [ROKU-34b] Envío a un Roku por «Play on Roku». Sin recetas ni DLNA; si no arranca se dice en el /log y se devuelve false. */
    private fun rokuEnviar(mediaUrl: String, title: String, mime: String, isMusic: Boolean): Boolean {
        val ip = tvIp ?: return false
        var receptor = RokuReceptor.estado(ip)   // [ROKU-RECEPTOR-3] con el receptor CASTV instalado se manda por él, no por «Play on Roku»
        // [ROKU-ERROR-FALSO-1] una lectura de apps que tarda (SIN_DATOS) no debe mandar por el camino equivocado y dar un error falso: se repite hasta 2 veces
        var intento = 0
        while (receptor == RokuReceptor.Estado.SIN_DATOS && intento < 2) {
            intento++
            try { Thread.sleep(700) } catch (e: InterruptedException) { break }
            receptor = RokuReceptor.estado(ip)
        }
        if (intento > 0) DebugLog.add("ROKU-ERROR-FALSO-1: el receptor tardó en contestar; $intento repetición(es) -> ${receptor.name}")
        if (receptor == RokuReceptor.Estado.INSTALADO) return rokuEnviarReceptor(ip, mediaUrl, title, mime, isMusic)
        DebugLog.add("ENVIANDO al Roku -> $mediaUrl ($mime)")
        if (mediaUrl.contains("/live/")) {   // [LIVE-FRESCO-1] igual que en DLNA: flujo nuevo en directo
            try {
                val tok = mediaUrl.substringAfter("/live/").substringBefore('?').substringBeforeLast('.')
                val real = String(android.util.Base64.decode(tok,
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)
                MediaServer.dropLive(real)
            } catch (e: Exception) { DebugLog.err("TV soltar-live", e) }
        }
        val ok = RokuEcp.reproducir(ip, mediaUrl, title, mime, isMusic)
        DebugLog.add("ROKU-ERROR-FALSO-1: envío por Play on Roku (" + (if (isMusic) "audio" else if (mediaUrl.contains("/live/")) "canal" else "video") + ") -> " +
            (if (ok) "dado por enviado, sin aviso de error" else "fallo real (código ${RokuEcp.ultimoCodigo}), se avisa"))
        val enVivoOEnlace = mediaUrl.contains("/live/") || mediaUrl.contains("/relay/")   // [ROKU-AVISO-LIVE-1]
        if (!ok && RokuEcp.ultimoCodigo == 404 && enVivoOEnlace) {
            // [ROKU-AVISO-LIVE-1] un canal en vivo o un enlace de internet no se pueden dar por la biblioteca (Roku Media Player): se dice claro y no se abre nada
            DebugLog.add("ROKU-AVISO-LIVE-1: " + (if (mediaUrl.contains("/live/")) "canal en vivo" else "enlace de internet") + " no aceptado por Play on Roku (404); no se abre la biblioteca")
            avisoRoku("Este Roku no recibe canales en vivo ni enlaces de internet por este camino." +
                (if (receptor == RokuReceptor.Estado.NO_INSTALADO) " Instala el receptor CASTV desde la ficha de tu Roku, en el barrido de red, y sí podrá." else ""))
        } else if (!ok && RokuEcp.ultimoCodigo == 404) {   // [ROKU-34f] «Play on Roku» no existe en este Roku: se abre la biblioteca
            val res = rokuBiblioteca(ip)
            val mc = MediaServer.appContext()
            var msg = "Este Roku no recibe enlaces. " + res.second
            if (receptor == RokuReceptor.Estado.NO_INSTALADO) {   // [ROKU-RECEPTOR-2] se ofrece, sin bloquear
                msg += " Puedes instalar el receptor CASTV desde la ficha de tu Roku, en el barrido de red."
            }
            if (mc != null) android.os.Handler(android.os.Looper.getMainLooper()).post {
                try { CastvToast.makeText(mc, msg, android.widget.Toast.LENGTH_LONG).show() } catch (e: Exception) { }
            }
        }
        return ok
    }

    /** [ROKU-RECEPTOR-3] Aviso en pantalla desde cualquier hilo (los envíos corren fuera del hilo principal). */
    private fun avisoRoku(msg: String) {
        val mc = MediaServer.appContext() ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try { CastvToast.makeText(mc, msg, android.widget.Toast.LENGTH_LONG).show() } catch (e: Exception) { }
        }
    }

    /** [ROKU-RECEPTOR-3] Envío al receptor CASTV instalado en el Roku: música, videos, fotos y enlaces compatibles.
     *  Los canales en vivo van como lista HLS por el relay (ROKU-RECEPTOR-4) y la pantalla duplicada como lista HLS en vivo de [MirrorHls] (ROKU-RECEPTOR-5). Devuelve true si el
     *  receptor quedó al frente y el Roku empezó a reproducir (o, tras 10 s, el receptor sigue abierto cargando). */
    private fun rokuEnviarReceptor(ip: String, mediaUrlIn: String, title: String, mime: String, isMusic: Boolean): Boolean {
        var mediaUrl = mediaUrlIn
        var tipo = RokuEcp.tipoReceptor(mime, isMusic)
        var formato = RokuEcp.formatoReceptor(mediaUrl, mime)
        if (mediaUrlIn.contains("/mirror/")) {   // [ROKU-RECEPTOR-5] pantalla duplicada: el Roku recibe una lista HLS en vivo, no el TS continuo
            val hls = RokuEcp.espejoAHls(mediaUrlIn)
            if (hls == null) {
                DebugLog.add("ROKU-RECEPTOR-5: dirección de pantalla duplicada no válida")
                avisoRoku("No se pudo preparar la pantalla para el Roku.")
                return false
            }
            mediaUrl = hls
            tipo = "live"
            formato = "hls"
            DebugLog.add("ROKU-RECEPTOR-5: pantalla duplicada -> lista HLS en vivo del teléfono")
        }
        if (mediaUrlIn.contains("/live/")) {   // [ROKU-RECEPTOR-4] canal en vivo: el Roku recibe la lista HLS del relay, no el TS continuo
            val rel = RokuEcp.liveARelay(mediaUrlIn)
            if (rel == null) {
                DebugLog.add("ROKU-RECEPTOR-4: dirección de canal en vivo no válida")
                avisoRoku("No se pudo preparar este canal para el Roku.")
                return false
            }
            mediaUrl = rel
            tipo = "live"
            formato = "hls"
            DebugLog.add("ROKU-RECEPTOR-4: canal en vivo -> lista HLS por el relay del teléfono")
        }
        DebugLog.add("ENVIANDO al receptor CASTV del Roku -> $mediaUrl ($mime)")
        val inicio = if (tipo == "video" || tipo == "audio") inicioSeg else 0   // [TRASPASO-TV-1] en vivo y fotos no tienen punto
        val r = RokuEcp.lanzarReceptor(ip, mediaUrl, tipo, title, formato, inicio)
        DebugLog.add("ROKU-RECEPTOR-3: envío tipo=$tipo formato=${formato.ifEmpty { "?" }}" + (if (inicio > 0) " desde ${inicio}s" else "") + " -> código ${r.code}")
        if (r.code !in 200..299) {
            avisoRoku("No se pudo abrir el receptor CASTV: " + RokuEcp.motivo(r) + ".")
            return false
        }
        RokuEcp.appEnviada = "dev"
        var ultimo = "?"
        for (i in 1..20) {
            try { Thread.sleep(500) } catch (e: InterruptedException) { return false }
            if (tipo == "photo") {
                if (RokuEcp.appActiva(ip) == "dev") { DebugLog.add("ROKU-RECEPTOR-3: foto enviada (receptor al frente) en ${i * 500} ms"); return true }
                continue
            }
            val p = RokuEcp.reproductor(ip) ?: continue
            ultimo = p.estado
            if (p.estado == "play" || p.estado == "buffer" || p.estado == "startup" || p.estado == "pause") {
                DebugLog.add("ROKU-RECEPTOR-3: arrancó (estado ${p.estado}) en ${i * 500} ms")
                return true
            }
        }
        // [ROKU-ERROR-FALSO-1] el Roku puede tardar o no contestar justo ahora: 8 s más con 3 miradas a la app al frente antes de decir que falló
        var activa: String? = RokuEcp.appActiva(ip)
        var extra = 0
        while (activa != "dev" && extra < 10) {
            extra++
            try { Thread.sleep(800) } catch (e: InterruptedException) { return false }
            val p = RokuEcp.reproductor(ip)
            if (p != null) {
                ultimo = p.estado
                if (p.estado == "play" || p.estado == "buffer" || p.estado == "startup" || p.estado == "pause") {
                    DebugLog.add("ROKU-ERROR-FALSO-1: el receptor arrancó tarde (estado ${p.estado}); no hay error")
                    return true
                }
            }
            if (extra % 3 == 0) activa = RokuEcp.appActiva(ip)
        }
        if (activa == "dev") {   // el receptor está abierto: puede seguir cargando (índice grande, red lenta) o haber mostrado su error
            DebugLog.add("ROKU-RECEPTOR-3: tras 10 s el receptor sigue abierto sin estado de reproducción (último $ultimo)")
            DebugLog.add("ROKU-ERROR-FALSO-1: no pude confirmar (receptor al frente, último estado $ultimo); se da por enviado y no se reenvía")
            avisoRoku("El Roku todavía no confirma. Si ya se ve en la TV, está bien. Si dice que no pudo reproducir el formato, prueba con otro video (H.264, hasta 60 fotogramas por segundo).")
            return true
        }
        DebugLog.add("ROKU-ERROR-FALSO-1: fallo real: el receptor no quedó al frente tras 18 s (último estado $ultimo)")
        DebugLog.add("ROKU-RECEPTOR-3: el receptor no quedó al frente (último estado $ultimo)")
        avisoRoku("El Roku no abrió el receptor CASTV. Revisa que el Roku esté encendido y el receptor instalado.")
        return false
    }

    /** [ROKU-34f] Abre Roku Media Player en el Roku y, si se abrió, enciende el servidor DLNA de CASTV si estaba apagado
     *  (apagado, CASTV no sale en la lista de servidores; se apaga solo a las 4 horas, como en Ajustes).
     *  Devuelve (¿se abrió?, texto para decirle a la persona). Solo anota el resultado en el /log. */
    fun rokuBiblioteca(ip: String): Pair<Boolean, String> {
        val r = RokuEcp.abrirBiblioteca(ip)
        val ok = r.code in 200..299
        DebugLog.add("ROKU-34f: abrir Roku Media Player -> código ${r.code}")
        if (!ok) return Pair(false, "No se pudo abrir Roku Media Player: " + RokuEcp.motivo(r) + ".")
        var dlna = ""
        try {
            val mc = MediaServer.appContext()
            if (mc != null) {
                val estabaOn = DlnaServer.isOn(mc)
                if (!estabaOn) {
                    DlnaServer.turnOn(mc)
                    DebugLog.add("ROKU-34f: servidor DLNA encendido para el Roku (se apaga solo a las 4 horas)")
                }
                val hasta = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(DlnaServer.untilMs(mc)))
                dlna = if (estabaOn) "El servidor DLNA de CASTV ya estaba encendido (hasta las $hasta)."
                    else "Quedó encendido el servidor DLNA de CASTV: se apaga solo a las 4 horas (hasta las $hasta)."
            }
        } catch (e: Exception) { DebugLog.err("ROKU-34f DLNA", e) }
        return Pair(true, ("Se abrió Roku Media Player: elige «CASTV» en la lista de servidores. " + dlna).trim())
    }

    private fun sendOnce(mediaUrl: String, title: String, mimeIn: String, isMusic: Boolean, r: TvReceta.Receta?): Boolean {
        val rec = r ?: TvReceta.BASE
        val mime = rec.mimeFor(mimeIn)
        DebugLog.add("ENVIANDO al TV $tvIp:$tvPort -> $mediaUrl ($mime)" + (if (rec.id != "base") " receta=${rec.id}" else ""))
        val upnpClass = if (mime.startsWith("image/")) "object.item.imageItem.photo"   // [FOTOS-TV-1a]
            else if (isMusic) "object.item.audioItem.musicTrack" else "object.item.videoItem"
        val op = if ((mediaUrl.contains("/live/") && TvProfile.current().liveAsStream) || (mediaUrl.contains("/mirror/") && TvProfile.current().liveAsStream)) "00" else "01"   // [COMPAT-TV-1c] flujo en vivo sin búsqueda; [ESPEJO-1] la pantalla duplicada también; [ESPEJO-2] la clásica (Hisense) lo pide como archivo, OP=01
        val protocolInfo = when (rec.proto) {   // [TV-DIAG-1 C] «full» = lo de siempre
            "simple" -> "http-get:*:$mime:*"
            "op00" -> "http-get:*:$mime:DLNA.ORG_OP=00;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
            else -> "http-get:*:$mime:DLNA.ORG_OP=$op;DLNA.ORG_CI=0;" +
                "DLNA.ORG_FLAGS=01700000000000000000000000000000"
        }
        // [TV-SUBS-1] solo si este video trae subtítulo; sin él el DIDL queda idéntico al de siempre
        val subUrl = if (!mime.startsWith("image/") && !isMusic) TvSubs.urlFor(mediaUrl) else null
        val subNs = if (subUrl != null) " xmlns:sec=\"http://www.sec.co.kr/\"" else ""
        val subXml = if (subUrl == null) "" else
            "<res protocolInfo=\"http-get:*:text/srt:*\">${xmlEscape(subUrl)}</res>" +
                "<sec:CaptionInfoEx sec:type=\"srt\">${xmlEscape(subUrl)}</sec:CaptionInfoEx>"
        // DIDL bien formado y escapado UNA sola vez al meterlo en el SOAP
        val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
                "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"$subNs>" +
                "<item id=\"1\" parentID=\"0\" restricted=\"1\">" +
                "<dc:title>${xmlEscape(title)}</dc:title>" +
                "<upnp:class>$upnpClass</upnp:class>" +
                "<res protocolInfo=\"${xmlEscape(protocolInfo)}\">${xmlEscape(mediaUrl)}</res>" +
                subXml +
                "</item></DIDL-Lite>"
        val diag = mediaUrl.contains("/live/") || mediaUrl.contains("/relay/") || mediaUrl.contains("/mirror/") || mediaUrl.contains("/foto/")   // [COMPAT-TV-1] canales y enlaces; [ESPEJO-1] pantalla; [FOTOS-TV-1a] fotos
        if (diag) DebugLog.add("TV protocolInfo enviado: $protocolInfo")
        if (subUrl != null) DebugLog.add("TV SUBS: se anuncia el subtítulo junto al video" + (if (rec.didl == "none") " (esta receta no manda metadatos: la TV no lo verá)" else ""))
        val inner = "<InstanceID>0</InstanceID>" +
                "<CurrentURI>${xmlEscape(mediaUrl)}</CurrentURI>" +
                "<CurrentURIMetaData>${if (rec.didl == "none") "" else xmlEscape(didl)}</CurrentURIMetaData>"

        // Stop previo: evita que el TV se quede con la URI/caché anterior
        sendSoap("Stop", "<InstanceID>0</InstanceID>")
        Thread.sleep(400)
        // [LIVE-FRESCO-1] canal en vivo: se cierra el flujo guardado para que la TV reciba uno nuevo en directo
        if (mediaUrl.contains("/live/")) {
            try {
                val tok = mediaUrl.substringAfter("/live/").substringBefore('?').substringBeforeLast('.')
                val real = String(android.util.Base64.decode(tok,
                    android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING), Charsets.UTF_8)
                MediaServer.dropLive(real)
            } catch (e: Exception) { DebugLog.err("TV soltar-live", e) }
        }
        val ok1 = sendSoap("SetAVTransportURI", inner)
        if (!ok1) {
            DebugLog.add("TV rechazó SetAVTransportURI (mime=$mime)")   // [COMPAT-TV-1]
            return false
        }
        Thread.sleep(rec.waitMs)   // [TV-DIAG-1 C] 800 ms en la receta normal
        val okPlay = sendSoap("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
        if (diag) {   // [COMPAT-TV-1]
            if (!okPlay) DebugLog.add("TV rechazó Play (mime=$mime)") else watchAfterPlay()
        }
        return okPlay
    }

    fun pause(): Boolean = if (esWeb) WebPlayer.pausar() else if (esCast) CastTv.pausar() else if (esRoku) rokuAlternar("play") else sendSoap("Pause", "<InstanceID>0</InstanceID>")
    fun play(): Boolean = if (esWeb) WebPlayer.seguir() else if (esCast) CastTv.seguir() else if (esRoku) rokuAlternar("pause") else sendSoap("Play", "<InstanceID>0</InstanceID><Speed>1</Speed>")
    fun stop(): Boolean = if (esWeb) WebPlayer.detener() else if (esCast) CastTv.detener() else if (esRoku) rokuDetener() else sendSoap("Stop", "<InstanceID>0</InstanceID>")

    /** [ROKU-34b] En el Roku la tecla «Play» alterna: solo se manda si el estado es [cuando] («play» para pausar, «pause» para seguir). */
    private fun rokuAlternar(cuando: String): Boolean {
        val ip = tvIp ?: return false
        val p = RokuEcp.reproductor(ip) ?: return false
        if (p.estado != cuando) return true
        return RokuEcp.tecla(ip, "Play").code in 200..299
    }

    /** [ROKU-34b] Vuelve al inicio del Roku, pero solo si lo que suena lo puso CASTV (así nunca saca a nadie de un Netflix). */
    private fun rokuDetener(): Boolean {
        val ip = tvIp ?: return false
        val p = RokuEcp.reproductor(ip) ?: return false
        if (p.estado == "close" || p.estado == "none" || p.estado == "?") return true
        if (RokuEcp.appEnviada.isEmpty() || p.app != RokuEcp.appEnviada) return true
        return RokuEcp.tecla(ip, "Home").code in 200..299
    }

    // ------------------------------------------------ Volumen (RenderingControl)

    private fun rcCall(action: String, inner: String): String? {
        val ip = tvIp ?: return null
        val path = renderPath ?: return null
        val envelope = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body><u:$action xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">$inner</u:$action></s:Body>
</s:Envelope>"""
        return try {
            val conn = URL("http://$ip:$tvPort$path").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            conn.setRequestProperty("SOAPAction", "\"urn:schemas-upnp-org:service:RenderingControl:1#$action\"")
            conn.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode != 200) {
                conn.disconnect()
                null
            } else {
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                body
            }
        } catch (e: Exception) {
            null
        }
    }

    /** [VOLUMEN-TV-1] Último volumen conocido del TV (-1 = ninguno). La TV da 0 en GetVolume hasta el primer SetVolume,
     *  por eso solo se anota un valor leído si es mayor que 0. */
    @Volatile var lastVol = -1

    fun getVolume(): Int? {
        if (esCast) {   // [TV-UNIVERSAL-2]
            val vc = CastTv.volumen()
            if (vc != null && vc > 0) lastVol = vc
            return vc
        }
        if (esWeb) {   // [TV-UNIVERSAL-4] el volumen del reproductor de la página
            val vw = WebPlayer.volumen()
            if (vw > 0) lastVol = vw
            return vw
        }
        if (esRoku) return null   // [ROKU-34b] el Roku no dice su volumen
        val body = rcCall("GetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel>") ?: return null
        val v = tag(body, "CurrentVolume")?.trim()?.toIntOrNull()
        if (v != null && v > 0) lastVol = v   // [VOLUMEN-TV-1]
        return v
    }

    fun setVolume(v: Int): Boolean {
        if (esCast) {   // [TV-UNIVERSAL-2]
            val okc = CastTv.setVolumen(v.coerceIn(0, 100))
            DebugLog.add("TV VOLUMEN set=${v.coerceIn(0, 100)} -> ${if (okc) "OK" else "FALLO"}")
            if (okc && v > 0) lastVol = v.coerceIn(0, 100)
            return okc
        }
        if (esWeb) {   // [TV-UNIVERSAL-4]
            WebPlayer.setVolumen(v)
            DebugLog.add("TV VOLUMEN set=${v.coerceIn(0, 100)} -> OK (reproductor web)")
            if (v > 0) lastVol = v.coerceIn(0, 100)
            return true
        }
        if (esRoku) {   // [ROKU-34b] ECP solo sube, baja o silencia; no hay volumen exacto
            DebugLog.add("ROKU-34: volumen exacto no existe en el Roku")
            return false
        }
        val ok = rcCall("SetVolume", "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>${v.coerceIn(0, 100)}</DesiredVolume>") != null
        DebugLog.add("TV VOLUMEN set=${v.coerceIn(0, 100)} -> ${if (ok) "OK" else "FALLO"}")   // [REMOTO-1b]
        if (ok && v > 0) lastVol = v.coerceIn(0, 100)   // [VOLUMEN-TV-1]
        return ok
    }

    fun setMute(mute: Boolean): Boolean =
        if (esWeb) WebPlayer.silenciar(mute) else   // [TV-UNIVERSAL-4]
        if (esCast) CastTv.silenciar(mute) else   // [TV-UNIVERSAL-2]
        if (esRoku) RokuEcp.tecla(tvIp ?: "", "VolumeMute").code in 200..299 else   // [ROKU-34b] la tecla alterna
        rcCall("SetMute", "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredMute>${if (mute) 1 else 0}</DesiredMute>") != null
}
