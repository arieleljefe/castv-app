package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [FTP-6] Los pedidos por partes de la TV sobre un archivo de otro equipo. */
class EquipoShareTest {

    @Test fun rangos() {
        assertEquals(Triple(0L, 99L, false), EquipoShare.rango(null, 100L))
        assertEquals(Triple(0L, 99L, true), EquipoShare.rango("bytes=0-", 100L))
        assertEquals(Triple(10L, 19L, true), EquipoShare.rango("bytes=10-19", 100L))
        assertEquals(Triple(90L, 99L, true), EquipoShare.rango("bytes=-10", 100L))
        assertEquals(Triple(50L, 99L, true), EquipoShare.rango("bytes=50-500", 100L))
        assertEquals(Triple(0L, 99L, false), EquipoShare.rango("bytes=x-", 100L))
        assertNull(EquipoShare.rango("bytes=100-", 100L))
    }
}
