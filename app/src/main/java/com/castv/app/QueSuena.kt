package com.castv.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.EditText
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/** [CANCION-1] Lógica sin Android: entender el texto compartido y comparar nombres. */
object QueSuenaReglas {
    /** Devuelve «Título - Artista» (o solo lo que haya) a partir del texto que comparte otra app. */
    fun limpiar(texto: String): String {
        var s = texto.replace(Regex("https?://\\S+"), " ").replace(Regex("\\s+"), " ").trim()
        val pre = Regex("^.*?shazam\\w*\\s+(?:para|to)\\s+\\S+\\s+", RegexOption.IGNORE_CASE).find(s)
        if (pre != null) {
            s = s.substring(pre.range.last + 1)
            val corte = listOf(" by ", " de ").map { s.lastIndexOf(it) to it.length }.maxByOrNull { it.first }!!
            if (corte.first > 0) s = s.substring(0, corte.first) + " - " + s.substring(corte.first + corte.second)
        }
        return s.trim().trimEnd('.', ':', '-').trim().take(120)
    }

    fun palabras(s: String): List<String> =
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\([^)]*\\)|\\[[^\\]]*\\]"), " ")
            .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    /** 0 = no es; 1 = coincide el título; más = además coincide el artista. */
    fun puntos(consulta: String, nombre: String, artista: String): Int {
        val titulo = palabras(consulta.substringBefore(" - "))
        if (titulo.isEmpty()) return 0
        val hay = palabras("$nombre $artista").toSet()
        if (!titulo.all { it in hay }) return 0
        return 1 + palabras(consulta.substringAfter(" - ", "")).count { it in hay }
    }
}

/** [CANCION-1] «¿Qué canción suena?»: la reconoce otra app (Shazam o Google); CASTV la busca en la biblioteca o la anota. */
internal object QueSuena {
    private const val LISTA = "Identificadas"

    private fun aviso(a: MainActivity, m: String) = CastvToast.makeText(a, m, Toast.LENGTH_LONG).show()

    private fun pendientes(c: Context): List<String> =
        c.getSharedPreferences("castv_cancion", Context.MODE_PRIVATE).getString("faltan", "").orEmpty()
            .split('\n').filter { it.isNotBlank() }

    private fun guardarPendientes(c: Context, l: List<String>) {
        c.getSharedPreferences("castv_cancion", Context.MODE_PRIVATE).edit().putString("faltan", l.joinToString("\n")).apply()
    }

    fun panel(a: MainActivity, back: (() -> Unit)?) {
        val botones = mutableListOf(
            Hojas.Boton("Escuchar con Shazam o Google") { escuchar(a) },
            Hojas.Boton("Escribir el nombre a mano") { revisar(a, "") })
        val n = pendientes(a).size
        if (n > 0) botones.add(Hojas.Boton("Por conseguir ($n)") { verPendientes(a) })
        botones.add(Hojas.Boton("Cerrar") { back?.invoke() })
        Hojas.panel(a, "¿Qué canción suena?",
            "Cuando la reconozca, toca Compartir y elige «Buscar canción (CASTV)». Si la app no deja compartir, escribe el nombre.",
            botones = botones, onCancel = back)
    }

    private fun escuchar(a: MainActivity) {
        val shazam = a.packageManager.getLaunchIntentForPackage("com.shazam.android")
        val google = Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH")
        for (i in listOfNotNull(shazam, google)) {
            try { a.startActivity(i); return } catch (e: Exception) { DebugLog.err("CANCION-1", e) }
        }
        aviso(a, "No pude abrir un reconocedor. Instala Shazam.")
    }

    fun recibido(a: MainActivity, texto: String) {
        if (Guest.isOn(a) || Perms.blocks(a, 80)) { aviso(a, "No disponible en este perfil"); return }
        revisar(a, QueSuenaReglas.limpiar(texto))
    }

    /** Se deja corregir antes de buscar: cada app comparte el texto a su manera. */
    private fun revisar(a: MainActivity, inicial: String) {
        val et = EditText(a).apply {
            setText(inicial)
            hint = "Título - Artista"
            setSingleLine(true)
            setTextColor(Podcasts.colr(a, R.color.vlc_text))
            setHintTextColor(Podcasts.colr(a, R.color.vlc_muted))
        }
        Hojas.panel(a, "Canción", view = et, foco = if (inicial.isEmpty()) et else null, botones = listOf(
            Hojas.Boton("Buscar en mi biblioteca") { buscar(a, et.text.toString().trim()) },
            Hojas.Boton("Cancelar")))
    }

    private fun buscar(a: MainActivity, q: String) {
        if (QueSuenaReglas.palabras(q).isEmpty()) return
        val permiso = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(a, permiso) != PackageManager.PERMISSION_GRANTED) {
            aviso(a, "Falta el permiso de música: abre Audio una vez y vuelve a compartir"); return
        }
        thread {
            val halladas = try {
                val ocultas = a.getSharedPreferences("castv", Context.MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()
                MediaScanner.scanMusic(a.applicationContext).filter { it.folder !in ocultas }.map { Store.applyTag(it) }
                    .map { it to QueSuenaReglas.puntos(q, a.prettyTitle(it) + " " + it.name.substringBeforeLast('.'), it.artist) }
                    .filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }.take(5)
            } catch (e: Exception) { DebugLog.err("CANCION-1", e); null }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                if (halladas == null) aviso(a, "No pude leer la biblioteca")
                else resultado(a, q, halladas)
            }
        }
    }

    private fun resultado(a: MainActivity, q: String, halladas: List<MediaItem>) {
        val botones = halladas.mapIndexed { i, m ->
            Hojas.Boton("▶ " + a.prettyTitle(m) + if (m.artist.isBlank() || m.artist == "<unknown>") "" else " · " + m.artist) {
                Store.createList(LISTA)
                Store.addToList(LISTA, m)
                a.playFromHome(halladas, i)
            }
        }.toMutableList()
        botones.add(Hojas.Boton("Anotar en «Por conseguir»") {
            val l = pendientes(a)
            if (q !in l) guardarPendientes(a, listOf(q) + l)
            aviso(a, "Anotada")
        })
        botones.add(Hojas.Boton("Cerrar"))
        Hojas.panel(a, if (halladas.isEmpty()) "No está en tu biblioteca" else "En tu biblioteca",
            if (halladas.isEmpty()) q else "Al reproducirla queda en la lista «$LISTA».", botones = botones)
    }

    private fun verPendientes(a: MainActivity) {
        val l = pendientes(a)
        val botones = l.take(30).map { q -> Hojas.Boton(q) { revisar(a, q) } }.toMutableList()
        botones.add(Hojas.Boton("Vaciar la lista") { guardarPendientes(a, emptyList()) })
        botones.add(Hojas.Boton("Cerrar"))
        Hojas.panel(a, "Por conseguir", botones = botones)
    }
}
