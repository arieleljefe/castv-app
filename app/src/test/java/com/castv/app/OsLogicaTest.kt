package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class OsLogicaTest {
    @Test fun huellaDeCerosEsElTamano() {
        val ceros = ByteArray(OsLogica.TROZO)
        assertEquals("0000000000100000", OsLogica.huella(1048576L, ceros, ceros))
    }

    @Test fun huellaSumaEnOrdenIntel() {
        val uno = byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0)
        assertEquals("000000000000000c", OsLogica.huella(10L, uno, uno))
    }

    @Test fun elDelMismoVideoVaPrimero() {
        val j = """{"data":[{"attributes":{"language":"es","download_count":900,"release":"A","files":[{"file_id":1}]}},{"attributes":{"language":"es","download_count":5,"release":"B","moviehash_match":true,"files":[{"file_id":2}]}},{"attributes":{"files":[]}}]}"""
        assertEquals(listOf(2, 1), OsLogica.resultados(j).map { it.archivo })
    }
}
