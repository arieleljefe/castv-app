package com.castv.app

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [CAMARAS-PTZ-1] Mover una cámara (arriba, abajo, izquierda, derecha y zoom) por ONVIF, el protocolo que usan las cámaras
 * Yoosee con «Activar conexión» y otras marcas. Todo por HTTP (por Socket, CAMARAS-PTZ-2) en la misma Wi-Fi, con el mismo usuario y clave de la cámara.
 * Pasos: (1) buscar el puerto ONVIF (5000, 8899, 80, 8080, 2020, 8000); (2) leer la hora de la cámara (la firma depende de ella);
 * (3) pedir las direcciones de los servicios Media y PTZ; (4) tomar el primer perfil que tenga PTZ; (5) `ContinuousMove` y `Stop`.
 * Cada paso se anota en el `/log` («CAMARA PTZ: …») sin usuario ni clave, para poder ver por qué una cámara no se mueve.
 */
class Onvif private constructor(
    private val user: String,
    private val pass: String,
    private val ptzUrl: String,
    private val token: String,
    private val skew: Long
) {
    companion object {
        private val PORTS = intArrayOf(5000, 8899, 80, 8080, 2020, 8000)
        private const val NS_SOAP = "http://www.w3.org/2003/05/soap-envelope"

        private fun log(s: String) = DebugLog.add("CAMARA PTZ: " + DebugLog.redact(s))

        /** Busca el servicio PTZ de [cam]. Llamar fuera del hilo principal. Devuelve null si no se pudo (el motivo queda en el `/log`). */
        fun connect(cam: Cameras.Cam): Onvif? {
            val pass = CamVault.open(cam.pass)
            // [CAMARAS-DIAG-1] primero la dirección que la propia cámara anuncia (WS-Discovery), luego los puertos de siempre
            val cands = ArrayList<String>()
            for (x in discoverCached(cam.ip)) if (x !in cands) cands.add(x)
            for (pt in PORTS) { val d = "http://" + cam.ip + ":" + pt + "/onvif/device_service"; if (d !in cands) cands.add(d) }
            for (dev in cands) {
                val uri = try { java.net.URI(dev) } catch (e: Exception) { null }
                val port = uri?.port ?: 0
                val base = if (uri != null) uri.scheme + "://" + uri.host + (if (uri.port > 0) ":" + uri.port else "") else dev
                // 1) hora de la cámara (sin firma)
                val tRes = try { post(dev, envelope(null, "<tds:GetSystemDateAndTime xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\"/>")) } catch (e: Exception) { log("puerto $port: " + (e.message ?: e.javaClass.simpleName)); continue }
                if (tRes.first == 0) { log("puerto $port: sin respuesta"); continue }
                log("puerto $port: contesta (HTTP " + tRes.first + ")")
                val skew = cameraSkew(tRes.second)
                // 2) direcciones de los servicios
                val caps = try { post(dev, envelope(sec(cam.user, pass, skew), "<tds:GetCapabilities xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\"><tds:Category>All</tds:Category></tds:GetCapabilities>")) } catch (e: Exception) { log("GetCapabilities: " + e.message); continue }
                if (caps.first != 200) { log("GetCapabilities: HTTP " + caps.first + " " + fault(caps.second)); continue }
                val media = xaddr(caps.second, "Media") ?: "$base/onvif/media_service"
                val ptz = xaddr(caps.second, "PTZ")
                if (ptz == null) { log("la cámara no anuncia servicio PTZ (no se mueve)"); return null }
                log("servicios: media y PTZ encontrados")
                // 3) perfil con PTZ
                val prof = try { post(media, envelope(sec(cam.user, pass, skew), "<trt:GetProfiles xmlns:trt=\"http://www.onvif.org/ver10/media/wsdl\"/>")) } catch (e: Exception) { log("GetProfiles: " + e.message); continue }
                if (prof.first != 200) { log("GetProfiles: HTTP " + prof.first + " " + fault(prof.second)); continue }
                val token = profileToken(prof.second)
                if (token == null) { log("la cámara no tiene perfil con PTZ"); return null }
                log("perfil PTZ listo")
                return Onvif(cam.user, pass, ptz, token, skew)
            }
            if (diagDone.add(cam.ip)) diagnose(cam, pass, cands)
            log("ningún puerto ONVIF respondió (probé " + PORTS.joinToString(", ") + ")")
            return null
        }

        // ---------------------------------------------------------------- [CAMARAS-DIAG-1] diagnóstico

        private val diagDone: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
        private val discoCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

        private fun discoverCached(ip: String): List<String> = discoCache.getOrPut(ip) { discover(ip) }

        /** WS-Discovery directo a la cámara (UDP 3702): ella dice su dirección ONVIF y su modelo. Lo que anuncia queda en el `/log`. */
        private fun discover(ip: String): List<String> {
            val out = ArrayList<String>()
            try {
                val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><e:Envelope xmlns:e=\"http://www.w3.org/2003/05/soap-envelope\" " +
                    "xmlns:w=\"http://schemas.xmlsoap.org/ws/2004/08/addressing\" xmlns:d=\"http://schemas.xmlsoap.org/ws/2005/04/discovery\" " +
                    "xmlns:dn=\"http://www.onvif.org/ver10/network/wsdl\"><e:Header><w:MessageID>uuid:" + java.util.UUID.randomUUID() + "</w:MessageID>" +
                    "<w:To e:mustUnderstand=\"true\">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>" +
                    "<w:Action e:mustUnderstand=\"true\">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>" +
                    "<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"
                val sock = java.net.DatagramSocket()
                try {
                    sock.soTimeout = 2_500
                    val data = xml.toByteArray(Charsets.UTF_8)
                    sock.send(java.net.DatagramPacket(data, data.size, java.net.InetAddress.getByName(ip), 3702))
                    val buf = ByteArray(16 * 1024)
                    val t0 = System.currentTimeMillis()
                    var got = 0
                    while (got < 3 && System.currentTimeMillis() - t0 < 2_500) {
                        val p = java.net.DatagramPacket(buf, buf.size)
                        try { sock.receive(p) } catch (e: java.net.SocketTimeoutException) { break }
                        got++
                        val txt = String(p.data, 0, p.length, Charsets.UTF_8)
                        val xa = Regex("XAddrs>([^<]+)<").find(txt)?.groupValues?.get(1)?.trim() ?: ""
                        val sc = (Regex("Scopes>([^<]+)<").find(txt)?.groupValues?.get(1) ?: "").trim().replace(Regex("\\s+"), " ").take(300)
                        if (xa.isEmpty()) log("descubrimiento: respuesta sin XAddrs: " + txt.take(200).replace(Regex("[\\r\\n]+"), " "))
                        else log("descubrimiento: XAddrs=" + xa + (if (sc.isNotEmpty()) " · Scopes=" + sc else ""))
                        for (u in xa.split(Regex("\\s+"))) if (u.startsWith("http") && u !in out) out.add(u)
                    }
                    if (got == 0) log("descubrimiento: la cámara no contestó a WS-Discovery (UDP 3702)")
                } finally { sock.close() }
            } catch (e: Exception) { log("descubrimiento: " + (e.message ?: e.javaClass.simpleName)) }
            return out
        }

        /** Manda una petición HTTP tal cual y devuelve el principio de la respuesta (o por qué no hubo). */
        private fun probe(host: String, port: Int, req: String): String {
            val s = java.net.Socket()
            try {
                try { s.connect(java.net.InetSocketAddress(host, port), 3_000) } catch (e: Exception) { return "no conecta" }
                s.soTimeout = 4_000
                val os = s.getOutputStream()
                os.write(req.toByteArray(Charsets.UTF_8)); os.flush()
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(4096)
                val ins = s.getInputStream()
                try {
                    while (out.size() < 2048) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                } catch (e: java.net.SocketTimeoutException) { }
                if (out.size() == 0) return "cerró o no contestó"
                return String(out.toByteArray(), Charsets.ISO_8859_1).take(200).replace(Regex("[\\r\\n]+"), " | ").replace(Regex("[^\\x20-\\x7E]"), "?")
            } catch (e: Exception) {
                return e.message ?: e.javaClass.simpleName
            } finally {
                try { s.close() } catch (e: Exception) { }
            }
        }

        /** Una sola vez por cámara y por arranque de la app, cuando ningún puerto contestó: prueba formas distintas de pedir la hora y lo anota. */
        private fun diagnose(cam: Cameras.Cam, pass: String, cands: List<String>) {
            val ports = ArrayList<Int>()
            for (c in cands) { val pt = try { java.net.URI(c).port } catch (e: Exception) { 0 }; if (pt > 0 && pt !in ports && probe(cam.ip, pt, "GET / HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n") != "no conecta") ports.add(pt) }
            if (ports.isEmpty()) { log("diagnóstico: ningún puerto acepta conexión"); return }
            val act = "http://www.onvif.org/ver10/device/wsdl/GetSystemDateAndTime"
            val tds = "<tds:GetSystemDateAndTime xmlns:tds=\"http://www.onvif.org/ver10/device/wsdl\"/>"
            val s12 = envelope(null, tds)
            val s12sec = envelope(sec(cam.user, pass, 0L), tds)
            val s11 = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>$tds</s:Body></s:Envelope>"
            for (pt in ports) {
                val h = cam.ip + ":" + pt
                fun req(path: String, ctype: String, body: String, extra: String = ""): String {
                    val b = body.toByteArray(Charsets.UTF_8).size
                    return "POST " + path + " HTTP/1.1\r\nHost: " + h + "\r\nContent-Type: " + ctype + "\r\n" + extra + "Content-Length: " + b + "\r\nConnection: close\r\n\r\n" + body
                }
                val tests = linkedMapOf(
                    "GET /" to "GET / HTTP/1.1\r\nHost: $h\r\nConnection: close\r\n\r\n",
                    "GET /onvif/device_service" to "GET /onvif/device_service HTTP/1.1\r\nHost: $h\r\nConnection: close\r\n\r\n",
                    "SOAP 1.1 text/xml + SOAPAction" to req("/onvif/device_service", "text/xml; charset=utf-8", s11, "SOAPAction: \"" + act + "\"\r\n"),
                    "SOAP 1.2 con action en Content-Type" to req("/onvif/device_service", "application/soap+xml; charset=utf-8; action=\"" + act + "\"", s12),
                    "SOAP 1.2 con clave (WS-Security)" to req("/onvif/device_service", "application/soap+xml; charset=utf-8", s12sec),
                    "SOAP 1.2 en la ruta /" to req("/", "application/soap+xml; charset=utf-8", s12),
                    "SOAP 1.2 en /onvif/device_service/" to req("/onvif/device_service/", "application/soap+xml; charset=utf-8", s12)
                )
                for ((name, req) in tests) log("diagnóstico puerto " + pt + " [" + name + "]: " + probe(cam.ip, pt, req))
            }
        }

        // ---------------------------------------------------------------- XML y red

        private fun envelope(header: String?, body: String): String =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><s:Envelope xmlns:s=\"$NS_SOAP\">" +
                (if (header != null) "<s:Header>$header</s:Header>" else "") + "<s:Body>$body</s:Body></s:Envelope>"

        private fun sec(user: String, pass: String, skew: Long): String {
            val nonce = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("UTC")
            val created = fmt.format(Date(System.currentTimeMillis() + skew))
            val md = MessageDigest.getInstance("SHA-1")
            md.update(nonce); md.update(created.toByteArray(Charsets.UTF_8)); md.update(pass.toByteArray(Charsets.UTF_8))
            val digest = android.util.Base64.encodeToString(md.digest(), android.util.Base64.NO_WRAP)
            val n64 = android.util.Base64.encodeToString(nonce, android.util.Base64.NO_WRAP)
            return "<Security s:mustUnderstand=\"1\" xmlns=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd\">" +
                "<UsernameToken><Username>" + esc(user) + "</Username>" +
                "<Password Type=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest\">$digest</Password>" +
                "<Nonce EncodingType=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary\">$n64</Nonce>" +
                "<Created xmlns=\"http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd\">$created</Created>" +
                "</UsernameToken></Security>"
        }

        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        // [CAMARAS-PTZ-2] Las Yoosee cierran la conexión (`unexpected end of stream`) cuando la petición trae las cabeceras extra de
        // `HttpURLConnection`. Ahora el POST va por `Socket` con lo mínimo (Host, Content-Type, Content-Length, Connection: close) y,
        // si la cámara corta sin contestar, se prueba otro Content-Type. El que funcione se recuerda para las demás llamadas.
        private val CTYPES = arrayOf("application/soap+xml; charset=utf-8", "application/soap+xml", "text/xml; charset=utf-8")
        @Volatile private var ctIdx = 0

        /** (código HTTP, cuerpo). Lanza excepción si no conecta o la cámara no contesta. Solo http, 3 s para conectar y 4 s para leer. */
        private fun post(url: String, xml: String): Pair<Int, String> {
            val u = java.net.URI(url)
            val host = u.host ?: throw java.io.IOException("dirección mala")
            val port = if (u.port > 0) u.port else 80
            var path = u.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
            if (u.rawQuery != null) path += "?" + u.rawQuery
            var last: Exception? = null
            for (k in CTYPES.indices) {
                val i = (ctIdx + k) % CTYPES.size
                try {
                    val r = rawPost(host, port, path, xml, CTYPES[i])
                    if (i != ctIdx) { ctIdx = i; log("la cámara acepta Content-Type: " + CTYPES[i]) }
                    return r
                } catch (e: java.net.ConnectException) {
                    throw e
                } catch (e: Exception) {
                    last = e
                    log("variante " + (i + 1) + " (" + CTYPES[i].substringBefore(';') + "): " + (e.message ?: e.javaClass.simpleName))
                }
            }
            throw last ?: java.io.IOException("sin respuesta")
        }

        private fun rawPost(host: String, port: Int, path: String, xml: String, ctype: String): Pair<Int, String> {
            val body = xml.toByteArray(Charsets.UTF_8)
            val head = "POST " + path + " HTTP/1.1\r\nHost: " + host + ":" + port + "\r\nContent-Type: " + ctype +
                "\r\nContent-Length: " + body.size + "\r\nConnection: close\r\n\r\n"
            val s = java.net.Socket()
            try {
                try { s.connect(java.net.InetSocketAddress(host, port), 3_000) } catch (e: Exception) { throw java.net.ConnectException("Failed to connect to /" + host + ":" + port) }
                s.soTimeout = 4_000
                val os = s.getOutputStream()
                os.write(head.toByteArray(Charsets.ISO_8859_1)); os.write(body); os.flush()
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                val ins = s.getInputStream()
                try {
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > 512 * 1024 || complete(out.toByteArray())) break
                    }
                } catch (e: java.net.SocketTimeoutException) {
                    if (out.size() == 0) throw java.io.IOException("no contestó en 4 s")
                }
                val raw = out.toByteArray()
                if (raw.isEmpty()) throw java.io.IOException("cerró la conexión sin contestar")
                val he = headEnd(raw)
                val headTxt = String(raw, 0, if (he < 0) minOf(raw.size, 200) else he, Charsets.ISO_8859_1)
                val code = Regex("^HTTP/\\d\\.\\d\\s+(\\d{3})").find(headTxt)?.groupValues?.get(1)?.toIntOrNull()
                    ?: throw java.io.IOException("respuesta rara: " + headTxt.take(60).replace(Regex("[^\\x20-\\x7E]"), "?"))
                if (he < 0) return Pair(code, "")
                var bodyBytes = raw.copyOfRange(he + 4, raw.size)
                if (Regex("(?i)transfer-encoding:\\s*chunked").containsMatchIn(headTxt)) bodyBytes = dechunk(bodyBytes)
                return Pair(code, String(bodyBytes, Charsets.UTF_8))
            } finally {
                try { s.close() } catch (e: Exception) { }
            }
        }

        /** Posición de la línea en blanco que cierra las cabeceras, o −1. */
        private fun headEnd(b: ByteArray): Int {
            for (i in 0 until b.size - 3) if (b[i] == 13.toByte() && b[i + 1] == 10.toByte() && b[i + 2] == 13.toByte() && b[i + 3] == 10.toByte()) return i
            return -1
        }

        /** true cuando la respuesta ya llegó entera (por Content-Length o por el último trozo); si no se sabe, se espera al cierre. */
        private fun complete(b: ByteArray): Boolean {
            val he = headEnd(b)
            if (he < 0) return false
            val h = String(b, 0, he, Charsets.ISO_8859_1)
            val len = Regex("(?i)content-length:\\s*(\\d+)").find(h)?.groupValues?.get(1)?.toIntOrNull()
            if (len != null) return b.size - (he + 4) >= len
            if (Regex("(?i)transfer-encoding:\\s*chunked").containsMatchIn(h)) {
                val n = b.size
                return n >= 5 && b[n - 5] == '0'.code.toByte() && b[n - 4] == 13.toByte() && b[n - 3] == 10.toByte() && b[n - 2] == 13.toByte() && b[n - 1] == 10.toByte()
            }
            return false
        }

        private fun dechunk(b: ByteArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < b.size) {
                var j = i
                while (j + 1 < b.size && !(b[j] == 13.toByte() && b[j + 1] == 10.toByte())) j++
                if (j + 1 >= b.size) break
                val size = String(b, i, j - i, Charsets.ISO_8859_1).substringBefore(';').trim().toIntOrNull(16) ?: break
                if (size == 0) break
                val start = j + 2
                val end = minOf(start + size, b.size)
                out.write(b, start, end - start)
                i = end + 2
            }
            return out.toByteArray()
        }

        private fun fault(xml: String): String {
            val m = Regex("<[^>]*(?:Text|Reason|faultstring)[^>]*>([^<]{1,120})<").find(xml)
            return m?.groupValues?.get(1)?.trim() ?: ""
        }

        /** Diferencia (ms) entre la hora de la cámara (UTC) y la del teléfono; 0 si no se pudo leer. */
        private fun cameraSkew(xml: String): Long {
            try {
                val utc = Regex("UTCDateTime>(.*?)</[^>]*UTCDateTime", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: return 0L
                val v = IntArray(6)
                val tags = arrayOf("Year", "Month", "Day", "Hour", "Minute", "Second")
                for (i in tags.indices) {
                    v[i] = Regex("<[^>]*" + tags[i] + ">(\\d+)<").find(utc)?.groupValues?.get(1)?.toInt() ?: return 0L
                }
                val cal = java.util.Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                cal.set(v[0], v[1] - 1, v[2], v[3], v[4], v[5])
                cal.set(java.util.Calendar.MILLISECOND, 0)
                val d = cal.timeInMillis - System.currentTimeMillis()
                if (Math.abs(d) < 5_000) return 0L
                log("la hora de la cámara difiere " + (d / 1000) + " s: se ajusta la firma")
                return d
            } catch (e: Exception) { return 0L }
        }

        private fun xaddr(xml: String, section: String): String? {
            val blk = Regex("<[^>]*:?$section>(.*?)</[^>]*:?$section>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1) ?: return null
            val u = Regex("XAddr>\\s*(http[^<\\s]+)").find(blk)?.groupValues?.get(1) ?: return null
            return u.replace("&amp;", "&")
        }

        /** Primer perfil que trae configuración PTZ (o null si ninguno). */
        private fun profileToken(xml: String): String? {
            val starts = Regex("Profiles[^>]*token=\"([^\"]+)\"").findAll(xml).toList()
            for ((i, m) in starts.withIndex()) {
                val end = if (i + 1 < starts.size) starts[i + 1].range.first else xml.length
                if (xml.substring(m.range.first, end).contains("PTZConfiguration")) return m.groupValues[1]
            }
            return null
        }
    }

    private val ptzNs = "xmlns:tptz=\"http://www.onvif.org/ver20/ptz/wsdl\" xmlns:tt=\"http://www.onvif.org/ver10/schema\""

    /** Empieza a mover a la velocidad dada (de −1 a 1; pan: derecha +, tilt: arriba +, zoom: acercar +). Fuera del hilo principal. */
    fun move(pan: Float, tilt: Float, zoom: Float = 0f): Boolean {
        val vel = (if (pan != 0f || tilt != 0f) "<tt:PanTilt x=\"$pan\" y=\"$tilt\"/>" else "") +
            (if (zoom != 0f) "<tt:Zoom x=\"$zoom\"/>" else "")
        val body = "<tptz:ContinuousMove $ptzNs><tptz:ProfileToken>$token</tptz:ProfileToken><tptz:Velocity>$vel</tptz:Velocity></tptz:ContinuousMove>"
        return send(body, "mover")
    }

    fun stop(): Boolean =
        send("<tptz:Stop $ptzNs><tptz:ProfileToken>$token</tptz:ProfileToken><tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>true</tptz:Zoom></tptz:Stop>", "parar")

    private fun send(body: String, what: String): Boolean {
        return try {
            val r = post(ptzUrl, envelope(sec(user, pass, skew), body))
            if (r.first != 200) { log("$what: HTTP " + r.first + " " + fault(r.second)); false } else true
        } catch (e: Exception) {
            log("$what: " + (e.message ?: e.javaClass.simpleName)); false
        }
    }
}
