package com.castv.app

import android.content.Context
import android.database.Cursor
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.MediaStore
import fi.iki.elonen.NanoHTTPD
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * [DLNA-1a] La biblioteca de videos del teléfono, visible desde el menú de la propia TV («Compartir contenido»).
 *
 * Qué hace: contesta a las búsquedas SSDP de la TV (puerto 1900), sirve la descripción del equipo y responde
 * a `Browse` de ContentDirectory. Los videos se bajan por la ruta de siempre, `/video/<id>.<ext>` de `MediaServer`.
 *
 * Seguridad (PENDIENTES §1d):
 *  - Apagado por defecto. Se enciende en Ajustes › Red y se apaga solo a las 4 horas.
 *  - Solo contesta a las TV que Ariel ya eligió (la lista de [NetGuard]); a las demás ni las contesta, aunque RED-1 esté apagado.
 *  - Las carpetas ocultas (`hidden_folders`) no aparecen.
 *  - El /log anota cada acceso sin nombres de archivo (R9): solo direcciones, números e identificadores.
 *
 * R15: es el estándar UPnP/DLNA, sin valores fijos de ninguna marca.
 * Sin eventos (SUBSCRIBE): las TV vuelven a pedir la lista al entrar de nuevo.
 */
object DlnaServer {
    private const val PREF = "castv"
    private const val KEY_UNTIL = "dlna_until"
    private const val KEY_UUID = "dlna_uuid"
    private const val HOURS = 4
    private const val GROUP = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val MAX_PAGE = 500
    private const val CACHE_MS = 30_000L

    private const val DEV = "urn:schemas-upnp-org:device:MediaServer:1"
    private const val CDS = "urn:schemas-upnp-org:service:ContentDirectory:1"
    private const val CM = "urn:schemas-upnp-org:service:ConnectionManager:1"

    private val SERVER: String get() = "Android/${Build.VERSION.RELEASE} UPnP/1.0 CASTV/1.0"

    // ---------------------------------------------------------------- encendido y apagado

    private var gen = 0
    private var active = false
    @Volatile private var sock: MulticastSocket? = null
    private val logged = ConcurrentHashMap<String, Long>()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** Hora (en milisegundos) hasta la que queda encendido; 0 si está apagado. */
    fun untilMs(ctx: Context): Long = prefs(ctx).getLong(KEY_UNTIL, 0L)

    fun isOn(ctx: Context): Boolean = untilMs(ctx) > System.currentTimeMillis()

    fun turnOn(ctx: Context) {
        val app = ctx.applicationContext
        prefs(app).edit().putLong(KEY_UNTIL, System.currentTimeMillis() + HOURS * 3_600_000L).apply()
        start(app)
    }

    fun turnOff(ctx: Context) {
        prefs(ctx.applicationContext).edit().putLong(KEY_UNTIL, 0L).apply()
        stop()
    }

    /** Arranca el hilo que contesta a la TV, si está encendido y no hay ya uno. Lo llama también `CastvService` al abrirse. */
    @Synchronized
    fun start(ctx: Context) {
        val app = ctx.applicationContext
        if (active || !isOn(app)) return
        active = true
        val g = ++gen
        val t = Thread({ loop(app, g) }, "castv-dlna")
        t.isDaemon = true
        t.start()
    }

    @Synchronized
    fun stop() {
        gen++
        active = false
        try { sock?.close() } catch (_: Exception) { }
    }

    private fun gone(g: Int): Boolean = synchronized(this) { gen != g }

    private fun uuid(ctx: Context): String {
        val p = prefs(ctx)
        val saved = p.getString(KEY_UUID, null)
        if (!saved.isNullOrEmpty()) return saved
        val u = UUID.randomUUID().toString()
        p.edit().putString(KEY_UUID, u).apply()
        return u
    }

    private fun friendly(): String = "CASTV (" + Build.MODEL + ")"

    // ---------------------------------------------------------------- SSDP (UDP 1900)

