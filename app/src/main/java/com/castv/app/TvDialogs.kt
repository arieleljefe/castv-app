package com.castv.app

import android.Manifest
import android.app.NotificationManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.app.RecoverableSecurityException
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.content.res.ColorStateList
import android.net.Uri
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Equalizer
import android.view.KeyEvent
import android.widget.AbsListView
import android.widget.PopupMenu
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Button
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/** Diálogos y panel de la TV. Funciones de extensión de [MainActivity] (MAIN-DIV-D4): el código es el mismo que antes estaba dentro de la actividad. */

/** [INTERFAZ-c] Aviso corto (solo las 3 primeras veces que se cambia la salida) de que mantener pulsado el chip abre el panel «TV». */
internal fun MainActivity.tvPanelHint(): String {
    val sp = getSharedPreferences("castv_more", android.content.Context.MODE_PRIVATE)
    val n = sp.getInt("tvpanel_hint", 0)
    if (n >= 3) return ""
    sp.edit().putInt("tvpanel_hint", n + 1).apply()
    return "\nMantén pulsado este botón para ver las opciones de TV"
}

/** [INTERFAZ-c] Hoja con todo lo de la TV junto: salida, elegir TV, duplicar pantalla (y su calidad), fotos y reproducir un enlace.
 *  Cada fila llama a la MISMA acción de «Más» (`runMenuAction` con el mismo id); aquí no hay lógica nueva de envío (R15). */
internal fun MainActivity.showTvPanel() {
    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
    val r = dp(20).toFloat()
    val root = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(20))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Themes.color(this@showTvPanel, R.attr.castvSheetBg))   // [TEMAS-2] [FONDO-PANEL-1] igual que «Más»; la transparencia no se toca (R14)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    val sel = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)
    val tvName = TvController.tvName.ifEmpty { TvController.tvIp ?: "" }
    val tvState = if (TvController.tvIp == null) "Sin TV elegida"
                  else tvName + (if (tvOnline) " · conectada" else " · sin respuesta")
    root.addView(TextView(this).apply {
        text = "TV"
        textSize = Tipo.PANTALLA
        setTypeface(null, android.graphics.Typeface.BOLD)
        setTextColor(col(R.color.vlc_text))
        setPadding(dp(20), dp(4), dp(20), 0)
    })
    root.addView(TextView(this).apply {
        text = tvState
        textSize = Tipo.SECUNDARIO
        setTextColor(col(R.color.vlc_muted))
        setPadding(dp(20), 0, dp(20), dp(8))
    })
    fun row(icon: Int, label: String, state: String, id: Int) {
        val line = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(20), dp(8), dp(20), dp(8))
            setBackgroundResource(sel.resourceId)
            setOnClickListener {
                sheet.dismiss()
                runMenuAction(id)
            }
        }
        val ic = ImageView(this)
        ic.setImageResource(icon)
        ic.setColorFilter(col(R.color.vlc_text))
        line.addView(ic, android.widget.LinearLayout.LayoutParams(dp(24), dp(24)))
        val col1 = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        col1.addView(TextView(this).apply {
            text = label
            textSize = Tipo.FILA
            setTextColor(col(R.color.vlc_text))
        })
        if (state.isNotEmpty()) col1.addView(TextView(this).apply {
            text = state
            textSize = Tipo.METADATO
            setTextColor(col(R.color.vlc_muted))
        })
        line.addView(col1, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(16) })
        root.addView(line)
    }
    row(if (outPhone) R.drawable.ic_phone else R.drawable.ic_tv, "Salida",
        if (outPhone) "Teléfono · tocar para pasar a la TV" else "TV · tocar para pasar al teléfono", 3)
    row(R.drawable.ic_tv, "Elegir TV", if (TvController.tvIp == null) "Ninguna elegida" else tvName, 10)
    row(R.drawable.ic_mas_mirror, "Duplicar pantalla", if (ScreenMirror.active) "Activada · tocar para parar" else "Apagada", 40)
    row(R.drawable.ic_mas_eq, "Calidad al duplicar", ScreenMirror.qualityLabel(this), 41)
    row(R.drawable.ic_tv, "Llenar la TV al duplicar", when (ScreenMirror.fillMode(this)) { 1 -> "Centro 16:9 · recorta el centro en horizontal"; 2 -> "Automático · busca el video en horizontal"; else -> "No" }, 48)   // [ESPEJO-LLENAR-1]
    row(R.drawable.ic_mas_album, "Fotos a la TV", "Elegir fotos y mostrarlas en la TV", 42)
    row(R.drawable.ic_mas_link, "Reproducir enlace…", "Un enlace de internet, al teléfono o a la TV", 15)
    val scroll = android.widget.ScrollView(this)
    scroll.addView(root)
    sheet.setContentView(scroll)
    sheet.show()
}

