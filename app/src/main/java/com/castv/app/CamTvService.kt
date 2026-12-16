package com.castv.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.core.app.NotificationCompat

/** [CAMTEL-1] La cámara del teléfono en vivo en la TV: Camera2 › H.264 › TS, por el mismo canal en memoria que
 *  «Duplicar pantalla» (/mirror). Solo video. No se graba nada. */
class CamTvService : Service() {

    companion object {
        const val ACTION_START = "com.castv.app.CAMTV_START"
        const val ACTION_STOP = "com.castv.app.CAMTV_STOP"
        const val EXTRA_FRONT = "front"
        private const val CHANNEL = "castv_camtv"
        private const val NOTIF_ID = 5707

        fun start(ctx: Context, front: Boolean) {
            val i = Intent(ctx, CamTvService::class.java).setAction(ACTION_START).putExtra(EXTRA_FRONT, front)
            androidx.core.content.ContextCompat.startForegroundService(ctx, i)
        }

        fun stop(ctx: Context) {
            try { ctx.startService(Intent(ctx, CamTvService::class.java).setAction(ACTION_STOP)) }
            catch (e: Exception) { DebugLog.err("CAMTEL parar", e) }
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var camThread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var running = false
    private var bitrate = 0
    private var low = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopCam("botón Detener")
            return START_NOT_STICKY
        }
        try {
            showForeground()
            if (!running) begin(intent.getBooleanExtra(EXTRA_FRONT, false))
        } catch (e: Exception) {
            DebugLog.err("CAMTEL iniciar", e)
            toast("❌ No se pudo abrir la cámara: ${e.message ?: e.javaClass.simpleName}")
            stopCam("error al iniciar")
        }
        return START_NOT_STICKY
    }

    private fun showForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Cámara en la TV", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, NOTIF_ID,
            Intent(this, CamTvService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("● CASTV: la cámara se está viendo en la TV")
            .setContentText("Toca «Detener» para apagar la cámara")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Detener", stop)
            .build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        else startForeground(NOTIF_ID, n)
    }

