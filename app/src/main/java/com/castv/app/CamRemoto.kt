package com.castv.app

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * [CAMARAS-REMOTO-1] Ver las cámaras de casa desde fuera. CASTV no tiene nube ni servidor propio y NO abre puertos en el
 * router: fuera de casa una cámara solo se alcanza por un túnel (VPN, por ejemplo Tailscale o WireGuard) hasta la Wi-Fi de casa.
 * CASTV no crea el túnel: detecta dónde está el teléfono, si hay una VPN activa, prueba cada cámara con más paciencia cuando
 * va por la VPN, baja a la calidad ligera para gastar menos datos y, si no llega, dice por qué.
 * Seguridad (R9): aquí no se lee ni se escribe ninguna contraseña; ni el /log ni el informe copiable llevan IPs, usuarios, claves
 * ni direcciones externas. [NetGuard] no se toca: no entra tráfico nuevo al servidor del teléfono.
 */
object CamRemoto {
    const val MS_CASA = 1000
    const val MS_VPN = 5000
    private const val MS_PRUEBA = 2000
    private const val MS_EXT = 2500
    private const val MS_ROUTER = 2500
    private val PUERTOS_ROUTER = intArrayOf(80, 443, 53)

    /** Dónde está el teléfono respecto a la red de las cámaras. */
    enum class Lugar { EN_CASA, FUERA_CON_VPN, FUERA_SIN_VPN, SIN_RED }

    /** Qué contestó un intento de conexión. RECHAZA = el equipo está ahí pero el puerto está cerrado. */
    enum class Resp { OK, RECHAZA, NADA }

    class Toque(val resp: Resp, val ms: Long)

    class Estado(val wifiIp: String?, val wifiPrefijo: Int, val vpn: Boolean, val hayRed: Boolean, val hayWifi: Boolean) {
        /** true si [ip] está en la misma red que la Wi-Fi del teléfono. */
        fun mismaRedCon(ip: String): Boolean {
            val w = wifiIp ?: return false
            return mismaRed(w, ip, if (wifiPrefijo in 1..32) wifiPrefijo else 24)
        }
    }

    /** Por dónde se abre una cámara: [porVpn] = va por la VPN (ahorrar datos); [ok] = el puerto contestó. */
    class Ruta(val route: Cameras.Route, val porVpn: Boolean, val ok: Boolean)

    class Fila(val id: String, val nombre: String, val resp: Resp, val ms: Long, val porExt: Boolean)

    class Diagnostico(
        val lugar: Lugar, val vpn: Boolean, val hayWifi: Boolean, val filas: List<Fila>,
        val casaLlega: Boolean, val hayIpPrivada: Boolean, val hayExt: Boolean
    )

    // ------------------------------------------------------------------ partes puras (con pruebas)

    /** «192.168.1.20» a número; null si no es una IPv4 escrita en cuatro números. */
    internal fun aEntero(s: String): Long? {
        val p = s.trim().split('.')
        if (p.size != 4) return null
        var r = 0L
        for (x in p) {
            if (x.isEmpty() || x.length > 3 || !x.all { it in '0'..'9' }) return null
            val n = x.toInt()
            if (n > 255) return null
            r = (r shl 8) or n.toLong()
        }
        return r
    }

    /** ¿Están [a] y [b] en la misma red con ese prefijo (24 = 255.255.255.0)? */
    internal fun mismaRed(a: String, b: String, prefijo: Int): Boolean {
        val x = aEntero(a) ?: return false
        val y = aEntero(b) ?: return false
        if (prefijo < 1 || prefijo > 32) return false
        val mask = (0xFFFFFFFFL shl (32 - prefijo)) and 0xFFFFFFFFL
        return (x and mask) == (y and mask)
    }

    /** ¿Es una IP de red privada (la de una casa) o de las que usan las VPN tipo Tailscale (100.64 a 100.127)? */
    internal fun esPrivada(ip: String): Boolean {
        val a = aEntero(ip) ?: return false
        val o1 = ((a shr 24) and 255).toInt()
        val o2 = ((a shr 16) and 255).toInt()
        return o1 == 10 || (o1 == 172 && o2 in 16..31) || (o1 == 192 && o2 == 168) ||
            (o1 == 100 && o2 in 64..127) || (o1 == 169 && o2 == 254)
    }

    /** La «.1» de la red de [ip]: casi siempre es el router. */
    internal fun routerDe(ip: String): String? {
        val a = aEntero(ip) ?: return null
        return "${(a shr 24) and 255}.${(a shr 16) and 255}.${(a shr 8) and 255}.1"
    }

    internal fun lugarDe(hayRed: Boolean, vpn: Boolean, mismaRed: Boolean): Lugar = when {
        mismaRed -> Lugar.EN_CASA
        !hayRed -> Lugar.SIN_RED
        vpn -> Lugar.FUERA_CON_VPN
        else -> Lugar.FUERA_SIN_VPN
    }

