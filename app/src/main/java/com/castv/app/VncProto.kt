package com.castv.app

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** [VNC-50] Cliente mínimo del protocolo de VNC (RFB 3.3 a 3.8): sin clave o con clave VNC; ZRLE, CopyRect y Raw. */
class VncProto(private val ins: DataInputStream, out: OutputStream) {
    private val salida = DataOutputStream(out)
    private val zlib = Inflater()
    private var comprimido = ByteArray(0)

    var ancho = 0
        private set
    var alto = 0
        private set
    var pixeles = IntArray(0)
        private set

    private fun leer(n: Int): ByteArray = ByteArray(n).also { ins.readFully(it) }

    private fun motivo(): String {
        val n = ins.readInt()
        return if (n in 0..2000) String(leer(n), Charsets.UTF_8) else ""
    }

    fun conectar(clave: String) {
        val v = String(leer(12), Charsets.US_ASCII)
        if (!v.startsWith("RFB ")) throw IOException("Eso no es un servidor VNC")
        val mayor = v.substring(4, 7).toIntOrNull() ?: 3
        val menor = v.substring(8, 11).toIntOrNull() ?: 3
        val m = if (mayor > 3 || menor >= 8) 8 else if (menor == 7) 7 else 3
        enviar { write("RFB 003.00$m\n".toByteArray()) }
        val tipo: Int
        if (m == 3) {
            tipo = ins.readInt()
            if (tipo == 0) throw IOException("El servidor rechazó la conexión: " + motivo())
        } else {
            val n = ins.readUnsignedByte()
            if (n == 0) throw IOException("El servidor rechazó la conexión: " + motivo())
            val tipos = leer(n).map { it.toInt() and 255 }
            tipo = if (clave.isNotEmpty() && 2 in tipos) 2 else if (1 in tipos) 1 else if (2 in tipos) 2 else
                throw IOException("El servidor pide un tipo de acceso que CASTV no admite: activa la «clave VNC»")
            enviar { writeByte(tipo) }
        }
        if (tipo == 2) {
            if (clave.isEmpty()) throw IOException("Este servidor pide clave")
            val reto = leer(16)
            enviar { write(respuesta(clave, reto)) }
        } else if (tipo != 1) throw IOException("Tipo de acceso no admitido")
        if ((tipo == 2 || m == 8) && ins.readInt() != 0) throw IOException("Clave incorrecta o acceso rechazado")
        enviar { writeByte(1) }   // compartido: no echa a otros
        val w = ins.readUnsignedShort()
        val h = ins.readUnsignedShort()
        leer(16)
        motivo()   // nombre del equipo
        tamano(w, h)
        // 32 bits, azul primero; codificaciones: ZRLE, CopyRect, Raw y cambio de tamaño
        enviar {
            write(byteArrayOf(0, 0, 0, 0, 32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0))
            writeByte(2); writeByte(0); writeShort(4)
            writeInt(16); writeInt(1); writeInt(0); writeInt(-223)
        }
        pedir(false)
    }

    private fun tamano(w: Int, h: Int) {
        if (w <= 0 || h <= 0 || w.toLong() * h > 7680L * 4320L) throw IOException("Tamaño de pantalla no admitido")
        ancho = w
        alto = h
        pixeles = IntArray(w * h)
    }

    @Synchronized private fun enviar(f: DataOutputStream.() -> Unit) {
        salida.f()
        salida.flush()
    }

    fun pedir(soloCambios: Boolean) = enviar {
        writeByte(3); writeByte(if (soloCambios) 1 else 0); writeShort(0); writeShort(0); writeShort(ancho); writeShort(alto)
    }

    fun raton(botones: Int, x: Int, y: Int) = enviar { writeByte(5); writeByte(botones); writeShort(x); writeShort(y) }

    fun tecla(simbolo: Int, abajo: Boolean) = enviar { writeByte(4); writeByte(if (abajo) 1 else 0); writeShort(0); writeInt(simbolo) }

    /** Lee un mensaje del servidor. true = cambió la imagen. */
    fun atender(): Boolean {
        when (ins.readUnsignedByte()) {
            0 -> {
                ins.readUnsignedByte()
                var nuevoTamano = false
                repeat(ins.readUnsignedShort()) {
                    val x = ins.readUnsignedShort()
                    val y = ins.readUnsignedShort()
                    val w = ins.readUnsignedShort()
                    val h = ins.readUnsignedShort()
                    val cod = ins.readInt()
                    if (cod == -223) { tamano(w, h); nuevoTamano = true }
                    else {
                        if (x + w > ancho || y + h > alto) throw IOException("Imagen fuera de la pantalla")
                        when (cod) {
                            0 -> raw(x, y, w, h)
                            1 -> copiar(x, y, w, h)
                            16 -> zrle(x, y, w, h)
                            else -> throw IOException("Codificación no admitida ($cod)")
                        }
                    }
                }
                pedir(!nuevoTamano)
                return true
            }
            1 -> { ins.readUnsignedByte(); ins.readUnsignedShort(); leer(ins.readUnsignedShort() * 6) }
            2 -> { }
            3 -> {   // portapapeles del PC: se descarta
                leer(3)
                var n = ins.readInt()
                if (n < 0) throw IOException("Mensaje no admitido")
                val tira = ByteArray(4096)
                while (n > 0) { val k = minOf(n, tira.size); ins.readFully(tira, 0, k); n -= k }
            }
            else -> throw IOException("Mensaje desconocido del servidor")
        }
        return false
    }

