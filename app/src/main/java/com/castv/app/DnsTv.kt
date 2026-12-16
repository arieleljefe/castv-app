package com.castv.app

import android.content.Context
import android.net.ConnectivityManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [VPN-DNS-TV-1] Filtrar anuncios en la TV con un DNS filtrado. Límite real: Android no deja que el teléfono haga de puerta de
 * enlace ni abrir un servidor DNS en el puerto 53 sin root, así que CASTV no puede darle a la TV su VPN ni su DNS. Lo que hace:
 * (1) explica cómo poner un DNS filtrado en el router o en la TV y cómo volver atrás, (2) prueba desde el teléfono si un DNS
 * bloquea anuncios (una consulta UDP de prueba) y (3) avisa de qué sale por la VPN del teléfono y qué no.
 * Seguridad (R9): ni el /log ni el informe llevan IPs (ni las del usuario ni las del servidor probado); el informe solo nombra el servidor.
 */
object DnsTv {
    const val ADGUARD = "AdGuard DNS"
    const val QUAD9 = "Quad9"
    const val CLOUDFLARE = "Cloudflare"
    const val DE_MI_RED = "El DNS de mi red"
    const val OTRO = "Otro"

    private const val MS = 2000
    private const val CONTROL = "example.com"
    private val ANUNCIOS = arrayOf("doubleclick.net", "googleadservices.com")

    /** Direcciones públicas de cada servicio (son del proveedor, no tuyas). null = se escribe o se lee de la red. */
    internal fun direccion(nombre: String): String? = when (nombre) {
        ADGUARD -> "94.140.14.14"
        QUAD9 -> "9.9.9.9"
        CLOUDFLARE -> "1.1.1.1"
        else -> null
    }

    enum class Estado { FILTRA, NO_FILTRA, NO_CONTESTA, CONTROL_FALLA }

    class Resp(val rcode: Int, val direcciones: List<String>)

    class Resultado(val servidor: String, val estado: Estado, val ms: Long)

    // ------------------------------------------------------------------ mensaje DNS (partes puras, con pruebas)

    /** Consulta DNS tipo A de [nombre] con el identificador [id]. */
    internal fun consulta(nombre: String, id: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(id shr 8 and 255); out.write(id and 255)
        out.write(0x01); out.write(0x00)                 // pedir recursión
        out.write(0); out.write(1)                        // una pregunta
        for (i in 0 until 6) out.write(0)                 // sin respuestas, autoridad ni extras
        for (parte in nombre.split('.')) {
            val b = parte.toByteArray(Charsets.US_ASCII)
            out.write(b.size); out.write(b)
        }
        out.write(0)
        out.write(0); out.write(1)                        // tipo A
        out.write(0); out.write(1)                        // clase IN
        return out.toByteArray()
    }

    private fun saltarNombre(b: ByteArray, desde: Int): Int {
        var p = desde
        while (p < b.size) {
            val l = b[p].toInt() and 255
            if (l == 0) return p + 1
            if (l and 0xC0 == 0xC0) return p + 2
            p += l + 1
        }
        return -1
    }

    /** Lee la respuesta; null si está mal formada o no es la del [id] pedido. */
    internal fun leer(b: ByteArray, id: Int): Resp? {
        if (b.size < 12) return null
        if ((((b[0].toInt() and 255) shl 8) or (b[1].toInt() and 255)) != id) return null
        if ((b[2].toInt() and 0x80) == 0) return null    // no es una respuesta
        val rcode = b[3].toInt() and 15
        val qd = ((b[4].toInt() and 255) shl 8) or (b[5].toInt() and 255)
        val an = ((b[6].toInt() and 255) shl 8) or (b[7].toInt() and 255)
        var p = 12
        for (i in 0 until qd) { p = saltarNombre(b, p); if (p < 0) return null; p += 4 }
        val dirs = ArrayList<String>()
        for (i in 0 until an) {
            p = saltarNombre(b, p)
            if (p < 0 || p + 10 > b.size) return null
            val tipo = ((b[p].toInt() and 255) shl 8) or (b[p + 1].toInt() and 255)
            val len = ((b[p + 8].toInt() and 255) shl 8) or (b[p + 9].toInt() and 255)
            p += 10
            if (p + len > b.size) return null
            if (tipo == 1 && len == 4) dirs.add((0 until 4).joinToString(".") { (b[p + it].toInt() and 255).toString() })
            p += len
        }
        return Resp(rcode, dirs)
    }

    private fun hueco(a: String) = a == "0.0.0.0" || a == "127.0.0.1"

    /** ¿Bloqueó el DNS esta consulta? Nombre inexistente, rechazada o una dirección vacía (0.0.0.0 o 127.0.0.1) o sin respuesta. */
    internal fun bloqueada(r: Resp): Boolean =
        r.rcode == 3 || r.rcode == 5 || (r.rcode == 0 && (r.direcciones.isEmpty() || r.direcciones.all { hueco(it) }))

    /** ¿Resolvió bien un sitio normal? */
    internal fun resuelve(r: Resp): Boolean = r.rcode == 0 && r.direcciones.any { !hueco(it) }

