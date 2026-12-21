package com.castv.app

import android.Manifest
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.widget.Toast
import androidx.core.app.ActivityCompat
import kotlin.concurrent.thread

/** [SALA-1] Cuentas sin Android. */
object AudioSalaReglas {
    /** Cuánto mover la banda de [hz] para las voces, en milibelios. */
    fun voz(hz: Int): Int = when {
        hz < 200 -> -600
        hz < 500 -> -200
        hz in 1000..5000 -> 500
        else -> 0
    }

    /** [niveles]: dB medidos por banda (null = no se oyó). Corrige hacia el nivel del medio, máximo 6 dB. Null = no alcanza. */
    fun correccion(niveles: List<Double?>): IntArray? {
        val oidas = niveles.filterNotNull().sorted()
        if (oidas.size < 3) return null
        val medio = oidas[oidas.size / 2]
        return IntArray(niveles.size) { i -> niveles[i]?.let { ((medio - it) * 70).toInt().coerceIn(-600, 600) } ?: 0 }
    }
}

/** [SALA-1] «Voces claras» (videos del teléfono y Audio privado) y ajuste del ecualizador según cómo suena la sala. */
internal object AudioSala {
    private const val RATE = 44100
    private const val PRESET = "Sala"
    @Volatile private var midiendo = false

    private fun prefs(c: Context) = c.getSharedPreferences("castv", Context.MODE_PRIVATE)
    private fun vocesOn(c: Context) = prefs(c).getBoolean("voces_claras", false)
    private fun aviso(a: MainActivity, m: String) = a.runOnUiThread { CastvToast.makeText(a.applicationContext, m, Toast.LENGTH_LONG).show() }

    /** Devuelve los efectos puestos sobre [sesion]; quien los pide los suelta con `release()`. */
    fun voces(c: Context, sesion: Int): List<AudioEffect> {
        if (!vocesOn(c)) return emptyList()
        val puestos = ArrayList<AudioEffect>()
        try {
            val eq = Equalizer(1, sesion)
            val lo = eq.bandLevelRange[0].toInt()
            val hi = eq.bandLevelRange[1].toInt()
            for (b in 0 until eq.numberOfBands.toInt()) {
                val hz = eq.getCenterFreq(b.toShort()) / 1000
                eq.setBandLevel(b.toShort(), AudioSalaReglas.voz(hz).coerceIn(lo, hi).toShort())
            }
            eq.setEnabled(true)
            puestos.add(eq)
        } catch (e: Exception) { DebugLog.err("SALA-1 voces", e) }
        if (Build.VERSION.SDK_INT >= 28) try {   // compresor: lo fuerte sube menos que lo flojo
            val cfg = DynamicsProcessing.Config.Builder(DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2, false, 0, true, 1, false, 0, false).build()
            val dp = DynamicsProcessing(1, sesion, cfg)
            val mbc = DynamicsProcessing.Mbc(true, true, 1)
            mbc.setBand(0, DynamicsProcessing.MbcBand(true, 20000f, 5f, 200f, 4f, -30f, 6f, -90f, 1f, 0f, 6f))
            dp.setMbcAllChannelsTo(mbc)
            dp.setEnabled(true)
            puestos.add(dp)
        } catch (e: Exception) { DebugLog.err("SALA-1 compresor", e) }
        return puestos
    }

    fun panel(a: MainActivity, back: (() -> Unit)?) {
        val on = vocesOn(a)
        Hojas.panel(a, "Voces claras y sala",
            "Voces claras: para videos en el teléfono y Audio privado. Calibrar: ajusta la música que suena desde el teléfono o su altavoz, no el de la TV.",
            botones = listOf(
                Hojas.Boton("Voces claras: " + if (on) "Activadas" else "Desactivadas") {
                    prefs(a).edit().putBoolean("voces_claras", !on).apply()
                    panel(a, back)
                },
                Hojas.Boton("Calibrar la sala (ruido de tonos)") { calibrar(a) },
                Hojas.Boton("Quitar el ajuste de sala") {
                    prefs(a).edit().putString("eq_user_on", "").apply()
                    aviso(a, "Ajuste de sala apagado")
                },
                Hojas.Boton("Cerrar") { back?.invoke() }),
            onCancel = back)
    }

