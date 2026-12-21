package com.castv.app

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject

/**
 * [TV-UNIVERSAL-4] Reproductor web universal: una página HTML5 (`/tv`) que sirve el propio teléfono y que abre el navegador
 * de la TV (LG webOS y Samsung Tizen por [TvMarcas]; cualquier otra TV, escribiendo la dirección o con el QR). La página pregunta
 * cada segundo al teléfono qué reproducir (`/tv/api/state`) y le devuelve posición y estado; pausa, seguir, saltar, volumen y
 * detener son solo cambios de ese estado, que la TV obedece en su siguiente pregunta.
 *
 * Seguridad (RED-1 no se debilita): las dos rutas pasan por `NetGuard.allow` en [MediaServer] (solo la TV elegida y este teléfono),
 * todo el estado vive en memoria (nunca va al respaldo) y no se escribe en el /log ningún enlace, IP ni título (R9).
 * Límites (R25): la TV reproduce lo que su navegador soporta (MP4 H.264 y listas HLS; los canales en vivo y la pantalla duplicada
 * van como HLS, igual que con Cast y Roku); no hay DRM; el volumen es el del reproductor de la página, no el de la TV;
 * algunos navegadores de TV piden pulsar OK una vez para empezar.
 */
object WebPlayer {

    private const val VIVA_MS = 6000L

    private var ver = 0
    private var url = ""
    private var title = ""
    private var mime = ""
    private var live = false
    private var wantPlay = true
    private var vol = 100
    private var muted = false
    private var seekSeq = 0
    private var seekTo = 0
    private var sub = ""   // [TV-UNIVERSAL-4b] ruta /sub/<n>.vtt del subtítulo del video que suena, o vacío
    private var art = ""   // [TV-UNIVERSAL-4b] ruta /art/<n>.jpg de la carátula de la canción que suena, o vacío

    // lo que cuenta la página
    private var repVer = 0
    private var repPos = 0.0
    private var repDur = 0.0
    private var repPlaying = false
    private var repEnded = false
    private var repErr = ""
    private var lastSeen = 0L

    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ estado (lo mueve TvController)

    @Synchronized private fun cargar(rel: String, titulo: String, tipo: String, vivo: Boolean, subRel: String, artRel: String) {
        ver++
        url = rel; title = titulo.take(120); mime = tipo; live = vivo; sub = subRel; art = artRel
        wantPlay = true
        repEnded = false; repPos = 0.0; repDur = 0.0; repPlaying = false; repErr = ""
    }

    private var nota = ""
    private var notaN = 0
    private var notaHasta = 0L

    /** [AVISOS-TV-1] Texto que la página muestra unos segundos sobre el video. */
    @Synchronized fun notificar(t: String) { nota = t; notaN++; notaHasta = System.currentTimeMillis() + 8000L }

    @Synchronized fun pausar(): Boolean { if (url.isEmpty()) return false; wantPlay = false; return true }

    @Synchronized fun seguir(): Boolean { if (url.isEmpty()) return false; wantPlay = true; return true }

    @Synchronized fun detener(): Boolean {
        val habia = url.isNotEmpty()
        url = ""; title = ""; mime = ""; live = false; wantPlay = false; sub = ""; art = ""
        if (habia) ver++
        return true
    }

    @Synchronized fun saltar(segundos: Int): Boolean {
        if (url.isEmpty() || live) return false
        seekTo = segundos.coerceAtLeast(0)
        seekSeq++
        repPos = seekTo.toDouble()
        return true
    }

    @Synchronized fun setVolumen(v: Int) { vol = v.coerceIn(0, 100) }

    @Synchronized fun silenciar(m: Boolean): Boolean { muted = m; return true }

    @Synchronized fun volumen(): Int = vol

    @Synchronized fun paginaViva(now: Long = System.currentTimeMillis()): Boolean = lastSeen != 0L && now - lastSeen < VIVA_MS

    /** PLAYING, PAUSED, STOPPED o UNKNOWN (la página no contesta). */
    @Synchronized fun estado(): String {
        if (url.isEmpty()) return "STOPPED"
        if (!paginaViva()) return "UNKNOWN"
        if (repEnded) return "STOPPED"
        return if (wantPlay) "PLAYING" else "PAUSED"
    }

    /** (posición, duración) en segundos; la duración es 0 en un directo. */
    @Synchronized fun posicion(): Pair<Int, Int>? {
        if (url.isEmpty() || !paginaViva()) return null
        return Pair(repPos.toInt().coerceAtLeast(0), if (live) 0 else repDur.toInt().coerceAtLeast(0))
    }

