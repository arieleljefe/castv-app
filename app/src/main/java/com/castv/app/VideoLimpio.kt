package com.castv.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer

/** [PRIVACIDAD-VIDEOS-1] Copia un video sin recodificar (solo imagen y sonido), sin ubicación ni metadatos. */
object VideoLimpio {

    /** Devuelve la copia dentro de [dir]. Lanza excepción si no se puede copiar entero. */
    fun copiar(ctx: Context, uri: Uri, dir: File, cancelado: () -> Boolean): File {
        val size = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        dir.mkdirs()
        if (size > 0 && dir.usableSpace < size + 50L * 1024 * 1024) throw IllegalStateException("falta espacio")

        var rotation = 0
        val meta = MediaMetadataRetriever()
        try {
            meta.setDataSource(ctx, uri)
            rotation = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally {
            meta.release()
        }

        val ex = MediaExtractor()
        var muxer: MediaMuxer? = null
        var out: File? = null
        var ok = false
        try {
            ex.setDataSource(ctx, uri, null)
            val formats = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
            val mimes = formats.map { it.getString(MediaFormat.KEY_MIME) ?: "" }
            if (mimes.none { it.startsWith("video/") }) throw IllegalStateException("sin pista de video")
            val webm = mimes.any { it == "video/x-vnd.on2.vp8" || it == "video/x-vnd.on2.vp9" }
            val ext = if (webm) "webm" else "mp4"
            val f = File(dir, baseName(ctx, uri) + "." + ext)
            out = f
            val mx = MediaMuxer(f.absolutePath,
                if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx

            val map = HashMap<Int, Int>()
            var max = 8 * 1024 * 1024
            formats.forEachIndexed { i, fm ->
                if (mimes[i].startsWith("video/") || mimes[i].startsWith("audio/")) {
                    map[i] = mx.addTrack(fm)
                    ex.selectTrack(i)
                    if (fm.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
                        max = maxOf(max, fm.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
            if (!webm) mx.setOrientationHint(rotation)
            mx.start()

            val buf = ByteBuffer.allocate(max)
            val info = MediaCodec.BufferInfo()
            while (true) {
                if (cancelado()) throw InterruptedException("cancelado")
                val n = ex.readSampleData(buf, 0)
                if (n < 0) break
                val track = map[ex.sampleTrackIndex]
                if (track != null) {
                    val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
                        MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                    info.set(0, n, maxOf(0L, ex.sampleTime), flags)
                    mx.writeSampleData(track, buf, info)
                }
                ex.advance()
            }
            mx.stop()
            ok = true
            return f
        } finally {
            try { muxer?.release() } catch (e: Exception) { DebugLog.err("PRIVACIDAD-VIDEOS cerrar", e) }
            ex.release()
            if (!ok) out?.delete()
        }
    }

    private fun baseName(ctx: Context, uri: Uri): String {
        var name: String? = null
        try {
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        } catch (e: Exception) {
            DebugLog.err("PRIVACIDAD-VIDEOS nombre", e)
        }
        return (name ?: "video").substringBeforeLast('.').replace('/', '_').take(60).ifBlank { "video" }
    }
}
