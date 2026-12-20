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
    @Test fun diaYSegundoDelNombre() {   // [GRABAR-LINEA-1]
        assertEquals("2026-12-16", GrabReglas.dia("2026-12-16_14.03.00.ts"))
        assertEquals(14 * 3600 + 3 * 60, GrabReglas.segundoDelDia("2026-12-16_14.03.00.ts"))
        assertNull(GrabReglas.dia("nota.txt"))
        assertNull(GrabReglas.segundoDelDia("2026-12-16_25.03.00.ts"))
    }

    @Test fun elFinDeUnTrozoSaleDeLaUltimaModificacion() {   // [GRABAR-LINEA-1]
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val n = "2026-12-16_14.03.00.ts"
        val ini = GrabReglas.inicioMs(n, utc)!!
        assertEquals(50580 to 51120, GrabReglas.segmento(n, ini + 540_000L, utc))   // cerrado a los 9 min
        assertEquals(50580 to 51180, GrabReglas.segmento(n, ini + 5 * 3_600_000L, utc))   // fecha rara: 10 min
        assertEquals(50580 to 51180, GrabReglas.segmento(n, 0L, utc))
        assertNull(GrabReglas.segmento("raro.ts", ini, utc))
    }

    @Test fun diasSinRepetirYElNuevoPrimero() {   // [GRABAR-LINEA-1]
        val d = GrabReglas.dias(listOf("2026-12-15_10.00.00.ts", "2026-12-16_01.00.00.ts", "2026-12-16_02.00.00.ts", "x.ts"))
        assertEquals(listOf("2026-12-16", "2026-12-15"), d)
    }

    @Test fun tocarLaBarraBuscaElTrozoMasCercano() {   // [GRABAR-LINEA-1]
        val segs = listOf(100 to 700, 5000 to 5600)
        assertEquals(0, GrabReglas.masCercano(segs, 300, 600))
        assertEquals(0, GrabReglas.masCercano(segs, 900, 600))
        assertEquals(-1, GrabReglas.masCercano(segs, 2000, 600))
        assertEquals(1, GrabReglas.masCercano(segs, 4800, 600))
        assertEquals(-1, GrabReglas.masCercano(emptyList(), 10, 600))
    }

    @Test fun lasFranjasQueSePisanNoCuentanDosVeces() {   // [GRABAR-LINEA-1]
        assertEquals(1000, GrabReglas.cubierto(listOf(0 to 600, 300 to 900, 2000 to 2100)))
        assertEquals(0, GrabReglas.cubierto(emptyList()))
    }

    @Test fun duracionesYHorasEnPalabras() {   // [GRABAR-LINEA-1]
        assertEquals("3 h 20 min", GrabReglas.duracionTexto(12000))
        assertEquals("45 min", GrabReglas.duracionTexto(2700))
        assertEquals("1 h", GrabReglas.duracionTexto(3600))
        assertEquals("menos de 1 min", GrabReglas.duracionTexto(30))
        assertEquals("14:03", GrabReglas.hora(50580))
        assertEquals("Hoy", GrabReglas.nombreDia("2026-12-20", "2026-12-20", "2026-12-19"))
        assertEquals("Ayer", GrabReglas.nombreDia("2026-12-19", "2026-12-20", "2026-12-19"))
        assertEquals("2026-12-01", GrabReglas.nombreDia("2026-12-01", "2026-12-20", "2026-12-19"))
    }
}
