package com.castv.app

import android.app.Activity
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlin.concurrent.thread

/**
 * [REC-3] «Mis grabaciones»: la lista de lo que grabó [LiveRecorder] (archivos «Canal (grabación fecha).ts» en Descargas)
 * con duración, peso y fecha, y por cada una: Ver, Convertir a MP4 ([RecConvert]), Compartir, Cambiar nombre y Borrar.
 * Se busca en la MediaStore por el nombre; solo Android 10 o más (donde CASTV puede renombrar y borrar lo suyo).
 * La duración la anota LiveRecorder al terminar, en preferencias propias `castv_rec` (no va al respaldo: los enlaces
 * de archivo solo valen en este teléfono).
 */
object Recordings {
    class Rec(val uri: Uri, val name: String, val bytes: Long, val ms: Long)

    private val nameRe = Regex("^(.*) \\(grabación (.*)\\)\\.(ts|mp3|aac|ogg)$")
    private val reserved = Regex("[\\\\/:*?\"<>|\\r\\n]+")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv_rec", Context.MODE_PRIVATE)

    /** Lo llama LiveRecorder al guardar: duración grabada en segundos de ese archivo. */
    fun noteDuration(ctx: Context, uri: Uri?, sec: Long) {
        if (uri == null || sec <= 0L) return
        RecUpload.alTerminarGrabacion(ctx, uri)   // [REC-PC-1] la sube sola si Ariel eligió un destino
        try { prefs(ctx).edit().putLong("d|" + ContentUris.parseId(uri), sec).apply() } catch (e: Exception) { }   // [REC-3] por número: Descargas y Archivos dan enlaces distintos al mismo archivo
    }

    private fun duration(ctx: Context, uri: Uri): Long = try { prefs(ctx).getLong("d|" + ContentUris.parseId(uri), 0L) } catch (e: Exception) { 0L }

