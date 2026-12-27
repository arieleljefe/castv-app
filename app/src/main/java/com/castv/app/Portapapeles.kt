package com.castv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [PORTAPAPELES-1] Portapapeles de la casa: textos y enlaces (hasta 5 000 caracteres, 20 a la vez) que se guardan CIFRADOS
 * en el teléfono (AES-GCM con llave del Keystore de Android) y se borran solos a las 24 horas.
 * Se ve en el teléfono (Más) y, si se enciende, en una página local `/portapapeles` para el PC: solo dentro de la red de la casa,
 * con un código de 6 cifras que sale en el teléfono, apagada por defecto, a los 30 minutos y al cerrar la app.
 * No va al respaldo ni al `/log` (la ruta se atiende antes del registro). La TV solo recibe algo cuando se toca «📺»: un enlace para reproducir o un texto dibujado ([PortapapelesTv]).
 */
object Portapapeles {
    class Item(val w: Long, val t: String)
    class Reply(val status: Int, val mime: String, val body: String)

    private const val ALIAS = "castv_portapapeles"
    private const val PREFS = "castv_portapapeles"
    private const val MAX_CHARS = 5000
    private const val MAX_ITEMS = 20
    private const val VIDA_MS = 24L * 3600_000L
    private const val WEB_MS = 30L * 60_000L

    // ----------------------------------------------------------- guardado cifrado

    private fun llave(): SecretKey? = try {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    } catch (e: Exception) { null }

    private fun cifrar(txt: String): String? = try {
        val k = llave() ?: throw IllegalStateException("sin llave")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, k)
        Base64.encodeToString(c.iv + c.doFinal(txt.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    } catch (e: Exception) { null }

    private fun descifrar(b64: String): String? = try {
        val k = llave() ?: throw IllegalStateException("sin llave")
        val raw = Base64.decode(b64, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    } catch (e: Exception) { null }

    private fun leer(c: Context): MutableList<Item> {
        val b = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("d", null) ?: return ArrayList()
        val json = descifrar(b) ?: return ArrayList()
        val out = ArrayList<Item>()
        try {
            val a = JSONArray(json)
            for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; out.add(Item(o.optLong("w"), o.optString("t"))) }
        } catch (e: Exception) { }
        return out
    }

    private fun escribir(c: Context, l: List<Item>): Boolean {
        val ed = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        if (l.isEmpty()) { ed.remove("d").apply(); return true }
        val a = JSONArray()
        for (it in l) a.put(JSONObject().put("w", it.w).put("t", it.t))
        val b = cifrar(a.toString()) ?: return false
        ed.putString("d", b).apply()
        return true
    }

    /** Lo guardado, lo más nuevo primero; lo que pasó de 24 horas se borra aquí mismo. */
    @Synchronized fun lista(c: Context): List<Item> {
        val ahora = System.currentTimeMillis()
        val todo = leer(c)
        val vivos = todo.filter { ahora - it.w < VIDA_MS }
        if (vivos.size != todo.size) escribir(c, vivos)
        return vivos.sortedByDescending { it.w }
    }

    /** Devuelve el motivo si no se pudo guardar, o null si se guardó. */
    @Synchronized fun guardar(c: Context, texto: String): String? {
        val t = texto.trim()
        if (t.isEmpty()) return "Está vacío"
        if (t.length > MAX_CHARS) return "Máximo 5 000 caracteres"
        val resto = lista(c).filter { it.t != t }.toMutableList()   // lo repetido sube arriba, no se duplica
        var w = System.currentTimeMillis()
        if (resto.any { it.w >= w }) w = resto.maxOf { it.w } + 1
        resto.add(Item(w, t))
        val ordenado = resto.sortedByDescending { it.w }.take(MAX_ITEMS)
        return if (escribir(c, ordenado)) null else "No se pudo cifrar en este teléfono"
    }

    @Synchronized fun borrar(c: Context, w: Long) { escribir(c, lista(c).filter { it.w != w }) }

    @Synchronized fun vaciar(c: Context) { escribir(c, emptyList()) }

    // ----------------------------------------------------------- página para el PC

    private val rnd = SecureRandom()
    @Volatile private var encendido = false
    @Volatile private var codigo = ""
    @Volatile private var desde = 0L
    private val sesiones = HashMap<String, Long>()
    private val fallos = HashMap<String, Pair<Int, Long>>()

    @Synchronized fun encender() {
        codigo = String.format("%06d", rnd.nextInt(1_000_000))
        desde = System.currentTimeMillis()
        sesiones.clear(); fallos.clear()
        encendido = true
    }

    @Synchronized fun apagar() { encendido = false; codigo = ""; sesiones.clear(); fallos.clear() }

    fun activo(): Boolean {
        if (encendido && System.currentTimeMillis() - desde > WEB_MS) apagar()
        return encendido
    }

    fun codigo(): String = codigo

    private fun esLocal(ip0: String): Boolean {
        val ip = ip0.trim().removePrefix("/").substringBefore('%')
        if (ip == "::1" || ip == "127.0.0.1") return true
        if (ip.contains(':')) { val m = ip.lowercase(); return m.startsWith("fe80") || m.startsWith("fc") || m.startsWith("fd") || m.startsWith("::ffff:192.168.") || m.startsWith("::ffff:10.") }
        val p = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31) || (p[0] == 169 && p[1] == 254)
    }

