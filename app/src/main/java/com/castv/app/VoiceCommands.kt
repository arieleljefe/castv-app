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
    private var sinLocal = false   // [VOZ-MANOS-3] el reconocimiento del teléfono falló: se usa el del sistema
    private var marca: android.widget.TextView? = null   // [VOZ-MANOS-2] indicador en pantalla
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
        (marca?.parent as? android.view.ViewGroup)?.removeView(marca)
        marca = null
        act = null
        armadoHasta = 0L
    }

    /** [VOZ-MANOS-3] Otra función va a usar el micrófono: se suelta y se vuelve a escuchar pasados [segundos]. */
    fun ceder(segundos: Int) {
        val a = act ?: return
        ui.removeCallbacks(otraVez)
        try { rec?.destroy() } catch (e: Exception) { DebugLog.err("VOZ-MANOS-3 ceder", e) }
        rec = null
        indicar(a, "🎤 En pausa: micrófono en uso")
        ui.postDelayed(otraVez, segundos * 1000L)
    }

    private fun oir() {
        val a = act ?: return
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(a)) { a.toast("Este teléfono no tiene reconocimiento de voz"); parar(); return }
            rec?.destroy()
            rec = null
            val pausa = if (unaVez) null else motivoPausa(a)
            val local = !sinLocal && android.os.Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(a)
            indicar(a, when {
                pausa != null -> "🎤 En pausa: $pausa"
                unaVez -> "🎤 Te escucho"
                else -> "🎤 Escuchando «${palabra(a)}»" + if (local) " (en el teléfono)" else " (puede usar internet)"
            })
            // cargando, la pantalla no se apaga mientras escucha: así se le habla sin tocar el teléfono
            marca?.keepScreenOn = pausa == null && !unaVez && cargando(a)
            if (pausa != null) { ui.postDelayed(otraVez, 30_000L); return }
            val r = if (local && android.os.Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(a)
                else SpeechRecognizer.createSpeechRecognizer(a)
            rec = r
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(b: Bundle?) { oido(b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()) }
                override fun onError(error: Int) {
                    val x = act ?: return
                    if (local && (error == 12 || error == 13)) sinLocal = true   // idioma no disponible en el teléfono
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
        val vol = VozReglas.volumen(o)
        when {
            VozReglas.terminar(o) -> {
                sp(a).edit().putBoolean("voz_libre", false).apply()
                parar()
                a.toast("Manos libres apagado")
            }
            vol != null -> volumen(a, vol)
            VozReglas.detener(o) -> {
                if (a.outPhone) a.vozReproducir(false) else thread { TvController.stop() }
            }
            canal != null -> canal(a, canal.groupValues[1])
            o == "pausa" || o == "pausar" -> a.vozReproducir(false)
            o == "sigue" || o == "continua" || o == "reanudar" -> a.vozReproducir(true)
            o == "siguiente" -> a.vozPaso(1)
            o == "anterior" -> a.vozPaso(-1)
            o.startsWith("envia") && (o.contains("tele") || o.contains("tv")) -> a.vozEnviar()
            else -> SearchAll.show(a, o)
        }
    }

    /** [VOZ-MANOS-2] Por qué no se escucha ahora, o null. */
    private fun motivoPausa(a: MainActivity): String? {
        if (BatteryGuard.apurado(a)) return "batería baja o teléfono caliente"
        if (sp(a).getBoolean("voz_cargando", false) && !cargando(a)) return "sin cargador"
        if (sp(a).getBoolean("voz_casa", false)) {
            val casa = sp(a).getString("casa_red", "").orEmpty()
            if (casa.isEmpty()) return "falta configurar «Llegar y salir de casa»"
            if (CasaReglas.red(a) != casa) return "fuera de casa"
        }
        return null
    }

    private fun cargando(a: MainActivity): Boolean {
        val b = a.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (b?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    private fun indicar(a: MainActivity, texto: String) {
        val m = marca ?: android.widget.TextView(a).also { t ->
            val d = a.resources.displayMetrics.density
            t.setTextColor(android.graphics.Color.WHITE)
            t.setBackgroundColor(0x99000000.toInt())
            t.textSize = 12f
            t.setPadding((10 * d).toInt(), (3 * d).toInt(), (10 * d).toInt(), (3 * d).toInt())
            a.addContentView(t, android.widget.FrameLayout.LayoutParams(-2, -2,
                android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { topMargin = (32 * d).toInt() })
            marca = t
        }
        m.text = texto
    }

    /** [VOZ-MANOS-2] Volumen del teléfono o de la TV, según la salida elegida. */
    private fun volumen(a: MainActivity, v: VozReglas.Volumen) {
        if (a.outPhone) {
            val am = a.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val musica = android.media.AudioManager.STREAM_MUSIC
            val max = am.getStreamMaxVolume(musica)
            val meta = v.fijo?.let { it * max / 100 } ?: (am.getStreamVolume(musica) + v.paso * 2)
            am.setStreamVolume(musica, meta.coerceIn(0, max), android.media.AudioManager.FLAG_SHOW_UI)
            return
        }
        thread {
            val msg: String? = if (TvController.esRoku) {
                val ip = TvController.tvIp
                if (ip == null || v.fijo != null) "En Roku solo se puede subir o bajar"
                else { repeat(3) { RokuEcp.tecla(ip, if (v.paso > 0) "VolumeUp" else "VolumeDown") }; null }
            } else {
                val actual = TvController.getVolume()?.takeIf { it > 0 } ?: TvController.lastVol.takeIf { it > 0 }
                val meta = v.fijo ?: actual?.let { it + v.paso * 5 }
                if (meta == null) "La TV no dice su volumen: di «volumen 20»"
                else if (TvController.setVolume(meta.coerceIn(0, 100))) null else "La TV no cambió el volumen"
            }
            if (msg != null) a.runOnUiThread { a.toast(msg) }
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
        val enCasa = android.widget.CheckBox(a).apply { text = "Solo en casa"; isChecked = sp(a).getBoolean("voz_casa", false) }
        val cargando = android.widget.CheckBox(a).apply { text = "Solo cargando"; isChecked = sp(a).getBoolean("voz_cargando", false) }
        val caja = android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(campo); addView(enCasa); addView(cargando)
        }
        fun guardar(on: Boolean) {
            sp(a).edit().putBoolean("voz_casa", enCasa.isChecked).putBoolean("voz_cargando", cargando.isChecked).apply()
            sp(a).edit().putBoolean("voz_libre", on).putString("voz_palabra", campo.text.toString().trim()).apply()
            if (on && !permiso(a)) return
            iniciar(a)
            a.toast(titulo(a))
            volver?.invoke()
        }
        HojaAlerta(a).setTitle("Voz manos libres").setView(caja)
            .setPositiveButton("Activar") { _, _ -> guardar(true) }
            .setNeutralButton("Desactivar") { _, _ -> guardar(false) }
            .setNegativeButton("Cancelar") { _, _ -> volver?.invoke() }
            .show()
    }
}

/** [VOZ-MANOS-2] Cuentas sin Android. El texto llega en minúsculas y sin acentos. */
object VozReglas {
    /** [fijo] de 0 a 100, o [paso] +1 / -1. */
    class Volumen(val fijo: Int?, val paso: Int)

    fun volumen(o: String): Volumen? {
        if (o == "silencio" || o == "silenciar") return Volumen(0, 0)
        Regex("^(?:pon )?(?:el )?volumen (?:a |en |al )?(\\d{1,3})$").find(o)?.let { return Volumen(it.groupValues[1].toInt().coerceAtMost(100), 0) }
        if (Regex("^(sube|subir)( el)? volumen$|^mas volumen$").matches(o)) return Volumen(null, 1)
        if (Regex("^(baja|bajar)( el)? volumen$|^menos volumen$").matches(o)) return Volumen(null, -1)
        return null
    }

    fun detener(o: String): Boolean = o == "detener" || o == "para" || o == "parar" || o == "stop"

    fun terminar(o: String): Boolean = o == "terminar" || o == "termina" || o == "deja de escuchar"
}