    /** Las grabaciones del teléfono, las más nuevas primero (máx. 200). Llamar fuera del hilo principal. */
    fun list(ctx: Context): List<Rec> {
        val out = ArrayList<Rec>()
        if (Build.VERSION.SDK_INT < 29) return out
        try {
            val files = MediaStore.Files.getContentUri("external")
            val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED)
            ctx.contentResolver.query(files, cols,
                MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",   // [RADIOGRAB-21] la extensión la filtra nameRe
                arrayOf("%(grabación %"), MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                while (c.moveToNext() && out.size < 200) {
                    val n = c.getString(1) ?: continue
                    if (!nameRe.matches(n)) continue
                    out.add(Rec(ContentUris.withAppendedId(files, c.getLong(0)), n, c.getLong(2), c.getLong(3) * 1000L))
                }
            }
        } catch (e: Exception) { DebugLog.add("GRABACIONES: no se pudo leer la lista (" + e.javaClass.simpleName + ")") }
        return out
    }

    private fun title(n: String): String = nameRe.find(n)?.groupValues?.get(1) ?: n

    private fun stamp(n: String): String = nameRe.find(n)?.groupValues?.get(2)?.replace('.', ':') ?: ""

    private fun ext(n: String): String = n.substringAfterLast('.').lowercase(java.util.Locale.ROOT)

    private fun mime(n: String): String = when (ext(n)) {
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        else -> "video/mp2t"
    }

    private fun size(b: Long): String = String.format(java.util.Locale.forLanguageTag("es"),
        if (b >= 1_000_000_000L) "%.1f GB" else "%.0f MB", if (b >= 1_000_000_000L) b / 1_000_000_000.0 else b / 1_000_000.0)

    private fun clock(sec: Long): String =
        if (sec >= 3600) String.format(java.util.Locale.ROOT, "%d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60)
        else String.format(java.util.Locale.ROOT, "%d:%02d", sec / 60, sec % 60)

    /** Abre la lista. */
    fun show(act: Activity) {
        RecUpload.reintentar(act)   // [REC-PC-1] las que quedaron en espera por falta de red
        if (act.isFinishing || act.isDestroyed) return
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(act.applicationContext, "Mis grabaciones necesita Android 10 o más", Toast.LENGTH_LONG).show()
            return
        }
        val app = act.applicationContext
        thread {
            val l = list(app)
            act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) build(act, l) }
        }
    }

    private fun build(act: Activity, recs: List<Rec>) {
        val app = act.applicationContext
        val builder = AlertDialog.Builder(act)
        val ctx = builder.context
        val ta = ctx.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary, android.R.attr.textColorSecondary))
        val primary = ta.getColor(0, android.graphics.Color.WHITE)
        val secondary = ta.getColor(1, android.graphics.Color.GRAY)
        ta.recycle()
        val accent = Themes.accentNow(act)
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val recording = LiveRecorder.running
        val pend = RecSchedule.pending(app).size   // [REC-5]
        if (pend > 0) builder.setNeutralButton("Programadas ($pend)") { _, _ -> showScheduled(act) }
        // filas: 0 = aviso (grabando o lista vacía), 1 = grabación
        val rows = ArrayList<Rec?>()
        if (recording || recs.isEmpty()) rows.add(null)
        rows.addAll(recs)
        val dlg = builder
            .setTitle(if (recs.isEmpty()) "Mis grabaciones" else "Mis grabaciones (${recs.size})")
            .setAdapter(object : BaseAdapter() {
                override fun getCount(): Int = rows.size
                override fun getItem(position: Int): Any = rows[position] ?: ""
                override fun getItemId(position: Int): Long = position.toLong()
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val r = rows[position]
                    val row = LinearLayout(ctx)
                    row.orientation = LinearLayout.HORIZONTAL
                    row.gravity = Gravity.CENTER_VERTICAL
                    row.setPadding(dp(20), dp(12), dp(20), dp(12))
                    val icon = ImageView(ctx)
                    icon.setImageResource(if (r == null && recording) R.drawable.ic_ch_stop else R.drawable.ic_ch_rec)
                    icon.setColorFilter(if (r == null && !recording) secondary else accent)
                    row.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(14) })
                    val col = LinearLayout(ctx)
                    col.orientation = LinearLayout.VERTICAL
                    val t = TextView(ctx)
                    t.textSize = Tipo.FILA
                    t.setTextColor(primary)
                    t.maxLines = 1
                    t.ellipsize = TextUtils.TruncateAt.END
                    val s = TextView(ctx)
                    s.textSize = Tipo.METADATO
                    s.setTextColor(secondary)
                    if (r == null) {
                        if (recording) {
                            t.text = "Grabando «${LiveRecorder.name}»"
                            s.text = "Toca aquí para parar y guardar"
                        } else {
                            t.text = "Aún no hay grabaciones"
                            s.text = "Mantén pulsado un canal o una radio para grabar"
                        }
                    } else {
                        t.text = title(r.name)
                        val d = duration(app, r.uri)
                        s.text = (if (d > 0L) clock(d) + " · " else "") + size(r.bytes) + " · " + stamp(r.name)
                    }
                    col.addView(t)
                    col.addView(s)
                    row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    return row
                }
            }) { _, which ->
                val r = rows.getOrNull(which)
                if (r != null) {
                    actions(act, r)
                } else if (recording) {
                    LiveRecorder.stop()
                    Toast.makeText(app, "Parando y guardando…", Toast.LENGTH_SHORT).show()
                } else {
                    dlgNothing()
                }
            }
            .setNegativeButton("Cerrar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)   // [PULIDO-DIALOGOS-1]
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(accent)
    }

    private fun dlgNothing() { }

    /** [REC-5] Cuándo graba una programada: «hoy 21:30», «mañana 08:00» o «03/12 21:30». */
    private fun whenLabel(at: Long): String {
        val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(at))
        val c = java.util.Calendar.getInstance()
        val d0 = c.get(java.util.Calendar.DAY_OF_YEAR) + c.get(java.util.Calendar.YEAR) * 400
        c.timeInMillis = at
        val d1 = c.get(java.util.Calendar.DAY_OF_YEAR) + c.get(java.util.Calendar.YEAR) * 400
        return when (d1 - d0) {
            0 -> "hoy $hm"
            1 -> "mañana $hm"
            else -> java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ROOT).format(java.util.Date(at))
        }
    }

    /** [REC-5] «Grabaciones programadas»: todas las pendientes (canal, hora y duración); tocar una ofrece repetirla [REC-REPETIR-1] o quitarla. */
    fun showScheduled(act: Activity) {
        if (act.isFinishing || act.isDestroyed) return
        val l = RecSchedule.pending(act.applicationContext)
        if (l.isEmpty()) {
            Toast.makeText(act.applicationContext, "No hay grabaciones programadas", Toast.LENGTH_SHORT).show()
            return
        }
        val b = AlertDialog.Builder(act)
        val ic = b.context
        val labels = Array<CharSequence>(l.size) { i ->
            val x = l[i]
            val dur = if (x.minutes >= 60 && x.minutes % 60 == 0) (x.minutes / 60).toString() + " h" else x.minutes.toString() + " min"
            val rep = if (x.repeat != RecSchedule.REP_NONE) " · 🔁 " + RecSchedule.repeatLabel(x.repeat) else if (x.word.isNotEmpty()) " · ⏰ " + x.word else ""   // [REC-REPETIR-1] [GRABA-PALABRAS-1]
            CastvIcons.item(ic, R.drawable.ic_ch_rec, x.name + " · " + whenLabel(x.at) + " · " + dur + rep)
        }
        val dlg = b.setTitle("Grabaciones programadas (" + l.size + ")")
            .setItems(labels) { _, which ->
                val x = l.getOrNull(which) ?: return@setItems
                scheduledActions(act, x)
            }
            .setNegativeButton("Cerrar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Themes.accentNow(act))
    }

    /** [REC-REPETIR-1] Qué hacer con una grabación programada: repetirla o quitarla. */
    private fun scheduledActions(act: Activity, x: RecSchedule.Item) {
        AlertDialog.Builder(act)
            .setTitle(x.name)
            .setItems(arrayOf<CharSequence>("🔁 Repetir…", "🗑 Quitar")) { _, which ->
                if (which == 0) chooseRepeat(act, x) else confirmRemove(act, x)
            }
            .setNegativeButton("Cancelar") { _, _ -> showScheduled(act) }
            .create().also { d -> d.show(); tint(act, d) }   // [DIALOGOS-3]
    }

    private fun confirmRemove(act: Activity, x: RecSchedule.Item) {
        val again = if (x.repeat != RecSchedule.REP_NONE) " (y sus repeticiones)" else ""
        AlertDialog.Builder(act)
            .setTitle("Quitar esta grabación")
            .setMessage("«" + x.name + "» ya no se grabará " + whenLabel(x.at) + again + ".")
            .setPositiveButton("Quitar") { _, _ ->
                RecSchedule.cancel(act.applicationContext, x.id)
                Toast.makeText(act.applicationContext, "Grabación programada quitada", Toast.LENGTH_SHORT).show()
                showScheduled(act)
            }
            .setNegativeButton("Cancelar", null)
            .create().also { d -> d.show(); tint(act, d) }   // [DIALOGOS-3]
    }

    /** [REC-REPETIR-1] Elegir cada cuánto se repite (misma hora, mismo canal y misma duración). */
    private fun chooseRepeat(act: Activity, x: RecSchedule.Item) {
        val day = java.text.SimpleDateFormat("EEEE", java.util.Locale.forLanguageTag("es")).format(java.util.Date(x.at))
        val names = arrayOf<CharSequence>("No repetir", "Todos los días", "De lunes a viernes", "Cada semana ($day)")
        val values = intArrayOf(RecSchedule.REP_NONE, RecSchedule.REP_DAILY, RecSchedule.REP_WEEKDAYS, RecSchedule.REP_WEEKLY)
        var sel = values.indexOf(x.repeat).coerceAtLeast(0)
        AlertDialog.Builder(act)
            .setTitle("Repetir «" + x.name + "»")
            .setSingleChoiceItems(names, sel) { _, w -> sel = w }
            .setPositiveButton("Guardar") { _, _ ->
                RecSchedule.setRepeat(act.applicationContext, x.id, values[sel])
                val msg = if (values[sel] == RecSchedule.REP_NONE) "Ya no se repite"
                    else "Se grabará " + RecSchedule.repeatLabel(values[sel])
                Toast.makeText(act.applicationContext, msg, Toast.LENGTH_SHORT).show()
                showScheduled(act)
            }
            .setNegativeButton("Cancelar") { _, _ -> showScheduled(act) }
            .create().also { d -> d.show(); tint(act, d) }   // [DIALOGOS-3]
    }

    /** [DIALOGOS-3] Botones del diálogo con el color de acento. */
    private fun tint(act: Activity, d: AlertDialog) {
        val a = Themes.accentNow(act)
        d.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(a)
        d.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(a)
        d.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(a)
    }

    private fun actions(act: Activity, r: Rec) {
        val b = AlertDialog.Builder(act)
        val ic = b.context
        val items = arrayListOf<CharSequence>(
            CastvIcons.item(ic, R.drawable.ic_tl_video, if (ext(r.name) == "ts") "Ver" else "Escuchar"),
            CastvIcons.item(ic, R.drawable.ic_tl_convert, "Convertir a MP4"),
            CastvIcons.item(ic, R.drawable.ic_mn_share, "Compartir"),
            CastvIcons.item(ic, R.drawable.ic_mn_edit, "Cambiar nombre"),
            CastvIcons.item(ic, R.drawable.ic_vp_delete, "Borrar"))
        val codes = arrayListOf(0, 1, 2, 3, 4)
        if (ext(r.name) != "ts") { items.removeAt(1); codes.removeAt(1) }   // [RADIOGRAB-21] el audio no se convierte a MP4
        b.setTitle(title(r.name))
            .setItems(items.toTypedArray()) { _, pos ->
                val which = codes[pos]
                when (which) {
                    0, 2 -> {
                        val i = if (which == 0) Intent(Intent.ACTION_VIEW).setDataAndType(r.uri, mime(r.name))
                                else Intent(Intent.ACTION_SEND).setType(mime(r.name)).putExtra(Intent.EXTRA_STREAM, r.uri)
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        try { act.startActivity(if (which == 0) i else Intent.createChooser(i, "Compartir")) }
                        catch (e: Exception) {
                            Toast.makeText(act, if (which != 0) "No se pudo compartir" else if (ext(r.name) == "ts") "No hay una app que abra .ts: conviértela a MP4" else "No hay una app que abra este audio", Toast.LENGTH_LONG).show()
                        }
                    }
                    1 -> RecConvert.show(act, r.uri, r.name)
                    3 -> rename(act, r)
                    4 -> delete(act, r)
                }
            }
            .setNegativeButton("Cancelar", null)
            .create().also { d -> d.show(); tint(act, d) }   // [DIALOGOS-3]
    }

    private fun rename(act: Activity, r: Rec) {
        val m = nameRe.find(r.name) ?: return
        val oldBase = m.groupValues[1]
        val st = m.groupValues[2]
        val e = m.groupValues[3]
        val builder = AlertDialog.Builder(act)
        val ctx = builder.context
        val side = (20 * act.resources.displayMetrics.density).toInt()
        val et = EditText(ctx)
        et.setText(oldBase)
        et.setSingleLine(true)
        et.hint = "Nombre"
        et.setSelection(et.text.length)
        val box = LinearLayout(ctx)
        box.setPadding(side, side / 2, side, 0)
        box.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val dlg = builder
            .setTitle("Cambiar el nombre")
            .setMessage("Se guardará como «nombre (grabación $st).$e».")
            .setView(box)
            .setPositiveButton("Cambiar") { _, _ ->
                val nb = et.text.toString().replace(reserved, "_").trim().trimEnd('.', ' ').take(100).trim()
                if (nb.isEmpty()) { Toast.makeText(act, "Escribe un nombre", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                if (nb == oldBase) { Toast.makeText(act, "Es el mismo nombre", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val full = "$nb (grabación $st).$e"
                thread {
                    val err: String? = try {
                        val taken = act.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(MediaStore.MediaColumns._ID),
                            MediaStore.MediaColumns.DISPLAY_NAME + "=?", arrayOf(full), null)?.use { c -> c.count > 0 } ?: false
                        if (taken) "Ya hay un archivo llamado «$full»" else {
                            val v = ContentValues()
                            v.put(MediaStore.MediaColumns.DISPLAY_NAME, full)
                            if (act.contentResolver.update(r.uri, v, null, null) <= 0) "No se pudo cambiar el nombre" else null
                        }
                    } catch (e: SecurityException) {
                        "Android no deja cambiar el nombre de este archivo (no lo creó CASTV)"
                    } catch (e: Exception) {
                        "No se pudo cambiar el nombre"
                    }
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                        Toast.makeText(act, err ?: "Nombre cambiado", Toast.LENGTH_SHORT).show()
                        show(act)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
        tint(act, dlg)   // [DIALOGOS-3]
        et.requestFocus()
    }

    private fun delete(act: Activity, r: Rec) {
        AlertDialog.Builder(act)
            .setTitle("Borrar grabación")
            .setMessage("«" + title(r.name) + "» (" + size(r.bytes) + ") se borra del teléfono para siempre.")
            .setPositiveButton("Borrar") { _, _ ->
                thread {
                    val err: String? = try {
                        if (act.contentResolver.delete(r.uri, null, null) > 0) null else "No se pudo borrar"
                    } catch (e: SecurityException) {
                        "Android no deja borrar este archivo (no lo creó CASTV)"
                    } catch (e: Exception) {
                        "No se pudo borrar"
                    }
                    act.runOnUiThread {
                        if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                        Toast.makeText(act, err ?: "Grabación borrada", Toast.LENGTH_SHORT).show()
                        show(act)
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .create().also { d -> d.show(); tint(act, d) }   // [DIALOGOS-3]
    }
}
