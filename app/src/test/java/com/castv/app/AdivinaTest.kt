package com.castv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AdivinaTest {
    private fun cab(flags: Int, a: Int, b: Int) =
        byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, flags.toByte(), 0, 0, a.toByte(), b.toByte())

    @Test fun sinEtiquetaNoSalta() { assertEquals(0L, Trivia.saltoId3(ByteArray(10))) }
    @Test fun tamanoDeSieteBits() { assertEquals(138L, Trivia.saltoId3(cab(0, 1, 0))) }
    @Test fun conPieSumaDiez() { assertEquals(25L, Trivia.saltoId3(cab(0x10, 0, 5))) }
}
