package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class MosaicoLogicaTest {
    @Test fun dosVanLadoALado() {
        assertArrayEquals(intArrayOf(960, 0, 960, 1080), MosaicoLogica.cuadro(1, 2, 1920, 1080, -1))
    }

    @Test fun cuatroEnCuadricula() {
        assertArrayEquals(intArrayOf(960, 540, 960, 540), MosaicoLogica.cuadro(3, 4, 1920, 1080, -1))
    }

    @Test fun elAmpliadoLlenaLaPantalla() {
        assertArrayEquals(intArrayOf(0, 0, 1920, 1080), MosaicoLogica.cuadro(2, 3, 1920, 1080, 2))
    }
}
