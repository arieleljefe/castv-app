package com.castv.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.concurrent.thread

/**
 * [VOZ-MANOS-1] Órdenes por voz (una sola, o manos libres con palabra de activación mientras la pantalla principal está abierta).
 * Lo oído no se guarda ni va al /log.
 */
object VoiceCommands {
    private val ui = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var act: MainActivity? = null
    private var unaVez = false
    private var armadoHasta = 0L
    private val otraVez = Runnable { oir() }

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)
    private fun libres(c: Context) = sp(c).getBoolean("voz_libre", false)
    private fun palabra(c: Context) = sp(c).getString("voz_palabra", "castv").orEmpty().ifEmpty { "castv" }
    fun titulo(c: Context) = "Voz manos libres: " + if (libres(c)) "Activado («${palabra(c)}»)" else "Desactivado"

    private fun permiso(a: MainActivity): Boolean {
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 4740)
        a.toast("Da permiso de micrófono y vuelve a intentarlo")
        return false
    }

    fun ordenUnica(a: MainActivity) {
        if (!permiso(a)) return
        parar()
        act = a; unaVez = true
        a.toast("Te escucho…")
        oir()
    }

    fun iniciar(a: MainActivity) {
        parar()
        if (!libres(a) || Guest.isOn(a) || a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        act = a; unaVez = false
        ui.postDelayed(otraVez, 600L)
    }

    fun parar() {
        ui.removeCallbacks(otraVez)
        try { rec?.destroy() } catch (e: Exception) { }
        rec = null
        act = null
        armadoHasta = 0L
    }

    private fun oir() {
        val a = act ?: return
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(a)) { a.toast("Este teléfono no tiene reconocimiento de voz"); parar(); return }
            rec?.destroy()
            val r = SpeechRecognizer.createSpeechRecognizer(a)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) { oido(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()) }
                override fun onError(error: Int) {
                    val x = act ?: return
                    if (unaVez) { x.toast("No te entendí"); iniciar(x) }
                    else if (error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) ui.postDelayed(otraVez, 1500L)
                }
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(b: Bundle?) {}
                override fun onEvent(t: Int, b: Bundle?) {}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5))
        } catch (e: Exception) { DebugLog.err("VOZ-MANOS-1", e); parar() }
    }

    private fun oido(frases: List<String>) {
        val a = act ?: return
        val primera = CastvText.norm(frases.firstOrNull().orEmpty()).trim()
        if (unaVez) { iniciar(a); ejecutar(a, primera); return }
        val p = CastvText.norm(palabra(a))
        val clave = Regex(if (p == "castv") "\\b(castv|cast ?tv|cas ?tv|kast ?tv|casti?ve?)\\b" else "\\b" + Regex.escape(p) + "\\b")
        var orden: String? = null
        for (f in frases) {
            val n = CastvText.norm(f)
            val m = clave.find(n) ?: continue
            orden = n.substring(m.range.last + 1).trim()
            break
        }
        if (orden == null && System.currentTimeMillis() < armadoHasta) orden = primera
        ui.postDelayed(otraVez, 500L)
        if (orden == null) return
        if (orden.isEmpty()) { armadoHasta = System.currentTimeMillis() + 7000L; a.toast("Dime"); return }
        armadoHasta = 0L
        ejecutar(a, orden)
    }

    private fun ejecutar(a: MainActivity, o: String) {
        if (o.isEmpty() || Guest.isOn(a)) return
        val canal = Regex("^(?:pon|ponme|poner|abre) (?:el )?canal (.+?)(?: en la (?:tele|tv))?$").find(o)
        when {
            canal != null -> canal(a, canal.groupValues[1])
            o == "pausa" || o == "pausar" -> a.vozReproducir(false)
            o == "sigue" || o == "continua" || o == "reanudar" -> a.vozReproducir(true)
            o == "siguiente" -> a.vozPaso(1)
            o == "anterior" -> a.vozPaso(-1)
            o.startsWith("envia") && (o.contains("tele") || o.contains("tv")) -> a.vozEnviar()
            else -> SearchAll.show(a, o)
        }
    }

    private fun canal(a: MainActivity, nombre: String) {
        if (ParentalPin.guardsChannels(a)) ParentalPin.ask(a, "PIN para abrir Canales") { buscar(a, nombre) }
        else buscar(a, nombre)
    }

    private fun buscar(a: MainActivity, nombre: String) {
        val ocultos = Store.hiddenUrls()
        val listas = Store.m3uLists()
        thread {
            val hay = ArrayList<M3uChannel>()
            for (l in listas) {
                val f = java.io.File(a.cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                if (!f.exists()) continue
                try {
                    for (c in M3uParser.parse(f.readText()))
                        if (hay.size < 30 && c.url !in ocultos && CastvText.norm(c.name).contains(nombre)) hay.add(c)
                } catch (e: Exception) { DebugLog.err("VOZ-MANOS-1 lista", e) }
            }
            val exactos = hay.filter { CastvText.norm(it.name) == nombre }
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                fun abrir(c: M3uChannel) { if (a.outPhone) a.searchLinkToPhone(c.url, c.name) else a.searchLinkToTv(c.url, c.name) }
                val uno = exactos.firstOrNull() ?: hay.singleOrNull()
                if (uno != null) abrir(uno)
                else if (hay.isEmpty()) a.toast("No encontré el canal «$nombre»")
                else HojaAlerta(a).setTitle("¿Qué canal?").setItems(hay.map { it.name as CharSequence }.toTypedArray()) { _, w -> abrir(hay[w]) }
                    .setNegativeButton("Cancelar", null).show()
            }
        }
    }

    /** Activar o desactivar y cambiar la palabra. */
    fun panel(a: MainActivity, volver: (() -> Unit)?) {
        val campo = android.widget.EditText(a).apply { setSingleLine(true); setText(palabra(a)); hint = "Palabra de activación" }
        fun guardar(on: Boolean) {
            sp(a).edit().putBoolean("voz_libre", on).putString("voz_palabra", campo.text.toString().trim()).apply()
            if (on && !permiso(a)) return
            iniciar(a)
            a.toast(titulo(a))
            volver?.invoke()
        }
        HojaAlerta(a).setTitle("Voz manos libres").setView(campo)
            .setPositiveButton("Activar") { _, _ -> guardar(true) }
            .setNeutralButton("Desactivar") { _, _ -> guardar(false) }
            .setNegativeButton("Cancelar") { _, _ -> volver?.invoke() }
            .show()
    }
}
