package com.castv.app

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * [FIESTA-27a] Cola de la fiesta. Los invitados abren `/mando/fiesta`, escriben la clave y añaden canciones desde su celular.
 * Solo pueden ver títulos, buscar y añadir: nada de órdenes a la TV, enlaces ni archivos. Todo vive en memoria (R9).
 * La fiesta se apaga sola a las 6 horas. Quien reproduce es MainActivity.
 */
object Party {
    private const val TTL_MS = 6 * 60 * 60_000L
    private const val MAX_GUESTS = 30
    private const val MAX_PENDING = 5     // canciones en espera por invitado
    private const val MAX_QUEUE = 100
    private const val MAX_RESULTS = 60

    class Song(val id: Long, val title: String)
    class Entry(val song: Song, val guest: String)

    private class Guest(val ip: String, var lastAdd: Long)
    private class Fails(var count: Int, var blockedUntil: Long)

    private val rnd = SecureRandom()
    private var until = 0L
    private var code = ""
    private var tries = 0
    private val guests = HashMap<String, Guest>()
    private val fails = HashMap<String, Fails>()
    private val queue = ArrayList<Entry>()
    private var songs: List<Song> = emptyList()

    @Volatile var now = ""            // título de lo que suena de la fiesta
    @Volatile var waiting = false     // true: no hay nada sonando, la próxima que llegue arranca sola
    @Volatile var onAdded: (() -> Unit)? = null

    @Synchronized fun isOn(): Boolean = System.currentTimeMillis() < until
    @Synchronized fun code(): String = code
    @Synchronized fun guestCount(): Int = guests.size

    @Synchronized fun start() {
        stop()
        until = System.currentTimeMillis() + TTL_MS
        newCode()
    }

    @Synchronized fun stop() {
        until = 0L
        guests.clear(); fails.clear(); queue.clear()
        songs = emptyList()
        now = ""
        waiting = false
    }

    private fun newCode() {
        code = String.format(java.util.Locale.ROOT, "%06d", rnd.nextInt(1_000_000))
        tries = 0
    }

    @Synchronized fun setSongs(list: List<Song>) { songs = list }
    @Synchronized fun list(): List<Entry> = ArrayList(queue)
    @Synchronized fun hasNext(): Boolean = isOn() && queue.isNotEmpty()
    @Synchronized fun next(): Song? = if (hasNext()) queue.removeAt(0).song else null
    @Synchronized fun remove(e: Entry) { queue.remove(e) }

    /** Sube (-1) o baja (+1) una canción en la cola. */
    @Synchronized fun move(e: Entry, delta: Int) {
        val i = queue.indexOf(e)
        val j = i + delta
        if (i < 0 || j < 0 || j >= queue.size) return
        queue.removeAt(i)
        queue.add(j, e)
    }

    @Synchronized fun toFront(e: Entry) { if (queue.remove(e)) queue.add(0, e) }

    /** [FIESTA-27b] Devuelve a la cola, justo detrás de la primera, una canción ya sacada para prepararla. */
    @Synchronized fun putBack(s: Song) { if (isOn()) queue.add(minOf(1, queue.size), Entry(s, "")) }

    /** [FIESTA-27c] El dueño añade una canción desde su propia lista (⋮ › Añadir a la fiesta). Devuelve «ok» o el aviso a mostrar. */
    fun addOwn(s: Song): String {
        synchronized(this) {
            if (!isOn()) return "La fiesta no está activa"
            if (queue.any { it.song.id == s.id }) return "Ya está en la cola de la fiesta"
            if (queue.size >= MAX_QUEUE) return "La cola está llena"
            queue.add(Entry(s, ""))
        }
        onAdded?.invoke()
        return "ok"
    }

    // ------------------------------------------------- web de invitados

    private fun json(status: Int, ok: Boolean, msg: String, o: JSONObject = JSONObject()): MandoWeb.Reply {
        o.put("ok", ok)
        o.put("msg", msg)
        return MandoWeb.Reply(status, "application/json; charset=utf-8", o.toString())
    }

