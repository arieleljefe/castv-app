package com.castv.app

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * [ROKU-34a] Habla con un Roku (o Roku TV) por ECP, el control externo de Roku: HTTP en el puerto 8060, sin clave ni emparejamiento.
 * Por ahora solo sirve para LEER la ficha y las apps del Roku, hacer la prueba de «¿qué deja hacer este modelo?» y mandar teclas
 * del mando (encender, inicio, volumen). Roku NO es un receptor DLNA: enviar un video exige otro camino (ROKU-34b), que se decide
 * con lo que diga esta prueba. Nada de lo de aquí toca a [TvController] ni a la TV elegida.
 */
object RokuEcp {

    const val PORT = 8060
    /** «Play on Roku»: la ruta no documentada que usan otras apps para mandar un enlace mp4/hls. En Roku OS nuevos puede no existir. */
    const val APP_PLAY_ON_ROKU = "15985"
    /** Roku Media Player (canal gratis de Roku): ve los servidores DLNA de la casa. */
    const val APP_MEDIA_PLAYER = "2213"

    class Res(val code: Int, val body: String)   // code -1 = sin conexión

    class Info(val nombre: String, val modelo: String, val version: String, val energia: String, val ecp: String, val esTv: Boolean)

    class App(val id: String, val nombre: String)

