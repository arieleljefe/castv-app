package com.castv.app

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/**
 * [FTP-3] Más › «Mis equipos»: tarjetas de celulares y PC con servidor FTP. Explorar, bajar (a Download/CASTV) y subir.
 * Las claves se guardan cifradas ([CamVault]) en `castv_devices`, que no entra en el respaldo de CASTV.
 * [SMB-1] Un equipo puede ser una PC con carpetas compartidas de Windows (SMB 2/3): se explora igual que por FTP ([RemoteFs]).
 * [WOL-1] Mantener pulsada una tarjeta › «Encender (Wake-on-LAN)»: manda el paquete mágico a la MAC guardada del equipo.
 */
class DevicesActivity : CastvActivity() {

    private class Equipo(var name: String, var host: String, var port: Int, var user: String, var pass: String, var mac: String = "", var tipo: String = "ftp")

    private lateinit var list: LinearLayout
    private lateinit var barra: LinearLayout
    private lateinit var estado: TextView
    private var actual: Equipo? = null     // null = viendo las tarjetas
    private var ruta = "/"
    private var turno = 0                  // descarta respuestas de una carpeta que ya no se mira
    @Volatile private var enCurso: RemoteFs? = null

    private val elegir = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) subir(uri) }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun aviso(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        Themes.apply(this)
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Themes.color(this, R.attr.castvRootBg))
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        root.addView(DevUi.header(this, "Mis equipos", "Tus celulares y PC por FTP"))
        estado = texto("", 13f, true)
        estado.setPadding(dp(16), dp(2), dp(16), dp(4))
        root.addView(estado)
        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(4), dp(12), dp(8))
        val scroll = ScrollView(this)
        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        barra = LinearLayout(this)
        barra.orientation = LinearLayout.VERTICAL
        barra.setPadding(dp(12), dp(4), dp(12), dp(8))
        root.addView(barra)
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val e = actual
                if (e == null) finish()
                else if (ruta == "/") tarjetas()
                else abrir(e, ruta.substringBeforeLast('/').ifEmpty { "/" })
            }
        })
        tarjetas()
    }

    override fun onDestroy() {
        turno++
        enCurso?.close()
        super.onDestroy()
    }

    private fun texto(s: String, size: Float, muted: Boolean): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(ContextCompat.getColor(this, if (muted) R.color.vlc_muted else R.color.vlc_text))
        return t
    }

    private fun boton(donde: LinearLayout, s: String, accion: () -> Unit) {
        val b = Button(this)
        b.text = s
        DevUi.pill(b)
        b.setOnClickListener { accion() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(6)
        donde.addView(b, lp)
    }

    private fun tarjeta(titulo: String, detalle: String, alTocar: () -> Unit, alMantener: (() -> Unit)?): TextView {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = DevUi.card(this)
        box.setPadding(dp(14), dp(10), dp(14), dp(10))
        box.minimumHeight = dp(56)
        box.addView(texto(titulo, 16f, false))
        val sub = texto(detalle, 12f, true)
        box.addView(sub)
        box.setOnClickListener { alTocar() }
        if (alMantener != null) box.setOnLongClickListener { alMantener(); true }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)
        list.addView(box, lp)
        return sub
    }

    // ------------------------------------------------------------------ equipos guardados

    private fun prefs() = getSharedPreferences("castv_devices", Context.MODE_PRIVATE)

    private fun leer(): MutableList<Equipo> {
        val out = ArrayList<Equipo>()
        try {
            val a = JSONArray(prefs().getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Equipo(o.optString("name"), o.optString("host"), o.optInt("port", 2121), o.optString("user"), o.optString("pass"), o.optString("mac"), o.optString("tipo", "ftp")))
            }
        } catch (e: Exception) { DebugLog.err("EQUIPOS leer", e) }
        return out
    }

    private fun guardar(l: List<Equipo>) {
        val a = JSONArray()
        for (e in l) a.put(JSONObject().put("name", e.name).put("host", e.host).put("port", e.port).put("user", e.user).put("pass", e.pass).put("mac", e.mac).put("tipo", e.tipo))
        prefs().edit().putString("list", a.toString()).apply()
    }

    private fun tarjetas() {
        actual = null
        val mio = ++turno
        list.removeAllViews()
        barra.removeAllViews()
        val equipos = leer()
        estado.text = if (equipos.isEmpty()) "Añade un equipo. En otro celular: Más › Compartir con PC › Encender."
        else "Toca para entrar. Mantén pulsado para encender, editar o quitar."
        equipos.forEachIndexed { i, e ->
            val dir = (if (e.tipo == "smb") "Windows · " else "") + e.host + ":" + e.port
            val sub = tarjeta(e.name, "$dir · comprobando…", { abrir(e, "/") }, { opciones(i) })
            Thread {
                val ok = try {
                    Socket().use { s -> s.connect(InetSocketAddress(e.host, e.port), 1500) }
                    true
                } catch (x: Exception) { false }
                runOnUiThread { if (mio == turno) sub.text = dir + (if (ok) " · 🟢 disponible" else " · ⚪ no contesta") }
            }.start()
        }
        boton(barra, "＋ Añadir equipo") { editar(-1) }
    }

    private fun opciones(i: Int) {
        val e = leer().getOrNull(i) ?: return
        AlertDialog.Builder(this)
            .setTitle(e.name)
            .setItems(arrayOf("Encender (Wake-on-LAN)", "Editar", "Quitar")) { _, w ->
                if (w == 0) encender(e)
                else if (w == 1) editar(i)
                else {
                    val l = leer()
                    if (i in l.indices) l.removeAt(i)
                    guardar(l)
                    tarjetas()
                }
            }
            .show()
    }

    private fun editar(i: Int) {
        val l = leer()
        val e = l.getOrNull(i)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        fun campo(hint: String, valor: String, tipo: Int): EditText {
            val c = EditText(this)
            c.hint = hint
            c.inputType = tipo
            c.setText(valor)
            box.addView(c)
            return c
        }
        val plano = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        val nombre = campo("Nombre (Mi PC)", e?.name ?: "", InputType.TYPE_CLASS_TEXT)
        val host = campo("IP (192.168.1.20)", e?.host ?: "", plano)
        val puerto = campo("Puerto", (e?.port ?: 2121).toString(), InputType.TYPE_CLASS_NUMBER)
        val usuario = campo("Usuario", e?.user ?: "castv", plano)
        val clave = campo("Clave", if (e == null) "" else CamVault.open(e.pass),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val mac = campo("MAC para encenderlo (opcional, AA:BB:CC:DD:EE:FF)", e?.mac ?: "", plano)
        val smb = CheckBox(this)
        smb.text = "Carpeta compartida de Windows (SMB, puerto 445)"
        smb.isChecked = e?.tipo == "smb"
        smb.setOnCheckedChangeListener { _, on ->
            val cur = puerto.text.toString()
            if (on && cur == "2121") puerto.setText("445") else if (!on && cur == "445") puerto.setText("2121")
        }
        box.addView(smb)
        val scroll = ScrollView(this)
        scroll.addView(box)
        AlertDialog.Builder(this)
            .setTitle(if (e == null) "Añadir equipo" else "Editar equipo")
            .setView(scroll)
            .setPositiveButton("Guardar") { _, _ ->
                val h = host.text.toString().trim().removePrefix("ftp://").substringBefore('/').substringBefore(':')
                val p = puerto.text.toString().toIntOrNull() ?: 0
                val sellada = CamVault.seal(clave.text.toString())
                val m = if (mac.text.isBlank()) WakeOnLan.fromArp(h) else WakeOnLan.format(mac.text.toString())
                if (h.isEmpty() || p !in 1..65535) aviso("Revisa la IP y el puerto")
                else if (mac.text.isNotBlank() && m.isEmpty()) aviso("La MAC no es válida: son 12 letras y números, como AA:BB:CC:DD:EE:FF")
                else {
                    if (sellada == null) aviso("No se pudo cifrar la clave; no se guardó")
                    val nuevo = Equipo(nombre.text.toString().trim().ifEmpty { h }, h, p, usuario.text.toString().trim(), sellada ?: "", m, if (smb.isChecked) "smb" else "ftp")
                    if (i in l.indices) l[i] = nuevo else l.add(nuevo)
                    guardar(l)
                    tarjetas()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------------------------ encender (WOL-1)

    private fun encender(e: Equipo) {
        val mac = WakeOnLan.parse(e.mac)
        if (mac == null) {
            aviso("Falta la MAC de " + e.name + ". Mantén pulsada la tarjeta › Editar y escríbela.")
            return
        }
        aviso("Enviando la señal de encendido…")
        Thread {
            val ok = try { WakeOnLan.send(e.host, mac) } catch (x: Exception) { DebugLog.err("WOL-1 enviar", x); false }
            runOnUiThread {
                if (!isDestroyed) aviso(if (ok) "Señal enviada a " + e.name + ". Si no enciende en un minuto, activa Wake-on-LAN en su BIOS y en la tarjeta de red."
                    else "No se pudo enviar la señal. ¿Estás conectado al Wi-Fi?")
            }
        }.start()
    }

    // ------------------------------------------------------------------ explorar

    private fun unir(base: String, name: String) = if (base.endsWith("/")) base + name else "$base/$name"

    private fun conectar(e: Equipo): RemoteFs {
        if (e.tipo == "smb") {
            val s = SmbClient(e.host)
            s.connect(e.user, CamVault.open(e.pass))
            return s
        }
        val c = FtpClient(e.host, e.port)
        try {
            c.connect(e.user, CamVault.open(e.pass))
        } catch (x: Exception) {
            c.close()
            throw x
        }
        return c
    }

    private fun abrir(e: Equipo, path: String) {
        actual = e
        ruta = path
        val mio = ++turno
        list.removeAllViews()
        barra.removeAllViews()
        estado.text = e.name + " · " + path + " · cargando…"
        Thread {
            try {
                val files = conectar(e).use { it.list(path) }
                runOnUiThread { if (mio == turno && !isDestroyed) mostrar(e, path, files) }
            } catch (x: Exception) {
                DebugLog.err("EQUIPOS listar", x)
                runOnUiThread {
                    if (mio != turno || isDestroyed) return@runOnUiThread
                    if (x is FtpClient.BadLogin) pedirClave(e, path)
                    else {
                        estado.text = "No se pudo abrir. ¿Está encendido su servidor y en el mismo Wi-Fi?"
                        boton(barra, "Reintentar") { abrir(e, path) }
                        if (e.mac.isNotEmpty()) boton(barra, "Encender el equipo") { encender(e) }
                        boton(barra, "Volver a mis equipos") { tarjetas() }
                    }
                }
            }
        }.start()
    }

    /** CASTV cambia la clave en cada encendido: se pide la nueva y se guarda. */
    private fun pedirClave(e: Equipo, path: String) {
        val campo = EditText(this)
        campo.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        AlertDialog.Builder(this)
            .setTitle("Clave de " + e.name)
            .setMessage(if (e.tipo == "smb") "Usuario o clave de Windows incorrectos. Escribe la clave de nuevo."
                else "La clave no sirve. Escribe la que muestra el otro equipo ahora.")
            .setView(campo)
            .setPositiveButton("Entrar") { _, _ ->
                val l = leer()
                val i = l.indexOfFirst { it.host == e.host && it.port == e.port && it.name == e.name }
                val sellada = CamVault.seal(campo.text.toString())
                if (i >= 0 && sellada != null) {
                    l[i].pass = sellada
                    guardar(l)
                    abrir(l[i], path)
                } else tarjetas()
            }
            .setNegativeButton("Cancelar") { _, _ -> tarjetas() }
            .setOnCancelListener { tarjetas() }
            .show()
    }

    private fun peso(b: Long): String = android.text.format.Formatter.formatShortFileSize(this, b)

    private fun mostrar(e: Equipo, path: String, files: List<FtpClient.Entry>) {
        list.removeAllViews()
        barra.removeAllViews()
        estado.text = e.name + " · " + path + " · " + files.size + " elementos" + (if (files.size > 500) " (se ven 500)" else "")
        for (f in files.take(500)) {
            if (f.dir) tarjeta("📁 " + f.name, "Carpeta", { abrir(e, unir(path, f.name)) }, null)
            else tarjeta(f.name, peso(f.size) + " · toca para descargar", { confirmarBajada(e, unir(path, f.name), f) }, null)
        }
        if (!(e.tipo == "smb" && path == "/")) boton(barra, "Subir un archivo aquí") { elegir.launch(arrayOf("*/*")) }
        boton(barra, "Volver a mis equipos") { tarjetas() }
    }

    // ------------------------------------------------------------------ transferencias

    private fun carpetaBajadas(): File {
        val publica = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CASTV")
        val sirve = try {
            publica.mkdirs()
            File.createTempFile("castv", ".tmp", publica).delete()
            true
        } catch (e: Exception) { false }
        if (sirve) return publica
        val propia = File(getExternalFilesDir(null) ?: filesDir, "Recibidos")
        propia.mkdirs()
        return propia
    }

    /** Ventana de avance con «Cancelar»; [trabajo] corre en segundo plano y devuelve el mensaje final. */
    private fun transferir(titulo: String, total: Long, trabajo: (RemoteFs, (Long) -> Unit) -> String, e: Equipo, alTerminar: () -> Unit) {
        var cancelado = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(titulo)
            .setMessage("Conectando…")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true; enCurso?.close() }
            .show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread {
            var ultimo = 0L
            val fin = try {
                conectar(e).use { c ->
                    enCurso = c
                    trabajo(c) { hecho ->
                        if (cancelado) throw java.io.IOException("cancelado")
                        val ahora = System.currentTimeMillis()
                        if (ahora - ultimo > 300) {
                            ultimo = ahora
                            val t = peso(hecho) + (if (total > 0) " de " + peso(total) + " · " + (hecho * 100 / total) + " %" else "")
                            runOnUiThread { dialog.setMessage(t) }
                        }
                    }
                }
            } catch (x: Exception) {
                DebugLog.err("EQUIPOS transferir", x)
                if (cancelado) "Cancelado" else "No se pudo completar. Revisa el equipo y sus permisos."
            }
            enCurso = null
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dialog.dismiss()
                aviso(fin)
                alTerminar()
            }
        }.start()
    }

    private fun confirmarBajada(e: Equipo, path: String, f: FtpClient.Entry) {
        AlertDialog.Builder(this)
            .setTitle(f.name)
            .setMessage("¿Descargar " + peso(f.size) + " a este teléfono?")
            .setPositiveButton("Descargar") { _, _ ->
                transferir("Descargando " + f.name, f.size, { c, avance ->
                    // el nombre viene de otro equipo: sin separadores ni puntos al principio
                    val limpio = f.name.replace('/', '_').replace('\\', '_').trimStart('.').ifEmpty { "archivo" }
                    val dir = carpetaBajadas()
                    val dot = limpio.lastIndexOf('.')
                    val stem = if (dot > 0) limpio.substring(0, dot) else limpio
                    val ext = if (dot > 0) limpio.substring(dot) else ""
                    var target = File(dir, limpio)
                    var n = 2
                    while (target.exists()) { target = File(dir, "$stem ($n)$ext"); n++ }
                    var done = false
                    try {
                        target.outputStream().use { c.download(path, it, avance) }
                        if (f.size > 0 && target.length() != f.size) throw java.io.IOException("incompleto")
                        done = true
                    } finally {
                        if (!done) target.delete()
                    }
                    "Guardado en " + target.absolutePath
                }, e) { }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun subir(uri: Uri) {
        val e = actual ?: return
        val path = ruta
        var name = "archivo"
        var size = 0L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { q ->
                if (q.moveToFirst()) {
                    val ni = q.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = q.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0) name = q.getString(ni) ?: name
                    if (si >= 0 && !q.isNull(si)) size = q.getLong(si)
                }
            }
        } catch (x: Exception) { DebugLog.err("EQUIPOS nombre", x) }
        val limpio = name.replace('/', '_').replace('\\', '_')
        transferir("Subiendo $limpio", size, { c, avance ->
            val destino = unir(path, limpio)
            if (c.exists(destino)) "Ya hay un archivo con ese nombre; no se reemplazó"
            else {
                val source = contentResolver.openInputStream(uri) ?: throw java.io.IOException("sin acceso")
                source.use { c.upload(destino, it, avance) }
                "Subido: $limpio"
            }
        }, e) { if (actual === e && ruta == path) abrir(e, path) }
    }
}
