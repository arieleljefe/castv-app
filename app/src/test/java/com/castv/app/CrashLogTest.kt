package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [CRASH-1] Lo que no necesita Android del registro de cierres inesperados. */
class CrashLogTest {
    private fun e(n: Int) = CrashLog.Entry(1000L * n, "3.9$n", "hilo-$n", "traza $n")

    @Test fun guardaElMasNuevoPrimeroYSoloCinco() {
        var l = emptyList<CrashLog.Entry>()
        for (n in 1..7) l = CrashLog.push(l, e(n), CrashLog.MAX)
        assertEquals(5, l.size)
        assertEquals("hilo-7", l[0].thread)
        assertEquals("hilo-3", l[4].thread)
    }

    @Test fun ida_y_vuelta_porJson() {
        val l = listOf(e(2), e(1))
        val back = CrashLog.decode(CrashLog.encode(l))
        assertEquals(l, back)
    }

    @Test fun conservaSaltosDeLineaYAcentos() {
        val x = CrashLog.Entry(5L, "3.88", "main", "java.lang.IllegalStateException: sin señal\n\tat com.castv.app.X.y(X.kt:1)\nCaused by: ñ")
        assertEquals(listOf(x), CrashLog.decode(CrashLog.encode(listOf(x))))
    }

    @Test fun textoRotoOVacioDaListaVacia() {
        assertTrue(CrashLog.decode(null).isEmpty())
        assertTrue(CrashLog.decode("").isEmpty())
        assertTrue(CrashLog.decode("   ").isEmpty())
        assertTrue(CrashLog.decode("{no es json").isEmpty())
        assertTrue(CrashLog.decode("[1, 2, 3]").isEmpty())
    }

    @Test fun unaTrazaCortaNoSeToca() {
        val s = "a".repeat(3500)
        assertEquals(s, CrashLog.shorten(s))
    }

    @Test fun unaTrazaLargaConservaPrincipioYFinal() {
        val s = "INICIO" + "x".repeat(6000) + "Caused by: LA CAUSA"
        val r = CrashLog.shorten(s)
        assertTrue(r.length < 3500)
        assertTrue(r.startsWith("INICIO"))
        assertTrue(r.endsWith("Caused by: LA CAUSA"))
        assertTrue(r.contains("…"))
    }

    @Test fun elTextoMuestraNumeroHoraVersionYHilo() {
        val t = CrashLog.render(listOf(e(2), e(1))) { "hace 5 min" }
        assertTrue(t.startsWith("#1 · hace 5 min · versión 3.92 · hilo hilo-2\ntraza 2\n"))
        assertTrue(t.contains("#2 · hace 5 min · versión 3.91 · hilo hilo-1\ntraza 1"))
    }

    @Test fun soloLosCierresInesperadosSeAnotan() {
        assertNotNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_ANR))
        assertNotNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_CRASH))
        assertNotNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertNotNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_LOW_MEMORY))
        assertNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_USER_REQUESTED))
        assertNull(CrashLog.exitName(android.app.ApplicationExitInfo.REASON_EXIT_SELF))
    }
}
