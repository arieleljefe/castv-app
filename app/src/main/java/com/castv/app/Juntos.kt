package com.castv.app

import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * [JUNTOS-25] «Ver juntos»: otro teléfono de la casa abre una página del propio teléfono y ve el mismo video, con pausa,
 * seguir y saltos sincronizados. Solo manda CASTV; el otro solo mira.
 *
 * Seguridad (RED-1 no se debilita; mismo molde que [MandoWeb]):
 *  - Apagado por defecto. Todo el estado vive en memoria: nunca va al respaldo ni al /log (R9).
 *  - Clave de 6 dígitos al azar, de un solo uso, que caduca a los 10 min. Se canjea por un token ligado a la IP (30 min sin uso, máx. 4).
 *  - 5 claves malas desde una IP = esa IP bloqueada 5 min. Se apaga solo a las 2 horas, al terminar o al cerrar la app.
 *  - Solo atiende `/juntos`, `/juntos/api/...` y `/juntos/media/<token>/<n>`, y esta última entrega únicamente el video que se está compartiendo
 *    (nunca listas, archivos sueltos, claves de Xtream ni el /log). Es HTTP en la red local, sin HTTPS.
 */
object Juntos {
    const val CODE_TTL_MS = 10 * 60_000L
    const val SESSION_TTL_MS = 30 * 60_000L
    const val AUTO_OFF_MS = 2 * 60 * 60_000L
    const val MAX_SESSIONS = 4
    const val MAX_FAILS = 5
    const val MAX_CODE_TRIES = 12
    const val BLOCK_MS = 5 * 60_000L

    private class Sess(val ip: String, var lastUse: Long)
    private class Fails(var count: Int, var blockedUntil: Long)

    private val rnd = SecureRandom()
    private var on = false
    private var onAt = 0L
    private var code: String? = null
    private var codeUntil = 0L
    private var codeTries = 0
    private val sessions = HashMap<String, Sess>()
    private val fails = HashMap<String, Fails>()

    // lo que se comparte ahora (lo publica el reproductor de video)
    private var srcId = 0L
    private var srcMime = ""
    private var srcTitle = ""
    private var srcVer = 0
    private var posMs = 0
    private var durMs = 0
    private var playing = false
    private var at = 0L

    // ------------------------------------------------- estado (lo usa MainActivity)

    @Synchronized fun isOn(now: Long = System.currentTimeMillis()): Boolean {
        if (on && now - onAt >= AUTO_OFF_MS) stopLocked()
        return on
    }

    /** Enciende «Ver juntos» y crea una clave nueva. */
    @Synchronized fun start(now: Long = System.currentTimeMillis()): String {
        if (!on) { on = true; onAt = now; sessions.clear(); fails.clear() }
        return makeCode(now)
    }

    /** Clave nueva (la anterior deja de valer). Solo encendido. */
    @Synchronized fun newCode(now: Long = System.currentTimeMillis()): String? = if (isOn(now)) makeCode(now) else null

    private fun makeCode(now: Long): String {
        val c = String.format(java.util.Locale.ROOT, "%06d", rnd.nextInt(1_000_000))
        code = c
        codeUntil = now + CODE_TTL_MS
        codeTries = 0
        return c
    }

    @Synchronized fun currentCode(now: Long = System.currentTimeMillis()): String? =
        if (isOn(now) && code != null && now < codeUntil) code else null

    @Synchronized fun sessionCount(now: Long = System.currentTimeMillis()): Int {
        purge(now)
        return sessions.size
    }

    @Synchronized fun sharing(): Boolean = on && srcId != 0L

    @Synchronized fun stop() = stopLocked()

    private fun stopLocked() {
        on = false
        code = null
        codeUntil = 0L
        sessions.clear()
        fails.clear()
        srcId = 0L; srcMime = ""; srcTitle = ""; srcVer = 0
        posMs = 0; durMs = 0; playing = false
    }

    // ------------------------------------------------- lo publica el reproductor

    /** El reproductor de video dice qué suena y en qué punto. Barato: sin «Ver juntos» no hace nada. */
    @Synchronized fun publish(id: Long, mime: String, title: String, pos: Int, dur: Int, isPlaying: Boolean, now: Long = System.currentTimeMillis()) {
        if (!on || id == 0L) return
        if (id != srcId) { srcId = id; srcMime = mime; srcVer++ }
        srcTitle = title
        posMs = pos.coerceAtLeast(0)
        durMs = dur.coerceAtLeast(0)
        playing = isPlaying
        at = now
    }

