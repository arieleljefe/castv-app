package com.castv.app

import android.content.Context
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * [REMOTO-54] «Mi casa desde fuera»: con la VPN puesta, el teléfono de fuera abre en el navegador los videos y los
 * canales favoritos del equipo que quedó en casa. Apagado de fábrica, con código, solo direcciones de casa o de VPN,
 * y solo en memoria: si Android cierra la app, queda apagado.
 */
object CasaRemota {
    private const val VIDA = 72 * 60 * 60 * 1000L
    private const val MAX_FALLOS = 10

    @Volatile private var codigo = ""
    @Volatile private var clave = ""
    @Volatile private var hasta = 0L
    private var fallos = 0

    fun encendida(ahora: Long = System.currentTimeMillis()): Boolean = codigo.isNotEmpty() && ahora < hasta

    fun codigoActual(): String = codigo

    @Synchronized fun encender(ahora: Long = System.currentTimeMillis()) {
        val r = SecureRandom()
        codigo = (100000 + r.nextInt(900000)).toString()
        clave = ByteArray(16).also { r.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        hasta = ahora + VIDA
        fallos = 0
    }

    @Synchronized fun apagar() { codigo = ""; clave = ""; hasta = 0L }

    /** Con el código bueno devuelve la clave de la sesión; 10 fallos apagan todo. */
    @Synchronized fun entrar(intento: String, ahora: Long = System.currentTimeMillis()): String? {
        if (!encendida(ahora)) return null
        if (intento == codigo) return clave
        if (++fallos >= MAX_FALLOS) apagar()
        return null
    }

    fun vale(k: String, ahora: Long = System.currentTimeMillis()): Boolean = encendida(ahora) && k == clave

    /** Este mismo teléfono, la red de casa o una VPN (incluye 100.64/10 de Tailscale). */
    fun permitida(remota: String): Boolean {
        val r = NetGuard.clean(remota)
        return r.startsWith("127.") || r == "::1" || CamRemoto.esPrivada(r)
    }

    fun direcciones(puerto: Int): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { n ->
            n.inetAddresses.toList().mapNotNull { it.hostAddress }.filter { !it.contains(':') && CamRemoto.esPrivada(it) }
                .map { (if (n.name.startsWith("tun") || n.name.startsWith("wg")) "Por VPN: " else "En casa: ") + "http://$it:$puerto/casa" }
        }
    } catch (e: Exception) { emptyList() }

    fun escapar(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun m3u(canales: List<M3uChannel>): String = "#EXTM3U\n" + canales.joinToString("") {
        "#EXTINF:-1 group-title=\"${it.group.replace('"', ' ').replace('\n', ' ')}\",${it.name.replace('\n', ' ')}\n${it.url}\n"
    }

    fun pagina(cuerpo: String): String =
        "<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\">" +
            "<title>CASTV en casa</title><style>body{font-family:sans-serif;background:#111;color:#eee;padding:16px}" +
            "a{color:#8cf;display:block;padding:10px 0}input,button{font-size:20px;padding:8px}</style>$cuerpo"

    fun formulario(): String = pagina("<h3>CASTV en casa</h3><form><input name=c inputmode=numeric placeholder=\"Código\"><button>Entrar</button></form>")

    /** Videos del teléfono de casa, sin las carpetas ocultas. */
    fun videos(c: Context): List<MediaItem> {
        val ocultas = DlnaServer.hiddenSet(c)
        return MediaScanner.scanVideos(c).filterNot { DlnaServer.isHidden(ocultas, it.folder.substringAfterLast('/'), it.folder) }
    }
}
