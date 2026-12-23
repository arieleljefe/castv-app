package com.castv.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.Deflater

class VncProtoTest {
    @Test fun llaveConBitsAlReves() {
        assertArrayEquals(byteArrayOf(0x86.toByte(), 0x46, 0, 0, 0, 0, 0, 0), VncProto.llave("ab"))
    }

    @Test fun conectaSinClaveYPintaUnBloqueZrle() {
        val datos = ByteArray(64)
        val d = Deflater()
        d.setInput(byteArrayOf(1, 30, 20, 10))   // bloque de un solo color: azul, verde, rojo
        val n = d.deflate(datos, 0, datos.size, Deflater.SYNC_FLUSH)
        val b = ByteArrayOutputStream()
        DataOutputStream(b).apply {
            write("RFB 003.008\n".toByteArray())
            writeByte(1); writeByte(1); writeInt(0)
            writeShort(2); writeShort(2); write(ByteArray(16)); writeInt(0)
            writeByte(0); writeByte(0); writeShort(1)
            writeShort(0); writeShort(0); writeShort(2); writeShort(2); writeInt(16)
            writeInt(n); write(datos, 0, n)
        }
        val p = VncProto(DataInputStream(ByteArrayInputStream(b.toByteArray())), ByteArrayOutputStream())
        p.conectar("")
        assertEquals(true, p.atender())
        assertEquals(0xFF0A141E.toInt(), p.pixeles[3])
    }
}
