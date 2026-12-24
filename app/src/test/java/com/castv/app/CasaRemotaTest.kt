package com.castv.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CasaRemotaTest {
    @Test fun codigoYBloqueo() {
        CasaRemota.encender(0)
        val k = CasaRemota.entrar(CasaRemota.codigoActual(), 1)
        assertNotNull(k)
        assertTrue(CasaRemota.vale(k!!, 1))
        repeat(10) { assertNull(CasaRemota.entrar("x", 1)) }
        assertFalse(CasaRemota.vale(k, 1))
    }

    @Test fun direcciones() {
        assertTrue(CasaRemota.permitida("100.101.1.2"))
        assertTrue(CasaRemota.permitida("192.168.1.9"))
        assertFalse(CasaRemota.permitida("8.8.8.8"))
    }
}