    /** Rutas `/mando/fiesta...`. Null (= 404) si no hay fiesta. */
    fun handle(method: String, path: String, ip: String, header: (String) -> String?, param: (String) -> String?): MandoWeb.Reply? {
        if (!isOn()) return null
        if (path == "/mando/fiesta") return if (method == "GET") MandoWeb.Reply(200, "text/html; charset=utf-8", PAGE) else null
        if (path == "/mando/fiesta/api/login") return if (method == "POST") login(ip, header("x-fiesta-code") ?: "") else null
        val token = header("x-fiesta-token") ?: ""
        synchronized(this) {
            if (guests[token]?.ip != ip) return json(401, false, "Escribe la clave de la fiesta.")
        }
        return when {
            path == "/mando/fiesta/api/state" && method == "GET" -> state()
            path == "/mando/fiesta/api/songs" && method == "GET" -> search(param("q") ?: "")
            path == "/mando/fiesta/api/add" && method == "POST" -> add(token, param("id")?.toLongOrNull())
            else -> null
        }
    }

    @Synchronized private fun login(ip: String, tried: String): MandoWeb.Reply {
        val t = System.currentTimeMillis()
        val f = fails.getOrPut(ip) { Fails(0, 0L) }
        if (f.blockedUntil > t) return json(429, false, "Demasiados intentos. Espera 5 min.")
        if (tried != code) {
            if (++f.count >= 5) { f.count = 0; f.blockedUntil = t + 5 * 60_000L }
            if (++tries >= 100) newCode()
            return json(401, false, "Clave incorrecta.")
        }
        f.count = 0
        var token = guests.entries.firstOrNull { it.value.ip == ip }?.key
        if (token == null) {
            if (guests.size >= MAX_GUESTS) return json(409, false, "La fiesta está llena.")
            val b = ByteArray(18)
            rnd.nextBytes(b)
            token = b.joinToString("") { String.format(java.util.Locale.ROOT, "%02x", it.toInt() and 0xff) }
            guests[token] = Guest(ip, 0L)
        }
        return json(200, true, "", JSONObject().put("token", token))
    }

    @Synchronized private fun state(): MandoWeb.Reply {
        val a = JSONArray()
        for (e in queue) a.put(e.song.title)
        return json(200, true, "", JSONObject().put("now", now).put("queue", a))
    }

    @Synchronized private fun search(q: String): MandoWeb.Reply {
        val k = CastvText.norm(q.trim())
        val a = JSONArray()
        for (s in songs) {
            if (k.isNotEmpty() && !CastvText.norm(s.title).contains(k)) continue
            a.put(JSONObject().put("id", s.id.toString()).put("t", s.title))
            if (a.length() >= MAX_RESULTS) break
        }
        return json(200, true, if (songs.isEmpty()) "Cargando canciones…" else "", JSONObject().put("list", a))
    }

    private fun add(token: String, id: Long?): MandoWeb.Reply {
        synchronized(this) {
            val g = guests[token] ?: return json(401, false, "Escribe la clave de la fiesta.")
            val t = System.currentTimeMillis()
            if (t - g.lastAdd < 1000L) return json(429, false, "Más despacio.")
            val s = songs.firstOrNull { it.id == id } ?: return json(200, false, "Esa canción no está.")
            if (queue.any { it.song.id == s.id }) return json(200, false, "Ya está en la cola.")
            if (queue.count { it.guest == token } >= MAX_PENDING) return json(200, false, "Ya tienes $MAX_PENDING canciones en espera.")
            if (queue.size >= MAX_QUEUE) return json(200, false, "La cola está llena.")
            g.lastAdd = t
            queue.add(Entry(s, token))
        }
        onAdded?.invoke()
        return json(200, true, "Añadida a la cola")
    }

