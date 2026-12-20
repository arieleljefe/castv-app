package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [14c] Pruebas de la lógica pura de «continuar viendo» y «visto». */
class MediosExtraTest {

    @Test fun ticksAMilisegundos() {
        assertEquals(0L, MediosExtra.ticksAMs(0L))
        assertEquals(0L, MediosExtra.ticksAMs(-5L))
        assertEquals(1000L, MediosExtra.ticksAMs(10_000_000L))
    }

    @Test fun duracionLegible() {
        assertEquals("1 min", MediosExtra.duracion(0L))
        assertEquals("12 min", MediosExtra.duracion(12 * 60_000L))
        assertEquals("1 h 05 min", MediosExtra.duracion(65 * 60_000L))
        assertEquals("2 h 00 min", MediosExtra.duracion(120 * 60_000L))
    }

    @Test fun nombreConSerie() {
        assertEquals("03 · Piloto", MediosExtra.conSerie("", "03 · Piloto"))
        assertEquals("Mi Serie · 03 · Piloto", MediosExtra.conSerie("Mi Serie", "03 · Piloto"))
        assertEquals("A-B · 01 · X", MediosExtra.conSerie("A/B", "01 · X"))
    }

    @Test fun textoDeEstado() {
        assertEquals("✓ visto", MediosExtra.estado(true, 5L))
        assertEquals("", MediosExtra.estado(false, 30_000L))
        assertEquals("seguir en 12 min", MediosExtra.estado(false, 12 * 60_000L))
    }

    @Test fun lasReferenciasViejasSiguenFuncionando() {
        val j = JellyfinLogica.Ref("a", "b", 10L, false, "Movie")
        assertEquals(false, j.visto)
        assertEquals(0L, j.avanceMs)
        val p = PlexLogica.Ref("1", "/p", 10L, false, "movie")
        assertEquals("", p.imagen)
        assertEquals(false, p.visto)
    }
}
