package com.castv.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * [TRIVIA-1] Trivia en la TV: la pregunta sale como imagen ([FotosTv.mandarJpeg]) y cada jugador responde desde su teléfono en
 * `/juego?c=<código>`. La ruta solo existe mientras hay partida. Nombres y puntos se quedan en memoria.
 * [PRIMERO-1] «Quién responde primero»: el primero que pulsa contesta en voz alta y el anfitrión decide.
 * [ADIVINA-1] «Adivina la canción»: la TV toca un MP3 del teléfono y las 4 opciones salen en los teléfonos.
 */
object Trivia {
    private val BANCO = """
¿Cuál es el planeta más grande del sistema solar?|Júpiter|Saturno|Neptuno|La Tierra
¿Cuál es la capital de Australia?|Canberra|Sídney|Melbourne|Perth
¿Cuántos lados tiene un hexágono?|6|5|7|8
¿Cuál es el océano más grande?|Pacífico|Atlántico|Índico|Ártico
¿Quién pintó la Mona Lisa?|Leonardo da Vinci|Miguel Ángel|Picasso|Rafael
¿Qué gas toman las plantas para la fotosíntesis?|Dióxido de carbono|Oxígeno|Nitrógeno|Hidrógeno
¿En qué año llegó Colón a América?|1492|1482|1502|1510
¿Cuál es la capital de Canadá?|Ottawa|Toronto|Montreal|Vancouver
¿Cuántos huesos tiene un adulto, aproximadamente?|206|106|306|406
¿Cuál es el metal líquido a temperatura ambiente?|Mercurio|Plomo|Aluminio|Estaño
¿Qué país tiene forma de bota?|Italia|Grecia|Portugal|Noruega
¿Cuál es el animal terrestre más rápido?|Guepardo|León|Caballo|Galgo
¿Cuántas cuerdas tiene una guitarra clásica?|6|4|5|7
¿Cuál es la capital de la República Dominicana?|Santo Domingo|Santiago|La Romana|Puerto Plata
¿Qué planeta es conocido como el planeta rojo?|Marte|Venus|Mercurio|Júpiter
¿Quién escribió «Don Quijote»?|Cervantes|Lope de Vega|Quevedo|Góngora
¿Cuánto es 9 × 8?|72|64|81|78
¿Cuál es el órgano que bombea la sangre?|El corazón|El hígado|El pulmón|El riñón
¿Qué idioma se habla en Brasil?|Portugués|Español|Francés|Inglés
¿Cuál es el símbolo químico del oro?|Au|Ag|Or|Go
""".trim().lines().map { it.trim().split("|") }

    private class Jugador(val nombre: String, var puntos: Int = 0, var voto: Int = -1)

    private var codigo = ""
    private var url = ""
    private var fase = 0   // 0 = entrando, 1 = pregunta, 2 = respuesta
    private var num = 0
    private var cola = listOf<List<String>>()
    private var opciones = listOf<String>()
    private var buena = 0
    private var primero = false
    private val jugadores = LinkedHashMap<String, Jugador>()
    private class Cancion(val id: Long, val titulo: String)
    private var canciones = listOf<Cancion>()   // [ADIVINA-1] vacía = trivia de preguntas
    private var porSonar = listOf<Cancion>()
    private var sonando = 0L
    private val musical get() = canciones.isNotEmpty()
    private var timbre = false   // [PRIMERO-1]
    private var turno: String? = null
    private val fallaron = HashSet<String>()
    private var alPulsar: ((String) -> Unit)? = null

    @Synchronized private fun nueva() {
        codigo = (1000..9999).random().toString()
        fase = 0; num = 0; cola = BANCO.shuffled(); jugadores.clear()
        porSonar = canciones.shuffled(); sonando = 0L
    }

    @Synchronized private fun siguiente() {
        if (musical) {
            if (porSonar.isEmpty()) porSonar = canciones.shuffled()
            val s = porSonar.first(); porSonar = porSonar.drop(1)
            opciones = (canciones.filter { it.titulo != s.titulo }.shuffled().take(3).map { it.titulo } + s.titulo).shuffled()
            buena = opciones.indexOf(s.titulo); sonando = s.id; pregunta = "¿Qué canción era?"
        } else {
            if (cola.isEmpty()) cola = BANCO.shuffled()
            val q = cola.first(); cola = cola.drop(1)
            opciones = q.drop(1).shuffled(); buena = opciones.indexOf(q[1]); pregunta = q[0]
        }
        fase = 1; num++; primero = false
        turno = null; fallaron.clear()
        jugadores.values.forEach { it.voto = -1 }
    }
    private var pregunta = ""

