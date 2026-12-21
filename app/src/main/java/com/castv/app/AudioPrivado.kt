package com.castv.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import kotlin.concurrent.thread

/** [AUDIO-PRIVADO-1] Cuentas sin Android. */
object AudioPrivadoReglas {
    const val MAX_MS = 3000
    const val PASO_MS = 100

    /** A dónde saltar, o null si la diferencia es tan pequeña que saltar molestaría más. */
    fun salto(tvMs: Int, ajusteMs: Int, telefonoMs: Int): Int? {
        val meta = (tvMs + ajusteMs).coerceAtLeast(0)
        return if (Math.abs(meta - telefonoMs) > 350) meta else null
    }
}

/**
 * [AUDIO-PRIVADO-1] El video del teléfono se ve en la TV sin volumen y su sonido sale por los auriculares del teléfono.
 * La TV solo dice su posición en segundos enteros (salvo el Roku), así que se mira el momento en que cambia el segundo.
 */
internal object AudioPrivado {
    @Volatile private var sesion = 0
    @Volatile var activo = false
        private set
    @Volatile private var ajuste = 0
    @Volatile private var resincronizar = false
    @Volatile private var clave = ""
    @Volatile private var compartiendo = false

    private fun aviso(a: MainActivity, m: String) = a.runOnUiThread { CastvToast.makeText(a.applicationContext, m, Toast.LENGTH_LONG).show() }

    private fun prefs(c: Context) = c.getSharedPreferences("castv", Context.MODE_PRIVATE)

    private fun hayAuriculares(c: Context): Boolean =
        (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == 22 /* USB */ || it.type == 26 /* BLE */
        }

    fun panel(a: MainActivity, back: (() -> Unit)?) {
        if (!activo) {
            Hojas.panel(a, "Audio privado", "La TV queda sin volumen y el sonido del video sale por tus auriculares.",
                botones = listOf(Hojas.Boton("Empezar") { empezar(a) }, Hojas.Boton("Calibrar con el micrófono") { Calibrar.iniciar(a) }, Hojas.Boton("Cerrar") { back?.invoke() }), onCancel = back)
            return
        }
        fun mover(d: Int) {
            ajuste = (ajuste + d).coerceIn(-AudioPrivadoReglas.MAX_MS, AudioPrivadoReglas.MAX_MS)
            prefs(a).edit().putInt(clave, ajuste).apply()
            resincronizar = true
            CastvToast.makeText(a, "Ajuste: $ajuste ms", Toast.LENGTH_SHORT).show()
        }
        Hojas.panel(a, if (compartiendo) "Música en la TV y el teléfono" else "Audio privado activado", "Ajuste actual: $ajuste ms. Si el sonido llega tarde, adelántalo.", botones = listOf(
            Hojas.Boton("Adelantar el sonido", cierra = false) { mover(AudioPrivadoReglas.PASO_MS) },
            Hojas.Boton("Atrasar el sonido", cierra = false) { mover(-AudioPrivadoReglas.PASO_MS) },
            Hojas.Boton("Volver a sincronizar", cierra = false) { resincronizar = true },
            Hojas.Boton(if (compartiendo) "Terminar en el teléfono" else "Terminar y devolver el volumen") { activo = false },
            Hojas.Boton("Cerrar")))
    }

    /** [compartir] (CUARTOS-1): la música suena a la vez en la TV y en el altavoz Bluetooth; no se silencia la TV. */
    fun empezar(a: MainActivity, compartir: Boolean = false) {
        val item = a.playingItem
        val ip = TvController.tvIp
        if (item == null || item.isMusic != compartir || ip == null) { aviso(a, "Primero envía a la TV " + (if (compartir) "música" else "un video") + " del teléfono"); return }
        if (!compartir && !hayAuriculares(a)) { aviso(a, "Conecta los auriculares primero"); return }
        clave = (if (compartir) "altavoz_" else "audpriv_") + ip
        ajuste = prefs(a).getInt(clave, 0)
        activo = true
        compartiendo = compartir
        val mia = ++sesion
        thread { seguir(a, item, ip, mia, compartir) }
    }

    /** Segundo exacto de la TV: espera a que cambie. Null = no contesta o está en pausa. */
    private fun posTv(mia: Int): Int? {
        val primero = TvController.getPositionInfo()?.first ?: return null
        val limite = SystemClock.elapsedRealtime() + 2500
        while (activo && mia == sesion && SystemClock.elapsedRealtime() < limite) {
            Thread.sleep(100)
            val antes = SystemClock.elapsedRealtime()
            val ahora = TvController.getPositionInfo()?.first ?: return null
            if (ahora != primero) return ahora * 1000 + ((SystemClock.elapsedRealtime() - antes) / 2).toInt()
        }
        return null
    }

    private fun seguir(a: MainActivity, item: MediaItem, ip: String, mia: Int, compartir: Boolean) {
        val app = a.applicationContext
        var mp: MediaPlayer? = null
        var volumen: Int? = null
        var silenciada = false
        val desconectado = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { activo = false }
        }
        var registrado = false
        var voces: List<android.media.audiofx.AudioEffect> = emptyList()   // [SALA-1]
        try {
            val p = MediaPlayer()
            mp = p
            p.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK)
            p.setDataSource(app, Uri.parse(item.uriString))
            p.prepare()
            if (!compartir) voces = AudioSala.voces(app, p.audioSessionId)
            app.registerReceiver(desconectado, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            registrado = true
            if (!compartir) {
                volumen = TvController.getVolume()?.takeIf { it > 0 } ?: TvController.lastVol.takeIf { it > 0 }
                silenciada = if (TvController.esRoku) TvController.setMute(true) else TvController.setVolume(0)
                if (!silenciada) aviso(a, "No pude silenciar la TV: bájala con su mando")
            }
            var proxima = 0L
            var fallos = 0
            while (activo && mia == sesion && a.playingItem?.uriString == item.uriString && TvController.tvIp == ip) {
                if (resincronizar || SystemClock.elapsedRealtime() >= proxima) {
                    resincronizar = false
                    val tv = posTv(mia)
                    if (!activo) break
                    if (tv == null) {
                        if (p.isPlaying) p.pause()
                        if (++fallos >= 60) break
                        proxima = SystemClock.elapsedRealtime() + 500
                    } else {
                        fallos = 0
                        AudioPrivadoReglas.salto(tv, ajuste, p.currentPosition)?.let { p.seekTo(it) }
                        if (!p.isPlaying) p.start()
                        proxima = SystemClock.elapsedRealtime() + 4000
                    }
                }
                Thread.sleep(200)
            }
        } catch (e: Exception) {
            DebugLog.err("AUDIO-PRIVADO-1", e)
            aviso(a, "Este teléfono no pudo reproducir el sonido de ese video")
        } finally {
            voces.forEach { it.release() }
            try { mp?.release() } catch (e: Exception) { DebugLog.err("AUDIO-PRIVADO-1 soltar", e) }
            if (registrado) app.unregisterReceiver(desconectado)
            val sigue = compartir && activo && mia == sesion && a.playingItem?.uriString != item.uriString && a.playingItem?.isMusic == true
            if (mia == sesion) activo = false
            if (sigue) a.runOnUiThread { empezar(a, true) }   // pista siguiente
            if (silenciada && TvController.tvIp == ip) {
                val ok = if (TvController.esRoku) TvController.setMute(false) else volumen?.let { TvController.setVolume(it) } == true
                aviso(a, if (ok) "Audio privado terminado" else "Audio privado terminado: sube el volumen de la TV con su mando")
            }
        }
    }
}
