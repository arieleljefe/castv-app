package com.castv.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** [BIBLIO-ORDEN] Más › «Ordenar biblioteca». Sin internet y sin tocar los archivos. */

private class Sug(val item: MediaItem, val t: String, val a: String, val b: String, val cover: MediaItem?)

internal fun MainActivity.showBiblioOrden() {
    AlertDialog.Builder(this).setTitle("Ordenar biblioteca")
        .setItems(arrayOf("🎵 Completar datos de música", "📷 Agrupar fotos en eventos", "↩ Deshacer lo último de música")) { _, i ->
            when (i) {
                0 -> biblioMusica()
                1 -> biblioFotos()
                else -> biblioDeshacer()
            }
        }.show()
}

private fun MainActivity.biblioMusica() {
    toast("Revisando la música…")
    val app = applicationContext
    thread {
        val sugs = try { sugerir(app, MediaScanner.scanMusic(app).map { Store.applyTag(it) }) }
                   catch (e: Exception) { DebugLog.err("BIBLIO musica", e); null }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (sugs == null) toast("No se pudo leer la música")
            else if (sugs.isEmpty()) toast("No hay nada que completar con seguridad")
            else revisar(sugs.take(200), sugs.size)
        }
    }
}

private fun sugerir(ctx: Context, all: List<MediaItem>): List<Sug> {
    val carpetas = all.groupBy { it.folder }
    val portadas = all.filter { it.album.isNotBlank() && Thumbs.hasCustom(ctx, it) }
        .associateBy { it.album.lowercase() + "|" + it.artist.lowercase() }
    return all.mapNotNull { m ->
        val vecinos = carpetas[m.folder].orEmpty()
        val n = BiblioReglas.delNombre(m.name)
        var a = m.artist
        var b = m.album
        var t = ""
        if (a.isBlank()) {
            if (n != null) {
                a = n.first
                if (m.title.isBlank()) t = n.second
            } else {
                val top = vecinos.filter { it.artist.isNotBlank() }.groupingBy { it.artist }.eachCount().maxByOrNull { it.value }
                if (top != null && top.value >= 2 && top.value * 3 >= vecinos.size * 2) a = top.key
            }
        }
        // Android suele poner la carpeta genérica como álbum: eso también cuenta como vacío
        if ((b.isBlank() || b.equals("Download", true)) && vecinos.size >= 2) {
            val c = BiblioReglas.albumDeCarpeta(m.folder)
            if (c.isNotEmpty()) b = c
        }
        val cover = if (b.isBlank() || Thumbs.hasCustom(ctx, m)) null else portadas[b.lowercase() + "|" + a.lowercase()]
        if (a == m.artist && b == m.album && cover == null) null else Sug(m, t, a, b, cover)
    }
}

private fun MainActivity.revisar(sugs: List<Sug>, total: Int) {
    val marcas = BooleanArray(sugs.size) { true }
    val filas = sugs.map { s ->
        val d = listOfNotNull(
            s.a.takeIf { it != s.item.artist }?.let { "artista: $it" },
            s.b.takeIf { it != s.item.album }?.let { "álbum: $it" },
            s.cover?.let { "carátula del mismo álbum" }
        ).joinToString(" · ")
        "${s.item.name}\n→ $d"
    }.toTypedArray()
    val titulo = if (total > sugs.size) "Primeras ${sugs.size} de $total" else "Revisa (${sugs.size})"
    AlertDialog.Builder(this).setTitle(titulo)
        .setMultiChoiceItems(filas, marcas) { _, i, v -> marcas[i] = v }
        .setNegativeButton("Cancelar", null)
        .setPositiveButton("Aplicar") { _, _ -> aplicar(sugs.filterIndexed { i, _ -> marcas[i] }) }
        .show()
}

private fun MainActivity.aplicar(sel: List<Sug>) {
    if (sel.isEmpty()) return
    val app = applicationContext
    thread {
        val undo = JSONArray()
        for (s in sel) {
            val old = Store.tagOf(s.item)
            var puso = false
            val src = s.cover?.let { Thumbs.customFile(app, it) }
            if (src != null) puso = Thumbs.setCustom(app, s.item, Uri.fromFile(src))
            undo.put(JSONObject().put("u", s.item.uriString).put("t", old?.get(0) ?: "")
                .put("a", old?.get(1) ?: "").put("b", old?.get(2) ?: "").put("c", puso))
            val t = old?.get(0).orEmpty().ifEmpty { s.t }
            val a = if (s.a != s.item.artist) s.a else old?.get(1).orEmpty()
            val b = if (s.b != s.item.album) s.b else old?.get(2).orEmpty()
            Store.setTag(s.item, t, a, b)
            Thumbs.forget(s.item)
        }
        app.getSharedPreferences("castv_biblio", Context.MODE_PRIVATE).edit()
            .putString("undo_" + Store.activeProfile(), undo.toString()).apply()
        runOnUiThread {
            retagLive()
            toast("✅ ${sel.size} pistas ordenadas")
        }
    }
}