// ------------------------------------------- Fotos a la TV [FOTOS-TV-1a]

/** [FOTOS-TV-1a] Más › Fotos a la TV: elegir fotos con el selector del sistema; al volver, `FotosTv` las manda una a una. */
internal fun MainActivity.pickFotosTv() {
    if (TvController.tvIp == null) {
        toast("Primero elige una TV: Más › Elegir TV")
        return
    }
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqFotosTv)
    } catch (e: Exception) {
        toast("No se pudo abrir el selector de archivos")
    }
}

/** [FOTOS-APP-1] Más › Ver fotos: elegir fotos con el selector del sistema; al volver se abren en el visor (`PhotoViewer`). */
internal fun MainActivity.pickFotosVer() {
    try {
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqFotosVer)
    } catch (e: Exception) {
        toast("No se pudo abrir el selector de archivos")
    }
}

/** [FOTOS-APP-1] El 📺 del visor: manda a la TV las fotos que se estaban viendo, desde la actual (igual que Más › Fotos a la TV). */
internal fun MainActivity.fotosVerToTv(list: List<Uri>) {
    if (TvController.tvIp == null) {
        toast("Primero elige una TV: Más › Elegir TV")
        return
    }
    stopCurrentPlayback()
    FotosTv.start(this, ArrayList(list))
}

// ------------------------------------------- Duplicar pantalla [ESPEJO-1]

/** [ESPEJO-1] Más › Duplicar pantalla: si ya está activa la para; si no, pide el permiso de captura del sistema
 *  (el servicio `MirrorService` arranca al volver, en `onActivityResult`). Hace falta una TV elegida. */
internal fun MainActivity.toggleMirror() {
    if (PartyScreen.active) {   // [FIESTA-27b] la pantalla de la fiesta usa el mismo canal que «Duplicar pantalla»: este botón la para
        PartyScreen.stop()
        toast("Letra de la fiesta detenida")
        return
    }
    if (ScreenMirror.active) {
        ScreenMirror.stop(this)
        toast("Duplicación detenida")
        return
    }
    if (TvController.tvIp == null) {
        toast("Primero elige una TV: Más › Elegir TV")
        return
    }
    // [ESPEJO-1b] el sonido del teléfono necesita el permiso de micrófono (Android 10 o más); se pide una sola vez
    val sp = getSharedPreferences("castv_mirror", android.content.Context.MODE_PRIVATE)
    if (Build.VERSION.SDK_INT >= 29 && !sp.getBoolean("audio_asked", false) &&
        ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        sp.edit().putBoolean("audio_asked", true).apply()
        toast("Para mandar también el sonido a la TV, permite el micrófono (solo captura el sonido del teléfono)")
        ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.RECORD_AUDIO), reqMirrorAudio)
        return
    }
    askMirrorCapture()
}

/** [ESPEJO-1] Pide el permiso de captura de pantalla del sistema; al volver, `onActivityResult` arranca el servicio. */
internal fun MainActivity.askMirrorCapture() {
    try {
        val mpm = getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), reqMirror)
    } catch (e: Exception) {
        DebugLog.err("ESPEJO pedir permiso", e)
        toast("No se pudo pedir el permiso de pantalla")
    }
}

// ------------------------------------------- Elegir TV