    private fun json(status: Int, o: JSONObject) = Reply(status, "application/json; charset=utf-8", o.toString())
    private fun err(status: Int, s: String) = json(status, JSONObject().put("e", s))

    /** `null` = 404 sin pistas (apagado, fuera de la red de la casa o ruta desconocida). Nada de lo que pasa aquí se anota en el `/log`. */
    @Synchronized fun handle(c: Context, method: String, uri: String, ip: String, header: (String) -> String?, param: (String) -> String?): Reply? {
        if (!activo() || !esLocal(ip)) return null
        val path = uri.substringBefore('?').trimEnd('/')
        if (path == "/portapapeles") return if (method == "GET") Reply(200, "text/html; charset=utf-8", PAGINA) else null
        if (!path.startsWith("/portapapeles/api/")) return null
        val op = path.removePrefix("/portapapeles/api/")
        val ahora = System.currentTimeMillis()
        if (op == "login") {
            if (method != "GET") return null
            val f = fallos[ip]
            if (f != null && f.first >= 5 && ahora < f.second) return err(429, "Demasiados intentos: espera " + ((f.second - ahora) / 60000 + 1) + " min")
            val dado = (param("c") ?: "").trim()
            if (codigo.isNotEmpty() && MessageDigest.isEqual(dado.toByteArray(), codigo.toByteArray())) {
                fallos.remove(ip)
                val t = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
                sesiones.values.removeAll { it < ahora }
                sesiones[t] = ahora + WEB_MS
                return json(200, JSONObject().put("t", t))
            }
            val n = (if (f != null && ahora < f.second + 300_000L) f.first else 0) + 1
            fallos[ip] = Pair(n, ahora + (if (n >= 5) 300_000L else 0L))
            return err(401, "Código incorrecto")
        }
        val tok = header("x-token") ?: ""
        val vence = sesiones[tok]
        if (vence == null || vence < ahora) return err(401, "Escribe el código otra vez")
        when (op) {
            "lista" -> {
                if (method != "GET") return null
                val a = JSONArray()
                for (it in lista(c)) a.put(JSONObject().put("w", it.w).put("t", it.t).put("m", (ahora - it.w) / 60000))
                return json(200, JSONObject().put("items", a))
            }
            "guardar" -> {
                if (method != "POST") return null
                val e = guardar(c, param("t") ?: "")
                return if (e == null) json(200, JSONObject().put("ok", true)) else err(400, e)
            }
            "borrar" -> {
                if (method != "POST") return null
                borrar(c, (param("i") ?: "").toLongOrNull() ?: return err(400, "No encontrado"))
                return json(200, JSONObject().put("ok", true))
            }
            "vaciar" -> {
                if (method != "POST") return null
                vaciar(c)
                return json(200, JSONObject().put("ok", true))
            }
        }
        return null
    }

