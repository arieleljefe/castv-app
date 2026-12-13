package com.castv.app

/**
 * [DASH-2a] Diagnóstico de una lista DASH (.mpd) para el /log: qué trae (protección, en vivo o no, cómo nombra
 * los fragmentos, códecs y alturas). Va al /log («DASH») sin el enlace (R9). La conversión está en `DashHls`.
 */
object DashDiag {
    fun isDash(url: String): Boolean = url.substringBefore('?').substringBefore('#').lowercase().endsWith(".mpd")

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
