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
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.core.app.NotificationCompat

/** [CAMTEL-1] La cámara del teléfono en vivo en la TV: Camera2 › H.264 › TS, por el mismo canal en memoria que
 *  «Duplicar pantalla» (/mirror). [CAMTEL-2] Micrófono opcional (AAC). No se graba nada. */
class CamTvService : Service() {

    companion object {
        const val ACTION_START = "com.castv.app.CAMTV_START"
        const val ACTION_STOP = "com.castv.app.CAMTV_STOP"
        const val EXTRA_FRONT = "front"
        private const val CHANNEL = "castv_camtv"
        private const val NOTIF_ID = 5707
        private const val ACTION_SWITCH = "com.castv.app.CAMTV_SWITCH"
        private const val ACTION_TORCH = "com.castv.app.CAMTV_TORCH"

        /** true con la linterna encendida. */
        @Volatile var torchOn = false
            private set

        fun switchCamera(ctx: Context) = send(ctx, ACTION_SWITCH)

        fun toggleTorch(ctx: Context) = send(ctx, ACTION_TORCH)

        private fun send(ctx: Context, action: String) {
            try { ctx.startService(Intent(ctx, CamTvService::class.java).setAction(action)) }
            catch (e: Exception) { DebugLog.err("CAMTEL control", e) }
        }
        private const val EXTRA_MIC = "mic"

        /** true mientras el micrófono está abierto. */
        @Volatile var micOn = false
            private set

        fun start(ctx: Context, front: Boolean, mic: Boolean) {
            val i = Intent(ctx, CamTvService::class.java).setAction(ACTION_START).putExtra(EXTRA_FRONT, front).putExtra(EXTRA_MIC, mic)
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
    private var mic: AudioRecord? = null
    private var audioWorker: Thread? = null
    @Volatile private var ptsOffsetUs = 0L   // para que video y audio usen el mismo reloj
    private var usingFront = false
    private var fpsRange: Range<Int>? = null
    private var camHandler: Handler? = null
    private var camGen = 0              // ignora avisos de una cámara ya cerrada
    @Volatile private var opening = false
    private var gl: CamGl? = null              // [CAMTEL-4]
    private var encSurface: Surface? = null
    private var rotation: OrientationEventListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) {
            stopCam("botón Detener")
            return START_NOT_STICKY
        }
        if (intent.action == ACTION_SWITCH || intent.action == ACTION_TORCH) {
            if (!running) stopSelf()
            else try {
                if (intent.action == ACTION_SWITCH) doSwitch() else doTorch()
            } catch (e: Exception) {
                DebugLog.err("CAMTEL control", e)
                if (opening) fail("no se pudo cambiar de cámara") else toast("❌ No se pudo usar la linterna")
            }
            return START_NOT_STICKY
        }
        try {
            if (!running) {
                val withMic = intent.getBooleanExtra(EXTRA_MIC, false) &&
                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                showForeground(withMic)
                begin(intent.getBooleanExtra(EXTRA_FRONT, false), withMic)
            }
        } catch (e: Exception) {
            DebugLog.err("CAMTEL iniciar", e)
            toast("❌ No se pudo abrir la cámara: ${e.message ?: e.javaClass.simpleName}")
            stopCam("error al iniciar")
        }
        return START_NOT_STICKY
    }

