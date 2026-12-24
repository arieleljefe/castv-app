package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** [VIAJE-2c] Carátula del podcast para cada episodio bajado, guardada en el teléfono por nombre de archivo. No toca el audio. */
object PodArt {
    private const val MAX_BYTES = 6 * 1024 * 1024
    private val ext = Regex("\\.[A-Za-z0-9]{2,4}$")

    private fun target(ctx: Context, fileName: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(ext.replace(fileName, "").lowercase().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(24)
        return File(File(ctx.applicationContext.filesDir, "podart"), "$h.jpg")
    }

    fun file(ctx: Context, fileName: String): File? = target(ctx, fileName).takeIf { it.isFile }

    /** Baja la imagen en segundo plano. Si algo falla, el episodio se queda sin carátula. */
    fun save(ctx: Context, fileName: String, imageUrl: String) {
        if (!imageUrl.startsWith("http", ignoreCase = true)) return
        val app = ctx.applicationContext
        Thread {
            try {
                val c = URL(imageUrl).openConnection() as HttpURLConnection
                c.connectTimeout = 10000
                c.readTimeout = 15000
                val bytes = try {
                    c.inputStream.use { ins ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16384)
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > MAX_BYTES) throw java.io.IOException("imagen demasiado grande")
                        }
                        out.toByteArray()
                    }
                } finally { c.disconnect() }
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var sample = 1
                while (minOf(o.outWidth, o.outHeight) / (sample * 2) >= 720) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: return@Thread
                val side = minOf(bmp.width, bmp.height)
                val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
                val small = if (side > 720) Bitmap.createScaledBitmap(square, 720, 720, true) else square
                val dest = target(app, fileName)
                dest.parentFile?.mkdirs()
                dest.outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            } catch (e: Throwable) {
                DebugLog.add("VIAJE-2c caratula: ${e.javaClass.simpleName}")
            }
        }.start()
    }
}
