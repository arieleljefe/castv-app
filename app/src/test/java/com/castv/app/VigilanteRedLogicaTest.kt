package com.castv.app
import com.castv.app.VigilanteRedLogica.Estado
import com.castv.app.VigilanteRedLogica.Evento

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VigilanteRedLogicaTest {

    private val V = VigilanteRedLogica

    @Test fun primerBarridoSoloTomaLaBase() {
        val p = V.comparar(null, setOf("a", "b"))
        assertTrue(p.entran.isEmpty() && p.salen.isEmpty())
        assertEquals(setOf("a", "b"), p.estado.presentes)
    }

    @Test fun entraUnoNuevo() {
        val base = V.comparar(null, setOf("a")).estado
        val p = V.comparar(base, setOf("a", "b"))
        assertEquals(listOf("b"), p.entran)
        assertTrue(p.salen.isEmpty())
        assertEquals(setOf("a", "b"), p.estado.presentes)
    }

    @Test fun unaFaltaNoLoSaca() {
        val base = V.comparar(null, setOf("a", "b")).estado
        val p = V.comparar(base, setOf("a"))
        assertTrue(p.salen.isEmpty())
        assertTrue("b" in p.estado.presentes)
        assertEquals(1, p.estado.faltas["b"])
    }

    @Test fun dosFaltasSeguidasLoSacan() {
        val base = V.comparar(null, setOf("a", "b")).estado
        val p1 = V.comparar(base, setOf("a"))
        val p2 = V.comparar(p1.estado, setOf("a"))
        assertEquals(listOf("b"), p2.salen)
        assertEquals(setOf("a"), p2.estado.presentes)
        assertTrue(p2.estado.faltas.isEmpty())
    }

    @Test fun volverAntesDeLaSegundaFaltaReiniciaLaCuenta() {
        val base = V.comparar(null, setOf("a", "b")).estado
        val p1 = V.comparar(base, setOf("a"))
        val p2 = V.comparar(p1.estado, setOf("a", "b"))
        assertTrue(p2.entran.isEmpty() && p2.salen.isEmpty())
        assertTrue(p2.estado.faltas.isEmpty())
        val p3 = V.comparar(p2.estado, setOf("a"))
        assertTrue(p3.salen.isEmpty())
    }

    @Test fun unoQueSaleYVuelveCuentaComoEntrada() {
        var e = V.comparar(null, setOf("a", "b")).estado
        e = V.comparar(e, setOf("a")).estado
        e = V.comparar(e, setOf("a")).estado
        val p = V.comparar(e, setOf("a", "b"))
        assertEquals(listOf("b"), p.entran)
    }

    @Test fun eventosSeGuardanYSeLeen() {
        val l = listOf(V.Evento(10L, true, "uuid:1", "Sala\tTV", "192.168.1.5"), V.Evento(20L, false, "192.168.1.9", "", "192.168.1.9"))
        val r = V.leerEventos(V.codificarEventos(l))
        assertEquals(2, r.size)
        assertEquals("Sala TV", r[0].nombre)
        assertTrue(r[0].entra)
        assertTrue(!r[1].entra)
        assertEquals(20L, r[1].t)
    }

    @Test fun leerEventosIgnoraLineasRotas() {
        assertTrue(V.leerEventos("").isEmpty())
        assertTrue(V.leerEventos("basura\nx\t+\ta\tb\tc").isEmpty())
    }

    @Test fun elHistorialTieneTope() {
        val muchos = (1..400).map { V.Evento(it.toLong(), true, "k$it", "", "ip") }
        val r = V.agregar(emptyList(), muchos)
        assertEquals(V.MAX_EVENTOS, r.size)
        assertEquals(400L, r.last().t)
        assertEquals(251L, r.first().t)
    }

    @Test fun estadoSeGuardaYSeLee() {
        val e = V.Estado(setOf("b", "a"), mapOf("b" to 1))
        val r = V.leerEstado(V.codificarEstado(e))
        assertNotNull(r)
        assertEquals(setOf("a", "b"), r!!.presentes)
        assertEquals(1, r.faltas["b"])
        assertNull(V.leerEstado(null))
        assertNull(V.leerEstado("sin separador"))
    }

    @Test fun textoDelHistorial() {
        val l = listOf(V.Evento(1L, true, "k", "TV sala", "10.0.0.2"), V.Evento(2L, false, "k", "", "10.0.0.3"))
        val t = V.historial(l) { "h" + it }
        val lineas = t.split('\n')
        assertEquals("▼ se fue  10.0.0.3 · 10.0.0.3 · h2", lineas[0])
        assertEquals("▲ se conectó  TV sala · 10.0.0.2 · h1", lineas[1])
        assertEquals("Aún no hay movimientos.", V.historial(emptyList()) { "" })
    }

    @Test fun resumenDeUnDia() {
        val l = listOf(V.Evento(1L, true, "a", "", ""), V.Evento(100L, true, "b", "", ""), V.Evento(101L, false, "c", "", ""))
        assertEquals("Últimas 24 h: ▲ 1 · ▼ 1", V.resumen(l, 50L))
        assertEquals("Sin movimientos en las últimas 24 h", V.resumen(l, 500L))
    }
}
