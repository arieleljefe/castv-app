package com.castv.app

import android.app.TimePickerDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import java.util.Calendar

/**
 * [AUTOMAT-28] Automatizaciones simples: «cuando pase esto, haz esto». Apagadas por defecto. Se guardan en `castv`
 * (entran en el respaldo). Cada ejecución queda en el /log («AUTOMAT»). No encienden servidores ni abren la red.
 * Con poca batería en el espejo ya actúa el Guardián (26b), así que aquí no se repite.
 */
object Automations {
    private const val K_SECTION = "auto_tv_section"   // vacío = apagada
    private const val K_AT = "auto_vol_at"            // minutos del día; -1 = apagada
    private const val K_TO = "auto_vol_to"
    private const val K_DAY = "auto_vol_day"          // día en que ya se ejecutó
    private const val K_NIGHT_FROM = "auto_night_from"   // [NOCHE-15] minutos del día; -1 = apagado
    private const val K_NIGHT_TO = "auto_night_to"
    private const val K_NIGHT_DIM = "auto_night_dim"     // opacidad del velo, en %
    private val DIMS = intArrayOf(25, 45, 65)
    private val DIM_NAMES = arrayOf("Suave", "Medio", "Fuerte")
    private const val WINDOW_MIN = 5
    private const val PERIOD_MS = 30_000L
    private const val REARM_MS = 600_000L             // la TV perdida 10 min cuenta como conexión nueva

