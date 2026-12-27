package com.castv.app

import android.content.Context
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Modelo UVR MDX-Net 9482 (saca la voz). Se baja una vez y se comprueba su suma. */
object SeparaModelo {
    // [CREDITO-UVR-1] primero la fuente oficial de UVR; la copia de Hugging Face queda de reserva. La suma manda en las dos.
    private val DIRECCIONES = listOf(
        "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR_MDXNET_9482.onnx",
        "https://huggingface.co/seanghay/uvr_models/resolve/main/UVR_MDXNET_9482.onnx")
    const val SUMA = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"
    const val BYTES = 29_704_436L

    fun archivo(c: Context) = File(c.filesDir, "separa/UVR_MDXNET_9482.onnx")

    fun listo(c: Context) = archivo(c).length() == BYTES

    /** Llamar fuera del hilo principal. */
    fun bajar(c: Context, avance: (Int) -> Unit) {
        for ((i, direccion) in DIRECCIONES.withIndex()) {
            try {
                bajarDe(c, direccion, avance)
                return
            } catch (e: IOException) {
                if (i == DIRECCIONES.lastIndex) throw e
            }
        }
    }

    private fun bajarDe(c: Context, direccion: String, avance: (Int) -> Unit) {
        val fin = archivo(c)
        if (listo(c)) return
        fin.parentFile?.mkdirs()
        val temp = File(fin.path + ".part")
        val con = URL(direccion).openConnection() as HttpURLConnection
        con.connectTimeout = 20_000
        con.readTimeout = 30_000
        try {
            if (con.responseCode != 200) throw IOException("HTTP ${con.responseCode}")
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            con.inputStream.use { entra ->
                temp.outputStream().use { sale ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = entra.read(buf)
                        if (n < 0) break
                        sale.write(buf, 0, n)
                        md.update(buf, 0, n)
                        total += n
                        avance((total * 100 / BYTES).toInt().coerceAtMost(100))
                    }
                }
            }
            val suma = md.digest().joinToString("") { "%02x".format(it) }
            if (suma != SUMA) throw IOException("El modelo llegó dañado o cambió")
            if (!temp.renameTo(fin)) throw IOException("No se pudo guardar el modelo")
        } finally {
            temp.delete()
            con.disconnect()
        }
    }
}
