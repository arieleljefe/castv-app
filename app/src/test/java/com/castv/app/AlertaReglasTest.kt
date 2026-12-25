package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertaReglasTest {
    @Test fun horarioCruzaMedianoche() {
        assertTrue(AlertaReglas.enHorario(23 * 60, 19 * 60, 6 * 60))
        assertTrue(AlertaReglas.enHorario(60, 19 * 60, 6 * 60))
        assertFalse(AlertaReglas.enHorario(12 * 60, 19 * 60, 6 * 60))
        assertTrue(AlertaReglas.enHorario(12 * 60, 0, 0))
    }

    @Test fun zonas() {
        assertTrue(AlertaReglas.enZona(1, 0, 0, 64, 36))
        assertFalse(AlertaReglas.enZona(1, 0, 35, 64, 36))
        assertFalse(AlertaReglas.enZona(5, 0, 0, 64, 36))
        assertTrue(AlertaReglas.enZona(5, 32, 18, 64, 36))
    }

    @Test fun zonaDibujadaIdaYVuelta() {
        val z = AlertaReglas.zonaDibujada(80, 90, 20, 30)
        assertEquals(listOf(20, 30, 80, 90), AlertaReglas.rectangulo(z)!!.toList())
        assertTrue(AlertaReglas.enZona(z, 32, 18, 64, 36))
        assertFalse(AlertaReglas.enZona(z, 0, 0, 64, 36))
        assertFalse(AlertaReglas.enZona(z, 63, 35, 64, 36))
        assertEquals(z, AlertaReglas.decodificar(AlertaReglas.codificar(1, 0, z, 0, 0))!![2])
        assertEquals("Zona dibujada", AlertaReglas.nombreZona(z))
    }

    @Test fun zonaDibujadaMinimaYNoValida() {
        assertEquals(listOf(90, 0, 100, 10), AlertaReglas.rectangulo(AlertaReglas.zonaDibujada(100, 0, 100, 0))!!.toList())
        assertEquals(null, AlertaReglas.rectangulo(5))
        assertEquals(null, AlertaReglas.rectangulo(1000))
        assertEquals(null, AlertaReglas.decodificar("1|0|9|0|0"))
    }

    private fun caja(ymin: Float, xmin: Float, ymax: Float, xmax: Float) = floatArrayOf(ymin, xmin, ymax, xmax)

    @Test fun blancosSonPersonaYVehiculos() {
        for (c in intArrayOf(0, 1, 2, 3, 5, 7)) assertTrue(AlertaReglas.esBlanco(c))
        for (c in intArrayOf(4, 6, 16, 56, -1)) assertFalse(AlertaReglas.esBlanco(c))
        assertEquals("Persona", AlertaReglas.etiqueta(0))
        assertEquals("Camión", AlertaReglas.etiqueta(7))
    }

    @Test fun mejorBlancoElijeElDeMayorPuntaje() {
        val clases = floatArrayOf(56f, 2f, 0f)
        val puntos = floatArrayOf(0.9f, 0.6f, 0.8f)
        val cajas = arrayOf(caja(0.1f, 0.1f, 0.3f, 0.3f), caja(0.5f, 0.5f, 0.9f, 0.9f), caja(0.4f, 0.4f, 0.8f, 0.6f))
        assertEquals(0, AlertaReglas.mejorBlanco(clases, puntos, cajas, 3, 0.5f, 0, 64, 36))
    }

    @Test fun mejorBlancoDescartaPocoSeguroOtrasClasesYNaN() {
        val cajas = arrayOf(caja(0.2f, 0.2f, 0.6f, 0.6f), caja(0.2f, 0.2f, 0.6f, 0.6f), caja(0.2f, 0.2f, 0.6f, 0.6f))
        assertEquals(-1, AlertaReglas.mejorBlanco(floatArrayOf(0f, 56f, 2f), floatArrayOf(0.3f, 0.95f, Float.NaN), cajas, 3, 0.5f, 0, 64, 36))
        assertEquals(-1, AlertaReglas.mejorBlanco(floatArrayOf(0f), floatArrayOf(0.9f), arrayOf(caja(0f, 0f, 1f, 1f)), 0, 0.5f, 0, 64, 36))
    }

    @Test fun mejorBlancoRespetaLaZona() {
        val abajo = arrayOf(caja(0.6f, 0.4f, 0.9f, 0.6f))
        assertEquals(-1, AlertaReglas.mejorBlanco(floatArrayOf(0f), floatArrayOf(0.9f), abajo, 1, 0.5f, 1, 64, 36))
        assertEquals(0, AlertaReglas.mejorBlanco(floatArrayOf(0f), floatArrayOf(0.9f), abajo, 1, 0.5f, 2, 64, 36))
    }
}
