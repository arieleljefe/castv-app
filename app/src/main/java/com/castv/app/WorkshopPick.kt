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

/** Taller, parte 2: crear proyecto, elegir archivos, unir y convertir. Funciones de extensión de [MainActivity] (MAIN-DIV-D3b): el código es el mismo que antes estaba dentro de la actividad. */

/** «＋ Nuevo proyecto»: elegir la herramienta. */
internal fun MainActivity.workNew() {   // [TALLER-MENU-2] tarjetas en 2 columnas por apartado · [UI-TALLER-1] apartados parejos y buscador
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    var dlg: AlertDialog? = null
    class Card(val icon: Int, val label: String, val hint: String, val act: () -> Unit)
    class Sec(val title: String, val cards: List<Card>)
    // [UI-TALLER-1] 20 herramientas en 4 apartados de 4 a 6 (antes «Editar» tenía 10); ninguna cambia de función.
    val secs = listOf(
        Sec("CORTAR Y UNIR", listOf(
            Card(R.drawable.ic_tl_cut, "Cortar", "Un tramo de audio o video") { workStart(1) },
            Card(R.drawable.ic_tl_split, "Dividir video", "Partirlo en varias partes") { workStart(2) },   // [VENT-1]
            Card(R.drawable.ic_mas_link, "Unir", "Videos o audios en uno solo") { workStart(3) },
            Card(R.drawable.ic_tl_silence, "Quitar silencios", "Del audio") { workStart(11) })),   // [AUD-3]
        Sec("VIDEO Y GRABACIONES", listOf(
            Card(R.drawable.ic_tl_video, "Editor de video", "Recortar, texto, color y más") { workStart(8) },   // [VED-1]
            Card(R.drawable.ic_tl_reduce, "Reducir video", "Que pese menos") { workStart(4) },
            Card(R.drawable.ic_vol_off, "Quitar el audio", "Video sin sonido") { workStart(5) },
            Card(R.drawable.ic_tl_gif, "Video a GIF", "Una animación corta") { workStart(9) },   // [VID-2]
            Card(R.drawable.ic_vp_mp3, "Video a MP3", "Saca solo el audio") { workStart(6) },
            Card(R.drawable.ic_ch_rec, "Mis grabaciones", "Canales que grabaste") { Recordings.show(this) })),   // [REC-3] [REC-2]
        Sec("AUDIO Y CONVERTIR", listOf(
            Card(R.drawable.ic_tl_convert, "Convertidor", "MP3, M4A, WAV o MP4") { workConvertPick() },   // [CONV-1][CONV-2]
            Card(R.drawable.ic_vp_speed, "Velocidad", "Del audio, sin cambiar el tono") { workStart(10) },   // [AUD-2]
            Card(R.drawable.ic_tl_bell, "Tono o alarma", "Para el teléfono") { workStart(7) },   // [VENT-1]
            Card(R.drawable.ic_mn_download, "Enlace a MP3", "Pega un enlace y descarga") { askLinkToMp3() })),
        Sec("FOTOS", listOf(
            Card(R.drawable.ic_tl_image, "Editor de imágenes", "Ajustes, recorte y texto") { workImagePick() },   // [IMG-1]
            Card(R.drawable.ic_tl_frames, "Video a fotos", "Cuadros del video") { workStart(12) },   // [VID-8]
            Card(R.drawable.ic_tl_reduce, "Reducir fotos", "Que pesen menos") { workImagesPick(4) },   // [IMG-4]
            Card(R.drawable.ic_tl_pdf, "Fotos a PDF", "Un solo documento") { workImagesPick(5) },   // [IMG-5]
            Card(R.drawable.ic_tl_collage, "Collage", "Varias fotos en una") { workImagesPick(6) },   // [IMG-6]
            Card(R.drawable.ic_tl_mark, "Marca de agua", "Tu texto en las fotos") { workImagesPick(7) })))   // [IMG-7]
    val dens = resources.displayMetrics.density
    fun dp(v: Int): Int = (v * dens).toInt()
    val acc = accentColor()
    val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
    val textCol = ta.getColor(0, android.graphics.Color.WHITE)
    val subCol = ta.getColor(1, 0xFFAAAAAA.toInt())
    ta.recycle()
    val root = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(8))
    }
    fun norm(t: String): String =
        java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
    fun render(query: String) {
        root.removeAllViews()
        val q = norm(query.trim())
        var first = true
        for (sec in secs) {
            val cards = sec.cards.filter { q.isEmpty() || norm(it.label + " " + it.hint).contains(q) }
            if (cards.isEmpty()) continue
            root.addView(TextView(ctx).apply {
                text = sec.title
                textSize = Tipo.METADATO
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                letterSpacing = 0.1f
                setTextColor(acc)
                setPadding(dp(6), dp(if (first) 4 else 18), dp(6), dp(6))
            })
            first = false
            for (pair in cards.chunked(2)) {
                val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
                for (c in pair) {
                    row.addView(workToolCard(ctx, c.icon, c.label, c.hint) { dlg?.dismiss(); c.act() }, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    })
                }
                if (pair.size == 1) {   // última fila con una sola tarjeta: hueco del mismo ancho para que no se estire
                    row.addView(View(ctx), android.widget.LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
                }
                root.addView(row, android.widget.LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        if (first) {
            root.addView(TextView(ctx).apply {
                text = "No hay herramientas con «" + query.trim() + "»"
                textSize = Tipo.SECUNDARIO
                setTextColor(subCol)
                setPadding(dp(6), dp(16), dp(6), dp(8))
            })
        }
    }
    // [UI-TALLER-1] Buscador con relleno translúcido (R14), igual que las tarjetas.
    val search = android.widget.EditText(ctx).apply {
        hint = "Buscar herramienta…"
        textSize = Tipo.SECUNDARIO
        isSingleLine = true
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        setTextColor(textCol)
        setHintTextColor(subCol)
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
        compoundDrawableTintList = android.content.res.ColorStateList.valueOf(subCol)
        compoundDrawablePadding = dp(8)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0x22888888)
            setStroke(dp(1), 0x33888888)
            cornerRadius = dp(14).toFloat()
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
        })
        setOnEditorActionListener { v, _, _ ->
            val imm = this@workNew.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
    }
    render("")
    val scroll = android.widget.ScrollView(ctx).apply { addView(root) }
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        addView(search, android.widget.LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(4), dp(16), dp(4)) })
        addView(scroll, android.widget.LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    val d = builder
        .setTitle("＋ Nuevo proyecto")
        .setView(box)
        .setNegativeButton("Cancelar", null)
        .create()
    dlg = d
    d.window?.setSoftInputMode(
        android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    d.show()
}

/** Lleva a la biblioteca para elegir el archivo (un toque lo usa); «Unir» pide marcar varios con pulsación larga. */
internal fun MainActivity.workStart(tool: Int) {
    if (tool == 3) { workJoinPick(); return }   // [TALLER-2] Unir con lista para marcar
    workTool = tool
    groupReturn = null
    resetFilters()
    viewMode = MainActivity.ViewMode.ALL
    val needVideo = tool == 2 || tool == 4 || tool == 5 || tool == 6 || tool == 8 || tool == 9 || tool == 12   // [VED-1] [VID-2] [VID-8]
    when {
        needVideo && showingMusic -> showMovies()
        (tool == 7 || tool == 10 || tool == 11) && !showingMusic -> showMusic()   // [AUD-2] [AUD-3]
        else -> applyFilters()
    }
    // [DETALLES-1] sin aviso aparte: la etiqueta de arriba ya dice «…: toca un archivo» y tiene la ✕
}

/** Se tocó un archivo con una herramienta elegida en el Taller. */
internal fun MainActivity.workPicked(item: MediaItem) {
    val tool = workTool ?: return
    if (item.isMusic && (tool == 2 || tool == 4 || tool == 5 || tool == 6 || tool == 8 || tool == 9 || tool == 12)) {   // [VID-8]
        toast("Esta herramienta es para videos")
        return
    }
    workTool = null
    updateFilterChip()
    val uri = uriOf(item)
    val durMs = item.durationSec * 1000L
    val pos: () -> Long = { 0L }
    when (tool) {
        1 -> {
            if (item.isMusic) {
                CutAudio.pauseHook = { pauseAll() }
                CutAudio.show(this, uri, item.name, durMs, false, pos)
            } else {
                val bldCt = AlertDialog.Builder(this)   // [PULIDO-TALLER-7]
                val icCt = bldCt.context
                bldCt
                    .setTitle("Cortar")
                    .setItems(arrayOf<CharSequence>(
                        CastvIcons.item(icCt, R.drawable.ic_vp_mp3, "Solo el audio → MP3"),
                        CastvIcons.item(icCt, R.drawable.ic_tl_video, "El video → MP4 (sin recodificar)"))) { _, which ->
                        CutAudio.pauseHook = { pauseAll() }
                        CutAudio.show(this, uri, item.name, durMs, which == 1, pos)
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
        }
        2 -> VideoSplit.show(this, uri, item.name)
        4 -> VideoReduce.show(this, uri, item.name)
        5 -> VideoMute.show(this, uri, item.name)
        8 -> VideoEdit.show(this, uri, item.name)   // [VED-1]
        9 -> VideoClips.gif(this, uri, item.name, 0L)   // [VID-2]
        10 -> AudioSpeed.show(this, uri, item.name)   // [AUD-2]
        11 -> AudioSilence.show(this, uri, item.name)   // [AUD-3]
        12 -> VideoFrames.show(this, uri, item.name, 0L, 0L)   // [VID-8]
        6 -> bulkMp3(listOf(item))
        7 -> {
            toast("En «Guardar en:» elige Tonos de llamada, Notificaciones o Alarmas")
            CutAudio.pauseHook = { pauseAll() }
            CutAudio.show(this, uri, item.name, durMs, false, pos)
        }
    }
}

/** Tarjeta de un proyecto: Reproducir · Compartir · Ubicación · Quitar de la lista (no borra el archivo). */
internal fun MainActivity.workProjectMenu(key: String) {
    val p = workProjects.firstOrNull { it.key == key } ?: return
    val many = p.parts.size > 1
    val bldPm = AlertDialog.Builder(this)   // [PULIDO-TALLER-6] iconos vectoriales en vez de emojis
    val icPm = bldPm.context
    bldPm
        .setTitle(p.base)
        .setItems(arrayOf<CharSequence>(
            CastvIcons.item(icPm, R.drawable.ic_vp_play, if (many) "Reproducir las partes en orden" else "Reproducir"),
            CastvIcons.item(icPm, R.drawable.ic_mn_share, if (many) "Compartir todas" else "Compartir"),
            CastvIcons.item(icPm, R.drawable.ic_mn_folder_open, "Ubicación"),
            CastvIcons.item(icPm, R.drawable.ic_tl_convert, "Usar con otra herramienta…"),
            CastvIcons.item(icPm, R.drawable.ic_mn_edit, "Cambiar el nombre…"),   // [RENOMBRAR-1]
            CastvIcons.item(icPm, R.drawable.ic_mn_remove, "Quitar de la lista"),
            CastvIcons.item(icPm, R.drawable.ic_vp_delete, if (many) "Eliminar los archivos…" else "Eliminar el archivo…"))) { _, which ->
            when (which) {
                0 -> {
                    playlist = ArrayList(p.parts)
                    playIndex = 0
                    playingFromQueue = false
                    if (outPhone) startPlayback(p.parts[0]) else TvElegir.antesDeEnviar(this) { startPlayback(p.parts[0], 0, true) }
                }
                1 -> workShare(p)
                2 -> workFolder(p)
                3 -> workReuse(p)   // [TALLER-2]
                4 -> workRename(p)   // [RENOMBRAR-1]
                6 -> {   // [TALLER-2] usa la misma confirmación, papelera y PIN que Eliminar de siempre
                    workLastScan = 0L
                    confirmDelete(p.parts)
                }
                else -> {
                    Workshop.hide(this, p.key)
                    workProjects = workProjects.filter { it.key != p.key }
                    showWorkshop()
                    toast("Quitado de la lista (el archivo sigue en el teléfono)")
                }
            }
        }
        .setNegativeButton("Cerrar", null)
        .show()
}

/** [TALLER-2] Unir desde el Taller: lista de la biblioteca actual (videos o audios) para marcar 2 o más; se unen en el orden en que se marcan. */
internal fun MainActivity.workJoinPick() {
    val all = allItems.sortedByDescending { it.dateAdded }
    if (all.size < 2) { toast("No hay suficientes archivos para unir"); return }
    val recent = all.take(300)
    val chosen = ArrayList<MediaItem>()
    var shown: List<MediaItem> = recent
    // [BUSCA-UNIR-1] textos de búsqueda de toda la biblioteca (se preparan al escribir por 1.ª vez)
    val keys by lazy { all.map { norm(prettyTitle(it) + " " + it.name) } }
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    val search = EditText(ctx).apply {
        hint = "🔎 Buscar · mantén para ver"   // [PULIDO-PRO-1b] más corto: no se corta
        textSize = Tipo.FILA
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_DONE
    }
    val none = TextView(ctx).apply {
        text = "Sin resultados"
        gravity = android.view.Gravity.CENTER
        visibility = View.GONE
    }
    val rows = JoinPickAdapter(this, chosen)   // [UNIR-MINI-1]
    val photos = ArrayList<MediaItem>()   // [UNIR-6] fotos añadidas con «＋ Añadir fotos» (van aparte: se unen solas, sin videos)
    val photosNote = TextView(ctx).apply {
        textSize = Tipo.SECUNDARIO
        visibility = View.GONE
    }
    val list = ListView(ctx).apply { adapter = rows }
    // [DIALOGOS-12] «＋ Añadir fotos» va dentro del recuadro: con tres botones abajo se apilaban
    val addPhotos = if (showingMusic) null else android.widget.Button(ctx).apply {
        text = "＋ Añadir fotos"
        DevUi.pill(this)
    }
    val fill = {
        rows.items = shown
        rows.notifyDataSetChanged()
        none.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }
    fill()
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        val side = (16 * resources.displayMetrics.density).toInt()
        setPadding(side, 0, side, 0)
        addView(search)
        if (addPhotos != null) addView(addPhotos, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(photosNote)
        addView(none)
        addView(list, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.40f).toInt(), 1f))
    }
    val dlg = builder
        .setTitle(CastvIcons.emoji(this@workJoinPick, if (showingMusic) "🔗 Unir audios" else "🔗 Unir videos"))
        .setView(box)
        .setPositiveButton("Siguiente", null)
        .setNegativeButton("Cancelar", null)
        .create()
    val refreshNext = {   // [UNIR-6] el botón y el aviso de fotos
        val total = chosen.size + photos.size
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).text = if (total == 0) "Siguiente" else "Siguiente ($total)"
        photosNote.visibility = if (photos.isEmpty()) View.GONE else View.VISIBLE
        photosNote.text = countLabel(photos.size, "foto añadida", "fotos añadidas") + " (van al final; ordénalas en el paso siguiente). Toca aquí para quitarlas."
    }
    photosNote.setOnClickListener {
        photos.clear()
        refreshNext()
    }
    list.setOnItemClickListener { _, _, pos, _ ->
        val m = shown[pos]
        if (!chosen.remove(m)) chosen.add(m)
        rows.notifyDataSetChanged()   // [UNIR-MINI-1] renumera 1, 2, 3…
        refreshNext()
    }
    list.setOnItemLongClickListener { _, _, pos, _ ->   // [UNIR-VER-1] no cambia las marcas
        workPreview(shown[pos])
        true
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val q = norm(s?.toString()?.trim() ?: "")
            shown = if (q.isEmpty()) recent else all.filterIndexed { i, _ -> keys[i].contains(q) }
            fill()
        }
    })
    dlg.show()
    addPhotos?.setOnClickListener {   // [UNIR-6] elegir fotos con el selector del sistema
        photoSink = { added ->
            val room = VideoJoin.MAX_FILES - photos.size
            photos.addAll(added.take(maxOf(0, room)))
            if (added.size > room) toast("Máximo ${VideoJoin.MAX_FILES} archivos a la vez")
            refreshNext()
        }
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqPhotos)
        } catch (e: Exception) {
            toast("No se pudo abrir el selector de archivos")
        }
    }
    dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val finalList: ArrayList<MediaItem> = if (photos.isNotEmpty()) ArrayList(chosen + photos) else chosen   // [UNIR-6b] videos y fotos juntos
        if (finalList.size < 2) { toast("Marca 2 o más, en el orden en que quieres unirlos"); return@setOnClickListener }
        if (finalList.size > VideoJoin.MAX_FILES) { toast("Máximo ${VideoJoin.MAX_FILES} archivos a la vez"); return@setOnClickListener }
        // [UNIR-4] los audios de cualquier formato se unen (si no son .m4a iguales, se recodifican a M4A)
        if (Mp3Converter.running.get() || LinkDownload.running.get()) { toast("Ya hay una conversión o descarga en curso"); return@setOnClickListener }
        // [UNIR-ORDEN-1] la lista de marcar sigue abierta detrás: «Volver» regresa sin perder las marcas
        workJoinOrder(finalList, onClose = { rows.notifyDataSetChanged() }) {
            if (Mp3Converter.running.get() || LinkDownload.running.get()) {
                toast("Ya hay una conversión o descarga en curso")
            } else {
                val vid = !showingMusic
                val goName = { photoMs: Long ->
                    askJoinName(finalList[0], vid) { nm ->   // [UNIR-NOMBRE-1] si se cancela, la lista de marcar sigue abierta
                        dlg.dismiss()
                        runJoin(ArrayList(finalList), vid, nm, photoMs)
                    }
                }
                if (photos.isNotEmpty()) askPhotoSeconds { sec -> goName(sec * 1000L) } else goName(0L)   // [UNIR-6]
            }
        }
    }
}

