package com.castv.app

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * [FTP-5] Las bajadas y subidas de «Mis equipos» siguen con la pantalla apagada o al salir de la app: servicio en primer
 * plano con aviso (avance, «Cancelar») y candados de CPU y Wi-Fi. El trabajo lo sigue haciendo [DevicesActivity] en su
 * hilo; este servicio solo mantiene vivo el proceso y muestra el aviso. Al terminar deja un aviso final.
 * Las claves y las rutas no salen en el aviso: solo el título («Descargando 3 elementos») y el avance.
 */
class TransferService : Service() {

    companion object {
        private const val CANAL = "castv_transfer"
        private const val ID = 7122
        private const val ID_FIN = 7123
        private const val ACT_CANCEL = "com.castv.app.TRANSFER_CANCEL"
        private const val LIMITE = 6L * 60 * 60 * 1000

        /** true desde que empieza una transferencia hasta que [terminar] la cierra. */
        @Volatile var activo = false
            private set
        /** Lo pone en true el botón «Cancelar» del aviso; el trabajo lo lee junto con el del cuadro de la pantalla. */
        @Volatile var cancelar = false
            private set
        /** Lo pone la pantalla: cierra la conexión en curso para soltar una lectura bloqueada. */
        @Volatile var alCancelar: (() -> Unit)? = null
        @Volatile private var tituloActual = ""
        @Volatile private var ultimoAviso = 0L

        private fun inmutable(): Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        /** Arranca el servicio. false = no se pudo (la transferencia sigue igual, solo sin servicio). */
        fun empezar(ctx: Context, titulo: String): Boolean {
            return try {
                cancelar = false
                tituloActual = titulo
                ultimoAviso = 0L
                activo = true
                ContextCompat.startForegroundService(ctx, Intent(ctx, TransferService::class.java))
                true
            } catch (e: Exception) {
                activo = false
                DebugLog.err("TRANSFER empezar", e)
                false
            }
        }

        /** Actualiza el aviso; [pct] -1 = sin porcentaje. Máximo uno cada 600 ms (Android descarta los que pasan de ~5 por segundo). */
        fun avance(ctx: Context, texto: String, pct: Int) {
            if (!activo) return
            val ahora = SystemClock.elapsedRealtime()
            if (ultimoAviso != 0L && ahora - ultimoAviso < 600L) return
            ultimoAviso = ahora
            try {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(ID, aviso(ctx, texto, pct))
            } catch (e: Exception) { }
        }

        /** Cierra el servicio y deja el aviso final. [ubicacion] = se guardó en Download/CASTV: sale «Abrir ubicación». */
        fun terminar(ctx: Context, texto: String, ubicacion: Boolean) {
            if (!activo) return
            activo = false
            alCancelar = null
            ultimoAviso = 0L
            try { ctx.stopService(Intent(ctx, TransferService::class.java)) } catch (e: Exception) { DebugLog.err("TRANSFER parar", e) }
            try {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                crearCanal(ctx)
                val b = NotificationCompat.Builder(ctx, CANAL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("CASTV · Mis equipos")
                    .setContentText(texto)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                    .setAutoCancel(true)
                    .setContentIntent(abrirPantalla(ctx))
                if (ubicacion) {
                    val ver = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    b.addAction(0, "Abrir ubicación", PendingIntent.getActivity(ctx, 2, ver, inmutable()))
                }
                nm.notify(ID_FIN, b.build())
            } catch (e: Exception) { }
        }

        private fun crearCanal(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (nm.getNotificationChannel(CANAL) == null) {
                    nm.createNotificationChannel(NotificationChannel(CANAL, "Transferencias de Mis equipos", NotificationManager.IMPORTANCE_LOW))
                }
            }
        }

        private fun abrirPantalla(ctx: Context): PendingIntent =
            PendingIntent.getActivity(ctx, 0,
                Intent(ctx, DevicesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                inmutable())

        private fun aviso(ctx: Context, texto: String, pct: Int): Notification {
            crearCanal(ctx)
            val parar = PendingIntent.getService(ctx, 1,
                Intent(ctx, TransferService::class.java).setAction(ACT_CANCEL), inmutable())
            return NotificationCompat.Builder(ctx, CANAL)
                .setSmallIcon(if (tituloActual.startsWith("Subiendo")) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_download)
                .setContentTitle(tituloActual)
                .setContentText(texto)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(abrirPantalla(ctx))
                .setProgress(100, pct.coerceIn(0, 100), pct < 0)
                .addAction(0, "Cancelar", parar)
                .build()
        }
    }

    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_CANCEL) {
            cancelar = true
            val f = alCancelar
            if (f != null) Thread { try { f() } catch (e: Exception) { DebugLog.err("TRANSFER cancelar", e) } }.start()
            return START_NOT_STICKY
        }
        // Siempre se pasa a primer plano (Android lo exige tras startForegroundService), aunque el trabajo ya haya terminado
        try {
            val n = aviso(this, "Conectando…", -1)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
        } catch (e: Exception) { DebugLog.err("TRANSFER primer plano", e) }
        if (!activo) { stopSelf(); return START_NOT_STICKY }
        try {
            if (cpu == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:transfer").apply { acquire(LIMITE) }
            }
            if (wifi == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "castv:transfer")
                lock.acquire()
                wifi = lock
            }
        } catch (e: Exception) { DebugLog.err("TRANSFER candados", e) }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        try { if (cpu?.isHeld == true) cpu?.release() } catch (e: Exception) { DebugLog.err("TRANSFER cpu", e) }
        try { if (wifi?.isHeld == true) wifi?.release() } catch (e: Exception) { DebugLog.err("TRANSFER wifi", e) }
        cpu = null
        wifi = null
        super.onDestroy()
    }
}
