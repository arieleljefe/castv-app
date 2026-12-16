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

/** Taller, parte 1: pantalla principal, imágenes y limpieza. Funciones de extensión de [MainActivity] (MAIN-DIV-D3a): el código es el mismo que antes estaba dentro de la actividad. */

internal fun MainActivity.workToolLabel(t: Int): String = when (t) {
    1 -> "Cortar"   // [PULIDO-TALLER-7] sin emoji; el icono va aparte (workToolIcon)
    2 -> "Dividir"
    3 -> "Unir"
    4 -> "Reducir peso"
    5 -> "Quitar audio"
    6 -> "Convertir a MP3"
    7 -> "Tono"
    8 -> "Editar video"   // [VED-1]
    9 -> "Video a GIF"   // [VID-2]
    10 -> "Velocidad del audio"   // [AUD-2]
    11 -> "Quitar silencios"   // [AUD-3]
    12 -> "Video a fotos"   // [VID-8]
    else -> "Taller"
}

/** [PULIDO-TALLER-7] Icono vectorial de cada herramienta del Taller. */
internal fun MainActivity.workToolIcon(t: Int): Int = when (t) {
    1 -> R.drawable.ic_tl_cut
    2 -> R.drawable.ic_tl_split
    3 -> R.drawable.ic_mas_link
    4 -> R.drawable.ic_tl_reduce
    5 -> R.drawable.ic_vol_off
    6 -> R.drawable.ic_vp_mp3
    7 -> R.drawable.ic_tl_bell
    9 -> R.drawable.ic_tl_gif   // [VID-2]
    10 -> R.drawable.ic_tl_convert   // [AUD-2]
    11 -> R.drawable.ic_tl_cut   // [AUD-3]
    12 -> R.drawable.ic_tl_image   // [VID-8]
    else -> R.drawable.ic_tl_video
}

internal fun MainActivity.workWhen(added: Long): String {
    val ms = if (added < 100_000_000_000L) added * 1000L else added
    return android.text.format.DateUtils.getRelativeTimeSpanString(
        ms, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS).toString()
}

