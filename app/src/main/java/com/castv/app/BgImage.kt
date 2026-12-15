package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.media.ExifInterface
import android.net.Uri
import java.io.File

/**
 * [FONDO-IMG-1] Imagen de fondo elegida por la persona. Se copia (reducida, lado largo <= 1600 px) a
 * files/bg/bg.jpg, fuera de los respaldos; las claves bgimg y bgdim viven en las preferencias castv.
 */
object BgImage {
    private const val MAX_SIDE = 1600
    private var cacheKey = ""
    private var cacheBmp: Bitmap? = null

    private fun prefs(c: Context) = c.getSharedPreferences("castv", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(File(c.filesDir, "bg"), "bg.jpg")

    /** ¿Hay una imagen elegida y activa? */
    fun has(c: Context): Boolean = prefs(c).getBoolean("bgimg", false) && file(c).isFile

    /** ¿Hay una imagen guardada (activa o no)? [TEMAS-7] */
    fun hasFile(c: Context): Boolean = file(c).isFile

    /** Activa o apaga la imagen sin borrarla. [TEMAS-7] */
    fun setActive(c: Context, on: Boolean) { prefs(c).edit().putBoolean("bgimg", on && file(c).isFile).apply() }

    /** [FONDO-ARTE-1] Arte del tema: 0 = ninguno, 1 a 7 = ver ThemeArt. */
    fun artId(c: Context): Int = prefs(c).getInt("bgart", 0).coerceIn(0, ThemeArt.COUNT)

    /** Cuánto se oscurece la imagen, 0 a 90 (por defecto 50). */
    fun dim(c: Context): Int = prefs(c).getInt("bgdim", 50).coerceIn(0, 90)

    fun setDim(c: Context, v: Int) { prefs(c).edit().putInt("bgdim", v.coerceIn(0, 90)).apply() }

    /** [TEMAS-8b] Desenfoque de la imagen de fondo: 0 = ninguno (por defecto), 1 = poco, 2 = mucho. Clave `bgblur`; no toca el archivo guardado. */
    val blurNames = arrayOf("Ninguno", "Poco", "Mucho")

    fun blur(c: Context): Int = prefs(c).getInt("bgblur", 0).coerceIn(0, 2)

    fun setBlur(c: Context, v: Int) { prefs(c).edit().putInt("bgblur", v.coerceIn(0, 2)).apply() }

    /** [FONDO-PANEL-1] Transparencia de los paneles sobre la imagen o el arte: 0 = poca, 1 = media (por defecto), 2 = mucha. */
    fun panel(c: Context): Int = prefs(c).getInt("bgpanel", 1).coerceIn(0, 2)

    fun setPanel(c: Context, v: Int) { prefs(c).edit().putInt("bgpanel", v.coerceIn(0, 2)).apply() }

    /** Número que cambia cuando cambia la imagen o el oscurecido (0 = sin imagen); lo usa Themes.styleKey. */
    fun stamp(c: Context): Int {
        val art = artId(c)
        if (art > 0) return art * 1000000 + (dim(c) / 10 + 1) * 3 + panel(c)   // [FONDO-ARTE-1] [FONDO-PANEL-1] la transparencia también cuenta
        if (!has(c)) return 0
        return (((((file(c).lastModified() / 1000L) % 10000L).toInt() + 1) * 10 + dim(c) / 10) * 3 + panel(c)) * 3 + blur(c)   // [TEMAS-8b] el desenfoque también cuenta
    }

    /** Quita la imagen guardada. */
    fun clear(c: Context) {
        prefs(c).edit().putBoolean("bgimg", false).apply()
        try { file(c).delete() } catch (e: Exception) { }
        cacheKey = ""
        cacheBmp = null
    }

    /** Copia la imagen elegida (con su giro EXIF) a la carpeta propia. Llamar fuera del hilo principal. */
    fun save(c: Context, uri: Uri, activate: Boolean = true, dest: File? = null): Boolean {   // [FONDOS-1] dest: guardar en la galería sin tocar el fondo activo
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return false
            val orient = try {
                c.contentResolver.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (e: Exception) { ExifInterface.ORIENTATION_NORMAL }
            val deg = when (orient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (deg != 0f) {
                val m = Matrix().apply { postRotate(deg) }
                bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            }
            val big = maxOf(bmp.width, bmp.height)
            if (big > MAX_SIDE) {
                val f = MAX_SIDE.toFloat() / big
                bmp = Bitmap.createScaledBitmap(
                    bmp, (bmp.width * f).toInt().coerceAtLeast(1), (bmp.height * f).toInt().coerceAtLeast(1), true)
            }
            val dir = File(c.filesDir, "bg")
            dir.mkdirs()
            val tmp = File(dir, "bg.tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (dest != null) {   // [FONDOS-1]
                dest.parentFile?.mkdirs()
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) { tmp.delete(); return false }
                return true
            }
            val dst = file(c)
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) { tmp.delete(); return false }
            prefs(c).edit().putBoolean("bgimg", activate).apply()
            cacheKey = ""
            cacheBmp = null
            true
        } catch (e: Exception) {
            false
        } catch (e: OutOfMemoryError) {
            false
        }
    }


