package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * [DOBLAJE-1c] Guarda una copia del video del telefono con la voz del sistema mezclada (`nombre (doblado).mp4` en
 * Descargas). 1) Genera la voz de cada frase a un archivo temporal (TextToSpeech.synthesizeToFile) y las junta en UNA
 * pista de audio en el tiempo de cada frase. 2) Media3 Transformer vuelve a codificar el audio con un procesador propio
 * que mezcla esa pista y baja el original mientras habla (el video se copia o recodifica segun el formato).
 * Mismo candado (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto. Todo en el telefono. El original no se
 * toca y no se guarda ni se escribe en el /log el nombre del archivo ni el texto (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object DoblajeVideo {

    class Frase(val iniMs: Long, val finMs: Long, val texto: String)

    private class Voz(val ok: Boolean, val mensaje: String, val cancelado: Boolean = false,
                      val rate: Int = 0, val ini: LongArray = LongArray(0), val fin: LongArray = LongArray(0))

    private const val MAX_FRASES = 4000
    private const val BAJA = 0.15          // volumen del original mientras habla la voz
    private const val MARGEN_MS = 150L     // el original baja un poco antes y sube un poco despues

    @Volatile private var cancelFlag = false

    fun show(act: Activity, uri: Uri, name: String, frases: List<Frase>, idioma: String) {
        if (act.isFinishing || act.isDestroyed) return
        if (frases.isEmpty()) { CastvToast.makeText(act.applicationContext, "No hay subtítulos", Toast.LENGTH_SHORT).show(); return }
        if (frases.size > MAX_FRASES) {
            CastvToast.makeText(act.applicationContext, "Son demasiadas frases (${frases.size}); el máximo es $MAX_FRASES", Toast.LENGTH_LONG).show()
            return
        }
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        HojaAlerta(act)
            .setTitle("🗣 Guardar video doblado")
            .setMessage("Se genera la voz de ${frases.size} frases y se mezcla con el audio (el original baja mientras habla). " +
                "Puede tardar varios minutos y gasta batería: conviene tener el cargador. Se guarda una copia en Descargas; el original no se toca.")
            .setPositiveButton("Guardar") { _, _ -> start(act, uri, name, frases, idioma) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------------------ Avisos finales

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Doblaje cancelado", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🗣", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "🗣 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🗣 No se pudo doblar", message, null)
            CastvToast.makeText(app, "No se pudo doblar: $message", Toast.LENGTH_LONG).show()
        }
    }

    private fun saveTemp(app: Context, act: Activity, dlg: AlertDialog?, tmp: File, name: String) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            var msg = "No se pudo guardar en Descargas"
            try {
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (doblado).mp4", "video/mp4")
                sink = s
                FileInputStream(tmp).use { input ->
                    val b = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        s.stream.write(b, 0, n)
                    }
                }
                s.stream.flush()
                savedAs = s.commit()
                uri = s.savedUri()
                ok = true
            } catch (e: Throwable) {
                msg = "No se pudo guardar en Descargas (¿falta espacio?)"
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { tmp.delete() } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post { finish(app, act, dlg, ok, false, msg, savedAs, uri) }
        }
    }

    // ------------------------------------------------------------ Trabajo

    private fun start(act: Activity, uri: Uri, name: String, frases: List<Frase>, idioma: String) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🗣 Video doblado"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
            .setTitle(title)
            .setMessage("Preparando… No cierres esta pantalla.")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                cancelFlag = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val pcm = File(app.cacheDir, "castv_doblaje.pcm")
        val tmp = File(app.cacheDir, "castv_doblaje.mp4")
        try { pcm.delete() } catch (e: Exception) { }
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        val parar: () -> Boolean = { cancelFlag || LinkJobNotifier.cancel }
        fun aviso(text: String, pct: Int) {
            main.post {
                if (dlg == null) LinkJobNotifier.progress(app, title, text, pct)
                else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
            }
        }
        thread {
            val voz = try {
                generarVoz(app, frases, idioma, pcm, parar) { n -> aviso("Preparando la voz… $n de ${frases.size}", n * 100 / frases.size) }
            } catch (e: Throwable) {
                Voz(false, "Error: " + e.javaClass.simpleName)
            }
            main.post {
                if (!voz.ok) {
                    try { pcm.delete() } catch (e: Exception) { }
                    finish(app, act, dlg, false, voz.cancelado, voz.mensaje, "", null)
                    return@post
                }
                mezclar(act, app, dlg, uri, name, pcm, tmp, voz, title, main)
            }
        }
    }

    /** Hilo aparte: junta la voz de todas las frases en [pcm] (16 bits, mono, a la velocidad de la voz del sistema). */
    private fun generarVoz(app: Context, frases: List<Frase>, idioma: String, pcm: File, parar: () -> Boolean, progreso: (Int) -> Unit): Voz {
        val listoTts = CountDownLatch(1)
        val iniciado = BooleanArray(1)
        val tts = TextToSpeech(app) { estado -> iniciado[0] = (estado == TextToSpeech.SUCCESS); listoTts.countDown() }
        var out: BufferedOutputStream? = null
        try {
            if (!listoTts.await(10, TimeUnit.SECONDS) || !iniciado[0]) return Voz(false, "Este teléfono no tiene voz del sistema")
            val r = try { tts.setLanguage(Locale.forLanguageTag(idioma)) } catch (e: Exception) { TextToSpeech.LANG_NOT_SUPPORTED }
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                DebugLog.add("DOBLAJE-1c: voz no disponible para " + idioma)
                return Voz(false, "La voz del sistema no tiene ese idioma (Ajustes de Android › Texto a voz)")
            }
            val espera = arrayOfNulls<CountDownLatch>(1)
            val bien = BooleanArray(1)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { }
                override fun onDone(utteranceId: String?) { bien[0] = true; espera[0]?.countDown() }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { bien[0] = false; espera[0]?.countDown() }
            })
            val wav = File(app.cacheDir, "castv_doblaje_f.wav")
            out = BufferedOutputStream(FileOutputStream(pcm), 256 * 1024)
            var rate = 0
            var cursor = 0L
            var hechas = 0
            var fallos = 0
            val ini = ArrayList<Long>()
            val fin = ArrayList<Long>()
            val ceros = ByteArray(8192)
            for (i in frases.indices) {
                if (parar()) return Voz(false, "Cancelado", cancelado = true)
                progreso(i + 1)
                val f = frases[i]
                if (f.texto.isBlank()) continue
                try { wav.delete() } catch (e: Exception) { }
                espera[0] = CountDownLatch(1)
                bien[0] = false
                val seg = ((f.finMs - f.iniMs) / 1000.0).coerceAtLeast(0.5)
                try { tts.setSpeechRate((f.texto.length / 14.0 / seg).coerceIn(0.9, 2.0).toFloat()) } catch (e: Exception) { }
                val res = try { tts.synthesizeToFile(f.texto, Bundle(), wav, "f$i") } catch (e: Exception) { TextToSpeech.ERROR }
                if (res != TextToSpeech.SUCCESS) { fallos++; continue }
                if (!(espera[0]?.await(30, TimeUnit.SECONDS) ?: false) || !bien[0]) { fallos++; continue }
                val w = leerWav(wav)
                if (w == null) { fallos++; continue }
                if (rate == 0) rate = w.first
                if (w.first != rate) { fallos++; continue }
                val voz = w.second
                val iniS = maxOf(cursor, f.iniMs * rate / 1000L)
                val sigS = if (i + 1 < frases.size) frases[i + 1].iniMs * rate / 1000L else Long.MAX_VALUE
                val cupo = sigS - iniS
                if (cupo <= 0L) continue   // la frase siguiente empieza a la vez: no hay sitio
                var falta = iniS - cursor
                while (falta > 0L) {
                    val z = minOf(falta, ceros.size.toLong() / 2L).toInt()
                    out.write(ceros, 0, z * 2)
                    falta -= z
                }
                val n = minOf(voz.size.toLong(), cupo).toInt()
                if (n < voz.size) {   // se corta antes de la frase siguiente: bajada corta para que no suene un chasquido
                    val rampa = minOf(n, rate / 100)
                    for (k in 0 until rampa) voz[n - rampa + k] = (voz[n - rampa + k] * (1.0 - (k + 1.0) / rampa)).toInt().toShort()
                }
                val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                bb.asShortBuffer().put(voz, 0, n)
                out.write(bb.array(), 0, n * 2)
                cursor = iniS + n
                val a = maxOf(0L, iniS * 1000L / rate - MARGEN_MS)
                val b = cursor * 1000L / rate + MARGEN_MS
                ini.add(a)
                fin.add(if (fin.isNotEmpty()) maxOf(b, fin[fin.size - 1]) else b)
                hechas++
            }
            out.flush()
            DebugLog.add("DOBLAJE-1c: voz de $hechas frases, $fallos sin voz")
            if (hechas == 0 || rate == 0) return Voz(false, "No se pudo generar la voz")
            return Voz(true, "", rate = rate, ini = ini.toLongArray(), fin = fin.toLongArray())
        } finally {
            try { out?.close() } catch (e: Exception) { }
            try { tts.stop() } catch (e: Exception) { }
            try { tts.shutdown() } catch (e: Exception) { }
            try { File(app.cacheDir, "castv_doblaje_f.wav").delete() } catch (e: Exception) { }
        }
    }

    /** WAV de 16 bits a (velocidad, muestras en mono). null si no es un WAV que se entienda. */
    private fun leerWav(f: File): Pair<Int, ShortArray>? {
        val b = try { f.readBytes() } catch (e: Exception) { return null }
        if (b.size < 44 || String(b, 0, 4, Charsets.ISO_8859_1) != "RIFF") return null
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var p = 12L
        var fmt = 0
        var ch = 0
        var rate = 0
        var bits = 0
        while (p + 8 <= b.size) {
            val pi = p.toInt()
            val id = String(b, pi, 4, Charsets.ISO_8859_1)
            var sz = bb.getInt(pi + 4).toLong() and 0xFFFFFFFFL
            val body = pi + 8
            if (id == "fmt " && body + 16 <= b.size) {
                fmt = bb.getShort(body).toInt() and 0xFFFF
                ch = bb.getShort(body + 2).toInt()
                rate = bb.getInt(body + 4)
                bits = bb.getShort(body + 14).toInt()
            } else if (id == "data") {
                if ((fmt != 1 && fmt != 0xFFFE) || bits != 16 || ch < 1 || rate < 8000) return null
                val avail = (b.size - body).toLong()
                if (sz == 0L || sz > avail) sz = avail
                val frames = (sz / (2L * ch)).toInt()
                val out = ShortArray(frames)
                for (k in 0 until frames) {
                    var s = 0
                    for (c in 0 until ch) s += bb.getShort(body + (k * ch + c) * 2).toInt()
                    out[k] = (s / ch).toShort()
                }
                return Pair(rate, out)
            }
            p = body.toLong() + sz + (sz and 1L)
        }
        return null
    }

    /** Hilo principal (Transformer lo exige): recodifica el audio mezclando la pista de voz y guarda el resultado. */
    private fun mezclar(act: Activity, app: Context, dlg: AlertDialog?, uri: Uri, name: String, pcm: File, tmp: File, voz: Voz, title: String, main: Handler) {
        var proc: DoblajeMezcla? = null
        fun limpiar() {
            try { proc?.cerrar() } catch (e: Exception) { }
            try { pcm.delete() } catch (e: Exception) { }
        }
        try {
            val p = DoblajeMezcla(pcm.absolutePath, voz.rate, voz.ini, voz.fin)
            proc = p
            val audio = ArrayList<AudioProcessor>()
            audio.add(p)
            val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
                .setEffects(Effects(audio, ArrayList<Effect>()))
                .build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (cancelFlag || LinkJobNotifier.cancel) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        try { tmp.delete() } catch (e: Exception) { }
                        limpiar()
                        finish(app, act, dlg, false, true, "Cancelado", "", null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val text = "Mezclando la voz… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
                    main.postDelayed(this, 500)
                }
            }
            transformer = Transformer.Builder(app)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        val aplicado = p.aplicado
                        limpiar()
                        if (!aplicado) {
                            try { tmp.delete() } catch (e: Exception) { }
                            finish(app, act, dlg, false, false, "este video no tiene un audio en el que se pueda mezclar la voz", "", null)
                            return
                        }
                        if (dlg == null) LinkJobNotifier.progress(app, title, "Guardando en Descargas…", -1)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage("Guardando en Descargas…")
                        saveTemp(app, act, dlg, tmp, name)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        try { tmp.delete() } catch (e: Exception) { }
                        limpiar()
                        finish(app, act, dlg, false, false, "formato no compatible o error del codificador (${exportException.errorCodeName})", "", null)
                    }
                })
                .build()
            transformer.start(edited, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            limpiar()
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }

    /** Lee la pista de voz (PCM crudo de 16 bits, mono) por bloques, sin cargarla entera en memoria. */
    private class VozPista(path: String) {
        private val raf = RandomAccessFile(path, "r")
        private val total = raf.length() / 2L
        private val blk = ByteArray(BLOQUE * 2)
        private var blkIni = -1L

        fun en(i: Long): Int {
            if (i < 0L || i >= total) return 0
            if (blkIni < 0L || i < blkIni || i >= blkIni + BLOQUE) {
                blkIni = (i / BLOQUE) * BLOQUE
                raf.seek(blkIni * 2L)
                val n = raf.read(blk, 0, blk.size)
                for (k in maxOf(0, n) until blk.size) blk[k] = 0
            }
            val o = ((i - blkIni) * 2L).toInt()
            return ((blk[o + 1].toInt() shl 8) or (blk[o].toInt() and 0xFF))
        }

        fun cerrar() { try { raf.close() } catch (e: Exception) { } }

        companion object { const val BLOQUE = 32768 }
    }

    /** Mezcla la pista de voz con el audio original (PCM de 16 bits) y baja el original en los tramos de voz. */
    private class DoblajeMezcla(private val path: String, private val vozRate: Int, private val ini: LongArray, private val fin: LongArray) : BaseAudioProcessor() {
        @Volatile var aplicado = false
        private var pista: VozPista? = null
        private var pos = 0L
        private var idx = 0
        private var g = 1.0
        private var paso = 0.0
        private var tMs = 0L

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
            paso = (1.0 - BAJA) / (0.03 * inputAudioFormat.sampleRate)   // la bajada y la subida duran unos 30 ms
            aplicado = true
            return inputAudioFormat
        }

        override fun onFlush() {
            pos = 0L; idx = 0; g = 1.0; tMs = 0L
        }

        override fun onReset() { cerrar() }

        fun cerrar() {
            try { pista?.cerrar() } catch (e: Exception) { }
            pista = null
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            val remaining = inputBuffer.remaining()
            if (remaining == 0) return
            val ch = maxOf(1, inputAudioFormat.channelCount)
            val frameBytes = 2 * ch
            val sr = inputAudioFormat.sampleRate.toLong()
            val p = pista ?: VozPista(path).also { pista = it }
            val out = replaceOutputBuffer(remaining)
            var n = inputBuffer.position()
            val end = inputBuffer.limit()
            while (n + frameBytes <= end) {
                if ((pos and 63L) == 0L) {
                    tMs = pos * 1000L / sr
                    while (idx < ini.size && tMs > fin[idx]) idx++
                }
                val dentro = idx < ini.size && tMs >= ini[idx]
                val meta = if (dentro) BAJA else 1.0
                if (g > meta) g = maxOf(meta, g - paso) else if (g < meta) g = minOf(meta, g + paso)
                val v = p.en(pos * vozRate / sr)
                for (k in 0 until ch) {
                    val s = inputBuffer.getShort(n + 2 * k).toInt()
                    out.putShort((s * g + v).toInt().coerceIn(-32768, 32767).toShort())
                }
                n += frameBytes
                pos++
            }
            inputBuffer.position(end)
            out.flip()
        }
    }
}