    /** Una línea para «Probar esta TV». */
    @Synchronized fun resumen(): String {
        if (lastSeen == 0L) return "la TV todavía no la abrió"
        val s = (System.currentTimeMillis() - lastSeen) / 1000L
        return if (s < VIVA_MS / 1000L) "abierta en la TV" else "abierta antes (hace " + s + " s), ahora no contesta"
    }

    // ------------------------------------------------------------------ envío

    private fun aviso(msg: String) {
        val mc = MediaServer.appContext() ?: return
        main.post { try { CastvToast.makeText(mc, msg, android.widget.Toast.LENGTH_LONG).show() } catch (e: Exception) { } }
    }

    private fun relativa(u: String, phoneIp: String?): String {
        val sep = u.indexOf("://")
        if (sep < 0 || phoneIp == null) return u
        val i = u.indexOf('/', sep + 3)
        val host = if (i > 0) u.substring(sep + 3, i) else u.substring(sep + 3)
        return if (i > 0 && host == phoneIp + ":" + ServerPort.port) u.substring(i) else u
    }

    /** Manda [urlIn] a la TV elegida por su navegador. Abre la página si la TV no la tiene abierta. Corre en un hilo de trabajo. */
    fun enviar(urlIn: String, titulo: String, mimeIn: String, musica: Boolean): Boolean {
        val ctx = MediaServer.appContext() ?: return false
        val ip = TvController.tvIp ?: return false
        var u = urlIn
        var m = mimeIn
        var vivo = false
        if (u.contains("/mirror/")) {
            val h = RokuEcp.espejoAHls(u)
            if (h == null) { DebugLog.add("WEB: dirección de pantalla duplicada no válida"); aviso("No se pudo preparar la pantalla para la TV."); return false }
            u = h; vivo = true
        } else if (u.contains("/live/")) {
            val r = RokuEcp.liveARelay(u)
            if (r == null) { DebugLog.add("WEB: dirección de canal en vivo no válida"); aviso("No se pudo preparar este canal para la TV."); return false }
            u = r; vivo = true
        }
        if (vivo || u.substringBefore('?').lowercase().endsWith(".m3u8")) m = "application/x-mpegURL"
        if (m.isBlank()) m = if (musica) "audio/mpeg" else "video/mp4"
        val phone = try { CastvNet.localIpAddress(ip) } catch (e: Exception) { null }
        if (phone == null) { aviso("El teléfono no tiene Wi-Fi."); return false }
        val dir = TvSend.webUrl(phone)
        // [TV-UNIVERSAL-4b] el subtítulo (WebVTT) del video y la carátula de la canción, si la app los dejó ofrecidos para este archivo; siempre por ruta, sin IP
        val subRel = if (!musica && !vivo && !m.startsWith("image/")) TvSubs.numberFor(TvSubs.pathOf(urlIn))?.let { n -> "/sub/" + n + ".vtt" } ?: "" else ""
        val artRel = if (musica) CastArt.urlFor(urlIn)?.let { a -> TvSubs.pathOf(a) } ?: "" else ""

        if (!paginaViva()) {
            val via = TvLista.via(ctx, TvController.Tv(TvController.tvName, ip, TvController.tvPort, "/"))
            val r = TvMarcas.abrirNavegador(ctx, via, ip, dir) { msg -> aviso(msg) }
            DebugLog.add("WEB: abrir el navegador de la TV -> " + r.texto)
            if (!r.ok) aviso(r.texto + " Abre " + dir + " en el navegador de la TV (mantén pulsada la TV en «Elegir TV» › QR).")
            val manual = via == TvLista.Via.WEB   // [TV-UNIVERSAL-4b] una TV sin camino propio no se abre sola: se da más tiempo para escribir la dirección o usar el QR
            val fin = System.currentTimeMillis() + (if (manual) 45000L else 20000L)
            while (System.currentTimeMillis() < fin && !paginaViva()) {
                try { Thread.sleep(500) } catch (e: InterruptedException) { return false }
            }
            if (!paginaViva()) {
                DebugLog.add("WEB: la TV no abrió el reproductor web en " + (if (manual) 45 else 20) + " s")
                aviso("La TV no abrió el reproductor web. Ábrelo a mano con el QR (mantén pulsada la TV en «Elegir TV»).")
                return false
            }
        }
        cargar(relativa(u, phone), titulo, m, vivo, subRel, artRel)
        DebugLog.add("WEB: envío tipo=" + (if (m.startsWith("image/")) "foto" else if (musica) "audio" else if (vivo) "vivo" else "video") + " formato=" + m.substringAfter('/') +
            (if (subRel.isNotEmpty()) " con subtítulo" else "") + (if (artRel.isNotEmpty()) " con carátula" else ""))
        val fin2 = System.currentTimeMillis() + 15000L
        while (System.currentTimeMillis() < fin2) {
            val ok = synchronized(this) { repVer == ver }
            if (ok) break
            try { Thread.sleep(400) } catch (e: InterruptedException) { return false }
        }
        return paginaViva()
    }

