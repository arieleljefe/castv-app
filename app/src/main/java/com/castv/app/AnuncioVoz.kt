package com.castv.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * [ANUNCIO-TV-1b] Más › TV › «Mensaje de voz a la TV»: se graba un mensaje con el micrófono del teléfono (hasta 60 s) y se manda
 * a la TV como un WAV por `/voz/<n>.wav` y `TvController.setUriAndPlay`, el mismo camino que el tono de prueba (R15: cualquier TV que
 * ya reciba audio por ese camino). La grabación vive solo en memoria: no se guarda en el teléfono ni va al `/log`, que solo anota
 * la duración (R9). No es un intercomunicador: sale por la TV con unos segundos de retraso y no se puede contestar desde la TV.
 */
object AnuncioVoz {
    const val RATE = 16000
    const val MAX_SEG = 60
    private const val MIN_BYTES = RATE      // 0,5 s de 16 bits mono: menos que eso se descarta

    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var wav: ByteArray? = null    // el mensaje ya grabado y listo para mandar
    @Volatile private var seq = 0                    // número de /voz/<n>.wav: cambia con cada envío
    @Volatile private var grabando = false
    @Volatile private var parar = false
    @Volatile private var descartar = false          // el panel se cerró con la grabación en marcha: se tira lo grabado

    /** Lo pide `MediaServer.serveVoz`: solo vale el número del último envío; otro número = ya no existe. */
    fun bytesFor(n: Int): ByteArray? = if (n == seq) wav else null

    /** [SINCRONIA-MIC-1] Deja [datos] como el WAV vigente y devuelve su número de /voz/<n>.wav. */
    fun publicar(datos: ByteArray): Int = synchronized(this) { wav = datos; seq += 1; seq }

    /** Cabecera WAV de 44 bytes + el audio PCM de 16 bits, mono, a [rate] Hz. */
    fun envolverWav(pcm: ByteArray, rate: Int = RATE): ByteArray {
        val total = 44 + pcm.size
        val out = ByteArray(total)
        fun s(o: Int, t: String) { for (i in t.indices) out[o + i] = t[i].code.toByte() }
        fun i32(o: Int, v: Int) { out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte(); out[o + 2] = (v shr 16).toByte(); out[o + 3] = (v shr 24).toByte() }
        fun i16(o: Int, v: Int) { out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte() }
        s(0, "RIFF"); i32(4, total - 8); s(8, "WAVE")
        s(12, "fmt "); i32(16, 16); i16(20, 1); i16(22, 1); i32(24, rate); i32(28, rate * 2); i16(32, 2); i16(34, 16)
        s(36, "data"); i32(40, pcm.size)
        System.arraycopy(pcm, 0, out, 44, pcm.size)
        return out
    }

