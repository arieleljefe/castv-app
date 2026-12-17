package com.castv.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.net.InetSocketAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * [INVENTARIO-RED-2] Aviso si se cae internet en el Wi-Fi donde está el teléfono. Apagado de fábrica. Android deja
 * revisar como mucho cada 15 minutos (más si el teléfono está en reposo). La prueba sale por el Wi-Fi, no por los datos.
 */
object AvisoInternet {

    enum class Paso { NADA, AVISAR_CAIDA, AVISAR_VUELTA }

    private const val PREFS = "castv_inventario"
    private const val K_ON = "internet_on"
    private const val K_DOWN = "internet_caido"   // desde cuándo; 0 = bien
    private const val TRABAJO = "castv-internet"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Qué decir al pasar de [caidoDesde] (0 = estaba bien) a [hay] internet. */
    fun paso(caidoDesde: Long, hay: Boolean): Paso = when {
        !hay && caidoDesde == 0L -> Paso.AVISAR_CAIDA
        hay && caidoDesde != 0L -> Paso.AVISAR_VUELTA
        else -> Paso.NADA
    }

    fun encendido(c: Context): Boolean = sp(c).getBoolean(K_ON, false)

    fun poner(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(K_ON, on).putLong(K_DOWN, 0L).apply()
        try {
            val wm = WorkManager.getInstance(c.applicationContext)
            if (on) wm.enqueueUniquePeriodicWork(TRABAJO, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequest.Builder(InternetWorker::class.java, 15, TimeUnit.MINUTES).build())
            else wm.cancelUniqueWork(TRABAJO)
        } catch (e: Exception) { DebugLog.err("INTERNET programar", e) }
    }

    private fun contesta(n: Network, ip: String): Boolean = try {
        n.socketFactory.createSocket().use { it.connect(InetSocketAddress(ip, 443), 4000); true }
    } catch (e: Exception) { false }

    /** null = no hay Wi-Fi que revisar. */
    private fun hayInternet(c: Context): Boolean? {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val wifi = cm.allNetworks.firstOrNull {
            val x = cm.getNetworkCapabilities(it)
            x != null && x.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !x.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } ?: return null
        return contesta(wifi, "1.1.1.1") || contesta(wifi, "8.8.8.8")
    }

    /** Se llama desde un hilo de fondo. Solo da por caída la conexión si falla dos veces seguidas. */
    fun revisar(c: Context) {
        if (!encendido(c)) return
        var hay = hayInternet(c)
        if (hay == false) {
            try { Thread.sleep(15_000) } catch (e: InterruptedException) { return }
            hay = hayInternet(c)
        }
        val ok = hay ?: run { sp(c).edit().putLong(K_DOWN, 0L).apply(); return }   // fuera del Wi-Fi no se sabe nada
        val desde = sp(c).getLong(K_DOWN, 0L)
        val ahora = System.currentTimeMillis()
        val hora = SimpleDateFormat("HH:mm", Locale.getDefault())
        when (paso(desde, ok)) {
            Paso.AVISAR_CAIDA -> {
                sp(c).edit().putLong(K_DOWN, ahora).apply()
                DebugLog.add("INTERNET: caído")
                LocalNotices.internet(c, "Se cayó internet", "El Wi-Fi sigue, pero sin internet desde cerca de las " + hora.format(Date(ahora)))
            }
            Paso.AVISAR_VUELTA -> {
                sp(c).edit().putLong(K_DOWN, 0L).apply()
                DebugLog.add("INTERNET: volvió")
                LocalNotices.internet(c, "Volvió internet", "Estuvo sin conexión unos " + maxOf(1L, (ahora - desde) / 60_000L) + " min")
            }
            Paso.NADA -> { }
        }
    }
}

/** [INVENTARIO-RED-2] */
class InternetWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try { AvisoInternet.revisar(applicationContext) } catch (e: Exception) { DebugLog.err("INTERNET revisar", e) }
        return Result.success()
    }
}
