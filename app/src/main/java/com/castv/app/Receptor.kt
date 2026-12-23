package com.castv.app

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import fi.iki.elonen.NanoHTTPD
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import kotlin.concurrent.thread

/**
 * [RECEPTOR-52] CASTV como receptor DLNA (MediaRenderer): se anuncia en la red y atiende las órdenes. Solo vive mientras
 * la pantalla «Recibir en este teléfono» está abierta. Solo contesta a direcciones de la red local.
 */
class Receptor(private val ctx: Context, private val manos: Manos) : NanoHTTPD(0) {

    /** Lo que hace la pantalla. Se llama desde hilos del servidor. */
    interface Manos {
        fun cargar(url: String, datos: String, de: String)
        fun orden(accion: String, ms: Int, de: String)
        fun estado(): String
        fun posicion(): Pair<Int, Int>   // milisegundos: actual y duración
        fun url(): String
        fun volumen(nuevo: Int?): Int
    }

    @Volatile private var vivo = false
    private val id: String by lazy {
        val sp = ctx.getSharedPreferences("castv_receptor", Context.MODE_PRIVATE)
        sp.getString("uuid", null) ?: UUID.randomUUID().toString().also { sp.edit().putString("uuid", it).apply() }
    }
    private val tipo = "urn:schemas-upnp-org:device:MediaRenderer:1"
    private fun servicio(n: String) = "urn:schemas-upnp-org:service:$n:1"

    fun encender() {
        start()
        vivo = true
        thread { anunciar() }
    }

    fun apagar() {
        vivo = false
        stop()
    }

    private fun identidades(): List<Pair<String, String>> {
        val u = "uuid:$id"
        return listOf("upnp:rootdevice" to "$u::upnp:rootdevice", u to u, tipo to "$u::$tipo") +
            ReceptorLogica.servicios.keys.map { servicio(it) to "$u::" + servicio(it) }
    }

