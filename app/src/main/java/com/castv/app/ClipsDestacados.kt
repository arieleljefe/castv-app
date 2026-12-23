package com.castv.app

import android.app.Activity
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * [CLIPS-47a] Visor de video › ⋯ › Editar este video… › «Clips destacados»: busca por el sonido los momentos fuertes,
 * deja verlos y los guarda como .mp4 en Descargas sin recodificar ([VideoCut]). El video no se toca.
 */
object ClipsDestacados {
    private const val MAX_CLIPS = 5

    @Volatile private var ocupado = false
    @Volatile private var parar = false

    private fun reloj(seg: Int): String = CutAudio.fmt(seg * 1000L)

    /** [ver] salta a ese milisegundo en el visor; [sigue] dice si el visor sigue en el mismo video. */
    fun abrir(a: Activity, uri: Uri, nombre: String, sigue: () -> Boolean, ver: (Int) -> Unit) {
        if (ocupado) { aviso(a, "Ya se están preparando clips"); return }
        val largos = intArrayOf(15, 30, 60)
        Hojas.filas(a, "Clips destacados: ¿de cuánto?", largos.map { "$it segundos" }) { i ->
            analizar(a, uri, nombre, largos[i], sigue, ver)
        }
    }

    private fun aviso(a: Activity, m: String) = CastvToast.makeText(a, m, android.widget.Toast.LENGTH_LONG).show()

    private fun niveles(f: File): FloatArray {
        val bytes = ByteArray(AudioExtractor.TARGET_HZ * 2)   // un segundo
        val out = ArrayList<Float>()
        FileInputStream(f).use { ins ->
            while (true) {
                var total = 0
                while (total < bytes.size) {
                    val r = ins.read(bytes, total, bytes.size - total)
                    if (r < 0) break
                    total += r
                }
                val n = total / 2
                if (n == 0) break
                var suma = 0.0
                for (i in 0 until n) {
                    val v = ((bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xFF)) / 32768.0
                    suma += v * v
                }
                out.add(sqrt(suma / n).toFloat())
            }
        }
        return out.toFloatArray()
    }

    private fun analizar(a: Activity, uri: Uri, nombre: String, largo: Int, sigue: () -> Boolean, ver: (Int) -> Unit) {
        if (ocupado) return
        ocupado = true
        parar = false
        val app = a.applicationContext
        val texto = Hojas.texto(a, "Escuchando el video…")
        val hoja = Hojas.panel(a, "Clips destacados", view = texto, cancelable = false, botones = listOf(
            Hojas.Boton("Cancelar", cierra = false) { parar = true; texto.text = "Cancelando…" }))
        thread {
            val pcm = File(app.cacheDir, "clips_audio.pcm")
            var clips: List<DestacadosLogica.Clip> = emptyList()
            var error: String? = null
            try {
                val r = AudioExtractor.extract(app, uri, pcm,
                    { p -> a.runOnUiThread { texto.text = "Escuchando el video… $p %" } },
                    { parar || a.isDestroyed })
                if (!r.ok) error = r.message
                else clips = DestacadosLogica.elegir(niveles(pcm), largo, MAX_CLIPS)
            } catch (e: Throwable) {
                DebugLog.add("CLIPS-47a: falló (" + e.javaClass.simpleName + ")")
                error = "No se pudo analizar el audio"
            } finally {
                pcm.delete()
                ocupado = false
            }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                try { hoja.dismiss() } catch (e: Exception) { }
                val e = error
                when {
                    parar || !sigue() -> { }
                    e != null -> Hojas.aviso(a, "Clips destacados", e, "OK")
                    clips.isEmpty() -> Hojas.aviso(a, "Clips destacados",
                        "El sonido de este video es parejo: no encontré momentos que destaquen.", "OK")
                    else -> lista(a, uri, nombre, clips, sigue, ver)
                }
            }
        }
    }

    private fun lista(a: Activity, uri: Uri, nombre: String, clips: List<DestacadosLogica.Clip>,
                      sigue: () -> Boolean, ver: (Int) -> Unit) {
        val filas = clips.map { reloj(it.inicio) + " a " + reloj(it.fin) }
        Hojas.filas(a, "Clips destacados (${clips.size})", filas,
            extra = listOf(Hojas.Boton("Guardar todos") { guardar(a, uri, nombre, clips, sigue) })) { i ->
            val c = clips[i]
            Hojas.filas(a, filas[i], listOf("Ver", "Guardar este clip", "Volver a la lista")) { op ->
                when (op) {
                    0 -> if (sigue()) ver(c.inicio * 1000)
                    1 -> guardar(a, uri, nombre, listOf(c), sigue)
                    else -> lista(a, uri, nombre, clips, sigue, ver)
                }
            }
        }
    }

    private fun guardar(a: Activity, uri: Uri, nombre: String, clips: List<DestacadosLogica.Clip>, sigue: () -> Boolean) {
        if (ocupado || !sigue()) return
        ocupado = true
        parar = false
        val app = a.applicationContext
        val base = nombre.substringBeforeLast('.')
        val texto = Hojas.texto(a, "Guardando…")
        val hoja = Hojas.panel(a, "Clips destacados", view = texto, cancelable = false, botones = listOf(
            Hojas.Boton("Cancelar", cierra = false) { parar = true; texto.text = "Cancelando…" }))
        thread {
            var hechos = 0
            var error: String? = null
            try {
                for ((i, c) in clips.withIndex()) {
                    if (parar) break
                    a.runOnUiThread { texto.text = "Guardando clip ${i + 1} de ${clips.size}…" }
                    val r = VideoCut.cut(app, uri, "$base clip ${reloj(c.inicio).replace(':', '-')}.mp4",
                        c.inicio * 1_000_000L, c.fin * 1_000_000L, { }, { parar })
                    if (r.ok) hechos++ else if (!r.cancelled) { error = r.message; break }
                }
            } catch (e: Throwable) {
                error = "No se pudo guardar (" + e.javaClass.simpleName + ")"
            } finally {
                ocupado = false
            }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                try { hoja.dismiss() } catch (e: Exception) { }
                val guardados = "Clips guardados en Descargas: $hechos de ${clips.size}"
                val e = error
                if (e != null) Hojas.aviso(a, "Clips destacados", "$guardados. $e", "OK") else aviso(a, guardados)
            }
        }
    }
}
