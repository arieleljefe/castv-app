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

/** Taller, parte 3: vista previa, reutilizar, compartir y renombrar. Funciones de extensión de [MainActivity] (MAIN-DIV-D3c): el código es el mismo que antes estaba dentro de la actividad. */

/** [UNIR-VER-1] Ver u oír un archivo sin salir de la lista de Unir (reproductor propio; se detiene al cerrar). */
internal fun MainActivity.workPreview(item: MediaItem) {
    if (localActive) pauseAll()   // solo lo que suena en el teléfono; el TV no se toca
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    val match = android.widget.LinearLayout.LayoutParams.MATCH_PARENT
    val wrap = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    val video = android.widget.VideoView(ctx)
    val stage = FrameLayout(ctx).apply {
        addView(video, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT, android.view.Gravity.CENTER))
    }
    val time = TextView(ctx).apply { text = "Cargando…"; gravity = android.view.Gravity.CENTER }
    val bar = SeekBar(ctx).apply { isEnabled = false }
    val play = Button(ctx).apply { text = "⏸ Pausa"; isEnabled = false }
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(16), dp(8), dp(16), 0)
        addView(stage, android.widget.LinearLayout.LayoutParams(match, dp(if (item.isMusic) 64 else 260)))
        addView(bar, android.widget.LinearLayout.LayoutParams(match, wrap))
        addView(time, android.widget.LinearLayout.LayoutParams(match, wrap))
        addView(play, android.widget.LinearLayout.LayoutParams(match, wrap))
    }
    val d = builder.setTitle(prettyTitle(item)).setView(box).setNegativeButton("Cerrar", null).create()
    val handler = android.os.Handler(android.os.Looper.getMainLooper())
    var ready = false
    var touching = false
    val tick = object : Runnable {
        override fun run() {
            if (!d.isShowing) return
            if (ready) {
                if (!touching) bar.progress = video.currentPosition
                time.text = fmt(video.currentPosition / 1000) + " / " + fmt(maxOf(video.duration, 0) / 1000)
                play.text = if (video.isPlaying) "⏸ Pausa" else "▶ Reproducir"
            }
            handler.postDelayed(this, 400)
        }
    }
    video.setOnPreparedListener {
        ready = true
        bar.max = maxOf(video.duration, 0)
        bar.isEnabled = true
        play.isEnabled = true
        video.start()
    }
    video.setOnErrorListener { _, _, _ ->
        ready = false
        bar.isEnabled = false
        play.isEnabled = false
        time.text = "No se puede reproducir este archivo aquí"
        true
    }
    play.setOnClickListener { if (video.isPlaying) video.pause() else video.start() }
    bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) video.seekTo(p) }
        override fun onStartTrackingTouch(sb: SeekBar) { touching = true }
        override fun onStopTrackingTouch(sb: SeekBar) { touching = false }
    })
    d.setOnDismissListener {
        handler.removeCallbacks(tick)
        video.stopPlayback()
    }
    d.show()
    video.setVideoURI(uriOf(item))
    handler.post(tick)
}

