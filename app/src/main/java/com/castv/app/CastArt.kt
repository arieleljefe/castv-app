package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * [TV-UNIVERSAL-2c] La carátula de la canción que se manda a un Chromecast. El receptor de Google la pide por una dirección
 * con CORS, así que el teléfono la sirve en `/art/<n>.jpg` (ver [MediaServer]). Usa [Thumbs], la misma fuente de la app, que
 * prefiere la carátula editada en CASTV. Una sola a la vez, solo para la canción a la que pertenece y solo unos minutos.
 * Nada de esto va al /log con nombres ni enlaces (R9).
 */
object CastArt {
    private class Pending(val key: String, val n: Int, val item: MediaItem, val at: Long)

    @Volatile private var pending: Pending? = null
    private var counter = 0
    private const val TTL_MS = 30 * 60_000L

    /** Deja lista la carátula de [item] (música) para la dirección de archivo `/audio/<id>.`. */
    @Synchronized
    fun offer(item: MediaItem) {
        if (!item.isMusic) return
        counter++
        pending = Pending("/audio/" + item.id + ".", counter, item, System.currentTimeMillis())
    }

    private fun live(): Pending? {
        val p = pending ?: return null
        return if (System.currentTimeMillis() - p.at > TTL_MS) null else p
    }

    /** Dirección `/art/<n>.jpg` para anunciar junto con [mediaUrl], o null si esa canción no tiene carátula ofrecida. */
    fun urlFor(mediaUrl: String): String? {
        val p = live() ?: return null
        if (!TvSubs.pathOf(mediaUrl).startsWith(p.key)) return null
        val base = mediaUrl.substringBefore("://") + "://" + mediaUrl.substringAfter("://").substringBefore("/")
        return base + "/art/" + p.n + ".jpg"
    }

    /** El JPEG de la carátula número [n], o null si ya no es la actual o la canción no tiene imagen. Llamar fuera del hilo principal. */
    fun bytesFor(ctx: Context, n: Int): ByteArray? {
        val p = live() ?: return null
        if (p.n != n) return null
        val item = p.item
        if (Thumbs.isKnownMissing(item)) return null
        var bmp: Bitmap? = Thumbs.cached(item)
        if (bmp == null) {
            val got = AtomicReference<Bitmap?>(null)
            val latch = CountDownLatch(1)
            Thumbs.load(ctx, item) { b -> got.set(b); latch.countDown() }
            try { latch.await(6, TimeUnit.SECONDS) } catch (e: InterruptedException) { }
            bmp = got.get()
        }
        if (bmp == null) return null
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos)
        return bos.toByteArray()
    }
}
