package com.castv.app

import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * [CAMARAS-PTZ-1] Mover una cámara (arriba, abajo, izquierda, derecha y zoom) por ONVIF, el protocolo que usan las cámaras
 * Yoosee con «Activar conexión» y otras marcas. Todo por HTTP en la misma Wi-Fi, con el mismo usuario y clave de la cámara.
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

        /** (código HTTP, cuerpo); código 0 si no contestó. Solo http, 3 s para conectar y 4 s para leer. */
        private fun post(url: String, xml: String): Pair<Int, String> {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 3_000
                c.readTimeout = 4_000
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8")
                c.outputStream.use { it.write(xml.toByteArray(Charsets.UTF_8)) }
                val code = c.responseCode
                val ins = if (code in 200..299) c.inputStream else c.errorStream
                val body = ins?.use { s ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 512 * 1024) break }
                    String(out.toByteArray(), Charsets.UTF_8)
                } ?: ""
                return Pair(code, body)
            } finally {
                c.disconnect()
            }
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
