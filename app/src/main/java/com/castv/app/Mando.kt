package com.castv.app

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * [MANDO-BT-1] Mando de juegos Bluetooth. La cruceta, la palanca, A y B ya los traduce Android;
 * aquí solo se añaden Start (pausa), L1/R1 (anterior y siguiente) y L2/R2 (volumen).
 */
object Mando {
    private var leftDown = false
    private var rightDown = false
    private var lastDir = 0
    private var lastAt = 0L

    /** true si la tecla es del mando y la pantalla la usa. Con `play` o `step` en null, Android hace lo suyo. */
    fun key(e: KeyEvent, play: (() -> Unit)?, step: ((Int) -> Unit)?, volume: (Int) -> Unit): Boolean {
        val first = e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0
        when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_START -> { val f = play ?: return false; if (first) f() }
            KeyEvent.KEYCODE_BUTTON_L1 -> { val f = step ?: return false; if (first) f(-1) }
            KeyEvent.KEYCODE_BUTTON_R1 -> { val f = step ?: return false; if (first) f(+1) }
            KeyEvent.KEYCODE_BUTTON_L2 -> if (e.action == KeyEvent.ACTION_DOWN) once(-1, volume)
            KeyEvent.KEYCODE_BUTTON_R2 -> if (e.action == KeyEvent.ACTION_DOWN) once(+1, volume)
            else -> return false
        }
        return true
    }

    /** Gatillos que llegan como eje en vez de botón. */
    fun motion(e: MotionEvent, volume: (Int) -> Unit): Boolean {
        val l = maxOf(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f
        val r = maxOf(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
        val newL = l && !leftDown
        val newR = r && !rightDown
        leftDown = l
        rightDown = r
        if (newL) once(-1, volume)
        if (newR) once(+1, volume)
        return newL || newR
    }

    /** Algunos mandos avisan el gatillo dos veces (botón y eje): se cuenta una. */
    private fun once(dir: Int, volume: (Int) -> Unit) {
        val now = SystemClock.uptimeMillis()
        if (dir == lastDir && now - lastAt < 150) return
        lastDir = dir
        lastAt = now
        volume(dir)
    }

    fun phoneVolume(c: Context, dir: Int) {
        try {
            (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).adjustStreamVolume(AudioManager.STREAM_MUSIC,
                if (dir > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        } catch (e: Exception) { DebugLog.err("MANDO volumen", e) }
    }
}
