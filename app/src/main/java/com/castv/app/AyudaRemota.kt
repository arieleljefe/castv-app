package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * [AYUDA-REMOTA-1] Un familiar guía y configura CASTV desde su navegador.
 * Apagada por defecto y todo en memoria (nunca al respaldo ni al /log). Código de 6 dígitos (10 min, un uso, 5 fallos y se anula),
 * permiso del dueño en el teléfono, un solo ayudante atado a su IP y caducidad fija. Solo direcciones de casa o de VPN.
 * El ayudante no ve listas, cámaras, claves ni archivos: solo estado básico, mensajes y dos ajustes si el dueño los permite.
 */
object AyudaRemota {
    private const val CODE_MS = 10 * 60_000L
    private val rnd = SecureRandom()
    private var code: String? = null
    private var codeUntil = 0L
    private var fails = 0
    private var minutes = 30
    private var token: String? = null
    private var ip = ""
    private var until = 0L
    private var approved = false
    private var canConfig = false
    private var lastMsg = 0L
    private val messages = ArrayList<String>()

    @Synchronized fun start(min: Int, config: Boolean) {
        stop()
        minutes = min
        canConfig = config
        code = String.format(java.util.Locale.ROOT, "%06d", rnd.nextInt(1_000_000))
        codeUntil = System.currentTimeMillis() + CODE_MS
    }

    @Synchronized fun stop() {
        code = null; token = null; approved = false; ip = ""; until = 0L; fails = 0
        messages.clear()
    }

    private fun purge() {
        val now = System.currentTimeMillis()
        if (code != null && now >= codeUntil) code = null
        if (token != null && now >= until) stop()
    }

    @Synchronized fun approve() {
        purge()
        if (token == null) return
        approved = true
        until = System.currentTimeMillis() + minutes * 60_000L
    }

    @Synchronized fun active(): Boolean { purge(); return code != null || token != null }
    @Synchronized fun waiting(): Boolean { purge(); return token != null && !approved }

    @Synchronized fun describe(): String {
        purge()
        val left = ((until - System.currentTimeMillis()) / 60_000L) + 1
        val t = when {
            code != null -> "Código: $code\nVale 10 minutos y un solo uso."
            token != null && !approved -> "Alguien escribió bien el código y espera tu permiso."
            token != null -> "Tu familiar está conectado. Quedan $left min."
            else -> "Apagada."
        }
        return if (messages.isEmpty()) t else t + "\n\nMensajes:\n" + messages.joinToString("\n") { "• $it" }
    }