/** [TALLER-2] «Usar con otra herramienta»: el mismo archivo (la 1.ª parte, si hay varias) sin volver a buscarlo. */
internal fun MainActivity.workReuse(p: Workshop.Project) {
    val item = p.parts[0]
    val tools = if (item.isMusic) intArrayOf(1, 7) else intArrayOf(1, 2, 4, 5, 6, 8, 9, 12)   // [VED-1] [VID-2] [VID-8]
    val bldRu = AlertDialog.Builder(this)   // [PULIDO-TALLER-7]
    val icRu = bldRu.context
    bldRu
        .setTitle(p.base)
        .setItems(Array<CharSequence>(tools.size) { CastvIcons.item(icRu, workToolIcon(tools[it]), workToolLabel(tools[it])) }) { _, which ->
            workTool = tools[which]
            workPicked(item)
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

internal fun MainActivity.workShare(p: Workshop.Project) {
    if (p.parts.size > 50) { toast("Se pueden compartir hasta 50 a la vez"); return }
    val uris = ArrayList<Uri>()
    for (m in p.parts) uris.add(uriOf(m))
    val type = if (p.parts.all { it.isMusic }) "audio/*" else "video/*"
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(Intent.createChooser(i, "Compartir"))
    } catch (e: Exception) {
        toast("No se pudo compartir")
    }
}

// ------------------------------------------- [TALLER-COMPARTIR-1] compartir varios proyectos

/** Lista sin nada marcado para elegir varios proyectos y enviarlos juntos (máximo 50 archivos en total). No borra ni cambia nada. */
internal fun MainActivity.workSharePick() {
    val all = workSorted()
    if (all.isEmpty()) { toast("Aún no hay proyectos"); return }
    val chosen = LinkedHashSet<String>()
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    val side = (16 * resources.displayMetrics.density).toInt()
    val summary = TextView(ctx).apply { text = "Nada marcado"; textSize = Tipo.SECUNDARIO }
    val rows = WorkCleanAdapter(this, all, chosen)
    val list = ListView(ctx).apply { adapter = rows }
    val box = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(side, 0, side, 0)
        addView(summary)
        addView(list, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.heightPixels * 0.5f).toInt(), 1f))
    }
    val dlg = builder
        .setTitle(CastvIcons.emoji(this@workSharePick, "📤 Compartir varios"))
        .setView(box)
        .setPositiveButton("Compartir", null)
        .setNegativeButton("Cancelar", null)
        .create()
    dlg.show()
    val ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
    ok.isEnabled = false
    fun picked() = all.filter { it.key in chosen }
    list.setOnItemClickListener { _, _, pos, _ ->
        val key = all[pos].key
        if (!chosen.remove(key)) chosen.add(key)
        rows.notifyDataSetChanged()
        val sel = picked()
        val n = sel.sumOf { it.parts.size }
        ok.isEnabled = sel.isNotEmpty() && n <= 50
        summary.text = if (sel.isEmpty()) "Nada marcado" else
            "Marcado: " + countLabel(sel.size, "proyecto", "proyectos") + " · " +
            countLabel(n, "archivo", "archivos") + " · " +
            android.text.format.Formatter.formatShortFileSize(this, sel.sumOf { it.bytes }) +
            (if (n > 50) "\nMáximo 50 archivos a la vez: desmarca alguno" else "")
    }
    ok.setOnClickListener {
        val files = picked().flatMap { it.parts }
        if (files.isNotEmpty() && files.size <= 50) {
            dlg.dismiss()
            workShareFiles(files)
        }
    }
}

/** Envía varios archivos juntos con el menú de compartir de Android (audio y video mezclados: tipo genérico). */
internal fun MainActivity.workShareFiles(files: List<MediaItem>) {
    val uris = ArrayList<Uri>()
    for (m in files) uris.add(uriOf(m))
    val type = when {
        files.all { it.isMusic } -> "audio/*"
        files.none { it.isMusic } -> "video/*"
        else -> "*/*"
    }
    val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).setType(type).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        startActivity(Intent.createChooser(i, "Compartir"))
    } catch (e: Exception) {
        toast("No se pudo compartir")
    }
}

// ------------------------------------------- [RENOMBRAR-1] cambiar el nombre de un proyecto

/** Nombre nuevo de un archivo: la base nueva + lo que iba después de la base (sufijo y extensión, o « (parte N de M)»). null si no se puede calcular. */
internal fun MainActivity.workNewName(kind: String, oldBase: String, m: MediaItem, newBase: String): String? {
    val n = m.name
    val rest: String? = when (kind) {
        "p" -> workPartRe.find(n)?.let { n.substring(it.range.first) }
        "r" -> n.lastIndexOf('.').let { if (it > 0) n.substring(it) else null }
        else -> if (n.startsWith(oldBase) && n.length > oldBase.length) n.substring(oldBase.length) else null
    }
    return if (rest.isNullOrEmpty()) null else newBase + rest
}

