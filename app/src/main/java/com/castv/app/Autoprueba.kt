package com.castv.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * [AUTOPRUEBA-1] Autoprueba guiada: red, TV, cámaras, biblioteca, espacio y avisos, dicho en llano y con qué hacer.
 * Solo mira: no envía nada a la TV ni cambia ajustes. Se ofrece una vez tras actualizar y al conectar una TV nueva.
 */
private class Punto(val ok: Boolean, val titulo: String, val detalle: String, val arreglo: (() -> Unit)? = null)

private fun MainActivity.ajustes(accion: String, conPaquete: Boolean = false) {
    try {
        val i = Intent(accion)
        if (conPaquete) i.data = Uri.parse("package:$packageName")
        startActivity(i)
    } catch (e: Exception) { DebugLog.err("AUTOPRUEBA ajustes", e); toast("Ábrelo desde los Ajustes del teléfono") }
}

private fun abre(host: String, port: Int): Boolean =
    try { Socket().use { it.connect(InetSocketAddress(host, port), 1500); true } } catch (e: Exception) { false }

private fun MainActivity.permitido(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

private fun MainActivity.cuantos(uri: Uri): Int = try {
    contentResolver.query(uri, arrayOf("_id"), null, null, null)?.use { it.count } ?: 0
} catch (e: Exception) { DebugLog.err("AUTOPRUEBA biblioteca", e); -1 }

private fun MainActivity.comprobar(): List<Punto> {
    val out = ArrayList<Punto>()

    // red
    var wifi = false
    var vpn = false
    try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        for (n in cm.allNetworks) {
            val c = cm.getNetworkCapabilities(n) ?: continue
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true
        }
    } catch (e: Exception) { DebugLog.err("AUTOPRUEBA red", e) }
    out.add(if (wifi) Punto(true, "Wi-Fi", "Conectado")
        else Punto(false, "Wi-Fi", "Sin Wi-Fi. Conéctate a la misma red que la TV y las cámaras.") { ajustes(Settings.ACTION_WIFI_SETTINGS) })
    if (vpn) out.add(Punto(false, "VPN encendida", "Puede impedir hablar con la TV. Apágala o excluye CASTV.") { ajustes(Settings.ACTION_VPN_SETTINGS) })

    // TV
    out.add(if (TvController.tvIp == null) Punto(false, "TV", "No hay ninguna elegida. Toca para buscarla.") { TvDoctor.open(this) { } }
        else if (TvController.isReachable()) Punto(true, "TV", "${TvController.tvName} contesta")
        else Punto(false, "TV", "No contesta. Enciéndela en la misma Wi-Fi o toca para revisar.") { TvDoctor.open(this) { } })

    // cámaras
    if (!Perms.blocks(this, 34)) {
        for (c in Cameras.all(this)) {
            val ok = abre(c.ip, c.port) || (c.extHost.isNotBlank() && c.extPort > 0 && abre(c.extHost, c.extPort))
            out.add(if (ok) Punto(true, "Cámara ${c.name}", "Contesta")
                else Punto(false, "Cámara ${c.name}", "No contesta. Mira que tenga luz y red; si cambió de IP, edítala.") { runMenuAction(34) })
        }
    }

    // biblioteca
    val permisos = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    if (permisos.all { permitido(it) }) {
        val v = cuantos(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        val a = cuantos(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
        out.add(if (v < 0 || a < 0) Punto(false, "Biblioteca", "Android no dejó leerla. Reinicia el teléfono.")
            else Punto(true, "Biblioteca", "$v videos y $a audios"))
    } else out.add(Punto(false, "Biblioteca", "Falta permiso para ver videos o música. Toca para darlo.") {
        ajustes(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
    })

    val libre = try { StatFs(Environment.getDataDirectory().path).availableBytes } catch (e: Exception) { -1L }
    if (libre >= 0) out.add(if (libre >= 1024L * 1048576L) Punto(true, "Espacio", "Libres ${Espacio.texto(libre)}")
        else Punto(false, "Espacio", "Solo quedan ${Espacio.texto(libre)}. Borra algo antes de grabar o convertir."))

    // avisos y grabaciones con la pantalla apagada
    out.add(if (NotificationManagerCompat.from(this).areNotificationsEnabled()) Punto(true, "Notificaciones", "Permitidas")
        else Punto(false, "Notificaciones", "Apagadas: no verás avisos ni alertas. Toca para encenderlas.") {
            ajustes(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
        })
    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
    out.add(if (pm.isIgnoringBatteryOptimizations(packageName)) Punto(true, "Batería", "Sin restricciones")
        else Punto(false, "Batería", "El ahorro puede cortar grabaciones. Toca y deja CASTV sin optimizar.") {
            ajustes(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        })
    return out
}

internal fun MainActivity.autoprueba() {
    toast("Probando…")
    thread {
        val r = try { comprobar() } catch (e: Exception) { DebugLog.err("AUTOPRUEBA", e); null }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (r == null) { toast("No se pudo hacer la autoprueba"); return@runOnUiThread }
            val mal = r.count { !it.ok }
            DebugLog.add("AUTOPRUEBA: ${r.size} puntos, $mal con problema")
            val orden = r.sortedBy { it.ok }
            val filas = orden.map { ((if (it.ok) "✅ " else "⚠️ ") + it.titulo) to it.detalle } + ("🔁 Probar otra vez" to "")
            Hojas.menu(this, if (mal == 0) "Todo va bien" else "Para revisar: $mal", filas) { i ->
                if (i >= orden.size) autoprueba() else orden[i].arreglo?.invoke()
            }
        }
    }
}

private fun MainActivity.ofrecer(titulo: String) {
    Hojas.menu(this, titulo, listOf("▶ Probar que todo va bien" to "TV, red, cámaras y biblioteca", "Ahora no" to "Está en Más › TV")) { i ->
        if (i == 0) autoprueba()
    }
}

private fun MainActivity.sinOferta() = Guest.isOn(this) || Perms.blocks(this, 65)

/** Una vez por versión instalada. En una instalación nueva no se ofrece. */
internal fun MainActivity.ofrecerTrasActualizar() {
    if (isFinishing || isDestroyed || !hasWindowFocus() || sinOferta()) return
    val p = getSharedPreferences("castv", Context.MODE_PRIVATE)
    val ver = try { PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0)) } catch (e: Exception) { return }
    val antes = p.getLong("autop_ver", 0L)
    if (antes == ver) return
    p.edit().putLong("autop_ver", ver).apply()
    if (antes != 0L || p.getInt("whatsnew_seen", 0) > 0) ofrecer("CASTV se actualizó")
}

/** Al conectar una TV que no se había visto. La primera vez solo la apunta. */
internal fun MainActivity.ofrecerTvNueva(ip: String) {
    if (sinOferta() || !hasWindowFocus()) return
    val p = getSharedPreferences("castv", Context.MODE_PRIVATE)
    val vistas = p.getStringSet("autop_tvs", emptySet()) ?: emptySet()
    if (ip in vistas) return
    p.edit().putStringSet("autop_tvs", HashSet(vistas + ip)).apply()
    if (vistas.isNotEmpty()) ofrecer("TV nueva conectada")
}
