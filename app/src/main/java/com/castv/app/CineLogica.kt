package com.castv.app

import org.json.JSONObject

/** [CINE-44a] Lógica pura de la ficha de cine: leer el nombre del archivo y las respuestas de TMDB. */
internal object CineLogica {
    class Nombre(val titulo: String, val anio: Int?, val temporada: Int?, val episodio: Int?)
    class Hallado(val id: Int, val serie: Boolean, val titulo: String, val anio: String)

    private val EXT = Regex("\\.(mp4|mkv|avi|mov|m4v|webm|ts|3gp|wmv|flv|mpg|mpeg)$", RegexOption.IGNORE_CASE)
    private val EPISODIO = Regex("\\b(?:s(\\d{1,2}) ?e(\\d{1,3})|(\\d{1,2})x(\\d{2,3}))\\b", RegexOption.IGNORE_CASE)
    private val ANIO = Regex("\\b(19\\d\\d|20[0-2]\\d)\\b")
    private val RUIDO = Regex("\\b(480p|720p|1080p|2160p|4k|uhd|bluray|brrip|bdrip|web ?dl|webrip|hdtv|dvdrip|x264|x265|h264|h265|hevc|latino|castellano|subtitulado|dual)\\b", RegexOption.IGNORE_CASE)

    fun leer(archivo: String): Nombre {
        var s = archivo.replace(EXT, "").replace(Regex("\\[[^\\]]*\\]"), " ").replace(Regex("[._]+"), " ").trim()
        var temporada: Int? = null
        var episodio: Int? = null
        EPISODIO.find(s)?.let { m ->
            temporada = m.groupValues[1].ifEmpty { m.groupValues[3] }.toInt()
            episodio = m.groupValues[2].ifEmpty { m.groupValues[4] }.toInt()
            s = s.substring(0, m.range.first)
        }
        RUIDO.find(s)?.let { if (it.range.first > 0) s = s.substring(0, it.range.first) }
        var anio: Int? = null
        ANIO.findAll(s).lastOrNull()?.let { if (it.range.first > 0) { anio = it.value.toInt(); s = s.substring(0, it.range.first) } }
        val titulo = s.replace(Regex("[()\\[\\]{}]"), " ").replace(Regex("\\s+"), " ").trim(' ', '-')
        return Nombre(titulo, anio, temporada, episodio)
    }

    /** Resultados de /search/multi o /search/tv; con [anio], los de ese año van primero. */
    fun hallados(json: String, soloSeries: Boolean, anio: Int?): List<Hallado> {
        val a = JSONObject(json).optJSONArray("results") ?: return emptyList()
        val out = (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val tipo = if (soloSeries) "tv" else o.optString("media_type")
            if (tipo != "tv" && tipo != "movie") return@mapNotNull null
            val serie = tipo == "tv"
            Hallado(o.getInt("id"), serie, texto(o, if (serie) "name" else "title"),
                texto(o, if (serie) "first_air_date" else "release_date").take(4))
        }
        return (if (anio == null) out else out.sortedBy { if (it.anio == anio.toString()) 0 else 1 }).take(8)
    }

    /** Texto de la ficha a partir de los detalles (con `credits`) y, si hay, del episodio. */
    fun ficha(json: String, serie: Boolean, episodio: String?): String {
        val o = JSONObject(json)
        val sb = StringBuilder()
        val anio = texto(o, if (serie) "first_air_date" else "release_date").take(4)
        sb.append(texto(o, if (serie) "name" else "title"))
        if (anio.isNotEmpty()) sb.append(" (").append(anio).append(")")
        if (episodio != null) {
            val e = JSONObject(episodio)
            sb.append("\n\nT").append(e.optInt("season_number")).append(" · E").append(e.optInt("episode_number"))
                .append(" · ").append(texto(e, "name"))
            texto(e, "overview").let { if (it.isNotEmpty()) sb.append("\n").append(it) }
        }
        sb.append("\n\n").append(texto(o, "overview").ifEmpty { "Sin sinopsis en español." })
        val cast = o.optJSONObject("credits")?.optJSONArray("cast")
        if (cast != null && cast.length() > 0) {
            sb.append("\n\nReparto:")
            for (i in 0 until minOf(cast.length(), 8)) {
                val c = cast.getJSONObject(i)
                sb.append("\n• ").append(texto(c, "name"))
                texto(c, "character").let { if (it.isNotEmpty()) sb.append(" (").append(it).append(")") }
            }
        }
        return sb.toString()
    }

    fun portada(json: String): String = texto(JSONObject(json), "poster_path")

    private fun texto(o: JSONObject, k: String): String = if (o.isNull(k)) "" else o.optString(k)
}
