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

/** Reproductor grande. Funciones de extensión de [MainActivity] (MAIN-DIV-D6): el código es el mismo que antes estaba dentro de la actividad. */

/** [INTERFAZ-f] Quita las barras negras que algunas carátulas traen dentro de la propia imagen (miniaturas 16:9 con la portada cuadrada en medio), para que llene el recuadro. Si no hay barras claras, o recortaría casi todo, devuelve la misma imagen. */
internal fun MainActivity.trimBars(b: android.graphics.Bitmap): android.graphics.Bitmap {
    if (b === trimSrc) return trimOut ?: b
    var out = b
    try {
        val w = b.width
        val h = b.height
        if (w >= 64 && h >= 64) {
            val row = IntArray(w)
            val colm = IntArray(h)
            fun dark(px: Int): Boolean = ((px ushr 16) and 0xFF) < 28 && ((px ushr 8) and 0xFF) < 28 && (px and 0xFF) < 28
            fun rowBlack(y: Int): Boolean { b.getPixels(row, 0, w, 0, y, w, 1); var n = 0; for (px in row) if (!dark(px)) n++; return n <= w / 50 }
            fun colBlack(x: Int): Boolean { b.getPixels(colm, 0, 1, x, 0, 1, h); var n = 0; for (px in colm) if (!dark(px)) n++; return n <= h / 50 }
            var top = 0
            while (top < h / 2 && rowBlack(top)) top++
            var bot = h - 1
            while (bot > h / 2 && rowBlack(bot)) bot--
            var left = 0
            while (left < w / 2 && colBlack(left)) left++
            var right = w - 1
            while (right > w / 2 && colBlack(right)) right--
            val nw = right - left + 1
            val nh = bot - top + 1
            // solo si sobra al menos un 3 % y no se pierde más de la mitad de ningún lado
            if (nw * nh < w * h * 0.97 && nw >= w / 2 && nh >= h / 2) out = android.graphics.Bitmap.createBitmap(b, left, top, nw, nh)
        }
    } catch (e: Exception) { DebugLog.err("PORTADA recorte", e) }
    trimSrc = b
    trimOut = out
    return out
}

/**
 * [ARTE-DESENF-1] Con «Carátula con fondo desenfocado» encendido, la carátula ocupa todo el ancho y detrás se ve ella misma
 * borrosa y oscurecida (esquinas redondeadas); apagado, queda como antes: del ancho de la imagen, centrada, con su fondo de siempre.
 */
internal fun MainActivity.styleBigArt(art: android.graphics.Bitmap) {
    val lp = nowBigArt.layoutParams
    val back = if (ArtBlur.on(this)) ArtBlur.backdrop(art) else null
    if (back != null) {
        lp.width = android.view.ViewGroup.LayoutParams.MATCH_PARENT
        nowBigArt.adjustViewBounds = false
        nowBigArt.background = back
        val r = 12f * resources.displayMetrics.density
        nowBigArt.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
        }
        nowBigArt.clipToOutline = true
    } else {
        lp.width = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        nowBigArt.adjustViewBounds = true
        nowBigArt.setBackgroundResource(R.drawable.bg_thumb)
        nowBigArt.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        nowBigArt.clipToOutline = true
    }
    nowBigArt.layoutParams = lp
}

/** [UI-3a] Carátula grande del panel expandido: la nítida si ya está, o la miniatura mientras llega. */
internal fun MainActivity.bindBigArt(item: MediaItem) {
    val tkey = Thumbs.key(item)
    nowBigArt.tag = tkey
    val big = Thumbs.cachedBig(item)
    val first = big ?: Thumbs.cached(item)
    if (first != null) {
        val shown = trimBars(first)   // [INTERFAZ-f]
        nowBigArt.setImageBitmap(shown)
        styleBigArt(shown)   // [ARTE-DESENF-1]
        nowBigArt.visibility = View.VISIBLE
    } else {
        nowBigArt.setImageDrawable(null)
        nowBigArt.visibility = View.GONE
    }
    if (big != null) return
    Thumbs.loadBig(this, item) { bmp ->
        if (nowBigArt.tag != tkey) return@loadBig   // ya cambió la canción o llegó un canal
        val show = bmp ?: Thumbs.cached(item)
        if (show != null) {
            val shown = trimBars(show)   // [INTERFAZ-f]
            nowBigArt.setImageBitmap(shown)
            styleBigArt(shown)   // [ARTE-DESENF-1]
            nowBigArt.visibility = View.VISIBLE
        }
    }
}

