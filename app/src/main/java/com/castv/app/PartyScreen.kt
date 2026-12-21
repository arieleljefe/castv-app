package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast

/**
 * [FIESTA-27b] Pantalla de la fiesta en la TV: CASTV dibuja la letra grande, la codifica en H.264 junto con el audio de la
 * canción (MP3 › PCM › AAC) y lo manda a la TV como un solo flujo TS en vivo, por el mismo camino que «Duplicar pantalla»
 * ([MirrorTs], [MirrorHub] y [MirrorFile]; la URL es la de `/mirror/pantalla.ts`, R15). Un solo flujo para toda la fiesta:
 * al acabar una canción sigue la siguiente de la cola sin volver a mandar nada a la TV, y sin canción suena silencio y se
 * ve el QR con la clave. Audio y video comparten la misma línea de tiempo (muestras de audio), así que la letra sale
 * justo con la voz. Mientras está activa, `ScreenMirror.active` vale true (así el servidor entrega el flujo y «Duplicar
 * pantalla» lo para); no se puede duplicar la pantalla a la vez. Todo en memoria: no se guarda nada (R9).
 */
object PartyScreen {
    private const val W = 1280
    private const val H = 720
    private const val FPS = 5
    private const val RATE = 44100
    private const val LEAD_US = 1_000_000L          // cuánto se adelanta el flujo al reloj de la pared (la TV lo guarda)
    private const val FRAME_US = 1_000_000L / FPS

    private val BG = Color.rgb(16, 19, 26)
    private val GOLD = Color.rgb(255, 213, 79)
    private val WHITE = Color.rgb(240, 242, 248)
    private val DIM = Color.argb(150, 170, 180, 200)
    private val DIM2 = Color.argb(110, 170, 180, 200)
    private val SOFT = Color.rgb(154, 163, 181)

    @Volatile private var running = false
    @Volatile private var skipFlag = false
    @Volatile private var skipNow = false   // «Sonar ahora»: la canción ya preparada vuelve a la cola para que suene la elegida
    @Volatile private var keyFlag = false
    private val ui = Handler(Looper.getMainLooper())

    /** true mientras la TV recibe la pantalla de la fiesta. */
    val active: Boolean get() = running

    /** Arranca el flujo y se lo manda a la TV. false si ya hay una pantalla duplicada o una fiesta con pantalla. */
    fun start(ctx: Context, addr: String): Boolean {
        synchronized(this) {
            if (running || ScreenMirror.active) return false
            running = true
            ScreenMirror.active = true
        }
        skipFlag = false
        skipNow = false
        keyFlag = false
        val app = ctx.applicationContext
        Thread { Worker(app, addr).run() }.apply { isDaemon = true; start() }
        return true
    }

    fun stop() { running = false }

    /** Pasa a la siguiente canción de la cola (o a la pantalla de espera si no hay más). */
    fun skip(now: Boolean = false) { skipNow = now; skipFlag = true }

    /** Una conexión nueva de la TV pide un fotograma clave. */
    fun keyFrame() { keyFlag = true }

    private fun toast(ctx: Context, msg: String) {
        ui.post { try { CastvToast.makeText(ctx, msg, Toast.LENGTH_LONG).show() } catch (e: Exception) { } }
    }

    // ------------------------------------------------------------ una canción

    private class Playing(val sg: Party.Song, val ex: MediaExtractor, val dec: MediaCodec, val lrc: Lrc.Doc?, val art: Bitmap?, val durMs: Long) {
        val title: String get() = sg.title
        val info = MediaCodec.BufferInfo()
        var inDone = false
        var outDone = false
        var stalls = 0
        var norm: Norm? = null
        var baseUs = 0L   // instante de la línea de tiempo en que empieza

        fun release() {
            try { dec.stop() } catch (e: Exception) { }
            try { dec.release() } catch (e: Exception) { }
            try { ex.release() } catch (e: Exception) { }
        }
    }

