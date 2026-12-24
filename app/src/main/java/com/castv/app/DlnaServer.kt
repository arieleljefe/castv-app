package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.database.Cursor
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.MediaStore
import fi.iki.elonen.NanoHTTPD
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * [DLNA-1a] La biblioteca del teléfono, visible desde el menú de la propia TV («Compartir contenido»).
 * [DLNA-1b] Videos por carpeta y música por artista, álbum o todas las pistas, siempre por páginas.
 * [DLNA-1c] Miniaturas y carátulas en `/dlna/art/<v|a><id>.jpg` (las mismas de la app, con la carátula editada en CASTV).
 *
 * Qué hace: contesta a las búsquedas SSDP de la TV (puerto 1900), sirve la descripción del equipo y responde
 * a `Browse` de ContentDirectory. Los videos se bajan por `/video/<id>.<ext>` y la música por `/audio/<id>.<ext>` de `MediaServer`.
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
                else -> if (session.uri.startsWith("/dlna/art/")) art(ctx, session.uri.removePrefix("/dlna/art/"), remote) else notFound()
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

    private const val C_PLAIN = "object.container"
    private const val C_FOLDER = "object.container.storageFolder"
    private const val C_ARTIST = "object.container.person.musicArtist"
    private const val C_ALBUM = "object.container.album.musicAlbum"
    private const val UNKNOWN = "Desconocido"
    private const val FLAGS = "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"

    private fun container(id: String, parent: String, title: String, children: Int, klass: String, art: String = ""): String =
        "<container id=\"${esc(id)}\" parentID=\"${esc(parent)}\" restricted=\"1\" searchable=\"0\" childCount=\"$children\">" +
        "<dc:title>${esc(title)}</dc:title><upnp:class>$klass</upnp:class>$art</container>"

    /** [DLNA-1c] Enlace a la miniatura o carátula; [token] es «v<id>» (video) o «a<id>» (pista). Vacío = sin imagen. */
    private fun artTag(token: String, base: String): String =
        if (token.isEmpty()) "" else "<upnp:albumArtURI>$base/dlna/art/$token.jpg</upnp:albumArtURI>"

    private fun artV(l: List<Vid>): String = if (l.isEmpty()) "" else "v" + l[0].id

    private fun artT(l: List<Trk>): String = if (l.isEmpty()) "" else "a" + l[0].id

    private fun extOf(name: String, def: String): String =
        name.substringAfterLast('.', def).lowercase().let { if (it.length in 1..5 && it.all { c -> c in 'a'..'z' || c in '0'..'9' }) it else def }

    private fun item(v: Vid, parent: String, base: String): String {
        val ext = extOf(v.name, "mp4")
        val attrs = StringBuilder()
        if (v.size > 0L) attrs.append(" size=\"${v.size}\"")
        if (v.durMs > 0L) attrs.append(" duration=\"${fmtDur(v.durMs)}\"")
        if (v.w > 0 && v.h > 0) attrs.append(" resolution=\"${v.w}x${v.h}\"")
        return "<item id=\"v${v.id}\" parentID=\"${esc(parent)}\" restricted=\"1\">" +
            "<dc:title>${esc(v.title)}</dc:title><upnp:class>object.item.videoItem</upnp:class>${artTag("v" + v.id, base)}" +
            "<res protocolInfo=\"http-get:*:${v.mime}:$FLAGS\"$attrs>" +
            "$base/video/${v.id}.$ext</res></item>"
    }

    /** [DLNA-1b] Una pista de música; baja por `/audio/<id>.<ext>` de `MediaServer`. */
    private fun track(t: Trk, parent: String, base: String): String {
        val ext = extOf(t.name, "mp3")
        val attrs = if (t.durMs > 0L) " duration=\"${fmtDur(t.durMs)}\"" else ""
        val who = if (t.artist.isNotEmpty()) "<dc:creator>${esc(t.artist)}</dc:creator><upnp:artist>${esc(t.artist)}</upnp:artist>" else ""
        val alb = if (t.album.isNotEmpty()) "<upnp:album>${esc(t.album)}</upnp:album>" else ""
        return "<item id=\"a${t.id}\" parentID=\"${esc(parent)}\" restricted=\"1\">" +
            "<dc:title>${esc(t.title)}</dc:title>$who$alb<upnp:class>object.item.audioItem.musicTrack</upnp:class>${artTag("a" + t.id, base)}" +
            "<res protocolInfo=\"http-get:*:${t.mime}:$FLAGS\"$attrs>" +
            "$base/audio/${t.id}.$ext</res></item>"
    }

    private fun fmtDur(ms: Long): String {
        val t = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d.%03d", t / 3600, (t % 3600) / 60, t % 60, ms % 1000)
    }

    /** Un contenedor (carpeta, artista, álbum…) del árbol que ve la TV. */
    private class Node(val id: String, val parent: String, val title: String, val klass: String, val kids: Int, val art: String = "")

    private fun nodeXml(n: Node, base: String): String = container(n.id, n.parent, n.title, n.kids, n.klass, artTag(n.art, base))

    private fun folderLabel(f: String): String = f.replace("/", " › ")

    private fun artistLabel(a: String): String = if (a.isEmpty()) UNKNOWN else a

    private fun albumLabel(l: List<Trk>): String {
        val first = l[0]
        val name = if (first.album.isEmpty()) UNKNOWN else first.album
        return if (first.album.isNotEmpty() && first.artist.isNotEmpty()) name + " · " + first.artist else name
    }

    private fun videoRoot(lib: Lib): List<Any> {
        val out = ArrayList<Any>()
        out.add(Node("1r", "1", "Recientes", C_FOLDER, lib.vids.size, artV(lib.vids)))
        for (e in lib.vFolders.entries.sortedBy { folderLabel(it.key).lowercase() })
            out.add(Node("vf:" + e.key, "1", folderLabel(e.key), C_FOLDER, e.value.size, artV(e.value)))
        return out
    }

    private fun musicRoot(lib: Lib): List<Any> = listOf(
        Node("2a", "2", "Artistas", C_PLAIN, lib.byArtist.size),
        Node("2b", "2", "Álbumes", C_PLAIN, lib.byAlbum.size),
        Node("2c", "2", "Todas las pistas", C_PLAIN, lib.trks.size))

    /** El contenedor [id] y lo que lleva dentro, o null si no existe. Cada hijo es un [Node], un [Vid] o un [Trk]. */
    private fun describe(lib: Lib, id: String, rootName: String): Pair<Node, List<Any>>? {
        when {
            id == "0" -> {
                val k = listOf<Any>(
                    Node("1", "0", "Videos", C_FOLDER, videoRoot(lib).size),
                    Node("2", "0", "Música", C_PLAIN, 3))
                return Pair(Node("0", "-1", rootName, C_PLAIN, k.size), k)
            }
            id == "1" -> { val k = videoRoot(lib); return Pair(Node("1", "0", "Videos", C_FOLDER, k.size), k) }
            id == "1r" -> return Pair(Node("1r", "1", "Recientes", C_FOLDER, lib.vids.size, artV(lib.vids)), lib.vids)
            id.startsWith("vf:") -> {
                val f = id.substring(3)
                val l = lib.vFolders[f] ?: return null
                return Pair(Node(id, "1", folderLabel(f), C_FOLDER, l.size, artV(l)), l)
            }
            id == "2" -> { val k = musicRoot(lib); return Pair(Node("2", "0", "Música", C_PLAIN, k.size), k) }
            id == "2a" -> {
                val k = lib.byArtist.entries.sortedBy { artistLabel(it.key).lowercase() }
                    .map { Node("ar:" + it.key, "2a", artistLabel(it.key), C_ARTIST, it.value.size, artT(it.value)) }
                return Pair(Node("2a", "2", "Artistas", C_PLAIN, k.size), k)
            }
            id.startsWith("ar:") -> {
                val a = id.substring(3)
                val l = lib.byArtist[a] ?: return null
                return Pair(Node(id, "2a", artistLabel(a), C_ARTIST, l.size, artT(l)), l)
            }
            id == "2b" -> {
                val k = lib.byAlbum.entries.sortedBy { albumLabel(it.value).lowercase() }
                    .map { Node("al:" + it.key, "2b", albumLabel(it.value), C_ALBUM, it.value.size, artT(it.value)) }
                return Pair(Node("2b", "2", "Álbumes", C_PLAIN, k.size), k)
            }
            id.startsWith("al:") -> {
                val key = id.substring(3).toLongOrNull() ?: return null
                val l = lib.byAlbum[key] ?: return null
                return Pair(Node(id, "2b", albumLabel(l), C_ALBUM, l.size, artT(l)), l)
            }
            id == "2c" -> return Pair(Node("2c", "2", "Todas las pistas", C_PLAIN, lib.trks.size), lib.trks)
        }
        return null
    }

    private fun render(e: Any, parent: String, base: String): String = when (e) {
        is Node -> nodeXml(e, base)
        is Vid -> item(e, parent, base)
        is Trk -> track(e, parent, base)
        else -> ""
    }

    private fun browse(ctx: Context, body: String, remote: String): NanoHTTPD.Response {
        val id = tag(body, "ObjectID") ?: "0"
        val flag = tag(body, "BrowseFlag") ?: "BrowseDirectChildren"
        val start = (tag(body, "StartingIndex")?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val asked = tag(body, "RequestedCount")?.toIntOrNull() ?: 0
        val count = if (asked <= 0 || asked > MAX_PAGE) MAX_PAGE else asked
        val meta = flag == "BrowseMetadata"
        val lib = lib(ctx)
        val host = CastvNet.localIpAddress(remote) ?: return fault(501, "Action Failed")
        val base = "http://$host:${ServerPort.port}"

        val sb = StringBuilder(DIDL_OPEN)
        var returned = 0
        var total = 0
        val d = describe(lib, id, friendly())
        if (d != null) {
            val node = d.first
            val kids = d.second
            if (meta) {
                sb.append(nodeXml(node, base)); returned = 1; total = 1
            } else {
                total = kids.size
                var i = start
                while (i < kids.size && returned < count) { sb.append(render(kids[i], id, base)); returned++; i++ }
            }
        } else {
            val isV = id.length > 1 && id[0] == 'v' && id.substring(1).all { it.isDigit() }
            val isA = id.length > 1 && id[0] == 'a' && id.substring(1).all { it.isDigit() }
            if (!isV && !isA) return fault(701, "No such object")
            if (!meta) return fault(710, "No such container")
            val n = id.substring(1).toLongOrNull() ?: return fault(701, "No such object")
            val e: Any? = if (isV) lib.vids.firstOrNull { it.id == n } else lib.trks.firstOrNull { it.id == n }
            if (e == null) return fault(701, "No such object")
            sb.append(render(e, if (isV) "1r" else "2c", base)); returned = 1; total = 1
        }
        sb.append("</DIDL-Lite>")
        // R9: los identificadores de carpeta, artista o álbum llevan nombres; en el /log solo va su tipo
        val shown = if (id.contains(':')) id.substringBefore(':') + ":…" else id
        DebugLog.add("DLNA-1: $remote Browse $shown (${flag.removePrefix("Browse")}) desde $start, pidió $asked: entrega $returned de $total")
        return soap(CDS, "Browse",
            "<Result>${esc(sb.toString())}</Result><NumberReturned>$returned</NumberReturned>" +
            "<TotalMatches>$total</TotalMatches><UpdateID>${lib.ver}</UpdateID>")
    }

    // ---------------------------------------------------------------- [DLNA-1c] miniaturas y carátulas

    /**
     * `/dlna/art/v<id>.jpg` (miniatura de un video) o `/dlna/art/a<id>.jpg` (carátula de una pista). Solo sirve lo que está en la
     * biblioteca visible (las carpetas ocultas no entran) y usa `Thumbs`, la misma fuente de la app, que prefiere la carátula editada en CASTV.
     */
    private fun art(ctx: Context, name: String, remote: String): NanoHTTPD.Response {
        val notFound = { plain(NanoHTTPD.Response.Status.NOT_FOUND, "No encontrado") }
        val stem = name.removeSuffix(".jpg")
        if (stem.length < 2 || !stem.substring(1).all { it.isDigit() }) return notFound()
        val n = stem.substring(1).toLongOrNull() ?: return notFound()
        val lib = lib(ctx)
        val item: MediaItem = when (stem[0]) {
            'v' -> {
                val v = lib.vById[n] ?: return notFound()
                MediaItem(v.id, v.name, "${MediaStore.Video.Media.EXTERNAL_CONTENT_URI}/${v.id}", false, (v.durMs / 1000).toInt())
            }
            'a' -> {
                val t = lib.tById[n] ?: return notFound()
                MediaItem(t.id, t.name, "${MediaStore.Audio.Media.EXTERNAL_CONTENT_URI}/${t.id}", true, (t.durMs / 1000).toInt(),
                    folder = t.folder, albumId = t.albumId)
            }
            else -> return notFound()
        }
        once("art|$remote", "DLNA-1: $remote pide miniaturas y carátulas")
        if (Thumbs.isKnownMissing(item)) return notFound()
        var bmp: Bitmap? = Thumbs.cached(item)
        if (bmp == null) {
            val got = AtomicReference<Bitmap?>(null)
            val latch = java.util.concurrent.CountDownLatch(1)
            Thumbs.load(ctx, item) { b -> got.set(b); latch.countDown() }
            latch.await(6, TimeUnit.SECONDS)
            bmp = got.get()
        }
        if (bmp == null) return notFound()
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        val bytes = bos.toByteArray()
        val r = NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, "image/jpeg", ByteArrayInputStream(bytes), bytes.size.toLong())
        r.addHeader("Cache-Control", "max-age=3600")
        return r
    }

    // ---------------------------------------------------------------- la biblioteca (videos y música)

    private class Vid(val id: Long, val name: String, val title: String, val mime: String,
                      val size: Long, val durMs: Long, val w: Int, val h: Int, val folder: String)

    private class Trk(val id: Long, val name: String, val title: String, val artist: String, val album: String,
                      val albumId: Long, val mime: String, val durMs: Long, val folder: String)

    private class Lib(val vids: List<Vid>, val trks: List<Trk>, val ver: Int) {
        val vFolders: Map<String, List<Vid>> = vids.groupBy { it.folder }
        val byArtist: Map<String, List<Trk>> = trks.groupBy { it.artist }
        val byAlbum: Map<Long, List<Trk>> = trks.groupBy { it.albumId }
        val vById: Map<Long, Vid> = vids.associateBy { it.id }
        val tById: Map<Long, Trk> = trks.associateBy { it.id }
    }

    @Volatile private var cache: Lib? = null
    @Volatile private var cacheAt = 0L
    @Volatile private var cacheHidden: Set<String> = emptySet()

    private fun normFolder(s: String): String = s.trim().trim('/').lowercase()

    internal fun hiddenSet(ctx: Context): Set<String> {
        val raw = prefs(ctx).getStringSet("hidden_folders", emptySet()) ?: emptySet()
        val out = HashSet<String>()
        for (r in raw) { val n = normFolder(r); if (n.isNotEmpty()) out.add(n) }
        return out
    }

    /** Una carpeta cuenta como oculta si coincide por nombre o por ruta (entera, final o inicio). Ante la duda se esconde. */
    internal fun isHidden(hidden: Set<String>, bucket: String, rel: String): Boolean {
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

    /** Misma forma que `MediaScanner.folderOf` (ruta sin barras sobrantes; «(raíz)» si está vacía): es lo que guarda `hidden_folders`. */
    private fun folderOf(raw: String): String {
        val dir = raw.replace("/storage/emulated/0/", "").replace("/sdcard/", "").trim('/')
        return if (dir.isEmpty()) "(raíz)" else dir
    }

    private fun str(c: Cursor, name: String): String {
        val i = c.getColumnIndex(name)
        return if (i >= 0 && !c.isNull(i)) (c.getString(i) ?: "") else ""
    }

    private fun lng(c: Cursor, name: String): Long {
        val i = c.getColumnIndex(name)
        return if (i >= 0 && !c.isNull(i)) c.getLong(i) else 0L
    }

    @Suppress("DEPRECATION")
    private fun loadVideos(ctx: Context, hidden: Set<String>): List<Vid> {
        val out = ArrayList<Vid>()
        try {
            val rel = Build.VERSION.SDK_INT >= 29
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
            cols.add(if (rel) "relative_path" else MediaStore.Video.Media.DATA)
            val c = ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols.toTypedArray(), null, null,
                MediaStore.Video.Media.DATE_ADDED + " DESC")
            if (c != null) {
                try {
                    while (c.moveToNext()) {
                        val id = lng(c, MediaStore.Video.Media._ID)
                        val name = str(c, MediaStore.Video.Media.DISPLAY_NAME)
                        val size = lng(c, MediaStore.Video.Media.SIZE)
                        if (id <= 0L || name.isEmpty() || size <= 0L) continue
                        val raw = if (rel) str(c, "relative_path") else str(c, MediaStore.Video.Media.DATA).substringBeforeLast('/', "")
                        val folder = folderOf(raw)
                        if (isHidden(hidden, str(c, MediaStore.Video.Media.BUCKET_DISPLAY_NAME), folder)) continue
                        var title = str(c, MediaStore.Video.Media.TITLE)
                        if (title.isBlank()) title = name.substringBeforeLast('.')
                        var mime = str(c, MediaStore.Video.Media.MIME_TYPE)
                        if (!mime.startsWith("video/") || mime.any { it == ' ' || it == '"' || it == ';' || it == ':' }) mime = "video/mp4"
                        out.add(Vid(id, name, title, mime, size, lng(c, MediaStore.Video.Media.DURATION),
                            lng(c, MediaStore.Video.Media.WIDTH).toInt(), lng(c, MediaStore.Video.Media.HEIGHT).toInt(), folder))
                    }
                } finally { c.close() }
            }
        } catch (e: Exception) {
            DebugLog.err("DLNA-1 lista de videos", e)
        }
        return out
    }

    /** [DLNA-1b] La música sale de `MediaScanner.scanMusic` (la misma lista de la app) y respeta los títulos editados en CASTV. */
    private fun loadTracks(ctx: Context, hidden: Set<String>): List<Trk> {
        val out = ArrayList<Trk>()
        try {
            for (m0 in MediaScanner.scanMusic(ctx)) {
                if (m0.id <= 0L || m0.name.isEmpty()) continue
                if (isHidden(hidden, "", m0.folder)) continue
                val m = try { Store.applyTag(m0) } catch (_: Throwable) { m0 }
                val title = if (m.title.isNotBlank()) m.title else m0.name.substringBeforeLast('.')
                out.add(Trk(m0.id, m0.name, title, m.artist, m.album, m0.albumId,
                    MediaScanner.mimeFor(m0.name, true), m0.durationSec * 1000L, m0.folder))
            }
        } catch (e: Exception) {
            DebugLog.err("DLNA-1 lista de música", e)
        }
        out.sortBy { it.title.lowercase() }
        return out
    }

    @Synchronized
    private fun lib(ctx: Context): Lib {
        val hidden = hiddenSet(ctx)
        val now = System.currentTimeMillis()
        val cur = cache
        if (cur != null && now - cacheAt < CACHE_MS && hidden == cacheHidden) return cur
        val vids = loadVideos(ctx, hidden)
        val trks = loadTracks(ctx, hidden)
        var h = 17L
        for (v in vids) h = h * 31 + v.id
        for (t in trks) h = h * 31 + t.id + 1
        val ver = ((h and 0x7fffffffL).toInt()).coerceAtLeast(1)
        val l = Lib(vids, trks, ver)
        cache = l
        cacheHidden = hidden
        cacheAt = now
        return l
    }

    private fun currentVersion(ctx: Context): Int = lib(ctx).ver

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
        "http-get:*:video/webm:*,http-get:*:video/3gpp:*,http-get:*:video/x-ms-wmv:*," +
        "http-get:*:audio/mpeg:*,http-get:*:audio/mp4:*,http-get:*:audio/aac:*,http-get:*:audio/wav:*," +
        "http-get:*:audio/flac:*,http-get:*:audio/ogg:*"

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