private fun MainActivity.biblioDeshacer() {
    val app = applicationContext
    val sp = app.getSharedPreferences("castv_biblio", Context.MODE_PRIVATE)
    val key = "undo_" + Store.activeProfile()
    val raw = sp.getString(key, null) ?: return toast("No hay nada que deshacer")
    thread {
        try {
            val porUri = MediaScanner.scanMusic(app).associateBy { it.uriString }
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val m = porUri[o.getString("u")] ?: continue
                Store.setTag(m, o.getString("t"), o.getString("a"), o.getString("b"))
                if (o.getBoolean("c")) Thumbs.customFile(app, m)?.delete()
                Thumbs.forget(m)
            }
            sp.edit().remove(key).apply()
            runOnUiThread {
                loadMedia(showingMusic, true)
                toast("Deshecho")
            }
        } catch (e: Exception) {
            DebugLog.err("BIBLIO deshacer", e)
            runOnUiThread { toast("No se pudo deshacer") }
        }
    }
}

private fun MainActivity.biblioFotos() {
    var launcher: androidx.activity.result.ActivityResultLauncher<Array<String>>? = null
    launcher = activityResultRegistry.register("biblio_fotos", ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        launcher?.unregister()
        if (uris.isNotEmpty()) agrupar(uris)
    }
    toast("Elige las fotos (puedes marcar muchas)")
    launcher.launch(arrayOf("image/*"))
}

@Suppress("DEPRECATION")
private fun fechaDe(ctx: Context, u: Uri): Long {
    try {
        val s = ctx.contentResolver.openInputStream(u)?.use {
            android.media.ExifInterface(it).getAttribute(android.media.ExifInterface.TAG_DATETIME)
        }
        if (s != null) SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(s)?.let { return it.time }
    } catch (e: Exception) { DebugLog.err("BIBLIO exif", e) }
    return try {
        ctx.contentResolver.query(u, arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else 0L } ?: 0L
    } catch (e: Exception) { 0L }
}

private fun MainActivity.agrupar(uris: List<Uri>) {
    toast("Agrupando ${uris.size} fotos…")
    val app = applicationContext
    thread {
        val fechas = uris.map { fechaDe(app, it) }
        val grupos = BiblioReglas.eventos(fechas)
        runOnUiThread { if (!isFinishing && !isDestroyed) listarEventos(uris, fechas, grupos) }
    }
}

private fun MainActivity.listarEventos(uris: List<Uri>, fechas: List<Long>, grupos: List<List<Int>>) {
    // Los nombres van en castv_lib (clave «evento|día»), así entran en el respaldo
    val sp = getSharedPreferences(Store.userFile(Store.activeProfile()), Context.MODE_PRIVATE)
    val f = SimpleDateFormat("d MMM yyyy", Locale("es"))
    val claves = grupos.map { g ->
        val ms = fechas[g.first()]
        if (ms > 0) "evento|" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(ms)) else null
    }
    val filas = grupos.mapIndexed { i, g ->
        val cuando = if (claves[i] == null) "Sin fecha" else f.format(Date(fechas[g.first()]))
        val nombre = claves[i]?.let { sp.getString(it, null) }
        (if (nombre == null) cuando else "$nombre · $cuando") + " (${g.size})"
    }.toTypedArray()
    AlertDialog.Builder(this).setTitle("${grupos.size} eventos")
        .setItems(filas) { _, i ->
            val clave = claves[i]
            val ops = if (clave == null) arrayOf("📺 Ver en la TV") else arrayOf("📺 Ver en la TV", "✏️ Nombrar evento")
            AlertDialog.Builder(this).setTitle(filas[i]).setItems(ops) { _, op ->
                if (op == 0) FotosTv.start(this, grupos[i].map { uris[it] })
                else if (clave != null) Hojas.input(this, "Nombre del evento", "Cumpleaños, viaje…", "Guardar") { txt ->
                    val n = txt.trim().take(60)
                    if (n.isEmpty()) sp.edit().remove(clave).apply() else sp.edit().putString(clave, n).apply()
                    listarEventos(uris, fechas, grupos)
                }
            }.show()
        }
        .setNegativeButton("Cerrar", null)
        .show()
}