    private const val PAGINA = """<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Portapapeles de la casa</title>
<style>
body{font-family:system-ui,sans-serif;max-width:640px;margin:0 auto;padding:16px;background:#14161a;color:#eee}
h2{margin:0 0 12px}input,textarea,button{font:inherit;border-radius:8px;border:1px solid #444;background:#1f2329;color:#eee;padding:10px;box-sizing:border-box}
textarea,input{width:100%}button{cursor:pointer;margin:6px 6px 6px 0}
.it{border:1px solid #333;border-radius:8px;padding:10px;margin:8px 0}.it pre{white-space:pre-wrap;word-break:break-word;margin:0 0 8px;font:inherit}
small{color:#9aa}#m{color:#fc6;min-height:1.2em}
</style></head><body>
<h2>📋 Portapapeles de la casa</h2><p id="m"></p>
<div id="a"><p>Escribe el código de 6 cifras que muestra el teléfono.</p><input id="c" inputmode="numeric" maxlength="6" autocomplete="off"><button id="go">Entrar</button></div>
<div id="b" hidden><textarea id="t" rows="4" maxlength="5000" placeholder="Pega aquí un texto o un enlace"></textarea><button id="add">Guardar</button><button id="clr">Vaciar todo</button><div id="l"></div><small>Se borra solo a las 24 horas. Solo se ve dentro de tu Wi-Fi.</small></div>
<script>
var tok="",g=function(i){return document.getElementById(i)};
function msg(s){g("m").textContent=s||""}
function api(p,o,cb){o=o||{};o.headers={"X-Token":tok,"Content-Type":"application/x-www-form-urlencoded"};
fetch("/portapapeles/api/"+p,o).then(function(r){return r.json().then(function(j){return[r.status,j]})}).then(function(a){
if(a[0]==401&&tok){tok="";g("a").hidden=false;g("b").hidden=true;msg("La sesión terminó: escribe el código otra vez")}
else if(a[0]!=200){msg(a[1].e||"Error")}else{msg("");cb(a[1])}}).catch(function(){msg("No se pudo hablar con el teléfono")})}
function post(p,body,cb){api(p,{method:"POST",body:body},cb)}
function lista(){api("lista",{},function(j){var l=g("l");l.textContent="";
j.items.forEach(function(it){var d=document.createElement("div");d.className="it";
var p=document.createElement("pre");p.textContent=it.t;
var s=document.createElement("small");s.textContent="hace "+it.m+" min";
var b1=document.createElement("button");b1.textContent="Copiar";
b1.onclick=function(){var x=document.createElement("textarea");x.value=it.t;document.body.appendChild(x);x.select();
try{document.execCommand("copy");msg("Copiado")}catch(e){msg("Selecciona el texto y cópialo a mano")}document.body.removeChild(x)};
var b2=document.createElement("button");b2.textContent="Borrar";b2.onclick=function(){post("borrar","i="+it.w,lista)};
d.appendChild(p);d.appendChild(b1);d.appendChild(b2);d.appendChild(s);l.appendChild(d)});
if(!j.items.length)l.textContent="No hay nada guardado."})}
g("go").onclick=function(){fetch("/portapapeles/api/login?c="+encodeURIComponent(g("c").value)).then(function(r){return r.json().then(function(j){return[r.status,j]})}).then(function(a){
if(a[0]==200){tok=a[1].t;g("a").hidden=true;g("b").hidden=false;msg("");lista()}else msg(a[1].e||"Error")}).catch(function(){msg("No se pudo hablar con el teléfono")})};
g("add").onclick=function(){var v=g("t").value;if(!v.trim()){msg("Escribe algo");return}post("guardar","t="+encodeURIComponent(v),function(){g("t").value="";lista()})};
g("clr").onclick=function(){if(confirm("¿Vaciar todo?"))post("vaciar","",lista)};
setInterval(function(){if(tok)lista()},15000);
</script></body></html>"""
}

// ----------------------------------------------------------- pantalla del teléfono

private fun resumen(t: String): String {
    val una = t.replace('\n', ' ').trim()
    return if (una.length > 60) una.take(60) + "…" else una
}

