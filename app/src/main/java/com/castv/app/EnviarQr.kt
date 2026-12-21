package com.castv.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import fi.iki.elonen.NanoHTTPD
import java.io.File
import java.net.URLEncoder
import java.security.SecureRandom

/** [ENVIAR-QR-32] Mandar o recibir archivos con otro equipo de la Wi-Fi desde su navegador. Sin claves ni nombres en el log. */
object EnviarQr {
    class Item(val uri: Uri, val name: String, val size: Long)

    private const val TTL = 10L * 60_000L
    private const val MAX = 2L * 1024 * 1024 * 1024
    var token: String? = null
        private set
    var receive = false
        private set
    private var files: List<Item> = emptyList()
    private var owner = ""
    private var until = 0L
    @Volatile var received = 0
        private set

    @Synchronized
    fun open(recv: Boolean, list: List<Item>) {
        val b = ByteArray(12)
        SecureRandom().nextBytes(b)
        token = b.joinToString("") { "%02x".format(it) }
        receive = recv
        files = list
        owner = ""
        received = 0
        until = System.currentTimeMillis() + TTL
    }

    @Synchronized
    fun close() {
        token = null
        files = emptyList()
    }

    /** La clave queda ligada al primer equipo que entra y caduca a los 10 minutos sin uso. */
    @Synchronized
    private fun accept(tok: String, remote: String): Boolean {
        if (token == null || System.currentTimeMillis() > until) { close(); return false }
        if (tok != token || !QrAdd.isLocal(remote)) return false
        if (owner.isEmpty()) owner = remote
        if (owner != remote) return false
        until = System.currentTimeMillis() + TTL
        return true
    }

    private fun reply(status: NanoHTTPD.Response.Status, body: String): NanoHTTPD.Response {
        val r = NanoHTTPD.newFixedLengthResponse(status, "text/html; charset=utf-8", body)
        r.addHeader("Cache-Control", "no-store")
        r.addHeader("Referrer-Policy", "no-referrer")
        r.addHeader("Connection", "close")
        return r
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun serve(c: Context, s: NanoHTTPD.IHTTPSession): NanoHTTPD.Response {
        val no = reply(NanoHTTPD.Response.Status.NOT_FOUND, "No encontrado")
        val p = s.uri.removePrefix("/archivos/").split("/")
        if (!accept(p[0], s.headers["remote-addr"] ?: "")) return no
        val list = synchronized(this) { files }
        if (p.size == 1) return reply(NanoHTTPD.Response.Status.OK, page(p[0], list))
        if (!receive && p.size == 3 && p[1] == "f" && s.method == NanoHTTPD.Method.GET) {
            val item = list.getOrNull(p[2].toIntOrNull() ?: -1) ?: return no
            val input = try { c.contentResolver.openInputStream(item.uri) } catch (e: Exception) { null } ?: return no
            val mime = "application/octet-stream"
            val r = if (item.size >= 0) NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.OK, mime, input, item.size)
                else NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.OK, mime, input)
            val enc = URLEncoder.encode(item.name, "UTF-8").replace("+", "%20")
            r.addHeader("Content-Disposition", "attachment; filename*=UTF-8''$enc")
            return r
        }
        if (receive && p.size == 2 && p[1] == "up" && s.method == NanoHTTPD.Method.POST) {
            val len = s.headers["content-length"]?.toLongOrNull() ?: -1L
            val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            if (len < 0 || len > MAX || len > free - 50_000_000L) {
                return reply(NanoHTTPD.Response.Status.BAD_REQUEST, "Archivo demasiado grande o sin espacio")
            }
            val name = (s.parameters["n"]?.firstOrNull() ?: "archivo")
                .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), "_").trimStart('.').takeLast(120).ifEmpty { "archivo" }
            return if (save(c, name, s, len)) { received++; reply(NanoHTTPD.Response.Status.OK, "OK") }
                else reply(NanoHTTPD.Response.Status.INTERNAL_ERROR, "No se pudo guardar")
        }
        return no
    }

    private fun copy(s: NanoHTTPD.IHTTPSession, out: java.io.OutputStream, len: Long) {
        val buf = ByteArray(64 * 1024)
        var left = len
        while (left > 0) {
            val n = s.inputStream.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) throw java.io.IOException("subida cortada")
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun save(c: Context, name: String, s: NanoHTTPD.IHTTPSession, len: Long): Boolean {
        var uri: Uri? = null
        var file: File? = null
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues()
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/CASTV")
                v.put(MediaStore.MediaColumns.IS_PENDING, 1)
                val u = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                uri = u
                c.contentResolver.openOutputStream(u)!!.use { copy(s, it, len) }
                v.clear()
                v.put(MediaStore.MediaColumns.IS_PENDING, 0)
                c.contentResolver.update(u, v, null, null)
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CASTV")
                dir.mkdirs()
                var f = File(dir, name)
                if (f.exists()) f = File(dir, "${System.currentTimeMillis()}_$name")
                file = f
                f.outputStream().use { copy(s, it, len) }
            }
            true
        } catch (e: Exception) {
            uri?.let { c.contentResolver.delete(it, null, null) }
            file?.delete()
            false
        }
    }

    private fun page(tok: String, list: List<Item>): String {
        val body = if (receive) {
            "<h2>Enviar al teléfono</h2><input type=file id=f multiple><p id=m></p><script>" +
            "f.onchange=async()=>{let k=0;for(const x of f.files){m.textContent='Subiendo '+x.name+'…';" +
            "try{const r=await fetch('/archivos/$tok/up?n='+encodeURIComponent(x.name),{method:'POST',headers:{'Content-Type':'application/octet-stream'},body:x});" +
            "if(!r.ok){m.textContent=await r.text();return}k++}catch(e){m.textContent='Se cortó la subida';return}}" +
            "m.textContent='Listo: '+k+' archivo(s)'}</script>"
        } else {
            "<h2>Archivos</h2>" + list.mapIndexed { i, x -> "<p><a href='/archivos/$tok/f/$i'>⬇ ${esc(x.name)}</a></p>" }.joinToString("")
        }
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<body style='font-family:sans-serif;padding:16px;font-size:18px'>$body</body>"
    }
}