    private fun loop(ctx: Context, g: Int) {
        var s: MulticastSocket? = null
        var lock: WifiManager.MulticastLock? = null
        try {
            try {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                lock = wm.createMulticastLock("castv:dlna").apply { setReferenceCounted(false); acquire() }
            } catch (e: Exception) { DebugLog.err("DLNA-1 candado multicast", e) }
            s = MulticastSocket(null as SocketAddress?)
            s.reuseAddress = true
            s.bind(InetSocketAddress(SSDP_PORT))
            s.soTimeout = 2000
            val joined = joinAll(s)
            sock = s
            val until = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(Date(untilMs(ctx)))
            DebugLog.add("DLNA-1: biblioteca visible para las TV elegidas hasta las $until (redes unidas: $joined)")
            announce(ctx, s, true)
            val buf = ByteArray(2048)
            while (!gone(g)) {
                if (!isOn(ctx)) {
                    DebugLog.add("DLNA-1: pasaron las 4 horas, se apaga solo")
                    break
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    handle(ctx, s, p)
                } catch (e: SocketTimeoutException) {
                    // nada que contestar: se vuelve a mirar si sigue encendido
                } catch (e: SocketException) {
                    if (gone(g)) break
                    throw e
                }
            }
        } catch (e: Exception) {
            DebugLog.err("DLNA-1 anuncio", e)
        } finally {
            try { if (s != null && !s.isClosed) announce(ctx, s, false) } catch (_: Exception) { }
            try { s?.close() } catch (_: Exception) { }
            try { if (lock != null && lock.isHeld) lock.release() } catch (_: Exception) { }
            synchronized(this) { if (gen == g) { active = false; sock = null } }
            DebugLog.add("DLNA-1: la biblioteca ya no se muestra")
        }
    }

    /** Se une al grupo multicast en cada red Wi-Fi o zona Wi-Fi activa (no en datos móviles ni VPN). */
    @Suppress("DEPRECATION")
    private fun joinAll(s: MulticastSocket): Int {
        var n = 0
        try {
            val group = InetSocketAddress(InetAddress.getByName(GROUP), SSDP_PORT)
            val en = NetworkInterface.getNetworkInterfaces()
            while (en != null && en.hasMoreElements()) {
                val ni = en.nextElement()
                try {
                    if (!ni.isUp || ni.isLoopback || !ni.supportsMulticast()) continue
                    val nm = ni.name.lowercase()
                    if (nm.startsWith("rmnet") || nm.startsWith("ccmni") || nm.startsWith("tun") || nm.startsWith("ppp")) continue
                    var v4 = false
                    val addrs = ni.inetAddresses
                    while (addrs.hasMoreElements()) { if (addrs.nextElement() is Inet4Address) v4 = true }
                    if (!v4) continue
                    s.joinGroup(group, ni)
                    n++
                } catch (_: Exception) { }
            }
        } catch (e: Exception) { DebugLog.err("DLNA-1 redes", e) }
        if (n == 0) {
            try { s.joinGroup(InetAddress.getByName(GROUP)); n++ } catch (e: Exception) { DebugLog.err("DLNA-1 grupo", e) }
        }
        return n
    }

    private fun header(text: String, name: String): String? {
        for (line in text.lineSequence()) {
            val i = line.indexOf(':')
            if (i > 0 && line.substring(0, i).trim().equals(name, ignoreCase = true)) return line.substring(i + 1).trim()
        }
        return null
    }

    /** Pares (ST, USN) con los que este equipo se presenta. */
    private fun identities(uuid: String): List<Pair<String, String>> {
        val u = "uuid:$uuid"
        return listOf(
            "upnp:rootdevice" to "$u::upnp:rootdevice",
            u to u,
            DEV to "$u::$DEV",
            CDS to "$u::$CDS",
            CM to "$u::$CM")
    }

    private fun httpDate(): String {
        val f = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("GMT")
        return f.format(Date())
    }