    private fun call(ip: String, method: String, path: String, timeoutMs: Int = 3000): Res {
        return try {
            val c = URL("http://$ip:$PORT$path").openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            if (method == "POST") { c.doOutput = true; c.outputStream.close() }
            val code = c.responseCode
            val body = try {
                (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (e: Exception) { "" }
            c.disconnect()
            Res(code, body.take(300_000))
        } catch (e: Exception) {
            Res(-1, "")
        }
    }

    private fun unesc(s: String): String =
        s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

    private fun tag(xml: String, name: String): String =
        Regex("<" + Regex.escape(name) + ">([^<]*)</" + Regex.escape(name) + ">").find(xml)?.groupValues?.get(1)?.trim()?.let { unesc(it) } ?: ""

    fun info(ip: String): Info? {
        val r = call(ip, "GET", "/query/device-info")
        if (r.code != 200 || !r.body.contains("<device-info")) return null
        val nombre = tag(r.body, "user-device-name").ifEmpty { tag(r.body, "friendly-device-name") }.ifEmpty { tag(r.body, "model-name") }
        return Info(nombre, tag(r.body, "model-name"), tag(r.body, "software-version"), tag(r.body, "power-mode"),
            tag(r.body, "ecp-setting-mode"), tag(r.body, "is-tv") == "true")
    }

    /** [ENCENDER-TV-1] MAC de la Wi-Fi y del cable del Roku (las dice `device-info`), para encenderlo por Wake-on-LAN. Vacío si no contesta. */
    fun macs(ip: String): List<String> {
        val r = call(ip, "GET", "/query/device-info")
        if (r.code != 200) return emptyList()
        return listOf("wifi-mac", "ethernet-mac").map { WakeOnLan.format(tag(r.body, it)) }.filter { it.isNotEmpty() }.distinct()
    }

    /** Apps instaladas (id y nombre), o null si el Roku no contestó. */
    fun apps(ip: String): List<App>? = appsDe(call(ip, "GET", "/query/apps"))

    /** [APPS-TV-1] App o entrada tal como la lista el Roku: `tvin` = entrada (HDMI, antena), `appl` = app. */
    class AppTipo(val id: String, val nombre: String, val tipo: String)

    /** [APPS-TV-1] Igual que [apps] pero con el tipo, para separar las entradas (`tvinput.hdmi1`…) de las apps. */
    fun appsConTipo(ip: String): List<AppTipo>? {
        val r = call(ip, "GET", "/query/apps")
        if (r.code != 200) return null
        return Regex("<app id=\"([^\"]+)\"([^>]*)>([^<]*)</app>").findAll(r.body).map {
            AppTipo(it.groupValues[1], unesc(it.groupValues[3]).trim(), Regex("type=\"([^\"]*)\"").find(it.groupValues[2])?.groupValues?.get(1) ?: "appl")
        }.toList()
    }

    private fun appsDe(r: Res): List<App>? {
        if (r.code != 200) return null
        return Regex("<app id=\"([^\"]+)\"[^>]*>([^<]*)</app>").findAll(r.body)
            .map { App(it.groupValues[1], unesc(it.groupValues[2]).trim()) }.toList()
    }

    /** [ROKU-34b] Lo que dice `query/media-player`: estado («play», «pause», «buffer», «startup», «close»…), posición y duración en ms,
     *  y el id de la app que reproduce (vacío si no lo dice). */
    class Player(val estado: String, val posMs: Long, val durMs: Long, val app: String)

    fun reproductor(ip: String): Player? {
        val r = call(ip, "GET", "/query/media-player")
        if (r.code != 200) return null
        val st = Regex("<player[^>]*\\bstate=\"([^\"]*)\"").find(r.body)?.groupValues?.get(1) ?: "?"
        fun ms(n: String) = Regex("<" + n + ">\\s*(\\d+)\\s*ms\\s*</" + n + ">").find(r.body)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val app = Regex("<plugin[^>]*\\bid=\"([^\"]*)\"").find(r.body)?.groupValues?.get(1) ?: ""
        return Player(st, ms("position"), ms("duration"), app)
    }

    /** Estado del reproductor del Roku («play», «pause», «close»…), o null. */
    fun estadoReproductor(ip: String): String? = reproductor(ip)?.estado

    /** [ROKU-34b] Valor de `videoFormat` de «Play on Roku» según el enlace y el tipo (mp4, hls, mkv, mp3, dash). */
    fun formatoDe(url: String, mime: String): String {
        val u = url.substringBefore('?').lowercase()
        return when {
            u.endsWith(".m3u8") || mime.contains("mpegurl", ignoreCase = true) -> "hls"
            u.endsWith(".mkv") || mime.contains("matroska", ignoreCase = true) -> "mkv"
            u.endsWith(".mp3") || mime.equals("audio/mpeg", ignoreCase = true) -> "mp3"
            u.endsWith(".mpd") -> "dash"
            else -> "mp4"   // mp4, m4v, mov y, a falta de algo mejor, ts
        }
    }

    /** [ROKU-34b] App que arrancó con el último envío (para que «Detener» solo cierre lo que CASTV puso, no un Netflix). */
    @Volatile var appEnviada: String = ""

    /**
     * [ROKU-34b] Manda [url] a «Play on Roku» (app 15985, ruta no documentada: `POST /input/15985?t=v|a|p&u=<url>…`) y espera hasta 8 s
     * a que el reproductor arranque de verdad. Devuelve true si arrancó (las fotos, `t=p`, no se pueden comprobar: true si el Roku aceptó).
     */
    /** [ROKU-34f] Código HTTP que contestó el Roku a la última orden «Play on Roku» (404 = ese canal ya no existe, Roku OS 11.5 o más nuevo). */
    @Volatile var ultimoCodigo: Int = 0

    /** [ROKU-34f] Abre Roku Media Player (2213), el canal que ve los servidores DLNA de la casa (entre ellos CASTV). */
    fun abrirBiblioteca(ip: String): Res = call(ip, "POST", "/launch/$APP_MEDIA_PLAYER")

    fun reproducir(ip: String, url: String, titulo: String, mime: String, esMusica: Boolean): Boolean {
        val tipo = if (mime.startsWith("image/")) "p" else if (esMusica || mime.startsWith("audio/")) "a" else "v"
        val fmt = formatoDe(url, mime)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        var path = "/input/$APP_PLAY_ON_ROKU?t=$tipo&u=" + enc(url) + "&k=(null)"
        if (tipo != "p") path += "&videoName=" + enc(titulo.take(80)) + "&videoFormat=" + fmt
        val r = call(ip, "POST", path, 4000)
        DebugLog.add("ROKU-34: envío t=$tipo formato=$fmt -> código ${r.code}")
        ultimoCodigo = r.code   // [ROKU-34f]
        if (r.code !in 200..299) return false
        if (tipo == "p") return true
        var ultimo = "?"
        for (i in 1..16) {
            try { Thread.sleep(500) } catch (e: InterruptedException) { return false }
            val p = reproductor(ip) ?: continue
            ultimo = p.estado
            if (p.estado == "play" || p.estado == "buffer" || p.estado == "startup" || p.estado == "pause") {
                appEnviada = p.app
                DebugLog.add("ROKU-34: arrancó (estado ${p.estado}, app ${p.app.ifEmpty { "?" }}) en ${i * 500} ms")
                return true
            }
        }
        // [ROKU-ERROR-FALSO-1] 8 s no bastan en un canal en vivo o un video grande: el Roku aceptó la orden (2xx), así que se espera
        // 12 s más. «No pude confirmar» (app de Play on Roku al frente) NO es «falló el envío»: se da por enviado y no se reenvía nada.
        for (j in 1..24) {
            try { Thread.sleep(500) } catch (e: InterruptedException) { return false }
            val p = reproductor(ip)
            if (p != null) {
                ultimo = p.estado
                if (p.estado == "play" || p.estado == "buffer" || p.estado == "startup" || p.estado == "pause") {
                    appEnviada = p.app
                    DebugLog.add("ROKU-ERROR-FALSO-1: arrancó tarde (estado ${p.estado}) a los ${8 + j / 2} s; no hay error")
                    return true
                }
            }
            if (j % 4 == 0) {
                val act = appActiva(ip)
                if (act == APP_PLAY_ON_ROKU) {
                    appEnviada = act
                    DebugLog.add("ROKU-ERROR-FALSO-1: sin confirmar (estado $ultimo) pero Play on Roku está al frente; se da por enviado y no se reenvía")
                    return true
                }
            }
        }
        DebugLog.add("ROKU-ERROR-FALSO-1: el Roku aceptó la orden pero tras 20 s no hay reproducción ni app al frente (último estado $ultimo): fallo real")
        return false
    }

    /** [ROKU-RECEPTOR-3] Id de la app que está al frente en el Roku («dev» = el receptor CASTV), «» si es el inicio, null si no contestó. */
    fun appActiva(ip: String): String? {
        val r = call(ip, "GET", "/query/active-app")
        if (r.code != 200) return null
        return Regex("<app[^>]*\\bid=\"([^\"]*)\"").find(r.body)?.groupValues?.get(1) ?: ""
    }

    /** [ROKU-RECEPTOR-3] Tipo de contenido que entiende el receptor (`mediaType`): photo, audio o video. */
    fun tipoReceptor(mime: String, esMusica: Boolean): String =
        if (mime.startsWith("image/")) "photo" else if (esMusica || mime.startsWith("audio/")) "audio" else "video"

    /** [ROKU-RECEPTOR-3] Formato para el receptor (`format`): hls, dash, mkv, mp3 o mp4; «» si no se puede saber (el receptor lo deduce o deja que el Roku lo detecte). */
    fun formatoReceptor(url: String, mime: String): String {
        val u = url.substringBefore('?').lowercase()
        return when {
            u.endsWith(".m3u8") || mime.contains("mpegurl", ignoreCase = true) -> "hls"
            u.endsWith(".mpd") -> "dash"
            u.endsWith(".mkv") || mime.contains("matroska", ignoreCase = true) -> "mkv"
            u.endsWith(".mp3") || mime.equals("audio/mpeg", ignoreCase = true) -> "mp3"
            u.endsWith(".mp4") || u.endsWith(".m4v") || u.endsWith(".mov") || u.endsWith(".m4a") ||
                mime.equals("video/mp4", ignoreCase = true) || mime.equals("audio/mp4", ignoreCase = true) -> "mp4"
            else -> ""
        }
    }

    /** [ROKU-RECEPTOR-4] De la dirección de un canal en vivo del teléfono (`/live/<enlace>.ts`, un TS continuo que el Roku no reproduce)
     *  saca la del mismo canal como lista HLS por el relay (`/relay/<enlace>.m3u8`, con los fragmentos pasando por el teléfono).
     *  El enlace va codificado igual en las dos, así que solo cambia la ruta. Null si no es una dirección de canal en vivo. */
    fun liveARelay(url: String): String? {
        val i = url.indexOf("/live/")
        if (i < 0) return null
        val tok = url.substring(i + 6).substringBefore('?').substringBeforeLast('.')
        if (tok.isEmpty() || !tok.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return null
        return url.substring(0, i) + "/relay/" + tok + ".m3u8"
    }

    /** [ROKU-RECEPTOR-5] De la dirección de la pantalla duplicada (`/mirror/pantalla.ts`, un TS continuo que el Roku no reproduce)
     *  saca la de la misma pantalla como lista HLS en vivo (`/mirror/pantalla.m3u8`, ver [MirrorHls]). Null si no es la pantalla duplicada. */
    fun espejoAHls(url: String): String? {
        val i = url.indexOf("/mirror/")
        if (i < 0) return null
        return url.substring(0, i) + "/mirror/pantalla.m3u8"
    }

    /** [ROKU-RECEPTOR-3] Codifica un valor para la dirección de lanzamiento (los espacios como %20, no como «+»). */
    internal fun encP(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** [ROKU-RECEPTOR-3] Dirección con la que se lanza el receptor (id «dev») con un contenido. Con el receptor ya abierto,
     *  el Roku entrega los mismos datos al canal sin reiniciarlo (`supports_input_launch=1` en su manifest). */
    internal fun rutaReceptor(url: String, tipo: String, titulo: String, formato: String, inicioSeg: Int = 0): String {
        var path = "/launch/dev?contentId=" + encP(url) + "&mediaType=" + tipo
        if (titulo.isNotEmpty()) path += "&title=" + encP(titulo.take(80))
        if (formato.isNotEmpty()) path += "&format=" + formato
        if (inicioSeg > 0) path += "&start=" + inicioSeg   // [TRASPASO-TV-1] segundo de arranque (el receptor 1.1 lo aplica; uno viejo lo ignora y empieza desde cero)
        return path
    }

    /** [ROKU-RECEPTOR-3] Manda [url] al receptor CASTV. Devuelve la respuesta del Roku (2xx = lo aceptó; no dice si reproduce). */
    fun lanzarReceptor(ip: String, url: String, tipo: String, titulo: String, formato: String, inicioSeg: Int = 0): Res =
        call(ip, "POST", rutaReceptor(url, tipo, titulo, formato, inicioSeg), 4000)

    /** Manda una tecla del mando (Power, Home, Back, Select, VolumeUp, VolumeDown, VolumeMute, Up, Down, Left, Right…). */
    /** [AVISOS-TV-1] Aviso sobre el video en el receptor CASTV (ya abierto). */
    fun notificar(ip: String, t: String): Res = call(ip, "POST", "/input?aviso=" + encP(t))

    fun tecla(ip: String, key: String): Res {
        if (!Regex("[A-Za-z_]{1,20}|InputHDMI[1-4]|InputAV1|Lit_[0-9]").matches(key)) return Res(-2, "")   // [MANDO-UNIVERSAL-1a] entradas y números, sin texto libre
        return call(ip, "POST", "/keypress/$key")
    }

    /** [PUNTERO-1] Escribe en el Roku letra por letra (hasta 100). */
    fun texto(ip: String, t: String): Res {
        var r = Res(-2, "")
        for (ch in t.take(100)) {
            r = call(ip, "POST", "/keypress/Lit_" + encP(ch.toString()))
            if (r.code !in 200..299) break
        }
        return r
    }

    /** [MANDO-UNIVERSAL-1a] Abre una app instalada por su id (el que da [apps]). */
    fun lanzar(ip: String, id: String): Res {
        if (!Regex("[0-9A-Za-z_]{1,20}|tvinput\\.[a-z0-9]{1,12}").matches(id)) return Res(-2, "")   // [APPS-TV-1] también las entradas (`tvinput.hdmi1`)
        return call(ip, "POST", "/launch/$id")
    }

    /** Texto corto para decir por qué no funcionó una orden. */
    fun motivo(r: Res): String = when (r.code) {
        -1 -> "el Roku no contesta (¿apagado o en otra Wi-Fi?)"
        401, 403 -> "el Roku está en modo «Limitado»: en el Roku, Ajustes › Sistema › Ajustes avanzados del sistema › Control por apps móviles (Control by mobile apps) › Acceso a la red (Network access) › «Permisivo» o «Habilitado»"
        404 -> "esta orden no existe en este Roku"
        else -> "código " + r.code
    }

    /**
     * Prueba del Roku: ficha, apps y reproductor. No cambia nada en la TV. Cada paso sale por [emit] y queda en el /log
     * (solo modelo y versión, nunca la IP ni nombres de apps de la persona). Devuelve el texto final.
     */
    fun prueba(nombre: String, ip: String, emit: (String) -> Unit = {}): String {
        val sb = StringBuilder()
        fun paso(l: String) { sb.append(l).append('\n'); emit(sb.toString()) }
        val i = info(ip)
        if (i == null) {
            paso("❌ Ficha del Roku: no contestó en el puerto 8060 (¿apagado, en espera o en otra red?)")
            DebugLog.add("ROKU-34: sin ficha")
            return sb.toString().trimEnd()
        }
        paso("✅ Ficha: " + i.nombre + " · modelo " + i.modelo + " · software " + i.version)
        paso("ℹ️ Energía: " + i.energia.ifEmpty { "?" } + " · control por red: " + i.ecp.ifEmpty { "no lo dice" } + (if (i.esTv) " · es TV" else ""))
        val ra = call(ip, "GET", "/query/apps")
        val l = appsDe(ra)
        val limitado = ra.code == 401 || ra.code == 403   // [ROKU-34c] «Limitado»: deja leer la ficha pero no el resto del control
        var tieneRmp = false
        var tienePor = false
        if (l == null) {
            paso("❌ Apps: " + (if (limitado) "el Roku no lo permite (código ${ra.code}): está en modo «Limitado»" else "no se pudo leer la lista (código ${ra.code})"))
        } else {
            tieneRmp = l.any { it.id == APP_MEDIA_PLAYER }
            tienePor = l.any { it.id == APP_PLAY_ON_ROKU }
            paso("✅ Apps: " + l.size + " instaladas")
            paso((if (tieneRmp) "✅" else "ℹ️") + " Roku Media Player (2213): " + (if (tieneRmp) "instalado" else "no está; se instala gratis desde la tienda de canales"))
            paso((if (tienePor) "✅" else "ℹ️") + " Play on Roku (15985): " + (if (tienePor) "aparece" else "no aparece en la lista (puede existir oculto; se prueba al enviar)"))
        }
        val est = estadoReproductor(ip)
        paso(if (est != null) "✅ Reproductor: $est" else "❌ Reproductor: sin respuesta")
        if (limitado) {
            paso("Resultado: el Roku está en modo «Limitado» y no deja mandarle nada. Solución: en el Roku, Ajustes › Sistema › Ajustes avanzados del sistema › " +
                "Control por apps móviles (Control by mobile apps) › Acceso a la red (Network access) › «Permisivo» o «Habilitado»; después vuelve a probar.")
        } else {
            paso("Resultado: el mando por red " + (if (est != null || l != null) "contesta" else "no contesta") + ". Pásame este texto (Copiar).")
        }
        DebugLog.add("ROKU-34: modelo=" + i.modelo + " sw=" + i.version + " ecp=" + i.ecp.ifEmpty { "?" } + " apps=" + (l?.size ?: -1) +
            " rmp=" + tieneRmp + " por=" + tienePor + " reproductor=" + (est ?: "-") + " codigoApps=" + ra.code)
        return sb.toString().trimEnd()
    }
}