    // ------------------------------------------------------------------ [FONDOS-1] Mis fondos
    // Varias imágenes guardadas en files/bg/gal/ (fuera de los respaldos). Elegir una la copia a bg.jpg y la activa.
    // Claves en `castv`: bggal_daily (cambio al azar cada día), bggal_day (año*1000 + día del último sorteo), bggal_cur (nombre del archivo en uso).
    const val GAL_MAX = 30

    private fun galDir(c: Context) = File(File(c.filesDir, "bg"), "gal")

    /** Archivos de la galería, el más nuevo primero. */
    fun gallery(c: Context): List<File> =
        (galDir(c).listFiles { f -> f.isFile && f.name.startsWith("g_") && f.name.endsWith(".jpg") } ?: emptyArray<File>())
            .sortedByDescending { it.name }

    /** Añade una imagen a la galería (reducida igual que el fondo). Llamar fuera del hilo principal. */
    fun addToGallery(c: Context, uri: Uri): Boolean {
        if (gallery(c).size >= GAL_MAX) return false
        val name = "g_" + System.currentTimeMillis() + "_" + kotlin.random.Random.nextInt(1000, 9999) + ".jpg"
        return save(c, uri, false, File(galDir(c), name))
    }

    fun removeFromGallery(c: Context, f: File) {
        try { f.delete() } catch (e: Exception) { }
    }

    /** Pone una imagen de la galería como fondo activo (copia a bg.jpg, apaga el arte del tema). */
    fun useGallery(c: Context, f: File, activate: Boolean = true): Boolean {   // [FONDOS-2] activate=false: solo prepara la imagen (borrador del editor de temas)
        return try {
            if (!f.isFile) return false
            val dir = File(c.filesDir, "bg")
            dir.mkdirs()
            val tmp = File(dir, "bg.tmp")
            f.copyTo(tmp, true)
            val dst = file(c)
            if (dst.exists()) dst.delete()
            if (!tmp.renameTo(dst)) { tmp.delete(); return false }
            val ed = prefs(c).edit().putString("bggal_cur", f.name)
            if (activate) ed.putBoolean("bgimg", true).putInt("bgart", 0)
            ed.apply()
            cacheKey = ""
            cacheBmp = null
            true
        } catch (e: Exception) {
            false
        }
    }

    fun galleryDaily(c: Context): Boolean = prefs(c).getBoolean("bggal_daily", false)

    fun setGalleryDaily(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("bggal_daily", on).putInt("bggal_day", 0).apply()   // 0 = sortear en cuanto se pueda
    }

    /** Si está encendido y hoy no se ha sorteado, pone otra imagen de la galería (distinta de la actual si hay 2 o más). true si cambió. */
    fun galleryDailyTick(c: Context): Boolean {
        if (!galleryDaily(c)) return false
        val list = gallery(c)
        if (list.isEmpty()) return false
        val cal = java.util.Calendar.getInstance()
        val today = cal.get(java.util.Calendar.YEAR) * 1000 + cal.get(java.util.Calendar.DAY_OF_YEAR)
        if (prefs(c).getInt("bggal_day", 0) == today) return false
        val cur = prefs(c).getString("bggal_cur", "") ?: ""
        val pool = if (list.size > 1) list.filter { it.name != cur } else list
        val pick = pool[kotlin.random.Random.nextInt(pool.size)]
        prefs(c).edit().putInt("bggal_day", today).apply()
        return useGallery(c, pick)
    }