    /** Muestra el QR y la dirección de la página para abrirla a mano en el navegador de la TV. Deja esa TV elegida (RED-1 solo la deja entrar a ella). */
    fun dialogoQr(act: Activity, tv: TvController.Tv, alListo: (() -> Unit)? = null) {
        Thread {
            try {
                act.getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
                TvController.select(tv)
                val phone = try { CastvNet.localIpAddress(tv.ip) } catch (e: Exception) { null }
                val dir = if (phone == null) null else TvSend.webUrl(phone)
                val img = if (dir == null) null else QrImage.make(dir, 640)
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    val d = act.resources.displayMetrics.density
                    val box = LinearLayout(act)
                    box.orientation = LinearLayout.VERTICAL
                    box.gravity = Gravity.CENTER_HORIZONTAL
                    box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
                    if (img != null) {
                        val iv = ImageView(act)
                        iv.setImageBitmap(img)
                        box.addView(iv, LinearLayout.LayoutParams((240 * d).toInt(), (240 * d).toInt()))
                    }
                    val t = TextView(act)
                    t.text = if (dir == null) "El teléfono no tiene Wi-Fi: conéctalo a la misma red que la TV."
                        else dir + "\n\nEscribe esa dirección en el navegador de la TV, o escanea el QR con el teléfono y envíala a la TV. " +
                            "«" + tv.name + "» queda elegida: a partir de aquí lo que mandes se verá en esa página. " +
                            "Si la TV pide pulsar OK para empezar, púlsalo."
                    t.setTextIsSelectable(true)
                    box.addView(t)
                    val ad = HojaAlerta(act).setTitle("Reproductor web de la TV").setView(box)
                    if (alListo == null) ad.setPositiveButton("Cerrar", null)
                    else ad.setPositiveButton("Listo, enviar") { _, _ -> alListo() }.setNegativeButton("Cancelar", null)   // [TV-UNIVERSAL-4b] viene de «Otra TV con navegador»
                    ad.show()
                }
            } catch (e: Exception) { DebugLog.err("WEB QR", e) }
        }.start()
    }

    // ------------------------------------------------------------------ servidor: /tv y /tv/api/state

    private fun num(s: String?): Double? {
        val d = s?.toDoubleOrNull() ?: return null
        return if (d.isNaN() || d.isInfinite()) null else d
    }

    /** Atiende `/tv` (página) y `/tv/api/state` (la página cuenta cómo va y recibe qué hacer). */
    fun handle(method: String, uri: String, param: (String) -> String?): MandoWeb.Reply? {
        val path = uri.substringBefore('?').trimEnd('/')
        if (method != "GET") return null
        if (path == "/tv") {
            val primera = synchronized(this) { lastSeen == 0L || !paginaViva() }
            if (primera) DebugLog.add("WEB: la TV abrió la página del reproductor web")
            return MandoWeb.Reply(200, "text/html; charset=utf-8", PAGE)
        }
        if (path != "/tv/api/state") return null
        val o = JSONObject()
        synchronized(this) {
            lastSeen = System.currentTimeMillis()
            param("v")?.toIntOrNull()?.let { repVer = it }
            num(param("p"))?.let { repPos = it }
            num(param("d"))?.let { repDur = it }
            repPlaying = param("pl") == "1"
            repEnded = param("en") == "1"
            repErr = (param("er") ?: "").take(10)
            o.put("ver", ver).put("url", url).put("title", title).put("mime", mime).put("live", live)
                .put("play", wantPlay).put("vol", vol).put("mute", muted).put("seekSeq", seekSeq).put("seekTo", seekTo)
                .put("sub", sub).put("art", art)
                .put("nota", if (System.currentTimeMillis() < notaHasta) nota else "").put("notaN", notaN)
        }
        return MandoWeb.Reply(200, "application/json; charset=utf-8", o.toString())
    }

    private val PAGE = """<!doctype html>
<html lang="es"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>CASTV</title>
<style>
*{box-sizing:border-box}
html,body{margin:0;height:100%;background:#000;color:#e8eaf0;font-family:sans-serif;overflow:hidden}
video,#im{position:fixed;left:0;top:0;width:100%;height:100%;object-fit:contain;background:#000;display:none}
#ca{position:fixed;left:50%;top:42%;transform:translate(-50%,-50%);max-width:70%;max-height:66%;object-fit:contain;border-radius:14px;display:none;box-shadow:0 8px 40px rgba(0,0,0,.6)}
#t{position:fixed;left:0;right:0;bottom:0;padding:10px 16px;font-size:22px;background:rgba(0,0,0,.55)}
#ok{position:fixed;left:50%;top:50%;transform:translate(-50%,-50%);padding:24px 48px;font-size:32px;border:0;border-radius:16px;background:#4f8cff;color:#fff;display:none}
</style></head><body>
<video id="v" playsinline></video>
<img id="im" alt="">
<img id="ca" alt="">
<button id="ok">OK para empezar</button>
<div id="n" style="position:fixed;right:24px;top:24px;max-width:60%;padding:14px 22px;font-size:26px;border-radius:12px;background:rgba(0,0,0,.75);display:none;z-index:9"></div>
<div id="t">CASTV · esperando al teléfono…</div>
<script>
var v=document.getElementById('v'),im=document.getElementById('im'),ca=document.getElementById('ca'),okb=document.getElementById('ok'),ver=0,seek=0,first=true,started=false,ended=0,err='',hideT=0;
function say(t,vid){var e=document.getElementById('t');e.textContent=t||'';e.style.display=t?'block':'none';clearTimeout(hideT);if(t&&vid)hideT=setTimeout(function(){e.style.display='none';},6000);}
ca.onerror=function(){ca.style.display='none';};
v.onloadedmetadata=function(){var x=v.textTracks;for(var i=0;i<x.length;i++)x[i].mode='showing';};
v.onended=function(){ended=1;};
v.onerror=function(){err=(v.error&&v.error.code)?String(v.error.code):'1';};
okb.onclick=function(){started=true;okb.style.display='none';if(v.getAttribute('src'))v.play().catch(function(){});};
function ask(){okb.style.display='block';try{okb.focus();}catch(e){}}
function tick(){
  var q='/tv/api/state?v='+ver+'&p='+(v.currentTime||0)+'&d='+(isFinite(v.duration)?v.duration:0)+'&pl='+((!v.paused&&!v.ended)?1:0)+'&en='+ended+'&er='+err;
  fetch(q,{cache:'no-store'}).then(function(r){return r.json();}).then(function(j){
    var tipo=j.mime||'';
    if(first){seek=j.seekSeq;first=false;}
    if(j.ver!==ver){
      ver=j.ver;ended=0;err='';
      var tr=v.getElementsByTagName('track');while(tr.length)v.removeChild(tr[0]);ca.style.display='none';
      if(!j.url){v.pause();v.removeAttribute('src');v.style.display='none';im.style.display='none';say('CASTV · esperando al teléfono…');}
      else if(tipo.indexOf('image/')===0){v.pause();v.removeAttribute('src');v.style.display='none';im.style.display='block';im.src=j.url;say(j.title);}
      else{
        im.style.display='none';v.style.display='block';v.src=j.url;
        if(j.sub){var tk=document.createElement('track');tk.kind='subtitles';tk.label='CASTV';tk.srclang='es';tk.src=j.sub;tk['default']=true;v.appendChild(tk);}
        var aud=tipo.indexOf('audio/')===0;
        if(aud&&j.art){ca.src=j.art;ca.style.display='block';}
        v.load();say(j.title,!aud);
      }
    }
    if(j.nota&&j.notaN!==window.nn){window.nn=j.notaN;var n=document.getElementById('n');n.textContent=j.nota;n.style.display='block';clearTimeout(window.nt);window.nt=setTimeout(function(){n.style.display='none';},6000);}
    v.volume=j.vol/100;v.muted=!!j.mute;
    if(j.seekSeq!==seek){seek=j.seekSeq;try{v.currentTime=j.seekTo;}catch(e){}}
    if(j.url&&tipo.indexOf('image/')!==0){
      if(j.play&&v.paused&&!v.ended){v.play().catch(function(){if(!started)ask();});}
      if(!j.play&&!v.paused)v.pause();
    }
  }).catch(function(){say('Sin conexión con el teléfono…');});
}
setInterval(tick,1000);tick();
</script></body></html>"""
}
