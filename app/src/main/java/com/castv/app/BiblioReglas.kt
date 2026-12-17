package com.castv.app

/** [BIBLIO-ORDEN] Reglas puras: sugerir datos de una pista y cortar fotos en eventos. */
object BiblioReglas {
    private val GENERICAS = setOf("download", "downloads", "descargas", "music", "música", "musica", "audio", "(raíz)",
        "whatsapp audio", "telegram", "telegram audio", "bluetooth", "recordings", "grabaciones", "castv", "mp3")
    private val NUMERO = Regex("^\\s*\\d{1,3}\\s*[.)_-]\\s*")

    /** «03. Artista - Título.mp3» → (artista, título); null si el nombre no lo dice claro. */
    fun delNombre(name: String): Pair<String, String>? {
        val base = name.substringBeforeLast('.').replace('_', ' ').replace(NUMERO, "").trim()
        val p = base.split(" - ", " – ")
        if (p.size != 2) return null
        val a = p[0].trim()
        val t = p[1].trim()
        return if (a.none { it.isLetter() } || t.isEmpty()) null else a to t
    }

    /** El nombre de la carpeta como álbum, salvo carpetas genéricas. */
    fun albumDeCarpeta(folder: String): String {
        val f = folder.substringAfterLast('/').trim()
        return if (f.lowercase() in GENERICAS) "" else f
    }

    /** Índices agrupados: un hueco de más de [huecoMs] entre fotos empieza otro evento. Fecha 0 = sin fecha, aparte. */
    fun eventos(fechas: List<Long>, huecoMs: Long = 36L * 3600_000): List<List<Int>> {
        val out = ArrayList<MutableList<Int>>()
        var ultima = 0L
        for (i in fechas.indices.filter { fechas[it] > 0 }.sortedBy { fechas[it] }) {
            if (out.isEmpty() || fechas[i] - ultima > huecoMs) out.add(mutableListOf())
            out.last().add(i)
            ultima = fechas[i]
        }
        val sin: List<Int> = fechas.indices.filter { fechas[it] <= 0 }
        return if (sin.isEmpty()) out else out + listOf(sin)
    }
}