    internal fun dondeEstoy(l: Lugar): String = when (l) {
        Lugar.EN_CASA -> "En la red de las cámaras"
        Lugar.FUERA_CON_VPN -> "Fuera de esa red, con VPN activa"
        Lugar.FUERA_SIN_VPN -> "Fuera de esa red, sin VPN"
        Lugar.SIN_RED -> "Sin conexión"
    }

    /**
     * El motivo, en palabras. [llegan] y [rechazan] cuentan cámaras; [casaLlega] dice si algo de la casa contestó (otra cámara o
     * el router), que separa «la VPN no enruta mi casa» de «esta cámara está apagada».
     */
    internal fun veredicto(
        lugar: Lugar, llegan: Int, rechazan: Int, total: Int,
        casaLlega: Boolean, hayIpPrivada: Boolean, hayExt: Boolean
    ): String {
        if (total == 0) return "Aún no hay cámaras guardadas."
        val una = total == 1
        if (llegan == total) {
            return if (lugar == Lugar.FUERA_CON_VPN)
                (if (una) "🟢 Llego a la cámara por la VPN." else "🟢 Llego a todas ($total de $total) por la VPN.") +
                    " Para gastar menos datos se abrirán en calidad ligera si la cámara la tiene."
            else if (una) "🟢 La cámara contesta desde aquí." else "🟢 Llego a todas ($total de $total)."
        }
        if (llegan > 0) return "🟢 Llego a $llegan de $total. Las demás están apagadas, sin Wi-Fi o con otra IP o puerto."
        if (rechazan > 0) {
            return (if (una) "🟠 La cámara contesta, pero rechaza el puerto." else "🟠 Llego al equipo de las cámaras, pero rechazan el puerto.") +
                " Revisa el puerto (casi siempre 554) y que tenga el video por RTSP activo (en Yoosee: Conectar grabador NVR › Activar conexión)."
        }
        val sujeto = if (una) "La cámara no contesta" else "Ninguna cámara contesta"
        val estan = if (una) "Está apagada o sin Wi-Fi" else "Están apagadas o sin Wi-Fi"
        val suj = if (una) "la cámara no contesta" else "ninguna cámara contesta"   // a mitad de frase
        return when (lugar) {
            Lugar.SIN_RED -> "🔴 El teléfono no tiene conexión: ni Wi-Fi ni datos móviles."
            Lugar.EN_CASA ->
                "🟠 Tu Wi-Fi tiene la misma numeración que la de las cámaras, pero $suj. $estan, " +
                    "o esta no es la Wi-Fi de tu casa (muchas usan 192.168.1.x): en ese caso activa tu VPN."
            Lugar.FUERA_SIN_VPN ->
                if (hayIpPrivada)
                    "🟠 No hay VPN activa. Estás fuera de la red de las cámaras y su IP es de casa: desde aquí no existe. " +
                        "Activa tu VPN (Tailscale o WireGuard) y vuelve a probar." +
                        (if (hayExt) " La dirección externa guardada tampoco contestó." else "")
                else "🟠 $sujeto desde aquí: está apagada o con el puerto cerrado."
            Lugar.FUERA_CON_VPN ->
                if (casaLlega) "🟠 La VPN llega a tu casa, pero $suj: está apagada, sin Wi-Fi o con otra IP o puerto."
                else "🟠 La VPN está activa pero no llega a tu red de casa. O la VPN no enruta esa red (anúnciala como " +
                    "subnet router en el equipo de casa y apruébala), o ese equipo está apagado, o la Wi-Fi donde estás " +
                    "usa la misma numeración que tu casa."
        }
    }

    private fun linea(f: Fila): String = when (f.resp) {
        Resp.OK -> "🟢 contesta (" + f.ms + " ms)" + (if (f.porExt) " por su dirección externa" else "")
        Resp.RECHAZA -> "🟠 rechaza el puerto"
        Resp.NADA -> "🔴 sin respuesta"
    }

