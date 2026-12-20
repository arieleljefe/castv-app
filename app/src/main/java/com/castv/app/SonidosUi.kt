package com.castv.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * [SONIDO-UI-1] Sonidos al tocar. Apagado de fábrica. Los tonos se generan aquí (no hay archivos de audio)
 * y suenan como sonido de interfaz: no piden el foco de audio y no pisan lo que reproduce el teléfono.
 * El estilo se guarda en la clave `ui_sound` de las preferencias `castv` (entra en el respaldo de siempre).
 * 0 = No, 1 = Suave, 2 = Cassette, 3 = Neón, 4 = Cristal.
 */
object SonidosUi {
    val nombres: Array<String> = arrayOf(
        "No (sin sonido)", "Suave", "Cassette (clic seco)", "Neón (chispa)", "Cristal (campanita)")

    const val CLAVE = "ui_sound"
    const val HZ = 22050

    private val pistas = HashMap<Int, AudioTrack>()

    fun estilo(c: Context): Int =
        c.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt(CLAVE, 0).let { if (it in nombres.indices) it else 0 }

    @Synchronized
    fun poner(c: Context, i: Int) {
        c.getSharedPreferences("castv", Context.MODE_PRIVATE).edit()
            .putInt(CLAVE, if (i in nombres.indices) i else 0).apply()
        liberar()
    }

    @Synchronized
    fun liberar() {
        for (t in pistas.values) try { t.release() } catch (e: Exception) { }
        pistas.clear()
    }

    /** ¿El teléfono está en modo normal (no silencio ni vibración)? Si no, nada suena. */
    fun sonaria(c: Context): Boolean = try {
        (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode == AudioManager.RINGER_MODE_NORMAL
    } catch (e: Exception) { false }

    /**
     * Suena el estilo [estilo]. En el uso normal se calla si algo suena en el teléfono (música o video);
     * con [prueba] = true (al elegirlo en Ajustes) suena igual, salvo con el teléfono en silencio.
     */
    @Synchronized
    fun tocar(c: Context, estilo: Int, prueba: Boolean = false) {
        if (estilo <= 0 || estilo >= nombres.size || Build.VERSION.SDK_INT < 23) return
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
            if (!prueba && am.isMusicActive) return
            val t = pistas.getOrPut(estilo) { crear(estilo) }
            t.stop()
            t.reloadStaticData()
            t.play()
        } catch (e: Exception) {
            pistas.remove(estilo)?.let { try { it.release() } catch (x: Exception) { } }
        }
    }

    @androidx.annotation.RequiresApi(23)   // AudioTrack.Builder; tocar() ya comprueba la versión
    private fun crear(estilo: Int): AudioTrack {
        val data = muestras(estilo)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val fmt = AudioFormat.Builder()
            .setSampleRate(HZ)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val t = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(data.size * 2)
            .build()
        t.write(data, 0, data.size)
        return t
    }

    /** Las muestras (16 bits, mono, [HZ]) de cada estilo. Sin Android: se puede probar. Vacío si [estilo] no suena. */
    fun muestras(estilo: Int): ShortArray {
        val ms = when (estilo) { 1 -> 45; 2 -> 28; 3 -> 80; 4 -> 140; else -> return ShortArray(0) }
        val n = HZ * ms / 1000
        val out = ShortArray(n)
        var ruido = 12345
        for (i in 0 until n) {
            val t = i.toDouble() / HZ
            val ataque = if (i < HZ / 500) i.toDouble() / (HZ / 500) else 1.0   // 2 ms de subida: sin chasquido
            val v: Double = when (estilo) {
                1 -> 0.35 * sin(2 * PI * 880 * t) * exp(-t * 70)
                2 -> {
                    ruido = ruido * 1103515245 + 12345
                    val r = ((ruido shr 16) and 0x7FFF) / 16384.0 - 1.0
                    0.30 * (0.6 * r * exp(-t * 220) + 0.7 * sin(2 * PI * 420 * t) * exp(-t * 140))
                }
                3 -> {
                    val f = 900 + 900 * (t / (ms / 1000.0))
                    val s = if (sin(2 * PI * f * t) >= 0) 1.0 else -1.0
                    0.18 * s * exp(-t * 30)
                }
                else -> 0.30 * (sin(2 * PI * 1568 * t) + 0.5 * sin(2 * PI * 2349 * t)) * exp(-t * 28)
            }
            val fin = if (i > n - HZ / 500) (n - i).toDouble() / (HZ / 500) else 1.0   // y 2 ms de bajada
            out[i] = (v * ataque * fin * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }
}
