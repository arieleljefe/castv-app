package com.castv.app

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/**
 * [LLAMADA-TV-1] Pausa la TV al contestar una llamada (del teléfono o de internet) y sigue al colgar.
 * Mira el modo de audio cada 1,5 s: no pide permisos ni sabe quién llama. Solo reanuda lo que él pausó.
 */
object Llamadas {
    private val ui = Handler(Looper.getMainLooper())
    private val hilo = Executors.newSingleThreadExecutor()
    private var audio: AudioManager? = null
    private var hablando = false
    private var pausado = false   // solo se toca en [hilo]

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)
    fun activo(ctx: Context): Boolean = sp(ctx).getBoolean("llamada_pausa", false)

    fun cambiar(ctx: Context): Boolean {
        val v = !activo(ctx)
        sp(ctx).edit().putBoolean("llamada_pausa", v).apply()
        iniciar(ctx)
        return v
    }

    fun iniciar(ctx: Context) {
        ui.removeCallbacks(vigila)
        hablando = false
        if (!activo(ctx)) return
        audio = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        ui.post(vigila)
    }

    private val vigila: Runnable = object : Runnable {
        override fun run() {
            val modo = audio?.mode ?: return
            val ahora = modo == AudioManager.MODE_IN_CALL || modo == AudioManager.MODE_IN_COMMUNICATION
            if (ahora != hablando) {
                hablando = ahora
                hilo.execute { if (ahora) pausar() else seguir() }
            }
            ui.postDelayed(this, 1500L)
        }
    }

    private fun pausar() {
        try {
            if (TvController.getTransportState() == "PLAYING" && TvController.pause()) {
                pausado = true
                DebugLog.add("LLAMADA-TV-1: TV en pausa")
            }
        } catch (e: Exception) { DebugLog.err("LLAMADA-TV-1 pausar", e) }
    }

    private fun seguir() {
        if (!pausado) return
        pausado = false
        try {
            if (TvController.getTransportState() == "PAUSED") TvController.play()
        } catch (e: Exception) { DebugLog.err("LLAMADA-TV-1 seguir", e) }
    }
}