/**
 * [UI-3b] Pantalla completa "Reproduciendo": una ventana propia que refleja el panel del mini reproductor
 * (título, carátula, progreso, ▶/⏸, ★, repetir) y manda sus toques a los mismos botones, así que la
 * reproducción no cambia. Se cierra con ⌄ o con "atrás".
 */
internal fun MainActivity.showFullPlayer() {
    if (playingItem == null && !linkOnTv) { toast("No hay nada reproduciéndose"); return }
    fullDialog?.dismiss()
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val bgTv = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.colorBackground, bgTv, true)
    val ripple = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)
    val lin = android.widget.LinearLayout.LayoutParams.MATCH_PARENT
    val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT

    val root = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setBackgroundColor(bgTv.data)
        setPadding(dp(20), dp(12), dp(20), dp(20))
    }
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, ins ->
        val b = ins.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        v.setPadding(dp(20) + b.left, dp(12) + b.top, dp(20) + b.right, dp(20) + b.bottom)
        ins
    }

    fun imgBtn(res: Int, desc: String, h: Int, onClick: () -> Unit) = ImageButton(this).apply {
        setImageResource(res)
        contentDescription = desc
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(ripple.resourceId)
        setPadding(dp(11), dp(11), dp(11), dp(11))
        layoutParams = android.widget.LinearLayout.LayoutParams(0, dp(h), 1f)
        setOnClickListener { haptic(it); onClick() }   // [VIBRA-1]
    }
    fun txtBtn(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t
        gravity = android.view.Gravity.CENTER
        textSize = Tipo.FILA
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(col(R.color.vlc_text))
        setBackgroundResource(ripple.resourceId)
        layoutParams = android.widget.LinearLayout.LayoutParams(0, dp(48), 1f)
        setOnClickListener { haptic(it); onClick() }   // [VIBRA-1]
    }

    val dlg = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar)

    // Arriba: ⌄ para cerrar
    val close = ImageButton(this).apply {
        setImageResource(R.drawable.ic_expand)
        rotation = 180f
        contentDescription = "Cerrar"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(ripple.resourceId)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(44), dp(44))
        setOnClickListener { dlg.dismiss() }
    }
    root.addView(close)

    // Carátula grande (ocupa el espacio que sobra)
    val art = ImageView(this).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = null
        setBackgroundResource(R.drawable.bg_thumb)
        clipToOutline = true
    }
    // [LRC-1] La carátula y la letra comparten el mismo espacio: se ve una u otra
    val artBox = android.widget.FrameLayout(this)
    artBox.addView(art, android.widget.FrameLayout.LayoutParams(lin, lin))
    val lyrBox = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(8), dp(110), dp(8), dp(110))
    }
    val lyrScroll = android.widget.ScrollView(this).apply {
        visibility = View.GONE
        isVerticalScrollBarEnabled = false
        setBackgroundResource(R.drawable.bg_thumb)
        clipToOutline = true
        addView(lyrBox, ViewGroup.LayoutParams(lin, wrap))
    }
    artBox.addView(lyrScroll, android.widget.FrameLayout.LayoutParams(lin, lin))
    root.addView(artBox, android.widget.LinearLayout.LayoutParams(lin, 0, 1f).apply { setMargins(0, dp(8), 0, dp(16)) })
    var lyrDoc: Lrc.Doc? = null
    var lyrKey: String? = null
    var lyrRev = -1
    var showLyr = false
    var lyrIdx = -2
    var tintAcc = accentColor()
    val lyrViews = ArrayList<TextView>()

    val title = TextView(this).apply {
        gravity = android.view.Gravity.CENTER
        textSize = Tipo.PANTALLA
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        if (Build.VERSION.SDK_INT >= 23) breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED   // [TITULO-BAL-1]
        setTextColor(col(R.color.vlc_text))
    }
    root.addView(title, android.widget.LinearLayout.LayoutParams(lin, wrap))

    // Progreso
    val seek = SeekBar(this).apply {
        max = 100
        isEnabled = false
        progressTintList = ColorStateList.valueOf(accentColor())
        thumbTintList = ColorStateList.valueOf(accentColor())
        progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
        setPadding(0, 0, 0, 0)
    }
    root.addView(seek, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(16) })
    val times = android.widget.RelativeLayout(this)
    val el = TextView(this).apply { text = "0:00"; textSize = Tipo.METADATO; setTextColor(col(R.color.vlc_muted)) }
    val du = TextView(this).apply { text = "--:--"; textSize = Tipo.METADATO; setTextColor(col(R.color.vlc_muted)) }
    times.addView(el, android.widget.RelativeLayout.LayoutParams(wrap, wrap).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_START) })
    times.addView(du, android.widget.RelativeLayout.LayoutParams(wrap, wrap).apply { addRule(android.widget.RelativeLayout.ALIGN_PARENT_END) })
    root.addView(times, android.widget.LinearLayout.LayoutParams(lin, wrap))

    var dragging = false
    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
            if (fromUser) el.text = fmt(progress)
        }
        override fun onStartTrackingTouch(sb: SeekBar) { dragging = true; userSeeking = true }
        override fun onStopTrackingTouch(sb: SeekBar) {
            val target = sb.progress
            dragging = false
            userSeeking = false
            if (localActive) withLocal { it.seekTo(target * 1000) }
            else thread { TvController.seek(target) }
        }
    })

    // [TV-UNIVERSAL-1b] la barra de posición del grande sigue lo que la TV elegida puede hacer (el mini ya lo hace en applyTvCaps)
    seek.isEnabled = seekBar.isEnabled
    seek.alpha = seekBar.alpha

    // Fila 1: −10, anterior, ▶/⏸, siguiente, +10
    val row1 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
    row1.addView(txtBtn("−10") { findViewById<View>(R.id.btnBack10).let { b -> if (b.isEnabled) b.performClick() } })   // [TV-UNIVERSAL-1b]
    row1.addView(imgBtn(R.drawable.ic_prev, "Anterior", 52) { findViewById<View>(R.id.btnPrev).performClick() })
    val play = ImageButton(this).apply {
        Themes.setBg(this, R.drawable.ctrl_play)   // [TEMAS-8j]
        contentDescription = "Reproducir o pausar"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(68), dp(68))
        setOnClickListener { haptic(it); btnPlay.performClick() }   // [VIBRA-1]
    }
    row1.addView(play)
    row1.addView(imgBtn(R.drawable.ic_next, "Siguiente", 52) { findViewById<View>(R.id.btnNext).performClick() })
    row1.addView(txtBtn("+10") { findViewById<View>(R.id.btnFwd10).let { b -> if (b.isEnabled) b.performClick() } })   // [TV-UNIVERSAL-1b]
    root.addView(row1, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

    // Fila 2: mezclar, detener, ★, repetir
    val row2 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
    row2.addView(imgBtn(R.drawable.ic_shuffle, "Mezclar", 48) { findViewById<View>(R.id.btnShuffle).performClick() })
    row2.addView(imgBtn(R.drawable.ic_stop, "Detener", 48) {
        findViewById<View>(R.id.btnStop).performClick()
        dlg.dismiss()
    })
    val fav = txtBtn("☆") { }.apply { textSize = Tipo.GRANDE }
    row2.addView(fav)
    fav.setOnClickListener {   // [ANIM-1] igual que antes (vibración + ★ del mini reproductor), y la ★ grande también «late»
        haptic(it)
        btnNowFav.performClick()
        if (btnNowFav.text.toString() == "★") StarPop.pop(fav)
    }
    val auto = imgBtn(R.drawable.ic_repeat, "Auto-avance", 48) { btnAuto.performClick() }
    row2.addView(auto)
    val lyrBtn = txtBtn("🎤") { }.apply {   // [LRC-1] los toques se ponen más abajo, cuando ya existen las funciones de la letra
        textSize = Tipo.PANTALLA
        visibility = View.GONE
    }
    row2.addView(lyrBtn)
    val cutBtn = txtBtn("✂️") { }.apply {   // [CORTAR-1a] los toques se ponen más abajo; solo se ve con algo sonando
        textSize = Tipo.PANTALLA
        visibility = View.GONE
    }
    row2.addView(cutBtn)
    val abBtn = txtBtn("A-B") { }.apply {   // [AB-MUSICA-1] los toques se ponen más abajo; solo se ve con música en el teléfono
        textSize = Tipo.SECUNDARIO
        visibility = View.GONE
    }
    row2.addView(abBtn)
    root.addView(row2, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

    // [REMOTO-1a] Fila 3: silencio + volumen (reflejan y mandan lo mismo que el mini reproductor)
    val row3 = android.widget.LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
    val muteBtn = ImageButton(this).apply {
        setImageResource(if (muted) R.drawable.ic_vol_off else R.drawable.ic_vol_on)
        contentDescription = "Silenciar"
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundResource(ripple.resourceId)
        setPadding(dp(11), dp(11), dp(11), dp(11))
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(48), dp(48))
        setOnClickListener { btnMute.performClick() }
    }
    row3.addView(muteBtn)
    val volFull = SeekBar(this).apply {
        max = 100
        progress = volSeek.progress
        progressTintList = ColorStateList.valueOf(accentColor())
        thumbTintList = ColorStateList.valueOf(accentColor())
        progressBackgroundTintList = ColorStateList.valueOf(0xFF555555.toInt())
        layoutParams = android.widget.LinearLayout.LayoutParams(0, wrap, 1f)
    }
    volFull.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {}
        override fun onStartTrackingTouch(sb: SeekBar) { volTouching = true }
        override fun onStopTrackingTouch(sb: SeekBar) {
            val v = sb.progress
            volSeek.progress = v
            volTouching = false
            if (localActive) {
                val mx = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, (v * mx + 50) / 100, 0)
            } else {
                leaveMuteIfRaised(v)   // [REMOTO-1b]
                thread { TvController.setVolume(v) }
            }
        }
    })
    volFull.isEnabled = volSeek.isEnabled   // [TV-UNIVERSAL-1b]
    volFull.alpha = volSeek.alpha
    muteBtn.isEnabled = btnMute.isEnabled
    muteBtn.alpha = btnMute.alpha
    row3.addView(volFull)
    root.addView(row3, android.widget.LinearLayout.LayoutParams(lin, wrap).apply { topMargin = dp(8) })

    // [UI-ART-1] El fondo y las barras toman el color de la carátula (sin carátula, los de siempre)
    fun applyArtTint(bmp: android.graphics.Bitmap?) {
        val dom = if (bmp != null) dominantColor(bmp) else null
        val bg = if (dom != null) androidx.core.graphics.ColorUtils.blendARGB(bgTv.data, dom, 0.30f) else bgTv.data
        val img = BgImage.windowDrawable(this)   // [FONDO-PANEL-1] con imagen o arte de fondo, se ve detrás del color de la carátula
        if (img != null) {
            root.background = android.graphics.drawable.LayerDrawable(arrayOf(img,
                android.graphics.drawable.ColorDrawable(androidx.core.graphics.ColorUtils.setAlphaComponent(bg, 0xB0))))
        } else {
            root.setBackgroundColor(bg)
        }
        val acc = if (dom != null) readableAccent(dom, bgTv.data) else accentColor()
        for (sb in arrayOf(seek, volFull)) {
            sb.progressTintList = ColorStateList.valueOf(acc)
            sb.thumbTintList = ColorStateList.valueOf(acc)
        }
        tintAcc = acc   // [LRC-1] la línea de la letra que suena usa el mismo color
        lyrIdx = -2
    }

    // [LRC-1] Letra sincronizada (.lrc): se ve en lugar de la carátula, con la línea que suena resaltada
    fun showLyrics(on: Boolean) {
        showLyr = on
        val vis = on && lyrDoc != null
        lyrScroll.visibility = if (vis) View.VISIBLE else View.GONE
        art.visibility = if (vis) View.GONE else View.VISIBLE
        lyrBtn.alpha = if (lyrDoc == null) 0.45f else if (vis) 1f else 0.75f
        lyrIdx = -2
    }

    fun buildLyrics() {
        lyrBox.removeAllViews()
        lyrViews.clear()
        val d = lyrDoc ?: return
        for (ln in d.lines) {
            val tv = TextView(this).apply {
                text = if (ln.text.isEmpty()) "♪" else ln.text
                gravity = android.view.Gravity.CENTER
                textSize = Tipo.PANTALLA
                setPadding(dp(6), dp(7), dp(6), dp(7))
                setTextColor(col(R.color.vlc_muted))
            }
            lyrBox.addView(tv, android.widget.LinearLayout.LayoutParams(lin, wrap))
            lyrViews.add(tv)
        }
        lyrScroll.scrollTo(0, 0)
    }

    fun loadLyrics(item: MediaItem?) {
        lyrDoc = if (item != null && item.isMusic) Lrc.load(this, item) else null
        buildLyrics()
        showLyrics(showLyr)
    }

    fun paintLyrics(posMs: Int) {
        val d = lyrDoc ?: return
        if (lyrScroll.height == 0) return   // todavía no se dibujó: se reintenta en la próxima vuelta
        val i = Lrc.indexAt(d, posMs + 250)
        if (i == lyrIdx) return
        lyrIdx = i
        for (k in lyrViews.indices) lyrViews[k].setTextColor(if (k == i) tintAcc else col(R.color.vlc_muted))
        if (i >= 0 && i < lyrViews.size) {
            val tv = lyrViews[i]
            lyrScroll.smoothScrollTo(0, maxOf(tv.top + tv.height / 2 - lyrScroll.height / 2, 0))
        }
    }

    fun pickLrc() {
        val item = playingItem ?: return
        lrcPending = item
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), reqLrc)
        } catch (e: Exception) {
            lrcPending = null
            toast("No pude abrir el selector de archivos")
        }
    }

    fun askLrc() {
        HojaAlerta(this)
            .setTitle("Letra de la canción")
            .setMessage("Elige el archivo .lrc (letra con tiempos) de esta canción. CASTV guarda una copia y la muestra aquí, siguiendo la música.")
            .setPositiveButton("Elegir archivo…") { _, _ -> pickLrc() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    fun onLyrTap() {
        if (playingItem?.isMusic != true) return
        if (lyrDoc != null) showLyrics(!showLyr) else askLrc()
    }

    fun onLyrMenu() {
        val item = playingItem ?: return
        if (!item.isMusic) return
        val opts = ArrayList<String>()
        opts.add("Elegir otro archivo .lrc…")
        if (Lrc.hasSaved(this, item)) opts.add("Quitar la letra guardada")
        HojaAlerta(this)
            .setTitle("Letra")
            .setItems(opts.toTypedArray()) { _, which ->
                if (which == 0) pickLrc()
                else { Lrc.remove(this, item); lrcRev++; toast("Letra quitada") }
            }
            .show()
    }

    lyrBtn.setOnClickListener { haptic(it); onLyrTap() }
    lyrBtn.setOnLongClickListener { onLyrMenu(); true }
    cutBtn.setOnClickListener { haptic(it); cutPlaying() }   // [CORTAR-1a]
    fun paintAb() {   // [AB-MUSICA-1]
        abBtn.text = when (abMode) { 0 -> "A-B"; 1 -> "A·"; else -> "A⇄B" }
        abBtn.setTextColor(if (abMode == 0) col(R.color.vlc_text) else accentColor())
        val it0 = playingItem
        abBtn.visibility = if (it0 != null && it0.isMusic && localActive) View.VISIBLE else View.GONE
    }
    abBtn.setOnClickListener { haptic(it); abTap(); paintAb() }
    art.setOnClickListener { if (lyrDoc != null) showLyrics(true) }
    lyrScroll.setOnClickListener { showLyrics(false) }

    // [KARAOKE-19] «Cantar»: solo con música en el teléfono y letra sincronizada
    var sing: KaraokeSession? = null
    val singBtn = TextView(this).apply {
        text = "🎤 Cantar"
        gravity = android.view.Gravity.CENTER
        textSize = Tipo.FILA
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(col(R.color.vlc_text))
        setBackgroundResource(R.drawable.bg_chip)
        setPadding(dp(20), 0, dp(20), 0)
        visibility = View.GONE
    }
    root.addView(singBtn, android.widget.LinearLayout.LayoutParams(wrap, dp(44)).apply {
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        bottomMargin = dp(8)
    })

    // [SEPARA-1c] guarda la voz y la música de la canción en dos archivos
    val sepBtn = TextView(this).apply {
        text = "✂ Separar voz y música"
        gravity = android.view.Gravity.CENTER
        textSize = Tipo.FILA
        setTextColor(col(R.color.vlc_text))
        setBackgroundResource(R.drawable.bg_chip)
        setPadding(dp(20), 0, dp(20), 0)
    }
    sepBtn.setOnClickListener {
        haptic(it)
        val item = playingItem
        if (item == null || !item.isMusic || !localActive) {
            android.widget.Toast.makeText(this, "Solo con música en el teléfono", android.widget.Toast.LENGTH_SHORT).show()
        } else SeparaWorker.pedir(this, item.uriString, item.name)
    }
    root.addView(sepBtn, android.widget.LinearLayout.LayoutParams(wrap, dp(44)).apply {
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        bottomMargin = dp(8)
    })

    fun endSing(showScore: Boolean) {
        val s = sing ?: return
        sing = null
        s.stop()
        singBtn.text = "🎤 Cantar"
        if (!showScore || isFinishing) return
        val r = s.result()
        HojaAlerta(this)
            .setTitle(if (r == null) "Sin nota" else "Tu nota: ${r.score} / 100")
            .setMessage(if (r == null) "Hay que cantar al menos 3 líneas para puntuar."
                else "Entraste a tiempo en ${r.sung} de ${r.total} líneas.\nLa nota mide cuándo cantas y lo estable del tono, no la melodía.")
            .setPositiveButton("Cerrar", null)
            .show()
    }

    fun beginSing() {
        val item = playingItem ?: return
        val doc = lyrDoc ?: return
        val s = KaraokeSession(Store.key(item), doc.lines)
        if (!s.start()) { toast("No pude abrir el micrófono"); return }
        sing = s
        singBtn.text = "■ Terminar"
        showLyrics(true)
    }

    fun onSingTap() {
        if (sing != null) { endSing(true); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), reqKaraoke)
            return
        }
        val phones = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            val t = it.type
            t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET || t == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                t == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (phones) beginSing()
        else HojaAlerta(this)
            .setTitle("Ponte audífonos")
            .setMessage("Sin audífonos el micrófono oye la canción y la nota no sirve.")
            .setPositiveButton("Cantar igual") { _, _ -> beginSing() }
            .setNegativeButton("Cancelar", null)
            .show()
    }
    singBtn.setOnClickListener { haptic(it); onSingTap() }

    // [CANCION-20] «Guardar canción»: solo con una radio sonando en la TV
    var songUrl: String? = null
    var songSeen: String? = null
    val songBtn = TextView(this).apply {
        text = "☆ Guardar canción"
        gravity = android.view.Gravity.CENTER
        textSize = Tipo.FILA
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(col(R.color.vlc_text))
        setBackgroundResource(R.drawable.bg_chip)
        setPadding(dp(20), 0, dp(20), 0)
        visibility = View.GONE
    }
    root.addView(songBtn, android.widget.LinearLayout.LayoutParams(wrap, dp(44)).apply {
        gravity = android.view.Gravity.CENTER_HORIZONTAL
        bottomMargin = dp(8)
    })
    songBtn.setOnClickListener {
        haptic(it)
        songUrl?.let { u -> Radio.whatsPlaying(this, linkTitleNow ?: "Radio", u) }
    }

    // Refleja el panel cada medio segundo mientras la ventana está abierta
    var shownKey: Any? = null
    val sync = object : Runnable {
        override fun run() {
            if (!dlg.isShowing) return
            title.text = tvNowPlaying.text
            val bmp = (nowBigArt.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                ?.takeIf { nowBigArt.visibility == View.VISIBLE }
            val key: Any = bmp ?: (if (playingItem?.isMusic == true) "m" else "v")
            if (key != shownKey) {
                shownKey = key
                if (bmp != null) {
                    art.clearColorFilter()
                    art.setPadding(0, 0, 0, 0)
                    art.setImageBitmap(bmp)
                    applyArtTint(bmp)   // [UI-ART-1]
                } else {
                    applyArtTint(null)   // [UI-ART-1]
                    art.setPadding(dp(64), dp(64), dp(64), dp(64))
                    art.setColorFilter(col(R.color.vlc_muted))
                    art.setImageResource(if (playingItem?.isMusic == true) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
                }
            }
            // [LRC-1] letra: se carga al cambiar de canción (o al elegir/quitar el archivo) y se resalta la línea que suena
            val curLy = playingItem
            val lk = if (curLy != null && curLy.isMusic) Store.key(curLy) else null
            if (lk != lyrKey || lrcRev != lyrRev) {
                lyrKey = lk
                lyrRev = lrcRev
                loadLyrics(curLy)
                if (lyrDoc != null && lrcShowNext) { lrcShowNext = false; showLyrics(true) }
            }
            lyrBtn.visibility = if (lk != null) View.VISIBLE else View.GONE
            cutBtn.visibility = if (curLy != null) View.VISIBLE else View.GONE   // [CORTAR-1a]
            paintAb()   // [AB-MUSICA-1]
            // [CANCION-20] se vuelve a mirar solo cuando cambia lo que suena en la TV
            val now = if (linkOnTv && !localActive) "$linkUrlNow|$linkTitleNow" else null
            if (now != songSeen) {
                songSeen = now
                songUrl = if (now != null) Radio.stationUrl(this@showFullPlayer, linkUrlNow, linkTitleNow) else null
                songBtn.visibility = if (songUrl != null) View.VISIBLE else View.GONE
            }
            // [KARAOKE-19] avisa a la sesión dónde va la canción; termina si cambia, vuelve a empezar o la app deja de verse
            sing?.let { s ->
                if (lk != s.songKey || !localActive || dlg.window?.decorView?.windowVisibility != View.VISIBLE) endSing(true)
                else {
                    var pos = 0
                    var on = false
                    withLocal { pos = it.currentPosition; on = it.isPlaying }
                    if (s.tick(pos, on)) endSing(true)
                    else s.result()?.let { r -> singBtn.text = "■ Terminar · ${r.score}" }
                }
            }
            singBtn.visibility = if (sing != null || (lyrDoc != null && localActive)) View.VISIBLE else View.GONE
            if (lyrDoc != null && lyrScroll.visibility == View.VISIBLE) {
                var posMs = seekBar.progress * 1000
                withLocal { posMs = it.currentPosition }
                paintLyrics(posMs)
            }
            if (!dragging) {
                seek.isEnabled = seekBar.isEnabled
                seek.max = seekBar.max
                seek.progress = seekBar.progress
                el.text = tvElapsed.text
                du.text = tvDuration.text
            }
            btnPlay.drawable?.constantState?.newDrawable()?.let { play.setImageDrawable(it) }
            fav.text = btnNowFav.text
            fav.setTextColor(btnNowFav.currentTextColor)
            btnAuto.background?.constantState?.newDrawable()?.let { auto.background = it }
            muteBtn.setImageResource(if (muted) R.drawable.ic_vol_off else R.drawable.ic_vol_on)   // [REMOTO-1a]
            if (!volTouching) volFull.progress = volSeek.progress
            fullHandler.postDelayed(this, if (lyrScroll.visibility == View.VISIBLE) 250L else 500L)   // [LRC-1] con letra, más seguido
        }
    }

    dlg.setContentView(root)
    dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    dlg.setOnDismissListener {
        fullHandler.removeCallbacks(sync)
        endSing(false)   // [KARAOKE-19] suelta el micrófono
        if (fullDialog === dlg) fullDialog = null
    }
    fullDialog = dlg
    dlg.show()
    sync.run()
}