    private fun anunciar() {
        var candado: WifiManager.MulticastLock? = null
        var s: MulticastSocket? = null
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            candado = wm.createMulticastLock("castv:receptor").apply { setReferenceCounted(false); acquire() }
            s = MulticastSocket(null as SocketAddress?)
            s.reuseAddress = true
            s.bind(InetSocketAddress(1900))
            val grupo = InetAddress.getByName("239.255.255.250")
            @Suppress("DEPRECATION") s.joinGroup(grupo)
            s.soTimeout = 2000
            val ip = CastvNet.localIpAddress(null)   // la del Wi-Fi, no la de los datos móviles
            var proximo = 0L
            val buf = ByteArray(2048)
            while (vivo) {
                if (System.currentTimeMillis() >= proximo) {
                    avisar(s, grupo, ip, true)
                    proximo = System.currentTimeMillis() + 60_000
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    contestar(s, p)
                } catch (e: SocketTimeoutException) { }
            }
            avisar(s, grupo, ip, false)
        } catch (e: Exception) {
            DebugLog.err("RECEPTOR-52 anuncio", e)
        } finally {
            try { s?.close() } catch (e: Exception) { }
            try { candado?.release() } catch (e: Exception) { }
        }
    }

    private fun enviar(s: MulticastSocket, a: InetAddress, puerto: Int, texto: String) {
        val b = texto.toByteArray(Charsets.ISO_8859_1)
        try { s.send(DatagramPacket(b, b.size, a, puerto)) } catch (e: Exception) { }
    }

    private fun avisar(s: MulticastSocket, grupo: InetAddress, ip: String?, alta: Boolean) {
        if (ip == null) return
        for ((nt, usn) in identidades()) {
            val extra = if (alta) "CACHE-CONTROL: max-age=1800\r\nLOCATION: http://$ip:$listeningPort/desc.xml\r\nSERVER: Android UPnP/1.0 CASTV\r\n" else ""
            enviar(s, grupo, 1900, "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n${extra}NT: $nt\r\nNTS: ssdp:${if (alta) "alive" else "byebye"}\r\nUSN: $usn\r\n\r\n")
        }
    }

    private fun contestar(s: MulticastSocket, p: DatagramPacket) {
        val t = String(p.data, 0, p.length, Charsets.ISO_8859_1)
        if (!t.startsWith("M-SEARCH") || !local(p.address)) return
        val st = t.lineSequence().firstOrNull { it.startsWith("ST:", true) }?.substring(3)?.trim() ?: return
        val ip = CastvNet.localIpAddress(p.address.hostAddress ?: return) ?: return
        for ((nt, usn) in identidades()) if (st == "ssdp:all" || st == nt) {
            enviar(s, p.address, p.port, "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nEXT:\r\n" +
                "LOCATION: http://$ip:$listeningPort/desc.xml\r\nSERVER: Android UPnP/1.0 CASTV\r\nST: $nt\r\nUSN: $usn\r\n\r\n")
        }
    }

    private fun local(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress

    private fun xml(cuerpo: String, estado: Response.Status = Response.Status.OK): Response =
        newFixedLengthResponse(estado, "text/xml; charset=utf-8", cuerpo)

    private fun nada(estado: Response.Status): Response = newFixedLengthResponse(estado, "text/plain", "")

    private fun descripcion(): String {
        val lista = ReceptorLogica.servicios.keys.joinToString("") {
            "<service><serviceType>${servicio(it)}</serviceType><serviceId>urn:upnp-org:serviceId:$it</serviceId>" +
                "<SCPDURL>/$it.xml</SCPDURL><controlURL>/$it/control</controlURL><eventSubURL>/$it/event</eventSubURL></service>"
        }
        return "<?xml version=\"1.0\"?><root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>" +
            "<device><deviceType>$tipo</deviceType><friendlyName>CASTV receptor (${Build.MODEL})</friendlyName><manufacturer>CASTV</manufacturer>" +
            "<modelName>CASTV</modelName><UDN>uuid:$id</UDN><serviceList>$lista</serviceList></device></root>"
    }

    override fun serve(session: IHTTPSession): Response {
        val de = session.headers["remote-addr"] ?: ""
        val origen = try { InetAddress.getByName(de) } catch (e: Exception) { null }
        if (origen == null || !local(origen)) return nada(Response.Status.FORBIDDEN)
        val ruta = session.uri.removePrefix("/")
        if (ruta == "desc.xml") return xml(descripcion())
        if (ruta.removeSuffix(".xml") in ReceptorLogica.servicios) return xml(ReceptorLogica.scpd(ruta.removeSuffix(".xml")))
        if (session.method != Method.POST || !ruta.endsWith("/control")) return nada(Response.Status.NOT_FOUND)
        val largo = session.headers["content-length"]?.toIntOrNull() ?: 0
        if (largo !in 1..65536) return nada(Response.Status.BAD_REQUEST)
        return try {
            val partes = HashMap<String, String>()
            session.parseBody(partes)
            val accion = (session.headers["soapaction"] ?: "").trim('"').substringAfter('#')
            accionar(ruta.removeSuffix("/control"), accion, partes["postData"] ?: "", de)
        } catch (e: Exception) {
            DebugLog.err("RECEPTOR-52 orden", e)
            nada(Response.Status.INTERNAL_ERROR)
        }
    }

    private fun accionar(serv: String, accion: String, cuerpo: String, de: String): Response {
        if (ReceptorLogica.servicios[serv]?.any { it.startsWith("$accion ") } != true) return nada(Response.Status.INTERNAL_ERROR)
        val r = LinkedHashMap<String, String>()
        when (accion) {
            "SetAVTransportURI" -> {
                val url = ReceptorLogica.valor(cuerpo, "CurrentURI") ?: ""
                if (!ReceptorLogica.seguro(url)) return nada(Response.Status.INTERNAL_ERROR)
                manos.cargar(url, ReceptorLogica.valor(cuerpo, "CurrentURIMetaData") ?: "", de)
            }
            "Play", "Pause", "Stop" -> manos.orden(accion, 0, de)
            "Seek" -> ReceptorLogica.milis(ReceptorLogica.valor(cuerpo, "Target") ?: "")?.let { manos.orden(accion, it, de) }
            "GetTransportInfo" -> { r["CurrentTransportState"] = manos.estado(); r["CurrentTransportStatus"] = "OK"; r["CurrentSpeed"] = "1" }
            "GetPositionInfo" -> {
                val (pos, dur) = manos.posicion()
                r["Track"] = "1"; r["TrackDuration"] = ReceptorLogica.reloj(dur); r["TrackMetaData"] = ""
                r["TrackURI"] = manos.url(); r["RelTime"] = ReceptorLogica.reloj(pos); r["AbsTime"] = ReceptorLogica.reloj(pos)
                r["RelCount"] = "0"; r["AbsCount"] = "0"
            }
            "GetMediaInfo" -> { r["NrTracks"] = "1"; r["MediaDuration"] = ReceptorLogica.reloj(manos.posicion().second); r["CurrentURI"] = manos.url() }
            "GetVolume" -> r["CurrentVolume"] = manos.volumen(null).toString()
            "SetVolume" -> ReceptorLogica.valor(cuerpo, "DesiredVolume")?.toIntOrNull()?.let { manos.volumen(it.coerceIn(0, 100)) }
            "GetMute" -> r["CurrentMute"] = "0"
            "GetProtocolInfo" -> {
                r["Source"] = ""
                r["Sink"] = listOf("video/mp4", "video/x-matroska", "video/webm", "video/mp2t", "application/vnd.apple.mpegurl",
                    "audio/mpeg", "audio/mp4", "audio/flac", "audio/ogg", "audio/wav", "image/jpeg", "image/png")
                    .joinToString(",") { "http-get:*:$it:*" }
            }
            "GetCurrentConnectionIDs" -> r["ConnectionIDs"] = "0"
        }
        val campos = r.entries.joinToString("") { "<${it.key}>${escapar(it.value)}</${it.key}>" }
        return xml("<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:${accion}Response xmlns:u=\"${servicio(serv)}\">" +
            "$campos</u:${accion}Response></s:Body></s:Envelope>")
    }

    private fun escapar(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
