package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** [SMB-1] La parte pura de SMB: partir la ruta y el usuario con dominio. */
class SmbClientTest {

    @Test fun rutas() {
        assertEquals(emptyList<String>(), SmbClient.segments("/"))
        assertEquals(listOf("Datos"), SmbClient.segments("/Datos"))
        assertEquals(listOf("Datos", "mi foto.jpg"), SmbClient.segments("/Datos//mi foto.jpg/"))
    }

    @Test fun usuarioConDominio() {
        assertEquals("CASA" to "ariel", SmbClient.splitUser("CASA\\ariel"))
        assertEquals("" to "ariel", SmbClient.splitUser(" ariel "))
        assertEquals("" to "", SmbClient.splitUser(""))
    }
}
