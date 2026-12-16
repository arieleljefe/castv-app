package com.castv.app

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [TV-DIAG-1a] Ficha de una TV: quién es (fabricante, modelo), qué servicios UPnP publica y qué formatos dice aceptar
 * (GetProtocolInfo). No depende de la TV elegida ni cambia nada de la reproducción: solo lee. La ficha se guarda por IP
 * y se muestra en Ajustes › Avanzado › Barrido de red.
 */
object TvFicha {

    class Ficha(
        val ip: String,
        val port: Int,
        val leida: Boolean,
        val nombre: String,
        val fabricante: String,
        val modelo: String,
        val numero: String,
        val servicios: List<String>,
        val tieneAvt: Boolean,
        val tieneVolumen: Boolean,
        val tieneCm: Boolean,
        val formatos: String,
        val mimes: List<String>,
        val perfiles: List<String>
    ) {
        /** ¿Dice la TV que acepta este tipo? mp4, ts, hls, mkv, mp3, aac, wav, flac, jpeg. */
        fun acepta(tipo: String): Boolean = mimes.any { m ->
            when (tipo) {
                "mp4" -> m.startsWith("video/") && m.contains("mp4")
                "ts" -> m.contains("mp2t") || m.contains("mpeg-tts")
                "hls" -> m.contains("mpegurl")
                "mkv" -> m.contains("matroska")
                "mp3" -> m.contains("mp3") || (m.startsWith("audio/") && m.contains("mpeg"))
                "aac" -> m.contains("aac") || (m.startsWith("audio/") && m.contains("mp4"))
                "wav" -> m.contains("wav") || m.contains("l16") || m.contains("lpcm")
                "flac" -> m.contains("flac")
                "jpeg" -> m == "image/jpeg"
                else -> false
            }
        }

        fun textoAcepta(): String {
            val tipos = listOf("mp4", "ts", "hls", "mkv", "mp3", "aac", "wav", "flac", "jpeg")
            return tipos.joinToString(" · ") { it + " " + (if (acepta(it)) "sí" else "NO") }
        }

        /** [APPS-TV-1] ¿Puede CASTV abrir apps y entradas de esta TV? Solo por la marca que dice la ficha. */
        fun appsDesdeCastv(): String {
            val m = (fabricante + " " + modelo).lowercase()
            return when {
                m.contains("roku") -> "sí (lista real de apps y entradas)"
                m.contains("samsung") -> "sí (apps, si el modelo da su lista; si no, una corta)"
                Regex("\\blg\\b").containsMatchIn(m) -> "sí (apps y entradas; pide permiso la primera vez)"
                else -> "no por DLNA: usa el mando de la TV"
            }
        }

        fun texto(): String {
            if (!leida) return "Ficha: no se pudo leer la descripción de la TV en $ip:$port"
            val sb = StringBuilder()
            sb.append("Ficha de la TV\n")
            sb.append("Nombre: ").append(nombre.ifEmpty { "?" }).append('\n')
            sb.append("Fabricante: ").append(fabricante.ifEmpty { "?" }).append(" · modelo ").append(modelo.ifEmpty { "?" })
            if (numero.isNotEmpty()) sb.append(" (").append(numero).append(')')
            sb.append('\n')
            sb.append("Servicios: ").append(if (servicios.isEmpty()) "ninguno" else servicios.joinToString(", ")).append('\n')
            sb.append("Formatos: ").append(formatos).append('\n')
            if (mimes.isNotEmpty()) {
                sb.append("Acepta: ").append(textoAcepta()).append('\n')
                sb.append("Tipos: ").append(mimes.joinToString(", ").take(300)).append('\n')
            }
            if (perfiles.isNotEmpty()) sb.append("Perfiles DLNA: ").append(perfiles.joinToString(", ").take(200)).append('\n')
            if (!tieneAvt) sb.append("⚠ No publica AVTransport: no sirve para mandarle video por DLNA\n")
            if (!tieneVolumen) sb.append("ℹ No publica control de volumen\n")
            sb.append("Apps y entradas desde CASTV: ").append(appsDesdeCastv()).append('\n')   // [APPS-TV-1]
            return sb.toString().trimEnd()
        }
    }