/** Pestaña Taller: «＋ Nuevo proyecto» y, debajo, lo que CASTV generó (se reconoce por el nombre; se busca en Videos y Audio). */
internal fun MainActivity.showWorkshop() {
    if (!groupsShown) {
        groupsShown = true
        listFiles.adapter = groupAdapter
    }
    groupAdapter.grid = false
    val q = norm(query).trim()
    val rows = ArrayList<GroupRow>()
    // [TALLER-MENU-3] sin proyectos ni imágenes (y ya escaneado): tarjetas de acceso rápido en vez de un texto suelto
    val quick = workProjects.isEmpty() && workImages.isEmpty() && q.isEmpty() && !(workScanning || workLastScan == 0L)
    rows.add(GroupRow(4, "＋ Nuevo proyecto", if (workProjects.isEmpty()) "Cortar, unir, convertir, editar y más"   // [PULIDO-TALLER-5] antes se cortaba en «editar vid…»
        else countLabel(workProjects.size, "proyecto", "proyectos") + " · ocupan " + android.text.format.Formatter.formatShortFileSize(this, workProjects.sumOf { it.bytes }), null, ""))   // [TALLER-2]
    if (quick) rows.add(GroupRow(10, "", "", null, ""))   // [TALLER-MENU-3]
    if (workImages.isNotEmpty() && q.isEmpty()) rows.add(GroupRow(9, "Imágenes editadas",   // [TALLER-IMG-1] [PULIDO-TALLER-3] sin emoji: ya tiene icono propio
        countLabel(workImages.size, "imagen", "imágenes") + " · del Editor de imágenes", null, ""))
    val nOld = workOld().size   // [TALLER-LIMPIA-1]
    if (nOld > 0 && q.isEmpty()) rows.add(GroupRow(7, "Limpiar antiguos",   // [PULIDO-TALLER-5] sin emoji: icono propio
        
        countLabel(nOld, "proyecto", "proyectos") + " de más de 30 días · tú eliges qué borrar", null, ""))
    if (workProjects.isNotEmpty() && q.isEmpty()) rows.add(GroupRow(8, "Compartir varios",   // [PULIDO-TALLER-5] sin emoji: icono propio
        
        "Marca varios proyectos y envíalos juntos", null, ""))   // [TALLER-COMPARTIR-1]
    for (p in workSorted()) {   // [TALLER-ORDENAR-1]
        if (workFilter != 0 && workCategory(p) != workFilter) continue   // [TALLER-FILTRO-1]
        val bits = ArrayList<String>()
        bits.add(workPlain(p.tool))   // [PULIDO-TALLER-7]
        if (p.parts.size > 1) {
            bits.add(if (p.parts.size == p.total) p.parts.size.toString() + " partes" else p.parts.size.toString() + " de " + p.total + " partes")
        } else if (p.parts[0].durationSec > 0) {
            bits.add(fmt(p.parts[0].durationSec))
        }
        if (p.bytes > 0) bits.add(android.text.format.Formatter.formatShortFileSize(this, p.bytes))   // [TALLER-2]
        bits.add(workWhen(p.newest))
        val sub = bits.joinToString("  ·  ")
        if (q.isNotEmpty() && !norm(p.base + " " + sub).contains(q)) continue
        rows.add(GroupRow(5, p.base, sub, p.parts.firstOrNull(), p.key))
    }
    val nHidden = Workshop.hidden(this).size
    if (nHidden > 0 && q.isEmpty()) rows.add(GroupRow(6, "Mostrar los quitados ($nHidden)", "Vuelven a la lista; los archivos nunca se borraron", null, ""))
    groupAdapter.rows = rows
    groupAdapter.notifyDataSetChanged()
    tvEmptyAction.visibility = View.GONE
    if (workProjects.isEmpty() && workImages.isEmpty()) {   // [TALLER-IMG-1]
        if (quick) {
            tvEmpty.visibility = View.GONE   // [TALLER-MENU-3] el aviso va dentro del panel de tarjetas
        } else {
            val buscando = workScanning || workLastScan == 0L
            tvEmpty.text = Estados.conIcono(this, if (buscando) R.drawable.ic_mas_refresh else R.drawable.ic_mas_folder,
                if (buscando) "Buscando tus proyectos…"
                else "Aún no hay proyectos.\nLo que cortes, unas, reduzcas o dividas con CASTV aparecerá aquí.")
            tvEmpty.visibility = View.VISIBLE
        }
    } else if (workFilter != 0 && workProjects.none { workCategory(it) == workFilter }) {   // [TALLER-FILTRO-1]
        tvEmpty.text = Estados.conIcono(this, R.drawable.ic_mas_folder, "No hay proyectos en «" + workFilterNames[workFilter] + "».")
        tvEmpty.visibility = View.VISIBLE
    } else {
        tvEmpty.visibility = View.GONE
    }
    if (workProjects.isEmpty()) {   // [PIE-1] sin proyectos manda el mensaje; el pie de redes queda en Acerca de
        if (footerAttached) {
            listFiles.removeFooterView(footerView)
            footerAttached = false
        }
    } else if (!footerAttached) {
        // [PIE-2] sin pie en las listas
        footerAttached = true
    }
    setFabShown(false)
    updateTabs()
    updateFilterChip()
    // se vuelve a buscar al entrar (no a cada letra del buscador)
    val now = System.currentTimeMillis()
    if (workScanning || now - workLastScan < 5000L) return
    workScanning = true
    workLastScan = now
    val gen = ++workGen
    thread {
        val found = try {
            val all = ArrayList<MediaItem>()
            all.addAll(MediaScanner.scanVideos(this))
            all.addAll(MediaScanner.scanMusic(this))
            val det = Workshop.detect(all, Workshop.hidden(this), Workshop.records(this))
            for (p in det) p.bytes = Workshop.sizeOf(this, p)   // [TALLER-2]
            workImages = Workshop.editedImages(this)   // [TALLER-IMG-1]
            det
        } catch (e: Exception) {
            emptyList()
        }
        runOnUiThread {
            workScanning = false
            if (gen != workGen || isFinishing) return@runOnUiThread
            workProjects = found
            if (viewMode == MainActivity.ViewMode.WORKSHOP) showWorkshop()
        }
    }
}

