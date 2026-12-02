package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** [PRUEBAS-1] CRC-32 de MPEG que usa el servidor al armar las tablas PAT y PMT de [MUS-1]; sin Android. */
class TsMuxCrcTest {
    private val mux = MediaServer.TsMux()

    @Test fun crcConocidoDeMpeg2() {
        val d = "123456789".toByteArray(Charsets.US_ASCII)
        assertEquals(0x0376E6E7, mux.crc32(d, d.size))
    }

    @Test fun crcDeNadaEsElValorInicial() {
        assertEquals(-1, mux.crc32(ByteArray(0), 0))
    }

    @Test fun conCrcAgregaCuatroBytesYElTotalDaCero() {
        val body = byteArrayOf(0x00, 0xB0.toByte(), 13, 0, 1, 0xC1.toByte(), 0, 0, 0, 1, 0xE1.toByte(), 0)
        val out = mux.withCrc(body)
        assertEquals(body.size + 4, out.size)
        assertArrayEquals(body, out.copyOfRange(0, body.size))
        assertArrayEquals(byteArrayOf(0xE8.toByte(), 0xF9.toByte(), 0x5E, 0x7D), out.copyOfRange(body.size, out.size))
        assertEquals(0, mux.crc32(out, out.size))
    }
}
