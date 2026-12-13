package com.castv.app

import android.content.Context
import java.util.Random

/**
 * [INFINITA-1] «Seguir con música parecida»: con «Repetir toda la lista» y la última pista sonando, en vez de volver al
 * principio se añaden al final de la lista temas parecidos de la biblioteca (mismo artista, álbum o carpeta; favoritas y
 * más escuchadas suman; lo que sonó en la última hora resta). Música del teléfono, también con la salida en la TV (solo mp3). Apagado por defecto
 * (Ajustes › Reproducción). Lo usan MainActivity y el modo sin pantalla (PlayerCore); sin servicios externos.
 */
object SimilarMix {
    const val KEY = "infinite"
    private const val BATCH = 10
    private const val RECENT_MS = 3_600_000L

    /** Biblioteca de música a la que acudir (la deja MainActivity; el modo sin pantalla la lee de aquí). */
    @Volatile var pool: List<MediaItem> = emptyList()

    fun enabled(ctx: Context): Boolean =
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean(KEY, false)

    private fun clean(s: String): String {
        val t = s.trim().lowercase()
        return if (t == "<unknown>") "" else t
    }

    /** Elige hasta [n] temas de [pool] que no estén ya en [playlist], los más parecidos a [last] primero. Pura: no toca nada. */
    fun pick(
        pool: List<MediaItem>, playlist: List<MediaItem>, last: MediaItem, n: Int, now: Long,
        lastPlayed: (MediaItem) -> Long, plays: (MediaItem) -> Int, fav: (MediaItem) -> Boolean, rnd: Random
    ): List<MediaItem> {
        val inList = HashSet<Long>()
        for (m in playlist) inList.add(m.id)
        val artist = clean(last.artist)
        val album = clean(last.album)
        val scored = ArrayList<Pair<MediaItem, Double>>()
        for (m in pool) {
            if (!m.isMusic || m.id in inList) continue
            var s = rnd.nextDouble() * 2.0
            if (artist.isNotEmpty() && clean(m.artist) == artist) s += 4.0
            if (album.isNotEmpty() && clean(m.album) == album) s += 2.0
            if (m.folder.isNotEmpty() && m.folder == last.folder) s += 1.5
            if (fav(m)) s += 1.0
            s += minOf(plays(m), 10) * 0.1
            if (now - lastPlayed(m) < RECENT_MS) s -= 3.0
            scored.add(Pair(m, s))
        }
        scored.sortByDescending { it.second }
        return scored.take(n).map { it.first }
    }

    /**
     * La lista ampliada si toca (ajuste encendido, «Repetir toda la lista», cola vacía, música, sin fiesta y [current] es
     * la última pista de [playlist]); null si no hay que cambiar nada.
     */
    fun extend(
        ctx: Context, playlist: List<MediaItem>, index: Int, current: MediaItem, queueEmpty: Boolean, repeatAll: Boolean,
        tvOnly: Boolean = false
    ): List<MediaItem>? {
        if (!repeatAll || !queueEmpty || !current.isMusic) return null
        if (index != playlist.size - 1 || playlist.getOrNull(index)?.id != current.id) return null
        if (!enabled(ctx) || Party.isOn()) return null
        // [INFINITA-2] con la salida en la TV solo valen los mp3 (lo único de música que la TV lee, como en startPlayback)
        val p = if (tvOnly) pool.filter { MediaScanner.extFor(it.name, true) == "mp3" } else pool
        if (p.isEmpty()) return null
        val more = try {
            pick(p, playlist, current, BATCH, System.currentTimeMillis(),
                { Store.lastPlayed(it) }, { Store.playCount(it) }, { Store.isFav(it) }, Random())
        } catch (e: Exception) {
            DebugLog.err("INFINITA elegir", e)
            emptyList()
        }
        if (more.isEmpty()) return null
        val out = ArrayList<MediaItem>(playlist.size + more.size)
        out.addAll(playlist)
        out.addAll(more)
        return out
    }
}
