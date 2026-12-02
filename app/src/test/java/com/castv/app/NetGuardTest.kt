package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [RED-1] Pruebas de la puerta del servidor del teléfono, sin Android. */
class NetGuardTest {
    private val tvs = listOf("192.168.100.14")
    private val self = listOf("192.168.100.20", "fe80:0:0:0:1:2:3:4")

    @Test fun limpiaDirecciones() {
        assertEquals("192.168.1.5", NetGuard.clean("::ffff:192.168.1.5"))
        assertEquals("fe80:0:0:0:1:2:3:4", NetGuard.clean("FE80:0:0:0:1:2:3:4%wlan0"))
        assertEquals("10.0.0.2", NetGuard.clean("  10.0.0.2 "))
    }

    @Test fun dejaPasarALaTvYAlTelefono() {
        assertTrue(NetGuard.decide("192.168.100.14", tvs, self))
        assertTrue(NetGuard.decide("::ffff:192.168.100.14", tvs, self))
        assertTrue(NetGuard.decide("192.168.100.20", tvs, self))
        assertTrue(NetGuard.decide("fe80:0:0:0:1:2:3:4%wlan0", tvs, self))
        assertTrue(NetGuard.decide("127.0.0.1", tvs, self))
        assertTrue(NetGuard.decide("::1", tvs, self))
    }

    @Test fun rechazaAOtrosEquipos() {
        assertFalse(NetGuard.decide("192.168.100.77", tvs, self))
        assertFalse(NetGuard.decide("10.0.0.9", tvs, self))
        assertFalse(NetGuard.decide("8.8.8.8", tvs, self))
    }
}
