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

    @Synchronized private fun nueva() {
        codigo = (1000..9999).random().toString()
        fase = 0; num = 0; cola = BANCO.shuffled(); jugadores.clear()
    }

    @Synchronized private fun siguiente() {
        if (cola.isEmpty()) cola = BANCO.shuffled()
        val q = cola.first(); cola = cola.drop(1)
        opciones = q.drop(1).shuffled(); buena = opciones.indexOf(q[1])
        pregunta = q[0]; fase = 1; num++; primero = false
        jugadores.values.forEach { it.voto = -1 }
    }
    private var pregunta = ""

    @Synchronized private fun revelar() { if (fase == 1) fase = 2 }
    @Synchronized private fun fin() { codigo = ""; jugadores.clear() }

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
            if (j != null && fase == 1 && p("q") == num.toString() && j.voto < 0 && v in 0..3) {
                j.voto = v
                if (v == buena) { j.puntos += if (primero) 100 else 150; primero = true }
            }
        }
        val j = jugadores[id]
        val o = JSONObject().put("fase", fase).put("num", num).put("dentro", j != null)
            .put("votado", (j?.voto ?: -1) >= 0).put("puntos", if (fase == 1) -1 else j?.puntos ?: 0)
        if (fase == 2) o.put("acerto", j?.voto == buena)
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
function pinta(s){q=s.num;$('e').hidden=s.dentro;var v=s.dentro&&s.fase==1&&!s.votado;$('o').hidden=!v;
$('m').textContent=!s.dentro?'Escribe tu nombre':s.fase==0?'Ya estás dentro. Mira la TV':s.fase==1?(v?'Pregunta '+s.num:'Respuesta enviada'):(s.acerto?'¡Correcto! ':'No fue esa. ')+'Puntos: '+s.puntos}
['#c62828','#1565c0','#f9a825','#2e7d32'].forEach(function(k,i){var b=document.createElement('button');b.textContent='ABCD'[i];b.style.background=k;b.onclick=function(){pide('votar','&q='+q+'&v='+i)};$('o').appendChild(b)});
$('o').hidden=true;$('ok').onclick=function(){pide('entrar','&n='+encodeURIComponent($('n').value))};
setInterval(function(){pide('estado')},1500);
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
            texto("🎲 Trivia CASTV", 130f, 300f)
            texto("Conecta tu teléfono a esta Wi-Fi y abre la dirección de arriba", 56f, 560f)
        } else {
            texto(num.toString() + ". " + pregunta, 72f, 130f)
            opciones.forEachIndexed { i, o ->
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

    fun panel(act: MainActivity) {
        val tv = TvController.tvIp
        val ip = if (tv == null) null else CastvNet.localIpAddress(tv)
        if (ip == null) { act.toast("Elige una TV y conéctate a su misma Wi-Fi"); return }
        nueva()
        url = "http://" + Uri.parse(TvSend.fotoUrl(ip, 0)).encodedAuthority + "/juego?c=" + codigo
        enviar(act)
        Hojas.panel(act, "🎲 Trivia en la TV", "Los jugadores entran en:\n" + url, botones = listOf(
            Hojas.Boton("Siguiente pregunta", cierra = false) { siguiente(); enviar(act) },
            Hojas.Boton("Mostrar la respuesta", cierra = false) { revelar(); enviar(act) },
            Hojas.Boton("Terminar el juego") { fin(); FotosTv.soltarJpeg() }
        ), cancelable = false)
    }
}