    /** Informe para copiar: sin IPs, usuarios, claves ni direcciones externas (R9). */
    internal fun informe(d: Diagnostico, fecha: String): String {
        val llegan = d.filas.count { it.resp == Resp.OK }
        val rechazan = d.filas.count { it.resp == Resp.RECHAZA }
        val sb = StringBuilder()
        sb.append("CASTV · ¿Llego a mis cámaras desde aquí?\n").append(fecha).append("\n\n")
        sb.append("Dónde estoy: ").append(dondeEstoy(d.lugar)).append("\n")
        sb.append("Conexión: ").append(if (d.hayWifi) "Wi-Fi" else if (d.lugar == Lugar.SIN_RED) "ninguna" else "datos móviles")
        sb.append(" · VPN: ").append(if (d.vpn) "activa" else "no detectada").append("\n\n")
        if (d.filas.isEmpty()) sb.append("Cámaras: ninguna guardada.\n")
        else {
            sb.append("Cámaras:\n")
            for (f in d.filas) sb.append(" · ").append(f.nombre).append(": ").append(linea(f)).append("\n")
        }
        sb.append("\nResultado: ").append(veredicto(d.lugar, llegan, rechazan, d.filas.size, d.casaLlega, d.hayIpPrivada, d.hayExt)).append("\n")
        sb.append("(Sin IPs, usuarios ni claves.)")
        return sb.toString()
    }

    // ------------------------------------------------------------------ red del teléfono

    /** Nombres de interfaz que usan las VPN de Android (túnel); sirve de respaldo si no se pudo leer ConnectivityManager. */
    private fun vpnPorInterfaz(): Boolean = try {
        var hay = false
        val en = NetworkInterface.getNetworkInterfaces()
        while (en != null && en.hasMoreElements()) {
            val n = en.nextElement()
            val nm = n.name.lowercase()
            if (n.isUp && (nm.startsWith("tun") || nm.startsWith("wg") || nm.startsWith("tailscale") || nm.startsWith("ppp") || nm.startsWith("ipsec"))) hay = true
        }
        hay
    } catch (e: Exception) { false }

