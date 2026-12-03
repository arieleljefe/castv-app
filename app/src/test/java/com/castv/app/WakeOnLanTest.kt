package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [WOL-1] La parte pura de Wake-on-LAN: leer la MAC, armar el paquete y elegir destinos. */
class WakeOnLanTest {

    private val mac = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte(), 0xEE.toByte(), 0xFF.toByte())

    @Test fun leeLasFormasComunes() {
        assertArrayEquals(mac, WakeOnLan.parse("AA:BB:CC:DD:EE:FF"))
        assertArrayEquals(mac, WakeOnLan.parse("aa-bb-cc-dd-ee-ff"))
        assertArrayEquals(mac, WakeOnLan.parse("aabb.ccdd.eeff"))
        assertArrayEquals(mac, WakeOnLan.parse(" aabbccddeeff "))
    }

    @Test fun rechazaLoQueNoEsUnaMac() {
        assertNull(WakeOnLan.parse(""))
        assertNull(WakeOnLan.parse("12:34"))
        assertNull(WakeOnLan.parse("GG:BB:CC:DD:EE:FF"))
        assertNull(WakeOnLan.parse("AA:BB:CC:DD:EE:FF:00"))
    }

    @Test fun formatoCanonico() {
        assertEquals("aa:bb:cc:dd:ee:ff", WakeOnLan.format("AA-BB-CC-DD-EE-FF"))
        assertEquals("", WakeOnLan.format("no es mac"))
    }

    @Test fun paqueteMagico() {
        val p = WakeOnLan.packet(mac)
        assertEquals(102, p.size)
        for (i in 0 until 6) assertEquals(0xFF.toByte(), p[i])
        for (r in 0 until 16) assertArrayEquals(mac, p.copyOfRange(6 + r * 6, 12 + r * 6))
    }

    @Test fun destinos() {
        val t = WakeOnLan.targets("192.168.100.20")
        assertTrue(t.contains("192.168.100.255"))
        assertTrue(t.contains("255.255.255.255"))
        assertTrue(t.contains("192.168.100.20"))
        assertEquals(listOf("255.255.255.255", "pc"), WakeOnLan.targets("pc"))
    }

    @Test fun tablaArp() {
        val l = listOf(
            "IP address       HW type     Flags       HW address            Mask     Device",
            "192.168.100.14   0x1         0x2         00:00:00:00:00:00     *        wlan0",
            "192.168.100.20   0x1         0x2         AA:BB:CC:DD:EE:FF     *        wlan0")
        assertEquals("aa:bb:cc:dd:ee:ff", WakeOnLan.parseArp(l, "192.168.100.20"))
        assertEquals("", WakeOnLan.parseArp(l, "192.168.100.14"))
        assertEquals("", WakeOnLan.parseArp(l, "192.168.100.99"))
    }
}