// ------------------------------------------- [TALLER-IMG-1] imágenes editadas

/** Lista de las imágenes que guardó el Editor de imágenes; tocar una ofrece Abrir o Compartir. No borra ni cambia nada. */
internal fun MainActivity.workImagesPick() {
    val list = workImages
    if (list.isEmpty()) { toast("Aún no hay imágenes editadas"); return }
    val builder = AlertDialog.Builder(this)   // [PULIDO-TALLER-3] filas con miniatura y nombre corto
    val ctx = builder.context
    val dens = resources.displayMetrics.density
    val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
    val textCol = ta.getColor(0, android.graphics.Color.WHITE)
    ta.recycle()
    val adapter = object : BaseAdapter() {
        override fun getCount(): Int = list.size
        override fun getItem(position: Int): Any = list[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding((20 * dens).toInt(), (8 * dens).toInt(), (20 * dens).toInt(), (8 * dens).toInt())
                addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0x22888888)
                    layoutParams = android.widget.LinearLayout.LayoutParams((56 * dens).toInt(), (56 * dens).toInt())
                })
                addView(TextView(ctx).apply {
                    setTextColor(textCol)
                    textSize = Tipo.FILA
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = (14 * dens).toInt() }
                })
            }
            val im = list[position]
            val iv = row.getChildAt(0) as ImageView
            val tv = row.getChildAt(1) as TextView
            val sub = android.text.format.Formatter.formatShortFileSize(ctx, im.bytes) + "  ·  " + workWhen(im.ms)
            val sp = android.text.SpannableStringBuilder(workImgShortName(im)).append("\n")
            val at = sp.length
            sp.append(sub)
            sp.setSpan(android.text.style.RelativeSizeSpan(0.82f), at, sp.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(android.text.style.ForegroundColorSpan(col(R.color.vlc_muted)), at, sp.length, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            tv.text = sp
            val key = im.uri.toString()
            iv.tag = key
            val hit = workImgThumbs.get(key)
            if (hit != null) iv.setImageBitmap(hit)
            else {
                iv.setImageDrawable(null)
                thread {
                    val bmp = workImgThumb(im.uri, (56 * dens).toInt())
                    if (bmp != null) {
                        workImgThumbs.put(key, bmp)
                        runOnUiThread { if (iv.tag == key) iv.setImageBitmap(bmp) }
                    }
                }
            }
            return row
        }
    }
    builder
        .setTitle("Imágenes editadas")
        .setAdapter(adapter) { _, which -> workImageMenu(list[which]) }
        .setNeutralButton("Compartir varias…") { _, _ -> workImagesShareMany() }   // [TALLER-IMG-2]
        .setNegativeButton("Cerrar", null)
        .show()
}

/** [PULIDO-TALLER-3] Miniatura cuadrada de [px] píxeles; se llama fuera del hilo principal. Nunca cambia el archivo. */
internal fun MainActivity.workImgThumb(uri: Uri, px: Int): android.graphics.Bitmap? {
    return try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        val side = minOf(bounds.outWidth, bounds.outHeight)
        while (side > 0 && side / (sample * 2) >= px * 2) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
}

