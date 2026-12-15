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
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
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
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat

/** [ESPEJO-1] Duplicar la pantalla en la TV: captura la pantalla (MediaProjection), la codifica en H.264 (MediaCodec),
 *  la empaqueta en TS ([MirrorTs]) y la reparte por el servidor del teléfono ([MirrorHub] › /mirror/pantalla.ts).
 *  Después le manda esa URL a la TV por el mismo camino que un canal en vivo (`TvController.setUriAndPlay`, R15: sin valores fijos de una TV).
 *  [ESPEJO-1b] Con Android 10 o más y el permiso de micrófono (`RECORD_AUDIO`), también manda el sonido que sale del teléfono
 *  (captura de audio interno, AAC en el mismo TS); sin ese permiso o en Android 9 o menos va solo el video.
 *  Apps que no permiten capturar su sonido salen mudas. Corre como servicio en primer plano de tipo `mediaProjection`. */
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
    private var gl: MirrorGl? = null           // [ESPEJO-LLENAR-1] dibuja el recorte 16:9 (solo con «Llenar la TV» y en horizontal)
    private var worker: Thread? = null
    private var audioWorker: Thread? = null   // [ESPEJO-1b]
    private var mux0: MirrorTs? = null         // [ESPEJO-1c] el empaquetador en uso (se conserva al girar)
    private var wake: android.os.PowerManager.WakeLock? = null
    @Volatile private var running = false
    @Volatile private var gen = 0          // [ESPEJO-1c] generación del codificador: al girar se crea uno nuevo y el hilo viejo termina
    private var curW = 0; private var curH = 0; private var curBitrate = 0; private var curDpi = 0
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

        val dm = realMetrics()
        val q = ScreenMirror.quality(this)
        val bitrate = intArrayOf(2_500_000, 4_000_000, 8_000_000)[q]
        val plan = makePlan(dm)   // [ESPEJO-LLENAR-1]
        val w = plan.capW; val h = plan.capH
        curW = w; curH = h; curBitrate = bitrate; curDpi = dm.densityDpi

        val pipe = buildPipe(plan, bitrate) ?: throw IllegalStateException("sin codificador H.264")
        val c = pipe.codec
        codec = c
        gl = pipe.gl
        val surface = pipe.surface
        val audioOn = canCaptureAudio()   // [ESPEJO-1b]
        val mux = MirrorTs(audioOn) { chunk, key -> MirrorFile.append(chunk, key); MirrorHls.append(chunk, key); MirrorHub.publish(chunk, key) }   // [ESPEJO-4] [ROKU-RECEPTOR-5]
        running = true
        ScreenMirror.active = true
        ScreenMirror.service = this
        display = p.createVirtualDisplay("CASTV-espejo", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            wake = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "castv:mirror").apply { setReferenceCounted(false); acquire(4 * 60 * 60 * 1000L) }
        } catch (e: Exception) { DebugLog.err("ESPEJO candado", e) }
        DebugLog.add("ESPEJO: capturando ${w}x$h a ${bitrate / 1000} kbps (${ScreenMirror.qualityLabel(this)})" +
            (if (pipe.gl != null) " · llenar la TV (${if (plan.mode == 2) "automático" else "centro"}): ${pipe.encW}x${pipe.encH}" else ""))

        mux0 = mux
        val g = gen
        worker = Thread { drain(c, mux, g) }.apply { isDaemon = true; start() }
        if (audioOn && Build.VERSION.SDK_INT >= 29) {   // la comprobación de versión va aquí para que el análisis de Android la vea
            try { startAudio(p, mux) } catch (e: Exception) { DebugLog.err("ESPEJO sonido", e) }   // sin sonido pero con video: el TS lo declara y llegan paquetes sin audio
        }
        sendToTv()
    }

    private fun realMetrics(): DisplayMetrics {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm
    }

    /** Tamaño de la captura según la calidad elegida: el lado corto baja a 480, 720 o 1080 y todo en múltiplos de 16.
     *  [ESPEJO-3] Además el lado largo no pasa de 854, 1280 o 1920 (la caja 480p, 720p o 1080p): un teléfono alto (720×1600)
     *  daba un video más alto que lo que muchas TV decodifican; ahora sale 576×1280 en «Media». */
    private fun captureSize(dm: DisplayMetrics): Pair<Int, Int> {
        val q = ScreenMirror.quality(this)
        val target = intArrayOf(480, 720, 1080)[q]
        val longTarget = intArrayOf(854, 1280, 1920)[q]
        val scale = minOf(1.0, target / minOf(dm.widthPixels, dm.heightPixels).toDouble(),
            longTarget / maxOf(dm.widthPixels, dm.heightPixels).toDouble())
        val w = maxOf(16, (dm.widthPixels * scale).toInt() and 0x0f.inv())
        val h = maxOf(16, (dm.heightPixels * scale).toInt() and 0x0f.inv())
        return Pair(w, h)
    }

    /** [ESPEJO-LLENAR-1] Tamaño de la pantalla virtual (cap) y del codificador (enc). Con «Llenar la TV» y la pantalla en horizontal,
     *  el codificador es 16:9 y [MirrorGl] le dibuja solo el centro; si no, enc = cap y todo va directo como siempre. */
    private class Plan(val capW: Int, val capH: Int, val encW: Int, val encH: Int, val mode: Int)

    private class Pipe(val codec: MediaCodec, val surface: android.view.Surface, val gl: MirrorGl?, val encW: Int, val encH: Int)

    private fun makePlan(dm: DisplayMetrics): Plan {
        val (w, h) = captureSize(dm)
        val mode = ScreenMirror.fillMode(this)
        if (mode != 0 && w > h) {
            val ew: Int
            val eh: Int
            if (mode == 2) {   // [ESPEJO-LLENAR-2] Automático: salida 16:9 al menos tan grande como la pantalla (el video se ajusta dentro, sin cortarlo)
                if (w * 9 >= h * 16) { ew = w; eh = (w * 9 / 16) and 0x0f.inv() }
                else { eh = h; ew = (h * 16 / 9) and 0x0f.inv() }
            } else if (w * 9 >= h * 16) { eh = h; ew = (h * 16 / 9) and 0x0f.inv() }   // Centro 16:9, más ancha que 16:9: se recorta a los lados
            else { ew = w; eh = (w * 9 / 16) and 0x0f.inv() }                           // más cuadrada que 16:9: se recorta arriba y abajo
            if (ew >= 16 && eh >= 16 && (mode == 2 || ew != w || eh != h)) return Plan(w, h, ew, eh, mode)
        }
        return Plan(w, h, w, h, 0)
    }

    /** [ESPEJO-LLENAR-1] Crea el codificador del plan y la superficie a la que dibuja la pantalla virtual. Sin recorte es la entrada
     *  del codificador (camino de siempre); con recorte pasa por [MirrorGl] y, si OpenGL falla, vuelve al camino sin recorte. */
    private fun buildPipe(plan: Plan, bitrate: Int): Pipe? {
        val ew = plan.encW; val eh = plan.encH
        val c = buildCodec(ew, eh, bitrate, true) ?: buildCodec(ew, eh, bitrate, false) ?: return null
        val surface = c.createInputSurface()
        c.start()
        if (plan.mode == 0) return Pipe(c, surface, null, ew, eh)
        val g = MirrorGl(plan.capW, plan.capH, ew, eh, surface, plan.mode)
        val gin = if (g.start()) g.input else null
        if (gin != null) return Pipe(c, gin, g, ew, eh)
        DebugLog.add("ESPEJO: «Llenar la TV» no pudo usar OpenGL; se duplica sin recorte")
        try { g.release() } catch (e: Exception) { }
        try { c.stop() } catch (e: Exception) { }
        try { c.release() } catch (e: Exception) { }
        return buildPipe(Plan(plan.capW, plan.capH, plan.capW, plan.capH, 0), bitrate)
    }

    /** [ESPEJO-1c] Al girar el teléfono la pantalla virtual y el codificador se rehacen con el tamaño nuevo y el flujo sigue
     *  (el siguiente fotograma clave lleva el SPS y PPS nuevos). Si la TV no acepta el cambio de tamaño en vivo, vuelve a empezar al reconectar. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!running) return
        Thread { try { rebuildForRotation() } catch (e: Exception) { DebugLog.err("ESPEJO girar", e) } }.apply { isDaemon = true; start() }
    }

    @Synchronized
    private fun rebuildForRotation() {
        if (!running || stopping) return
        val dm = realMetrics()
        val plan = makePlan(dm)   // [ESPEJO-LLENAR-1]
        val w = plan.capW; val h = plan.capH
        if (w == curW && h == curH) return
        val mux = mux0 ?: return
        val old = codec ?: return
        DebugLog.add("ESPEJO: giro, ${curW}x$curH › ${w}x$h")
        gen++                       // el hilo del codificador viejo sale solo
        try { worker?.join(600) } catch (e: InterruptedException) { }
        val pipe = buildPipe(plan, curBitrate)
        if (pipe == null) { DebugLog.add("ESPEJO: no se pudo rehacer el codificador al girar"); return }
        val nc = pipe.codec
        codec = nc
        val oldGl = gl
        gl = pipe.gl
        try {
            display?.resize(w, h, dm.densityDpi)
            display?.setSurface(pipe.surface)
        } catch (e: Exception) { DebugLog.err("ESPEJO girar pantalla virtual", e) }
        curW = w; curH = h
        try { oldGl?.release() } catch (e: Exception) { }   // [ESPEJO-LLENAR-1] antes de parar el codificador viejo
        try { old.stop() } catch (e: Exception) { }
        try { old.release() } catch (e: Exception) { }
        val g = gen
        worker = Thread { drain(nc, mux, g) }.apply { isDaemon = true; start() }
    }

    /** [ESPEJO-1b] ¿Se puede capturar el sonido del teléfono? Android 10 o más y permiso de micrófono concedido. */
    private fun canCaptureAudio(): Boolean =
        Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** [ESPEJO-1b] Sonido interno (música, videos, juegos) › AAC › ADTS › TS. Mismo reloj que el video (hora del sistema en µs). */
    @RequiresApi(29)
    private fun startAudio(p: MediaProjection, mux: MirrorTs) {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val rate = 44100
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord.Builder()
            .setAudioPlaybackCaptureConfig(cfg)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(minBuf, 16384) * 2)
            .build()
        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 2)
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        af.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        val aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        aac.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aac.start()
        rec.startRecording()
        DebugLog.add("ESPEJO: sonido del teléfono activado (AAC 128 kbps)")
        audioWorker = Thread {
            val pcm = ByteArray(4096)
            val info = MediaCodec.BufferInfo()
            try {
                while (running) {
                    val n = rec.read(pcm, 0, pcm.size)
                    if (n <= 0) { if (n < 0) break else continue }
                    val tsUs = System.nanoTime() / 1000L - (n / 4L) * 1_000_000L / rate   // instante de la primera muestra leída
                    val ii = aac.dequeueInputBuffer(20_000L)
                    if (ii >= 0) {
                        val ib = aac.getInputBuffer(ii)
                        if (ib != null) {
                            ib.clear()
                            ib.put(pcm, 0, n)
                            aac.queueInputBuffer(ii, 0, n, tsUs, 0)
                        }
                    }
                    while (running) {
                        val oi = aac.dequeueOutputBuffer(info, 0L)
                        if (oi < 0) break
                        val ob = aac.getOutputBuffer(oi)
                        if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            val frame = ByteArray(7 + info.size)
                            ob.position(info.offset)
                            ob.limit(info.offset + info.size)
                            ob.get(frame, 7, info.size)
                            val len = frame.size
                            frame[0] = 0xFF.toByte()
                            frame[1] = 0xF1.toByte()                                  // MPEG-4, sin CRC
                            frame[2] = 0x50.toByte()                                  // perfil LC, 44100 Hz, canal alto 0
                            frame[3] = (0x80 or (len shr 11)).toByte()                // 2 canales
                            frame[4] = ((len shr 3) and 0xff).toByte()
                            frame[5] = (((len and 7) shl 5) or 0x1F).toByte()
                            frame[6] = 0xFC.toByte()
                            mux.writeAudio(frame, info.presentationTimeUs)
                        }
                        aac.releaseOutputBuffer(oi, false)
                    }
                }
            } catch (e: Exception) {
                if (running) DebugLog.err("ESPEJO sonido", e)
            } finally {
                try { rec.stop() } catch (e: Exception) { }
                try { rec.release() } catch (e: Exception) { }
                try { aac.stop() } catch (e: Exception) { }
                try { aac.release() } catch (e: Exception) { }
            }
        }.apply { isDaemon = true; start() }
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
    private fun drain(c: MediaCodec, mux: MirrorTs, myGen: Int) {
        val info = MediaCodec.BufferInfo()
        var frames = 0L
        var lastOut = System.currentTimeMillis()
        try {
            while (running && gen == myGen) {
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
            if (running && gen == myGen) {
                DebugLog.err("ESPEJO codificador", e)
                toast("❌ La duplicación se detuvo: ${e.message ?: e.javaClass.simpleName}")
                ui.post { stopMirror("error del codificador") }
            }
        }
        DebugLog.add("ESPEJO: fin del codificador ($frames fotogramas)")
    }

    private var guardLow = false   // [GUARDIAN-26b]

    /** [GUARDIAN-26b] Baja la calidad del video al 60 % sin cortar el espejo, o la devuelve. Se repite cada 30 s (cubre el giro). */
    @Synchronized
    fun guardBitrate(low: Boolean) {
        if (!running || (!low && !guardLow)) return
        val c = codec ?: return
        try {
            val b = Bundle()
            b.putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, if (low) curBitrate / 5 * 3 else curBitrate)
            c.setParameters(b)
            guardLow = low
        } catch (e: Exception) { DebugLog.err("GUARDIAN espejo", e) }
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
        MirrorFile.reset()   // [ESPEJO-4]
        MirrorHls.reset()    // [ROKU-RECEPTOR-5]
        try { display?.release() } catch (e: Exception) { }
        display = null
        try { gl?.release() } catch (e: Exception) { }   // [ESPEJO-LLENAR-1] antes del codificador
        gl = null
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