    @Synchronized private fun revelar() { if (fase == 1) fase = 2 }
    @Synchronized private fun fin() { codigo = ""; jugadores.clear(); sonando = 0L; alPulsar = null }

    /** [PRIMERO-1] El anfitrión decide sobre quien pulsó. Si falla, pueden pulsar los demás. false = nadie ha pulsado. */
    @Synchronized private fun juzgar(acerto: Boolean): Boolean {
        val id = turno ?: return false
        if (fase != 1) return false
        if (acerto) { jugadores[id]?.let { it.puntos += 100 }; fase = 2 }
        else {
            fallaron.add(id); turno = null
            if (jugadores.keys.all { it in fallaron }) fase = 2
        }
        return true
    }

    /** [ADIVINA-1] La canción que puede pedir la TV: solo la de la ronda en curso. [clave] = código de partida + número. */
    @Synchronized fun cancion(clave: String): Long? =
        if (codigo.isNotEmpty() && fase == 1 && sonando > 0L && clave == codigo + num) sonando else null

    /** [ADIVINA-1] Bytes de la etiqueta ID3v2 del principio: se saltan para que la TV no muestre título ni carátula. */
    internal fun saltoId3(h: ByteArray): Long {
        if (h.size < 10 || h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return 0L
        var n = 0L
        for (i in 6..9) n = (n shl 7) or (h[i].toLong() and 0x7F)
        return n + 10 + if (h[5].toInt() and 0x10 != 0) 10 else 0
    }

    /** Respuesta del servidor: null = 404 (sin partida o código malo). */
    @Synchronized fun atender(uri: String, p: (String) -> String?): Pair<String, String>? {
        if (codigo.isEmpty() || p("c") != codigo) return null
        if (uri == "/juego") return "text/html; charset=utf-8" to PAGINA
        val id = p("id")?.take(40) ?: return null
        if (uri == "/juego/entrar") {
            val n = p("n")?.trim()?.take(14).orEmpty()
            if (n.isNotEmpty() && (id in jugadores || jugadores.size < 8)) jugadores[id] = Jugador(n, jugadores[id]?.puntos ?: 0)
        } else if (uri == "/juego/votar") {
            val j = jugadores[id]
            val v = p("v")?.toIntOrNull() ?: -1
            // [primero] el primer acierto de cada pregunta suma 50 más
            if (timbre) {   // [PRIMERO-1] solo cuenta el primero en llegar
                if (j != null && fase == 1 && p("q") == num.toString() && turno == null && id !in fallaron) {
                    turno = id
                    alPulsar?.invoke(j.nombre)
                }
            } else if (j != null && fase == 1 && p("q") == num.toString() && j.voto < 0 && v in 0..3) {
                j.voto = v
                if (v == buena) { j.puntos += if (primero) 100 else 150; primero = true }
            }
        }
        val j = jugadores[id]
        val o = JSONObject().put("fase", fase).put("num", num).put("dentro", j != null)
            .put("votado", (j?.voto ?: -1) >= 0).put("puntos", if (fase == 1) -1 else j?.puntos ?: 0)
        if (timbre) o.put("timbre", true).put("turno", turno?.let { jugadores[it]?.nombre } ?: "")
            .put("mio", turno == id).put("fallo", id in fallaron).put("puntos", j?.puntos ?: 0)
        if (fase == 2) o.put("acerto", if (timbre) turno == id else j?.voto == buena)
        if (fase == 1 && musical && j != null) o.put("op", org.json.JSONArray(opciones))
        return "application/json; charset=utf-8" to o.toString()
    }

    private const val PAGINA = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Trivia CASTV</title><style>body{font-family:sans-serif;background:#101418;color:#fff;text-align:center;padding:16px}
input,button{font-size:22px;padding:16px;margin:6px 0;width:100%;box-sizing:border-box;border-radius:12px;border:0}
button{font-weight:bold;color:#fff;background:#1565c0}</style><h2>Trivia CASTV</h2><p id="m"></p>
<div id="e"><input id="n" maxlength="14" placeholder="Tu nombre"><button id="ok">Entrar</button></div><div id="o"></div>
<script>
var c=new URLSearchParams(location.search).get('c'),id=localStorage.getItem('tid')||String(Math.random()).slice(2),q=0;
localStorage.setItem('tid',id);
function $(x){return document.getElementById(x)}
function pide(r,x){fetch('/juego/'+r+'?c='+c+'&id='+id+(x||'')).then(function(a){if(!a.ok)throw 0;return a.json()}).then(pinta).catch(function(){$('m').textContent='Partida terminada o sin conexión'})}
function pinta(s){q=s.num;rapido=!!s.timbre;[].forEach.call($('o').children,function(b,i){b.textContent='ABCD'[i]+(s.op?') '+s.op[i]:'')});$('e').hidden=s.dentro;var v=s.dentro&&s.fase==1&&(s.timbre?!s.turno&&!s.fallo:!s.votado);$('o').hidden=!v;
[].forEach.call($('o').children,function(b,i){b.hidden=!!s.timbre&&i>0;if(s.timbre&&!i){b.textContent='¡YO!';b.style.padding='60px'}});
$('m').textContent=!s.dentro?'Escribe tu nombre':s.fase==0?'Ya estás dentro. Mira la TV':s.fase==1?(v?'Pregunta '+s.num:'Respuesta enviada'):(s.acerto?'¡Correcto! ':'No fue esa. ')+'Puntos: '+s.puntos;
if(s.timbre&&s.dentro&&s.fase==1)$('m').textContent=s.mio?'¡Fuiste el primero! Di la respuesta':s.turno?'Contesta '+s.turno:s.fallo?'Fallaste esta. Espera':'Pregunta '+s.num;
else if(s.timbre&&s.dentro&&s.fase==2)$('m').textContent=(s.acerto?'¡Correcto! ':'')+'Puntos: '+s.puntos}
['#c62828','#1565c0','#f9a825','#2e7d32'].forEach(function(k,i){var b=document.createElement('button');b.textContent='ABCD'[i];b.style.background=k;b.onclick=function(){pide('votar','&q='+q+'&v='+i)};$('o').appendChild(b)});
$('o').hidden=true;$('ok').onclick=function(){pide('entrar','&n='+encodeURIComponent($('n').value))};
var n=0,rapido=false;setInterval(function(){if(rapido||++n%3==0)pide('estado')},500);
</script>"""

    @Synchronized private fun dibujar(): ByteArray {
        val bmp = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF101418.toInt())
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        tp.color = Color.WHITE
        fun texto(s: String, size: Float, y: Float) {
            tp.textSize = size
            val l = StaticLayout(s, tp, 1700, Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
            c.save(); c.translate(110f, y); l.draw(c); c.restore()
        }
        texto("Entra en " + url, 40f, 30f)
        if (fase == 0) {
            texto(if (musical) "🎵 Adivina la canción" else if (timbre) "🔔 Quién responde primero" else "🎲 Trivia CASTV", 100f, 300f)
            texto("Conecta tu teléfono a esta Wi-Fi y abre la dirección de arriba", 56f, 560f)
        } else {
            texto(num.toString() + ". " + pregunta, 72f, 130f)
            if (timbre) {   // [PRIMERO-1] sin opciones hasta saber quién contesta
                val quien = turno?.let { jugadores[it]?.nombre }
                tp.color = 0xFFFBC02D.toInt()
                texto(if (fase == 2) "Respuesta: " + opciones[buena] else if (quien != null) "🔔 " + quien else "¡Pulsa en tu teléfono!", 90f, 500f)
            } else opciones.forEachIndexed { i, o ->
                tp.color = if (fase == 2 && i != buena) 0xFF606870.toInt() else intArrayOf(0xFFEF5350.toInt(), 0xFF42A5F5.toInt(), 0xFFFBC02D.toInt(), 0xFF66BB6A.toInt())[i]
                texto("ABCD"[i] + ")  " + o, 62f, 380f + i * 105f)
            }
            tp.color = Color.WHITE
            if (fase == 2) texto(jugadores.values.sortedByDescending { it.puntos }.take(5).joinToString("   ") { it.nombre + " " + it.puntos }, 46f, 900f)
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun enviar(act: MainActivity) {
        Thread {
            val motivo = try { FotosTv.mandarJpeg(dibujar(), "Trivia") } catch (e: Exception) { DebugLog.err("TRIVIA", e); "No se pudo mostrar en la TV" }
            if (motivo != null) act.runOnUiThread { act.toast(motivo) }
        }.start()
    }

    /** [ADIVINA-1] Manda la canción de la ronda. El título que ve la TV no dice cuál es. */
    private fun sonar(act: MainActivity, ip: String) {
        val u = "http://" + Uri.parse(TvSend.fotoUrl(ip, 0)).encodedAuthority + "/adivina/" + synchronized(this) { codigo + num } + ".mp3"
        Thread {
            val ok = try { TvController.setUriAndPlay(u, "¿Qué canción es?", "audio/mpeg", true) } catch (e: Exception) { DebugLog.err("ADIVINA", e); false }
            if (!ok) act.runOnUiThread { act.toast("La TV no aceptó la canción") }
        }.start()
    }

    fun panel(act: MainActivity) {
        val juegos = listOf("Trivia" to "Preguntas en la TV", "Adivina la canción" to "Con la música del teléfono",
            "Quién responde primero" to "El primero que pulsa contesta en voz alta")
        Hojas.menu(act, "Juegos en la TV", juegos) { i ->
            timbre = i == 2
            if (i == 1) cargarCanciones(act) else { canciones = emptyList(); abrir(act) }
        }
    }

    private fun cargarCanciones(act: MainActivity) {
        if (Party.isOn()) { act.toast("Apaga el modo fiesta para jugar a adivinar"); return }
        act.toast("Buscando tus canciones…")
        Thread {
            val lista = try {
                val ocultas = act.getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()
                MediaScanner.scanMusic(act.applicationContext)
                    .filter { it.folder !in ocultas && it.durationSec >= 60 && MediaScanner.extFor(it.name, true) == "mp3" }
                    .map { Store.applyTag(it) }
                    .map { Cancion(it.id, (act.prettyTitle(it) + if (it.artist.isBlank() || it.artist == "<unknown>") "" else " · " + it.artist).take(60)) }
                    .distinctBy { it.titulo.lowercase() }
            } catch (e: Exception) { DebugLog.err("ADIVINA", e); emptyList<Cancion>() }
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                if (lista.size < 4) act.toast("Hacen falta al menos 4 canciones MP3 de un minuto o más")
                else { canciones = lista; abrir(act) }
            }
        }.start()
    }

    private fun abrir(act: MainActivity) {
        val tv = TvController.tvIp
        val ip = if (tv == null) null else CastvNet.localIpAddress(tv)
        if (ip == null) { act.toast("Elige una TV y conéctate a su misma Wi-Fi"); return }
        nueva()
        alPulsar = null
        if (timbre) alPulsar = { nombre ->
            val buenaTxt = opciones[buena]
            act.runOnUiThread { act.toast("Contesta " + nombre + " · respuesta: " + buenaTxt) }
            enviar(act)
        }
        url = "http://" + Uri.parse(TvSend.fotoUrl(ip, 0)).encodedAuthority + "/juego?c=" + codigo
        // [ADIVINA-1] si sonaba algo en la TV se suelta, para que al acabar la canción del juego no siga la cola
        val habia = !act.outPhone || act.linkOnTv
        if (habia) act.stopCurrentPlayback()
        if (habia) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ enviar(act) }, 800) else enviar(act)
        Hojas.panel(act, if (musical) "🎵 Adivina la canción" else if (timbre) "🔔 Quién responde primero" else "🎲 Trivia en la TV", "Los jugadores entran en:\n" + url, botones = listOfNotNull(
            Hojas.Boton(if (musical) "Siguiente canción" else "Siguiente pregunta", cierra = false) { siguiente(); if (musical) sonar(act, ip) else enviar(act) },
            if (timbre) Hojas.Boton("✅ Acertó", cierra = false) { if (juzgar(true)) enviar(act) else act.toast("Nadie ha pulsado aún") } else null,
            if (timbre) Hojas.Boton("❌ Falló", cierra = false) { if (juzgar(false)) enviar(act) else act.toast("Nadie ha pulsado aún") } else null,
            Hojas.Boton("Mostrar la respuesta", cierra = false) { revelar(); enviar(act) },
            Hojas.Boton("Terminar el juego") { fin(); FotosTv.soltarJpeg(); if (musical) Thread { TvController.stop() }.start() }
        ), cancelable = false)
    }
}
