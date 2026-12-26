package com.castv.app

import android.content.Context
import java.net.NetworkInterface
import java.security.SecureRandom

/**
 * [REMOTO-54] «Mi casa desde fuera»: con la VPN puesta, el teléfono de fuera abre en el navegador los videos, la música y
 * los canales favoritos del equipo que quedó en casa. Apagado de fábrica, con código, solo direcciones de casa o de VPN,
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

    /** [CASA-MUSICA-1] Música del teléfono de casa, sin las carpetas ocultas y con los títulos editados en CASTV. */
    fun musica(c: Context): List<MediaItem> {
        val ocultas = DlnaServer.hiddenSet(c)
        return MediaScanner.scanMusic(c).filterNot { DlnaServer.isHidden(ocultas, it.folder.substringAfterLast('/'), it.folder) }
            .map { try { Store.applyTag(it) } catch (e: Exception) { it } }
            .sortedBy { titulo(it).lowercase() }
    }

    private fun titulo(m: MediaItem): String = m.title.ifBlank { m.name.substringBeforeLast('.') }

    private const val REPRODUCTOR =
        "<div style=\"position:fixed;left:0;right:0;bottom:0;background:#222;padding:8px\"><div id=t></div>" +
            "<audio id=a controls style=\"width:100%\"></audio></div><script>" +
            "var a=document.getElementById('a'),l=document.querySelectorAll('a.m'),i=-1;a.parentNode.hidden=true;" +
            "function p(n){if(n<0||n>=l.length)return;i=n;a.parentNode.hidden=false;a.src=l[n].href;" +
            "document.getElementById('t').textContent=l[n].textContent;a.play()}" +
            "l.forEach(function(x,n){x.onclick=function(e){e.preventDefault();p(n)}});a.onended=function(){p(i+1)}</script>"

    /** [CASA-MUSICA-1] La lista tras entrar: canales, videos y música. [k] es la clave de la sesión. */
    fun indice(k: String, videos: List<MediaItem>, musica: List<MediaItem>, hayFotos: Boolean = false): String {
        val v = videos.joinToString("") {
            "<a href=\"/casa/$k/v/${it.id}.${MediaScanner.extFor(it.name, false)}\">${escapar(it.name)}</a>"
        }
        val m = musica.joinToString("") {
            val quien = if (it.artist.isEmpty()) "" else " · " + it.artist
            "<a class=m href=\"/casa/$k/m/${it.id}.${MediaScanner.extFor(it.name, true)}\">${escapar(titulo(it) + quien)}</a>"
        }
        val fotos = if (hayFotos) "<a href=\"/casa/$k/fotos\">Ver mis fotos</a>"
            else "<p>Fotos: elige la carpeta en el equipo de casa, en «Buscar por lo que se ve».</p>"
        return pagina(fotos + "<a href=\"#videos\">Ir a Videos (${videos.size})</a><a href=\"#musica\">Ir a Música (${musica.size})</a>" +
            "<h3>Canales</h3><a href=\"/casa/$k/canales.m3u\">Bajar mis canales favoritos (.m3u)</a>" +
            "<h3 id=videos>Videos</h3>" + v.ifEmpty { "No hay videos o falta el permiso en el equipo de casa" } +
            "<h3 id=musica>Música</h3>" + m.ifEmpty { "No hay música o falta el permiso en el equipo de casa" } +
            "<div style=\"height:120px\"></div>" + if (musica.isEmpty()) "" else REPRODUCTOR)
    }

    const val FOTOS_POR_PAGINA = 60

    /** [CASA-FOTOS-1] Una página de miniaturas; tocar una abre la foto. [n] empieza en 0 y se ajusta a las que hay. */
    fun paginaFotos(k: String, claves: List<String>, n: Int): String {
        val ultima = maxOf(0, (claves.size - 1) / FOTOS_POR_PAGINA)
        val p = n.coerceIn(0, ultima)
        val miniaturas = claves.drop(p * FOTOS_POR_PAGINA).take(FOTOS_POR_PAGINA).joinToString("") {
            "<a style=\"display:inline-block;padding:2px\" href=\"/casa/$k/f/$it.jpg\">" +
                "<img loading=lazy width=110 height=110 style=\"object-fit:cover\" src=\"/casa/$k/t/$it.jpg\"></a>"
        }
        val antes = if (p > 0) "<a href=\"/casa/$k/fotos?p=${p - 1}\">Más nuevas</a>" else ""
        val despues = if (p < ultima) "<a href=\"/casa/$k/fotos?p=${p + 1}\">Más antiguas</a>" else ""
        return pagina("<h3>Fotos (${claves.size}) · página ${p + 1} de ${ultima + 1}</h3>" +
            miniaturas.ifEmpty { "No hay fotos en la carpeta elegida o ya no hay permiso" } + antes + despues)
    }

    /** Videos del teléfono de casa, sin las carpetas ocultas. */
    fun videos(c: Context): List<MediaItem> {
        val ocultas = DlnaServer.hiddenSet(c)
        return MediaScanner.scanVideos(c).filterNot { DlnaServer.isHidden(ocultas, it.folder.substringAfterLast('/'), it.folder) }
    }
}
