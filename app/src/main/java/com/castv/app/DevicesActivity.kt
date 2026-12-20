package com.castv.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import android.widget.ImageView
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
 * Las claves se guardan cifradas ([CamVault]) en `castv_devices`; [RESPALDO-EQUIPOS-1] el respaldo de CASTV guarda los equipos sin la clave.
 * [FTP-4] Varios archivos: mantener pulsado un elemento para elegir (carpetas incluidas, se bajan completas) y «Descargar»; subir varios a la vez con avance total.
 * [SMB-1] Un equipo puede ser una PC con carpetas compartidas de Windows (SMB 2/3): se explora igual que por FTP ([RemoteFs]).
 * [WOL-1] Mantener pulsada una tarjeta › «Encender (Wake-on-LAN)»: manda el paquete mágico a la MAC guardada del equipo.
 * [FTP-6] Un video o audio se puede ver en la TV sin copiarlo ([EquipoShare]).
 * [FTP-AUTO-1] Al abrir la pantalla (y con «🔎 Buscar equipos en mi Wi-Fi») se buscan solos los servidores FTP y las carpetas de Windows de la red ([EquipoScan]).
 * [SHARE-1] «Compartir › Enviar a mis equipos» desde cualquier app: se elige equipo y carpeta y se sube con el mismo avance.
 * [SHARE-2] Lo compartido se copia primero a la caché de la app (Android quita el permiso de leerlo al cerrar esta pantalla) y se
 * sube desde la copia, así se puede salir mientras sube; lo elegido con «Subir archivos aquí» guarda el permiso hasta terminar.
 * [FTP-5] Las bajadas y subidas siguen con la pantalla apagada o fuera de la app ([TransferService]: aviso con avance y «Cancelar»).
 * [SYNC-1] Dentro de una carpeta del equipo, «🔄 Sincronizar una carpeta del teléfono aquí»; mantener pulsada la tarjeta › «Sincronización de carpetas» ([FolderSync]).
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
    private var sel: MutableSet<String>? = null      // [FTP-4] null = sin elegir; si no, nombres elegidos en esta carpeta
    private var vista: List<FtpClient.Entry> = emptyList()
    // [14c] Portadas de Jellyfin, Emby y Plex: solo en memoria, nunca en disco
    private val portadas = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private var ultimaImagen: ImageView? = null   // la de la última tarjeta pintada con imagen
    @Volatile private var detalle = ""               // [FTP-4] «3 de 12 · » delante del avance
    @Volatile private var totalVivo = 0L             // [FTP-4] total de bytes cuando se conoce después de empezar

    private lateinit var halladosBox: LinearLayout          // [FTP-AUTO-1] equipos encontrados en la Wi-Fi
    private var hallados: List<EquipoScan.Hallazgo> = emptyList()
    @Volatile private var buscando = false
    @Volatile private var cancelBusca = false
    private var buscaste = false
    private var compartidos: List<Uri> = emptyList()      // [SHARE-1] archivos que llegaron con «Compartir › CASTV» y esperan equipo

    private val elegir = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) subir(uris) }

    private var syncPara: Equipo? = null      // [SYNC-1] equipo y carpeta destino mientras se elige la carpeta del teléfono
    private var syncRuta = "/"
    private val elegirCarpeta = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) sincronizarElegida(uri) }

    private companion object {
        const val ENVIO = "envio"   // [SHARE-2] carpeta de la caché con las copias de lo compartido
        const val MARGEN = 200L * 1024 * 1024
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun aviso(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Guest.isOn(this)) {   // [INVITADO-17] ni desde un atajo, la búsqueda ni otra pantalla
            android.widget.Toast.makeText(this, "🔒 Modo invitado: no disponible", android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }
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
                else if (sel != null) { sel = null; mostrar(e, ruta, vista) }
                else if (ruta == "/") tarjetas()
                else abrir(e, ruta.substringBeforeLast('/').ifEmpty { "/" })
            }
        })
        if (!TransferService.activo) try { File(cacheDir, ENVIO).deleteRecursively() } catch (x: Exception) { }   // [SHARE-2] copias que quedaron
        recibirCompartido(intent)   // [SHARE-1] antes de pintar, para que las tarjetas ya avisen
        tarjetas()
        // [BUSCAR-TODO-2] «Buscar en todo» abre directo un equipo guardado (por su nombre); entonces no se barre la Wi-Fi
        val directo = intent.getStringExtra("open_equipo")?.let { n -> leer().firstOrNull { it.name == n } }
        if (directo != null) abrir(directo, "/") else buscar()   // [FTP-AUTO-1] al abrir la pantalla busca solo
    }

    override fun onDestroy() {
        cancelBusca = true
        turno++
        if (!TransferService.activo) enCurso?.close()   // [FTP-5] una transferencia en marcha sigue sin la pantalla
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

    private fun tarjeta(titulo: String, detalle: String, alTocar: () -> Unit, alMantener: (() -> Unit)?, conImagen: Boolean = false): TextView {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL   // [VINCULADOS-1] texto a la izquierda y «⋮» visible a la derecha
        box.gravity = android.view.Gravity.CENTER_VERTICAL
        box.background = DevUi.card(this)
        box.setPadding(dp(14), dp(10), dp(6), dp(10))
        box.minimumHeight = dp(56)
        ultimaImagen = null
        if (conImagen) {   // [14c] sitio para la portada; se rellena cuando llega
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            img.setBackgroundColor(android.graphics.Color.argb(40, 128, 128, 128))
            val lpi = LinearLayout.LayoutParams(dp(48), dp(72))
            lpi.rightMargin = dp(12)
            box.addView(img, lpi)
            ultimaImagen = img
        }
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(texto(titulo, 16f, false))
        val sub = texto(detalle, 12f, true)
        col.addView(sub)
        box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.setOnClickListener { alTocar() }
        if (alMantener != null) {
            box.setOnLongClickListener { alMantener(); true }
            val mas = TextView(this)
            mas.text = "⋮"
            mas.textSize = Tipo.GRANDE
            mas.gravity = android.view.Gravity.CENTER
            mas.setTextColor(ContextCompat.getColor(this, R.color.vlc_text))
            mas.contentDescription = "Opciones: encender, editar o quitar"
            mas.setOnClickListener { alMantener() }
            box.addView(mas, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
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
        sel = null
        val mio = ++turno
        list.removeAllViews()
        barra.removeAllViews()
        val equipos = leer()
        estado.visibility = if (equipos.isEmpty()) View.GONE else View.VISIBLE   // [UI-VACIOS-1]
        estado.text = if (equipos.isEmpty()) "" else "Toca para entrar. Usa «⋮» (o mantén pulsado) para encender, editar o quitar."
        if (compartidos.isNotEmpty()) {   // [SHARE-1]
            estado.visibility = View.VISIBLE
            estado.text = "📤 Elige a dónde enviar " + textoCompartidos() + ": toca un equipo, entra a la carpeta y pulsa «Enviar aquí»."
        }
        if (equipos.isEmpty()) vacio()
        equipos.forEachIndexed { i, e ->
            val dir = (if (e.tipo == "smb") "Windows · " else if (WebDavLogica.esDav(e.tipo)) "WebDAV · " else if (JellyfinLogica.esJf(e.tipo)) (if (JellyfinLogica.esEmby(e.tipo)) "Emby · " else "Jellyfin · ") else if (PlexLogica.esPx(e.tipo)) "Plex · " else "") + e.host + ":" + e.port   // [WEBDAV-1]
            val sub = tarjeta(e.name, "$dir · comprobando…", { abrir(e, "/") }, { opciones(i) })
            Thread {
                val ok = try {
                    Socket().use { s -> s.connect(InetSocketAddress(e.host, e.port), 1500) }
                    true
                } catch (x: Exception) { false }
                runOnUiThread { if (mio == turno) sub.text = dir + (if (ok) " · 🟢 disponible" else " · ⚪ no contesta") }
            }.start()
        }
        halladosBox = LinearLayout(this)   // [FTP-AUTO-1]
        halladosBox.orientation = LinearLayout.VERTICAL
        list.addView(halladosBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        pintarHallados()
        if (compartidos.isNotEmpty()) boton(barra, "Cancelar el envío") { compartidos = emptyList(); tarjetas() }   // [SHARE-1]
        boton(barra, "🔎 Buscar equipos en mi Wi-Fi") { buscar() }
        boton(barra, "＋ Añadir equipo") { editar(-1) }
    }

    /** [UI-VACIOS-1] Pantalla vacía con icono, título y pasos (antes una sola línea de texto). */
    private fun vacio() {
        list.addView(Estados.bloque(this, R.drawable.ic_phone, "Aún no hay equipos",
            "Un equipo es otro celular o una PC de tu misma Wi-Fi con archivos compartidos.\n\n1. En el otro celular: Más › Compartir con PC › Encender.\n2. Aquí toca «🔎 Buscar equipos en mi Wi-Fi»: sale solo. Si no sale, «＋ Añadir equipo» y escribe su dirección.\n3. Toca el equipo para ver sus archivos."))
    }

    private fun opciones(i: Int) {
        val e = leer().getOrNull(i) ?: return
        AlertDialog.Builder(this)
            .setTitle(e.name)
            .setItems(arrayOf("Encender (Wake-on-LAN)", "Sincronización de carpetas", "Editar", "Quitar")) { _, w ->
                if (w == 0) encender(e)
                else if (w == 1) sincronizaciones(e)   // [SYNC-1]
                else if (w == 2) editar(i)
                else {
                    AlertDialog.Builder(this)   // [VINCULADOS-1] confirmar antes de quitar
                        .setTitle("¿Quitar «" + e.name + "»?")
                        .setMessage("Solo se borra de esta lista; no se toca nada en el equipo. Sus sincronizaciones de carpetas se detienen.")
                        .setPositiveButton("Quitar") { _, _ ->
                            FolderSync.quitarDe(this, e.host, e.port, e.tipo)   // [SYNC-1]
                            val l = leer()
                            if (i in l.indices) l.removeAt(i)
                            guardar(l)
                            tarjetas()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            .show()
    }

    private fun editar(i: Int, pre: Equipo? = null) {
        val l = leer()
        val e = l.getOrNull(i) ?: pre   // [FTP-AUTO-1] pre = datos de un equipo encontrado, aún sin guardar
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
        val clave = campo("Clave", if (e == null || i !in l.indices) "" else CamVault.open(e.pass),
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
        // [WEBDAV-1] nube WebDAV / Nextcloud: se guarda en el tipo (https y ruta base), así viaja igual por respaldo y TV
        val esDavAhora = e != null && WebDavLogica.esDav(e.tipo)
        val dav = CheckBox(this)
        dav.text = "Nube WebDAV / Nextcloud"
        dav.isChecked = esDavAhora
        val davHttps = CheckBox(this)
        davHttps.text = "Usar https (recomendado)"
        davHttps.isChecked = !esDavAhora || WebDavLogica.https(e!!.tipo)
        val davRuta = campo("Ruta (Nextcloud: /remote.php/dav/files/TU_USUARIO)", if (esDavAhora) WebDavLogica.ruta(e!!.tipo) else "", plano)
        // [JELLYFIN-1] servidor Jellyfin o Emby: se guarda en el tipo (https, cuál de los dos y ruta del proxy)
        val esJfAhora = e != null && JellyfinLogica.esJf(e.tipo)
        val jf = CheckBox(this)
        jf.text = "Servidor Jellyfin / Emby (películas y series)"
        jf.isChecked = esJfAhora
        val jfEmby = CheckBox(this)
        jfEmby.text = "Es Emby (no Jellyfin)"
        jfEmby.isChecked = esJfAhora && JellyfinLogica.esEmby(e!!.tipo)
        val jfHttps = CheckBox(this)
        jfHttps.text = "Usar https"
        jfHttps.isChecked = esJfAhora && JellyfinLogica.https(e!!.tipo)
        val jfRuta = campo("Ruta del proxy (casi siempre vacía; ej. /jellyfin)", if (esJfAhora) JellyfinLogica.ruta(e!!.tipo) else "", plano)
        // [PLEX-1] servidor Plex: se guarda en el tipo (https y ruta del proxy); la clave es el TOKEN de Plex
        val esPxAhora = e != null && PlexLogica.esPx(e.tipo)
        val px = CheckBox(this)
        px.text = "Servidor Plex (películas y series; la clave es el token)"
        px.isChecked = esPxAhora
        val pxHttps = CheckBox(this)
        pxHttps.text = "Usar https"
        pxHttps.isChecked = esPxAhora && PlexLogica.https(e!!.tipo)
        val pxRuta = campo("Ruta del proxy (casi siempre vacía)", if (esPxAhora) PlexLogica.ruta(e!!.tipo) else "", plano)
        if (esPxAhora) clave.hint = "Token de Plex (X-Plex-Token)"
        fun verPx() {
            val v = if (px.isChecked) View.VISIBLE else View.GONE
            pxHttps.visibility = v
            pxRuta.visibility = v
        }
        fun verJf() {
            val v = if (jf.isChecked) View.VISIBLE else View.GONE
            jfEmby.visibility = v
            jfHttps.visibility = v
            jfRuta.visibility = v
        }
        fun verDav() {
            val v = if (dav.isChecked) View.VISIBLE else View.GONE
            davHttps.visibility = v
            davRuta.visibility = v
        }
        dav.setOnCheckedChangeListener { _, on ->
            if (on) { smb.isChecked = false; jf.isChecked = false; px.isChecked = false }
            val cur = puerto.text.toString()
            if (on && (cur == "2121" || cur == "445")) puerto.setText(if (davHttps.isChecked) "443" else "80")
            else if (!on && (cur == "443" || cur == "80")) puerto.setText("2121")
            verDav()
        }
        davHttps.setOnCheckedChangeListener { _, on ->
            val cur = puerto.text.toString()
            if (on && cur == "80") puerto.setText("443") else if (!on && cur == "443") puerto.setText("80")
        }
        smb.setOnCheckedChangeListener { _, on ->
            if (on) { dav.isChecked = false; jf.isChecked = false; px.isChecked = false }
            val cur = puerto.text.toString()
            if (on && (cur == "2121" || cur == "443" || cur == "80")) puerto.setText("445") else if (!on && cur == "445") puerto.setText("2121")
        }
        jf.setOnCheckedChangeListener { _, on ->   // [JELLYFIN-1]
            if (on) { smb.isChecked = false; dav.isChecked = false; px.isChecked = false }
            val cur = puerto.text.toString()
            if (on && (cur == "2121" || cur == "445" || cur == "443" || cur == "80")) puerto.setText(if (jfHttps.isChecked) "8920" else "8096")
            else if (!on && (cur == "8096" || cur == "8920")) puerto.setText("2121")
            verJf()
        }
        jfHttps.setOnCheckedChangeListener { _, on ->
            val cur = puerto.text.toString()
            if (on && cur == "8096") puerto.setText("8920") else if (!on && cur == "8920") puerto.setText("8096")
        }
        px.setOnCheckedChangeListener { _, on ->   // [PLEX-1]
            if (on) { smb.isChecked = false; dav.isChecked = false; jf.isChecked = false }
            val cur = puerto.text.toString()
            if (on && (cur == "2121" || cur == "445" || cur == "443" || cur == "80" || cur == "8096" || cur == "8920")) puerto.setText("32400")
            else if (!on && cur == "32400") puerto.setText("2121")
            clave.hint = if (on) "Token de Plex (X-Plex-Token)" else "Clave"
            verPx()
        }
        box.addView(dav)
        box.addView(davHttps)
        box.addView(jf)
        box.addView(jfHttps)
        box.addView(jfEmby)
        box.addView(px)
        box.addView(pxHttps)
        box.addView(pxRuta)
        verDav()
        verJf()
        verPx()
        val scroll = ScrollView(this)
        scroll.addView(box)
        AlertDialog.Builder(this)
            .setTitle(if (i !in l.indices) "Añadir equipo" else "Editar equipo")
            .setView(scroll)
            .setPositiveButton("Guardar") { _, _ ->
                val h = host.text.toString().trim().removePrefix("ftp://").removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
                val p = puerto.text.toString().toIntOrNull() ?: 0
                val sellada = CamVault.seal(clave.text.toString())
                val m = if (mac.text.isBlank()) WakeOnLan.fromArp(h) else WakeOnLan.format(mac.text.toString())
                if (h.isEmpty() || p !in 1..65535) aviso("Revisa la IP y el puerto")
                else if (mac.text.isNotBlank() && m.isEmpty()) aviso("La MAC no es válida: son 12 letras y números, como AA:BB:CC:DD:EE:FF")
                else {
                    if (sellada == null) aviso("No se pudo cifrar la clave; no se guardó")
                    val nuevo = Equipo(nombre.text.toString().trim().ifEmpty { h }, h, p, usuario.text.toString().trim(), sellada ?: "", m,
                        if (px.isChecked) PlexLogica.tipo(pxHttps.isChecked, pxRuta.text.toString())   // [PLEX-1]
                        else if (jf.isChecked) JellyfinLogica.tipo(jfHttps.isChecked, jfEmby.isChecked, jfRuta.text.toString())   // [JELLYFIN-1]
                        else if (dav.isChecked) WebDavLogica.tipo(davHttps.isChecked, davRuta.text.toString()) else if (smb.isChecked) "smb" else "ftp")   // [WEBDAV-1]
                    if (i in l.indices) l[i] = nuevo else l.add(nuevo)
                    guardar(l)
                    tarjetas()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------------------------ recibir de «Compartir» (SHARE-1)

    private fun textoCompartidos(): String = if (compartidos.size == 1) "1 archivo" else compartidos.size.toString() + " archivos"

    @Suppress("DEPRECATION")
    private fun uriViejo(i: Intent): Uri? = i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun urisViejos(i: Intent): ArrayList<Uri>? = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)

    /** «Compartir › Enviar a mis equipos» desde otra app: guarda los archivos (hasta 50) hasta que se elija el equipo y la carpeta. */
    private fun recibirCompartido(i: Intent?) {
        if (i == null) return
        val uris = ArrayList<Uri>()
        try {
            if (i.action == Intent.ACTION_SEND) {
                val u: Uri? = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else uriViejo(i)
                if (u != null) uris.add(u)
            } else if (i.action == Intent.ACTION_SEND_MULTIPLE) {
                val l: ArrayList<Uri>? = if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else urisViejos(i)
                if (l != null) uris.addAll(l)
            } else return
        } catch (x: Exception) { DebugLog.err("SHARE-1 leer", x) }
        if (uris.isEmpty()) { aviso("No llegó ningún archivo para enviar"); return }
        compartidos = uris.take(50)
        DebugLog.add("SHARE-1: llegaron ${compartidos.size} archivos para enviar a un equipo")
    }

    // ------------------------------------------------------------------ buscar equipos (FTP-AUTO-1)

    /** Busca en la Wi-Fi servidores FTP y carpetas de Windows; solo cuando se abre la pantalla o se toca el botón. */
    private fun buscar() {
        if (buscando) return
        buscando = true
        cancelBusca = false
        pintarHallados()
        Thread {
            val res = try { EquipoScan.buscar { cancelBusca || isDestroyed } } catch (x: Exception) { DebugLog.err("FTP-AUTO-1 buscar", x); null }
            runOnUiThread {
                buscando = false
                if (res != null) { hallados = res; buscaste = true }
                if (!isDestroyed) pintarHallados()
            }
        }.start()
    }

    private fun pintarHallados() {
        if (!::halladosBox.isInitialized) return
        halladosBox.removeAllViews()
        val guardados = leer()
        val nuevos = hallados.filter { h -> guardados.none { it.host == h.ip && it.tipo == h.tipo } }
        if (buscando) {
            val t = texto("Buscando equipos en tu Wi-Fi…", 13f, true)
            t.setPadding(dp(4), dp(8), dp(4), dp(8))
            halladosBox.addView(t)
        }
        if (nuevos.isNotEmpty()) {
            val t = texto("Encontrados en tu Wi-Fi", 14f, true)
            t.setTypeface(null, android.graphics.Typeface.BOLD)
            t.setPadding(dp(4), dp(8), dp(4), dp(6))
            halladosBox.addView(t)
            for (h in nuevos) tarjetaHallada(h)
        } else if (buscaste && !buscando) {
            val t = texto("No se encontró ningún equipo nuevo con FTP o carpetas de Windows. Si es un celular, enciende «Compartir con PC» en él y busca otra vez.", 13f, true)
            t.setPadding(dp(4), dp(8), dp(4), dp(8))
            halladosBox.addView(t)
        }
    }

    private fun esCastv(h: EquipoScan.Hallazgo) = h.detalle.contains("CASTV", ignoreCase = true)

    private fun nombreDe(h: EquipoScan.Hallazgo): String =
        (if (h.tipo == "smb") "Windows " else if (esCastv(h)) "Celular " else "Equipo ") + h.ip.substringAfterLast('.')

    private fun tarjetaHallada(h: EquipoScan.Hallazgo) {
        val titulo = (if (h.tipo == "smb") "Windows · " else if (esCastv(h)) "Celular con CASTV · " else "Servidor FTP · ") + h.ip
        val sub = when {
            h.tipo == "smb" -> "Carpetas compartidas · puerto ${h.port} · toca para añadir"
            h.abierto -> "FTP abierto, sin clave · puerto ${h.port} · toca para añadir"
            else -> "FTP · puerto ${h.port}" + (if (h.detalle.isNotEmpty()) " · " + h.detalle else "") + " · toca para añadir"
        }
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.background = DevUi.card(this)
        box.setPadding(dp(14), dp(10), dp(14), dp(10))
        box.minimumHeight = dp(56)
        box.addView(texto(titulo, 16f, false))
        box.addView(texto(sub, 12f, true))
        box.setOnClickListener { anadirHallado(h) }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8)
        halladosBox.addView(box, lp)
    }

    /** Un celular con CASTV o un FTP abierto se guarda y se abre en el acto (de CASTV solo se pide la clave del momento);
     *  un Windows o un FTP con usuario propio abre «Añadir equipo» con la dirección y el puerto ya escritos. */
    private fun anadirHallado(h: EquipoScan.Hallazgo) {
        val mac = try { WakeOnLan.fromArp(h.ip) } catch (x: Exception) { "" }
        if (h.tipo == "smb" || (!h.abierto && !esCastv(h))) {
            editar(-1, Equipo(nombreDe(h), h.ip, h.port, "", "", mac, h.tipo))
            return
        }
        val l = leer()
        val sellada = CamVault.seal(if (h.abierto) "anonymous@" else "") ?: ""
        val nuevo = Equipo(nombreDe(h), h.ip, h.port, if (esCastv(h)) "castv" else "anonymous", sellada, mac, "ftp")
        l.add(nuevo)
        guardar(l)
        abrir(nuevo, "/")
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
            if (ok) vigilarEncendido(e)   // [WOL-VIGILA-1] solo si la señal salió
        }.start()
    }

    /**
     * [WOL-VIGILA-1] Tras mandar la señal, mira cada 5 s (hasta 2 min) si el equipo ya contesta en su puerto; cuando sí,
     * avisa y, si estás en la lista de equipos, repinta para que el punto pase a 🟢 sin tener que salir y entrar.
     */
    private fun vigilarEncendido(e: Equipo) {
        Thread {
            var intento = 0
            while (intento < 24 && !isDestroyed) {
                try { Thread.sleep(5000) } catch (x: InterruptedException) { return@Thread }
                intento++
                val vivo = try {
                    Socket().use { s -> s.connect(InetSocketAddress(e.host, e.port), 1500) }
                    true
                } catch (x: Exception) { false }
                if (vivo) {
                    runOnUiThread {
                        if (!isDestroyed) {
                            aviso("🟢 " + e.name + " ya está encendido")
                            if (actual == null) tarjetas()   // solo si estás en la lista: no te saca de una carpeta abierta
                        }
                    }
                    return@Thread
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ explorar

    private fun unir(base: String, name: String) = if (base.endsWith("/")) base + name else "$base/$name"

    private fun conectar(e: Equipo): RemoteFs {
        if (PlexLogica.esPx(e.tipo)) {   // [PLEX-1]
            val p = PlexClient(PlexLogica.baseUrl(e.host, e.port, e.tipo))
            p.connect(e.user, CamVault.open(e.pass))
            return p
        }
        if (JellyfinLogica.esJf(e.tipo)) {   // [JELLYFIN-1]
            val j = JellyfinClient(JellyfinLogica.baseUrl(e.host, e.port, e.tipo))
            j.connect(e.user, CamVault.open(e.pass))
            return j
        }
        if (WebDavLogica.esDav(e.tipo)) {   // [WEBDAV-1]
            val w = WebDavClient(WebDavLogica.baseUrl(e.host, e.port, e.tipo))
            w.connect(e.user, CamVault.open(e.pass))
            return w
        }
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
        sel = null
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
                else if (PlexLogica.esPx(e.tipo)) "El token no sirve. Escribe de nuevo el token (X-Plex-Token) de tu servidor Plex."   // [PLEX-1]
                else if (JellyfinLogica.esJf(e.tipo)) "Usuario o clave incorrectos. Escribe de nuevo los de tu servidor Jellyfin o Emby."   // [JELLYFIN-1]
                else if (WebDavLogica.esDav(e.tipo)) "Usuario o clave incorrectos. En Nextcloud con verificación en dos pasos usa una «contraseña de aplicación»."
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
        vista = files
        val s = sel
        list.removeAllViews()
        barra.removeAllViews()
        estado.text = e.name + " · " + path + " · " + files.size + " elementos" + (if (files.size > 500) " (se ven 500)" else "") +
            (if (s != null) " · " + s.size + " elegidos" else if (files.isNotEmpty()) " · mantén pulsado para elegir varios" else "")
        val pendientes = ArrayList<Pair<ImageView?, String>>()   // [14c] tarjetas que esperan su portada
        for (f in files.take(500)) {
            if (s != null) {
                val marca = if (s.contains(f.name)) "✅ " else "⬜ "
                tarjeta(marca + (if (f.dir) "📁 " else "") + f.name, if (f.dir) "Carpeta · se baja completa" else peso(f.size),
                    { if (!s.remove(f.name)) s.add(f.name); mostrar(e, path, files) }, null)
            } else if (f.dir) {
                val m = medioDe(e, unir(path, f.name))   // [14c]
                tarjeta("📁 " + f.name, "Carpeta", { abrir(e, unir(path, f.name)) }, { sel = mutableSetOf(f.name); mostrar(e, path, files) }, m != null && m.portada)
                if (m != null && m.portada) pendientes.add(Pair(ultimaImagen, unir(path, f.name)))
            } else {
                val m = medioDe(e, unir(path, f.name))   // [14c] visto, por dónde ibas y portada
                val extra = if (m != null) MediosExtra.estado(m.visto, m.avanceMs) else ""
                val alMantener: () -> Unit = { if (m != null) menuMedio(e, path, files, f, m) else { sel = mutableSetOf(f.name); mostrar(e, path, files) } }
                tarjeta((if (m != null && m.visto) "✓ " else "") + f.name,
                    peso(f.size) + (if (extra.isNotEmpty()) " · $extra" else "") + (if (EquipoShare.esMedio(f.name)) " · toca para ver en la TV o descargar" else " · toca para descargar"),
                    { confirmarBajada(e, unir(path, f.name), f) }, alMantener, m != null && m.portada)
                if (m != null && m.portada) pendientes.add(Pair(ultimaImagen, unir(path, f.name)))
            }
        }
        if (pendientes.isNotEmpty()) cargarPortadas(e, pendientes)   // [14c]
        if (s != null) {
            boton(barra, if (s.isEmpty()) "Descargar (elige algo)" else "Descargar " + s.size + " elegidos") {
                if (s.isEmpty()) aviso("Toca los elementos que quieras bajar") else bajarVarios(e, path, files.filter { s.contains(it.name) }, files)
            }
            val todos = files.take(500)
            boton(barra, if (s.size < todos.size) "Elegir todo" else "Quitar la selección") {
                if (s.size < todos.size) todos.forEach { s.add(it.name) } else s.clear()
                mostrar(e, path, files)
            }
            boton(barra, "Cancelar la selección") { sel = null; mostrar(e, path, files) }
        } else {
            val soloVer = JellyfinLogica.esJf(e.tipo) || PlexLogica.esPx(e.tipo)   // [JELLYFIN-1] [PLEX-1] no se sube nada a Jellyfin, Emby ni Plex
            if (compartidos.isNotEmpty() && !soloVer && !(e.tipo == "smb" && path == "/")) {   // [SHARE-1]
                boton(barra, "📤 Enviar " + textoCompartidos() + " aquí") {
                    val u = compartidos
                    compartidos = emptyList()
                    subir(u, true)   // [SHARE-2]
                }
            }
            if (!soloVer && !(e.tipo == "smb" && path == "/")) boton(barra, "Subir archivos aquí") { elegir.launch(arrayOf("*/*")) }
            if (!soloVer && !(e.tipo == "smb" && path == "/") && !WebDavLogica.esDav(e.tipo)) boton(barra, "📼 Guardar mis grabaciones aquí") { destinoGrabaciones(e, path) }   // [REC-PC-1]
            if (!soloVer && !(e.tipo == "smb" && path == "/")) boton(barra, "💾 Guardar mi respaldo aquí") { destinoRespaldo(e, path) }   // [RESPALDOPC-33]
            if (!soloVer && !(e.tipo == "smb" && path == "/") && !WebDavLogica.esDav(e.tipo)) boton(barra, "🔄 Sincronizar una carpeta del teléfono aquí") { syncPara = e; syncRuta = path; elegirCarpeta.launch(null) }   // [SYNC-1]
            boton(barra, "Volver a mis equipos") { tarjetas() }
        }
    }

    // ------------------------------------------------------------------ [14c] portadas, visto y «continuar viendo»

    private class Medio(val visto: Boolean, val avanceMs: Long, val portada: Boolean)

    /** Lo que el servidor de medios dijo de ese elemento al listar la carpeta (null si el equipo no es Jellyfin, Emby ni Plex). */
    private fun medioDe(e: Equipo, rutaMedio: String): Medio? {
        val k = "/" + RutasRemotas.partir(rutaMedio).joinToString("/")
        if (JellyfinLogica.esJf(e.tipo)) {
            val r = JellyfinLogica.buscar(JellyfinLogica.baseUrl(e.host, e.port, e.tipo) + k) ?: return null
            return Medio(r.visto, r.avanceMs, r.tieneImagen)
        }
        if (PlexLogica.esPx(e.tipo)) {
            val r = PlexLogica.buscar(PlexLogica.baseUrl(e.host, e.port, e.tipo) + k) ?: return null
            return Medio(r.visto, r.avanceMs, r.imagen.isNotEmpty())
        }
        return null
    }

    private fun decodificar(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options()
        o.inJustDecodeBounds = true
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var m = 1
        while (o.outWidth / (m * 2) >= 240) m *= 2
        val o2 = BitmapFactory.Options()
        o2.inSampleSize = m
        return BitmapFactory.decodeByteArray(b, 0, b.size, o2)
    }

    /** Baja las portadas de la carpeta de a una, con una sola conexión; las que ya se vieron salen de la memoria. */
    private fun cargarPortadas(e: Equipo, lista: List<Pair<ImageView?, String>>) {
        val mio = turno
        val clave = e.host + ":" + e.port + "|"
        val faltan = ArrayList<Pair<ImageView, String>>()
        for ((img, rutaMedio) in lista) {
            if (img == null) continue
            val b = portadas.get(clave + rutaMedio)
            if (b != null) img.setImageBitmap(b) else faltan.add(Pair(img, rutaMedio))
        }
        if (faltan.isEmpty()) return
        Thread {
            try {
                conectar(e).use { c ->
                    for ((img, rutaMedio) in faltan.take(60)) {
                        if (mio != turno || isDestroyed) break
                        val datos = try { c.portada(rutaMedio) } catch (x: FtpClient.BadLogin) { throw x } catch (x: Exception) { null }
                        val bmp = if (datos != null) decodificar(datos) else null
                        if (bmp != null) {
                            portadas.put(clave + rutaMedio, bmp)
                            runOnUiThread { if (mio == turno && !isDestroyed) img.setImageBitmap(bmp) }
                        }
                    }
                }
            } catch (x: Exception) {
                DebugLog.err("EQUIPOS portadas", x)
            }
        }.start()
    }

    /** Mantener pulsado un archivo de Jellyfin, Emby o Plex: marcar como visto o elegir varios. */
    private fun menuMedio(e: Equipo, path: String, files: List<FtpClient.Entry>, f: FtpClient.Entry, m: Medio) {
        val opciones = arrayOf(if (m.visto) "Marcar como no visto" else "✓ Marcar como visto", "Elegir varios para bajar")
        AlertDialog.Builder(this)
            .setTitle(f.name)
            .setItems(opciones) { _, cual ->
                if (cual == 0) marcarVisto(e, path, unir(path, f.name), !m.visto)
                else { sel = mutableSetOf(f.name); mostrar(e, path, files) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun marcarVisto(e: Equipo, path: String, rutaMedio: String, visto: Boolean) {
        aviso(if (visto) "Marcando como visto…" else "Quitando la marca de visto…")
        Thread {
            val fin = try {
                conectar(e).use { it.marcarVisto(rutaMedio, visto) }
                ""
            } catch (x: FtpClient.BadLogin) {
                "La clave del servidor no sirve. Vuelve a entrar al equipo."
            } catch (x: Exception) {
                DebugLog.err("EQUIPOS visto", x)
                "No se pudo cambiar: " + (x.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (fin.isNotEmpty()) aviso(fin) else if (actual?.host == e.host && ruta == path) abrir(e, path)
            }
        }.start()
    }

    // ------------------------------------------------------------------ transferencias

    private fun carpetaBajadas(): File {
        val publica = CastvFolders.publica(CastvFolders.MIS_EQUIPOS)   // [CARPETAS-1]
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
        // [FTP-5] una sola transferencia a la vez (la anterior puede seguir en marcha aunque se haya salido de la pantalla)
        if (TransferService.activo) {
            aviso("Ya hay una transferencia en curso. Espera a que termine o cancélala desde el aviso.")
            return
        }
        var cancelado = false
        val app = applicationContext
        val dialog = AlertDialog.Builder(this)
            .setTitle(titulo)
            .setMessage("Conectando…")
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true; enCurso?.close() }
            .show()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        detalle = ""
        totalVivo = 0L
        TransferService.alCancelar = { enCurso?.close() }   // [FTP-5] «Cancelar» del aviso suelta la conexión
        TransferService.empezar(app, titulo)
        Thread {
            var ultimo = 0L
            val fin = try {
                conectar(e).use { c ->
                    enCurso = c
                    trabajo(c) { hecho ->
                        if (cancelado || TransferService.cancelar) throw java.io.IOException("cancelado")
                        val ahora = System.currentTimeMillis()
                        if (ahora - ultimo > 300) {
                            ultimo = ahora
                            val tot = if (totalVivo > 0) totalVivo else total
                            val t = detalle + peso(hecho) + (if (tot > 0) " de " + peso(tot) + " · " + minOf(100L, hecho * 100 / tot) + " %" else "")
                            runOnUiThread { if (!isDestroyed) dialog.setMessage(t) }
                            TransferService.avance(app, t, if (tot > 0) minOf(100L, hecho * 100 / tot).toInt() else -1)   // [FTP-5]
                        }
                    }
                }
            } catch (x: Exception) {
                DebugLog.err("EQUIPOS transferir", x)
                if (cancelado || TransferService.cancelar) "Cancelado" else "No se pudo completar. Revisa el equipo y sus permisos."
            }
            enCurso = null
            TransferService.terminar(app, fin, fin.contains("/Download/CASTV"))   // [FTP-5] aviso final aunque la pantalla ya no esté
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                dialog.dismiss()
                aviso(fin)
                alTerminar()
            }
        }.start()
    }

    /** Baja un archivo a [dir]/[rel] (con subcarpetas si [rel] las trae) sin pisar nada: si existe, añade « (2)». Devuelve el archivo creado. */
    private fun bajarUno(c: RemoteFs, remoto: String, rel: String, size: Long, dir: File, avance: (Long) -> Unit): File {
        val partes = RutasRemotas.partir(rel)
        var carpeta = dir
        for (p in partes.dropLast(1)) carpeta = File(carpeta, p)
        carpeta.mkdirs()
        val limpio = partes.lastOrNull() ?: "archivo"
        val dot = limpio.lastIndexOf('.')
        val stem = if (dot > 0) limpio.substring(0, dot) else limpio
        val ext = if (dot > 0) limpio.substring(dot) else ""
        var target = File(carpeta, limpio)
        var n = 2
        while (target.exists()) { target = File(carpeta, "$stem ($n)$ext"); n++ }
        var done = false
        try {
            target.outputStream().use { c.download(remoto, it, avance) }
            if (size > 0 && target.length() != size) throw java.io.IOException("incompleto")
            done = true
        } finally {
            if (!done) target.delete()
        }
        return target
    }

    private fun confirmarBajada(e: Equipo, path: String, f: FtpClient.Entry) {
        val d = AlertDialog.Builder(this)
            .setTitle(f.name)
            .setMessage("¿Descargar " + peso(f.size) + " a este teléfono?")
            .setPositiveButton("Descargar") { _, _ ->
                transferir("Descargando " + f.name, f.size, { c, avance ->
                    val t = bajarUno(c, path, RutasRemotas.limpio(f.name), f.size, carpetaBajadas(), avance)
                    "Guardado en " + t.absolutePath
                }, e) { }
            }
            .setNegativeButton("Cancelar", null)
        if (EquipoShare.esMedio(f.name)) {
            d.setMessage(peso(f.size) + ". En la TV se ve sin copiarlo; el equipo y este teléfono deben seguir encendidos.")
            d.setNeutralButton("Ver en la TV") { _, _ -> TvElegir.antesDeEnviar(this) { verEnTv(e, path, f) } }
        }
        d.show()
    }

    // ------------------------------------------------------------------ ver en la TV (FTP-6)

    private fun verEnTv(e: Equipo, path: String, f: FtpClient.Entry) {
        if (ServerState.error != null) {
            aviso("Sin puerto libre (8000-8010): la TV no podrá leer el archivo")
            return
        }
        val app = applicationContext
        aviso("Enviando al TV…")
        Thread {
            val fin = try {
                val phoneIp = CastvNet.localIpAddress(TvController.tvIp)
                if (TvController.tvIp == null || phoneIp == null) "No se encontró la TV. Conéctate al mismo Wi-Fi."
                else {
                    val origen = EquipoShare.Origen(e.tipo, e.host, e.port, e.user, e.pass)
                    val dicho = origen.conectar().use { it.size(path) }
                    val size = if (dicho > 0) dicho else f.size
                    if (size <= 0) "El equipo no dice cuánto pesa el archivo; descárgalo."
                    else {
                        val mime = EquipoShare.mime(f.name)
                        val cola = EquipoShare.registrar(EquipoShare.Item(origen, path, size, mime), f.name)
                        val url = "http://$phoneIp:${ServerPort.port}/equipo/$cola"
                        val titulo = f.name.substringBeforeLast('.')
                        app.sendBroadcast(Intent(MainActivity.ACT_STOP_LOCAL).setPackage(app.packageName))
                        if (!TvController.setUriAndPlay(url, titulo, mime, EquipoShare.esAudio(f.name)))
                            "La TV no aceptó el archivo. Puede que no lea ese formato."
                        else {
                            app.sendBroadcast(Intent(MainActivity.ACT_CHANNEL_ON_TV).setPackage(app.packageName)
                                .putExtra("title", titulo).putExtra("live", false).putExtra("durSrc", url))
                            "Reproduciendo en la TV"
                        }
                    }
                }
            } catch (x: FtpClient.BadLogin) {
                "La clave del equipo no sirve. Vuelve a entrar al equipo."
            } catch (x: Exception) {
                DebugLog.err("FTP-6 ver en la TV", x)
                "No se pudo leer el archivo. ¿Sigue encendido el equipo?"
            }
            runOnUiThread { if (!isDestroyed) aviso(fin) }
        }.start()
    }

    // ------------------------------------------------------------------ varios archivos (FTP-4)

    private class Item(val remoto: String, val rel: String, val size: Long)

    /** Junta los archivos de lo elegido; las carpetas se recorren enteras (hasta 8 niveles y 2000 archivos). */
    private fun juntar(c: RemoteFs, base: String, elegidos: List<FtpClient.Entry>, rel: String, out: MutableList<Item>, nivel: Int) {
        for (f in elegidos) {
            if (out.size >= 2000) throw java.io.IOException("Son más de 2000 archivos; elige menos")
            val remoto = unir(base, f.name)
            val nombre = RutasRemotas.limpio(f.name, if (f.dir) "carpeta" else "archivo")
            val r = if (rel.isEmpty()) nombre else "$rel/$nombre"
            if (f.dir) {
                if (nivel < 8) juntar(c, remoto, c.list(remoto), r, out, nivel + 1)
            } else out.add(Item(remoto, r, f.size))
        }
    }

    private fun bajarVarios(e: Equipo, path: String, elegidos: List<FtpClient.Entry>, todos: List<FtpClient.Entry>) {
        val carpetas = elegidos.count { it.dir }
        AlertDialog.Builder(this)
            .setTitle("Descargar " + elegidos.size + " elementos")
            .setMessage(if (carpetas > 0) "Las carpetas se bajan completas, con lo que tengan dentro. Se guarda en Download/CASTV/Mis equipos. ¿Seguir?"
                else "Se guardan en Download/CASTV/Mis equipos. ¿Seguir?")
            .setPositiveButton("Descargar") { _, _ ->
                sel = null
                transferir("Descargando " + elegidos.size + " elementos", 0L, { c, avance ->
                    detalle = "Buscando archivos… "
                    avance(0L)
                    val items = ArrayList<Item>()
                    juntar(c, path, elegidos, "", items, 0)
                    if (items.isEmpty()) return@transferir "No hay archivos que bajar"
                    totalVivo = items.sumOf { it.size }
                    val dir = carpetaBajadas()
                    var hechos = 0L
                    for ((i, item) in items.withIndex()) {
                        detalle = (i + 1).toString() + " de " + items.size + " · "
                        val base = hechos
                        try {
                            val t = bajarUno(c, item.remoto, item.rel, item.size, dir) { x -> avance(base + x) }
                            hechos += t.length()
                        } catch (x: Exception) {
                            if (x.message == "cancelado") throw x
                            DebugLog.err("EQUIPOS varios", x)
                            return@transferir "Se bajaron " + i + " de " + items.size + ". Falló «" + item.rel + "»: " + (x.message ?: "error")
                        }
                    }
                    "Listo: " + items.size + (if (items.size == 1) " archivo" else " archivos") + " (" + peso(hechos) + ") en " + dir.absolutePath
                }, e) { if (actual === e && ruta == path) mostrar(e, path, todos) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun nombreYPeso(uri: Uri): Pair<String, Long> {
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
        return RutasRemotas.limpio(name) to size
    }

    /** [REC-PC-1] Elige esta carpeta como destino de las grabaciones nuevas (se suben solas al terminar). */
    private fun destinoGrabaciones(e: Equipo, path: String) {
        val hay = RecUpload.destino(this)
        val ahora = if (hay != null) "\n\nAhora van a: " + hay.nombre + " · " + hay.carpeta + (if (hay.borrar) " (y se borran del teléfono)" else "") + (if (RecUpload.camarasOn(this)) " · con las cámaras" else "") else ""
        fun fijar(borrar: Boolean) {
            RecUpload.guardar(this, RecUpload.Destino(e.name, e.tipo, e.host, e.port, e.user, e.pass, path, borrar))
            aviso("Las grabaciones nuevas irán a " + e.name + " · " + path)
            RecUpload.reintentar(this)
            preguntarCamaras()   // [GRABAR-PC-1]
        }
        AlertDialog.Builder(this)
            .setTitle("Grabaciones a este equipo")
            .setMessage("Al terminar cada grabación se sube sola a " + e.name + " · " + path + ". Nunca reemplaza un archivo que ya esté allí." + ahora)
            .setPositiveButton("Subir y conservar") { _, _ -> fijar(false) }
            .setNegativeButton("Subir y borrar del teléfono") { _, _ -> fijar(true) }
            .setNeutralButton(if (hay != null) "Dejar de enviar" else "Cancelar") { _, _ ->
                if (hay != null) { RecUpload.quitar(this); aviso("Las grabaciones se quedan solo en el teléfono") }
            }
            .show()
    }

    /** [GRABAR-PC-1] Pregunta si los trozos de las cámaras (Más › Cámaras › Grabar en el teléfono) también suben a este equipo. */
    private fun preguntarCamaras() {
        val ahora = if (RecUpload.camarasOn(this)) "\n\nAhora: sí suben." else "\n\nAhora: no suben."
        AlertDialog.Builder(this)
            .setTitle("¿Subir también las cámaras?")
            .setMessage("Cada trozo de «Grabar en el teléfono» se copiaría a este equipo al cerrarse (solo los nuevos), solo con Wi-Fi sin límite de datos. " +
                "Se copia, no se borra del teléfono. Ocupa mucho espacio en el equipo: el subflujo suele dar unos pocos GB por día y la calidad principal unos 20 GB." + ahora)
            .setPositiveButton("Sí, subirlos") { _, _ -> RecUpload.fijarCamaras(this, true); aviso("Las cámaras también subirán a ese equipo") }
            .setNegativeButton("No") { _, _ -> RecUpload.fijarCamaras(this, false); aviso("Las cámaras se quedan solo en el teléfono") }
            .show()
    }

    /** [RESPALDOPC-33] Elige esta carpeta para el respaldo automático diario (una copia al día, con Wi-Fi sin límite de datos). */
    private fun destinoRespaldo(e: Equipo, path: String) {
        val hay = RespaldoPc.destino(this)
        val ahora = if (hay != null) "\n\nAhora va a: " + hay.nombre + " · " + hay.carpeta else ""
        val b = AlertDialog.Builder(this)
            .setTitle("Respaldo a este equipo")
            .setMessage("Una vez al día, con Wi-Fi sin límite de datos, se sube sola una copia de tus favoritos, listas y ajustes a " + e.name + " · " + path +
                " (castv_AAAA-MM-DD.json). Nunca reemplaza un archivo que ya esté allí y no lleva claves. No borra las copias viejas del equipo." + ahora)
            .setPositiveButton("Activar") { _, _ ->
                RespaldoPc.guardar(this, RespaldoPc.Destino(e.name, e.tipo, e.host, e.port, e.user, e.pass, path))
                aviso("El respaldo diario irá a " + e.name + " · " + path)
                val app = applicationContext
                Thread { try { RespaldoPc.correr(app, false) } catch (x: Exception) { DebugLog.err("RESPALDO-PC activar", x) } }.start()
            }
            .setNegativeButton("Cancelar", null)
        if (hay != null) b.setNeutralButton("Dejar de enviar") { _, _ ->
            RespaldoPc.quitar(this)
            aviso("El respaldo ya no se envía")
        }
        b.show()
    }

    // ------------------------------------------------------------------ [SYNC-1] Sincronizar carpetas

    /** Ya se eligió la carpeta del teléfono: preguntar si solo lo nuevo o también lo que ya hay, y guardar. */
    private fun sincronizarElegida(uri: Uri) {
        val e = syncPara ?: return
        val path = syncRuta
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (x: Exception) {
            DebugLog.err("SYNC permiso", x)
            aviso("No se pudo recordar el permiso de esa carpeta")
            return
        }
        val local = try { android.provider.DocumentsContract.getTreeDocumentId(uri).substringAfterLast('/').substringAfter(':').ifEmpty { "Carpeta" } }
            catch (x: Exception) { "Carpeta" }
        val conSub = android.widget.CheckBox(this).apply {   // [SYNC-2]
            text = "Incluir subcarpetas"
            isChecked = true
            val m = (20 * resources.displayMetrics.density).toInt()
            setPadding(m, 0, m, 0)
        }
        fun guardarPar(soloNuevo: Boolean) {
            val par = FolderSync.Par(FolderSync.nuevoId(), e.name, e.tipo, e.host, e.port, path, uri.toString(), local, true, "Recién creada", conSub.isChecked)
            aviso("Preparando…")
            Thread {
                var msg: String? = null
                try { msg = FolderSync.agregar(this, par, soloNuevo) }
                catch (x: Exception) { DebugLog.err("SYNC agregar", x); msg = "No se pudo leer esa carpeta" }
                val fin = msg
                runOnUiThread {
                    if (fin != null) aviso(fin)
                    else {
                        aviso("Listo: «" + local + "» se sincroniza con " + e.name)
                        if (!soloNuevo) FolderSync.ahora(this, par.id)
                    }
                }
            }.start()
        }
        AlertDialog.Builder(this)
            .setTitle("Sincronizar «" + local + "» con " + e.name)
            .setMessage("Se suben a " + e.name + " · " + path + " los archivos de esa carpeta y, si dejas marcada la casilla, los de sus subcarpetas " +
                "(se crean carpetas con el mismo nombre en el equipo). Nunca se borra ni se reemplaza nada.\n\n" +
                "Corre sola cada ~30 min cuando el teléfono está en una Wi-Fi sin límite de datos y el equipo contesta; hasta 50 archivos por vez. " +
                "Al terminar avisa.")
            .setView(conSub)
            .setPositiveButton("Solo lo nuevo desde ahora") { _, _ -> guardarPar(true) }
            .setNegativeButton("También lo que ya hay") { _, _ -> guardarPar(false) }
            .setNeutralButton("Cancelar", null)
            .show()
    }

    /** Mantener pulsada la tarjeta › «Sincronización de carpetas»: las carpetas que se sincronizan con este equipo. */
    private fun sincronizaciones(e: Equipo) {
        val mias = FolderSync.pares(this).filter { it.host == e.host && it.port == e.port && it.tipo == e.tipo }
        if (mias.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Sincronización con " + e.name)
                .setMessage("Todavía no hay carpetas sincronizadas con este equipo.\n\nEntra al equipo, abre la carpeta de destino y toca «🔄 Sincronizar una carpeta del teléfono aquí».")
                .setPositiveButton("Entendido", null)
                .show()
            return
        }
        val nombres = mias.map { (if (it.activo) "🟢 " else "⏸ ") + it.local + (if (it.sub) " (con subcarpetas)" else "") + " → " + it.carpeta + "\n" + it.ultimo }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Sincronización con " + e.name)
            .setItems(nombres) { _, w -> accionesSync(mias[w]) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun accionesSync(p: FolderSync.Par) {
        val nuevo = !p.activo
        AlertDialog.Builder(this)
            .setTitle(p.local + " → " + p.carpeta)
            .setItems(arrayOf("Sincronizar ahora", if (p.activo) "Pausar" else "Reanudar",
                if (p.sub) "Subcarpetas: sí (tocar para apagar)" else "Subcarpetas: no (tocar para incluirlas)", "Quitar")) { _, w ->
                if (w == 0) {
                    FolderSync.ahora(this, p.id)
                    aviso("Sincronizando en segundo plano; te aviso al terminar")
                } else if (w == 1) {
                    FolderSync.activar(this, p.id, nuevo)
                    aviso(if (nuevo) "Sincronización reanudada" else "Sincronización en pausa")
                } else if (w == 2) {
                    cambiarSub(p)   // [SYNC-2]
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("¿Quitar esta sincronización?")
                        .setMessage("Solo se deja de sincronizar; no se borra nada del teléfono ni del equipo.")
                        .setPositiveButton("Quitar") { _, _ -> FolderSync.quitar(this, p.id); aviso("Sincronización quitada") }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
            .show()
    }

    /** [SYNC-2] Incluir o dejar de incluir las subcarpetas de una sincronización que ya existe. Al incluirlas se pregunta si lo que
     *  ya hay en ellas se sube o solo lo nuevo desde ahora (así no se manda de golpe todo el contenido de las subcarpetas). */
    private fun cambiarSub(p: FolderSync.Par) {
        fun aplicar(on: Boolean, soloNuevo: Boolean) {
            aviso("Preparando…")
            Thread {
                var msg = if (on) "Ahora también se sincronizan las subcarpetas" else "Las subcarpetas ya no se sincronizan"
                try { FolderSync.subcarpetas(this, p.id, on, soloNuevo) }
                catch (x: Exception) { DebugLog.err("SYNC subcarpetas", x); msg = "No se pudo leer la carpeta del teléfono" }
                val fin = msg
                runOnUiThread { aviso(fin); if (on && !soloNuevo) FolderSync.ahora(this, p.id) }
            }.start()
        }
        if (p.sub) { aplicar(false, true); return }
        AlertDialog.Builder(this)
            .setTitle("Incluir subcarpetas")
            .setMessage("Se crean carpetas con el mismo nombre en el equipo y se suben sus archivos. Nunca se borra ni se reemplaza nada.")
            .setPositiveButton("Solo lo nuevo desde ahora") { _, _ -> aplicar(true, true) }
            .setNegativeButton("También lo que ya hay") { _, _ -> aplicar(true, false) }
            .setNeutralButton("Cancelar", null)
            .show()
    }

    /** [SHARE-2] Copia lo compartido a la caché antes de subir. null = no hay sitio o falló la copia: se sube directo (como antes). */
    private fun copiar(uris: List<Uri>, datos: List<Pair<String, Long>>, avance: (Long) -> Unit): List<File>? {
        val dir = File(cacheDir, ENVIO)
        try {
            dir.deleteRecursively()
            dir.mkdirs()
            if (dir.usableSpace < datos.sumOf { it.second } + MARGEN) {
                DebugLog.add("SHARE-2: no hay sitio para copiar; se sube directo")
                return null
            }
            val out = ArrayList<File>()
            var hechos = 0L
            for ((i, u) in uris.withIndex()) {
                detalle = "Preparando " + (if (uris.size > 1) (i + 1).toString() + " de " + uris.size + " · " else "· ")
                val f = File(dir, i.toString() + "_" + datos[i].first)
                val base = hechos
                val src = contentResolver.openInputStream(u) ?: throw java.io.IOException("sin acceso")
                src.use { s ->
                    f.outputStream().use { o ->
                        val buf = ByteArray(65536)
                        var t = 0L
                        while (true) {
                            val n = s.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            t += n
                            avance(base + t)
                        }
                    }
                }
                hechos += f.length()
                out.add(f)
            }
            return out
        } catch (x: Exception) {
            dir.deleteRecursively()
            if (x.message == "cancelado") throw x
            DebugLog.err("SHARE-2 copiar", x)
            return null
        }
    }

    private fun subir(uris: List<Uri>, compartido: Boolean = false) {
        val e = actual ?: return
        val path = ruta
        if (!compartido) for (u in uris) {   // [SHARE-2] lo elegido aquí se puede guardar el permiso hasta terminar
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (x: Exception) { }
        }
        val app = applicationContext
        transferir(if (uris.size == 1) "Subiendo un archivo" else "Subiendo " + uris.size + " archivos", 0L, { c, avance ->
            val datos = uris.map { nombreYPeso(it) }
            totalVivo = datos.sumOf { it.second }
            val copias = if (compartido) copiar(uris, datos, avance) else null
            try {
            var hechos = 0L
            var subidos = 0
            val yaEstaban = ArrayList<String>()
            for ((i, uri) in uris.withIndex()) {
                val nombre = datos[i].first
                val size = datos[i].second
                detalle = if (uris.size > 1) (i + 1).toString() + " de " + uris.size + " · " else ""
                val destino = unir(path, nombre)
                val m = FolderSync.marca(e.tipo, e.host, e.port, destino)   // [SYNC-3]
                if (c.exists(destino) && !FolderSync.cortada(this, m, c, destino, size)) {
                    FolderSync.desmarcar(this, m)
                    yaEstaban.add(nombre)
                    hechos += size
                    continue
                }
                val base = hechos
                val source = (if (copias != null) copias[i].inputStream() else contentResolver.openInputStream(uri))
                    ?: throw java.io.IOException("sin acceso")
                FolderSync.marcar(this, m)
                source.use { c.upload(destino, it) { x -> avance(base + x) } }
                FolderSync.desmarcar(this, m)
                hechos += size
                subidos++
            }
            if (uris.size == 1 && subidos == 1) "Subido: " + datos[0].first
            else if (subidos == 0) "Ya hay archivos con esos nombres; no se reemplazó nada"
            else "Subidos: " + subidos + (if (yaEstaban.isNotEmpty()) " · ya estaban " + yaEstaban.size + " (no se reemplazaron)" else "")
            } finally {
                if (copias != null) try { File(app.cacheDir, ENVIO).deleteRecursively() } catch (x: Exception) { }   // [SHARE-2]
                if (!compartido) for (u in uris) {
                    try { app.contentResolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (x: Exception) { }
                }
            }
        }, e) { if (actual === e && ruta == path) abrir(e, path) }
    }
}
