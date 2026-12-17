package com.castv.app

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * [MANDO-WEB-1] Mando web: controlar la TV desde otro celular o la PC abriendo una página que sirve el propio teléfono.
 *
 * Seguridad (RED-1 no se debilita):
 *  - Apagado por defecto. Todo el estado vive solo en memoria: nunca va al respaldo, al repo ni al /log (R9).
 *  - Clave de 6 dígitos al azar, de un solo uso, que caduca a los 10 min (o al apagar o cerrar la app).
 *  - La clave se canjea por un token de sesión ligado a la IP (30 min sin uso, máximo 3 a la vez).
 *  - 5 claves malas desde una IP = esa IP bloqueada 5 min. Las órdenes tienen límite de ritmo.
 *  - Solo atiende `/mando` y `/mando/api/...`, y solo con el mando encendido. Nunca entrega archivos, listas, claves de Xtream ni el /log.
 *  - [PUENTE-1b] Lista las últimas grabaciones de cámaras (cámara, fecha y tamaño) y deja MANDARLAS A LA TV; el video nunca sale por esta página. Ids opacos de [GrabEnvio].
 *  - Cada orden pasa por [Bridge] (MainActivity), que usa TvController y los mismos caminos de envío de siempre (R15).
 *  - Es HTTP en la red local, sin HTTPS.
 */
object MandoWeb {
    const val CODE_TTL_MS = 10 * 60_000L
    const val SESSION_TTL_MS = 30 * 60_000L
    const val MAX_SESSIONS = 3
    const val MAX_FAILS = 5
    const val MAX_CODE_TRIES = 12   // tope total por clave (todas las IP juntas): después hay que pedir una nueva
    const val BLOCK_MS = 5 * 60_000L
    const val MIN_GAP_MS = 250L
    private const val MAX_URL = 2000

    /** Lo que el mando puede pedirle a la app. Lo implementa MainActivity; cada método se llama desde un hilo del servidor. */
    interface Bridge {
        fun status(): JSONObject
        fun playPause(): Boolean
        fun stop(): Boolean
        fun volume(delta: Int): Boolean
        fun toggleMute(): Boolean
        fun seek(deltaSec: Int): Boolean
        fun next(): Boolean
        /** Pares (id opaco, título). El id nunca es el enlace (puede llevar usuario y clave, R9). */
        fun recent(): List<Pair<String, String>>
        fun resend(id: String): Boolean
        fun sendLink(url: String): Boolean
    }

    class Reply(val status: Int, val mime: String, val body: String)

    private class Sess(val ip: String, var lastUse: Long, var lastCmd: Long)
    private class Fails(var count: Int, var blockedUntil: Long)

    @Volatile var bridge: Bridge? = null

    private val rnd = SecureRandom()
    private var on = false
    private var code: String? = null
    private var codeUntil = 0L
    private var codeTries = 0   // intentos malos con la clave actual, de cualquier IP
    private val sessions = HashMap<String, Sess>()
    private val fails = HashMap<String, Fails>()

    // ------------------------------------------------- estado (lo usa Ajustes)

    @Synchronized fun isOn(): Boolean = on

    /** Enciende el mando y crea una clave nueva. */
    @Synchronized fun turnOn(now: Long = System.currentTimeMillis()): String {
        on = true
        return makeCode(now)
    }

    /** Clave nueva (la anterior deja de valer). Solo con el mando encendido. */
    @Synchronized fun newCode(now: Long = System.currentTimeMillis()): String? = if (on) makeCode(now) else null

    private fun makeCode(now: Long): String {
        val c = String.format(java.util.Locale.ROOT, "%06d", rnd.nextInt(1_000_000))
        code = c
        codeUntil = now + CODE_TTL_MS
        codeTries = 0
        return c
    }

    /** La clave que todavía vale (para mostrarla en pantalla), o null si ya se usó o caducó. */
    @Synchronized fun currentCode(now: Long = System.currentTimeMillis()): String? =
        if (on && code != null && now < codeUntil) code else null

