package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * [SUBIDAS-LARGAS-1] Pone un trabajo de WorkManager en primer plano mientras sube (aviso con avance y, si [cancelable], «Cancelar»)
 * para que Android no lo corte a los ~10 min, y sujeta la Wi-Fi para que no se duerma a mitad.
 * Se activa sola con el primer [avance] (si no hay nada que subir no sale ningún aviso). Android 12 o más no deja pasar a primer
 * plano con la app cerrada: entonces se sigue como antes (sin aviso y con el límite de Android) y el `/log` lo anota.
 * El aviso solo dice el nombre del equipo y del archivo, nunca rutas ni claves (R9).
 */
class WorkPrimerPlano(
    private val w: ListenableWorker,
    private val idAviso: Int,
    private val canal: String,
    private val nombreCanal: String,
    private val titulo: String,
    private val cancelable: Boolean
) {
    /** true = el trabajo está en primer plano (un «parar» entonces es el botón «Cancelar» o que se fue la red). */
    @Volatile var activo = false
        private set
    private var probado = false
    private var ultimo = 0L
    private var wifi: WifiManager.WifiLock? = null

    /** Texto y porcentaje del aviso ([pct] -1 = sin porcentaje). Como mucho uno por segundo. */
    fun avance(texto: String, pct: Int) {
        if (!probado) {
            probado = true
            empezar(texto)
            return
        }
        if (!activo) return
        val ahora = SystemClock.elapsedRealtime()
        if (ahora - ultimo < 1000L) return
        ultimo = ahora
        try { w.setForegroundAsync(info(texto, pct)) } catch (e: Exception) { }
    }

    private fun empezar(texto: String) {
        try {
            w.setForegroundAsync(info(texto, -1)).get(5, TimeUnit.SECONDS)
            activo = true
            ultimo = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
            DebugLog.add("PRIMER PLANO: no se pudo (" + titulo + ", " + (e.cause ?: e).javaClass.simpleName + "); sigue sin aviso")
        }
        try {
            val wm = w.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "castv:subida")
            lock.setReferenceCounted(false)
            lock.acquire()
            wifi = lock
        } catch (e: Exception) { DebugLog.err("PRIMER PLANO wifi", e) }
    }

    /** Suelta la Wi-Fi. El aviso de avance lo quita WorkManager al terminar el trabajo. */
    fun terminar() {
        try { if (wifi?.isHeld == true) wifi?.release() } catch (e: Exception) { DebugLog.err("PRIMER PLANO soltar", e) }
        wifi = null
    }

    private fun info(texto: String, pct: Int): ForegroundInfo {
        val ctx = w.applicationContext
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(canal) == null) {
            nm.createNotificationChannel(NotificationChannel(canal, nombreCanal, NotificationManager.IMPORTANCE_LOW))
        }
        val b = NotificationCompat.Builder(ctx, canal)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct.coerceIn(0, 100), pct < 0)
        if (cancelable) b.addAction(0, "Cancelar", WorkManager.getInstance(ctx).createCancelPendingIntent(w.id))
        val n = b.build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(idAviso, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(idAviso, n)
    }
}
