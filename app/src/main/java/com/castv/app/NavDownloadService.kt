package com.castv.app

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/**
 * [NAV-3] Mantiene vivo el proceso mientras el navegador baja archivos (pantalla apagada o fuera de la app) y muestra el
 * aviso fijo. El trabajo lo hace [NavDownloads]. Los botones Pausar, Reanudar y Cancelar de cada aviso llegan aquí.
 * Se cierra solo cuando no queda nada bajando.
 */
class NavDownloadService : Service() {

    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Siempre se pasa a primer plano (Android lo exige tras startForegroundService), aunque ya no quede trabajo
        try {
            val n = NavDownloads.resumen(this)
            if (Build.VERSION.SDK_INT >= 29) startForeground(NavDownloads.ID_RESUMEN, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NavDownloads.ID_RESUMEN, n)
        } catch (e: Exception) { DebugLog.err("NAVDL primer plano", e) }

        val op = intent?.getStringExtra("op")
        val id = intent?.getIntExtra("id", -1) ?: -1
        if (op != null && id >= 0) NavDownloads.accion(applicationContext, id, op)

        if (NavDownloads.activas() == 0) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            if (cpu == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:navdl").apply { acquire(6L * 60 * 60 * 1000) }
            }
            if (wifi == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "castv:navdl")
                lock.acquire()
                wifi = lock
            }
        } catch (e: Exception) { DebugLog.err("NAVDL candados", e) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { if (cpu?.isHeld == true) cpu?.release() } catch (e: Exception) { DebugLog.err("NAVDL cpu", e) }
        try { if (wifi?.isHeld == true) wifi?.release() } catch (e: Exception) { DebugLog.err("NAVDL wifi", e) }
        cpu = null
        wifi = null
        super.onDestroy()
    }
}
