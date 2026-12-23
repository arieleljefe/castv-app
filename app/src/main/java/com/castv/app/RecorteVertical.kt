package com.castv.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import java.io.File
import kotlin.concurrent.thread

/**
 * [CLIPS-47b] Visor de video › ⋯ › Editar este video… › «Recortar a vertical»: pasa un video horizontal a 9:16 moviendo
 * el encuadre hacia la cara más grande o, si no hay caras, hacia lo que se mueve. Crea un .mp4 nuevo; el original no se toca.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object RecorteVertical {
    private const val PASO = 0.5f          // segundos entre muestras
    private const val MAX_MS = 300_000L    // 5 min
    private const val TITULO = "Recortar a vertical"

    @Volatile private var parar = false

    private fun aviso(a: Activity, m: String) = CastvToast.makeText(a, m, android.widget.Toast.LENGTH_LONG).show()

    fun abrir(a: Activity, uri: Uri, nombre: String) {
        val m = VideoReduce.meta(a.applicationContext, uri)
        when {
            m == null -> aviso(a, "No pude leer este video")
            m.w * 16 <= m.h * 9 -> aviso(a, "Este video ya es vertical")
            m.durMs > MAX_MS -> aviso(a, "Máximo 5 minutos: guarda antes un clip con «Clips destacados» o «Cortar video»")
            else -> Hojas.confirm(a, TITULO, "Crea una copia 9:16 que sigue las caras o el movimiento. Se pierde lo de los lados, tarda un rato y hay que dejar esta pantalla abierta.", "Crear") {
                empezar(a, uri, nombre, m)
            }
        }
    }

    private fun empezar(a: Activity, uri: Uri, nombre: String, m: VideoReduce.Meta) {
        if (!Mp3Converter.running.compareAndSet(false, true)) { aviso(a, "Ya hay una conversión en curso"); return }
        parar = false
        val app = a.applicationContext
        val texto = Hojas.texto(a, "Mirando el video…")
        val hoja = Hojas.panel(a, TITULO, view = texto, cancelable = false, botones = listOf(
            Hojas.Boton("Cancelar", cierra = false) { parar = true; texto.text = "Cancelando…" }))
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val ancho = (m.h * 9f / 16f) / m.w
        fun fin(msg: String?) {
            Mp3Converter.running.set(false)
            if (a.isFinishing || a.isDestroyed) return
            a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            try { hoja.dismiss() } catch (e: Exception) { }
            if (msg != null) Hojas.aviso(a, TITULO, msg, "OK")
        }
        thread {
            var camino: FloatArray? = null
            try {
                val vistos = mirar(a, uri, m.durMs) { pct -> a.runOnUiThread { texto.text = "Mirando el video… $pct %" } }
                if (vistos != null) camino = RecorteLogica.camino(vistos, ancho)
            } catch (e: Throwable) {
                DebugLog.add("CLIPS-47b: falló al mirar (" + e.javaClass.simpleName + ")")
            }
            a.runOnUiThread {
                val c = camino
                when {
                    parar || a.isDestroyed -> fin(null)
                    c == null -> fin("No se pudo analizar el video")
                    else -> exportar(a, uri, nombre, c, ancho, m, texto) { fin(it) }
                }
            }
        }
    }

    /** Dónde está la acción en cada muestra. null = cancelado. */
    private fun mirar(a: Activity, uri: Uri, durMs: Long, avance: (Int) -> Unit): List<Float?>? {
        val mr = MediaMetadataRetriever()
        val detector = FaceDetection.getClient()
        try {
            mr.setDataSource(a.applicationContext, uri)
            val n = (durMs / (PASO * 1000)).toInt() + 1
            val out = ArrayList<Float?>(n)
            var antes: IntArray? = null
            for (i in 0 until n) {
                if (parar || a.isDestroyed) return null
                val us = (i * PASO * 1_000_000L).toLong()
                val crudo = if (Build.VERSION.SDK_INT >= 27) mr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 640, 640)
                    else mr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
                if (crudo == null) { out.add(null); continue }
                val b = crudo.copy(Bitmap.Config.ARGB_8888, false)
                val cara = Tasks.await(detector.process(InputImage.fromBitmap(b, 0)))
                    .maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                val gris = grises(b)
                out.add(if (cara != null) cara.boundingBox.exactCenterX() / b.width else movimiento(antes, gris))
                antes = gris
                b.recycle()
                if (b !== crudo) crudo.recycle()
                avance(i * 100 / n)
            }
            return out
        } finally {
            detector.close()
            try { mr.release() } catch (e: Exception) { }
        }
    }

    private const val GW = 64
    private const val GH = 36

    private fun grises(b: Bitmap): IntArray {
        val chico = Bitmap.createScaledBitmap(b, GW, GH, true)
        val px = IntArray(GW * GH)
        chico.getPixels(px, 0, GW, 0, 0, GW, GH)
        if (chico !== b) chico.recycle()
        return IntArray(px.size) { val c = px[it]; (((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255)) / 3 }
    }

    /** Centro de lo que cambió. null si casi nada cambió o cambió casi todo (corte de escena o la cámara se movió). */
    private fun movimiento(antes: IntArray?, ahora: IntArray): Float? {
        if (antes == null) return null
        var cuantos = 0
        var suma = 0L
        for (i in ahora.indices) if (kotlin.math.abs(ahora[i] - antes[i]) > 25) { cuantos++; suma += i % GW }
        if (cuantos < ahora.size / 100 || cuantos > ahora.size / 2) return null
        return (suma.toFloat() / cuantos + 0.5f) / GW
    }

    private fun exportar(a: Activity, uri: Uri, nombre: String, camino: FloatArray, ancho: Float, m: VideoReduce.Meta,
                         texto: android.widget.TextView, fin: (String?) -> Unit) {
        val app = a.applicationContext
        val tmp = File(app.cacheDir, "castv_vertical.mp4")
        tmp.delete()
        val alto = m.h - m.h % 2
        val anchoPx = (alto * 9 / 16) / 2 * 2
        val encuadre = object : MatrixTransformation {
            private var t0 = Long.MIN_VALUE
            override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(anchoPx, alto)
            override fun getMatrix(presentationTimeUs: Long): Matrix {
                if (t0 == Long.MIN_VALUE) t0 = presentationTimeUs
                val x = RecorteLogica.en(camino, (presentationTimeUs - t0) / 1_000_000f, PASO)
                // coordenadas de -1 a 1: se centra el punto elegido y se estira hasta llenar el ancho nuevo
                return Matrix().apply {
                    postTranslate(-(x * 2f - 1f), 0f)
                    postScale(1f / ancho, 1f)
                }
            }
        }
        val main = Handler(Looper.getMainLooper())
        var terminado = false
        try {
            val video = ArrayList<Effect>()
            video.add(encuadre)
            val editado = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setEffects(Effects(ArrayList<AudioProcessor>(), video))
                .build()
            lateinit var transformer: Transformer
            val vigilar = object : Runnable {
                override fun run() {
                    if (terminado) return
                    if (parar || a.isDestroyed) {
                        terminado = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        tmp.delete()
                        fin(null)
                        return
                    }
                    val h = ProgressHolder()
                    if (transformer.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) texto.text = "Creando el video… ${h.progress} %"
                    main.postDelayed(this, 500)
                }
            }
            transformer = Transformer.Builder(app)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (terminado) return
                        terminado = true
                        texto.text = "Guardando…"
                        guardar(a, tmp, nombre, fin)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (terminado) return
                        terminado = true
                        tmp.delete()
                        fin("No se pudo crear el video (${exportException.errorCodeName})")
                    }
                })
                .build()
            texto.text = "Creando el video…"
            transformer.start(editado, tmp.absolutePath)
            main.postDelayed(vigilar, 500)
        } catch (e: Throwable) {
            terminado = true
            tmp.delete()
            fin("No se pudo crear el video (" + e.javaClass.simpleName + ")")
        }
    }

    private fun guardar(a: Activity, tmp: File, nombre: String, fin: (String?) -> Unit) {
        val app = a.applicationContext
        thread {
            var sink: Mp3Converter.Sink? = null
            var guardado: String? = null
            var uri: Uri? = null
            try {
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(nombre) + " (vertical).mp4", "video/mp4")
                sink = s
                tmp.inputStream().use { it.copyTo(s.stream) }
                guardado = s.commit()
                uri = s.savedUri()
            } catch (e: Throwable) {
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                tmp.delete()
            }
            a.runOnUiThread {
                val g = guardado
                if (g == null) fin("No se pudo guardar (¿falta espacio?)")
                else {
                    fin(null)
                    if (!a.isFinishing && !a.isDestroyed) SavedFile.offer(a, "✂️", g, uri)
                }
            }
        }
    }
}
