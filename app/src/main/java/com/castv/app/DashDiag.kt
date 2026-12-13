package com.castv.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * [DASH-2a] Diagnóstico de una lista DASH (.mpd) antes de convertirla: qué trae (protección, en vivo o no, cómo nombra
 * los fragmentos, códecs y alturas). Va al /log («DASH») sin el enlace (R9). No envía nada a la TV.
 */
object DashDiag {
    private const val MAX = 1_000_000

    fun isDash(url: String): Boolean = url.substringBefore('?').substringBefore('#').lowercase().endsWith(".mpd")

    fun show(act: Activity, url: String) {
        thread {
            val text = try { summary(download(url)) } catch (e: Exception) {
                "No se pudo leer la lista (" + e.javaClass.simpleName + (e.message?.takeIf { it.startsWith("HTTP") }?.let { " $it" } ?: "") + ")"
            }
            DebugLog.add("DASH: " + text.replace("\n", " | "))
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                AlertDialog.Builder(act)
                    .setTitle("Video DASH (.mpd)")
                    .setMessage("$text\n\nCASTV todavía no lo convierte para la TV. Esto ya quedó en el /log.")
                    .setPositiveButton("Entendido", null)
                    .show()
            }
        }
    }

    private fun download(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        NavHeaders.apply(c, url)
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP " + c.responseCode)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16384)
            c.inputStream.use { s ->
                while (out.size() < MAX) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            return out.toString("UTF-8")
        } finally {
            c.disconnect()
        }
    }

    fun summary(mpd: String): String {
        if (!mpd.contains("<MPD")) return "La dirección no devolvió una lista DASH"
        fun all(attr: String) = Regex("\\b$attr=\"([^\"]+)\"").findAll(mpd).map { it.groupValues[1] }.distinct().toList()
        val addressing = listOf("SegmentTemplate", "SegmentTimeline", "SegmentList", "SegmentBase")
            .filter { mpd.contains("<$it") }.joinToString(", ")
        return listOf(
            "Protegido (DRM): " + if (mpd.contains("<ContentProtection")) "SÍ, no se podrá enviar" else "no",
            "En vivo: " + if (mpd.contains("type=\"dynamic\"")) "sí" else "no",
            "Fragmentos: " + addressing.ifEmpty { "un solo archivo" },
            "Códecs: " + all("codecs").joinToString(", ").ifEmpty { "no los dice" },
            "Alturas: " + all("height").joinToString(", ").ifEmpty { "no las dice" },
            "Pistas: " + Regex("<AdaptationSet\\b").findAll(mpd).count()
        ).joinToString("\n")
    }
}