    /** Miniatura pequeña de una imagen de la galería (para la cuadrícula). */
    fun galleryThumb(f: File): Bitmap? {
        return try {
            val o = BitmapFactory.Options().apply { inSampleSize = 6 }
            BitmapFactory.decodeFile(f.path, o)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Capa que oscurece (negra en modo oscuro, blanca en claro). */
    fun veil(c: Context, night: Boolean): Drawable {
        val a = dim(c) * 255 / 100
        return ColorDrawable(if (night) Color.argb(a, 0, 0, 0) else Color.argb(a, 255, 255, 255))
    }

    /** [ACCESIBLE-39] Puntos del fondo (ya oscurecido) para medir contraste; null si no hay imagen ni arte. */
    fun samples(c: Context): IntArray? = try {
        windowDrawable(c)?.let { d ->
            val bmp = Bitmap.createBitmap(27, 48, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 27, 48)
            d.draw(android.graphics.Canvas(bmp))
            IntArray(27 * 48).also { bmp.getPixels(it, 0, 27, 0, 0, 27, 48); bmp.recycle() }
        }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }

    /** [FONDO-ARTE-1] Arte del tema con su capa que oscurece. */
    fun artDrawable(c: Context, art: Int, night: Boolean): Drawable =
        LayerDrawable(arrayOf(ThemeArt.drawable(art), veil(c, night)))

    /** Fondo de la ventana: el arte del tema si hay uno elegido; si no, la imagen; si no, nada. */
    fun windowDrawable(c: Context): Drawable? {
        val art = artId(c)
        if (art > 0) return artDrawable(c, art, Themes.isNight(c))
        return if (has(c)) drawable(c) else null
    }

    /** Fondo de ventana: la imagen (recortada al centro para llenar la pantalla) con una capa que la oscurece. */
    fun drawable(c: Context, night: Boolean = Themes.isNight(c)): Drawable? {
        if (!hasFile(c)) return null
        return try {
            val f = file(c)
            val lvl = blur(c)   // [TEMAS-8b]
            val key = f.lastModified().toString() + ":" + f.length() + ":" + lvl
            var bmp = if (key == cacheKey) cacheBmp else null
            if (bmp == null) {
                val raw = BitmapFactory.decodeFile(f.path) ?: return null
                bmp = if (lvl > 0) blurred(raw, lvl) else raw
                cacheBmp = bmp
                cacheKey = key
            }
            LayerDrawable(arrayOf(CropDrawable(bmp), veil(c, night)))
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /**
     * [TEMAS-8b] Desenfoque sin depender de la versión de Android: la imagen se reduce mucho, se
     * suaviza con dos pasadas de «caja» y CropDrawable la estira al pintar (con filtro). Poco = 1/10, Mucho = 1/24.
     */
    private fun blurred(src: Bitmap, level: Int): Bitmap {
        val f = if (level == 1) 10 else 24
        val w = (src.width / f).coerceAtLeast(8)
        val h = (src.height / f).coerceAtLeast(8)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        repeat(2) { boxBlur(px, w, h, 2) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        val n = 2 * r + 1
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = px[y * w + (x + k).coerceIn(0, w - 1)]
                sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255
            }
            tmp[y * w + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
        }
        for (y in 0 until h) for (x in 0 until w) {
            var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) {
                val p = tmp[(y + k).coerceIn(0, h - 1) * w + x]
                sr += (p shr 16) and 255; sg += (p shr 8) and 255; sb += p and 255
            }
            px[y * w + x] = (0xFF shl 24) or ((sr / n) shl 16) or ((sg / n) shl 8) or (sb / n)
        }
    }

    private class CropDrawable(private val bmp: Bitmap) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val s = maxOf(b.width().toFloat() / bmp.width, b.height().toFloat() / bmp.height)
            val w = bmp.width * s
            val h = bmp.height * s
            val l = b.left + (b.width() - w) / 2f
            val t = b.top + (b.height() - h) / 2f
            canvas.save()
            canvas.clipRect(b)
            canvas.drawBitmap(bmp, null, RectF(l, t, l + w, t + h), paint)
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}
