package com.castv.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.annotation.RequiresApi
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Miniaturas de video y carátulas de música, con caché en memoria y carga en segundo plano. */
object Thumbs {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8L).toInt().coerceAtLeast(1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    // [UI-3a] carátula grande (720×540) para el mini reproductor expandido; caché aparte de las miniaturas
    private val bigCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val failedBig = ConcurrentHashMap.newKeySet<String>()

    fun cachedBig(item: MediaItem): Bitmap? = bigCache.get(key(item))

    /** Devuelve null si no hay imagen grande (Android 9 o anterior, o sin carátula). */
    fun loadBig(context: Context, item: MediaItem, onDone: (Bitmap?) -> Unit) {
        val k = key(item)
        if ((Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && customFile(context, item) == null) || failedBig.contains(k)) {   // [ETIQUETAS-1]
            onDone(null)
            return
        }
        val app = context.applicationContext
        pool.execute {
            val bmp = try {   // [ETIQUETAS-1] la carátula propia manda; sin ella, la del archivo (Android 10 o más)
                customBitmap(app, item, 720) ?: (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) fetchBig(app, item) else null)
            } catch (e: Throwable) { null }
            if (bmp != null) bigCache.put(k, bmp) else failedBig.add(k)
            main.post { onDone(bmp) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun fetchBig(ctx: Context, item: MediaItem): Bitmap {
        val base = if (item.isMusic) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                   else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return ctx.contentResolver.loadThumbnail(ContentUris.withAppendedId(base, item.id), Size(720, 540), null)
    }

    // ------------------------------------------------- [ETIQUETAS-1] Carátula propia de una pista de música
    // Se guarda reducida (cuadrada, 720 px, JPG) en `filesDir/covers`; el archivo de música no se toca. La clave es la de Store
    // (tipo + nombre + duración), así que sobrevive a los reescaneos. No viaja en el respaldo.

    private fun coverName(item: MediaItem): String =
        MessageDigest.getInstance("SHA-1").digest(Store.key(item).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }.take(24) + ".jpg"

    /** El archivo de la carátula propia de [item], o null si no tiene. */
    fun customFile(ctx: Context, item: MediaItem): File? {
        if (!item.isMusic) return null
        val f = File(File(ctx.applicationContext.filesDir, "covers"), coverName(item))
        return if (f.isFile) f else PodArt.file(ctx, item.name)   // [VIAJE-2c] la elegida a mano manda
    }

    fun hasCustom(ctx: Context, item: MediaItem): Boolean = customFile(ctx, item) != null

    private fun customBitmap(ctx: Context, item: MediaItem, max: Int): Bitmap? {
        val f = customFile(ctx, item) ?: return null
        val b = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        return if (b.width > max || b.height > max) Bitmap.createScaledBitmap(b, max, max, true) else b
    }

    /** Olvida lo que había en memoria de [item] para que la próxima vez se lea de nuevo. */
    fun forget(item: MediaItem) {
        val k = key(item)
        cache.remove(k)
        bigCache.remove(k)
        failed.remove(k)
        failedBig.remove(k)
    }

    /** Guarda la imagen elegida como carátula de [item] (recorte cuadrado al centro). Devuelve false si no se pudo usar. Llamar fuera del hilo principal. */
    fun setCustom(ctx: Context, item: MediaItem, uri: Uri): Boolean {
        if (!item.isMusic) return false
        try {
            val app = ctx.applicationContext
            val cr = app.contentResolver
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            if (o.outWidth <= 0 || o.outHeight <= 0) return false
            var sample = 1
            while (o.outWidth / (sample * 2) >= 720 && o.outHeight / (sample * 2) >= 720) sample *= 2
            val o2 = BitmapFactory.Options()
            o2.inSampleSize = sample
            val src = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) } ?: return false
            val side = minOf(src.width, src.height)
            val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            val out = if (side > 720) Bitmap.createScaledBitmap(sq, 720, 720, true) else sq
            val dir = File(app.filesDir, "covers")
            if (!dir.exists() && !dir.mkdirs()) return false
            val tmp = File(dir, "tmp.part")
            tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            val dest = File(dir, coverName(item))
            dest.delete()
            if (!tmp.renameTo(dest)) { tmp.delete(); return false }
            forget(item)
            return true
        } catch (e: OutOfMemoryError) {
            return false
        } catch (e: Exception) {
            DebugLog.err("THUMBS caratula-propia", e)
            return false
        }
    }

    /** Quita la carátula propia de [item]: vuelve la del archivo. */
    fun removeCustom(ctx: Context, item: MediaItem) {
        customFile(ctx, item)?.delete()
        forget(item)
    }

    fun key(item: MediaItem) = (if (item.isMusic) "a" else "v") + item.id

    fun cached(item: MediaItem): Bitmap? = cache.get(key(item))

    fun isKnownMissing(item: MediaItem) = failed.contains(key(item))

    /** Carga en segundo plano y devuelve el resultado en el hilo principal (null si no hay imagen). */
    fun load(context: Context, item: MediaItem, onDone: (Bitmap?) -> Unit) {
        val k = key(item)
        val app = context.applicationContext
        pool.execute {
            val bmp = try { fetch(app, item) } catch (e: Throwable) { null }
            if (bmp != null) cache.put(k, bmp) else failed.add(k)
            main.post { onDone(bmp) }
        }
    }

    @Suppress("DEPRECATION")
    private fun fetch(ctx: Context, item: MediaItem): Bitmap? {
        customBitmap(ctx, item, 240)?.let { return it }   // [ETIQUETAS-1]
        val cr = ctx.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val base = if (item.isMusic) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                       else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            return cr.loadThumbnail(ContentUris.withAppendedId(base, item.id), Size(240, 180), null)
        }
        return if (item.isMusic) {
            if (item.albumId <= 0) return null
            val art = ContentUris.withAppendedId(
                android.net.Uri.parse("content://media/external/audio/albumart"), item.albumId)
            cr.openInputStream(art)?.use { BitmapFactory.decodeStream(it) }
        } else {
            MediaStore.Video.Thumbnails.getThumbnail(
                cr, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        }
    }
}
