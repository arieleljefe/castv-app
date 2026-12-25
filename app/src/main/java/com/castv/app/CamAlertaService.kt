package com.castv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import android.os.Environment
import android.provider.MediaStore
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * [CAMARAS-ALERTA-1a] Vigila UNA cámara y avisa si hay movimiento. libvlc dibuja el flujo ligero en un ImageReader
 * (sin pantalla) y se comparan unas 2 imágenes por segundo.
 * [CAMARAS-ALERTA-1b] Al haber movimiento guarda un clip de 20 s (solo imagen) con un segundo lector de libvlc.
 * [CAMARAS-ALERTA-2b] Modo «solo persona o vehículo»: al haber movimiento, [DetectorObjetos] mira el cuadro y solo se avisa
 * si ve una persona o un vehículo. Si el detector no carga o falla, avisa todo movimiento (nunca calla por un fallo).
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
    private var zona = 0
    private var desde = 0
    private var hasta = 0
    private var turno = 0
    private var ruta: Cameras.Route? = null
    private var usada: Cameras.Cam? = null
    private var grabador: MediaPlayer? = null
    private var temporal: File? = null
    private val finClip = Runnable { pararClip(true) }

    @Volatile private var ultimoCuadro = 0L
    private var antes: IntArray? = null
    private var vistos = 0
    private var ultimaMirada = 0L
    private var ultimoAviso = 0L
    private var falloAnotado = false
    private var estado = ""
    private var solo = false
    private var ancho = W
    private var alto = H
    @Volatile private var detector: DetectorObjetos? = null
    private var ultimaBusqueda = 0L
    private var descartes = 0
    private var falloDetector = false
    @Volatile private var ultimoQue: String? = null
    @Volatile private var fotoAviso: Bitmap? = null   // [ZONA-DIBUJO-1] cuadro del último aviso, con sus cajas
    private val vigilando: String get() = if (solo && detector == null) "Vigilando (avisa todo movimiento)" else "Vigilando"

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
        zona = intent.getIntExtra("zona", 0)
        desde = intent.getIntExtra("desde", 0)
        hasta = intent.getIntExtra("hasta", 0)
        solo = intent.getIntExtra("modo", 0) == 1
        ancho = if (solo) W_DET else W
        alto = if (solo) H_DET else H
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
            if (solo && detector == null) detector = crearDetector(app)
            ui.post { if (mi == turno) abrir(usar, ruta) }
        }.start()
    }

    /** [CAMARAS-ALERTA-2b] Carga el modelo; si no se puede, null y la vigilancia avisa todo movimiento. */
    private fun crearDetector(ctx: Context): DetectorObjetos? = try {
        DetectorObjetos(ctx).also { DebugLog.add("CAMARA-ALERTA: detector listo") }
    } catch (e: Throwable) {
        DebugLog.add("CAMARA-ALERTA detector: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
        null
    }

    private fun abrir(c: Cameras.Cam, r: Cameras.Route) {
        try {
            val h = HandlerThread("cam-alerta").also { it.start() }
            hilo = h
            val rd = ImageReader.newInstance(ancho, alto, PixelFormat.RGBA_8888, 3)
            reader = rd
            rd.setOnImageAvailableListener({ mirar(it) }, Handler(h.looper))
            val lib = vlc ?: LibVLC(applicationContext, arrayListOf("--rtsp-tcp", "--vout=android-display",
                "--android-display-chroma", "RV32")).also { vlc = it }
            usada = c
            ruta = r
            val p = MediaPlayer(lib)
            player = p
            val vout = p.vlcVout
            vout.setVideoSurface(rd.surface, null)
            vout.setWindowSize(ancho, alto)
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
                val p = (y * alto / FILAS) * plano.rowStride + (x * ancho / COLS) * plano.pixelStride
                val v = ((buf.get(p).toInt() and 255) + 2 * (buf.get(p + 1).toInt() and 255) + (buf.get(p + 2).toInt() and 255)) / 4
                luz[y * COLS + x] = v
                suma += v
            }
            val previa = antes
            antes = luz
            vistos++
            if (vistos == 1) { DebugLog.add("CAMARA-ALERTA: primera imagen"); ui.post { poner(vigilando) } }
            if (previa == null || vistos < 8) return
            // se descuenta el cambio de luz general (nube, foco, modo noche)
            val media = (suma / luz.size).toInt() - previa.average().toInt()
            val reloj = Calendar.getInstance()
            val activo = AlertaReglas.enHorario(reloj.get(Calendar.HOUR_OF_DAY) * 60 + reloj.get(Calendar.MINUTE), desde, hasta)
            ui.post { poner(if (activo) vigilando else "En espera (fuera de horario)") }
            if (!activo) return
            var cambiados = 0
            var total = 0
            for (i in luz.indices) if (AlertaReglas.enZona(zona, i % COLS, i / COLS, COLS, FILAS)) {
                total++
                if (Math.abs(luz[i] - previa[i] - media) > 25) cambiados++
            }
            if (cambiados > total * umbral && (ultimoAviso == 0L || ahora - ultimoAviso > 60_000L)) {
                var que: String? = null
                var foto: Bitmap? = null
                if (solo) {
                    // [CAMARAS-ALERTA-2b] mira el cuadro como mucho cada 2 s y solo avisa si ve persona o vehículo
                    if (ahora - ultimaBusqueda < 2_000L) return
                    ultimaBusqueda = ahora
                    val det = detector
                    if (det != null) {
                        val clase = try { det.buscar(buf, plano.rowStride, plano.pixelStride, ancho, alto, zona, COLS, FILAS) }
                        catch (e: Throwable) {
                            if (!falloDetector) {
                                falloDetector = true
                                DebugLog.add("CAMARA-ALERTA detector falló, avisa todo movimiento: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
                            }
                            -2
                        }
                        if (clase == -1) {
                            descartes++
                            if (descartes == 1 || descartes % 50 == 0) DebugLog.add("CAMARA-ALERTA: movimiento sin persona ni vehículo (" + descartes + ")")
                            return
                        }
                        if (clase >= 0) {
                            que = AlertaReglas.etiqueta(clase)
                            foto = fotoConCajas(buf, plano.rowStride, plano.pixelStride, det.ultimasCajas)
                        }
                    }
                }
                val queFinal = que
                ultimoQue = queFinal
                fotoAviso = foto
                ultimoAviso = ahora
                DebugLog.add("CAMARA-ALERTA: movimiento (" + (cambiados * 100 / total) + " %)" + (if (queFinal != null) " · " + queFinal.lowercase() else ""))
                ui.post { avisar("Toca para ver la cámara", queFinal); grabarClip() }
            }
        } catch (e: Throwable) {
            if (!falloAnotado) {
                falloAnotado = true
                DebugLog.add("CAMARA-ALERTA imagen: " + e.javaClass.simpleName + ": " + (e.message ?: ""))
            }
        } finally { img?.close() }
    }

    /** [ZONA-DIBUJO-1] Copia del cuadro con un recuadro en cada persona o vehículo; null si no se puede. */
    private fun fotoConCajas(buf: java.nio.ByteBuffer, rowStride: Int, pixelStride: Int, cajas: List<FloatArray>): Bitmap? = try {
        val foto = ZonaDibujo.aBitmap(buf, rowStride, pixelStride, ancho, alto)
        val lienzo = Canvas(foto)
        val trazo = Paint(Paint.ANTI_ALIAS_FLAG)
        trazo.style = Paint.Style.STROKE
        trazo.strokeWidth = 5f
        trazo.color = Color.YELLOW
        for (b in cajas) lienzo.drawRect(b[1] * ancho, b[0] * alto, b[3] * ancho, b[2] * alto, trazo)
        foto
    } catch (e: Throwable) {
        DebugLog.add("CAMARA-ALERTA foto: " + e.javaClass.simpleName)
        null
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

    private fun avisar(texto: String, que: String? = ultimoQue) {
        val c = cam ?: return
        try {
            val ver = PendingIntent.getActivity(this, ID_AVISO,
                Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val tele = PendingIntent.getActivity(this, ID_AVISO + 1,
                Intent(this, CameraViewActivity::class.java).putExtra("cam_id", c.id).putExtra("a_tv", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val b = NotificationCompat.Builder(this, CANAL_AVISO)
                .setContentTitle((que ?: "Movimiento") + " en " + c.name)
                .setContentText(texto)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(ver)
                .addAction(android.R.drawable.ic_media_play, "Ver en la TV", tele)
            fotoAviso?.let { b.setLargeIcon(it).setStyle(NotificationCompat.BigPictureStyle().bigPicture(it).setSummaryText(texto)) }
            val n = b.build()
            getSystemService(NotificationManager::class.java).notify(ID_AVISO, n)
        } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA aviso", e) }
    }

    /** [CAMARAS-ALERTA-1b] Copia 20 s del flujo a un archivo temporal, sin recodificar. */
    private fun grabarClip() {
        val c = usada ?: return
        val r = ruta ?: return
        val lib = vlc ?: return
        if (grabador != null) return
        try {
            val f = File(cacheDir, "alerta_clip.ts")
            f.delete()
            temporal = f
            val p = MediaPlayer(lib)
            grabador = p
            val m = Media(lib, Uri.parse(Cameras.urlFor(c, r)))
            m.addOption(":sout=#std{access=file,mux=ts,dst=" + f.absolutePath + "}")
            m.addOption(":no-audio")
            m.addOption(":network-caching=600")
            if (c.user.isNotEmpty()) {
                m.addOption(":rtsp-user=" + c.user)
                m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
            }
            p.media = m
            m.release()
            p.play()
            ui.postDelayed(finClip, 20_000L)
        } catch (e: Throwable) {
            DebugLog.add("CAMARA-ALERTA clip: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
            pararClip(false)
        }
    }

    private fun pararClip(guardar: Boolean) {
        ui.removeCallbacks(finClip)
        val p = grabador ?: return
        grabador = null
        try { p.stop(); p.release() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA clip cerrar: " + e.javaClass.simpleName) }
        val f = temporal ?: return
        temporal = null
        if (!guardar) { f.delete(); return }
        val nombre = (cam?.name ?: "Cámara").replace(Regex("[\\\\/:*?\"<>|]"), "_") +
            " (alerta) " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date()) + ".ts"
        Thread {
            val ok = f.length() > 50_000L && publicar(f, nombre)
            DebugLog.add("CAMARA-ALERTA: clip " + (if (ok) "guardado" else "no guardado") + " (" + (f.length() / 1024) + " KB)")
            f.delete()
            ui.post { if (cam != null) avisar(if (ok) "Clip guardado en Descargas/CASTV" else "No se pudo guardar el clip") }
        }.start()
    }

    private fun publicar(f: File, nombre: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre)
            v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp2t")
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CASTV/Clips de cámaras")
            v.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
            if (uri == null) false else {
                try {
                    contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                    v.clear()
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    contentResolver.update(uri, v, null, null)
                    true
                } catch (e: Exception) {
                    contentResolver.delete(uri, null, null)
                    throw e
                }
            }
        } else {
            f.copyTo(File(getExternalFilesDir(Environment.DIRECTORY_MOVIES), nombre), true)
            true
        }
    } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA publicar", e); false }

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
        pararClip(false)
        cerrarVideo()
        ui.removeCallbacksAndMessages(null)
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { DebugLog.err("CAMARA-ALERTA wake", e) }
        wake = null
        estado = ""
        falloAnotado = false
        ultimoAviso = 0L
        ultimaBusqueda = 0L
        descartes = 0
        falloDetector = false
        ultimoQue = null
        fotoAviso = null
    }

    override fun onDestroy() {
        soltar()
        try { vlc?.release() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA vlc: " + e.javaClass.simpleName) }
        vlc = null
        try { detector?.cerrar() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA detector: " + e.javaClass.simpleName) }
        detector = null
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
        private const val W_DET = 640   // [CAMARAS-ALERTA-2b] con el detector el cuadro es más grande
        private const val H_DET = 360
        private const val COLS = 64
        private const val FILAS = 36

        /** Id de la cámara vigilada, o null. */
        @Volatile var activa: String? = null
            private set

        fun start(ctx: Context, camId: String, sens: Int, zona: Int, desde: Int, hasta: Int, modo: Int = 0) {
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, CamAlertaService::class.java).putExtra("cam_id", camId).putExtra("sens", sens)
                    .putExtra("zona", zona).putExtra("desde", desde).putExtra("hasta", hasta).putExtra("modo", modo))
        }

        fun stop(ctx: Context) {
            activa = null
            ctx.stopService(Intent(ctx, CamAlertaService::class.java))
        }
    }
}