    private val SECTIONS = listOf(
        "video" to "Videos", "music" to "Música", "channels" to "Canales",
        "radio" to "Radio", "podcasts" to "Podcasts", "cameras" to "Cámaras"
    )
    private val LEVELS = intArrayOf(0, 5, 10, 15, 20, 30, 40, 50)

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)

    // ---------------- Al conectar la TV

    private var done = false
    private var lostAt = 0L

    /** Devuelve la sección que hay que abrir ahora (o null). [ready] = la pantalla puede cambiar sin interrumpir. */
    @Synchronized
    fun onTv(c: Context, online: Boolean, ready: Boolean): String? {
        if (ready) CasaReglas.pendiente?.let { CasaReglas.pendiente = null; return it }   // [CASA-1a]
        val now = System.currentTimeMillis()
        if (!online) {
            if (lostAt == 0L) lostAt = now
            if (now - lostAt >= REARM_MS) done = false
            return null
        }
        lostAt = 0L
        if (done || !ready) return null
        done = true
        val s = sp(c).getString(K_SECTION, "") ?: ""
        if (s.isEmpty()) return null
        DebugLog.add("AUTOMAT: TV conectada; se abre «$s»")
        return s
    }

    // ---------------- A una hora, bajar el volumen

    private val ui = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private val tick = object : Runnable {
        override fun run() {
            try { checkVolume() } catch (e: Exception) { DebugLog.err("AUTOMAT", e) }
            ui.postDelayed(this, PERIOD_MS)
        }
    }

    fun start(c: Context) {
        app = c.applicationContext
        ui.removeCallbacks(tick)
        ui.postDelayed(tick, PERIOD_MS)
    }

    fun stop() {
        ui.removeCallbacks(tick)
        app = null
    }

    private fun checkVolume() {
        val c = app ?: return
        val p = sp(c)
        val at = p.getInt(K_AT, -1)
        if (at < 0) return
        val cal = Calendar.getInstance()
        val late = (cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE) - at + 1440) % 1440
        if (late >= WINDOW_MIN) return
        // el día es el de la hora programada, no el de ahora (23:58 puede cumplirse a las 00:01)
        cal.add(Calendar.MINUTE, -late)
        val day = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        if (p.getInt(K_DAY, 0) == day) return
        p.edit().putInt(K_DAY, day).apply()
        val to = p.getInt(K_TO, 10)
        Thread {
            try {
                if (TvController.tvIp == null || !TvController.isReachable()) {
                    DebugLog.add("AUTOMAT: hora de bajar el volumen, pero no hay TV conectada")
                } else {
                    val v = TvController.getVolume()
                    // 0 = silencio o la TV aún no informa su volumen: se pone el elegido
                    if (v != null && v > 0 && v <= to) {
                        DebugLog.add("AUTOMAT: volumen de la TV en $v, no hace falta bajarlo a $to")
                    } else {
                        TvController.setVolume(to)
                        DebugLog.add("AUTOMAT: volumen de la TV puesto en $to (antes $v)")
                    }
                }
            } catch (e: Exception) { DebugLog.err("AUTOMAT volumen", e) }
        }.start()
    }

    // ---------------- Ajustes

    private fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

    private fun sectionText(c: Context): String {
        val s = sp(c).getString(K_SECTION, "")
        val name = SECTIONS.firstOrNull { it.first == s }?.second
        return "Al conectar la TV: " + (if (name == null) "apagada" else "abrir $name")
    }

    private fun volumeText(c: Context): String {
        val at = sp(c).getInt(K_AT, -1)
        return if (at < 0) "Volumen de la TV a una hora: apagada"
        else "A las ${hhmm(at)}: volumen de la TV a ${sp(c).getInt(K_TO, 10)}"
    }

    private fun nightText(c: Context): String {
        val p = sp(c)
        val from = p.getInt(K_NIGHT_FROM, -1)
        if (from < 0) return "Modo noche: apagado"
        val i = DIMS.indexOf(p.getInt(K_NIGHT_DIM, 45)).coerceAtLeast(0)
        return "Modo noche: ${hhmm(from)} a ${hhmm(p.getInt(K_NIGHT_TO, 7 * 60))} (${DIM_NAMES[i].lowercase()})"
    }

    /** [NOCHE-15] Opacidad (0..100) que toca ahora; 0 = no atenuar. El tramo puede cruzar la medianoche. */
    fun nightDimNow(c: Context): Int {
        val p = sp(c)
        val from = p.getInt(K_NIGHT_FROM, -1)
        if (from < 0) return 0
        val to = p.getInt(K_NIGHT_TO, 7 * 60)
        val cal = Calendar.getInstance()
        val now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val inside = if (from <= to) now >= from && now < to else now >= from || now < to
        return if (inside) p.getInt(K_NIGHT_DIM, 45).coerceIn(10, 80) else 0
    }

    fun summary(c: Context): String = sectionText(c) + " · " + volumeText(c) + " · " + nightText(c) + " · " + CasaReglas.texto(c)

    fun dialog(c: Context, onChange: () -> Unit) {
        HojaAlerta(c)
            .setTitle("Automatizaciones")
            .setItems(arrayOf(sectionText(c), volumeText(c), nightText(c), CasaReglas.texto(c))) { _, i ->
                when (i) {
                    0 -> pickSection(c, onChange)
                    1 -> editVolume(c, onChange)
                    2 -> editNight(c, onChange)
                    else -> CasaReglas.dialog(c, onChange)
                }
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun editNight(c: Context, onChange: () -> Unit) {
        val p = sp(c)
        val from = p.getInt(K_NIGHT_FROM, -1)
        val to = p.getInt(K_NIGHT_TO, 7 * 60)
        fun changed() { (c as? android.app.Activity)?.let { NightDim.apply(it) }; onChange() }
        val start = if (from < 0) 22 * 60 else from
        val first = TimePickerDialog(c, { _, h, m ->
            val second = TimePickerDialog(c, { _, h2, m2 ->
                HojaAlerta(c)
                    .setTitle("Cuánto atenuar")
                    .setItems(arrayOf<CharSequence>(*DIM_NAMES)) { _, i ->
                        p.edit().putInt(K_NIGHT_FROM, h * 60 + m).putInt(K_NIGHT_TO, h2 * 60 + m2).putInt(K_NIGHT_DIM, DIMS[i]).apply()
                        changed()
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }, to / 60, to % 60, true)
            second.setTitle("Hasta qué hora")
            second.show()
        }, start / 60, start % 60, true)
        first.setTitle("Desde qué hora")
        if (from >= 0) first.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Apagar") { _, _ ->
            p.edit().remove(K_NIGHT_FROM).apply()
            changed()
        }
        first.show()
    }

    private fun pickSection(c: Context, onChange: () -> Unit) {
        val keys = listOf("") + SECTIONS.map { it.first }
        val names = listOf("Apagada (quitar la regla)") + SECTIONS.map { "Abrir ${it.second}" }
        HojaAlerta(c)
            .setTitle("Al conectar la TV")
            .setSingleChoiceItems(names.toTypedArray(), keys.indexOf(sp(c).getString(K_SECTION, "")).coerceAtLeast(0)) { d, i ->
                sp(c).edit().putString(K_SECTION, keys[i]).apply()
                d.dismiss()
                onChange()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun editVolume(c: Context, onChange: () -> Unit) {
        val at = sp(c).getInt(K_AT, -1)
        val start = if (at < 0) 22 * 60 else at
        val picker = TimePickerDialog(c, { _, h, m -> pickLevel(c, h * 60 + m, onChange) }, start / 60, start % 60, true)
        if (at >= 0) picker.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Quitar la regla") { _, _ ->
            sp(c).edit().remove(K_AT).remove(K_DAY).apply()
            onChange()
        }
        picker.show()
    }

    private fun pickLevel(c: Context, at: Int, onChange: () -> Unit) {
        HojaAlerta(c)
            .setTitle("A las ${hhmm(at)}, bajar el volumen a")
            .setItems(LEVELS.map { it.toString() }.toTypedArray()) { _, i ->
                sp(c).edit().putInt(K_AT, at).putInt(K_TO, LEVELS[i]).remove(K_DAY).apply()
                onChange()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}

/**
 * [NOCHE-15] Modo noche: un velo negro por encima de la pantalla de CASTV (no toca el brillo del teléfono ni pide permisos y
 * no recibe toques). El reproductor de video queda fuera: tiene su propio control de brillo.
 */
object NightDim {
    private const val TAG = "castv_noche"

    fun apply(a: android.app.Activity) {
        if (a.javaClass.simpleName == "VideoPlayerActivity") return
        val root = a.window.decorView as? android.view.ViewGroup ?: return
        val pct = Automations.nightDimNow(a)
        var v: android.view.View? = root.findViewWithTag(TAG)
        if (pct == 0) { if (v != null) root.removeView(v); return }
        if (v == null) {
            v = android.view.View(a)
            v.tag = TAG
            v.elevation = 1000f
            v.outlineProvider = null
            root.addView(v, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
        v.setBackgroundColor((pct * 255 / 100) shl 24)
    }
}