    private fun showForeground(withMic: Boolean) {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Cámara en la TV", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, NOTIF_ID,
            Intent(this, CamTvService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(if (withMic) "● CASTV: cámara y micrófono en la TV" else "● CASTV: la cámara se está viendo en la TV")
            .setContentText("Toca «Detener» para apagar la cámara")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Detener", stop)
            .addAction(android.R.drawable.ic_menu_rotate, "Cambiar cámara", control(ACTION_SWITCH, NOTIF_ID + 1))
            .addAction(android.R.drawable.ic_menu_view, "Linterna", control(ACTION_TORCH, NOTIF_ID + 2))
            .build()
        if (Build.VERSION.SDK_INT >= 30) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
            (if (withMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0))
        else startForeground(NOTIF_ID, n)
    }

    private fun control(action: String, code: Int): PendingIntent = PendingIntent.getService(this, code,
        Intent(this, CamTvService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun cameraId(cm: CameraManager, front: Boolean): String? {
        val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }
    }

    private fun sizesOf(cm: CameraManager, id: String): List<Size> =
        cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(MediaCodec::class.java)?.toList().orEmpty()

    @SuppressLint("MissingPermission")
    private fun begin(front: Boolean, withMic: Boolean) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            throw IllegalStateException("sin permiso de cámara")
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cameraId(cm, front) ?: throw IllegalStateException("este teléfono no tiene esa cámara")
        val q = ScreenMirror.quality(this)
        val maxH = intArrayOf(480, 720, 1080)[q]
        // un tamaño que sirva a las dos cámaras, para cambiar sin rehacer el video
        val own = sizesOf(cm, id)
        val other = cameraId(cm, !front)?.let { sizesOf(cm, it) }.orEmpty()
        val sizes = own.filter { it in other && it.height <= maxH && it.width * 9 == it.height * 16 }.ifEmpty { own }
        val size: Size = sizes.filter { it.height <= maxH && it.width * 9 == it.height * 16 }.maxByOrNull { it.width }
            ?: sizes.filter { it.height <= maxH && it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: throw IllegalStateException("la cámara no da un tamaño compatible")
        bitrate = intArrayOf(2_000_000, 4_000_000, 7_000_000)[q]

        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, 30)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec = c
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val enc = c.createInputSurface()
        encSurface = enc
        c.start()
        val g = CamGl(size.width, size.height, enc)
        val turned = g.start()
        if (turned != null) {
            gl = g
            surface = turned
            watchRotation(g)
        } else {
            g.release()
            surface = enc
            DebugLog.add("CAMTEL: sin OpenGL, la imagen va sin giro (teléfono en horizontal)")
        }

        val rec = if (withMic) openMic() else null
        val mux = MirrorTs(rec != null) { chunk, key -> MirrorFile.append(chunk, key); MirrorHls.append(chunk, key); MirrorHub.publish(chunk, key) }
        running = true
        ScreenMirror.camera = this
        ScreenMirror.active = true
        worker = Thread { drain(c, mux) }.apply { isDaemon = true; start() }
        if (rec != null) startAudio(rec, mux)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:camtv").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        } catch (e: Exception) { DebugLog.err("CAMTEL candado", e) }

        val t = HandlerThread("castv-camtv").apply { start() }
        camThread = t
        val h = Handler(t.looper)
        camHandler = h
        openCam(cm, id, front)
        DebugLog.add("CAMTEL: ${if (front) "frontal" else "trasera"} ${size.width}x${size.height} a ${bitrate / 1000} kbps")
        ui.postDelayed(guard, 30_000L)
        sendToTv()
    }

    @SuppressLint("MissingPermission")
    private fun openCam(cm: CameraManager, id: String, front: Boolean) {
        val s = surface ?: return
        val h = camHandler ?: return
        val ch = cm.getCameraCharacteristics(id)
        usingFront = front
        gl?.front = front
        gl?.sensor = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        fpsRange = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper == 30 }?.maxByOrNull { it.lower }
        ptsOffsetUs = if (ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME)
            (SystemClock.elapsedRealtimeNanos() - System.nanoTime()) / 1000L else 0L
        opening = true
        val gen = ++camGen
        cm.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                synchronized(this@CamTvService) {
                    if (!running || gen != camGen) { d.close(); return }
                    camera = d
                }
                try { capture(d, s, h, gen) } catch (e: Exception) { fail("sesión: ${e.message}") }
            }
            override fun onDisconnected(d: CameraDevice) { d.close(); if (gen == camGen) fail("otra app tomó la cámara") }
            override fun onError(d: CameraDevice, error: Int) { d.close(); if (gen == camGen) fail("error $error de la cámara") }
        }, h)
    }

    /** Sigue el giro del teléfono, aunque la app esté en segundo plano. */
    private fun watchRotation(g: CamGl) {
        val l = object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees == ORIENTATION_UNKNOWN) return
                val diff = Math.abs(((degrees - g.device + 540) % 360) - 180)
                if (diff > 60) g.device = ((degrees + 45) / 90 * 90) % 360   // margen para que no parpadee
            }
        }
        if (l.canDetectOrientation()) l.enable()
        rotation = l
    }

    private fun doSwitch() {
        if (opening) return
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val front = !usingFront
        val id = cameraId(cm, front) ?: run { toast("Este teléfono no tiene otra cámara"); return }
        synchronized(this) {
            session?.close()
            session = null
            camera?.close()
            camera = null
        }
        torchOn = false
        openCam(cm, id, front)
        keyFrame()
    }

    private fun doTorch() {
        if (opening) return
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val d = camera ?: return
        val cs = session ?: return
        val s = surface ?: return
        if (cm.getCameraCharacteristics(d.id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) {
            toast("Esta cámara no tiene linterna")
            return
        }
        torchOn = !torchOn
        repeatRequest(d, cs, s)
    }

    private fun repeatRequest(d: CameraDevice, cs: CameraCaptureSession, s: Surface) {
        val r = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        r.addTarget(s)
        fpsRange?.let { r.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        r.set(CaptureRequest.FLASH_MODE, if (torchOn) CaptureRequest.FLASH_MODE_TORCH else CaptureRequest.FLASH_MODE_OFF)
        cs.setRepeatingRequest(r.build(), null, camHandler)
    }

    @Suppress("DEPRECATION")
    private fun capture(d: CameraDevice, s: Surface, h: Handler, gen: Int) {
        d.createCaptureSession(listOf(s), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(cs: CameraCaptureSession) {
                try {
                    synchronized(this@CamTvService) {
                        if (!running || gen != camGen) return
                        session = cs
                        repeatRequest(d, cs, s)
                        opening = false
                    }
                } catch (e: Exception) { fail("captura: ${e.message}") }
            }
            override fun onConfigureFailed(cs: CameraCaptureSession) { if (gen == camGen) fail("la cámara no aceptó el formato") }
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
                    else mux.writeFrame(bytes, info.presentationTimeUs - ptsOffsetUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
                c.releaseOutputBuffer(i, false)
            }
        } catch (e: Exception) {
            if (running) { DebugLog.err("CAMTEL codificador", e); fail("el codificador se detuvo") }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        var r: AudioRecord? = null
        return try {
            val min = AudioRecord.getMinBufferSize(44100, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            r = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, 44100, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 2)
            r.startRecording()
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("ocupado")
            mic = r
            micOn = true
            r
        } catch (e: Exception) {
            DebugLog.err("CAMTEL micrófono", e)
            r?.release()
            toast("⚠️ No se pudo usar el micrófono: va solo la imagen")
            null
        }
    }

    /** Micrófono › AAC › ADTS › TS, en memoria. */
    private fun startAudio(rec: AudioRecord, mux: MirrorTs) {
        audioWorker = Thread {
            var aac: MediaCodec? = null
            try {
                val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1)
                f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                f.setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
                val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                aac = enc
                enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                enc.start()
                val pcm = ByteArray(4096)
                val info = MediaCodec.BufferInfo()
                while (running) {
                    val n = rec.read(pcm, 0, pcm.size)
                    if (n < 0) break
                    if (n == 0) continue
                    val ts = System.nanoTime() / 1000L - (n / 2L) * 1_000_000L / 44100
                    val ii = enc.dequeueInputBuffer(20_000L)
                    if (ii >= 0) {
                        val ib = enc.getInputBuffer(ii)
                        if (ib != null) {
                            ib.clear()
                            ib.put(pcm, 0, n)
                            enc.queueInputBuffer(ii, 0, n, ts, 0)
                        }
                    }
                    while (running) {
                        val oi = enc.dequeueOutputBuffer(info, 0L)
                        if (oi < 0) break
                        val ob = enc.getOutputBuffer(oi)
                        if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val frame = ByteArray(7 + info.size)
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            ob.get(frame, 7, info.size)
                            val len = frame.size
                            frame[0] = 0xFF.toByte()
                            frame[1] = 0xF1.toByte()
                            frame[2] = 0x50.toByte()                        // LC, 44100 Hz
                            frame[3] = (0x40 or (len shr 11)).toByte()      // 1 canal
                            frame[4] = ((len shr 3) and 0xff).toByte()
                            frame[5] = (((len and 7) shl 5) or 0x1F).toByte()
                            frame[6] = 0xFC.toByte()
                            mux.writeAudio(frame, info.presentationTimeUs)
                        }
                        enc.releaseOutputBuffer(oi, false)
                    }
                }
            } catch (e: Exception) {
                if (running) { DebugLog.err("CAMTEL sonido", e); toast("⚠️ El sonido se detuvo") }
            } finally {
                try { rec.release() } catch (e: Exception) { DebugLog.err("CAMTEL soltar micrófono", e) }
                micOn = false
                try { aac?.release() } catch (e: Exception) { DebugLog.err("CAMTEL soltar AAC", e) }
            }
        }.apply { isDaemon = true; start() }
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
        // el micrófono también se suelta de una vez
        try { mic?.stop() } catch (e: Exception) { DebugLog.err("CAMTEL parar micrófono", e) }
        try { audioWorker?.join(600) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
        if (audioWorker == null) mic?.release()
        audioWorker = null
        mic = null
        micOn = false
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
        rotation?.disable()
        rotation = null
        gl?.release()
        gl = null
        surface = null
        encSurface?.release()
        encSurface = null
        camThread?.quitSafely()
        camThread = null
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { DebugLog.err("CAMTEL candado", e) }
        wake = null
        low = false
        torchOn = false
        opening = false
        camHandler = null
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