/** [IMG-1] Abre el selector de archivos de Android para elegir la foto; el resultado llega a onActivityResult. */
@Suppress("DEPRECATION")

internal fun MainActivity.workImagePick() {
    if (ImageEdit.running) { toast("Ya se está guardando una imagen"); return }
    try {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
        startActivityForResult(i, reqImage)
    } catch (e: Exception) {
        toast("No se pudo abrir el selector de archivos")
    }
}

/** [IMG-4] [IMG-5] Abre el selector de archivos de Android para elegir una o varias fotos; el resultado llega a onActivityResult (reqImgTool). */
@Suppress("DEPRECATION")

internal fun MainActivity.workLogoPick(cb: (Uri) -> Unit) {
    logoSink = cb
    try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*"), reqLogo)
    } catch (e: Exception) {
        logoSink = null
        toast("No se pudo abrir el selector de archivos")
    }
}

/** [CONV-1] Convertidor: marcar uno o varios archivos de la biblioteca actual (Pistas o Videos) y elegir el formato. */
internal fun MainActivity.workConvertPick() {
    val all = allItems.sortedByDescending { it.dateAdded }
    if (all.isEmpty()) { toast("No hay archivos para convertir"); return }
    val recent = all.take(300)
    val chosen = ArrayList<MediaItem>()
    var shown: List<MediaItem> = recent
    val keys by lazy { all.map { norm(prettyTitle(it) + " " + it.name) } }
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    val search = EditText(ctx).apply {
        hint = "🔎 Buscar · mantén para ver"   // [PULIDO-PRO-1b] más corto: no se corta
        textSize = Tipo.FILA
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_DONE
    }
    val none = TextView(ctx).apply {
        text = "Sin resultados"
        gravity = android.view.Gravity.CENTER
        visibility = View.GONE
    }
    val rows = JoinPickAdapter(this, chosen)
    val list = ListView(ctx).apply { adapter = rows }
    val fill = {
        rows.items = shown
        rows.notifyDataSetChanged()
        none.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }
    fill()
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        val side = (16 * resources.displayMetrics.density).toInt()
        setPadding(side, 0, side, 0)
        addView(search)
        addView(none)
        addView(list, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.45f).toInt(), 1f))
    }
    val dlg = builder
        .setTitle(CastvIcons.emoji(this@workConvertPick, if (showingMusic) "🔄 Convertir audios" else "🔄 Convertir videos"))
        .setView(box)
        .setPositiveButton("Siguiente", null)
        .setNegativeButton("Cancelar", null)
        .create()
    list.setOnItemClickListener { _, _, pos, _ ->
        val m = shown[pos]
        if (!chosen.remove(m)) chosen.add(m)
        rows.notifyDataSetChanged()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).text =
            if (chosen.isEmpty()) "Siguiente" else "Siguiente (${chosen.size})"
    }
    list.setOnItemLongClickListener { _, _, pos, _ ->
        workPreview(shown[pos])
        true
    }
    search.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) {
            val q = norm(s?.toString()?.trim() ?: "")
            shown = if (q.isEmpty()) recent else all.filterIndexed { i, _ -> keys[i].contains(q) }
            fill()
        }
    })
    dlg.show()
    dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if (chosen.isEmpty()) { toast("Marca uno o más archivos"); return@setOnClickListener }
        if (chosen.size > AudioConvert.MAX_FILES) { toast("Máximo ${AudioConvert.MAX_FILES} archivos a la vez"); return@setOnClickListener }
        if (Mp3Converter.running.get() || LinkDownload.running.get() || AudioConvert.running.get()) {
            toast("Ya hay una conversión o descarga en curso")
            return@setOnClickListener
        }
        AudioConvert.show(this, chosen.map { uriOf(it) to it.name }, hasVideo = !showingMusic, onStart = { dlg.dismiss() },   // [CONV-2]
            onShown = { dlg.hide() }, onCancel = { dlg.show() })   // [PULIDO-TALLER-1] sin dos recuadros apilados: el de elegir archivos vuelve si se cancela
    }
}