    /** El veredicto: [control] es la respuesta de un sitio normal y [anuncios] las de dominios de anuncios (null = sin respuesta). */
    internal fun veredicto(control: Resp?, anuncios: List<Resp?>): Estado {
        if (control == null && anuncios.all { it == null }) return Estado.NO_CONTESTA
        if (control == null || !resuelve(control)) return Estado.CONTROL_FALLA
        return if (anuncios.any { it != null && bloqueada(it) }) Estado.FILTRA else Estado.NO_FILTRA
    }

    internal fun textoEstado(e: Estado): String = when (e) {
        Estado.FILTRA -> "🟢 Este DNS bloquea anuncios y resuelve lo normal."
        Estado.NO_FILTRA -> "🟠 Este DNS contesta, pero no bloquea anuncios."
        Estado.NO_CONTESTA -> "🔴 No contesta. Revisa la dirección o que tu red deje salir las consultas DNS."
        Estado.CONTROL_FALLA -> "🟠 Contesta, pero no resuelve ni un sitio normal: no lo uses en la TV."
    }

    internal fun avisoVpn(vpn: Boolean): String? =
        if (vpn) "🔒 VPN del teléfono activa: lo que CASTV le manda a esta TV sale por ella; las apps de la TV, no." else null

    internal const val ADVERTENCIA =
        "Ojo: un DNS filtrado puede romper o ralentizar apps de la TV (por ejemplo las que cargan su contenido desde los mismos dominios que los anuncios) " +
            "y a veces el DNS de la TV solo se puede cambiar con la IP fija."

    internal const val VOLVER =
        "Para volver atrás: anota antes el DNS que tenías. En el router, pon el DNS en automático (el de tu proveedor) o vacía los campos, guarda y reinicia router y TV. " +
            "En la TV, vuelve a «Automático» o DHCP. Si una app falla justo después del cambio, es la primera cosa que hay que deshacer."

    /** Informe para copiar: nombra el servicio, nunca su dirección ni ninguna IP tuya. */
    internal fun informe(r: Resultado, vpn: Boolean, fecha: String): String {
        val sb = StringBuilder()
        sb.append("CASTV · Prueba de DNS para la TV\n").append(fecha).append("\n\n")
        sb.append("Servidor: ").append(r.servidor).append("\n")
        sb.append("Resultado: ").append(textoEstado(r.estado)).append("\n")
        if (r.ms >= 0) sb.append("Tiempo: ").append(r.ms).append(" ms\n")
        sb.append("VPN del teléfono: ").append(if (vpn) "activa" else "no detectada").append("\n\n")
        sb.append(ADVERTENCIA).append("\n(Sin IPs.)")
        return sb.toString()
    }

    // ------------------------------------------------------------------ red

    private fun preguntar(srv: InetAddress, nombre: String, intentos: Int): Resp? {
        for (n in 0 until intentos) {
            try {
                DatagramSocket().use { s ->
                    s.soTimeout = MS
                    val id = (Math.random() * 65535).toInt()
                    val q = consulta(nombre, id)
                    s.send(DatagramPacket(q, q.size, srv, 53))
                    val buf = ByteArray(1500)
                    val pk = DatagramPacket(buf, buf.size)
                    s.receive(pk)
                    val r = leer(buf.copyOf(pk.length), id)
                    if (r != null) return r
                }
            } catch (e: Exception) { }
        }
        return null
    }

    /** El primer DNS IPv4 de la red activa del teléfono (por ejemplo el del router); null si no se pudo leer. No se escribe en el /log. */
    fun dnsDeLaRed(ctx: Context): String? = try {
        val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork
        cm.getLinkProperties(n)?.dnsServers?.firstOrNull { it is Inet4Address }?.hostAddress
    } catch (e: Exception) { null }

    /**
     * Prueba el DNS en [ip] (llamado [nombre] en el informe). BLOQUEA hasta unos 10 s: llamar desde un hilo. Manda tres consultas UDP
     * (un sitio normal y dos de anuncios). Solo deja en el /log el nombre del servicio y el resultado, sin ninguna IP.
     */
    fun probar(nombre: String, ip: String): Resultado {
        if (CamRemoto.aEntero(ip) == null) return Resultado(nombre, Estado.NO_CONTESTA, -1L)
        val srv = try { InetAddress.getByName(ip) } catch (e: Exception) { return Resultado(nombre, Estado.NO_CONTESTA, -1L) }
        val t0 = System.nanoTime()
        val control = preguntar(srv, CONTROL, 2)
        val ms = (System.nanoTime() - t0) / 1_000_000L
        val anuncios = ANUNCIOS.map { preguntar(srv, it, 1) }
        val est = veredicto(control, anuncios)
        DebugLog.add("VPN-DNS-TV: " + nombre + " " + est.name)
        return Resultado(nombre, est, if (control != null) ms else -1L)
    }

    fun informe(r: Resultado, vpn: Boolean): String =
        informe(r, vpn, SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es")).format(Date()))
}
