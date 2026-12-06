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
            for (port in PORTS) {
                val base = "http://" + cam.ip + ":" + port
                val dev = "$base/onvif/device_service"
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
            log("ningún puerto ONVIF respondió (probé " + PORTS.joinToString(", ") + ")")
            return null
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