/** [PULIDO-TALLER-3] Nombre corto para mostrar: sin « (editado)» ni extensión; si es un código largo de letras y números, «Imagen» con su fecha. El archivo conserva su nombre real. */
internal fun MainActivity.workImgShortName(im: Workshop.ImageDoc): String {
    var stem = im.name.substringBeforeLast('.', im.name)
    stem = stem.replace(" (editado)", "").trim()
    if (stem.length >= 16 && stem.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }) {
        val ms = if (im.ms < 100_000_000_000L) im.ms * 1000L else im.ms
        return "Imagen · " + android.text.format.DateFormat.format("d MMM, HH:mm", ms)
    }
    return stem.ifEmpty { im.name }
}

internal fun MainActivity.workImageMenu(im: Workshop.ImageDoc) {
    val bldIm = AlertDialog.Builder(this)   // [PULIDO-TALLER-6]
    val icIm = bldIm.context
    bldIm
        .setTitle(workImgShortName(im))   // [PULIDO-TALLER-3]
        .setItems(arrayOf<CharSequence>(
            CastvIcons.item(icIm, R.drawable.ic_tl_image, "Abrir"),
            CastvIcons.item(icIm, R.drawable.ic_mn_share, "Compartir"),
            CastvIcons.item(icIm, R.drawable.ic_mn_edit, "Cambiar nombre"),
            CastvIcons.item(icIm, R.drawable.ic_vp_delete, "Borrar"))) { _, which ->
            if (which == 2) { workImageRename(im); return@setItems }   // [TALLER-IMG-2]
            if (which == 3) { workImageDelete(im); return@setItems }   // [TALLER-IMG-3]
            if (which == 1) { workImagesShareClean(listOf(im)); return@setItems }   // [PRIVACIDAD-FOTOS-1]
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(im.uri, "image/*")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                startActivity(i)
            } catch (e: Exception) {
                toast("No hay una app para abrir la imagen")
            }
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

// ------------------------------------------- [TALLER-IMG-2] cambiar nombre y compartir varias imágenes

/** Cambia el nombre conservando « (editado)» y la extensión para que el Taller la siga reconociendo. */
internal fun MainActivity.workImageRename(im: Workshop.ImageDoc) {
    if (Build.VERSION.SDK_INT < 29) { toast("Cambiar el nombre necesita Android 10 o más"); return }
    val ext = im.name.substringAfterLast('.', "")
    val oldBase = im.name.substringBeforeLast(" (editado)", im.name.substringBeforeLast('.'))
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
        .setMessage("Se guardará como «nombre (editado)" + (if (ext.isNotEmpty()) "." + ext else "") + "».")
        .setView(box)
        .setPositiveButton("Cambiar") { _, _ ->
            var nb = et.text.toString().replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "_").replace(workReservedRe, "").trim()
            if (ext.isNotEmpty() && nb.endsWith("." + ext, ignoreCase = true)) nb = nb.dropLast(ext.length + 1)
            nb = nb.trim().trimEnd('.', ' ').take(100).trim()
            if (nb.isEmpty()) { toast("Escribe un nombre"); return@setPositiveButton }
            if (nb == oldBase) { toast("Es el mismo nombre"); return@setPositiveButton }
            val full = nb + " (editado)" + (if (ext.isNotEmpty()) "." + ext else "")
            thread {
                val err: String? = try {
                    val taken = contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID),
                        MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(full), null)?.use { c -> c.count > 0 } ?: false
                    if (taken) "Ya hay un archivo llamado «$full»" else {
                        val v = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, full) }
                        if (contentResolver.update(im.uri, v, null, null) <= 0) "No se pudo cambiar el nombre" else null
                    }
                } catch (e: SecurityException) {
                    "Android no deja cambiar el nombre de este archivo (no lo creó CASTV)"
                } catch (e: Exception) {
                    "No se pudo cambiar el nombre"
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (err != null) { toast(err); return@runOnUiThread }
                    toast("Nombre cambiado")
                    workLastScan = 0L
                    if (viewMode == MainActivity.ViewMode.WORKSHOP) showWorkshop()
                }
            }
        }
        .setNegativeButton("Cancelar", null)
        .create()
    dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    dlg.show()
    et.requestFocus()
}

