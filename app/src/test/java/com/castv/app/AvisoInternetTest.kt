package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [INVENTARIO-RED-2] */
class AvisoInternetTest {
    @Test
    fun avisaUnaVezAlCaerYUnaAlVolver() {
        assertEquals(AvisoInternet.Paso.AVISAR_CAIDA, AvisoInternet.paso(0L, false))
        assertEquals(AvisoInternet.Paso.NADA, AvisoInternet.paso(5L, false))
        assertEquals(AvisoInternet.Paso.AVISAR_VUELTA, AvisoInternet.paso(5L, true))
        assertEquals(AvisoInternet.Paso.NADA, AvisoInternet.paso(0L, true))
    }
}
