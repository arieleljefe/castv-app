package com.castv.app

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [INFINITA-3] Pruebas de SimilarMix.pick («Seguir con música parecida»): qué temas elige y cuáles nunca. */
class SimilarMixTest {

    private fun song(id: Long, artist: String = "", album: String = "", folder: String = "", music: Boolean = true) =
        MediaItem(id = id, name = "t$id.mp3", uriString = "content://m/$id", isMusic = music,
            durationSec = 200, folder = folder, artist = artist, album = album)

    private fun pick(pool: List<MediaItem>, playlist: List<MediaItem>, last: MediaItem, n: Int = 10,
                     lastPlayed: (MediaItem) -> Long = { 0L }): List<MediaItem> =
        SimilarMix.pick(pool, playlist, last, n, 10_000_000L, lastPlayed, { 0 }, { false }, Random(7))

    @Test
    fun el_mismo_artista_y_album_va_primero() {
        val last = song(10, artist = "Ana", album = "Uno")
        val pool = listOf(song(1, artist = "Luis"), song(2, artist = "Ana", album = "Dos"), song(3, artist = "Ana", album = "Uno"))
        assertEquals(listOf(3L, 2L), pick(pool, listOf(last), last, 2).map { it.id })
    }

    @Test
    fun no_repite_lo_que_ya_esta_en_la_lista() {
        val last = song(10, artist = "Ana")
        val inList = song(1, artist = "Ana")
        val pool = listOf(inList, song(2, artist = "Ana"))
        val out = pick(pool, listOf(last, inList), last, 5)
        assertEquals(listOf(2L), out.map { it.id })
    }

    @Test
    fun nunca_elige_lo_que_no_es_musica() {
        val last = song(10, artist = "Ana")
        val pool = listOf(song(1, artist = "Ana", music = false), song(2, artist = "Ana"))
        assertFalse(pick(pool, listOf(last), last, 5).any { it.id == 1L })
    }

    @Test
    fun lo_que_sono_hace_poco_va_detras() {
        val last = song(10, artist = "Ana")
        val pool = listOf(song(1, artist = "Ana"), song(2, artist = "Ana"))
        // el 1 sonó hace 1 s; el 2 hace mucho: el 2 debe ir antes
        val out = pick(pool, listOf(last), last) { if (it.id == 1L) 10_000_000L - 1_000L else 0L }
        assertEquals(listOf(2L, 1L), out.map { it.id })
    }

    @Test
    fun entrega_como_mucho_n() {
        val last = song(100)
        val pool = (1L..30L).map { song(it) }
        assertEquals(10, pick(pool, listOf(last), last, 10).size)
    }

    @Test
    fun sin_candidatas_devuelve_vacio() {
        val last = song(10)
        assertTrue(pick(emptyList(), listOf(last), last, 10).isEmpty())
        assertTrue(pick(listOf(last), listOf(last), last, 10).isEmpty())
    }
}
