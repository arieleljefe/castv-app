package com.castv.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.widget.Toast
import kotlin.concurrent.thread

/** [USB-1] Archivos de la memoria USB que la TV puede pedir: clave al azar, solo en memoria. */
object UsbShare {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Pair<Uri, String>>()
    fun add(uri: Uri, mime: String): String {
        val key = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        map[key] = uri to mime
        return key
    }
    fun get(key: String): Pair<Uri, String>? = map[key]
}

const val REQ_USB = 4741

private class Entrada(val id: String, val name: String, val mime: String) {
    val dir get() = mime == Document.MIME_TYPE_DIR
}

private fun MainActivity.usbAviso(t: String) = runOnUiThread { CastvToast.makeText(this, t, Toast.LENGTH_LONG).show() }

private fun usbPrefs(a: Activity) = a.getSharedPreferences("castv_usb", Activity.MODE_PRIVATE)

internal fun MainActivity.usbElegir() {
    try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_USB)
    } catch (e: Exception) { DebugLog.err("USB selector", e); usbAviso("Este teléfono no tiene selector de carpetas") }
}

internal fun MainActivity.usbElegido(tree: Uri, onTv: () -> Unit) {
    try { contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    catch (e: Exception) { DebugLog.err("USB permiso", e) }
    usbPrefs(this).edit().putString("tree", tree.toString()).apply()
    usbAbrir(onTv)
}

/** Abre la última memoria elegida; si no hay, pide elegirla. */
internal fun MainActivity.usbAbrir(onTv: () -> Unit) {
    val tree = usbPrefs(this).getString("tree", null)?.let { Uri.parse(it) }
    if (tree == null) { usbElegir(); return }
    val root = try { DocumentsContract.getTreeDocumentId(tree) } catch (e: Exception) { usbElegir(); return }
    usbCarpeta(tree, listOf(root), onTv)
}

private fun MainActivity.usbCarpeta(tree: Uri, path: List<String>, onTv: () -> Unit) {
    thread {
        val list = ArrayList<Entrada>()
        val ok = try {
            val kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, path.last())
            contentResolver.query(kids, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE),
                null, null, null)?.use { c ->
                while (c.moveToNext()) list.add(Entrada(c.getString(0), c.getString(1) ?: "?", c.getString(2) ?: ""))
                true
            } ?: false
        } catch (e: Exception) { DebugLog.err("USB leer", e); false }
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (!ok) { usbAviso("No puedo leer la memoria. Conéctala y elígela de nuevo"); usbElegir(); return@runOnUiThread }
            list.sortWith(compareBy<Entrada>({ !it.dir }, { it.name.lowercase() }))
            val back = if (path.size > 1) "⬅ Atrás" else "🔌 Elegir otra memoria o carpeta"
            val rows = listOf(back) + list.map { (if (it.dir) "📁 " else "") + it.name }
            Hojas.lista(this, "Memoria USB", rows.toTypedArray()) { i ->
                val e = list.getOrNull(i - 1)
                when {
                    e == null -> if (path.size > 1) usbCarpeta(tree, path.dropLast(1), onTv) else usbElegir()
                    e.dir -> usbCarpeta(tree, path + e.id, onTv)
                    else -> usbArchivo(tree, e, list, onTv)
                }
            }
        }
    }
}

private fun MainActivity.usbArchivo(tree: Uri, e: Entrada, list: List<Entrada>, onTv: () -> Unit) {
    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, e.id)
    Hojas.lista(this, e.name, arrayOf("📺 Enviar a la TV", "📱 Copiar al teléfono")) { w ->
        if (w == 1) { usbCopiar(uri, e); return@lista }
        if (TvController.tvIp == null) { usbAviso("Primero elige tu TV (Más › Elegir TV)"); return@lista }
        if (e.mime.startsWith("image/")) {
            // La foto elegida y las que le siguen en la carpeta
            val fotos = ArrayList(list.drop(list.indexOf(e)).filter { it.mime.startsWith("image/") }
                .map { DocumentsContract.buildDocumentUriUsingTree(tree, it.id) })
            stopCurrentPlayback()
            FotosTv.start(this, fotos)
        } else usbEnviar(uri, e, onTv)
    }
}

private fun MainActivity.usbEnviar(uri: Uri, e: Entrada, onTv: () -> Unit) {
    val music = e.mime.startsWith("audio/") || e.name.lowercase().endsWith(".mp3")
    val mime = MediaScanner.mimeFor(e.name, music)
    val ip = CastvNet.localIpAddress(TvController.tvIp)
    if (ip == null || ServerState.error != null) { usbAviso("Sin Wi-Fi o sin servidor: no se puede enviar"); return }
    stopCurrentPlayback()
    onTv()
    val url = "http://$ip:${MediaServer.port()}/usb/${UsbShare.add(uri, mime)}.${MediaScanner.extFor(e.name, music)}"
    thread {
        val ok = try { TvController.setUriAndPlay(url, e.name, mime, music) }
            catch (x: Exception) { DebugLog.err("USB enviar", x); false }
        if (ok) { linkOnTv = true; linkIsLive = false; linkDurSec = 0; linkTitleNow = e.name }
        usbAviso(if (ok) "📺 ${e.name}" else "La TV no aceptó ese archivo")
    }
}

private fun MainActivity.usbCopiar(uri: Uri, e: Entrada) {
    if (Build.VERSION.SDK_INT < 29) { usbAviso("Copiar necesita Android 10 o posterior"); return }
    usbAviso("Copiando ${e.name}…")
    thread {
        var out: Uri? = null
        try {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, e.name)
                put(MediaStore.Downloads.MIME_TYPE, e.mime.ifEmpty { "application/octet-stream" })
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CASTV USB")
            }
            out = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw java.io.IOException("sin destino")
            contentResolver.openInputStream(uri)!!.use { i -> contentResolver.openOutputStream(out!!)!!.use { o -> i.copyTo(o, 1 shl 16) } }
            usbAviso("✅ Copiado en Download/CASTV USB")
        } catch (x: Exception) {
            DebugLog.err("USB copiar", x)
            out?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) { } }
            usbAviso("No se pudo copiar")
        }
    }
}
