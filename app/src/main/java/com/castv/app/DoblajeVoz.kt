package com.castv.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * [DOBLAJE-1b] Dice las frases de los subtitulos con la voz del sistema (TextToSpeech). Avisa cuando empieza y cuando
 * termina de hablar para que el reproductor baje y devuelva el volumen del original. Todo en el telefono.
 */
class DoblajeVoz(ctx: Context, private val idioma: String, private val alHablar: (Boolean) -> Unit,
                 private val alFallar: (String) -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var listo = false
    private var cerrado = false
    private var contador = 0

    init {
        tts = try {
            TextToSpeech(ctx.applicationContext) { estado ->
                main.post {
                    if (cerrado) { try { tts?.shutdown() } catch (e: Exception) { }; return@post }
                    val t = tts
                    if (estado != TextToSpeech.SUCCESS || t == null) { alFallar("Este teléfono no tiene voz del sistema"); return@post }
                    val r = try { t.setLanguage(Locale.forLanguageTag(idioma)) } catch (e: Exception) { TextToSpeech.LANG_NOT_SUPPORTED }
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                        DebugLog.add("DOBLAJE-1b: voz no disponible para " + idioma)
                        alFallar("La voz del sistema no tiene ese idioma. Instálalo en Ajustes de Android › Texto a voz")
                        return@post
                    }
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) { main.post { if (!cerrado) alHablar(true) } }
                        override fun onDone(id: String?) { main.post { if (!cerrado && id == "d$contador") alHablar(false) } }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) { main.post { if (!cerrado && id == "d$contador") alHablar(false) } }
                    })
                    listo = true
                }
            }
        } catch (e: Exception) {
            DebugLog.add("DOBLAJE-1b: " + e.javaClass.simpleName)
            alFallar("Este teléfono no tiene voz del sistema")
            null
        }
    }

    /** Dice [texto] de golpe (corta lo anterior). [duracionMs] ajusta la velocidad para que quepa, hasta 2x. */
    fun decir(texto: String, duracionMs: Int) {
        val t = tts ?: return
        if (!listo || cerrado || texto.isBlank()) return
        val seg = (duracionMs / 1000.0).coerceAtLeast(0.5)
        val rate = (texto.length / 14.0 / seg).coerceIn(0.9, 2.0)
        try {
            t.setSpeechRate(rate.toFloat())
            contador++
            t.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "d$contador")
        } catch (e: Exception) { }
    }

    fun callar() {
        try { tts?.stop() } catch (e: Exception) { }
        contador++
        if (!cerrado) alHablar(false)
    }

    fun cerrar() {
        cerrado = true
        try { tts?.stop() } catch (e: Exception) { }
        try { tts?.shutdown() } catch (e: Exception) { }
        tts = null
    }
}