    private fun calibrar(a: MainActivity) {
        if (!AnuncioVoz.hayPermiso(a)) {
            ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.RECORD_AUDIO), 5135)
            aviso(a, "Da el permiso del micrófono y vuelve a tocar Calibrar")
            return
        }
        if (midiendo) return
        midiendo = true
        VoiceCommands.ceder(20)
        aviso(a, "Midiendo unos 10 segundos: silencio y teléfono donde escuchas")
        thread { try { medir(a) } finally { midiendo = false } }
    }

    private fun nivel(x: ShortArray, desde: Int, hz: Int): Double {
        val k = 2 * Math.cos(2 * Math.PI * hz / RATE)
        var p = 0.0
        var q = 0.0
        for (i in desde until x.size) { val n = x[i] + k * p - q; q = p; p = n }
        val m = x.size - desde
        return 10 * Math.log10((p * p + q * q - k * p * q) / (m.toDouble() * m) + 1e-9)
    }

    private fun medir(a: MainActivity) {
        var rec: AudioRecord? = null
        var eq: Equalizer? = null
        try {
            val am = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val e = Equalizer(0, am.generateAudioSessionId())
            eq = e
            val bandas = (0 until e.numberOfBands.toInt()).map { e.getCenterFreq(it.toShort()) / 1000 }
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 4)
            rec = r
            if (r.state != AudioRecord.STATE_INITIALIZED) { aviso(a, "No pude usar el micrófono"); return }
            val oido = ShortArray(RATE * 3 / 2)
            fun grabar() {
                r.startRecording()
                var n = 0
                while (n < oido.size) {
                    val leido = r.read(oido, n, oido.size - n)
                    if (leido <= 0) throw IllegalStateException("micrófono cortado")
                    n += leido
                }
                r.stop()
            }
            val niveles = bandas.map { hz ->
                if (hz < 150 || hz > 8000) return@map null   // fuera de esto el micrófono del teléfono no es de fiar
                grabar()
                val ruido = nivel(oido, RATE / 2, hz)
                val tono = ShortArray(RATE * 3 / 2) { (Math.sin(2 * Math.PI * hz * it / RATE) * 9000).toInt().toShort() }
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(tono.size * 2).build()
                try {
                    t.write(tono, 0, tono.size)
                    t.play()
                    grabar()
                } finally { t.release() }
                nivel(oido, RATE / 2, hz).takeIf { it > ruido + 10 }
            }
            val c = AudioSalaReglas.correccion(niveles)
            if (c == null) { aviso(a, "No oí bien los tonos: sube el volumen y repite en silencio"); return }
            val p = prefs(a)
            val antes = org.json.JSONArray(p.getString("eq_user", "[]") ?: "[]")
            val nuevo = org.json.JSONArray()
            for (i in 0 until antes.length()) if (antes.getJSONObject(i).getString("n") != PRESET) nuevo.put(antes.getJSONObject(i))
            val niv = org.json.JSONArray()
            for (v in c) niv.put(v)
            nuevo.put(org.json.JSONObject().put("n", PRESET).put("l", niv))
            p.edit().putString("eq_user", nuevo.toString()).putString("eq_user_on", PRESET).apply()
            aviso(a, "Listo: preset «$PRESET» activado. Se nota desde la próxima canción")
        } catch (ex: Exception) {
            DebugLog.err("SALA-1 medir", ex)
            aviso(a, "No se pudo medir la sala")
        } finally {
            try { rec?.release() } catch (ex: Exception) { DebugLog.err("SALA-1 soltar", ex) }
            eq?.release()
        }
    }
}
