package com.castv.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.security.SecureRandom

/** [WEBCAM-49a] El teléfono como cámara de la PC por Wi-Fi. Solo mientras esta pantalla está a la vista. */
class WebcamActivity : Activity() {
    private val calidades = listOf("480p" to (640 to 480), "720p" to (1280 to 720), "1080p" to (1920 to 1080))
    private var calidad = 1
    private var frontal = false
    private var conMicro = false
    @Volatile private var grabando = false
    private var hiloMicro: Thread? = null
    private lateinit var micro: Button

    private lateinit var texto: TextView
    private lateinit var vista: ImageView
    private var web: Webcam? = null
    private var camara: CameraDevice? = null
    private var lector: ImageReader? = null
    private var hilo: HandlerThread? = null
    private var turno = 0
    private var cuadros = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this)) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        texto = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; setTextIsSelectable(true) }
        vista = ImageView(this)
        val botones = LinearLayout(this)
        val cambiar = Button(this).apply { text = "Cambiar cámara" }
        val cal = Button(this).apply { text = calidades[calidad].first }
        cambiar.setOnClickListener { frontal = !frontal; reabrir() }
        cal.setOnClickListener { calidad = (calidad + 1) % calidades.size; cal.text = calidades[calidad].first; reabrir() }
        botones.addView(cambiar)
        botones.addView(cal)
        micro = Button(this).apply { text = "Micrófono: apagado" }
        micro.setOnClickListener {
            if (conMicro) apagarMicro()
            else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) encenderMicro()
            else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        }
        botones.addView(micro)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(32, 24, 32, 24)
            fitsSystemWindows = true
            addView(texto)
            addView(botones)
            addView(vista, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) arrancar()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode == 2) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) encenderMicro()
            return
        }
        if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) texto.text = "Sin permiso de cámara no se puede usar."
        // Si se concedió, onStart o esta llamada arrancan una sola vez.
        else if (web == null) arrancar()
    }

    override fun onStop() {
        parar()
        super.onStop()
    }

    private fun arrancar() {
        if (web != null) return
        val ip = Webcam.ipLocal()
        val codigo = (100000 + SecureRandom().nextInt(900000)).toString()
        val w = Webcam(codigo) { runOnUiThread { parar(); texto.text = "Apagada: demasiados códigos incorrectos." } }
        val puerto = try { w.iniciar() } catch (e: Exception) { texto.text = "No se pudo abrir el puerto."; return }
        web = w
        // [WEBCAM-49c] Por USB, «adb forward» llega desde el propio teléfono (127.0.0.1): funciona también sin Wi-Fi.
        val wifi = if (ip == null) "Sin Wi-Fi: solo por USB."
            else "Por Wi-Fi (misma red) abre:\nhttp://$ip:$puerto/$codigo\nOBS: la misma dirección con /video o /audio al final. Sin cifrado: úsala solo en tu red."
        texto.text = "$wifi\nPor USB (depuración USB y adb en la PC):\nadb forward tcp:$puerto tcp:$puerto\nhttp://localhost:$puerto/$codigo"
        abrirCamara()
    }

    private fun reabrir() {
        if (web == null) return
        cerrarCamara()
        abrirCamara()
    }

    @SuppressLint("MissingPermission")
    private fun abrirCamara() {
        try {
            val cm = getSystemService(CameraManager::class.java)
            val lado = if (frontal) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
            val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == lado }
                ?: return fallo()
            val mapa = cm.getCameraCharacteristics(id).get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return fallo()
            val tallas = mapa.getOutputSizes(ImageFormat.YUV_420_888).map { it.width to it.height }
            val meta = calidades[calidad].second
            val i = WebcamLogica.tamano(tallas, meta.first, meta.second)
            if (i < 0) return fallo()
            val (ancho, alto) = tallas[i]
            val h = HandlerThread("webcam-camara").also { it.start() }
            hilo = h
            val handler = Handler(h.looper)
            val r = ImageReader.newInstance(ancho, alto, ImageFormat.YUV_420_888, 2)
            lector = r
            val servidor = web ?: return
            r.setOnImageAvailableListener({ lr ->
                val img = runCatching { lr.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                val jpeg = try { aJpeg(img) } catch (e: Exception) { null } finally { img.close() }
                if (jpeg != null) {
                    servidor.publicar(jpeg)
                    if (cuadros++ % 6 == 0) mostrar(jpeg)
                }
            }, handler)
            val miTurno = ++turno
            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (miTurno != turno) { d.close(); return }
                    camara = d
                    try {
                        val pedido = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply { addTarget(r.surface) }
                        @Suppress("DEPRECATION")
                        d.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                if (miTurno != turno) return
                                runCatching { s.setRepeatingRequest(pedido.build(), null, handler) }.onFailure { fallo() }
                            }
                            override fun onConfigureFailed(s: CameraCaptureSession) { fallo() }
                        }, handler)
                    } catch (e: Exception) { fallo() }
                }
                override fun onDisconnected(d: CameraDevice) { d.close() }
                override fun onError(d: CameraDevice, error: Int) { d.close(); fallo() }
            }, handler)
        } catch (e: Exception) {
            DebugLog.err("WEBCAM camara", e)
            fallo()
        }
    }

    private fun fallo() {
        runOnUiThread { texto.text = "No se pudo usar la cámara. Cierra otras apps (o la vigilancia) y vuelve a abrir." }
    }

    private fun aJpeg(img: Image): ByteArray {
        val (py, pu, pv) = img.planes
        fun bytes(b: java.nio.ByteBuffer) = ByteArray(b.remaining()).also { b.get(it) }
        val nv = ByteArray(img.width * img.height * 3 / 2)
        WebcamLogica.nv21(img.width, img.height, bytes(py.buffer), py.rowStride, bytes(pu.buffer), bytes(pv.buffer), pu.rowStride, pu.pixelStride, nv)
        val out = ByteArrayOutputStream()
        YuvImage(nv, ImageFormat.NV21, img.width, img.height, null).compressToJpeg(Rect(0, 0, img.width, img.height), 75, out)
        return out.toByteArray()
    }

    private fun mostrar(jpeg: ByteArray) {
        val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = 2 })
        runOnUiThread { vista.setImageBitmap(bmp) }
    }

    private fun cerrarCamara() {
        turno++
        runCatching { camara?.close() }
        camara = null
        hilo?.quitSafely()
        runCatching { hilo?.join(500) }
        hilo = null
        runCatching { lector?.close() }
        lector = null
    }

    @SuppressLint("MissingPermission")
    private fun encenderMicro() {
        val servidor = web ?: return
        if (conMicro) return
        val minimo = AudioRecord.getMinBufferSize(Webcam.HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, Webcam.HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimo, 8192))
        } catch (e: Exception) { DebugLog.err("WEBCAM micro", e); null }
        if (r == null || r.state != AudioRecord.STATE_INITIALIZED || runCatching { r.startRecording() }.isFailure) {
            r?.release()
            micro.text = "Micrófono: no disponible"
            return
        }
        conMicro = true
        grabando = true
        micro.text = "Micrófono: encendido"
        hiloMicro = thread(name = "webcam-micro") {
            val trozo = ByteArray(4096)
            try {
                while (grabando) {
                    val n = r.read(trozo, 0, trozo.size)
                    if (n <= 0) break
                    servidor.publicarSonido(trozo.copyOf(n))
                }
            } finally {
                runCatching { r.stop() }
                r.release()
            }
        }
    }

    private fun apagarMicro() {
        grabando = false
        runCatching { hiloMicro?.join(500) }
        hiloMicro = null
        conMicro = false
        micro.text = "Micrófono: apagado"
    }

    private fun parar() {
        apagarMicro()
        cerrarCamara()
        web?.parar()
        web = null
    }
}
