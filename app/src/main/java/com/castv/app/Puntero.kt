package com.castv.app

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService

/**
 * [PUNTERO-1] Puntero (dedo o moviendo el teléfono) y texto para la TV. `mover` en null = la TV no tiene puntero.
 * Los envíos van por el hilo del mando; los movimientos se suman para no hacer cola.
 */
internal fun MainActivity.panelPuntero(
    hilo: ExecutorService,
    mover: ((Int, Int) -> Unit)?,
    clic: (() -> Unit)?,
    texto: (String) -> String
) {
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
    var sx = 0f
    var sy = 0f
    var queued = false
    val lock = Any()
    fun sumar(dx: Float, dy: Float) {
        val f = mover ?: return
        synchronized(lock) {
            sx += dx; sy += dy
            if (queued || hilo.isShutdown) return
            queued = true
        }
        hilo.execute {
            var x = 0
            var y = 0
            synchronized(lock) { x = sx.toInt(); y = sy.toInt(); sx -= x; sy -= y; queued = false }
            if (x != 0 || y != 0) try { f(x, y) } catch (e: Exception) { DebugLog.err("PUNTERO mover", e) }
        }
    }
    val sensores = getSystemService(Context.SENSOR_SERVICE) as SensorManager
    val giro = sensores.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    val alGirar = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            // se ignora el temblor de la mano
            val x = if (Math.abs(e.values[2]) > 0.03f) -e.values[2] else 0f
            val y = if (Math.abs(e.values[0]) > 0.03f) -e.values[0] else 0f
            sumar(x * 22f, y * 22f)
        }
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    }

    if (mover != null) {
        var lx = 0f
        var ly = 0f
        var recorrido = 0f
        val pad = TextView(this).apply {
            text = "Desliza para mover · toca para hacer clic"
            gravity = Gravity.CENTER
            background = Tarjeta.fondo(this@panelPuntero)
            setTextColor(col(R.color.vlc_muted))
        }
        pad.setOnTouchListener { v, e ->
            v.parent.requestDisallowInterceptTouchEvent(true)
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                recorrido += Math.abs(e.x - lx) + Math.abs(e.y - ly)
                sumar((e.x - lx) * 1.5f, (e.y - ly) * 1.5f)
            }
            if (e.actionMasked == MotionEvent.ACTION_DOWN) recorrido = 0f
            if (e.actionMasked == MotionEvent.ACTION_UP && recorrido < dp(8) && !hilo.isShutdown) hilo.execute { clic?.invoke() }
            lx = e.x; ly = e.y
            true
        }
        box.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)))
        if (giro != null) {
            val aire = Button(this).apply { text = "✋ Mantén y mueve el teléfono" }
            aire.setOnTouchListener { v, e ->
                v.parent.requestDisallowInterceptTouchEvent(true)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> sensores.registerListener(alGirar, giro, SensorManager.SENSOR_DELAY_GAME)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> sensores.unregisterListener(alGirar)
                }
                true
            }
            box.addView(aire)
            box.addView(Button(this).apply { text = "Clic"; setOnClickListener { if (!hilo.isShutdown) hilo.execute { clic?.invoke() } } })
        }
    }

    val campo = EditText(this).apply { hint = "Texto para la TV (o dicta con tu teclado)"; setSingleLine(true) }
    val estado = TextView(this).apply { setTextColor(col(R.color.vlc_muted)) }
    box.addView(campo)
    box.addView(Button(this).apply {
        text = "Enviar texto"
        setOnClickListener {
            val t = campo.text.toString()
            if (t.isEmpty() || hilo.isShutdown) return@setOnClickListener
            estado.text = "Enviando…"
            hilo.execute {
                val r = try { texto(t) } catch (e: Exception) { DebugLog.err("PUNTERO texto", e); "falló" }
                runOnUiThread { estado.text = r }
            }
        }
    })
    box.addView(estado)
    val d = HojaAlerta(this)
        .setTitle(if (mover != null) "Puntero y teclado" else "Teclado de la TV")
        .setView(box)
        .setNegativeButton("Cerrar", null)
        .show()
    d.setOnDismissListener { sensores.unregisterListener(alGirar) }
}