    @Synchronized fun codeLeftSec(now: Long = System.currentTimeMillis()): Int =
        if (currentCode(now) == null) 0 else ((codeUntil - now) / 1000L).toInt()

    @Synchronized fun sessionCount(now: Long = System.currentTimeMillis()): Int {
        purge(now)
        return sessions.size
    }

    /** Apaga el mando: se borran la clave, las sesiones y los bloqueos. */
    @Synchronized fun turnOff() {
        on = false
        code = null
        codeUntil = 0L
        sessions.clear()
        fails.clear()
    }

    private fun purge(now: Long) {
        val it = sessions.entries.iterator()
        while (it.hasNext()) if (now - it.next().value.lastUse > SESSION_TTL_MS) it.remove()
        if (code != null && now >= codeUntil) code = null
    }

    private fun sameText(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    private fun newToken(): String {
        val b = ByteArray(24)
        rnd.nextBytes(b)
        val sb = StringBuilder()
        for (x in b) sb.append(String.format(java.util.Locale.ROOT, "%02x", x.toInt() and 0xff))
        return sb.toString()
    }

    private fun json(status: Int, ok: Boolean, msg: String, extra: JSONObject? = null): Reply {
        val o = extra ?: JSONObject()
        o.put("ok", ok)
        o.put("msg", msg)
        return Reply(status, "application/json; charset=utf-8", o.toString())
    }

    // ------------------------------------------------- entrada y salida

    /**
     * Atiende una petición a `/mando...`. `header` y `param` leen cabeceras (en minúsculas) y parámetros de la petición.
     * Devuelve null si el mando está apagado (el servidor responde 404 «No encontrado», sin pistas).
     */
    fun handle(method: String, uri: String, ip: String, header: (String) -> String?, param: (String) -> String?,
               now: Long = System.currentTimeMillis()): Reply? {
        val path = uri.trimEnd('/')
        // [FIESTA-27a] los invitados tienen su propia clave y no dependen de que el mando esté encendido
        if (path == "/mando/fiesta" || path.startsWith("/mando/fiesta/")) return Party.handle(method, path, ip, header, param)
        synchronized(this) { if (!on) return null }
        if (path == "/mando") {
            if (method != "GET") return null
            return Reply(200, "text/html; charset=utf-8", PAGE)
        }
        if (path == "/mando/api/login") return if (method == "POST") login(ip, header("x-mando-code") ?: "", now) else null
        if (!path.startsWith("/mando/api/")) return null
        val token = header("x-mando-token") ?: ""
        val busy = synchronized(this) { blockedLeft(ip, now) }
        if (busy > 0) return json(429, false, "Demasiados intentos. Espera $busy min.")
        val gap = synchronized(this) { sessionState(token, ip, now, path == "/mando/api/status") }
        if (gap == 401) return json(401, false, "Sesión caducada. Escribe la clave de nuevo.")
        if (gap == 429) return json(429, false, "Más despacio.")
        val br = bridge ?: return json(503, false, "Abre CASTV en el teléfono.")
        return try {
            when (path) {
                "/mando/api/status" -> if (method == "GET") json(200, true, "", br.status()) else null
                "/mando/api/recent" -> if (method == "GET") {
                    val arr = JSONArray()
                    for ((id, t) in br.recent()) arr.put(JSONObject().put("id", id).put("t", t))
                    json(200, true, "", JSONObject().put("list", arr))
                } else null
                "/mando/api/grabs" -> if (method == "GET") grabaciones() else null   // [PUENTE-1b]
                "/mando/api/cmd" -> if (method == "POST") command(br, param("c") ?: "", param("v") ?: "") else null
                else -> null
            }
        } catch (e: Exception) {
            DebugLog.err("MANDO", e)
            json(500, false, "No se pudo hacer eso.")
        }
    }

    /** Minutos que le quedan a una IP bloqueada (0 = no está bloqueada). Llamar con el candado. */
    private fun blockedLeft(ip: String, now: Long): Int {
        val f = fails[ip] ?: return 0
        if (f.blockedUntil <= now) return 0
        return (((f.blockedUntil - now) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    /** 200 = sesión válida; 401 = token malo o caducado; 429 = órdenes demasiado seguidas. Llamar con el candado. */
    private fun sessionState(token: String, ip: String, now: Long, isStatus: Boolean): Int {
        purge(now)
        val s = sessions[token] ?: return 401
        if (s.ip != ip) return 401
        if (!isStatus) {
            if (now - s.lastCmd < MIN_GAP_MS) return 429
            s.lastCmd = now
        }
        s.lastUse = now
        return 200
    }

    private fun login(ip: String, tried: String, now: Long): Reply {
        var tok: String? = null
        synchronized(this) {
            purge(now)
            val left = blockedLeft(ip, now)
            if (left > 0) return json(429, false, "Demasiados intentos. Espera $left min.")
            val good = code
            val ok = good != null && now < codeUntil && tried.length == 6 && sameText(tried, good)
            if (!ok) {
                if (good != null && ++codeTries >= MAX_CODE_TRIES) {
                    code = null
                    DebugLog.add("MANDO: la clave se anuló por demasiados intentos")
                }
                val f = fails.getOrPut(ip) { Fails(0, 0L) }
                f.count++
                if (f.count >= MAX_FAILS) {
                    f.count = 0
                    f.blockedUntil = now + BLOCK_MS
                    DebugLog.add("MANDO: $ip bloqueada 5 min por claves malas")
                    return json(429, false, "Demasiados intentos. Espera 5 min.")
                }
                return json(401, false, if (good == null || now >= codeUntil) "La clave caducó. Pide una nueva en el teléfono." else "Clave incorrecta.")
            }
            if (sessions.size >= MAX_SESSIONS) return json(409, false, "Ya hay $MAX_SESSIONS dispositivos conectados. Pide una clave nueva tras cerrar uno.")
            fails.remove(ip)
            code = null   // de un solo uso
            val nt = newToken()
            sessions[nt] = Sess(ip, now, 0L)
            tok = nt
        }
        val t = tok ?: return json(500, false, "No se pudo entrar.")
        DebugLog.add("MANDO: dispositivo conectado ($ip)")
        return json(200, true, "", JSONObject().put("token", t))
    }

    /** [PUENTE-1b] Las últimas 20 grabaciones terminadas: id opaco (clave de [GrabEnvio]) y texto «cámara · fecha · tamaño». */
    private fun grabaciones(): Reply {
        val ctx = MediaServer.appContext() ?: return json(503, false, "Abre CASTV en el teléfono.")
        val raiz = Grabaciones.raiz(ctx)
        val arr = JSONArray()
        for ((f, cam) in Grabaciones.recientes(ctx, 20)) {
            val id = GrabEnvio.registrar(raiz, f) ?: continue
            arr.put(JSONObject().put("id", id).put("t", cam + " · " + Grabaciones.fechaDe(f) + " · " + GrabReglas.tamano(f.length())))
        }
        return json(200, true, "", JSONObject().put("list", arr))
    }

    /** [PUENTE-1b] Manda a la TV el trozo de esa clave. La clave no se anota en el /log. */
    private fun mandarGrabacion(id: String): Boolean {
        if (!GrabEnvio.claveValida(id)) return false
        val ctx = MediaServer.appContext() ?: return false
        val f = GrabEnvio.buscar(Grabaciones.raiz(ctx), id) ?: return false
        return Grabaciones.mandarALaTv(ctx, f) == null
    }

    private fun command(br: Bridge, c: String, v: String): Reply {
        val ok: Boolean = when (c) {
            "playpause" -> br.playPause()
            "stop" -> br.stop()
            "volup" -> br.volume(+5)
            "voldown" -> br.volume(-5)
            "mute" -> br.toggleMute()
            "back10" -> br.seek(-10)
            "fwd10" -> br.seek(+10)
            "next" -> br.next()
            "resend" -> if (v.isEmpty() || v.length > 16) false else br.resend(v)
            "grab" -> mandarGrabacion(v)   // [PUENTE-1b]
            "link" -> {
                val u = v.trim()
                if (u.length > MAX_URL || !(u.startsWith("http://") || u.startsWith("https://"))) return json(200, false, "Pega un enlace que empiece con http:// o https://")
                br.sendLink(u)
            }
            else -> return json(200, false, "Orden desconocida.")
        }
        DebugLog.add("MANDO: orden $c" + if (ok) "" else " (no se pudo)")   // nunca el enlace (R9)
        return json(200, ok, if (ok) "Listo" else "No se pudo (¿hay una TV y algo sonando?)")
    }

    // ------------------------------------------------- la página (una sola, móvil y PC)

    private val PAGE = """<!doctype html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CASTV · Mando</title>
<style>
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,sans-serif;background:#10131a;color:#e8eaf0}
main{max-width:460px;margin:0 auto;padding:16px}
h1{font-size:18px;margin:4px 0 12px}
.card{background:#1a1f2b;border-radius:14px;padding:14px;margin-bottom:12px}
.muted{color:#9aa3b5;font-size:13px}
#title{font-size:17px;font-weight:600;word-break:break-word}
.row{display:flex;gap:8px;margin-top:10px}
button{flex:1;min-height:52px;border:0;border-radius:12px;background:#2a3142;color:#e8eaf0;font-size:20px}
button:active{background:#3a4560}
button.main{background:#4f8cff;color:#fff}
input{width:100%;min-height:48px;border-radius:10px;border:1px solid #34405a;background:#10131a;color:#e8eaf0;font-size:18px;padding:0 12px}
#code{text-align:center;letter-spacing:6px;font-size:24px}
#msg{min-height:20px;margin-top:6px}
.item{display:block;width:100%;text-align:left;font-size:15px;min-height:44px;margin-top:6px;padding:8px 12px}
.small button{font-size:15px;min-height:44px}
</style></head><body><main>
<h1>📺 CASTV · Mando</h1>
<div id="login" class="card">
<div class="muted">Escribe la clave de 6 dígitos que se ve en el teléfono (Ajustes › Red › Mando web).</div>
<div class="row"><input id="code" inputmode="numeric" maxlength="6" autocomplete="off" placeholder="000000"></div>
<div class="row"><button class="main" id="go">Entrar</button></div>
<div id="lmsg" class="muted"></div>
<div class="muted" style="margin-top:8px">Conexión sin cifrar dentro de tu Wi-Fi. Solo manda órdenes a la TV.</div>
</div>
<div id="app" style="display:none">
<div class="card"><div id="title">—</div><div id="info" class="muted"></div>
<div class="row"><button data-c="back10">⏪ 10</button><button data-c="playpause" class="main">⏯</button><button data-c="stop">⏹</button><button data-c="fwd10">10 ⏩</button></div>
<div class="row"><button data-c="voldown">🔉 −</button><button data-c="mute">🔇</button><button data-c="volup">🔊 +</button><button data-c="next">⏭</button></div>
<div id="msg" class="muted"></div></div>
<div class="card"><div class="muted">Mandar un enlace a la TV</div>
<div class="row"><input id="url" placeholder="https://..." autocomplete="off"></div>
<div class="row small"><button id="send">Enviar a la TV</button></div></div>
<div class="card"><div class="muted">Últimos envíos</div><div id="recent"></div></div>
<div class="card"><div class="muted">Grabaciones de cámaras (se mandan a la TV; el video no sale de aquí)</div><div id="grabs"></div>
<div class="row small"><button id="rg">Actualizar lista</button></div></div>
</div>
</main>
<script>
var tok=null;
try{tok=sessionStorage.getItem('mt');}catch(e){}
function show(on){document.getElementById('login').style.display=on?'none':'block';document.getElementById('app').style.display=on?'block':'none';}
function say(id,t){document.getElementById(id).textContent=t||'';}
function call(path,method,headers){
  headers=headers||{};
  if(tok)headers['x-mando-token']=tok;
  return fetch(path,{method:method,headers:headers,cache:'no-store'}).then(function(r){
    return r.json().then(function(j){
      if(r.status===401&&tok){tok=null;try{sessionStorage.removeItem('mt');}catch(e){}show(false);say('lmsg',j.msg);}
      return j;
    });
  });
}
function fmt(s){s=Math.max(0,s|0);var m=(s/60)|0,x=s%60;return m+':'+(x<10?'0':'')+x;}
function refresh(){
  if(!tok)return;
  call('/mando/api/status','GET').then(function(j){
    if(!j||!j.ok)return;
    say('title',j.title||'Nada sonando');
    var t=[];
    if(!j.hasTv)t.push('Sin TV elegida');else if(j.tv)t.push(j.tv);
    if(j.dur>0)t.push(fmt(j.pos)+' / '+fmt(j.dur));else if(j.live)t.push('En vivo');
    if(j.hasTv)t.push('Vol '+j.vol);
    say('info',t.join(' · '));
  }).catch(function(){});
}
function loadRecent(){
  call('/mando/api/recent','GET').then(function(j){
    var box=document.getElementById('recent');box.textContent='';
    if(!j||!j.ok||!j.list||!j.list.length){box.textContent='Aún no hay envíos.';box.className='muted';return;}
    box.className='';
    j.list.forEach(function(e){
      var b=document.createElement('button');b.className='item';b.textContent=e.t;
      b.onclick=function(){cmd('resend',e.id);};box.appendChild(b);
    });
  }).catch(function(){});
}
function loadGrabs(){
  call('/mando/api/grabs','GET').then(function(j){
    var box=document.getElementById('grabs');box.textContent='';
    if(!j||!j.ok||!j.list||!j.list.length){box.textContent='No hay grabaciones.';box.className='muted';return;}
    box.className='';
    j.list.forEach(function(e){
      var b=document.createElement('button');b.className='item';b.textContent='🎥 '+e.t;
      b.onclick=function(){cmd('grab',e.id);};box.appendChild(b);
    });
  }).catch(function(){});
}
function cmd(c,v){
  var q='/mando/api/cmd?c='+encodeURIComponent(c)+(v?'&v='+encodeURIComponent(v):'');
  call(q,'POST').then(function(j){say('msg',j&&j.msg);setTimeout(refresh,600);setTimeout(function(){say('msg','');},2500);}).catch(function(){say('msg','Sin conexión con el teléfono.');});
}
document.querySelectorAll('button[data-c]').forEach(function(b){b.onclick=function(){cmd(b.getAttribute('data-c'));};});
document.getElementById('rg').onclick=loadGrabs;
document.getElementById('send').onclick=function(){var u=document.getElementById('url');if(u.value.trim()){cmd('link',u.value.trim());u.value='';setTimeout(loadRecent,1500);}};
document.getElementById('go').onclick=function(){
  var c=document.getElementById('code').value.trim();
  fetch('/mando/api/login',{method:'POST',headers:{'x-mando-code':c},cache:'no-store'}).then(function(r){return r.json();}).then(function(j){
    if(j.ok){tok=j.token;try{sessionStorage.setItem('mt',tok);}catch(e){}say('lmsg','');show(true);refresh();loadRecent();loadGrabs();}
    else say('lmsg',j.msg);
  }).catch(function(){say('lmsg','No se pudo conectar con el teléfono.');});
};
if(tok){show(true);refresh();loadRecent();loadGrabs();}
setInterval(refresh,2000);
</script></body></html>"""
}