    private fun raw(x: Int, y: Int, w: Int, h: Int) {
        val fila = ByteArray(w * 4)
        for (j in 0 until h) {
            ins.readFully(fila)
            for (i in 0 until w) pixeles[(y + j) * ancho + x + i] = color(fila, i * 4)
        }
    }

    private fun copiar(x: Int, y: Int, w: Int, h: Int) {
        val ox = ins.readUnsignedShort()
        val oy = ins.readUnsignedShort()
        if (ox + w > ancho || oy + h > alto) throw IOException("Copia fuera de la pantalla")
        val t = IntArray(w * h)
        for (j in 0 until h) System.arraycopy(pixeles, (oy + j) * ancho + ox, t, j * w, w)
        for (j in 0 until h) System.arraycopy(t, j * w, pixeles, (y + j) * ancho + x, w)
    }

    private fun color(b: ByteArray, i: Int): Int =
        (0xFF shl 24) or ((b[i + 2].toInt() and 255) shl 16) or ((b[i + 1].toInt() and 255) shl 8) or (b[i].toInt() and 255)

    // ---------------------------------------------------- ZRLE (una sola corriente zlib en toda la sesión)

    private val bloque = ByteArray(8192)
    private var pos = 0
    private var hay = 0

    private fun z(): Int {
        if (pos == hay) {
            hay = zlib.inflate(bloque)
            pos = 0
            if (hay == 0) throw IOException("Datos comprimidos incompletos")
        }
        return bloque[pos++].toInt() and 255
    }

    private fun cpixel(): Int {
        val b = z()
        val g = z()
        val r = z()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun largo(): Int {
        var n = 1
        do { val v = z(); n += v } while (v == 255)
        return n
    }

    private fun zrle(x: Int, y: Int, w: Int, h: Int) {
        val n = ins.readInt()
        if (n < 0 || n > 64 * 1024 * 1024) throw IOException("Bloque demasiado grande")
        if (comprimido.size < n) comprimido = ByteArray(n)
        ins.readFully(comprimido, 0, n)
        zlib.setInput(comprimido, 0, n)
        for (ty in y until y + h step 64) for (tx in x until x + w step 64) {
            val tw = minOf(64, x + w - tx)
            val th = minOf(64, y + h - ty)
            val t = IntArray(tw * th)
            val sub = z()
            when {
                sub == 0 -> for (i in t.indices) t[i] = cpixel()
                sub == 1 -> t.fill(cpixel())
                sub in 2..16 -> {
                    val paleta = IntArray(sub) { cpixel() }
                    val bits = if (sub == 2) 1 else if (sub <= 4) 2 else 4
                    for (j in 0 until th) {
                        var v = 0
                        var quedan = 0
                        for (i in 0 until tw) {
                            if (quedan == 0) { v = z(); quedan = 8 }
                            quedan -= bits
                            t[j * tw + i] = paleta[(v shr quedan) and ((1 shl bits) - 1)]
                        }
                    }
                }
                sub == 128 || sub >= 130 -> {
                    val paleta = if (sub == 128) null else IntArray(sub - 128) { cpixel() }
                    var i = 0
                    while (i < t.size) {
                        val c: Int
                        var veces = 1
                        if (paleta == null) { c = cpixel(); veces = largo() }
                        else {
                            val k = z()
                            c = paleta[k and 127]
                            if (k >= 128) veces = largo()
                        }
                        val fin = minOf(t.size, i + veces)
                        t.fill(c, i, fin)
                        i = fin
                    }
                }
                else -> throw IOException("Bloque ZRLE no válido")
            }
            for (j in 0 until th) System.arraycopy(t, j * tw, pixeles, (ty + j) * ancho + tx, tw)
        }
        // lo que quede del cierre del bloque se consume antes de recibir el siguiente
        while (!zlib.needsInput()) if (zlib.inflate(bloque) == 0) break
        pos = 0
        hay = 0
    }

    companion object {
        /** La clave VNC usa hasta 8 caracteres, con los bits de cada byte al revés. */
        fun llave(clave: String): ByteArray {
            val b = clave.toByteArray(Charsets.ISO_8859_1)
            return ByteArray(8) { i -> if (i < b.size) (Integer.reverse(b[i].toInt() and 255) ushr 24).toByte() else 0 }
        }

        fun respuesta(clave: String, reto: ByteArray): ByteArray {
            val c = Cipher.getInstance("DES/ECB/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(llave(clave), "DES"))
            val out = ByteArrayOutputStream()
            out.write(c.doFinal(reto))
            return out.toByteArray()
        }
    }
}
