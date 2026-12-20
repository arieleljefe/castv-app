package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GrabacionesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun ts(raiz: File, cam: String, nombre: String): File {
        val d = File(raiz, cam); d.mkdirs()
        val f = File(d, nombre); f.writeText("datos"); return f
    }

    // [PUENTE-1b]
    @Test fun trozoDentroDeLaCarpetaEsValido() {
        val raiz = tmp.newFolder("Grabaciones")
        val f = ts(raiz, "cam1", "2026-12-16_14.03.00.ts")
        assertTrue(GrabEnvio.valido(raiz, f))
        assertFalse(GrabEnvio.valido(null, f))
    }

    @Test fun nadaFueraDeLaCarpetaNiQueNoSeaTs() {
        val raiz = tmp.newFolder("Grabaciones")
        val fuera = tmp.newFile("otro.ts")
        assertFalse(GrabEnvio.valido(raiz, fuera))
        val camino = File(File(raiz, "cam1"), "../../otro.ts")
        File(raiz, "cam1").mkdirs()
        assertFalse(GrabEnvio.valido(raiz, camino))
        val txt = ts(raiz, "cam1", "nota.txt")
        assertFalse(GrabEnvio.valido(raiz, txt))
        assertFalse(GrabEnvio.valido(raiz, File(raiz, "cam1/no_existe.ts")))
    }

    @Test fun laCarpetaVecinaConElMismoPrefijoNoCuenta() {
        val raiz = tmp.newFolder("Grabaciones")
        val vecina = tmp.newFolder("Grabaciones2")
        val f = ts(vecina, "cam1", "a.ts")
        assertFalse(GrabEnvio.valido(raiz, f))
    }

    @Test fun claveAlAzarSeBuscaYSeOlvida() {
        val raiz = tmp.newFolder("Grabaciones")
        val f = ts(raiz, "cam1", "2026-12-16_14.03.00.ts")
        val k = GrabEnvio.registrar(raiz, f)!!
        assertTrue(GrabEnvio.claveValida(k))
        assertFalse(k.contains("cam1"))
        assertEquals(k, GrabEnvio.registrar(raiz, f))
        assertEquals(f.canonicalFile, GrabEnvio.buscar(raiz, k))
        f.delete()
        assertNull(GrabEnvio.buscar(raiz, k))
        assertNull(GrabEnvio.buscar(raiz, k))
    }

    @Test fun clavesConFormaRaraNoSirven() {
        val raiz = tmp.newFolder("Grabaciones")
        assertNull(GrabEnvio.buscar(raiz, "../../etc"))
        assertNull(GrabEnvio.buscar(raiz, "ABC"))
        assertNull(GrabEnvio.buscar(raiz, "0123456789ab"))
        assertFalse(GrabEnvio.claveValida("0123456789abc"))
        assertFalse(GrabEnvio.claveValida("0123456789AB"))
    }

    @Test fun nuncaHayMasDeLasClavesDelTope() {
        val raiz = tmp.newFolder("Grabaciones")
        val claves = ArrayList<String>()
        for (i in 0 until GrabEnvio.MAX + 4) claves.add(GrabEnvio.registrar(raiz, ts(raiz, "cam1", "t$i.ts"))!!)
        assertNull(GrabEnvio.buscar(raiz, claves[0]))
        assertTrue(GrabEnvio.buscar(raiz, claves.last()) != null)
    }

    @Test fun topeBorraLoMasViejoPrimero() {
        assertEquals(listOf(0, 1), GrabReglas.cuales(listOf(40L, 40L, 40L), 0L, 70L))
        assertEquals(emptyList<Int>(), GrabReglas.cuales(listOf(40L, 40L), 0L, 100L))
        assertEquals(listOf(0), GrabReglas.cuales(listOf(40L, 40L), 20L, 90L))
    }

    @Test fun topeConLoQueSeGrabaNoBorraDeMas() {
        assertEquals(listOf(0, 1, 2), GrabReglas.cuales(listOf(10L, 10L, 10L), 100L, 50L))
        assertEquals(emptyList<Int>(), GrabReglas.cuales(emptyList(), 10L, 5L))
    }

    @Test fun pausaPorBateriaYCalor() {
        assertNull(GrabReglas.motivoPausa(80, false, 30, false, false))
        assertEquals("batería baja", GrabReglas.motivoPausa(20, false, 30, false, false))
        assertNull(GrabReglas.motivoPausa(15, true, 30, false, false))
        assertEquals("teléfono caliente", GrabReglas.motivoPausa(80, true, 42, false, false))
        assertEquals("teléfono caliente", GrabReglas.motivoPausa(80, true, 30, true, false))
    }

    @Test fun pausaTieneMargenParaVolver() {
        assertEquals("batería baja", GrabReglas.motivoPausa(21, false, 30, false, true))
        assertNull(GrabReglas.motivoPausa(23, false, 30, false, true))
        assertNull(GrabReglas.motivoPausa(21, false, 30, false, false))
    }

    @Test fun espacioLibre() {
        assertTrue(GrabReglas.faltaEspacio(500_000_000L, false))
        assertFalse(GrabReglas.faltaEspacio(1_100_000_000L, false))
        assertTrue(GrabReglas.faltaEspacio(1_100_000_000L, true))
    }

    @Test fun horarioSalirYEntrarDeLaFranja() {   // [GRABAR-HORARIO-1]
        assertEquals(1, GrabReglas.accionHorario(false, false))   // grababa y la franja terminó: parar
        assertEquals(2, GrabReglas.accionHorario(true, true))     // esperaba y la franja empezó: empezar
        assertEquals(0, GrabReglas.accionHorario(true, false))    // grabando dentro: nada
        assertEquals(0, GrabReglas.accionHorario(false, true))    // esperando fuera: nada
    }

    @Test fun horarioEnPalabras() {   // [GRABAR-HORARIO-1]
        assertEquals("siempre", GrabReglas.textoHorario(0, 0))
        assertEquals("de 19:00 a 06:00", GrabReglas.textoHorario(19 * 60, 6 * 60))
        assertEquals("de 06:30 a 18:05", GrabReglas.textoHorario(6 * 60 + 30, 18 * 60 + 5))
    }

    @Test fun tamanosEnPalabras() {
        assertEquals("5 MB", GrabReglas.tamano(5_000_000L))
        assertEquals("1,4 GB", GrabReglas.tamano(1_450_000_000L))
        assertEquals("0 MB", GrabReglas.tamano(10L))
    }
}