    /** El reproductor se cerró: ya no hay nada que compartir (la sesión sigue por si empieza otro video). */
    @Synchronized fun clearSource() {
        srcId = 0L; srcMime = ""; srcTitle = ""; playing = false
        srcVer++
    }

    // ------------------------------------------------- entrada y salida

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

    private fun json(status: Int, ok: Boolean, msg: String, extra: JSONObject? = null): MandoWeb.Reply {
        val o = extra ?: JSONObject()
        o.put("ok", ok)
        o.put("msg", msg)
        return MandoWeb.Reply(status, "application/json; charset=utf-8", o.toString())
    }

    private fun blockedLeft(ip: String, now: Long): Int {
        val f = fails[ip] ?: return 0
        if (f.blockedUntil <= now) return 0
        return (((f.blockedUntil - now) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    /**
     * Atiende `/juntos` (página) y `/juntos/api/...` (login y estado). Devuelve null si «Ver juntos» está apagado
     * (el servidor responde 404 «No encontrado», sin pistas). `/juntos/media/...` va por [mediaFor].
     */
    fun handle(method: String, uri: String, ip: String, header: (String) -> String?, now: Long = System.currentTimeMillis()): MandoWeb.Reply? {
        val path = uri.substringBefore('?').trimEnd('/')
        synchronized(this) { if (!isOn(now)) return null }
        if (path == "/juntos") {
            if (method != "GET") return null
            return MandoWeb.Reply(200, "text/html; charset=utf-8", PAGE)
        }
        if (path == "/juntos/api/login") return if (method == "POST") login(ip, header("x-juntos-code") ?: "", now) else null
        if (path != "/juntos/api/state" || method != "GET") return null
        synchronized(this) {
            val busy = blockedLeft(ip, now)
            if (busy > 0) return json(429, false, "Demasiados intentos. Espera $busy min.")
            purge(now)
            val s = sessions[header("x-juntos-token") ?: ""]
            if (s == null || s.ip != ip) return json(401, false, "Sesión caducada. Escribe la clave de nuevo.")
            s.lastUse = now
            val o = JSONObject()
            o.put("has", srcId != 0L)
            o.put("ver", srcVer)
            o.put("title", srcTitle)
            o.put("playing", playing)
            o.put("dur", durMs / 1000.0)
            val p = if (playing) posMs + (now - at).coerceIn(0L, 5_000L) else posMs.toLong()
            o.put("pos", p / 1000.0)
            return json(200, true, "", o)
        }
    }

    /** Para `/juntos/media/<token>/<n>`: (id del video, tipo) si la sesión es buena y se pide el video que se está compartiendo. */
    @Synchronized fun mediaFor(token: String, ver: Int, ip: String, now: Long = System.currentTimeMillis()): Pair<Long, String>? {
        if (!isOn(now)) return null
        purge(now)
        val s = sessions[token] ?: return null
        if (s.ip != ip) return null
        if (srcId == 0L || ver != srcVer) return null
        s.lastUse = now
        return Pair(srcId, srcMime)
    }

    private fun login(ip: String, tried: String, now: Long): MandoWeb.Reply {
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
                    DebugLog.add("JUNTOS: la clave se anuló por demasiados intentos")
                }
                val f = fails.getOrPut(ip) { Fails(0, 0L) }
                f.count++
                if (f.count >= MAX_FAILS) {
                    f.count = 0
                    f.blockedUntil = now + BLOCK_MS
                    DebugLog.add("JUNTOS: $ip bloqueada 5 min por claves malas")
                    return json(429, false, "Demasiados intentos. Espera 5 min.")
                }
                return json(401, false, if (good == null || now >= codeUntil) "La clave caducó. Pide una nueva en el teléfono." else "Clave incorrecta.")
            }
            if (sessions.size >= MAX_SESSIONS) return json(409, false, "Ya hay $MAX_SESSIONS dispositivos viendo. Pide una clave nueva tras cerrar uno.")
            fails.remove(ip)
            code = null   // de un solo uso
            val nt = newToken()
            sessions[nt] = Sess(ip, now)
            tok = nt
        }
        val t = tok ?: return json(500, false, "No se pudo entrar.")
        DebugLog.add("JUNTOS: dispositivo conectado ($ip)")
        return json(200, true, "", JSONObject().put("token", t))
    }

    // ------------------------------------------------- la página

