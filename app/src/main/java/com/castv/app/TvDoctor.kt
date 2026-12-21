package com.castv.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * [DOCTOR-TV-1] «¿No aparece tu TV?»: revisa Wi-Fi, VPN, búsqueda de TVs y la red, dice la causa probable en palabras
 * simples y deja reintentar, escribir la IP a mano o copiar el informe. Solo mira la red local; no envía nada a la TV.
 */
object TvDoctor {

    private class Diagnostico(val titulo: String, val consejo: String, val tvs: List<TvController.Tv>)

    /** [alElegir] corre en el hilo principal cuando se elige una TV desde aquí. */
    fun open(act: Activity, alElegir: () -> Unit) = openDesdeMas(act, null, alElegir)

    /** [MAS-VOLVER-4] Igual que [open]; si se cierra con Atrás, Cerrar o Cancelar se llama [alVolver] (reabre «Más»). */
    fun openDesdeMas(act: Activity, alVolver: (() -> Unit)?, alElegir: () -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        val d = act.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(8))
        val log = TextView(act)
        log.textSize = Tipo.SECUNDARIO
        log.setTextColor(ContextCompat.getColor(act, R.color.vlc_text))
        log.setTextIsSelectable(true)
        box.addView(log)
        val botones = LinearLayout(act)
        botones.orientation = LinearLayout.VERTICAL
        box.addView(botones)
        val scroll = ScrollView(act)
        scroll.addView(box)
        var cerrado = false
        val dialog = HojaAlerta(act)
            .setTitle("Doctor de TV")
            .setView(scroll)
            .setNegativeButton("Cerrar") { _, _ -> alVolver?.invoke() }
            .setOnCancelListener { alVolver?.invoke() }
            .create()
        dialog.setOnDismissListener { cerrado = true }
        dialog.show()

        val informe = StringBuilder("Doctor de TV · CASTV\n")
        fun linea(s: String) {
            informe.append(s).append('\n')
            DebugLog.add("DOCTOR TV: $s")
            act.runOnUiThread { if (!cerrado) log.append(s + "\n") }
        }
        fun boton(texto: String, accion: () -> Unit) {
            val b = Button(act)
            b.text = texto
            DevUi.pill(b)
            b.setOnClickListener { accion() }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            botones.addView(b, lp)
        }

        Thread {
            val res = try {
                revisar(act, { cerrado }) { linea(it) }
            } catch (e: Exception) {
                DebugLog.err("DOCTOR TV", e)
                Diagnostico("No se pudo terminar la revisión", "Cierra y vuelve a intentarlo. Si se repite, copia el informe.", emptyList())
            }
            if (cerrado) return@Thread
            linea("")
            linea("► " + res.titulo)
            linea(res.consejo)
            act.runOnUiThread {
                if (cerrado || act.isFinishing || act.isDestroyed) return@runOnUiThread
                for (tv in res.tvs) boton("Usar " + DevUi.nombre(tv.name, tv.ip)) { dialog.dismiss(); usar(act, tv, alElegir) }
                boton("Revisar otra vez") { dialog.dismiss(); openDesdeMas(act, alVolver, alElegir) }
                boton("Escribir la IP de la TV") { dialog.dismiss(); pedirIp(act, alVolver, alElegir) }
                boton("Copiar informe") {
                    try {
                        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Doctor de TV", informe.toString()))
                        CastvToast.makeText(act, "Informe copiado", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) { CastvToast.makeText(act, "No se pudo copiar", Toast.LENGTH_SHORT).show() }
                }
            }
        }.start()
    }

    private fun vpnActiva(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val red = cm.activeNetwork
        red != null && cm.getNetworkCapabilities(red)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } catch (e: Exception) { false }