/** [PORTAPAPELES-1] Más › Portapapeles de la casa: lo guardado, guardar lo copiado, escribir, y encender la página del PC. */
internal fun MainActivity.mostrarPortapapeles(back: (() -> Unit)? = moreBack()) {
    if (Guest.isOn(this)) { toast("🔒 Modo invitado: no disponible"); return }
    val items = Portapapeles.lista(this)
    val etiquetas = ArrayList<String>()
    val acciones = ArrayList<() -> Unit>()
    val otraVez = { mostrarPortapapeles(back) }

    etiquetas.add("➕ Guardar lo que tengo copiado")
    acciones.add {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val t = try { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() } catch (e: Exception) { null }
        if (t.isNullOrBlank()) toast("No hay nada copiado") else toast(Portapapeles.guardar(this, t) ?: "Guardado (cifrado, 24 h)")
        otraVez()
    }
    etiquetas.add("✍ Escribir o pegar texto…")
    acciones.add { pedirTextoPortapapeles(otraVez) }
    for (it in items) {
        val min = (System.currentTimeMillis() - it.w) / 60000
        etiquetas.add("📄 " + resumen(it.t) + "\n    hace " + (if (min < 60) "$min min" else (min / 60).toString() + " h"))
        acciones.add { accionesPortapapeles(it, otraVez) }
    }
    if (Portapapeles.activo()) {
        val ip = getLocalIpAddress()
        val puerto = MediaServer.port()
        val dir = if (ip != null && puerto > 0) "http://$ip:$puerto/portapapeles" else "(sin dirección: conéctate al Wi-Fi)"
        etiquetas.add("🌐 PC encendido: " + dir + "\n    Código: " + Portapapeles.codigo() + " · toca para apagar")
        acciones.add { Portapapeles.apagar(); toast("Página del PC apagada"); otraVez() }
    } else {
        etiquetas.add("🌐 Abrir en el PC (enciende una página en tu Wi-Fi)")
        acciones.add { Portapapeles.encender(); otraVez() }
    }
    if (items.isNotEmpty()) {
        etiquetas.add("🗑 Vaciar todo")
        acciones.add { Portapapeles.vaciar(this); toast("Portapapeles vaciado"); otraVez() }
    }
    HojaAlerta(this).setTitle("Portapapeles de la casa")
        .setItems(etiquetas.toTypedArray<CharSequence>()) { _, i -> acciones[i]() }
        .setNegativeButton("Cerrar") { _, _ -> back?.invoke() }
        .setOnCancelListener { back?.invoke() }
        .show()
}

private fun MainActivity.pedirTextoPortapapeles(volver: () -> Unit) {
    val input = android.widget.EditText(this).apply {
        hint = "Texto o enlace (hasta 5 000 caracteres)"
        minLines = 3
        gravity = android.view.Gravity.TOP
    }
    val caja = android.widget.FrameLayout(this).apply { setPadding(48, 16, 48, 0); addView(input) }
    HojaAlerta(this).setTitle("Guardar en el portapapeles")
        .setView(caja)
        .setPositiveButton("Guardar") { _, _ -> toast(Portapapeles.guardar(this, input.text.toString()) ?: "Guardado (cifrado, 24 h)"); volver() }
        .setNegativeButton("Atrás") { _, _ -> volver() }
        .setOnCancelListener { volver() }
        .show()
}

private fun MainActivity.accionesPortapapeles(it: Portapapeles.Item, volver: () -> Unit) {
    val texto = it.t
    val enlace = Regex("https?://\\S+").matches(texto.trim())
    val et = ArrayList<String>()
    val ac = ArrayList<() -> Unit>()
    et.add("📋 Copiar en el teléfono")
    ac.add {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("CASTV", texto))
        toast("Copiado")
        volver()
    }
    if (enlace) {
        et.add("📺 Mostrar en la TV (reproducir el enlace)")
        ac.add { portapapelesAlTv(texto.trim()) }
    }
    et.add("📺 Ver el texto en la TV")   // [PORTAPAPELES-TV-1]
    ac.add { PortapapelesTv.mostrar(this, texto, volver) }
    et.add("🗑 Borrar")
    ac.add { Portapapeles.borrar(this, it.w); volver() }
    HojaAlerta(this).setTitle(resumen(texto))
        .setItems(et.toTypedArray<CharSequence>()) { _, i -> ac[i]() }
        .setNegativeButton("Atrás") { _, _ -> volver() }
        .setOnCancelListener { volver() }
        .show()
}