    private fun once(key: String, line: String) {
        val now = System.currentTimeMillis()
        val last = logged[key]
        if (last != null && now - last < 60_000L) return
        if (logged.size > 60) logged.clear()
        logged[key] = now
        DebugLog.add(line)
    }

    private fun handle(ctx: Context, s: MulticastSocket, p: DatagramPacket) {
        val text = String(p.data, 0, p.length, Charsets.ISO_8859_1)
        if (!text.startsWith("M-SEARCH", ignoreCase = true)) return
        val from = p.address?.hostAddress ?: return
        val st = (header(text, "ST") ?: return).trim().trim('"')
        if (!NetGuard.isKnownTv(ctx, from)) {
            if (from.isNotEmpty()) once("ign|$from", "DLNA-1: búsqueda de $from ignorada (no es una TV elegida)")
            return
        }
        val all = identities(uuid(ctx))
        val mine = if (st.equals("ssdp:all", ignoreCase = true)) all else all.filter { it.first.equals(st, ignoreCase = true) }
        if (mine.isEmpty()) {
            once("otra|$from|$st", "DLNA-1: la TV $from buscó «${st.take(70)}»; no es para este equipo")
            return
        }
        if (ServerState.error != null) return
        val ip = CastvNet.localIpAddress(from) ?: return
        val loc = "http://$ip:${ServerPort.port}/dlna/desc.xml"
        for ((reSt, usn) in mine) {
            val msg = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nDATE: ${httpDate()}\r\nEXT:\r\n" +
                "LOCATION: $loc\r\nSERVER: $SERVER\r\nST: $reSt\r\nUSN: $usn\r\n\r\n"
            val b = msg.toByteArray(Charsets.ISO_8859_1)
            s.send(DatagramPacket(b, b.size, p.address, p.port))
        }
        once("resp|$from|$st", "DLNA-1: la TV $from buscó «${st.take(70)}» y se le contestó (${mine.size})")
    }

    /** Aviso directo (sin multicast) a cada TV elegida: «aquí estoy» al encender y «me voy» al apagar. */
    private fun announce(ctx: Context, s: MulticastSocket, alive: Boolean) {
        try {
            val tvs = NetGuard.knownTvs(ctx)
            if (tvs.isEmpty()) return
            val ids = identities(uuid(ctx))
            for (tv in tvs) {
                try {
                    val addr = InetAddress.getByName(tv)
                    val ip = CastvNet.localIpAddress(tv) ?: continue
                    for ((nt, usn) in ids) {
                        val sb = StringBuilder("NOTIFY * HTTP/1.1\r\nHOST: $GROUP:$SSDP_PORT\r\n")
                        if (alive) {
                            sb.append("CACHE-CONTROL: max-age=1800\r\nLOCATION: http://$ip:${ServerPort.port}/dlna/desc.xml\r\n")
                            sb.append("NT: $nt\r\nNTS: ssdp:alive\r\nSERVER: $SERVER\r\nUSN: $usn\r\n\r\n")
                        } else {
                            sb.append("NT: $nt\r\nNTS: ssdp:byebye\r\nUSN: $usn\r\n\r\n")
                        }
                        val b = sb.toString().toByteArray(Charsets.ISO_8859_1)
                        s.send(DatagramPacket(b, b.size, addr, SSDP_PORT))
                    }
                } catch (_: Exception) { }
            }
        } catch (e: Exception) { DebugLog.err("DLNA-1 aviso", e) }
    }

    // ---------------------------------------------------------------- HTTP: /dlna/...

    private fun plain(status: NanoHTTPD.Response.Status, text: String): NanoHTTPD.Response =
        NanoHTTPD.newFixedLengthResponse(status, "text/plain; charset=utf-8", text)