internal fun MainActivity.pickTv() {
    // [TV-ELEGIR-1] el mismo selector que al enviar (TVs guardadas, buscar nueva, olvidar)
    TvElegir.mostrarConTraspaso(this, moreBack(), traspasoPlan()) {   // [MAS-VOLVER-3] [TRASPASO-TV-1] con algo sonando, ofrece pasarlo a la TV elegida
        tvFails = 0
        tvOnline = true
        updateOutputButton()
        setStatus("✅ TV: " + TvController.tvName.ifEmpty { TvController.tvIp ?: "" })
    }
}

/** [TV-2] Usa el TV elegido: lo recuerda, lee sus rutas UPnP y actualiza el botón de salida. */
internal fun MainActivity.connectTv(tv: TvController.Tv) {
    getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
    setStatus("🔌 Conectando con ${tv.name}...")
    thread {
        TvController.select(tv)
        tvFails = 0
        tvOnline = true
        runOnUiThread {
            updateOutputButton()
            setStatus("✅ TV: " + TvController.tvName.ifEmpty { tv.ip })
        }
    }
}

// ------------------------------------------- [TV-2] Recuadro de TVs al activar el modo TV

/**
 * Al pasar a modo TV busca los TVs del Wi-Fi.
 * Uno solo y aún sin TV elegido → se usa; el mismo ya elegido → solo se confirma;
 * varios (o uno distinto del elegido) → recuadro para elegir; ninguno → aviso con Reintentar
 * (si ya había un TV elegido, solo se avisa en la barra de estado y se sigue con ese).
 */
internal fun MainActivity.offerTvPicker(back: (() -> Unit)? = null) {
    if (tvScanBusy) return
    tvScanBusy = true
    setStatus("🔎 Buscando TVs en la red...")
    thread {
        val tvs = try { TvController.scanAll() } catch (e: Exception) { emptyList() }
        tvScanBusy = false
        runOnUiThread {
            if (isFinishing || isDestroyed || outPhone) return@runOnUiThread   // ya volvió a modo teléfono
            val cur = TvController.tvIp
            when {
                tvs.isEmpty() -> {
                    if (cur != null) {
                        setStatus("⚠️ No se encontró ningún TV ahora; se sigue con " +
                            TvController.tvName.ifEmpty { cur })
                    } else {
                        showNoTvDialog(back)
                    }
                }
                tvs.size == 1 && cur == null -> connectTv(tvs[0])
                tvs.size == 1 && tvs[0].ip == cur ->
                    setStatus("✅ TV: " + TvController.tvName.ifEmpty { tvs[0].name })
                else -> showTvDialog(tvs, back)
            }
        }
    }
}

internal fun MainActivity.showTvDialog(tvs: List<TvController.Tv>, back: (() -> Unit)? = null) {
    val labels = tvs.map { t ->
        (if (t.ip == TvController.tvIp) "✓ " else "") + t.name + "  (" + t.ip + ")"
    }
    setStatus("Elige el TV donde quieres reproducir")
    AlertDialog.Builder(this)
        .setTitle(CastvIcons.emoji(this@showTvDialog, "📺 TVs en tu Wi-Fi"))
        .setItems(labels.toTypedArray()) { _, which -> connectTv(tvs[which]) }
        .setNeutralButton("Reintentar") { _, _ -> offerTvPicker(back) }
        .setNegativeButton("Cancelar") { _, _ -> back?.invoke() }
        .setOnCancelListener { back?.invoke() }
        .show()
}

internal fun MainActivity.showNoTvDialog(back: (() -> Unit)? = null) {
    setStatus("⚠️ No se encontró ningún TV en esta red")
    AlertDialog.Builder(this)
        .setTitle("No encontré TVs")
        .setMessage("Revisa que el TV esté encendido y en el mismo Wi-Fi que el teléfono.")
        .setPositiveButton("Reintentar") { _, _ -> offerTvPicker(back) }
        .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }
        .setOnCancelListener { back?.invoke() }
        .show()
}

// ---------------------------------------------------------- Adaptador
