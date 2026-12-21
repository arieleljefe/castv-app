package com.castv.app

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.ActivityCompat
import kotlin.concurrent.thread

/** [SINCRONIA-MIC-1] Cuentas sin Android: los pitidos de prueba y cuánto ajuste piden. */
object CalibrarReglas {
    const val RATE = 16000
    const val BLOQUE = 320   // 20 ms
    private const val HZ = 3000.0
    val PITIDOS_MS = listOf(4000, 6500, 10000)   // separaciones distintas para no confundirlos

    fun prueba(): ByteArray {
        val pcm = ByteArray(RATE * 13 * 2)
        for (t in PITIDOS_MS) for (i in 0 until RATE * 150 / 1000) {
            val v = (Math.sin(2 * Math.PI * HZ * i / RATE) * 26000).toInt()
            val o = (t * RATE / 1000 + i) * 2
            pcm[o] = v.toByte(); pcm[o + 1] = (v shr 8).toByte()
        }
        return pcm
    }

    /** ¿El bloque es sobre todo el tono de prueba? (Goertzel) */
    fun esPitido(b: ShortArray): Boolean {
        val k = 2 * Math.cos(2 * Math.PI * HZ / RATE)
        var a = 0.0
        var c = 0.0
        var total = 0.0
        for (s in b) {
            val v = s.toDouble()
            val n = v + k * a - c
            c = a; a = n
            total += v * v
        }
        if (total / b.size < 200.0 * 200.0) return false
        return (a * a + c * c - k * a * c) / (total * b.size / 2) > 0.5
    }

    /** [oidos]: momentos en que empezó un pitido. [bordes]: (momento, segundo que la TV pasó a informar). Null = no alcanza. */
    fun ajuste(oidos: List<Long>, bordes: List<Pair<Long, Int>>): Int? {
        if (bordes.size < 3) return null
        val desfases = bordes.map { it.second * 1000L - it.first }.sorted()
        val desfase = desfases[desfases.size / 2]   // posición informada = momento + desfase
        val g1 = PITIDOS_MS[1] - PITIDOS_MS[0]
        val g2 = PITIDOS_MS[2] - PITIDOS_MS[1]
        for (a in oidos) for (b in oidos) for (c in oidos) {
            if (Math.abs(b - a - g1) > 250 || Math.abs(c - b - g2) > 250) continue
            return listOf(a, b, c).mapIndexed { i, t -> (PITIDOS_MS[i] - (t + desfase)).toInt() }.sorted()[1]
        }
        return null
    }
}

/** [SINCRONIA-MIC-1] La TV toca tres pitidos, el teléfono los oye y guarda el ajuste de «Audio privado» para esa TV. */
internal object Calibrar {
    @Volatile private var activo = false

    private fun aviso(a: MainActivity, m: String) = a.runOnUiThread { CastvToast.makeText(a.applicationContext, m, Toast.LENGTH_LONG).show() }

    fun iniciar(a: MainActivity) {
        if (!AnuncioVoz.hayPermiso(a)) {
            ActivityCompat.requestPermissions(a, arrayOf(Manifest.permission.RECORD_AUDIO), 5134)
            aviso(a, "Da el permiso del micrófono y vuelve a tocar Calibrar")
            return
        }
        if (activo || TvController.tvIp == null) { aviso(a, if (activo) "Ya está calibrando" else "Primero elige una TV"); return }
        activo = true
        VoiceCommands.ceder(40)
        aviso(a, "Calibrando unos 20 segundos: silencio y teléfono apuntando a la TV")
        thread { try { medir(a) } finally { activo = false } }
    }

    private fun medir(a: MainActivity) {
        val ip = TvController.tvIp ?: return
        var rec: AudioRecord? = null
        var mandado = false
        val oidos = ArrayList<Long>()
        val bordes = java.util.Collections.synchronizedList(ArrayList<Pair<Long, Int>>())
        val seguir = java.util.concurrent.atomic.AtomicBoolean(true)
        try {
            val phoneIp = CastvNet.localIpAddress(ip)
            if (phoneIp == null || ServerState.error != null) { aviso(a, "La TV no puede leer desde el teléfono: revisa el Wi-Fi"); return }
            val min = AudioRecord.getMinBufferSize(CalibrarReglas.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val r = AudioRecord(MediaRecorder.AudioSource.MIC, CalibrarReglas.RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192) * 4)
            rec = r
            if (r.state != AudioRecord.STATE_INITIALIZED) { aviso(a, "No pude usar el micrófono"); return }
            val url = "http://$phoneIp:${ServerPort.port}/voz/${AnuncioVoz.publicar(AnuncioVoz.envolverWav(CalibrarReglas.prueba(), CalibrarReglas.RATE))}.wav"
            if (!TvController.setUriAndPlay(url, "Prueba de sincronía", "audio/wav", true)) { aviso(a, "La TV no aceptó el sonido de prueba"); return }
            mandado = true
            val poll = thread {
                var antes = -1
                while (seguir.get()) {
                    val t = SystemClock.elapsedRealtime()
                    val s = TvController.getPositionInfo()?.first
                    val fin = SystemClock.elapsedRealtime()
                    if (s != null) {
                        if (antes >= 0 && s == antes + 1) bordes.add((t + fin) / 2 to s)
                        antes = s
                    }
                    try { Thread.sleep(100) } catch (e: InterruptedException) { break }
                }
            }
            val bloque = ShortArray(CalibrarReglas.BLOQUE)
            var leidas = 0L
            var ultimo = -100L
            var seguidos = 0
            r.startRecording()
            val inicio = SystemClock.elapsedRealtime()
            while (leidas < CalibrarReglas.RATE * 25L) {
                var n = 0
                while (n < bloque.size) {
                    val x = r.read(bloque, n, bloque.size - n)
                    if (x <= 0) throw IllegalStateException("micrófono cortado")
                    n += x
                }
                val indice = leidas / CalibrarReglas.BLOQUE
                leidas += n
                if (!CalibrarReglas.esPitido(bloque)) { seguidos = 0; continue }
                if (++seguidos == 3) {
                    val primero = indice - 2
                    if (primero - ultimo > 25) oidos.add(inicio + primero * 20)
                    ultimo = primero
                }
            }
            seguir.set(false)
            poll.join(3000)
            val v = CalibrarReglas.ajuste(oidos, synchronized(bordes) { ArrayList(bordes) })
            DebugLog.add("SINCRONIA-MIC: ${oidos.size} pitidos, ${bordes.size} cambios de segundo, ajuste=$v")
            if (v == null || Math.abs(v) > AudioPrivadoReglas.MAX_MS) {
                aviso(a, "No pude medir. Sube un poco el volumen de la TV y repite en silencio")
            } else {
                a.getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).edit().putInt("audpriv_$ip", v).apply()
                aviso(a, "Listo: ajuste de $v ms guardado para esta TV. Ya puedes enviar el video")
            }
        } catch (e: Exception) {
            DebugLog.err("SINCRONIA-MIC-1", e)
            aviso(a, "No se pudo calibrar")
        } finally {
            seguir.set(false)
            try { rec?.release() } catch (e: Exception) { DebugLog.err("SINCRONIA-MIC-1 soltar", e) }
            if (mandado) TvController.stop()
        }
    }
}
