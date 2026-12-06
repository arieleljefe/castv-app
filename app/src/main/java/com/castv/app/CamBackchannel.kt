package com.castv.app

import android.util.Base64
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

/**
 * [CAMARAS-HABLAR-0] Diagnóstico: pregunta a la cámara por RTSP (solo DESCRIBE, no envía audio ni cambia nada) si ofrece
 * un canal de voz (backchannel ONVIF) y anota en el `/log` las líneas de la descripción. Sin usuario ni clave en el registro.
 * Bloquea: llamar desde un hilo aparte.
 */
object CamBackchannel {

    private class Reply(val code: Int, val auth: List<String>, val body: String)

    fun probe(c: Cameras.Cam) {
        val tag = "CAMARA VOZ " + c.ip + ": "
        try {
            Socket().use { s ->
                s.connect(InetSocketAddress(c.ip, c.port), 4000)
                s.soTimeout = 5000
                val input = BufferedInputStream(s.getInputStream())
                val url = Cameras.safeUrl(c)
                var seq = 1
                fun ask(auth: String?): Reply {
                    val q = StringBuilder()
                    q.append("DESCRIBE ").append(url).append(" RTSP/1.0\r\n")
                    q.append("CSeq: ").append(seq++).append("\r\n")
                    q.append("Accept: application/sdp\r\n")
                    q.append("Require: www.onvif.org/ver20/backchannel\r\n")
                    q.append("User-Agent: CASTV\r\n")
                    if (auth != null) q.append("Authorization: ").append(auth).append("\r\n")
                    q.append("\r\n")
                    s.getOutputStream().write(q.toString().toByteArray(Charsets.UTF_8))
                    s.getOutputStream().flush()
                    return read(input)
                }
                var r = ask(null)
                if (r.code == 401 && c.user.isNotEmpty()) {
                    val a = authorization(r.auth, c.user, CamVault.open(c.pass), url)
                    if (a != null) r = ask(a)
                }
                DebugLog.add(tag + "respuesta " + r.code)
                if (r.code != 200) return
                var voz = false
                for (line in r.body.lines().map { it.trim() }) {
                    if (line == "a=sendonly") voz = true
                    if (line.startsWith("m=") || line.startsWith("a=rtpmap") || line == "a=sendonly" || line == "a=recvonly" || line == "a=sendrecv") {
                        DebugLog.add(tag + line.take(120))
                    }
                }
                DebugLog.add(tag + if (voz) "ANUNCIA canal de voz" else "no anuncia canal de voz")
            }
        } catch (e: Exception) {
            DebugLog.add(tag + "no se pudo preguntar (" + e.javaClass.simpleName + ")")
        }
    }

    private fun line(input: InputStream): String {
        val b = StringBuilder()
        while (b.length < 2000) {
            val x = input.read()
            if (x < 0) { if (b.isEmpty()) throw java.io.EOFException(); break }
            if (x == '\n'.code) break
            if (x != '\r'.code) b.append(x.toChar())
        }
        return b.toString()
    }

    private fun read(input: InputStream): Reply {
        val code = line(input).split(' ').getOrNull(1)?.toIntOrNull() ?: 0
        val auth = ArrayList<String>()
        var length = 0
        for (i in 0 until 60) {
            val h = line(input)
            if (h.isEmpty()) break
            val name = h.substringBefore(':').trim().lowercase()
            val value = h.substringAfter(':').trim()
            if (name == "www-authenticate") auth.add(value)
            if (name == "content-length") length = value.toIntOrNull() ?: 0
        }
        val body = ByteArray(length.coerceIn(0, 16_384))
        var n = 0
        while (n < body.size) {
            val got = input.read(body, n, body.size - n)
            if (got < 0) break
            n += got
        }
        return Reply(code, auth, String(body, 0, n, Charsets.UTF_8))
    }

    private fun md5(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun authorization(offers: List<String>, user: String, pass: String, url: String): String? {
        val d = offers.firstOrNull { it.startsWith("Digest", true) }
        if (d != null) {
            fun v(k: String): String? = Regex("\\b$k=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)
            val realm = v("realm") ?: return null
            val nonce = v("nonce") ?: return null
            val resp = md5(md5("$user:$realm:$pass") + ":" + nonce + ":" + md5("DESCRIBE:$url"))
            return "Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$url\", response=\"$resp\""
        }
        if (offers.any { it.startsWith("Basic", true) }) {
            return "Basic " + Base64.encodeToString("$user:$pass".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        return null
    }
}