/** [TALLER-IMG-3] Borra una imagen editada, con confirmación. Es definitivo (no va a la papelera). Solo archivos que creó CASTV. */
internal fun MainActivity.workImageDelete(im: Workshop.ImageDoc) {
    AlertDialog.Builder(this)
        .setTitle("Borrar imagen")   // [PULIDO-TALLER-6]
        .setMessage("«" + im.name + "» se borra del teléfono para siempre. La imagen original no se toca.")
        .setPositiveButton("Borrar") { _, _ ->
            thread {
                val err: String? = try {
                    if (contentResolver.delete(im.uri, null, null) > 0) null else "No se pudo borrar"
                } catch (e: SecurityException) {
                    "Android no deja borrar este archivo (no lo creó CASTV)"
                } catch (e: Exception) {
                    "No se pudo borrar"
                }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    toast(err ?: "Imagen borrada")
                    workLastScan = 0L
                    if (viewMode == MainActivity.ViewMode.WORKSHOP) showWorkshop()
                }
            }
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

/** Marca varias imágenes editadas y las envía juntas (máximo 50). No borra ni cambia nada. */
internal fun MainActivity.workImagesShareMany() {
    val list = workImages
    if (list.isEmpty()) { toast("Aún no hay imágenes editadas"); return }
    val names = Array<CharSequence>(list.size) { i -> workImgShortName(list[i]) }   // [PULIDO-TALLER-3]
    val on = BooleanArray(list.size)
    AlertDialog.Builder(this)
        .setTitle("Compartir imágenes")   // [PULIDO-TALLER-6]
        .setMultiChoiceItems(names, on) { _, i, checked -> on[i] = checked }
        .setPositiveButton("Compartir") { _, _ ->
            val picked = list.indices.filter { on[it] }.map { list[it] }
            if (picked.isEmpty()) { toast("No marcaste ninguna imagen"); return@setPositiveButton }
            if (picked.size > 50) { toast("Se pueden compartir hasta 50 a la vez"); return@setPositiveButton }
            workImagesShareClean(picked)   // [PRIVACIDAD-FOTOS-1]
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

// ------------------------------------------- [PRIVACIDAD-FOTOS-1] compartir una copia limpia

/** Comparte copias recodificadas (sin ubicación ni metadatos). Si una falla, no se comparte ningún original. */
internal fun MainActivity.workImagesShareClean(list: List<Workshop.ImageDoc>) {
    thread {
        val uris = ArrayList<Uri>()
        try {
            val root = java.io.File(cacheDir, "share/fotos")
            val old = System.currentTimeMillis() - 60L * 60 * 1000
            root.listFiles()?.forEach { if (it.lastModified() < old) it.deleteRecursively() }
            val batch = java.io.File(root, System.currentTimeMillis().toString())
            list.forEachIndexed { n, im ->
                val dir = java.io.File(batch, n.toString())
                dir.mkdirs()
                val out = workCleanCopy(im, dir)
                uris.add(androidx.core.content.FileProvider.getUriForFile(this, packageName + ".shareprovider", out))
            }
        } catch (e: Exception) {
            DebugLog.err("PRIVACIDAD-FOTOS copia limpia", e)
            uris.clear()
        } catch (e: OutOfMemoryError) {
            DebugLog.add("PRIVACIDAD-FOTOS: sin memoria para la copia limpia")
            uris.clear()
        }
        runOnUiThread {
            if (isFinishing) return@runOnUiThread
            if (uris.size != list.size) { toast("No se pudo preparar la copia sin metadatos"); return@runOnUiThread }
            val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                       else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            send.setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                startActivity(Intent.createChooser(send, "Compartir"))
            } catch (e: Exception) {
                toast("No se pudo compartir")
            }
        }
    }
}

/** Vuelve a codificar la imagen (ya girada según EXIF, lado mayor 4096 como máximo). PNG sigue siendo PNG. */
private fun MainActivity.workCleanCopy(im: Workshop.ImageDoc, dir: java.io.File): java.io.File {
    fun open() = contentResolver.openInputStream(im.uri) ?: throw java.io.IOException("No se pudo leer")
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    var bmp = open().use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
        ?: throw java.io.IOException("Imagen ilegible")
    val deg = if (Build.VERSION.SDK_INT < 24) 0 else open().use {
        when (android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
            6 -> 90
            3 -> 180
            8 -> 270
            else -> 0
        }
    }
    if (deg != 0) {
        val m = android.graphics.Matrix().apply { postRotate(deg.toFloat()) }
        bmp = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
    val png = bounds.outMimeType == "image/png"
    val out = java.io.File(dir, im.name.substringBeforeLast('.').replace('/', '_').take(80) + if (png) ".png" else ".jpg")
    val format = if (png) android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG
    out.outputStream().use { if (!bmp.compress(format, 95, it)) throw java.io.IOException("No se pudo guardar") }
    bmp.recycle()
    return out
}

// ------------------------------------------- [TALLER-LIMPIA-1] limpiar proyectos antiguos

/** Proyectos de más de 30 días: cuentan la fecha del proyecto y la de TODOS sus archivos; sin fecha no cuenta. */
internal fun MainActivity.workOld(): List<Workshop.Project> {
    val limit = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
    return workProjects.filter { p ->
        p.newest > 0 && workMs(p.newest) < limit &&
            p.parts.all { it.dateAdded > 0 && workMs(it.dateAdded) < limit }
    }
}

/** Lista sin nada marcado; el borrado pasa por `confirmDelete` (PIN, papelera y confirmación de siempre). */
internal fun MainActivity.workCleanPick() {
    val old = workOld().sortedBy { workMs(it.newest) }   // lo más antiguo primero
    if (old.isEmpty()) { toast("No hay proyectos de más de 30 días"); return }
    val chosen = LinkedHashSet<String>()
    val builder = AlertDialog.Builder(this)
    val ctx = builder.context
    val side = (16 * resources.displayMetrics.density).toInt()
    val summary = TextView(ctx).apply { text = "Nada marcado"; textSize = Tipo.SECUNDARIO }
    val rows = WorkCleanAdapter(this, old, chosen)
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
        .setTitle("Limpiar antiguos")   // [PULIDO-TALLER-6]
        .setView(box)
        .setPositiveButton("Borrar…", null)
        .setNegativeButton("Cancelar", null)
        .create()
    dlg.show()
    val ok = dlg.getButton(AlertDialog.BUTTON_POSITIVE)
    ok.isEnabled = false
    fun picked() = old.filter { it.key in chosen }
    list.setOnItemClickListener { _, _, pos, _ ->
        val key = old[pos].key
        if (!chosen.remove(key)) chosen.add(key)
        rows.notifyDataSetChanged()
        val sel = picked()
        ok.isEnabled = sel.isNotEmpty()
        summary.text = if (sel.isEmpty()) "Nada marcado" else
            "Marcado: " + countLabel(sel.size, "proyecto", "proyectos") + " · " +
            countLabel(sel.sumOf { it.parts.size }, "archivo", "archivos") + " · " +
            android.text.format.Formatter.formatShortFileSize(this, sel.sumOf { it.bytes })
    }
    ok.setOnClickListener {
        val files = picked().flatMap { it.parts }
        if (files.isNotEmpty()) {
            dlg.dismiss()
            confirmDelete(files)
        }
    }
}

/** [TALLER-MENU-3] Tarjeta de herramienta (icono en cuadro de acento, nombre y una línea): la usan el menú «Nuevo proyecto» y la pantalla vacía del Taller. */
internal fun MainActivity.workToolCard(ctx: android.content.Context, icon: Int, label: String, hint: String, onClick: () -> Unit): View {
    val dens = resources.displayMetrics.density
    fun dp(v: Int): Int = (v * dens).toInt()
    val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
    val textCol = ta.getColor(0, android.graphics.Color.WHITE)
    val subCol = ta.getColor(1, 0xFFAAAAAA.toInt())
    ta.recycle()
    val acc = accentColor()
    return android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        minimumHeight = dp(96)
        // [R14] relleno translúcido, como los chips: no se pone fondo sólido
        background = Tarjeta.pulsable(ctx)   // [TARJETA-1] receta única (antes relleno y borde fijos)
        isClickable = true
        isFocusable = true
        contentDescription = label + ". " + hint
        val badge = ImageView(ctx).apply {
            setImageResource(icon)
            setColorFilter(acc)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor((acc and 0x00FFFFFF) or 0x33000000)
                cornerRadius = dp(12).toFloat()
            }
        }
        addView(badge, android.widget.LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(TextView(ctx).apply {
            text = label
            textSize = Tipo.SECUNDARIO
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(textCol)
            setPadding(0, dp(8), 0, 0)
        })
        addView(TextView(ctx).apply {
            text = hint
            textSize = Tipo.METADATO
            setTextColor(subCol)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        setOnClickListener { onClick() }
    }
}

/** [TALLER-MENU-3] Pantalla vacía del Taller: seis herramientas a un toque y el aviso de dónde aparecerá lo que hagas. */
internal fun MainActivity.buildWorkQuick(ctx: android.content.Context): View {
    val dens = resources.displayMetrics.density
    fun dp(v: Int): Int = (v * dens).toInt()
    class Q(val icon: Int, val label: String, val hint: String, val act: () -> Unit)
    val tools = listOf(
        Q(R.drawable.ic_tl_cut, "Cortar", "Un tramo de audio o video") { workStart(1) },
        Q(R.drawable.ic_mas_link, "Unir", "Videos o audios en uno solo") { workStart(3) },
        Q(R.drawable.ic_tl_convert, "Convertidor", "MP3, M4A, WAV o MP4") { workConvertPick() },
        Q(R.drawable.ic_vp_mp3, "Video a MP3", "Saca solo el audio") { workStart(6) },
        Q(R.drawable.ic_tl_video, "Editor de video", "Recortar, texto, color y más") { workStart(8) },
        Q(R.drawable.ic_tl_image, "Editor de imágenes", "Ajustes, recorte y texto") { workImagePick() })
    val root = android.widget.LinearLayout(ctx).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(12), dp(10), dp(12), dp(16))
    }
    root.addView(TextView(ctx).apply {
        text = "EMPIEZA CON UNA HERRAMIENTA"
        textSize = Tipo.METADATO
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        letterSpacing = 0.1f
        setTextColor(accentColor())
        setPadding(dp(6), dp(4), dp(6), dp(6))
    })
    for (pair in tools.chunked(2)) {
        val row = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        for (q in pair) {
            row.addView(workToolCard(ctx, q.icon, q.label, q.hint) { q.act() },
                android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
        root.addView(row, android.widget.LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    root.addView(TextView(ctx).apply {
        text = "Lo que cortes, unas, reduzcas o dividas con CASTV aparecerá aquí.\nTodas las herramientas están en «＋ Nuevo proyecto»."
        textSize = Tipo.SECUNDARIO
        gravity = android.view.Gravity.CENTER
        setLineSpacing(0f, 1.15f)
        setTextColor(col(R.color.vlc_muted))
        setPadding(dp(12), dp(16), dp(12), 0)
    })
    return root
}

/** [IMG-4] [IMG-5] Abre el selector de archivos de Android para elegir una o varias fotos; el resultado llega a onActivityResult (reqImgTool). */
@Suppress("DEPRECATION")
internal fun MainActivity.workImagesPick(mode: Int) {
    imgToolMode = mode
    try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), reqImgTool)
    } catch (e: Exception) {
        toast("No se pudo abrir el selector de archivos")
    }
}