    private val PAGE = """<!doctype html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CASTV · Fiesta</title>
<style>
*{box-sizing:border-box}
body{margin:0;font-family:system-ui,sans-serif;background:#10131a;color:#e8eaf0}
main{max-width:460px;margin:0 auto;padding:16px}
h1{font-size:18px;margin:4px 0 12px}
.card{background:#1a1f2b;border-radius:14px;padding:14px;margin-bottom:12px}
.muted{color:#9aa3b5;font-size:13px}
input{width:100%;min-height:48px;border-radius:10px;border:1px solid #34405a;background:#10131a;color:#e8eaf0;font-size:18px;padding:0 12px}
button{display:block;width:100%;min-height:48px;margin-top:6px;border:0;border-radius:12px;background:#2a3142;color:#e8eaf0;font-size:15px;text-align:left;padding:8px 12px}
#go{background:#4f8cff;text-align:center;font-size:18px}
</style></head><body><main>
<h1>🎉 CASTV · Fiesta</h1>
<div id="login" class="card">
<div class="muted">Escribe la clave de la fiesta.</div>
<input id="code" inputmode="numeric" maxlength="6" autocomplete="off" placeholder="000000">
<button id="go">Entrar</button>
<div id="lmsg" class="muted"></div>
</div>
<div id="app" style="display:none">
<div class="card"><div class="muted">Suena</div><div id="now">—</div><div class="muted" style="margin-top:8px">Siguen</div><div id="queue"></div></div>
<div class="card"><input id="q" placeholder="Buscar canción" autocomplete="off"><div id="msg" class="muted"></div><div id="list"></div></div>
</div>
</main>
<script>
var tok=null,timer=null;
try{tok=sessionStorage.getItem('ft');}catch(e){}
function el(i){return document.getElementById(i);}
function show(on){el('login').style.display=on?'none':'block';el('app').style.display=on?'block':'none';}
function call(p,m){
  return fetch('/mando/fiesta/api/'+p,{method:m||'GET',headers:{'x-fiesta-token':tok},cache:'no-store'}).then(function(r){
    if(r.status===404){el('lmsg').textContent='La fiesta terminó.';show(false);}
    return r.json().then(function(j){
      if(r.status===401){tok=null;show(false);el('lmsg').textContent=j.msg;}
      return j;
    });
  });
}
function state(){
  if(!tok)return;
  call('state').then(function(j){
    if(!j.ok)return;
    el('now').textContent=j.now||'—';
    var b=el('queue');b.textContent='';
    j.queue.forEach(function(t,i){var d=document.createElement('div');d.textContent=(i+1)+'. '+t;b.appendChild(d);});
  }).catch(function(){});
}
function search(){
  call('songs?q='+encodeURIComponent(el('q').value)).then(function(j){
    if(!j.ok)return;
    var b=el('list');b.textContent='';el('msg').textContent=j.msg;
    j.list.forEach(function(s){
      var x=document.createElement('button');x.textContent='➕ '+s.t;
      x.onclick=function(){call('add?id='+s.id,'POST').then(function(r){el('msg').textContent=r.msg;state();});};
      b.appendChild(x);
    });
  }).catch(function(){});
}
function enter(){show(true);state();search();}
el('q').oninput=function(){clearTimeout(timer);timer=setTimeout(search,400);};
el('go').onclick=function(){
  fetch('/mando/fiesta/api/login',{method:'POST',headers:{'x-fiesta-code':el('code').value.trim()},cache:'no-store'}).then(function(r){return r.json();}).then(function(j){
    if(j.ok){tok=j.token;try{sessionStorage.setItem('ft',tok);}catch(e){}el('lmsg').textContent='';enter();}
    else el('lmsg').textContent=j.msg;
  }).catch(function(){el('lmsg').textContent='No hay fiesta o no hay conexión.';});
};
if(tok)enter();
setInterval(state,3000);
</script></body></html>"""
}