/** [UNIR-ORDEN-1] Revisar y cambiar el orden con ↑ ↓ antes de unir. Cambia directamente la lista `order`. */
internal fun MainActivity.workJoinOrder(order: ArrayList<MediaItem>, onClose: () -> Unit, onJoin: () -> Unit) {
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    val rows = object : BaseAdapter() {
        override fun getCount() = order.size
        override fun getItem(position: Int) = order[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val adapterRef = this
            val item = order[position]
            // filas nuevas cada vez: son 20 como mucho y así los botones nunca apuntan a otra posición
            val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            val pic = FrameLayout(ctx).apply {
                setBackgroundResource(R.drawable.bg_thumb)
                clipToOutline = true
                addView(ImageView(ctx).apply {
                    setImageResource(if (item.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
                }, FrameLayout.LayoutParams(dp(24), dp(24), android.view.Gravity.CENTER))
                addView(thumb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            bindThumb(item, thumb)
            val name = TextView(ctx).apply {
                textSize = Tipo.SECUNDARIO
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(4), 0)
                text = "${position + 1}. " + prettyTitle(item) +
                    (if (item.durationSec > 0) "  ·  " + fmt(item.durationSec) else "")
            }
            fun arrow(label: String, to: Int, desc: String) = TextView(ctx).apply {
                text = label
                textSize = Tipo.GRANDE
                gravity = android.view.Gravity.CENTER
                contentDescription = desc
                setTextColor(accentColor())
                val can = to >= 0 && to < order.size
                isEnabled = can
                alpha = if (can) 1f else 0.25f
                setOnClickListener {
                    java.util.Collections.swap(order, position, to)
                    adapterRef.notifyDataSetChanged()
                }
            }
            return android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(pic, android.widget.LinearLayout.LayoutParams(dp(if (item.isMusic) 48 else 72), dp(48)))
                addView(name, android.widget.LinearLayout.LayoutParams(0, wrap, 1f))
                addView(arrow("↑", position - 1, "Subir"), android.widget.LinearLayout.LayoutParams(dp(44), dp(48)))
                addView(arrow("↓", position + 1, "Bajar"), android.widget.LinearLayout.LayoutParams(dp(44), dp(48)))
            }
        }
    }
    val note = TextView(ctx).apply {
        text = if (order.all { it.id < 0L }) "Se unirán de arriba abajo, cada foto el mismo tiempo, sin sonido."   // [UNIR-6]
               else if (order.any { it.id < 0L }) "Se unirán de arriba abajo, siempre recodificando (tarda más); las fotos duran todas lo mismo y no llevan sonido."   // [UNIR-6b]
               else "Se unirán de arriba abajo. Sin recodificar: solo funciona si todos son iguales (mismo códec, tamaño y giro)."
        textSize = Tipo.SECUNDARIO
    }
    val list = ListView(ctx).apply { adapter = rows }
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(16), 0, dp(16), 0)
        addView(note)
        addView(list, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.5f).toInt(), 1f))
    }
    val d = builder
        .setTitle(CastvIcons.emoji(this@workJoinOrder, "🔗 Unir " + order.size + (if (showingMusic) " audios" else if (order.all { it.id < 0L }) " fotos" else if (order.any { it.id < 0L }) " archivos" else " videos")))   // [UNIR-6]
        .setView(box)
        .setPositiveButton("Unir") { _, _ -> onJoin() }
        .setNegativeButton("Volver", null)
        .create()
    d.setOnDismissListener { onClose() }
    d.show()
}