    private fun xml(body: String): NanoHTTPD.Response {
        val r = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "text/xml; charset=utf-8", body)
        r.addHeader("SERVER", SERVER)
        r.addHeader("Cache-Control", "no-cache")
        return r
    }

    /** Llamado desde `MediaServer.serve` DESPUÉS de NetGuard. Cualquier cosa que no encaje: 404 sin pistas. */
    fun serve(ctx: Context, session: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val notFound = { plain(NanoHTTPD.Response.Status.NOT_FOUND, "No encontrado") }
        if (!isOn(ctx)) return notFound()
        val remote = session.headers["remote-addr"] ?: ""
        val local = remote.startsWith("127.") || remote == "::1" || remote == "0:0:0:0:0:0:0:1"
        if (!local && !NetGuard.isKnownTv(ctx, remote)) return notFound()
        return try {
            when (session.uri) {
                "/dlna/desc.xml" -> {
                    once("desc|$remote", "DLNA-1: $remote pidió la descripción del equipo")
                    xml(descXml(ctx))
                }
                "/dlna/cds.xml" -> xml(CDS_SCPD)
                "/dlna/cm.xml" -> xml(CM_SCPD)
                "/dlna/ctl/cds" -> control(ctx, session, true, remote)
                "/dlna/ctl/cm" -> control(ctx, session, false, remote)
                else -> notFound()
            }
        } catch (e: Exception) {
            DebugLog.err("DLNA-1 ${session.uri}", e)
            plain(NanoHTTPD.Response.Status.INTERNAL_ERROR, "Error")
        }
    }

    private fun descXml(ctx: Context): String =
        "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
        "<root xmlns=\"urn:schemas-upnp-org:device-1-0\" xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">" +
        "<specVersion><major>1</major><minor>0</minor></specVersion>" +
        "<device>" +
        "<deviceType>$DEV</deviceType>" +
        "<friendlyName>${esc(friendly())}</friendlyName>" +
        "<manufacturer>CASTV</manufacturer>" +
        "<modelName>CASTV</modelName>" +
        "<modelNumber>1</modelNumber>" +
        "<UDN>uuid:${uuid(ctx)}</UDN>" +
        "<dlna:X_DLNADOC>DMS-1.50</dlna:X_DLNADOC>" +
        "<serviceList>" +
        "<service><serviceType>$CDS</serviceType><serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>" +
        "<SCPDURL>/dlna/cds.xml</SCPDURL><controlURL>/dlna/ctl/cds</controlURL><eventSubURL>/dlna/evt/cds</eventSubURL></service>" +
        "<service><serviceType>$CM</serviceType><serviceId>urn:upnp-org:serviceId:ConnectionManager</serviceId>" +
        "<SCPDURL>/dlna/cm.xml</SCPDURL><controlURL>/dlna/ctl/cm</controlURL><eventSubURL>/dlna/evt/cm</eventSubURL></service>" +
        "</serviceList>" +
        "</device></root>"

    private fun soap(service: String, action: String, inner: String): NanoHTTPD.Response =
        xml("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><u:${action}Response xmlns:u=\"$service\">$inner</u:${action}Response></s:Body></s:Envelope>")

    private fun fault(code: Int, msg: String): NanoHTTPD.Response {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
            "<s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>" +
            "<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>$code</errorCode><errorDescription>${esc(msg)}</errorDescription></UPnPError>" +
            "</detail></s:Fault></s:Body></s:Envelope>"
        val r = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, "text/xml; charset=utf-8", body)
        r.addHeader("SERVER", SERVER)
        return r
    }

    private val knownActions = Regex("<(?:[A-Za-z0-9_]+:)?(Browse|GetSystemUpdateID|GetSearchCapabilities|GetSortCapabilities|" +
        "GetProtocolInfo|GetCurrentConnectionIDs|GetCurrentConnectionInfo)[\\s>/]")

    private fun control(ctx: Context, session: NanoHTTPD.IHTTPSession, cds: Boolean, remote: String): NanoHTTPD.Response {
        if (session.method != NanoHTTPD.Method.POST) return plain(NanoHTTPD.Response.Status.METHOD_NOT_ALLOWED, "Solo POST")
        val files = HashMap<String, String>()
        try {
            session.parseBody(files)
        } catch (e: Exception) {
            return plain(NanoHTTPD.Response.Status.BAD_REQUEST, "Mal pedido")
        }
        val body = files["postData"] ?: ""
        var action = (session.headers["soapaction"] ?: "").trim().trim('"').substringAfterLast('#', "")
        if (action.isEmpty()) action = knownActions.find(body)?.groupValues?.get(1) ?: ""
        if (cds) {
            return when (action) {
                "Browse" -> browse(ctx, body, remote)
                "GetSystemUpdateID" -> soap(CDS, action, "<Id>${currentVersion(ctx)}</Id>")
                "GetSearchCapabilities" -> soap(CDS, action, "<SearchCaps></SearchCaps>")
                "GetSortCapabilities" -> soap(CDS, action, "<SortCaps></SortCaps>")
                else -> fault(401, "Invalid Action")
            }
        }
        return when (action) {
            "GetProtocolInfo" -> soap(CM, action, "<Source>${esc(SOURCE_PROTOCOLS)}</Source><Sink></Sink>")
            "GetCurrentConnectionIDs" -> soap(CM, action, "<ConnectionIDs>0</ConnectionIDs>")
            "GetCurrentConnectionInfo" -> soap(CM, action,
                "<RcsID>-1</RcsID><AVTransportID>-1</AVTransportID><ProtocolInfo></ProtocolInfo>" +
                "<PeerConnectionManager></PeerConnectionManager><PeerConnectionID>-1</PeerConnectionID>" +
                "<Direction>Output</Direction><Status>OK</Status>")
            else -> fault(401, "Invalid Action")
        }
    }

    // ---------------------------------------------------------------- Browse

    private const val DIDL_OPEN = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
        "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" " +
        "xmlns:dlna=\"urn:schemas-dlna-org:metadata-1-0/\">"

    private fun container(id: String, parent: String, title: String, children: Int, klass: String): String =
        "<container id=\"$id\" parentID=\"$parent\" restricted=\"1\" searchable=\"0\" childCount=\"$children\">" +
        "<dc:title>${esc(title)}</dc:title><upnp:class>$klass</upnp:class></container>"

    private fun item(v: Vid, parent: String, base: String): String {
        val ext = v.name.substringAfterLast('.', "mp4").lowercase().let { if (it.length in 1..5 && it.all { c -> c in 'a'..'z' || c in '0'..'9' }) it else "mp4" }
        val attrs = StringBuilder()
        if (v.size > 0L) attrs.append(" size=\"${v.size}\"")
        if (v.durMs > 0L) attrs.append(" duration=\"${fmtDur(v.durMs)}\"")
        if (v.w > 0 && v.h > 0) attrs.append(" resolution=\"${v.w}x${v.h}\"")
        return "<item id=\"v${v.id}\" parentID=\"$parent\" restricted=\"1\">" +
            "<dc:title>${esc(v.title)}</dc:title><upnp:class>object.item.videoItem</upnp:class>" +
            "<res protocolInfo=\"http-get:*:${v.mime}:DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000\"$attrs>" +
            "$base/video/${v.id}.$ext</res></item>"
    }

    private fun fmtDur(ms: Long): String {
        val t = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d.%03d", t / 3600, (t % 3600) / 60, t % 60, ms % 1000)
    }

    private fun browse(ctx: Context, body: String, remote: String): NanoHTTPD.Response {
        val id = tag(body, "ObjectID") ?: "0"
        val flag = tag(body, "BrowseFlag") ?: "BrowseDirectChildren"
        val start = (tag(body, "StartingIndex")?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val asked = tag(body, "RequestedCount")?.toIntOrNull() ?: 0
        val count = if (asked <= 0 || asked > MAX_PAGE) MAX_PAGE else asked
        val meta = flag == "BrowseMetadata"
        val vids = videos(ctx)
        val host = CastvNet.localIpAddress(remote) ?: return fault(501, "Action Failed")
        val base = "http://$host:${ServerPort.port}"

        val sb = StringBuilder(DIDL_OPEN)
        var returned = 0
        var total = 0
        when {
            id == "0" && meta -> {
                sb.append(container("0", "-1", friendly(), 1, "object.container")); returned = 1; total = 1
            }
            id == "0" -> {
                total = 1
                if (start == 0) { sb.append(container("1", "0", "Videos", vids.size, "object.container.storageFolder")); returned = 1 }
            }
            id == "1" && meta -> {
                sb.append(container("1", "0", "Videos", vids.size, "object.container.storageFolder")); returned = 1; total = 1
            }
            id == "1" -> {
                total = vids.size
                var i = start
                while (i < vids.size && returned < count) { sb.append(item(vids[i], "1", base)); returned++; i++ }
            }
            id.startsWith("v") && meta -> {
                val n = id.substring(1).toLongOrNull()
                val v = if (n != null) vids.firstOrNull { it.id == n } else null
                if (v == null) return fault(701, "No such object")
                sb.append(item(v, "1", base)); returned = 1; total = 1
            }
            id.startsWith("v") -> return fault(710, "No such container")
            else -> return fault(701, "No such object")
        }
        sb.append("</DIDL-Lite>")
        DebugLog.add("DLNA-1: $remote Browse $id (${flag.removePrefix("Browse")}) desde $start, pidió $asked: entrega $returned de $total")
        return soap(CDS, "Browse",
            "<Result>${esc(sb.toString())}</Result><NumberReturned>$returned</NumberReturned>" +
            "<TotalMatches>$total</TotalMatches><UpdateID>${currentVersion(ctx)}</UpdateID>")
    }

    // ---------------------------------------------------------------- la lista de videos

    private class Vid(val id: Long, val name: String, val title: String, val mime: String,
                      val size: Long, val durMs: Long, val w: Int, val h: Int)

    @Volatile private var cache: List<Vid> = emptyList()
    @Volatile private var cacheAt = 0L
    @Volatile private var cacheHidden: Set<String> = emptySet()
    @Volatile private var cacheVer = 1

    private fun normFolder(s: String): String = s.trim().trim('/').lowercase()

    private fun hiddenSet(ctx: Context): Set<String> {
        val raw = prefs(ctx).getStringSet("hidden_folders", emptySet()) ?: emptySet()
        val out = HashSet<String>()
        for (r in raw) { val n = normFolder(r); if (n.isNotEmpty()) out.add(n) }
        return out
    }

    /** Una carpeta cuenta como oculta si coincide por nombre o por ruta (entera, final o inicio). Ante la duda se esconde. */
    private fun isHidden(hidden: Set<String>, bucket: String, rel: String): Boolean {
        if (hidden.isEmpty()) return false
        val b = normFolder(bucket)
        val r = normFolder(rel)
        for (e in hidden) {
            if (b.isNotEmpty() && e == b) return true
            if (r.isNotEmpty()) {
                if (e == r || r.endsWith("/$e") || r.startsWith("$e/") || r.contains("/$e/") || e.endsWith("/$r")) return true
            }
        }
        return false
    }

    private fun str(c: Cursor, name: String): String {
        val i = c.getColumnIndex(name)
        return if (i >= 0 && !c.isNull(i)) (c.getString(i) ?: "") else ""
    }

    private fun lng(c: Cursor, name: String): Long {
        val i = c.getColumnIndex(name)
        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
    }

    @Synchronized
    private fun videos(ctx: Context): List<Vid> {
        val hidden = hiddenSet(ctx)
        val now = System.currentTimeMillis()
        if (now - cacheAt < CACHE_MS && hidden == cacheHidden) return cache
        val out = ArrayList<Vid>()
        try {
            val cols = ArrayList<String>()
            cols.add(MediaStore.Video.Media._ID)
            cols.add(MediaStore.Video.Media.DISPLAY_NAME)
            cols.add(MediaStore.Video.Media.TITLE)
            cols.add(MediaStore.Video.Media.MIME_TYPE)
            cols.add(MediaStore.Video.Media.SIZE)
            cols.add(MediaStore.Video.Media.DURATION)
            cols.add(MediaStore.Video.Media.WIDTH)
            cols.add(MediaStore.Video.Media.HEIGHT)
            cols.add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= 29) cols.add("relative_path")
            val c = ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols.toTypedArray(), null, null,
                MediaStore.Video.Media.DATE_ADDED + " DESC")
            if (c != null) {
                try {
                    while (c.moveToNext()) {
                        val id = lng(c, MediaStore.Video.Media._ID)
                        val name = str(c, MediaStore.Video.Media.DISPLAY_NAME)
                        val size = lng(c, MediaStore.Video.Media.SIZE)
                        if (id <= 0L || name.isEmpty() || size <= 0L) continue
                        if (isHidden(hidden, str(c, MediaStore.Video.Media.BUCKET_DISPLAY_NAME), str(c, "relative_path"))) continue
                        var title = str(c, MediaStore.Video.Media.TITLE)
                        if (title.isBlank()) title = name.substringBeforeLast('.')
                        var mime = str(c, MediaStore.Video.Media.MIME_TYPE)
                        if (!mime.startsWith("video/") || mime.any { it == ' ' || it == '"' || it == ';' || it == ':' }) mime = "video/mp4"
                        out.add(Vid(id, name, title, mime, size, lng(c, MediaStore.Video.Media.DURATION),
                            lng(c, MediaStore.Video.Media.WIDTH).toInt(), lng(c, MediaStore.Video.Media.HEIGHT).toInt()))
                    }
                } finally { c.close() }
            }
        } catch (e: Exception) {
            DebugLog.err("DLNA-1 lista de videos", e)
        }
        var h = 17L
        for (v in out) h = h * 31 + v.id
        val ver = ((h and 0x7fffffffL).toInt()).coerceAtLeast(1)
        if (ver != cacheVer) cacheVer = ver
        cache = out
        cacheHidden = hidden
        cacheAt = now
        return out
    }

    private fun currentVersion(ctx: Context): Int {
        videos(ctx)
        return cacheVer
    }

    // ---------------------------------------------------------------- texto XML

    internal fun esc(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (ch in s) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch == '\'' -> sb.append("&apos;")
                ch.code < 0x20 && ch != '\t' && ch != '\n' && ch != '\r' -> { }
                ch == '\uFFFE' || ch == '\uFFFF' -> { }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun unesc(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    /** Contenido de un elemento del cuerpo SOAP, con o sin prefijo de espacio de nombres. */
    internal fun tag(body: String, name: String): String? {
        val re = Regex("<(?:[A-Za-z0-9_]+:)?" + name + "(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9_]+:)?" + name + ">", RegexOption.DOT_MATCHES_ALL)
        val m = re.find(body) ?: return null
        return unesc(m.groupValues[1].trim())
    }

    // ---------------------------------------------------------------- descripciones fijas (SCPD)

    private const val SOURCE_PROTOCOLS = "http-get:*:video/mp4:*,http-get:*:video/x-matroska:*,http-get:*:video/avi:*," +
        "http-get:*:video/x-msvideo:*,http-get:*:video/quicktime:*,http-get:*:video/mpeg:*,http-get:*:video/mp2t:*," +
        "http-get:*:video/webm:*,http-get:*:video/3gpp:*,http-get:*:video/x-ms-wmv:*"

    private const val CDS_SCPD = "<?xml version=\"1.0\"?>\n" +
        "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">" +
        "<specVersion><major>1</major><minor>0</minor></specVersion>" +
        "<actionList>" +
        "<action><name>GetSearchCapabilities</name><argumentList>" +
        "<argument><name>SearchCaps</name><direction>out</direction><relatedStateVariable>SearchCapabilities</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "<action><name>GetSortCapabilities</name><argumentList>" +
        "<argument><name>SortCaps</name><direction>out</direction><relatedStateVariable>SortCapabilities</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "<action><name>GetSystemUpdateID</name><argumentList>" +
        "<argument><name>Id</name><direction>out</direction><relatedStateVariable>SystemUpdateID</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "<action><name>Browse</name><argumentList>" +
        "<argument><name>ObjectID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument>" +
        "<argument><name>BrowseFlag</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_BrowseFlag</relatedStateVariable></argument>" +
        "<argument><name>Filter</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Filter</relatedStateVariable></argument>" +
        "<argument><name>StartingIndex</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Index</relatedStateVariable></argument>" +
        "<argument><name>RequestedCount</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>" +
        "<argument><name>SortCriteria</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SortCriteria</relatedStateVariable></argument>" +
        "<argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument>" +
        "<argument><name>NumberReturned</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>" +
        "<argument><name>TotalMatches</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Count</relatedStateVariable></argument>" +
        "<argument><name>UpdateID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_UpdateID</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "</actionList>" +
        "<serviceStateTable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ObjectID</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Result</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_BrowseFlag</name><dataType>string</dataType>" +
        "<allowedValueList><allowedValue>BrowseMetadata</allowedValue><allowedValue>BrowseDirectChildren</allowedValue></allowedValueList></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Filter</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_SortCriteria</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Index</name><dataType>ui4</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Count</name><dataType>ui4</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_UpdateID</name><dataType>ui4</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>SearchCapabilities</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>SortCapabilities</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>SystemUpdateID</name><dataType>ui4</dataType></stateVariable>" +
        "</serviceStateTable></scpd>"

    private const val CM_SCPD = "<?xml version=\"1.0\"?>\n" +
        "<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\">" +
        "<specVersion><major>1</major><minor>0</minor></specVersion>" +
        "<actionList>" +
        "<action><name>GetProtocolInfo</name><argumentList>" +
        "<argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument>" +
        "<argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "<action><name>GetCurrentConnectionIDs</name><argumentList>" +
        "<argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "<action><name>GetCurrentConnectionInfo</name><argumentList>" +
        "<argument><name>ConnectionID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>" +
        "<argument><name>RcsID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_RcsID</relatedStateVariable></argument>" +
        "<argument><name>AVTransportID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_AVTransportID</relatedStateVariable></argument>" +
        "<argument><name>ProtocolInfo</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ProtocolInfo</relatedStateVariable></argument>" +
        "<argument><name>PeerConnectionManager</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionManager</relatedStateVariable></argument>" +
        "<argument><name>PeerConnectionID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>" +
        "<argument><name>Direction</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Direction</relatedStateVariable></argument>" +
        "<argument><name>Status</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionStatus</relatedStateVariable></argument>" +
        "</argumentList></action>" +
        "</actionList>" +
        "<serviceStateTable>" +
        "<stateVariable sendEvents=\"no\"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ConnectionStatus</name><dataType>string</dataType>" +
        "<allowedValueList><allowedValue>OK</allowedValue><allowedValue>ContentFormatMismatch</allowedValue>" +
        "<allowedValue>InsufficientBandwidth</allowedValue><allowedValue>UnreliableChannel</allowedValue><allowedValue>Unknown</allowedValue></allowedValueList></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ConnectionManager</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_Direction</name><dataType>string</dataType>" +
        "<allowedValueList><allowedValue>Input</allowedValue><allowedValue>Output</allowedValue></allowedValueList></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ProtocolInfo</name><dataType>string</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_ConnectionID</name><dataType>i4</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_AVTransportID</name><dataType>i4</dataType></stateVariable>" +
        "<stateVariable sendEvents=\"no\"><name>A_ARG_TYPE_RcsID</name><dataType>i4</dataType></stateVariable>" +
        "</serviceStateTable></scpd>"
}