    fun read(ip: String, port: Int, path: String): Ficha {
        val base = "http://$ip:$port"
        val p = if (path.startsWith("/")) path else "/$path"
        val xml = http(base + p, null, null)
            ?: return Ficha(ip, port, false, "", "", "", "", emptyList(), false, false, false, "sin descripción", emptyList(), emptyList())
        fun f(t: String): String =
            Regex("<$t>\\s*([^<]*?)\\s*</$t>", RegexOption.IGNORE_CASE).find(xml)?.groupValues?.get(1) ?: ""
        val servicios = Regex("<serviceType>\\s*([^<\\s]+)\\s*</serviceType>", RegexOption.IGNORE_CASE)
            .findAll(xml).map { it.groupValues[1].substringAfter("service:").substringBefore(":") }.distinct().toList()
        val cm = Regex(
            "<service>(?:(?!</service>).)*?ConnectionManager(?:(?!</service>).)*?<controlURL>\\s*([^<\\s]+)\\s*</controlURL>",
            RegexOption.DOT_MATCHES_ALL
        ).find(xml)?.groupValues?.get(1)?.let { u ->
            var r = u
            if (r.startsWith("http://")) r = "/" + r.substringAfter("://").substringAfter("/")
            if (!r.startsWith("/")) r = "/$r"
            r
        }
        var estado = "la TV no publica ConnectionManager"
        val mimes = LinkedHashSet<String>()
        val perfiles = LinkedHashSet<String>()
        if (cm != null) {
            val env = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body><u:GetProtocolInfo xmlns:u=\"urn:schemas-upnp-org:service:ConnectionManager:1\"></u:GetProtocolInfo></s:Body></s:Envelope>"
            val body = http(base + cm, "urn:schemas-upnp-org:service:ConnectionManager:1#GetProtocolInfo", env)
            if (body == null) {
                estado = "GetProtocolInfo sin respuesta"
            } else {
                val sink = Regex("<Sink>([^<]*)</Sink>", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1) ?: ""
                val entries = sink.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (entries.isEmpty()) {
                    estado = "la TV no informó formatos (Sink vacío)"
                } else {
                    estado = "${entries.size} entradas"
                    for (e in entries) {
                        val parts = e.split(':')
                        if (parts.size >= 3) mimes.add(parts[2].lowercase())
                        Regex("DLNA\\.ORG_PN=([^;:,]+)").find(e)?.let { perfiles.add(it.groupValues[1]) }
                    }
                }
            }
        }
        return Ficha(
            ip, port, true, f("friendlyName"), f("manufacturer"), f("modelName"), f("modelNumber"),
            servicios, servicios.contains("AVTransport"), servicios.contains("RenderingControl"),
            servicios.contains("ConnectionManager"), estado, mimes.toList(), perfiles.toList()
        )
    }

    private fun http(url: String, soapAction: String?, body: String?): String? {
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 3000
            c.readTimeout = 3000
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                c.setRequestProperty("SOAPAction", "\"$soapAction\"")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (c.responseCode != 200) {
                c.disconnect()
                null
            } else {
                val t = c.inputStream.bufferedReader().readText()
                c.disconnect()
                t
            }
        } catch (e: Exception) {
            null
        }
    }

    // ------------------------------------------------------------------ guardado por IP (para verla al volver a la pantalla)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("castv_tvficha", Context.MODE_PRIVATE)
    private fun now(): String = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())

    fun save(ctx: Context, f: Ficha) {
        try { prefs(ctx).edit().putString("f_" + f.ip, f.texto() + "\n(leída " + now() + ")").apply() } catch (e: Exception) { }
    }

    fun loadFicha(ctx: Context, ip: String): String? =
        try { prefs(ctx).getString("f_$ip", null) } catch (e: Exception) { null }

    fun saveTest(ctx: Context, ip: String, texto: String) {
        try { prefs(ctx).edit().putString("t_$ip", texto + "\n(probada " + now() + ")").apply() } catch (e: Exception) { }
    }

    fun loadTest(ctx: Context, ip: String): String? =
        try { prefs(ctx).getString("t_$ip", null) } catch (e: Exception) { null }
}