    /** Lee en qué red está el teléfono. Rápido, sin salir a internet; se puede llamar desde cualquier hilo. */
    @Suppress("DEPRECATION")
    fun estado(ctx: Context): Estado {
        var wifiIp: String? = null
        var pref = 0
        var vpn = false
        var red = false
        var wifi = false
        try {
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) { vpn = true; continue }
                red = true
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    wifi = true
                    val lp = cm.getLinkProperties(n)
                    if (lp != null) for (la in lp.linkAddresses) {
                        val a = la.address
                        if (a is Inet4Address && !a.isLoopbackAddress) { wifiIp = a.hostAddress; pref = la.prefixLength }
                    }
                }
            }
        } catch (e: Exception) {
            DebugLog.err("CAM-REMOTO red", e)   // sin permiso o sin servicio: se sigue con lo que se pueda ver por las interfaces
            red = true
        }
        if (!vpn) vpn = vpnPorInterfaz()
        return Estado(wifiIp, pref, vpn, red, wifi)
    }

    // ------------------------------------------------------------------ pruebas de conexión

    /** Un intento de conexión TCP. BLOQUEA hasta [ms]: llamar desde un hilo. Rechazada = el equipo contestó, pero con el puerto cerrado. */
    internal fun probar(host: String, port: Int, ms: Int): Toque {
        val t0 = System.nanoTime()
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, port), ms)
            return Toque(Resp.OK, (System.nanoTime() - t0) / 1_000_000L)
        } catch (e: ConnectException) {
            val m = (e.message ?: "").lowercase()
            if (m.contains("refused")) return Toque(Resp.RECHAZA, (System.nanoTime() - t0) / 1_000_000L)
        } catch (e: Exception) {
        } finally {
            try { s.close() } catch (e: Exception) { }
        }
        return Toque(Resp.NADA, -1L)
    }

    /**
     * Por dónde abrir [c] ahora. BLOQUEA unos segundos: llamar desde un hilo. Prueba la IP de casa ([msCasa]; con la VPN activa y
     * fuera de la red de la cámara espera [MS_VPN], porque el túnel tarda más); si no contesta y hay dirección externa, esa.
     * Si ninguna contesta devuelve la de casa con [Ruta.ok] en falso, y el aviso de error es el de siempre.
     */
    fun ruta(ctx: Context, c: Cameras.Cam, msCasa: Int): Ruta {
        val st = estado(ctx)
        val lugar = lugarDe(st.hayRed, st.vpn, st.mismaRedCon(c.ip))
        val porVpn = lugar == Lugar.FUERA_CON_VPN
        val local = Cameras.Route(c.ip, c.port, false)
        if (probar(c.ip, c.port, if (porVpn) MS_VPN else msCasa).resp == Resp.OK) return Ruta(local, porVpn, true)
        if (Cameras.hasExt(c) && probar(c.extHost, c.extPort, MS_EXT).resp == Resp.OK)
            return Ruta(Cameras.Route(c.extHost, c.extPort, true), false, true)
        return Ruta(local, false, false)
    }

    /** Copia de [c] con la calidad pedida, solo para esta apertura: no se guarda. */
    fun conCalidad(c: Cameras.Cam, ligera: Boolean): Cameras.Cam =
        Cameras.Cam(c.id, c.name, c.ip, c.port, c.user, c.pass, c.brand, ligera, c.custom, c.extHost, c.extPort)

    private fun probarCam(c: Cameras.Cam, ms: Int): Fila {
        val t = probar(c.ip, c.port, ms)
        if (t.resp == Resp.NADA && Cameras.hasExt(c)) {
            val e = probar(c.extHost, c.extPort, MS_EXT)
            if (e.resp == Resp.OK) return Fila(c.id, c.name, Resp.OK, e.ms, true)
        }
        return Fila(c.id, c.name, t.resp, t.ms, false)
    }

    /**
     * Prueba todas las cámaras de [cams] desde donde está el teléfono, a la vez. BLOQUEA hasta unos 10 s: llamar desde un hilo.
     * Solo se conecta a las cámaras guardadas y, si ninguna contesta con la VPN activa, a la «.1» de la red de la cámara
     * (casi siempre el router) para saber si el túnel llega a casa. Deja en el /log un resumen sin IPs ni nombres.
     */
    fun diagnosticar(ctx: Context, cams: List<Cameras.Cam>): Diagnostico {
        val st = estado(ctx)
        val lugar = lugarDe(st.hayRed, st.vpn, cams.any { st.mismaRedCon(it.ip) })
        val ms = if (lugar == Lugar.FUERA_CON_VPN) MS_VPN else MS_PRUEBA
        val filas = ArrayList<Fila>()
        if (cams.isNotEmpty() && lugar != Lugar.SIN_RED) {
            val pool = Executors.newFixedThreadPool(minOf(cams.size, 6))
            try {
                val fut = cams.map { c -> pool.submit(Callable<Fila> { probarCam(c, ms) }) }
                for (i in cams.indices) {
                    val f = try { fut[i].get() } catch (e: Exception) { null }
                    filas.add(f ?: Fila(cams[i].id, cams[i].name, Resp.NADA, -1L, false))
                }
            } finally { pool.shutdown() }
        } else for (c in cams) filas.add(Fila(c.id, c.name, Resp.NADA, -1L, false))
        var casa = filas.any { it.resp != Resp.NADA }
        if (!casa && lugar == Lugar.FUERA_CON_VPN) {
            val gw = cams.mapNotNull { routerDe(it.ip) }.firstOrNull()
            if (gw != null) casa = PUERTOS_ROUTER.any { probar(gw, it, MS_ROUTER).resp != Resp.NADA }
        }
        val d = Diagnostico(lugar, st.vpn, st.hayWifi, filas, casa, cams.any { esPrivada(it.ip) }, cams.any { Cameras.hasExt(it) })
        DebugLog.add("CAM-REMOTO: " + lugar.name + ", VPN " + (if (st.vpn) "sí" else "no") +
            ", llegan " + filas.count { it.resp == Resp.OK } + " de " + filas.size)
        return d
    }

    /** Texto del informe copiable de [d], con la fecha de ahora. */
    fun informe(d: Diagnostico): String =
        informe(d, SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es")).format(Date()))

    /**
     * Por qué no se pudo abrir [c], o null si la cámara sí contesta (entonces el problema es el usuario, la clave o la ruta, y el
     * aviso de siempre ya lo dice). BLOQUEA unos segundos: llamar desde un hilo.
     */
    fun porQue(ctx: Context, c: Cameras.Cam, todas: List<Cameras.Cam>): String? {
        val lista = if (todas.any { it.id == c.id }) todas else todas + c
        val d = diagnosticar(ctx, lista)
        val f = d.filas.firstOrNull { it.id == c.id } ?: return null
        if (f.resp == Resp.OK) return null
        if (d.filas.any { it.id != c.id && it.resp == Resp.OK })
            return "🟠 Las otras cámaras contestan y esta no: está apagada, sin Wi-Fi o con otra IP o puerto."
        return veredicto(d.lugar, 0, if (f.resp == Resp.RECHAZA) 1 else 0, 1, d.casaLlega, esPrivada(c.ip), Cameras.hasExt(c))
    }

    // ------------------------------------------------------------------ abrir la app de VPN

    /** Abre Tailscale o WireGuard si están instalados y Android deja verlos; si no, false. */
    fun abrirAppVpn(ctx: Context): Boolean {
        for (pkg in arrayOf("com.tailscale.ipn", "com.wireguard.android")) {
            try {
                val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(i)
                    return true
                }
            } catch (e: Exception) { DebugLog.err("CAM-REMOTO abrir VPN", e) }
        }
        return false
    }

    /** Ajustes de VPN de Android (siempre existen): ahí se ven y se activan las VPN instaladas. */
    fun abrirAjustesVpn(ctx: Context): Boolean = try {
        ctx.startActivity(Intent(Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) { DebugLog.err("CAM-REMOTO ajustes VPN", e); false }
}