    /** Sube el volumen de un audio flojo (hasta 4 veces) para que el pico llegue cerca del máximo; uno que ya suena fuerte no se toca. */
    fun normalizar(pcm: ByteArray): ByteArray {
        var pico = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val v = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            val a = if (v < 0) -v else v
            if (a > pico) pico = a
            i += 2
        }
        if (pico <= 0) return pcm
        val g = minOf(4.0, 0.9 * 32767.0 / pico)
        if (g < 1.2) return pcm
        val out = ByteArray(pcm.size)
        i = 0
        while (i + 1 < pcm.size) {
            val v = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            val n = (v * g).toInt().coerceIn(-32768, 32767)
            out[i] = n.toByte(); out[i + 1] = (n shr 8).toByte()
            i += 2
        }
        return out
    }

    /** Segundos que dura un audio PCM de 16 bits mono a [RATE] Hz. */
    fun segundos(pcmBytes: Int): Double = pcmBytes / (RATE * 2.0)

    fun hayPermiso(act: MainActivity): Boolean =
        ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Panel de «Más › Mensaje de voz a la TV»: grabar, parar y mandar a la TV. */
    fun panel(act: MainActivity, volver: (() -> Unit)?) {
        if (!hayPermiso(act)) {
            ActivityCompat.requestPermissions(act, arrayOf(Manifest.permission.RECORD_AUDIO), act.reqVoz)
            return
        }
        VoiceCommands.ceder(90)   // [VOZ-MANOS-3]
        val dp = act.resources.displayMetrics.density
        val box = android.widget.LinearLayout(act).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, (8 * dp).toInt(), p, (8 * dp).toInt())
        }
        val estado = android.widget.TextView(act).apply {
            text = "Toca «Grabar» y habla cerca del teléfono (hasta $MAX_SEG s)."
            textSize = 16f
        }
        val bRec = android.widget.Button(act).apply { text = "⏺ Grabar" }
        box.addView(estado)
        box.addView(bRec)
        var pcmListo: ByteArray? = null
        val dlg = HojaAlerta(act)
            .setTitle("🎙 Mensaje de voz a la TV")
            .setView(box)
            .setPositiveButton("Mandar a la TV", null)
            .setNegativeButton("Cancelar") { _, _ -> volver?.invoke() }
            .create()
        dlg.setOnDismissListener { if (grabando) { descartar = true; parar = true } }   // cerrar el panel con la grabación en marcha la corta y la descarta
        dlg.show()
        val bMandar = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
        bMandar.isEnabled = false

        fun alTerminar(pcm: ByteArray?, motivo: String?) {
            ui.post {
                bRec.text = "⏺ Grabar"
                if (pcm == null) { estado.text = motivo ?: "No se pudo grabar"; return@post }
                if (pcm.size < MIN_BYTES) { estado.text = "Quedó muy corto: graba otra vez"; return@post }
                pcmListo = pcm
                estado.text = "Listo: %.0f s. «Mandar a la TV» o graba otra vez.".format(segundos(pcm.size))
                bMandar.isEnabled = true
            }
        }
        bRec.setOnClickListener {
            if (grabando) { parar = true; return@setOnClickListener }
            bMandar.isEnabled = false
            pcmListo = null
            bRec.text = "⏹ Parar"
            estado.text = "Grabando…"
            grabar({ p, m -> alTerminar(p, m) }) { seg -> ui.post { if (grabando) estado.text = "Grabando… $seg s" } }
        }
        bMandar.setOnClickListener {
            val pcm = pcmListo ?: return@setOnClickListener
            try { dlg.dismiss() } catch (e: Exception) { }
            mandar(act, pcm)
        }
    }

    private fun grabar(fin: (ByteArray?, String?) -> Unit, tic: (Int) -> Unit) {
        if (grabando) return
        grabando = true
        parar = false
        descartar = false
        Thread {
            var rec: AudioRecord? = null
            var pcm: ByteArray? = null
            var motivo: String? = null
            try {
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (min <= 0) throw IllegalStateException("sin micrófono")
                val buf = ByteArray(maxOf(min, 4096))
                rec = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf.size * 2)
                if (rec.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("el micrófono no arranca")
                val out = ByteArrayOutputStream()
                val tope = RATE * 2 * MAX_SEG
                var ultimo = -1
                rec.startRecording()
                while (!parar && out.size() < tope) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) break
                    out.write(buf, 0, minOf(n, tope - out.size()))
                    val seg = out.size() / (RATE * 2)
                    if (seg != ultimo) { ultimo = seg; tic(seg) }
                }
                pcm = if (descartar) null else out.toByteArray()
                if (descartar) motivo = "Grabación descartada"
            } catch (e: Exception) {
                DebugLog.err("ANUNCIO-TV-1b grabar", e)
                motivo = "No se pudo usar el micrófono (¿otra app lo tiene?)"
            } finally {
                try { rec?.stop() } catch (e: Exception) { }
                try { rec?.release() } catch (e: Exception) { }
                grabando = false
            }
            fin(pcm, motivo)
        }.apply { isDaemon = true }.start()
    }

    private fun mandar(act: MainActivity, pcm: ByteArray) {
        enviarWav(act, envolverWav(normalizar(pcm)), "ANUNCIO-TV-1b", "🎙 Mensaje en la TV", segundos(pcm.size))
    }

    /** Manda a la TV un WAV ya hecho por `/voz/<n>.wav`. Lo usan la grabación (1b) y la voz del sistema (1c). Avisa al terminar; nada del contenido va al `/log` (R9). */
    private fun enviarWav(act: MainActivity, datos: ByteArray, etiqueta: String, aviso: String, seg: Double) {
        Thread {
            val motivo: String? = try {
                val tv = TvController.tvIp
                val phoneIp = if (tv != null) CastvNet.localIpAddress(tv) else null
                when {
                    tv == null -> "No hay TV elegida (Más › Elegir TV)"
                    phoneIp == null -> "No se pudo determinar la red: conéctate al mismo Wi-Fi que la TV"
                    ServerState.error != null -> "Sin puerto libre (8000-8010): la TV no podrá leer el audio"
                    else -> {
                        val n = synchronized(this) {
                            wav = datos
                            seq += 1
                            seq
                        }
                        val url = "http://$phoneIp:${ServerPort.port}/voz/$n.wav"
                        val ok = TvController.setUriAndPlay(url, "Mensaje de voz", "audio/wav", true)
                        if (ok) null else "La TV no aceptó el audio. ¿Está encendida?"
                    }
                }
            } catch (e: Exception) {
                DebugLog.err("$etiqueta mandar", e)
                "No se pudo mandar el mensaje"
            }
            if (motivo == null) DebugLog.add("$etiqueta: mandado (%.0f s)".format(seg))
            ui.post {
                if (act.isFinishing) return@post
                act.toast(if (motivo != null) "⚠️ $motivo" else aviso)
            }
        }.apply { isDaemon = true }.start()
    }

    private var tts: TextToSpeech? = null
    @Volatile private var leyendo = false

    /**
     * [ANUNCIO-TV-1c] Lee [texto] en voz alta con la voz del sistema (`TextToSpeech.synthesizeToFile`, un WAV temporal en la caché que se borra
     * al momento) y lo manda a la TV por el mismo camino que la grabación. El texto no se guarda ni va al `/log` (R9).
     */
    fun leer(act: MainActivity, texto: String) {
        if (leyendo) { act.toast("Ya estoy preparando la voz"); return }
        leyendo = true
        act.toast("🔊 Preparando la voz…")
        val app = act.applicationContext
        val archivo = File(app.cacheDir, "anuncio_voz_tts.wav")
        fun cerrar(motivo: String?, datos: ByteArray?) {
            leyendo = false
            try { archivo.delete() } catch (e: Exception) { }
            try { tts?.shutdown() } catch (e: Exception) { }
            tts = null
            ui.post {
                if (act.isFinishing) return@post
                if (datos == null) act.toast("⚠️ " + (motivo ?: "No se pudo preparar la voz"))
                else enviarWav(act, datos, "ANUNCIO-TV-1c", "🔊 Leyendo en la TV", maxOf(0.0, (datos.size - 44) / 32000.0))
            }
        }
        try {
            var motor: TextToSpeech? = null
            motor = TextToSpeech(app) { st ->
                val m = motor
                if (st != TextToSpeech.SUCCESS || m == null) { cerrar("Este teléfono no tiene voz del sistema (Ajustes › Idioma › Texto a voz)", null); return@TextToSpeech }
                try {
                    val r = m.setLanguage(Locale.getDefault())
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        cerrar("La voz del sistema no tiene este idioma (Ajustes › Idioma › Texto a voz)", null); return@TextToSpeech
                    }
                    m.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) { }
                        override fun onDone(utteranceId: String?) {
                            val datos = try { if (archivo.length() > 44) archivo.readBytes() else null } catch (e: Exception) { null }
                            cerrar(if (datos == null) "La voz salió vacía" else null, datos)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) { cerrar("La voz del sistema falló", null) }
                    })
                    val q = m.synthesizeToFile(texto, android.os.Bundle(), archivo, "anuncio_voz")
                    if (q != TextToSpeech.SUCCESS) cerrar("La voz del sistema no pudo empezar", null)
                } catch (e: Exception) {
                    DebugLog.err("ANUNCIO-TV-1c voz", e)
                    cerrar("La voz del sistema falló", null)
                }
            }
            tts = motor
        } catch (e: Exception) {
            DebugLog.err("ANUNCIO-TV-1c", e)
            cerrar("No se pudo abrir la voz del sistema", null)
        }
    }

    /** Suelta el mensaje de la memoria (se llama al grabar otro o desde quien quiera limpiar). */
    fun soltar() { wav = null }
}
