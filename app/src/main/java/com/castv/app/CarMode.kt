package com.castv.app

import android.app.Dialog
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.LayerDrawable
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** [COCHE-42] Lo que el modo coche necesita de la pantalla principal. */
class CarHost(
    val playing: () -> Boolean,
    val toggle: () -> Unit,
    val step: (Int) -> Unit,
    val favorites: () -> Unit
)

/**
 * [COCHE-42] Modo coche: carátula, título y botones enormes (anterior, reproducir/pausa, siguiente, volumen y favoritas).
 * Fondo y transparencia del tema. La pantalla se mantiene encendida solo mientras está abierto; con el guardián activado,
 * se deja apagar con poca batería sin cargar o con el teléfono caliente.
 */
internal fun MainActivity.showCarMode(host: CarHost) {
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val match = ViewGroup.LayoutParams.MATCH_PARENT
    val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val oldOrientation = requestedOrientation
    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED   // girar no cierra el modo coche

    val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar)
    val bgTv = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.colorBackground, bgTv, true)

    val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val img = BgImage.windowDrawable(this)
    if (img != null) root.background = LayerDrawable(arrayOf(img,
        ColorDrawable(androidx.core.graphics.ColorUtils.setAlphaComponent(bgTv.data, 0xB0))))
    else root.setBackgroundColor(bgTv.data)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
        val b = ins.getInsets(WindowInsetsCompat.Type.systemBars())
        v.setPadding(dp(12) + b.left, dp(8) + b.top, dp(12) + b.right, dp(12) + b.bottom)
        ins
    }

    fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(col(color))
        setShadowLayer(4f, 0f, 1f, 0x80000000.toInt())
    }
    fun bigIcon(res: Int, desc: String, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(col(R.color.vlc_text))
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = Tarjeta.pulsable(this@showCarMode)
        setPadding(dp(22), dp(22), dp(22), dp(22))
        setOnClickListener { haptic(it); onClick() }
    }
    fun bigText(t: String, size: Float, desc: String, onClick: () -> Unit) = label(size, R.color.vlc_text).apply {
        text = t
        contentDescription = desc
        background = Tarjeta.pulsable(this@showCarMode)
        isClickable = true
        isFocusable = true
        setOnClickListener { haptic(it); onClick() }
    }
    fun cell(h: Int) = LinearLayout.LayoutParams(0, dp(h), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) }

    val close = bigText("✕  Salir", Tipo.PANTALLA, "Salir del modo coche") { dlg.dismiss() }
    root.addView(close, LinearLayout.LayoutParams(wrap, dp(56)).apply { setMargins(dp(5), 0, 0, dp(4)) })
    close.setPadding(dp(20), 0, dp(20), 0)

    val body = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
    root.addView(body, LinearLayout.LayoutParams(match, 0, 1f))

    val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
    val art = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val title = label(Tipo.GRANDE, R.color.vlc_text).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
    val artist = label(Tipo.FILA, R.color.vlc_muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    val warn = label(Tipo.SECUNDARIO, R.color.vlc_muted).apply { visibility = View.GONE }
    info.addView(art, LinearLayout.LayoutParams(match, 0, 1f))
    info.addView(title)
    info.addView(artist)
    info.addView(warn)
    body.addView(info, if (wide) LinearLayout.LayoutParams(0, match, 1f) else LinearLayout.LayoutParams(match, 0, 1f))

    val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    body.addView(controls, if (wide) LinearLayout.LayoutParams(0, match, 1.3f) else LinearLayout.LayoutParams(match, wrap))

    val play = bigIcon(android.R.drawable.ic_media_play, "Reproducir o pausar") { host.toggle() }
    val transport = LinearLayout(this)
    transport.addView(bigIcon(android.R.drawable.ic_media_previous, "Anterior") { host.step(-1) }, cell(if (wide) 96 else 120))
    transport.addView(play, cell(if (wide) 96 else 120))
    transport.addView(bigIcon(android.R.drawable.ic_media_next, "Siguiente") { host.step(+1) }, cell(if (wide) 96 else 120))
    controls.addView(transport)

    val volText = label(Tipo.PANTALLA, R.color.vlc_text)
    fun paintVolume() {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volText.text = "🔊 " + (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max) + "%"
    }
    fun volume(direction: Int) {
        try { audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
        catch (e: Exception) { DebugLog.err("COCHE volumen", e) }
        paintVolume()
    }
    val vol = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
    vol.addView(bigText("−", 40f, "Bajar volumen") { volume(AudioManager.ADJUST_LOWER) }, cell(if (wide) 72 else 88))
    vol.addView(volText, cell(if (wide) 72 else 88))
    vol.addView(bigText("+", 40f, "Subir volumen") { volume(AudioManager.ADJUST_RAISE) }, cell(if (wide) 72 else 88))
    controls.addView(vol)

    val favText = if (Guest.isOn(this)) "🔀 Mezclar música" else "★ Mis favoritas"
    controls.addView(bigText(favText, Tipo.GRANDE, favText) { host.favorites() },
        LinearLayout.LayoutParams(match, dp(if (wide) 64 else 80)).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })

    var shownKey: String? = null
    fun paint() {
        val item = playingItem?.takeIf { localActive && it.isMusic }
        play.setImageResource(if (item != null && host.playing()) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        paintVolume()
        val key = item?.let { Thumbs.key(it) }
        title.text = item?.let { prettyTitle(it) } ?: "Nada sonando"
        artist.text = item?.artist ?: ""
        if (key == shownKey) return
        shownKey = key
        art.tag = key
        if (item == null) { art.setImageDrawable(null); return }
        art.setImageBitmap(Thumbs.cachedBig(item) ?: Thumbs.cached(item))
        Thumbs.loadBig(this, item) { bmp -> if (art.tag == key && bmp != null) art.setImageBitmap(bmp) }
    }

    // Pantalla encendida: solo aquí, y con el guardián activado se suelta si hay poca batería o calor
    fun screen() {
        var reason: String? = null
        if (BatteryGuard.isOn(this)) {
            val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (b != null) {
                val pct = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                if (b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) >= 420) reason = "Teléfono caliente: la pantalla puede apagarse"
                else if (pct <= 15 && !charging) reason = "Poca batería: la pantalla puede apagarse"
            }
        }
        if (reason == null) dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else dlg.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        warn.text = reason ?: ""
        warn.visibility = if (reason == null) View.GONE else View.VISIBLE
    }

    val handler = Handler(Looper.getMainLooper())
    val tick = object : Runnable {
        var n = 0
        override fun run() {
            if (isFinishing || isDestroyed || !dlg.isShowing) return
            paint()
            if (n++ % 20 == 0) screen()   // cada 10 s
            handler.postDelayed(this, 500)
        }
    }
    dlg.setContentView(root)
    dlg.setOnDismissListener {
        handler.removeCallbacks(tick)
        requestedOrientation = oldOrientation
    }
    dlg.show()
    dlg.window?.setLayout(match, match)
    tick.run()
}
