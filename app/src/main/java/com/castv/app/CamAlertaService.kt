package com.castv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer

/**
 * [CAMARAS-ALERTA-1a] Vigila UNA cámara y avisa si hay movimiento. libvlc dibuja el flujo ligero en un ImageReader
 * (sin pantalla) y se comparan unas 2 imágenes por segundo. No guarda imágenes.
 */
class CamAlertaService : Service() {
    private val ui = Handler(Looper.getMainLooper())
    private var hilo: HandlerThread? = null
    private var reader: ImageReader? = null
    private var vlc: LibVLC? = null
    private var player: MediaPlayer? = null
    private var wake: PowerManager.WakeLock? = null
    private var cam: Cameras.Cam? = null
    private var umbral = 0.04f
    private var turno = 0

    @Volatile private var ultimoCuadro = 0L
    private var antes: IntArray? = null
    private var vistos = 0
    private var ultimaMirada = 0L
    private var ultimoAviso = 0L
    private var falloAnotado = false
    private var estado = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val c = Cameras.find(this, intent.getStringExtra("cam_id"))
        try {
            crearCanales()
            val n = fija("Conectando…", c?.name ?: "")
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID_FIJA, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID_FIJA, n)
        } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA inicio", e); stopSelf(); return START_NOT_STICKY }
        if (c == null) { stopSelf(); return START_NOT_STICKY }
        soltar()
        cam = c
        activa = c.id
        umbral = when (intent.getIntExtra("sens", 1)) { 0 -> 0.08f; 2 -> 0.015f; else -> 0.04f }
        try {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:alerta").also { it.acquire(12 * 60 * 60 * 1000L) }
        } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA wake", e) }
        conectar()
        return START_NOT_STICKY
    }

    private fun conectar() {
        val c = cam ?: return
        cerrarVideo()
        val mi = turno
        val app = applicationContext
        Thread {
            val usar = if (Cameras.hasSub(c)) CamRemoto.conCalidad(c, true) else c
            val ruta = try { CamRemoto.ruta(app, usar, 1500).route } catch (e: Throwable) { Cameras.resolve(usar) }
            ui.post { if (mi == turno) abrir(usar, ruta) }
        }.start()
    }

    private fun abrir(c: Cameras.Cam, r: Cameras.Route) {
        try {
            val h = HandlerThread("cam-alerta").also { it.start() }
            hilo = h
            val rd = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 3)
            reader = rd
            rd.setOnImageAvailableListener({ mirar(it) }, Handler(h.looper))
            val lib = vlc ?: LibVLC(applicationContext, arrayListOf("--rtsp-tcp", "--vout=android-display",
                "--android-display-chroma", "RV32")).also { vlc = it }
            val p = MediaPlayer(lib)
            player = p
            val vout = p.vlcVout
            vout.setVideoSurface(rd.surface, null)
            vout.setWindowSize(W, H)
            vout.attachViews()
            val m = Media(lib, Uri.parse(Cameras.urlFor(c, r)))
            m.setHWDecoderEnabled(false, false)
            m.addOption(":no-audio")
            m.addOption(":network-caching=600")
            if (c.user.isNotEmpty()) {
                m.addOption(":rtsp-user=" + c.user)
                m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
            }
            p.media = m
            m.release()
            p.play()
            ultimoCuadro = SystemClock.elapsedRealtime()
            DebugLog.add("CAMARA-ALERTA: conectando")
            vigia(turno)
        } catch (e: Throwable) {
            DebugLog.add("CAMARA-ALERTA abrir: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
            poner("No se pudo abrir la cámara")
        }
    }

    /** Si pasan 20 s sin imágenes, lo dice y vuelve a conectar. */
    private fun vigia(mi: Int) {
        ui.postDelayed({
            if (mi == turno) {
                if (SystemClock.elapsedRealtime() - ultimoCuadro > 20_000L) {
                    DebugLog.add("CAMARA-ALERTA: 20 s sin imagen, se reconecta")
                    poner("Sin imagen; reintentando")
                    conectar()
                } else vigia(mi)
            }
        }, 5_000L)
    }

    private fun mirar(r: ImageReader) {
        var img: Image? = null
        try {
            img = r.acquireLatestImage() ?: return
            val ahora = SystemClock.elapsedRealtime()
            ultimoCuadro = ahora
            if (ahora - ultimaMirada < 500L) return
            ultimaMirada = ahora
            val plano = img.planes[0]
            val buf = plano.buffer
            val luz = IntArray(COLS * FILAS)
            var suma = 0L
            for (y in 0 until FILAS) for (x in 0 until COLS) {
                val p = (y * H / FILAS) * plano.rowStride + (x * W / COLS) * plano.pixelStride
                val v = ((buf.get(p).toInt() and 255) + 2 * (buf.get(p + 1).toInt() and 255) + (buf.get(p + 2).toInt() and 255)) / 4
                luz[y * COLS + x] = v
                suma += v
            }
            val previa = antes
            antes = luz
            vistos++
            if (vistos == 1) { DebugLog.add("CAMARA-ALERTA: primera imagen"); ui.post { poner("Vigilando") } }
            if (previa == null || vistos < 8) return
            // se descuenta el cambio de luz general (nube, foco, modo noche)
            val media = (suma / luz.size).toInt() - previa.average().toInt()
            var cambiados = 0
            for (i in luz.indices) if (Math.abs(luz[i] - previa[i] - media) > 25) cambiados++
            if (cambiados > luz.size * umbral && (ultimoAviso == 0L || ahora - ultimoAviso > 60_000L)) {
                ultimoAviso = ahora
                DebugLog.add("CAMARA-ALERTA: movimiento (" + (cambiados * 100 / luz.size) + " %)")
                ui.post { avisar() }
            }
        } catch (e: Throwable) {
            if (!falloAnotado) {
                falloAnotado = true
                DebugLog.add("CAMARA-ALERTA imagen: " + e.javaClass.simpleName + ": " + (e.message ?: ""))
            }
        } finally { img?.close() }
    }

    private fun crearCanales() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANAL, "Vigilancia de cámara", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CANAL_AVISO, "Movimiento en cámaras", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun fija(titulo: String, texto: String): Notification {
        val stop = PendingIntent.getService(this, ID_FIJA, Intent(this, CamAlertaService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CANAL)
            .setContentTitle("CASTV: $titulo")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Detener", stop)
            .build()
    }

    private fun poner(titulo: String) {
        if (titulo == estado || cam == null) return
        estado = titulo
        getSystemService(NotificationManager::class.java).notify(ID_FIJA, fija(titulo, cam?.name ?: ""))
    }

    private fun avisar() {
        val c = cam ?: return
        try {
            val ver = PendingIntent.getActivity(this, ID_AVISO,
                Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(this, CANAL_AVISO)
                .setContentTitle("Movimiento en " + c.name)
                .setContentText("Toca para ver la cámara")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(ver)
                .build()
            getSystemService(NotificationManager::class.java).notify(ID_AVISO, n)
        } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA aviso", e) }
    }

    private fun cerrarVideo() {
        turno++
        try { player?.let { it.stop(); it.vlcVout.detachViews(); it.release() } } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA cerrar: " + e.javaClass.simpleName) }
        player = null
        try { reader?.close() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA lector: " + e.javaClass.simpleName) }
        reader = null
        hilo?.quitSafely()
        hilo = null
        antes = null
        vistos = 0
    }

    private fun soltar() {
        cerrarVideo()
        ui.removeCallbacksAndMessages(null)
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA wake", e) }
        wake = null
        estado = ""
        falloAnotado = false
        ultimoAviso = 0L
    }

    override fun onDestroy() {
        soltar()
        try { vlc?.release() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA vlc: " + e.javaClass.simpleName) }
        vlc = null
        activa = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.castv.app.ALERTA_STOP"
        private const val CANAL = "castv_alerta"
        private const val CANAL_AVISO = "castv_alerta_aviso"
        private const val ID_FIJA = 7311
        private const val ID_AVISO = 7312
        private const val W = 320
        private const val H = 180
        private const val COLS = 64
        private const val FILAS = 36

        /** Id de la cámara vigilada, o null. */
        @Volatile var activa: String? = null
            private set

        fun start(ctx: Context, camId: String, sens: Int) {
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, CamAlertaService::class.java).putExtra("cam_id", camId).putExtra("sens", sens))
        }

        fun stop(ctx: Context) {
            activa = null
            ctx.stopService(Intent(ctx, CamAlertaService::class.java))
        }
    }
}