/** ✏️ en la tarjeta: cambia el nombre del archivo (o de todas las partes). Conserva el sufijo que el Taller reconoce y la extensión. */
internal fun MainActivity.workRename(p: Workshop.Project) {
    if (Build.VERSION.SDK_INT < 29) { toast("Cambiar el nombre necesita Android 10 o más"); return }
    val cur = playingItem
    if (cur != null && p.parts.any { it.id == cur.id && it.isMusic == cur.isMusic }) {
        toast("Detén la reproducción de este archivo antes de cambiarle el nombre")
        return
    }
    val kind = p.key.substringBefore('|')
    val first = p.parts[0]
    val oldBase = if (kind == "r") first.name.substringBeforeLast('.') else p.base
    if (p.parts.any { workNewName(kind, oldBase, it, "x") == null }) { toast("No se puede cambiar el nombre de este proyecto"); return }
    val sample = workNewName(kind, oldBase, first, "") ?: ""
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    val side = (20 * resources.displayMetrics.density).toInt()
    val et = EditText(ctx).apply {
        setText(oldBase)
        setSingleLine(true)
        hint = "Nombre"
        setSelection(text.length)
    }
    val box = android.widget.LinearLayout(ctx).apply {
        setPadding(side, side / 2, side, 0)
        addView(et, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
    }
    val dlg = builder
        .setTitle("Cambiar el nombre")   // [PULIDO-TALLER-6]
        .setMessage("Se guardará como «nombre" + sample + "»" +
            (if (p.parts.size > 1) " (y las otras " + (p.parts.size - 1) + " partes igual)." else ".") +
            "\nLa app conserva el final para reconocer el proyecto. Favoritos, listas y marcadores se mantienen.")
        .setView(box)
        .setPositiveButton("Cambiar") { _, _ ->
            var nb = et.text.toString().replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_").replace(workReservedRe, "").trim()
            val ext = first.name.substringAfterLast('.', "")
            if (ext.isNotEmpty() && nb.endsWith("." + ext, ignoreCase = true)) nb = nb.dropLast(ext.length + 1)
            nb = nb.trim().trimEnd('.', ' ').take(100).trim()
            if (nb.isEmpty()) { toast("Escribe un nombre"); return@setPositiveButton }
            if (nb == oldBase) { toast("Es el mismo nombre"); return@setPositiveButton }
            workRenameRun(p, kind, oldBase, nb)
        }
        .setNegativeButton("Cancelar", null)
        .create()
    dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dlg.show()
    et.requestFocus()
}

internal fun MainActivity.workRenameRun(p: Workshop.Project, kind: String, oldBase: String, newBase: String) {
    val pairs = ArrayList<Pair<MediaItem, String>>()
    for (m in p.parts) pairs.add(m to (workNewName(kind, oldBase, m, newBase) ?: return))
    val recUri = if (kind == "r") p.key.removePrefix("r|") else null
    thread {
        val err = workRenameFiles(pairs, recUri)
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            if (err != null) { toast(err); return@runOnUiThread }
            toast("Nombre cambiado")
            workLastScan = 0L
            loadMedia(showingMusic, true)   // la biblioteca también ve el nombre nuevo
            if (viewMode == MainActivity.ViewMode.WORKSHOP) showWorkshop()
        }
    }
}

/** Renombra en MediaStore (Android 10+; solo archivos que CASTV creó) y pasa a la clave nueva lo guardado. null = bien; si no, el mensaje. Si uno falla, deshace los anteriores. */
internal fun MainActivity.workRenameFiles(pairs: List<Pair<MediaItem, String>>, recUri: String?): String? {
    for ((m, nn) in pairs) if (workNameTaken(m, nn)) return "Ya hay un archivo llamado «$nn» en esa carpeta"
    val done = ArrayList<MediaItem>()
    for ((m, nn) in pairs) {
        try {
            val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, nn) }
            if (contentResolver.update(uriOf(m), v, null, null) <= 0) throw IllegalStateException()
            done.add(m)
        } catch (e: Exception) {
            for (dm in done) {
                try {
                    val b = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, dm.name) }
                    contentResolver.update(uriOf(dm), b, null, null)
                } catch (x: Exception) { DebugLog.err("MAIN renombrar-deshacer", x) }
            }
            return if (e is SecurityException) "Android no deja cambiar el nombre de este archivo (no lo creó CASTV)"
                   else "No se pudo cambiar el nombre"
        }
    }
    for ((m, nn) in pairs) {
        val fin = workDisplayName(m) ?: nn
        val oldK = Store.key(m)
        val newK = Store.keyFor(m, fin)
        Store.renameKey(oldK, newK)
        Lrc.moveSaved(this, oldK, newK)
        if (recUri != null) Workshop.renameRecord(this, recUri, fin)
    }
    return null
}

/** ¿Ya hay otro archivo (de cualquier tipo) con ese nombre en la misma carpeta? */
internal fun MainActivity.workNameTaken(m: MediaItem, name: String): Boolean {
    if (name.equals(m.name, ignoreCase = true)) return false
    if (Build.VERSION.SDK_INT < 29) return false
    return try {
        val rel = if (m.folder == "(raíz)") "" else m.folder.trimEnd('/') + "/"
        contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID),
            MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
            arrayOf(name, rel), null)?.use { it.count > 0 } ?: false
    } catch (e: Exception) { false }
}
