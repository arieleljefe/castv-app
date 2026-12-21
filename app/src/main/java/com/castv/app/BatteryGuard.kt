package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat

/**
 * [GUARDIAN-26b] Guardián de batería y calor. Apagado por defecto (`castv` › `guardian`, entra en el respaldo).
 * Cada 30 s, solo mientras se duplica la pantalla o el teléfono está enviando datos: con poca batería (sin cargar) o
 * el teléfono caliente avisa una vez y, en el espejo, baja la calidad al 60 %. Al recuperarse la devuelve.
 */
object BatteryGuard {
    private const val PERIOD_MS = 30_000L
    private const val SENDING_BYTES = 300_000L   // subidos en 30 s para contar como «enviando»
    private const val CHANNEL = "castv_guard"
    private const val NOTIF_ID = 26

    private val ui = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var lastTx = -1L
    private var low = false
    private var hot = false
    private var warned = false

    private val tick = object : Runnable {
        override fun run() {
            try { check() } catch (e: Exception) { DebugLog.err("GUARDIAN", e) }
            ui.postDelayed(this, PERIOD_MS)
        }
    }

    /** [VOZ-MANOS-2] Poca batería sin cargar o teléfono caliente, esté o no activado el guardián. */
    fun apurado(c: Context): Boolean {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val nivel = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val cargando = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return (!cargando && nivel <= 20) || b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) >= 420
    }

    fun isOn(ctx: Context): Boolean = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("guardian", false)

    fun start(ctx: Context) {
        app = ctx.applicationContext
        lastTx = -1L
        ui.removeCallbacks(tick)
        ui.postDelayed(tick, PERIOD_MS)
    }

    fun stop() {
        ui.removeCallbacks(tick)
        app = null
        low = false
        hot = false
        warned = false
    }

    private fun check() {
        val c = app ?: return
        val tx = TrafficStats.getUidTxBytes(android.os.Process.myUid())
        val sending = lastTx >= 0 && tx - lastTx >= SENDING_BYTES
        lastTx = tx
        val mirror = ScreenMirror.active
        if (!isOn(c)) {
            ScreenMirror.service?.guardBitrate(false)
            warned = false
            return
        }
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
        val charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
        val severe = Build.VERSION.SDK_INT >= 29 &&
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        // márgenes distintos para entrar y salir: así no sube y baja todo el rato
        low = !charging && level <= (if (low) 22 else 20)
        hot = severe || temp >= (if (hot) 40 else 42)
        val bad = low || hot
        ScreenMirror.service?.guardBitrate(bad)
        if (!bad) { warned = false; return }
        if (warned || !(mirror || sending)) return
        warned = true
        val why = if (hot) "el teléfono está caliente ($temp °C)" else "queda $level % de batería"
        val what = if (mirror) "Bajé la calidad del espejo." else "Conecta el cargador o deja enfriar el teléfono."
        DebugLog.add("GUARDIAN: $why" + (if (mirror) "; espejo al 60 %" else "; envío en curso"))
        warn(c, "CASTV: $why", what)
    }

    /**
     * [MEJORA-FOTO-1] ¿Conviene no gastar más batería ahora? Solo si el Guardián está encendido: poca batería sin cargar o teléfono caliente.
     * Lee el estado en el momento (no espera a la revisión de 30 s). No avisa ni cambia nada.
     */
    fun ahorrar(ctx: Context): Boolean {
        if (!isOn(ctx)) return false
        return try {
            val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
            val charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
            val severe = Build.VERSION.SDK_INT >= 29 &&
                (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            (!charging && level <= 20) || severe || temp >= 42
        } catch (e: Exception) { false }
    }

    private fun warn(c: Context, title: String, text: String) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Batería y calor", NotificationManager.IMPORTANCE_DEFAULT))
            nm.notify(NOTIF_ID, NotificationCompat.Builder(c, CHANNEL)
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setAutoCancel(true)
                .build())
        } catch (e: Exception) { DebugLog.err("GUARDIAN aviso", e) }
        try { CastvToast.makeText(c, "$title. $text", Toast.LENGTH_LONG).show() } catch (e: Exception) { }
    }
}
