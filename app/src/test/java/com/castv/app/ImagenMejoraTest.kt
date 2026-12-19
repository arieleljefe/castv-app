package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [MEJORA-FOTO-1] Pruebas de la parte de píxeles de [ImagenMejora] (sin Android). */
class ImagenMejoraTest {
    private fun gris(v: Int): Int = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    private fun luz(c: Int): Int = (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8

    @Test fun nivelCeroNoCambiaNada() {
        val px = IntArray(64 * 16) { gris(80 + it % 64) }
        val copia = px.copyOf()
        ImagenMejora.mejorarPixeles(px, 64, 16, 0)
        assertTrue(px.contentEquals(copia))
    }

    @Test fun fotoPlanaNoCambia() {
        val px = IntArray(16 * 16) { gris(128) }
        val copia = px.copyOf()
        ImagenMejora.mejorarPixeles(px, 16, 16, 2)
        assertTrue(px.contentEquals(copia))
    }

    @Test fun fotoApagadaGanaContraste() {
        val w = 64
        val h = 16
        val px = IntArray(w * h) { gris(80 + (it % w) * 100 / (w - 1)) }   // de 80 a 180: apagada
        ImagenMejora.mejorarPixeles(px, w, h, 1)
        val luces = px.map { luz(it) }
        assertTrue("el punto más oscuro baja", (luces.minOrNull() ?: 255) < 80)
        assertTrue("el punto más claro sube", (luces.maxOrNull() ?: 0) > 180)
        assertTrue("sigue opaca", px.all { (it ushr 24) == 0xFF })
    }

    @Test fun elBordeSeAfina() {
        val w = 64
        val h = 16
        val px = IntArray(w * h) { gris(if (it % w < 32) 100 else 160) }   // escalón: oscuro a la izquierda, claro a la derecha
        ImagenMejora.mejorarPixeles(px, w, h, 1)
        val fila = 5 * w
        assertTrue("el lado oscuro se oscurece junto al borde", luz(px[fila + 31]) < luz(px[fila + 30]))
        assertTrue("el lado claro se aclara junto al borde", luz(px[fila + 32]) > luz(px[fila + 33]))
    }

    @Test fun elColorGrisNoSeTine() {
        val px = IntArray(64 * 16) { gris(if (it % 64 < 32) 100 else 160) }
        ImagenMejora.mejorarPixeles(px, 64, 16, 2)
        assertTrue(px.all { ((it shr 16) and 255) == ((it shr 8) and 255) && ((it shr 8) and 255) == (it and 255) })
    }

    @Test fun desenfocarConservaLoPlano() {
        val src = IntArray(7 * 5) { 90 }
        assertTrue(ImagenMejora.desenfocar(src, 7, 5, 2).all { it == 90 })
    }

    @Test fun desenfocarRepartePorIgual() {
        val src = IntArray(25)
        src[2 * 5 + 2] = 90
        val out = ImagenMejora.desenfocar(src, 5, 5, 1)
        assertEquals(10, out[2 * 5 + 2])
        assertEquals(10, out[1 * 5 + 1])
        assertEquals(0, out[0])
        assertEquals(90, out.sum())
    }

    @Test fun tablaPlanaEsLaIdentidad() {
        val hist = IntArray(256)
        hist[128] = 256
        val t = ImagenMejora.tablaContraste(hist, 256, 2)
        for (x in 0..255) assertEquals(x, t[x])
    }
}