    private fun revisar(act: Activity, cancelado: () -> Boolean, linea: (String) -> Unit): Diagnostico {
        val ip = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
        if (ip == null) {
            linea("✖ Wi-Fi: el teléfono no tiene dirección de red Wi-Fi")
            return Diagnostico("Conecta el Wi-Fi",
                "Conéctate al mismo Wi-Fi que la TV. Con datos móviles no se puede encontrar.", emptyList())
        }
        linea("✓ Wi-Fi: este teléfono es $ip")
        val vpn = vpnActiva(act)
        linea(if (vpn) "! VPN: hay una activa" else "✓ VPN: no hay")

        linea("Buscando TVs…")
        val tvs = try { TvController.scanAll() } catch (e: Exception) { DebugLog.err("DOCTOR TV buscar", e); emptyList<TvController.Tv>() }
        if (tvs.isNotEmpty()) {
            linea("✓ TVs encontradas: " + tvs.joinToString(", ") { DevUi.nombre(it.name, it.ip) })
            return Diagnostico("Hay TVs disponibles",
                "Elige la tuya. Si no está en la lista, enciéndela, espera un minuto y revisa otra vez." +
                    (if (vpn) " Si algo falla al enviar, apaga la VPN." else ""), tvs)
        }
        linea("✖ Ninguna TV contestó")
        if (vpn) return Diagnostico("La VPN puede estar tapando la TV", "Apaga la VPN y toca «Revisar otra vez».", emptyList())
        if (cancelado()) return Diagnostico("Cancelado", "", emptyList())

        linea("Mirando la red (unos 10 segundos)…")
        val red = NetScan.scan(cancelado) { }
            ?: return Diagnostico("No se pudo mirar la red", "Comprueba el Wi-Fi y revisa otra vez.", emptyList())
        val otros = red.devices.filter { !it.isPhone }
        linea("Equipos que responden: " + otros.size)

        if (otros.size <= 1) return Diagnostico("El router no deja ver otros equipos",
            "Puede ser una red de invitados o la opción «aislamiento de clientes» (AP isolation) del router. " +
                "Usa la red principal en el teléfono y en la TV, o apaga esa opción.", emptyList())

        val sinDlna = otros.filter { e -> listOf("Chromecast", "Roku", "LG webOS", "Samsung").any { e.type.startsWith(it) } }
        if (sinDlna.isNotEmpty()) {
            for (e in sinDlna) linea("• " + e.ip + " · " + e.label)
            return Diagnostico("Se ve un equipo que parece TV, pero no ofrece DLNA ahora",
                "Enciende la TV y activa en sus ajustes la opción de compartir contenido o DLNA. " +
                    "CASTV todavía no usa Chromecast ni protocolos propios de cada marca.", emptyList())
        }

        val guardadas = try { TvMemoria.all(act) } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        if (guardadas.isNotEmpty()) {
            val mia = ip.substringBeforeLast('.')
            if (guardadas.none { it.ip.substringBeforeLast('.') == mia }) return Diagnostico("Parece que estás en otra red",
                "Tus TVs guardadas tenían direcciones de otra red. Conecta el teléfono al mismo Wi-Fi que la TV.", emptyList())
            return Diagnostico("Tu TV está apagada, en reposo o en otra red",
                "Enciéndela, comprueba su Wi-Fi, espera un minuto y revisa otra vez.", emptyList())
        }
        return Diagnostico("No se ve ninguna TV compatible",
            "Comprueba que la TV esté encendida, en el mismo Wi-Fi y con DLNA activado. Si sabes su IP, escríbela.", emptyList())
    }

    private fun usar(act: Activity, tv: TvController.Tv, alElegir: () -> Unit) {
        act.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
        Thread {
            try {
                TvController.select(tv)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    CastvToast.makeText(act, "TV elegida: " + tv.name, Toast.LENGTH_SHORT).show()
                    alElegir()
                }
            } catch (e: Exception) {
                DebugLog.err("DOCTOR TV usar", e)
                act.runOnUiThread { CastvToast.makeText(act, "No se pudo conectar con esa TV", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    private fun pedirIp(act: Activity, alVolver: (() -> Unit)?, alElegir: () -> Unit) {
        val campo = EditText(act)
        campo.hint = "192.168.1.50"
        campo.inputType = InputType.TYPE_CLASS_PHONE
        HojaAlerta(act)
            .setTitle("IP de la TV")
            .setMessage("Se ve en los ajustes de red de la TV.")
            .setView(campo)
            .setPositiveButton("Probar") { _, _ ->
                val ip = campo.text.toString().trim()
                val partes = ip.split('.')
                if (partes.size != 4 || partes.any { (it.toIntOrNull() ?: -1) !in 0..255 }) {
                    CastvToast.makeText(act, "Esa IP no es válida", Toast.LENGTH_SHORT).show()
                    alVolver?.invoke()
                } else {
                    CastvToast.makeText(act, "Preguntando a $ip…", Toast.LENGTH_SHORT).show()
                    Thread {
                        val tv = preguntarDirecto(ip)
                        act.runOnUiThread {
                            if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                            if (tv != null) usar(act, tv, alElegir)
                            else HojaAlerta(act)
                                .setTitle("Esa IP no contesta como TV")
                                .setMessage("Comprueba que la TV esté encendida, con DLNA activado y que la IP sea la suya.")
                                .setPositiveButton("Otra IP") { _, _ -> pedirIp(act, alVolver, alElegir) }
                                .setNegativeButton("Cerrar") { _, _ -> alVolver?.invoke() }
                                .setOnCancelListener { alVolver?.invoke() }
                                .show()
                        }
                    }.start()
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> alVolver?.invoke() }
            .setOnCancelListener { alVolver?.invoke() }
            .show()
    }

    /** Pregunta SSDP directa a una sola IP de la red local; null si no contesta como reproductor. */
    private fun preguntarDirecto(ip: String): TvController.Tv? = try {
        DatagramSocket().use { s ->
            s.soTimeout = 1500
            val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\n" +
                "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n").toByteArray()
            val destino = InetSocketAddress(InetAddress.getByName(ip), 1900)
            val re = Regex("(?im)^LOCATION:\\s*http://([^:/\\s]+)(?::(\\d+))?(/\\S*)?")
            var tv: TvController.Tv? = null
            var intento = 0
            while (tv == null && intento < 3) {
                intento++
                s.send(DatagramPacket(msg, msg.size, destino))
                try {
                    val buf = ByteArray(2048)
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val m = re.find(String(p.data, 0, p.length))
                    if (p.address?.hostAddress == ip && m != null && m.groupValues[1] == ip) {
                        tv = TvController.Tv(ip, ip, m.groupValues[2].toIntOrNull() ?: 80, m.groupValues[3].ifEmpty { "/" })
                    }
                } catch (e: java.net.SocketTimeoutException) { }
            }
            tv
        }
    } catch (e: Exception) {
        DebugLog.err("DOCTOR TV ip", e)
        null
    }
}
