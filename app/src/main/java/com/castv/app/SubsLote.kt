package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File

/** [VIAJE-2b] Subtítulos con IA para varios videos, uno tras otro. Se guardan igual que los que genera el reproductor. */
object SubsLote {
    private fun prefs(c: Context) = c.getSharedPreferences("castv_subs", Context.MODE_PRIVATE)
    private fun key(m: MediaItem) = "s|" + Store.key(m)

    fun show(a: Activity) {
        if (!WhisperModel.isReady(a)) {
            Podcasts.toast(a, "Falta el modelo de voz: genera los subtítulos de un video o bájalo en Ajustes")
            return
        }
        if (SubtitleGen.running) { Podcasts.toast(a, "Ya hay una generación en curso"); return }
        Thread {
            val videos = try {
                MediaScanner.scanVideos(a).filter { !prefs(a).contains(key(it)) }.sortedByDescending { it.dateAdded }.take(50)
            } catch (e: Exception) { emptyList<MediaItem>() }
            a.runOnUiThread { if (!a.isFinishing) choose(a, videos) }
        }.start()
    }

    private fun choose(a: Activity, videos: List<MediaItem>) {
        if (videos.isEmpty()) { Podcasts.toast(a, "No hay videos sin subtítulos"); return }
        val d = BottomSheetDialog(a)
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Subtítulos para varios videos"))
        root.addView(Podcasts.note(a, "Los 50 más nuevos sin subtítulos. Tarda y gasta batería: deja CASTV abierto."))
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val boxes = videos.map { m ->
            CheckBox(a).apply {
                text = m.name + " · " + (m.durationSec + 59) / 60 + " min"
                setTextColor(ContextCompat.getColor(a, R.color.vlc_text))
                setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            }
        }
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, 0, pad, 0) }
        boxes.forEach { list.addView(it) }
        root.addView(Podcasts.action(a, "💬 Generar marcados", "Marca abajo los que quieras") {
            val sel = videos.filterIndexed { i, _ -> boxes[i].isChecked }
            if (sel.isEmpty()) Podcasts.toast(a, "No marcaste ningún video")
            else { d.dismiss(); generate(a, sel) }
        })
        root.addView(list)
        d.setContentView(ScrollView(a).apply { addView(root) })
        d.show()
    }

    private fun generate(a: Activity, videos: List<MediaItem>) {
        if (!SubtitleGen.tryStart()) { Podcasts.toast(a, "Ya hay una generación en curso"); return }
        val app = a.applicationContext
        val d = BottomSheetDialog(a)
        d.setCancelable(false)
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Generando subtítulos"))
        val msg = Podcasts.note(a, "Preparando…")
        root.addView(msg)
        root.addView(Podcasts.action(a, "Cancelar", "Los que ya estén listos se conservan", extraText = "✕") {
            SubtitleGen.requestCancel()
            msg.text = "Cancelando…"
        })
        d.setContentView(root)
        d.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        d.show()
        Thread {
            var done = 0
            var failed = 0
            var cancelled = false
            try {
                val dir = File(app.filesDir, "subs").apply { mkdirs() }
                for ((i, m) in videos.withIndex()) {
                    val srt = File(dir, "ia_" + Integer.toHexString(Store.key(m).hashCode()) + ".srt")
                    val out = SubtitleGen.run(app, Uri.parse(m.uriString), srt) { pct, text ->
                        val t = "${i + 1} de ${videos.size}: ${m.name}\n$text ($pct %)"
                        SubtitleGen.notifyProgress(app, pct, t)
                        a.runOnUiThread { msg.text = t }
                    }
                    if (out.cancelled) { cancelled = true; break }
                    if (out.ok) {
                        done++
                        prefs(app).edit().putString(key(m), Uri.fromFile(srt).toString()).apply()
                    } else {
                        failed++
                        DebugLog.add("VIAJE-2b: ${out.message}")
                    }
                }
            } catch (e: Throwable) {
                DebugLog.add("VIAJE-2b: ${e.javaClass.simpleName}: ${e.message}")
                failed++
            } finally {
                SubtitleGen.finish()
            }
            val end = (if (cancelled) "Cancelado · " else "") + "$done listos" + (if (failed > 0) " · $failed fallaron" else "")
            SubtitleGen.notifyDone(app, end)
            a.runOnUiThread {
                if (!a.isDestroyed) {
                    try { d.dismiss() } catch (e: Exception) { }
                    Podcasts.toast(a, end)
                }
            }
        }.start()
    }
}
