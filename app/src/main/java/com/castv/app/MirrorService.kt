package com.castv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat

/** [ESPEJO-1] Duplicar la pantalla en la TV: captura la pantalla (MediaProjection), la codifica en H.264 (MediaCodec),
 *  la empaqueta en TS ([MirrorTs]) y la reparte por el servidor del teléfono ([MirrorHub] › /mirror/pantalla.ts).
 *  Después le manda esa URL a la TV por el mismo camino que un canal en vivo (`TvController.setUriAndPlay`, R15: sin valores fijos de una TV).
 *  Video solo, sin sonido (el sonido sigue en el teléfono). Corre como servicio en primer plano de tipo `mediaProjection`. */
class MirrorService : Service() {

    companion object {
        const val ACTION_START = "com.castv.app.MIRROR_START"
        const val ACTION_STOP = "com.castv.app.MIRROR_STOP"
        private const val CHANNEL = "castv_mirror"
        private const val NOTIF_ID = 7
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var worker: Thread? = null
    private var wake: android.os.PowerManager.WakeLock? = null
    @Volatile private var running = false
    @Volatile private var stopping = false
    private val ui = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMirror("botón Detener")
            return START_NOT_STICKY
        }
        // Android exige llamar a startForeground enseguida
        showForeground()
        if (running) return START_NOT_STICKY   // ya se está duplicando
        stopping = false
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>("data")
        val code = intent?.getIntExtra("code", 0) ?: 0
        if (data == null) {
            DebugLog.add("ESPEJO: sin permiso de captura")
            stopMirror("sin permiso")
            return START_NOT_STICKY
        }
        try {
            begin(code, data)
        } catch (e: Exception) {
            DebugLog.err("ESPEJO iniciar", e)
            toast("❌ No se pudo duplicar la pantalla: ${e.message ?: e.javaClass.simpleName}")
            stopMirror("error al iniciar")
        }
        return START_NOT_STICKY
    }

    private fun showForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Duplicar pantalla", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 7,
            Intent(this, MirrorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("CASTV: duplicando la pantalla en la TV")
            .setContentText("Toca «Detener» para dejar de duplicar")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Detener", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIF_ID, n)
    }

    private fun begin(code: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("el sistema no dio la captura")
        projection = p
        // Android 14: el callback va ANTES de crear la pantalla virtual
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopMirror("el sistema paró la captura") }
        }, ui)

        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        val q = ScreenMirror.quality(this)
        val target = intArrayOf(480, 720, 1080)[q]
        val bitrate = intArrayOf(2_500_000, 4_000_000, 8_000_000)[q]
        val shortSide = minOf(dm.widthPixels, dm.heightPixels).toDouble()
        val scale = minOf(1.0, target / shortSide)
        val w = maxOf(16, (dm.widthPixels * scale).toInt() and 0x0f.inv())   // múltiplos de 16: lo que piden los codificadores
        val h = maxOf(16, (dm.heightPixels * scale).toInt() and 0x0f.inv())

        val c = buildCodec(w, h, bitrate, true) ?: buildCodec(w, h, bitrate, false) ?: throw IllegalStateException("sin codificador H.264")
        codec = c
        val surface = c.createInputSurface()
        c.start()
        val mux = MirrorTs { chunk, key -> MirrorHub.publish(chunk, key) }
        running = true
        ScreenMirror.active = true
        ScreenMirror.service = this
        display = p.createVirtualDisplay("CASTV-espejo", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "castv:mirror").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        } catch (e: Exception) { DebugLog.err("ESPEJO candado", e) }
        DebugLog.add("ESPEJO: capturando ${w}x$h a ${bitrate / 1000} kbps (${ScreenMirror.qualityLabel(this)})")

        worker = Thread { drain(c, mux) }.apply { isDaemon = true; start() }
        sendToTv()
    }

    private fun buildCodec(w: Int, h: Int, bitrate: Int, extras: Boolean): MediaCodec? {
        var c: MediaCodec? = null
        return try {
            val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            f.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (extras) {
                f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                f.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)   // pantalla quieta: repite el último fotograma
            }
            c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c
        } catch (e: Exception) {
            DebugLog.add("ESPEJO: codificador ${if (extras) "con extras" else "simple"} falló: ${e.javaClass.simpleName}: ${e.message}")
            try { c?.release() } catch (x: Exception) { }
            null
        }
    }

    /** Lee los fotogramas codificados y los pasa al empaquetador. */
    private fun drain(c: MediaCodec, mux: MirrorTs) {
        val info = MediaCodec.BufferInfo()
        var frames = 0L
        var lastOut = System.currentTimeMillis()
        try {
            while (running) {
                val i = c.dequeueOutputBuffer(info, 200_000L)
                if (i >= 0) {
                    val buf = c.getOutputBuffer(i)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buf.get(bytes)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            mux.setConfig(bytes)
                        } else {
                            mux.writeFrame(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                            frames++
                            lastOut = System.currentTimeMillis()
                            if (frames == 1L) DebugLog.add("ESPEJO: primer fotograma codificado")
                        }
                    }
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (i == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    // sin salida un buen rato (pantalla quieta y sin repetición): se pide un clave para que la TV no se quede sin imagen
                    if (System.currentTimeMillis() - lastOut > 1500L) { keyFrame(); lastOut = System.currentTimeMillis() }
                }
            }
        } catch (e: Exception) {
            if (running) {
                DebugLog.err("ESPEJO codificador", e)
                toast("❌ La duplicación se detuvo: ${e.message ?: e.javaClass.simpleName}")
                ui.post { stopMirror("error del codificador") }
            }
        }
        DebugLog.add("ESPEJO: fin del codificador ($frames fotogramas)")
    }

    fun keyFrame() {
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            codec?.setParameters(b)
        } catch (e: Exception) { }
    }

    /** Le manda a la TV la dirección del flujo (mismo camino y registro que un canal en vivo). */
    private fun sendToTv() {
        Thread {
            val tv = TvController.tvIp
            val phone = try { CastvNet.localIpAddress(tv) } catch (e: Exception) { null }
            if (tv == null || phone == null) {
                toast("⚠️ No hay TV elegida o no se encontró la IP del teléfono (Más › Elegir TV)")
                ui.post { stopMirror("sin TV o sin IP") }
                return@Thread
            }
            val url = TvSend.mirrorUrl(phone)
            DebugLog.add("ESPEJO: enviando $url a la TV $tv")
            val ok = TvController.setUriAndPlay(url, "Pantalla del teléfono", "video/mp2t", false)
            if (!running) return@Thread
            if (ok) {
                toast("📺 Pantalla en la TV (puede tardar unos segundos)")
            } else {
                toast("❌ La TV no aceptó el flujo de pantalla. Mira el /log (ESPEJO y SOAP).")
                ui.post { stopMirror("la TV no aceptó") }
            }
        }.apply { isDaemon = true; start() }
    }

    @Synchronized
    private fun stopMirror(motivo: String) {
        if (stopping) return
        stopping = true
        val wasRunning = running
        running = false
        DebugLog.add("ESPEJO: detenido ($motivo)")
        ScreenMirror.active = false
        ScreenMirror.service = null
        MirrorHub.closeAll()
        try { display?.release() } catch (e: Exception) { }
        display = null
        try { codec?.stop() } catch (e: Exception) { }
        try { codec?.release() } catch (e: Exception) { }
        codec = null
        try { projection?.stop() } catch (e: Exception) { }
        projection = null
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
        wake = null
        if (wasRunning) Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true; start() }
        try { stopForeground(true) } catch (e: Exception) { }
        stopSelf()
    }

    private fun toast(msg: String) {
        ui.post { try { android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show() } catch (e: Exception) { } }
    }

    override fun onDestroy() {
        if (running) stopMirror("servicio destruido")
        super.onDestroy()
    }
}