class EnviarQrActivity : Activity() {
    private val pick = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this)) { finish(); return }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
    }

    private fun render() {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        val pad = (20 * d).toInt()
        box.setPadding(pad, pad * 2, pad, pad)
        fun text(t: String) = box.addView(TextView(this).apply { text = t; textSize = 16f; gravity = Gravity.CENTER; setPadding(0, pad / 2, 0, pad / 2) })
        fun button(t: String, run: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { run() } })
        val tok = EnviarQr.token
        if (tok == null) {
            text("Enviar archivos por QR\nEl otro equipo solo necesita su navegador, en la misma Wi-Fi.")
            button("Mandar archivos") {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), pick)
            }
            button("Recibir archivos") { start(true, emptyList()) }
        } else {
            val ip = CastvNet.localIpAddress(TvController.tvIp)
            val addr = "http://$ip:${ServerPort.port}/archivos/$tok"
            text(if (EnviarQr.receive) "Escanea para mandar archivos a este teléfono (Descargas/CASTV)" else "Escanea para descargar los archivos")
            QrImage.make(addr, (240 * d).toInt())?.let { box.addView(ImageView(this).apply { setImageBitmap(it) }) }
            text(addr)
            text("La conexión no va cifrada: úsalo solo en una Wi-Fi de confianza. Vale para un solo equipo y caduca a los 10 minutos sin uso. Deja esta pantalla abierta.")
            if (EnviarQr.receive) button("Recibidos: ${EnviarQr.received} (actualizar)") { render() }
            button("Terminar") { EnviarQr.close(); render() }
        }
        setContentView(ScrollView(this).apply { addView(box) })
    }

    private fun start(recv: Boolean, list: List<EnviarQr.Item>) {
        if (CastvNet.localIpAddress(TvController.tvIp) == null || ServerState.error != null) {
            CastvToast.makeText(this, "Sin Wi-Fi o sin servidor", Toast.LENGTH_LONG).show()
            return
        }
        EnviarQr.open(recv, list)
        render()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pick || resultCode != RESULT_OK || data == null) return
        val clip = data.clipData
        val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data.data)
        val items = uris.map { u ->
            var name = "archivo"
            var size = -1L
            contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0) ?: name
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
            EnviarQr.Item(u, name, size)
        }
        if (items.isNotEmpty()) start(false, items)
    }

    override fun onDestroy() {
        if (isFinishing) EnviarQr.close()
        super.onDestroy()
    }
}
