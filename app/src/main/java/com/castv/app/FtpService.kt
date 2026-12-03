package com.castv.app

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
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [FTP-2] El servidor FTP sigue encendido al salir de la pantalla o apagarla: servicio en primer plano con aviso fijo y
 * botón «Apagar». Se apaga solo a las 4 horas por seguridad.
 */
class FtpService : Service() {

    companion object {
        private const val CANAL = "castv_ftp"
        private const val ID = 7121
        private const val ACT_STOP = "com.castv.app.FTP_STOP"
        private const val EXTRA_FULL = "full"
        private const val LIMITE = 4L * 60 * 60 * 1000
        const val INBOX = "Recibidos"

        // estado que lee la pantalla (todo se cambia en el hilo principal)
        var direccion = ""
            private set
        var clave = ""
            private set
        var recibidos = ""
            private set
        var control = false
            private set
        var fallo = ""
            private set
        val actividad = ArrayList<String>()
        var alCambiar: (() -> Unit)? = null

        val encendido: Boolean get() = direccion.isNotEmpty()

        fun encender(ctx: Context, controlTotal: Boolean) {
            fallo = ""
            ContextCompat.startForegroundService(ctx, Intent(ctx, FtpService::class.java).putExtra(EXTRA_FULL, controlTotal))
        }

        fun apagar(ctx: Context) {
            ctx.stopService(Intent(ctx, FtpService::class.java))
        }

        /** Con el permiso «Acceso a todos los archivos» (Android 11+) se comparte el teléfono entero. */
        fun todosLosArchivos(): Boolean = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()
    }

    private var server: FtpServer? = null
    private var cpu: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private val main = Handler(Looper.getMainLooper())
    private val caducar = Runnable { anotar("Apagado solo tras 4 horas"); stopSelf() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACT_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            primerPlano("Encendiendo…")
            if (server == null) abrir(intent.getBooleanExtra(EXTRA_FULL, false))
        } catch (e: Exception) {
            DebugLog.err("FTP servicio", e)
            fallo = "No se pudo encender el servidor"
            stopSelf()
        }
        alCambiar?.invoke()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(caducar)
        server?.stop()
        server = null
        try { if (cpu?.isHeld == true) cpu?.release() } catch (e: Exception) { DebugLog.err("FTP cpu", e) }
        try { if (wifi?.isHeld == true) wifi?.release() } catch (e: Exception) { DebugLog.err("FTP wifi", e) }
        direccion = ""
        clave = ""
        alCambiar?.invoke()
        super.onDestroy()
    }

    private fun anotar(m: String) {
        DebugLog.add("FTP: $m")
        main.post {
            actividad.add(0, SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) + "  " + m)
            while (actividad.size > 30) actividad.removeAt(actividad.size - 1)
            alCambiar?.invoke()
        }
    }

    private fun primerPlano(texto: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CANAL, "Compartir con PC", NotificationManager.IMPORTANCE_LOW))
        }
        val abrirPantalla = PendingIntent.getActivity(this, 0, Intent(this, FtpActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val parar = PendingIntent.getService(this, 1, Intent(this, FtpService::class.java).setAction(ACT_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(R.drawable.ic_mas_folder)
            .setContentTitle("CASTV · compartiendo con PC")
            .setContentText(texto)
            .setOngoing(true)
            .setContentIntent(abrirPantalla)
            .addAction(0, "Apagar", parar)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
    }

    private fun abrir(controlTotal: Boolean) {
        val ip = try { CastvNet.localIpAddress(null) } catch (e: Exception) { null }
        if (ip == null) {
            fallo = "Conecta el teléfono a un Wi-Fi"
            stopSelf()
            return
        }
        val llegada = carpetaRecibidos()
        val carpetas = LinkedHashMap<String, File>()
        if (todosLosArchivos()) carpetas["Telefono"] = Environment.getExternalStorageDirectory()
        for ((nombre, tipo) in listOf(
            "Musica" to Environment.DIRECTORY_MUSIC, "Videos" to Environment.DIRECTORY_MOVIES,
            "Camara" to Environment.DIRECTORY_DCIM, "Descargas" to Environment.DIRECTORY_DOWNLOADS)) {
            val f = Environment.getExternalStoragePublicDirectory(tipo)
            if (f.isDirectory) carpetas[nombre] = f
        }
        carpetas[INBOX] = llegada
        val nueva = (100000 + SecureRandom().nextInt(900000)).toString()
        val s = FtpServer(ip, "castv", nueva, carpetas, INBOX, controlTotal) { m -> anotar(m) }
        val puerto = s.start()
        if (puerto == null) {
            fallo = "No se pudo abrir el servidor"
            stopSelf()
            return
        }
        server = s
        direccion = "ftp://$ip:$puerto"
        clave = nueva
        recibidos = llegada.absolutePath
        control = controlTotal
        primerPlano(direccion)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            cpu = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:ftp").apply { acquire(LIMITE) }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "castv:ftp")
            lock.acquire()
            wifi = lock
        } catch (e: Exception) { DebugLog.err("FTP candados", e) }
        main.postDelayed(caducar, LIMITE)
    }

    /** Carpeta de llegada: Download/CASTV si Android deja escribir ahí; si no, la carpeta propia de la app. */
    private fun carpetaRecibidos(): File {
        val publica = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CASTV")
        val sirve = try {
            publica.mkdirs()
            File.createTempFile("castv", ".tmp", publica).delete()
            true
        } catch (e: Exception) { false }
        if (sirve) return publica
        val propia = File(getExternalFilesDir(null) ?: filesDir, INBOX)
        propia.mkdirs()
        return propia
    }
}