    private val PAGE = """<!doctype html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CASTV · Ver juntos</title>
<style>
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,sans-serif;background:#10131a;color:#e8eaf0}
main{max-width:640px;margin:0 auto;padding:16px}
h1{font-size:18px;margin:4px 0 12px}
.card{background:#1a1f2b;border-radius:14px;padding:14px;margin-bottom:12px}
.muted{color:#9aa3b5;font-size:13px}
.row{display:flex;gap:8px;margin-top:10px}
button{flex:1;min-height:52px;border:0;border-radius:12px;background:#4f8cff;color:#fff;font-size:18px}
input{width:100%;min-height:48px;border-radius:10px;border:1px solid #34405a;background:#10131a;color:#e8eaf0;font-size:18px;padding:0 12px}
#code{text-align:center;letter-spacing:6px;font-size:24px}
video{width:100%;background:#000;border-radius:10px;max-height:60vh}
#title{font-size:16px;font-weight:600;word-break:break-word;margin-bottom:8px}
</style></head><body><main>
<h1>👥 CASTV · Ver juntos</h1>
<div id="login" class="card">
<div class="muted">Escribe la clave de 6 dígitos que se ve en el teléfono (Más › Ver juntos).</div>
<div class="row"><input id="code" inputmode="numeric" maxlength="6" autocomplete="off" placeholder="000000"></div>
<div class="row"><button id="go">Entrar</button></div>
<div id="lmsg" class="muted"></div>
<div class="muted" style="margin-top:8px">Conexión sin cifrar dentro de tu Wi-Fi. Solo puedes mirar: quien manda es el otro teléfono.</div>
</div>
<div id="app" class="card" style="display:none">
<div id="title">Esperando a que empiece un video…</div>
<video id="v" playsinline controlslist="nodownload noremoteplayback nofullscreen" disablepictureinpicture></video>
<div class="row"><button id="join">▶ Unirme</button></div>
<div id="info" class="muted" style="margin-top:8px"></div>
</div>
</main>
<script>
var tok=null,ver=-1,joined=false,v=document.getElementById('v');
try{tok=sessionStorage.getItem('jt');}catch(e){}
function show(on){document.getElementById('login').style.display=on?'none':'block';document.getElementById('app').style.display=on?'block':'none';}
function say(id,t){document.getElementById(id).textContent=t||'';}
function fmt(s){s=Math.max(0,s|0);var m=(s/60)|0,x=s%60;return m+':'+(x<10?'0':'')+x;}
v.controls=false;
document.getElementById('join').onclick=function(){joined=true;this.style.display='none';v.play().catch(function(){});};
function tick(){
  if(!tok)return;
  fetch('/juntos/api/state',{headers:{'x-juntos-token':tok},cache:'no-store'}).then(function(r){
    return r.json().then(function(j){
      if(r.status===401){tok=null;try{sessionStorage.removeItem('jt');}catch(e){}show(false);say('lmsg',j.msg);return;}
      if(!j.ok)return;
      if(!j.has){say('title','Esperando a que empiece un video…');if(!v.paused)v.pause();ver=j.ver;v.removeAttribute('src');return;}
      say('title',j.title);
      if(j.ver!==ver){ver=j.ver;v.src='/juntos/media/'+tok+'/'+ver;v.load();}
      var d=v.currentTime-j.pos;
      if(joined){
        if(Math.abs(d)>1.5||(!j.playing&&Math.abs(d)>0.3)){try{v.currentTime=j.pos;}catch(e){}}
        if(j.playing&&v.paused)v.play().catch(function(){});
        if(!j.playing&&!v.paused)v.pause();
      }
      say('info',(joined?'':'Toca «Unirme» para empezar · ')+fmt(j.pos)+' / '+fmt(j.dur)+(j.playing?'':' · en pausa'));
    });
  }).catch(function(){say('info','Sin conexión con el teléfono.');});
}
document.getElementById('go').onclick=function(){
  var c=document.getElementById('code').value.trim();
  fetch('/juntos/api/login',{method:'POST',headers:{'x-juntos-code':c},cache:'no-store'}).then(function(r){return r.json();}).then(function(j){
    if(j.ok){tok=j.token;try{sessionStorage.setItem('jt',tok);}catch(e){}say('lmsg','');show(true);tick();}
    else say('lmsg',j.msg);
  }).catch(function(){say('lmsg','No se pudo conectar con el teléfono.');});
};
if(tok){show(true);tick();}
setInterval(tick,1000);
</script></body></html>"""
}