    /** Lleva el PCM de 16 bits de cualquier canción a estéreo de 44100 Hz (interpolación lineal), para que el flujo
     *  tenga siempre el mismo formato de audio aunque cambie la canción. */
    private class Norm(srcRate: Int, private val ch: Int) {
        private val step = (if (srcRate > 0) srcRate else RATE).toDouble() / RATE
        private var pos = 0.0
        private var pl = 0
        private var pr = 0

        fun run(src: ByteArray, bytes: Int): ByteArray {
            val c = if (ch < 1) 1 else ch
            val frames = bytes / (2 * c)
            if (frames <= 0) return ByteArray(0)
            val l = IntArray(frames)
            val r = IntArray(frames)
            for (i in 0 until frames) {
                val o = i * c * 2
                l[i] = (src[o + 1].toInt() shl 8) or (src[o].toInt() and 0xff)
                r[i] = if (c >= 2) (src[o + 3].toInt() shl 8) or (src[o + 2].toInt() and 0xff) else l[i]
            }
            val cap = ((frames - pos) / step).toInt() + 4
            val out = ByteArray(cap * 4)
            var k = 0
            while (pos < frames - 1 && k < cap) {
                val i = Math.floor(pos).toInt()   // de -1 (la última muestra del trozo anterior) a frames - 2
                val f = pos - i
                val al = if (i < 0) pl else l[i]
                val ar = if (i < 0) pr else r[i]
                val vl = (al + (l[i + 1] - al) * f).toInt()
                val vr = (ar + (r[i + 1] - ar) * f).toInt()
                out[k * 4] = vl.toByte()
                out[k * 4 + 1] = (vl shr 8).toByte()
                out[k * 4 + 2] = vr.toByte()
                out[k * 4 + 3] = (vr shr 8).toByte()
                k++
                pos += step
            }
            pos -= frames
            pl = l[frames - 1]
            pr = r[frames - 1]
            return if (k * 4 == out.size) out else out.copyOf(k * 4)
        }
    }

    // ------------------------------------------------------------ el trabajo

    private class Worker(val ctx: Context, val addr: String) {
        private var venc: MediaCodec? = null
        private var aenc: MediaCodec? = null
        private var mux: MirrorTs? = null
        private var wake: PowerManager.WakeLock? = null
        private var t0 = 0L
        private var audioFrames = 0L        // muestras de audio ya mandadas: es el reloj de todo el flujo
        private var nextFrameUs = 0L
        private var frameIdx = 0
        private var videoOut = 0L
        private var song: Playing? = null
        @Volatile private var ready: Playing? = null
        @Volatile private var prepping = false
        private val vInfo = MediaCodec.BufferInfo()
        private val aInfo = MediaCodec.BufferInfo()
        private val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        private val cv = Canvas(bmp)
        private val px = IntArray(W * H)
        private var qr: Bitmap? = null
        private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        private val silence = ByteArray(4096)   // 1024 muestras estéreo de 16 bits

        fun run() {
            var failed: String? = null
            try {
                setup()
                sendToTv()
                loop()
            } catch (e: Exception) {
                DebugLog.err("FIESTA-PANTALLA", e)
                failed = e.message ?: e.javaClass.simpleName
            } finally {
                cleanup(failed)
            }
        }

        private fun setup() {
            mux = MirrorTs(true) { chunk, key -> MirrorFile.append(chunk, key); MirrorHub.publish(chunk, key) }
            venc = buildVideo()
            aenc = buildAudio()
            try { qr = QrImage.make(addr, 360) } catch (e: Exception) { DebugLog.err("FIESTA-PANTALLA QR", e) }
            try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:fiesta").apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
            } catch (e: Exception) { DebugLog.err("FIESTA-PANTALLA candado", e) }
            Party.waiting = false
            Party.now = ""
            t0 = System.nanoTime()
            DebugLog.add("FIESTA-PANTALLA: flujo ${W}x$H a $FPS fotogramas por segundo, audio AAC $RATE Hz")
        }