    /** Direcciones para dar al familiar: la de casa y la de la VPN, si la hay. */
    fun addresses(port: Int): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.flatMap { n ->
            n.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                .filter { CamRemoto.esPrivada(it) }
                .map { (if (n.name.startsWith("tun") || n.name.startsWith("wg")) "Por VPN: " else "En casa: ") + "http://$it:$port/ayuda" }
        }
    } catch (e: Exception) { emptyList() }

    private fun reply(status: Int, msg: String, extra: JSONObject = JSONObject()) =
        MandoWeb.Reply(status, "application/json; charset=utf-8", extra.put("msg", msg).toString())

    /** null = 404 sin pistas (apagada, dirección de internet o ruta desconocida). */
    fun handle(method: String, uri: String, remote: String, header: (String) -> String?, param: (String) -> String?): MandoWeb.Reply? {
        val from = NetGuard.clean(remote)
        if (!(from.startsWith("127.") || CamRemoto.esPrivada(from))) return null
        val path = uri.trimEnd('/')
        synchronized(this) {
            if (!active()) return null
            if (path == "/ayuda" && method == "GET") return MandoWeb.Reply(200, "text/html; charset=utf-8", PAGE)
            if (path == "/ayuda/api/login" && method == "POST") return login(from, header("x-ayuda-code") ?: "")
            val t = token ?: return reply(401, "La sesión terminó.")
            val sent = header("x-ayuda-token") ?: ""
            if (from != ip || !MessageDigest.isEqual(sent.toByteArray(), t.toByteArray())) return reply(401, "La sesión terminó.")
            if (!approved) return reply(200, "Esperando que acepten en el teléfono…")
            val ctx = MediaServer.appContext() ?: return reply(503, "Abre CASTV en el teléfono.")
            if (path == "/ayuda/api/status" && method == "GET") return status(ctx)
            if (path != "/ayuda/api/cmd" || method != "POST") return null
            val v = param("v") ?: ""
            when (param("c")) {
                "msg" -> {
                    val text = v.trim().take(200)
                    val now = System.currentTimeMillis()
                    if (text.isEmpty()) return reply(400, "Escribe algo.")
                    if (now - lastMsg < 2000) return reply(429, "Más despacio.")
                    lastMsg = now
                    messages.add(text)
                    if (messages.size > 5) messages.removeAt(0)
                    notify(ctx, "Mensaje de tu familiar", text)
                    return reply(200, "Enviado.")
                }
                "dups", "favs" -> {
                    if (!canConfig) return reply(400, "El dueño no permitió cambiar ajustes.")
                    if (param("c") == "dups") Store.hideDups = v == "1" else Store.favStart = v == "1"
                    notify(ctx, "Ayuda remota", "Tu familiar cambió un ajuste.")
                    return status(ctx)
                }
                else -> return null
            }
        }
        return null
    }

    private fun login(from: String, tried: String): MandoWeb.Reply {
        val good = code ?: return reply(401, "El código caducó o ya se usó.")
        if (!MessageDigest.isEqual(tried.toByteArray(), good.toByteArray())) {
            if (++fails >= 5) code = null
            return reply(401, "Código incorrecto.")
        }
        code = null
        ip = from
        until = System.currentTimeMillis() + CODE_MS
        val b = ByteArray(24).also { rnd.nextBytes(it) }
        val t = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        token = t
        MediaServer.appContext()?.let { notify(it, "Ayuda remota", "Piden conectarse. Toca para aceptar o rechazar.") }
        return reply(200, "Esperando que acepten en el teléfono…", JSONObject().put("token", t))
    }

    private fun status(ctx: Context): MandoWeb.Reply {
        val version = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" }
        val info = JSONArray().put("CASTV $version · Android ${Build.VERSION.RELEASE}")
            .put(if (TvController.tvIp != null) "Hay una TV elegida" else "No hay TV elegida")
        return reply(200, "Conectado.", JSONObject().put("info", info).put("config", canConfig)
            .put("dups", Store.hideDups).put("favs", Store.favStart))
    }

    private fun notify(ctx: Context, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("ayuda", "Ayuda remota", NotificationManager.IMPORTANCE_HIGH))
            @Suppress("DEPRECATION")
            val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, "ayuda") else android.app.Notification.Builder(ctx)
            val open = Intent(ctx, SettingsActivity::class.java).putExtra("ayuda_remota", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            nm.notify(7741, b.setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text)
                .setContentIntent(PendingIntent.getActivity(ctx, 7741, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build())
        } catch (e: Exception) { DebugLog.err("AYUDA-REMOTA aviso", e) }
    }

    private val PAGE = """<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Ayuda CASTV</title><style>body{font:17px sans-serif;background:#111;color:#eee;margin:16px}input,button{font:inherit;padding:10px;margin:4px 0;width:100%;box-sizing:border-box}</style></head><body>
<h2>Ayuda remota de CASTV</h2><p id="m">Escribe el código.</p>
<div id="a"><input id="c" inputmode="numeric" maxlength="6"><button onclick="entrar()">Entrar</button></div>
<div id="b" hidden><p id="i"></p><input id="t" maxlength="200" placeholder="Mensaje para guiarle"><button onclick="cmd('msg',t.value)">Enviar mensaje</button>
<div id="g" hidden><button id="d" onclick="cmd('dups',this.dataset.v)"></button><button id="f" onclick="cmd('favs',this.dataset.v)"></button></div></div>
<script>
let k='',T=null;const q=id=>document.getElementById(id);
async function api(p,o){const r=await fetch('/ayuda/api/'+p,o);const j=await r.json();q('m').textContent=j.msg;if(r.status==401&&k){k='';clearInterval(T);q('b').hidden=true;q('a').hidden=false}return j}
function pinta(j){if(!j.info)return;q('b').hidden=false;q('i').textContent=j.info.join(' · ');q('g').hidden=!j.config;
for(const [id,v,n] of [['d',j.dups,'Ocultar duplicados'],['f',j.favs,'Empezar en favoritos']]){q(id).textContent=n+': '+(v?'sí':'no');q(id).dataset.v=v?'0':'1'}}
async function ver(){try{pinta(await api('status',{headers:{'x-ayuda-token':k}}))}catch(e){q('m').textContent='Sin conexión con el teléfono.'}}
async function entrar(){const j=await api('login',{method:'POST',headers:{'x-ayuda-code':q('c').value}});if(j.token){k=j.token;q('a').hidden=true;T=setInterval(ver,3000)}}
async function cmd(c,v){const j=await api('cmd?c='+c+'&v='+encodeURIComponent(v),{method:'POST',headers:{'x-ayuda-token':k}});pinta(j);if(c=='msg')q('t').value=''}
</script></body></html>"""
}
