package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.ContextCompat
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
        root.addView(Podcasts.action(a, "💬 Subtítulos para varios videos…", "Con IA, en el teléfono", extraText = "›") { d.dismiss(); SubsLote.show(a) })
        val subs = PodStore.subs(a)
        if (subs.isEmpty()) root.addView(Podcasts.note(a, "No sigues ningún podcast: no hay nada que bajar."))
        else {
            val metered = try { (a.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered } catch (e: Exception) { false }
            for (k in 1..3) root.addView(Podcasts.action(a, "⬇ Bajar lo último: $k por podcast",
                if (metered) "⚠️ Estás con datos móviles" else "Solo los que no has oído ni bajado") { d.dismiss(); fetch(a, k) })
            root.addView(Podcasts.action(a, "☑ Elegir episodios…",
                if (metered) "⚠️ Estás con datos móviles" else "Los 5 más nuevos de cada podcast") { d.dismiss(); choose(a) })
        }
        d.setContentView(ScrollView(a).apply { addView(root) })
        d.show()
    }

    private class Item(val url: String, val file: String, val label: String, val image: String)

    /** Los [perShow] más nuevos de cada podcast, sin los oídos ni los bajados. Devuelve también cuántos no respondieron. */
    private fun pending(a: Activity, perShow: Int): Pair<List<Item>, Int> {
        val have = try { MediaScanner.scanMusic(a).map { it.name.substringBeforeLast('.') }.toHashSet() } catch (e: Exception) { HashSet<String>() }
        val wanted = ArrayList<Item>()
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
                    if (base !in have) wanted.add(Item(e.url, "$base.$ext", f.title + " · " + e.title, f.image))
                }
            } catch (e: Exception) { failedFeeds++ }
        }
        return wanted to failedFeeds
    }

    private fun fetch(a: Activity, perShow: Int) {
        Podcasts.toast(a, "Buscando episodios…")
        Thread {
            val (wanted, failedFeeds) = pending(a, perShow)
            a.runOnUiThread { enqueue(a, wanted, failedFeeds) }
        }.start()
    }

    /** [VIAJE-2a] Elegir a mano: nada viene marcado. */
    private fun choose(a: Activity) {
        Podcasts.toast(a, "Buscando episodios…")
        Thread {
            val (found, failedFeeds) = pending(a, 5)
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                if (found.isEmpty()) { enqueue(a, found, failedFeeds); return@runOnUiThread }
                val d = BottomSheetDialog(a)
                val root = Podcasts.sheetRoot(a)
                root.addView(Podcasts.title(a, "Elegir episodios"))
                if (failedFeeds > 0) root.addView(Podcasts.note(a, "$failedFeeds podcasts no respondieron."))
                val pad = (20 * a.resources.displayMetrics.density).toInt()
                val boxes = found.map { item ->
                    CheckBox(a).apply {
                        text = item.label
                        setTextColor(ContextCompat.getColor(a, R.color.vlc_text))
                        setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
                    }
                }
                val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, 0) }
                boxes.forEach { list.addView(it) }
                root.addView(Podcasts.action(a, "⬇ Bajar marcados", "Marca abajo los que quieras") {
                    val sel = found.filterIndexed { i, _ -> boxes[i].isChecked }
                    if (sel.isEmpty()) Podcasts.toast(a, "No marcaste ningún episodio")
                    else { d.dismiss(); enqueue(a, sel, 0) }
                })
                root.addView(list)
                d.setContentView(ScrollView(a).apply { addView(root) })
                d.show()
            }
        }.start()
    }

    private fun enqueue(a: Activity, wanted: List<Item>, failedFeeds: Int) {
        var started = 0
        var why = ""
        for (item in wanted) {
            val err = NavDownloads.encolar(a, item.url, "", "", item.file, "", -1L)
            if (err == null) { started++; PodArt.save(a, item.file, item.image) } else why = err
        }
        val left = wanted.size - started
        Podcasts.toast(a, when {
            wanted.isEmpty() && failedFeeds == 0 -> "✅ No falta ningún episodio"
            else -> "Bajando $started" + (if (left > 0) " · quedan $left: $why" else "") +
                (if (failedFeeds > 0) " · $failedFeeds podcasts no respondieron" else "")
        })
    }
}