        private fun buildVideo(): MediaCodec {
            var last: Exception? = null
            for (fps in intArrayOf(FPS, 15)) {
                var c: MediaCodec? = null
                try {
                    val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H)
                    f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                    f.setInteger(MediaFormat.KEY_BIT_RATE, 2_000_000)
                    f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    c.start()
                    return c
                } catch (e: Exception) {
                    last = e
                    try { c?.release() } catch (x: Exception) { }
                }
            }
            throw IllegalStateException("sin codificador H.264: " + (last?.message ?: ""))
        }

        private fun buildAudio(): MediaCodec {
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2)
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            af.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            c.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            return c
        }

        /** Le manda a la TV la dirección del flujo, igual que «Duplicar pantalla» (mismo camino y registro, R15). */
        private fun sendToTv() {
            Thread {
                val tv = TvController.tvIp
                val phone = try { CastvNet.localIpAddress(tv) } catch (e: Exception) { null }
                if (tv == null || phone == null) {
                    toast(ctx, "⚠️ No hay TV elegida o no se encontró la IP del teléfono (Más › Elegir TV)")
                    running = false
                    return@Thread
                }
                DebugLog.add("FIESTA-PANTALLA: enviando el flujo a la TV")
                val ok = TvController.setUriAndPlay(TvSend.mirrorUrl(phone), "Fiesta CASTV", "video/mp2t", false)
                if (!running) return@Thread
                if (ok) toast(ctx, "📺 Fiesta en la TV (puede tardar unos segundos)")
                else {
                    toast(ctx, "❌ La TV no aceptó el flujo de la fiesta. Mira el /log (FIESTA-PANTALLA y SOAP).")
                    running = false
                }
            }.apply { isDaemon = true; start() }
        }

        private fun loop() {
            while (running && ScreenMirror.active && Party.isOn()) {
                val audioUs = audioFrames * 1_000_000L / RATE
                val wallUs = (System.nanoTime() - t0) / 1000L
                if (audioUs > wallUs + LEAD_US) {   // ya va adelantado: se espera al reloj
                    drain()
                    Thread.sleep(15)
                    continue
                }
                manageSong(audioUs)
                var pcm = silence
                var n = silence.size
                val s = song
                if (s != null) {
                    val got = nextPcm(s)
                    if (got == null) endSong()
                    else if (got.isNotEmpty()) { pcm = got; n = got.size }
                }
                feedAudio(pcm, n)
                val now = audioFrames * 1_000_000L / RATE
                while (nextFrameUs <= now) {
                    encodeFrame(nextFrameUs)
                    nextFrameUs += FRAME_US
                }
                drain()
            }
        }

        // ---------------------------------------------------- canciones

        private fun manageSong(audioUs: Long) {
            if (skipFlag) {
                val now = skipNow
                skipFlag = false
                skipNow = false
                if (song != null) endSong()
                if (now) {
                    val r = ready
                    if (r != null) { ready = null; Party.putBack(r.sg); r.release() }
                }
            }
            if (song == null) {
                val r = ready
                if (r != null && videoOut > 0L) {   // la canción empieza cuando ya hay video (el audio antes del primer video se descarta)
                    ready = null
                    r.baseUs = audioUs
                    song = r
                    Party.now = r.title
                    DebugLog.add("FIESTA-PANTALLA: suena una canción" + (if (r.lrc != null) " con letra" else " sin letra"))
                }
            }
            if (ready == null && !prepping && Party.hasNext()) {
                val s = song
                val left = if (s == null) 0L else if (s.durMs <= 0L) Long.MAX_VALUE else s.durMs - maxOf(0L, (audioUs - s.baseUs) / 1000L)
                if (left < 12_000L) prepare()
            }
        }

        private fun endSong() {
            try { song?.release() } catch (e: Exception) { }
            song = null
            Party.now = ""
        }

        /** Busca y abre la siguiente de la cola en otro hilo, para que el audio no se detenga. */
        private fun prepare() {
            prepping = true
            Thread {
                try {
                    val sg = Party.next()
                    if (sg != null) {
                        val item = MediaScanner.scanMusic(ctx).firstOrNull { it.id == sg.id }
                        if (item != null) ready = open(item, sg)
                        else DebugLog.add("FIESTA-PANTALLA: una canción de la cola ya no está")
                    }
                } catch (e: Exception) {
                    DebugLog.err("FIESTA-PANTALLA preparar", e)
                } finally {
                    prepping = false
                }
            }.apply { isDaemon = true; start() }
        }

        private fun open(item: MediaItem, sg: Party.Song): Playing? {
            val uriString = item.uriString
            val ex = MediaExtractor()
            var dec: MediaCodec? = null
            try {
                ex.setDataSource(ctx, Uri.parse(uriString), null)
                var idx = -1
                var fmt: MediaFormat? = null
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { idx = i; fmt = f; break }
                }
                if (idx < 0 || fmt == null) { ex.release(); return null }
                ex.selectTrack(idx)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: "audio/mpeg"
                dec = MediaCodec.createDecoderByType(mime)
                dec.configure(fmt, null, null, 0)
                dec.start()
                val dur = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) / 1000L else 0L
                val lrc = try { Lrc.load(ctx, item) } catch (e: Exception) { null }
                return Playing(sg, ex, dec, lrc, loadArt(uriString), dur)
            } catch (e: Exception) {
                DebugLog.err("FIESTA-PANTALLA abrir", e)
                try { dec?.release() } catch (x: Exception) { }
                try { ex.release() } catch (x: Exception) { }
                return null
            }
        }

        private fun loadArt(uriString: String): Bitmap? {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(ctx, Uri.parse(uriString))
                val b = r.embeddedPicture ?: return null
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, o)
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 480) sample *= 2
                BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (e: Exception) { null } finally {
                try { r.release() } catch (e: Exception) { }
            }
        }

        /** Siguiente trozo de audio de la canción, ya en estéreo de 44100 Hz. null = terminó (o se atascó); vacío = aún no hay. */
        private fun nextPcm(s: Playing): ByteArray? {
            if (s.outDone) return null
            var spins = 0
            while (spins < 40) {
                if (!s.inDone) {
                    val ii = s.dec.dequeueInputBuffer(0L)
                    if (ii >= 0) {
                        val ib = s.dec.getInputBuffer(ii)
                        val n = if (ib != null) s.ex.readSampleData(ib, 0) else -1
                        if (n < 0) {
                            s.dec.queueInputBuffer(ii, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            s.inDone = true
                        } else {
                            s.dec.queueInputBuffer(ii, 0, n, s.ex.sampleTime, 0)
                            s.ex.advance()
                        }
                    }
                }
                val oi = s.dec.dequeueOutputBuffer(s.info, 5_000L)
                if (oi >= 0) {
                    var out = ByteArray(0)
                    if (s.info.size > 0) {
                        val ob = s.dec.getOutputBuffer(oi)
                        if (ob != null) {
                            ob.position(s.info.offset)
                            ob.limit(s.info.offset + s.info.size)
                            val raw = ByteArray(s.info.size)
                            ob.get(raw)
                            out = normalize(s, raw)
                        }
                    }
                    s.dec.releaseOutputBuffer(oi, false)
                    if (s.info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) s.outDone = true
                    if (out.isNotEmpty()) { s.stalls = 0; return out }
                    if (s.outDone) return null
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    s.norm = makeNorm(s)
                }
                spins++
            }
            s.stalls++
            return if (s.stalls > 40) null else ByteArray(0)
        }

        private fun makeNorm(s: Playing): Norm {
            return try {
                val f = s.dec.outputFormat
                val rate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else RATE
                val ch = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
                Norm(rate, ch)
            } catch (e: Exception) { Norm(RATE, 2) }
        }

        private fun normalize(s: Playing, raw: ByteArray): ByteArray {
            val nm = s.norm ?: makeNorm(s).also { s.norm = it }
            return nm.run(raw, raw.size)
        }

        // ---------------------------------------------------- audio

        /** Manda [n] bytes de PCM (estéreo, 44100 Hz, múltiplo de 4) al codificador AAC, en trozos de 4096. */
        private fun feedAudio(pcm: ByteArray, n: Int) {
            val a = aenc ?: return
            var off = 0
            while (off < n && running) {
                val len = minOf(4096, n - off)
                var queued = false
                var tries = 0
                while (!queued && tries < 50 && running) {
                    val ii = a.dequeueInputBuffer(10_000L)
                    if (ii >= 0) {
                        val ib = a.getInputBuffer(ii)
                        if (ib != null) {
                            ib.clear()
                            ib.put(pcm, off, len)
                            a.queueInputBuffer(ii, 0, len, audioFrames * 1_000_000L / RATE, 0)
                        }
                        queued = true
                    } else {
                        drain()
                        tries++
                    }
                }
                audioFrames += (len / 4).toLong()
                off += len
            }
        }

        // ---------------------------------------------------- video

        private fun encodeFrame(tUs: Long) {
            val v = venc ?: return
            render(tUs)
            bmp.getPixels(px, 0, W, 0, 0, W, H)
            if (frameIdx % FPS == 0 || keyFlag) {   // un fotograma clave por segundo y uno por cada conexión nueva de la TV
                keyFlag = false
                try {
                    val b = Bundle()
                    b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                    v.setParameters(b)
                } catch (e: Exception) { }
            }
            var tries = 0
            while (running && tries < 50) {
                val ii = v.dequeueInputBuffer(10_000L)
                if (ii >= 0) {
                    val img = v.getInputImage(ii) ?: throw IllegalStateException("el codificador no da imagen de entrada")
                    fillYuv(img)
                    v.queueInputBuffer(ii, 0, W * H * 3 / 2, tUs, 0)
                    frameIdx++
                    return
                }
                drain()
                tries++
            }
        }

        /** ARGB › YUV 420 (BT.601, rango limitado) directo en la imagen de entrada del codificador, con sus pasos de fila y de píxel. */
        private fun fillYuv(img: Image) {
            val py = img.planes[0]
            val pu = img.planes[1]
            val pv = img.planes[2]
            val yb = py.buffer
            val ub = pu.buffer
            val vb = pv.buffer
            val ys = py.rowStride
            val yp = py.pixelStride
            val us = pu.rowStride
            val up = pu.pixelStride
            val vs = pv.rowStride
            val vp = pv.pixelStride
            var y = 0
            while (y < H) {
                var x = 0
                while (x < W) {
                    val i0 = y * W + x
                    val p00 = px[i0]
                    val p01 = px[i0 + 1]
                    val p10 = px[i0 + W]
                    val p11 = px[i0 + W + 1]
                    yb.put(y * ys + x * yp, lum(p00))
                    yb.put(y * ys + (x + 1) * yp, lum(p01))
                    yb.put((y + 1) * ys + x * yp, lum(p10))
                    yb.put((y + 1) * ys + (x + 1) * yp, lum(p11))
                    val r = (((p00 shr 16) and 0xff) + ((p01 shr 16) and 0xff) + ((p10 shr 16) and 0xff) + ((p11 shr 16) and 0xff)) shr 2
                    val g = (((p00 shr 8) and 0xff) + ((p01 shr 8) and 0xff) + ((p10 shr 8) and 0xff) + ((p11 shr 8) and 0xff)) shr 2
                    val b = ((p00 and 0xff) + (p01 and 0xff) + (p10 and 0xff) + (p11 and 0xff)) shr 2
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val vv = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    ub.put((y shr 1) * us + (x shr 1) * up, u.coerceIn(0, 255).toByte())
                    vb.put((y shr 1) * vs + (x shr 1) * vp, vv.coerceIn(0, 255).toByte())
                    x += 2
                }
                y += 2
            }
        }

        private fun lum(p: Int): Byte {
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val b = p and 0xff
            return ((((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)).toByte()
        }

        // ---------------------------------------------------- salida

        /** Pasa al empaquetador TS lo que ya salió de los dos codificadores (sin esperar). */
        private fun drain() {
            val m = mux ?: return
            val v = venc
            if (v != null) {
                while (true) {
                    val i = v.dequeueOutputBuffer(vInfo, 0L)
                    if (i == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (i < 0) continue
                    val buf = v.getOutputBuffer(i)
                    if (buf != null && vInfo.size > 0) {
                        buf.position(vInfo.offset)
                        buf.limit(vInfo.offset + vInfo.size)
                        val bytes = ByteArray(vInfo.size)
                        buf.get(bytes)
                        if (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) m.setConfig(bytes)
                        else {
                            m.writeFrame(bytes, vInfo.presentationTimeUs, vInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                            videoOut++
                        }
                    }
                    v.releaseOutputBuffer(i, false)
                }
            }
            val a = aenc
            if (a != null) {
                while (true) {
                    val i = a.dequeueOutputBuffer(aInfo, 0L)
                    if (i == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (i < 0) continue
                    val ob = a.getOutputBuffer(i)
                    if (ob != null && aInfo.size > 0 && (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        val frame = ByteArray(7 + aInfo.size)
                        ob.position(aInfo.offset)
                        ob.limit(aInfo.offset + aInfo.size)
                        ob.get(frame, 7, aInfo.size)
                        val len = frame.size
                        frame[0] = 0xFF.toByte()
                        frame[1] = 0xF1.toByte()                      // MPEG-4, sin CRC
                        frame[2] = 0x50.toByte()                      // perfil LC, 44100 Hz
                        frame[3] = (0x80 or (len shr 11)).toByte()    // 2 canales
                        frame[4] = ((len shr 3) and 0xff).toByte()
                        frame[5] = (((len and 7) shl 5) or 0x1F).toByte()
                        frame[6] = 0xFC.toByte()
                        m.writeAudio(frame, aInfo.presentationTimeUs)
                    }
                    a.releaseOutputBuffer(i, false)
                }
            }
        }

        private fun cleanup(failed: String?) {
            running = false
            ScreenMirror.active = false
            MirrorHub.closeAll()
            MirrorFile.reset()
            try { song?.release() } catch (e: Exception) { }
            song = null
            try { ready?.release() } catch (e: Exception) { }
            ready = null
            try { venc?.stop() } catch (e: Exception) { }
            try { venc?.release() } catch (e: Exception) { }
            try { aenc?.stop() } catch (e: Exception) { }
            try { aenc?.release() } catch (e: Exception) { }
            venc = null
            aenc = null
            try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { }
            Party.now = ""
            Party.waiting = Party.isOn()   // si la fiesta sigue, la próxima canción que llegue suena por la TV como en 27a
            DebugLog.add("FIESTA-PANTALLA: detenida" + (if (failed != null) " ($failed)" else ""))
            if (failed != null) toast(ctx, "❌ La pantalla de la fiesta se detuvo: $failed")
            Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true; start() }
        }

        // ---------------------------------------------------- dibujo

        @Suppress("DEPRECATION")
        private fun layout(text: String, size: Float, color: Int, width: Int): StaticLayout {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
            p.typeface = Typeface.DEFAULT_BOLD
            p.textSize = size
            p.color = color
            return StaticLayout(text, p, width, Layout.Alignment.ALIGN_CENTER, 1.05f, 0f, false)
        }

        /** El texto más grande (de [start] a [min]) que cabe en [maxH] de alto. */
        private fun fit(text: String, start: Float, min: Float, color: Int, width: Int, maxH: Int): StaticLayout {
            var sz = start
            var l = layout(text, sz, color, width)
            while (l.height > maxH && sz > min) {
                sz -= 6f
                l = layout(text, sz, color, width)
            }
            return l
        }

        private fun put(l: StaticLayout, x: Float, y: Float) {
            cv.save()
            cv.translate(x, y)
            l.draw(cv)
            cv.restore()
        }

        private fun line(text: String, size: Float, color: Int, x: Float, y: Float, maxW: Float, align: Paint.Align) {
            tp.textSize = size
            tp.color = color
            tp.textAlign = align
            val t = TextUtils.ellipsize(text, tp, maxW, TextUtils.TruncateAt.END).toString()
            cv.drawText(t, x, y, tp)
        }

        private fun render(tUs: Long) {
            cv.drawColor(BG)
            val s = song
            if (s == null) { drawIdle(); return }
            val pos = maxOf(0L, (tUs - s.baseUs) / 1000L).toInt()
            val doc = s.lrc
            if (doc != null) drawLyrics(s, doc, pos) else drawNoLyrics(s)
            drawFooter()
        }

        private fun drawQr(left: Float, top: Float, size: Float, pad: Float) {
            val q = qr ?: return
            fillP.color = Color.WHITE
            cv.drawRoundRect(RectF(left - pad, top - pad, left + size + pad, top + size + pad), 12f, 12f, fillP)
            cv.drawBitmap(q, null, RectF(left, top, left + size, top + size), fillP)
        }

        private fun drawIdle() {
            line("🎉 Modo fiesta", 76f, WHITE, W / 2f, 110f, W - 80f, Paint.Align.CENTER)
            drawQr(490f, 160f, 300f, 12f)
            line("Clave: ${Party.code()}", 64f, GOLD, W / 2f, 560f, W - 80f, Paint.Align.CENTER)
            line("Escanea el QR con tu celular y añade tu canción", 38f, SOFT, W / 2f, 630f, W - 80f, Paint.Align.CENTER)
        }

        private fun drawLyrics(s: Playing, doc: Lrc.Doc, pos: Int) {
            var x = 40f
            val a = s.art
            if (a != null) {
                cv.drawBitmap(a, null, RectF(40f, 24f, 130f, 114f), fillP)
                x = 150f
            }
            line(s.title, 38f, SOFT, x, 78f, W - x - 40f, Paint.Align.LEFT)
            val idx = Lrc.indexAt(doc, pos)
            val width = W - 120
            fun txt(i: Int): String = if (i < 0 || i >= doc.lines.size) "" else doc.lines[i].text.ifEmpty { "♪" }
            cv.save()
            cv.clipRect(0, 130, W, 560)
            val cur = fit(if (idx < 0) "♪" else txt(idx), 84f, 44f, GOLD, width, 230)
            val ty = 345f - cur.height / 2f
            put(cur, 60f, ty)
            val prev = txt(idx - 1)
            if (prev.isNotEmpty()) {
                val l = layout(prev, 50f, DIM, width)
                put(l, 60f, ty - 16f - l.height)
            }
            var y = ty + cur.height + 24f
            for (i in 1..2) {
                val t = txt(idx + i)
                if (t.isEmpty()) break
                val l = layout(t, 50f, if (i == 1) DIM else DIM2, width)
                put(l, 60f, y)
                y += l.height + 10f
            }
            cv.restore()
        }

        /** Sin letra: carátula grande y título, para que la pantalla no quede vacía. */
        private fun drawNoLyrics(s: Playing) {
            val a = s.art
            if (a != null) {
                cv.drawBitmap(a, null, RectF(70f, 110f, 470f, 510f), fillP)
                val l = fit(s.title, 64f, 36f, WHITE, 640, 360)
                put(l, 560f, 310f - l.height / 2f)
            } else {
                val l = fit(s.title, 84f, 40f, WHITE, W - 160, 300)
                put(l, 80f, 330f - l.height / 2f)
            }
            line("Esta canción no tiene letra ♪", 30f, SOFT, W / 2f, 570f, W - 80f, Paint.Align.CENTER)
        }

        private fun drawFooter() {
            val next = ArrayList<String>()
            val r = ready
            if (r != null) next.add(r.title)
            for (e in Party.list()) next.add(e.song.title)
            val text = if (next.isEmpty()) "Añade tu canción: escanea el QR"
                else "Siguen: " + next.take(3).mapIndexed { i, t -> "${i + 1}. $t" }.joinToString("   ")
            line(text, 30f, SOFT, 40f, 690f, 1030f, Paint.Align.LEFT)
            line("Clave: ${Party.code()}", 40f, GOLD, 1090f, 640f, 330f, Paint.Align.RIGHT)
            drawQr(1118f, 556f, 130f, 6f)
        }
    }
}
