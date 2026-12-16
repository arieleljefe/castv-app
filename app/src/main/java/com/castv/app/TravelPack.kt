package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import com.google.android.material.bottomsheet.BottomSheetDialog

/** [VIAJE-1] Paquete de viaje: qué hay listo sin internet y bajar los episodios que faltan de los podcasts seguidos. */
object TravelPack {
    fun show(a: Activity, onBack: (() -> Unit)? = null) {
        Thread {
            val videos = try { MediaScanner.scanVideos(a).size } catch (e: Exception) { -1 }
            val music = try { MediaScanner.scanMusic(a).size } catch (e: Exception) { -1 }
            a.runOnUiThread { if (!a.isFinishing) sheet(a, videos, music, onBack) }
        }.start()
    }

    private fun sheet(a: Activity, videos: Int, music: Int, onBack: (() -> Unit)?) {
        val d = BottomSheetDialog(a)
        if (onBack != null) d.setOnCancelListener { onBack() }
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Paquete de viaje"))
        val bm = a.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val free = a.filesDir.usableSpace / (1024 * 1024)
        root.addView(Podcasts.note(a, "Batería $pct %" + (if (bm.isCharging) " (cargando)" else "") +
            " · Libre " + (if (free >= 1024) "${free / 1024} GB" else "$free MB")))
        fun n(v: Int) = if (v < 0) "?" else v.toString()
        root.addView(Podcasts.note(a, "Ya en el teléfono, sin internet: ${n(videos)} videos y ${n(music)} audios. Las fotos también."))
        root.addView(Podcasts.note(a, if (WhisperModel.isReady(a)) "✅ Voz IA lista: puedes crear subtítulos sin internet."
            else "⚠️ Falta el modelo de voz IA: bájalo antes de salir (Ajustes) si vas a crear subtítulos."))
        val subs = PodStore.subs(a)
        if (subs.isEmpty()) root.addView(Podcasts.note(a, "No sigues ningún podcast: no hay nada que bajar."))
        else {
            val metered = try { (a.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered } catch (e: Exception) { false }
            for (k in 1..3) root.addView(Podcasts.action(a, "⬇ Bajar lo último: $k por podcast",
                if (metered) "⚠️ Estás con datos móviles" else "Solo los que no has oído ni bajado") { d.dismiss(); fetch(a, k) })
        }
        d.setContentView(root)
        d.show()
    }

    private fun fetch(a: Activity, perShow: Int) {
        Podcasts.toast(a, "Buscando episodios…")
        Thread {
            val have = try { MediaScanner.scanMusic(a).map { it.name.substringBeforeLast('.') }.toHashSet() } catch (e: Exception) { HashSet<String>() }
            val wanted = ArrayList<Pair<String, String>>()   // url, nombre
            var failedFeeds = 0
            for (s in PodStore.subs(a)) {
                try {
                    val f = PodcastRss.fetch(s.url)
                    for (e in f.episodes.sortedByDescending { it.date }.take(perShow)) {
                        if (PodResume.done(a, e.url)) continue
                        val ext = e.url.substringBefore('?').substringAfterLast('.', "").lowercase()
                            .let { if (it.length in 2..4 && it.all { c -> c.isLetterOrDigit() }) it else "mp3" }
                        // mismo nombre que usa Podcasts al bajar, para no repetir
                        val base = NavDownloads.limpiarNombre(f.title + " - " + e.title).take(110).trim()
                        if (base !in have) wanted.add(e.url to "$base.$ext")
                    }
                } catch (e: Exception) { failedFeeds++ }
            }
            a.runOnUiThread {
                var started = 0
                var why = ""
                for ((url, name) in wanted) {
                    val err = NavDownloads.encolar(a, url, "", "", name, "", -1L)
                    if (err == null) started++ else why = err
                }
                val left = wanted.size - started
                Podcasts.toast(a, when {
                    wanted.isEmpty() && failedFeeds == 0 -> "✅ No falta ningún episodio"
                    else -> "Bajando $started" + (if (left > 0) " · quedan $left: $why" else "") +
                        (if (failedFeeds > 0) " · $failedFeeds podcasts no respondieron" else "")
                })
            }
        }.start()
    }
}