    @SuppressLint("MissingPermission")
    private fun begin(front: Boolean) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            throw IllegalStateException("sin permiso de cámara")
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }
            ?: throw IllegalStateException("este teléfono no tiene esa cámara")
        val ch = cm.getCameraCharacteristics(id)
        val q = ScreenMirror.quality(this)
        val maxH = intArrayOf(480, 720, 1080)[q]
        val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(MediaCodec::class.java)?.toList().orEmpty()
        val size: Size = sizes.filter { it.height <= maxH && it.width * 9 == it.height * 16 }.maxByOrNull { it.width }
            ?: sizes.filter { it.height <= maxH && it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: throw IllegalStateException("la cámara no da un tamaño compatible")
        val fps: Range<Int>? = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper == 30 }?.maxByOrNull { it.lower }
        bitrate = intArrayOf(2_000_000, 4_000_000, 7_000_000)[q]

        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = c
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val s = c.createInputSurface()
        surface = s
        c.start()

        val mux = MirrorTs(false) { chunk, key -> MirrorFile.append(chunk, key); MirrorHls.append(chunk, key); MirrorHub.publish(chunk, key) }
        running = true
        ScreenMirror.camera = this
        ScreenMirror.active = true
        worker = Thread { drain(c, mux) }.apply { isDaemon = true; start() }
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:camtv").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        } catch (e: Exception) { DebugLog.err("CAMTEL candado", e) }

        val t = HandlerThread("castv-camtv").apply { start() }
        camThread = t
        val h = Handler(t.looper)
        cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                synchronized(this@CamTvService) {
                    if (!running) { d.close(); return }
                    camera = d
                }
                try { capture(d, s, fps, h) } catch (e: Exception) { fail("sesión: ${e.message}") }
            }
            override fun onDisconnected(d: CameraDevice) { d.close(); fail("otra app tomó la cámara") }
            override fun onError(d: CameraDevice, error: Int) { d.close(); fail("error $error de la cámara") }
        }, h)
        DebugLog.add("CAMTEL: ${if (front) "frontal" else "trasera"} ${size.width}x${size.height} a ${bitrate / 1000} kbps")
        ui.postDelayed(guard, 30_000L)
        sendToTv()
    }

    @Suppress("DEPRECATION")
    private fun capture(d: CameraDevice, s: Surface, fps: Range<Int>?, h: Handler) {
        d.createCaptureSession(listOf(s), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(cs: CameraCaptureSession) {
                try {
                    synchronized(this@CamTvService) {
                        if (!running) return
                        session = cs
                        val r = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                        r.addTarget(s)
                        if (fps != null) r.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                        cs.setRepeatingRequest(r.build(), null, h)
                    }
                } catch (e: Exception) { fail("captura: ${e.message}") }
            }
            override fun onConfigureFailed(cs: CameraCaptureSession) { fail("la cámara no aceptó el formato") }
        }, h)
    }

    private fun drain(c: MediaCodec, mux: MirrorTs) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val i = c.dequeueOutputBuffer(info, 200_000L)
                if (i < 0) continue
                val buf = c.getOutputBuffer(i)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size)
                    buf.get(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) mux.setConfig(bytes)
                    else mux.writeFrame(bytes, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
                c.releaseOutputBuffer(i, false)
            }
        } catch (e: Exception) {
            if (running) { DebugLog.err("CAMTEL codificador", e); fail("el codificador se detuvo") }
        }
    }

    fun keyFrame() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: Exception) { DebugLog.err("CAMTEL clave", e) }
    }

    /** Guardián de batería y calor (mismo ajuste y umbrales que el espejo): baja al 60 % y se recupera solo. */
    private val guard = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                val on = getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("guardian", false)
                val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
                val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
                val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10
                val severe = Build.VERSION.SDK_INT >= 29 &&
                    (getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
                val bad = (pct <= 20 && !plugged) || temp >= 42 || severe
                val good = (pct >= 22 || plugged) && temp < 40 && !severe
                val next = on && (bad || (low && !good))
                if (next != low) {
                    codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, if (next) bitrate / 5 * 3 else bitrate) })
                    low = next
                    DebugLog.add("GUARDIAN cámara: ${if (next) "calidad reducida" else "calidad normal"}")
                    if (next) toast("🔋 Batería baja o teléfono caliente: bajé la calidad de la cámara")
                }
            } catch (e: Exception) { DebugLog.err("GUARDIAN cámara", e) }
            ui.postDelayed(this, 30_000L)
        }
    }

    private fun sendToTv() {
        Thread {
            val tv = TvController.tvIp
            val phone = try { CastvNet.localIpAddress(tv) } catch (e: Exception) { null }
            if (tv == null || phone == null) { fail("no hay TV elegida o no hay Wi-Fi"); return@Thread }
            val ok = TvController.setUriAndPlay(TvSend.mirrorUrl(phone), "Cámara del teléfono", "video/mp2t", false)
            if (!running) return@Thread
            if (ok) toast("📺 Cámara en la TV (puede tardar unos segundos)") else fail("la TV no aceptó el video")
        }.apply { isDaemon = true; start() }
    }

    private fun fail(motivo: String) {
        ui.post {
            if (running) { toast("❌ Cámara detenida: $motivo"); stopCam(motivo) }
        }
    }

    private fun stopCam(motivo: String) {
        val wasRunning = synchronized(this) {
            val estaba = running
            running = false
            // primero la cámara: queda libre de una vez
            try { session?.close() } catch (e: Exception) { DebugLog.err("CAMTEL sesión", e) }
            session = null
            try { camera?.close() } catch (e: Exception) { DebugLog.err("CAMTEL cerrar", e) }
            camera = null
            estaba
        }
        ui.removeCallbacks(guard)
        if (wasRunning) {
            DebugLog.add("CAMTEL: detenida ($motivo)")
            ScreenMirror.active = false
            ScreenMirror.camera = null
            MirrorHub.closeAll()
            MirrorFile.reset()
            MirrorHls.reset()
        }
        try { worker?.join(600) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
        worker = null
        try { codec?.stop() } catch (e: Exception) { DebugLog.err("CAMTEL parar codificador", e) }
        try { codec?.release() } catch (e: Exception) { DebugLog.err("CAMTEL soltar codificador", e) }
        codec = null
        surface?.release()
        surface = null
        camThread?.quitSafely()
        camThread = null
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { DebugLog.err("CAMTEL candado", e) }
        wake = null
        low = false
        if (wasRunning) Thread { try { TvController.stop() } catch (e: Exception) { DebugLog.err("CAMTEL TV", e) } }.apply { isDaemon = true; start() }
        stopForeground(true)
        stopSelf()
    }

    private fun toast(msg: String) {
        ui.post { android.widget.Toast.makeText(applicationContext, msg, android.widget.Toast.LENGTH_LONG).show() }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopCam("se cerró la app")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (running) stopCam("servicio destruido")
        super.onDestroy()
    }
}
