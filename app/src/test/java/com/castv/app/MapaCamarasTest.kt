package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [MAPA-CAMARAS-1] */
class MapaCamarasTest {
    @Test
    fun elToqueQuedaDentroDelPlano() {
        assertEquals(0.5f, MapaCamaras.aPlano(60f, 10f, 100f), 0.001f)
        assertEquals(0f, MapaCamaras.aPlano(0f, 10f, 100f), 0.001f)
        assertEquals(1f, MapaCamaras.aPlano(500f, 10f, 100f), 0.001f)
        assertEquals(0f, MapaCamaras.aPlano(5f, 0f, 0f), 0.001f)
    }
}
