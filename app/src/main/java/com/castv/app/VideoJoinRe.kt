package com.castv.app

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.FileInputStream
import kotlin.concurrent.thread

/**
 * [UNIR-3] [UNIR-4] Une videos (y audios) que NO son iguales (otro giro, códec, tamaño o audio) RECODIFICÁNDOLOS con Media3 Transformer
 * (una secuencia de videos: H.264 + AAC). Se usa cuando la unión sin recodificar (VideoJoin, UNIR-1) avisa que no cuadran.
 * Todos se ajustan al tamaño del primero (el lado largo se limita a 1920) conservando la proporción, con bandas negras si hace falta.
 * [UNIR-6] Con photoMs mayor que 0 hay FOTOS: isPhoto dice cuáles uris lo son (null = todas). Cada foto se pasa a un JPG de la caché
 * ya girado y reducido (lado largo máx. 1920) y dura photoMs milisegundos. Solo fotos: sin sonido. [UNIR-6b] Fotos con videos: se
 * fuerza una pista de audio (silencio en las fotos) con Composition.Builder.experimentalSetForceAudioTrack.
 * [VID-4b] Con fadeSec mayor que 0 (1 a 3) la unión entera empieza y termina con fundido (imagen y sonido): efectos de la composición
 * (los de VideoExtras: FadeMatrix y FadeAudio) con la duración total sumada de los videos, audios y fotos.
 * [UNIR-7] Con dipMs mayor que 0 cada clip baja a negro al terminar y sube desde negro al empezar (fundido a negro ENTRE clips, no cruzado:
 * Media3 1.3.1 no trae transiciones cruzadas); el primero no baja al empezar ni el último al terminar (eso lo hace fadeSec), y el fundido se limita a un tercio de lo que dura el clip.
 * [UNIR-5] El parámetro orient permite pedir la salida vertical u horizontal en lugar del formato del primero.
 * PIERDE algo de calidad y tarda. Trabaja en un archivo temporal de la caché y al terminar lo copia a Descargas como
 * «… (unido).mp4» (el Taller lo reconoce por el nombre); si falla o se cancela, no queda nada a medias. Mismo candado
 * (Mp3Converter.running) y avisos (LinkJobNotifier) que el resto. Transformer debe usarse desde el hilo principal, por eso el
 * avance se vigila con un Handler y solo la copia final va en un hilo. No guarda ni escribe en el /log los nombres (R9).
 */
@androidx.annotation.OptIn(UnstableApi::class)
object VideoJoinRe {
    private const val MAX_LONG_SIDE = 1920   // [UNIR-4] con video = false une audios de cualquier formato a «… (unido).m4a» (AAC)

    const val ORIENT_FIRST = 0       // [UNIR-5] formato de salida: como el primero (con su proporción)
    const val ORIENT_PORTRAIT = 1    // [UNIR-5] vertical: lado corto de ancho, lado largo de alto
    const val ORIENT_LANDSCAPE = 2   // [UNIR-5] horizontal: lado largo de ancho, lado corto de alto

    @Volatile private var cancelFlag = false

    private const val PHOTO_DIR = "castv_unir_fotos"   // [UNIR-6] JPG temporales en la caché; se borran al terminar

    /** [UNIR-6] Copia cada foto a la caché, la gira según su EXIF y la reduce; devuelve los JPG listos o null si alguna no se pudo leer. */
    private fun prepPhotos(app: Context, uris: List<Uri>): List<Uri>? {
        val dir = File(app.cacheDir, PHOTO_DIR)
        try { dir.deleteRecursively() } catch (e: Exception) { }
        dir.mkdirs()
        val out = ArrayList<Uri>()
        for (k in uris.indices) {
            val raw = File(dir, "raw_$k")
            try {
                val input = app.contentResolver.openInputStream(uris[k]) ?: return null
                input.use { i -> raw.outputStream().use { o -> i.copyTo(o) } }
                val opt = BitmapFactory.Options()
                opt.inJustDecodeBounds = true
                BitmapFactory.decodeFile(raw.absolutePath, opt)
                if (opt.outWidth <= 0 || opt.outHeight <= 0) return null
                var sample = 1
                while (maxOf(opt.outWidth, opt.outHeight) / sample > MAX_LONG_SIDE * 2) sample *= 2
                val dec = BitmapFactory.Options()
                dec.inSampleSize = sample
                val bmp = BitmapFactory.decodeFile(raw.absolutePath, dec) ?: return null
                var deg = 0
                try {
                    val o = android.media.ExifInterface(raw.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
                    if (o == 6) deg = 90 else if (o == 3) deg = 180 else if (o == 8) deg = 270
                } catch (e: Exception) { }
                var fin = bmp
                if (deg != 0) {
                    val mx = Matrix()
                    mx.postRotate(deg.toFloat())
                    fin = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, mx, true)
                    if (fin !== bmp) bmp.recycle()
                }
                val jpg = File(dir, "f_$k.jpg")
                jpg.outputStream().use { fin.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                fin.recycle()
                out.add(Uri.fromFile(jpg))
            } catch (e: Throwable) {
                return null
            } finally {
                try { raw.delete() } catch (e: Exception) { }
            }
        }
        return out
    }

    /** [UNIR-6] Ancho y alto (sin cargar la imagen) de una foto ya preparada. */
    private fun photoSize(app: Context, u: Uri): Pair<Int, Int> {
        val opt = BitmapFactory.Options()
        opt.inJustDecodeBounds = true
        try { app.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opt) } } catch (e: Exception) { }
        return Pair(opt.outWidth, opt.outHeight)
    }

    private fun even(v: Int): Int = maxOf(2, v - (v % 2))

    private fun finish(app: Context, act: Activity, dlg: AlertDialog?, ok: Boolean, cancelled: Boolean, message: String, savedAs: String, uri: Uri?) {
        Mp3Converter.running.set(false)
        try { File(app.cacheDir, PHOTO_DIR).deleteRecursively() } catch (e: Exception) { }   // [UNIR-6]
        if (dlg != null) { try { dlg.dismiss() } catch (e: Exception) { } }
        val front = !act.isFinishing && !act.isDestroyed &&
            ((act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState
                ?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true)
        if (cancelled) {
            if (dlg == null) LinkJobNotifier.clear(app)
            CastvToast.makeText(app, "Unión cancelada", Toast.LENGTH_LONG).show()
        } else if (ok) {
            if (dlg != null || front) {
                if (dlg == null) LinkJobNotifier.clear(app)
                SavedFile.offer(act, "🔗", savedAs, uri)
            } else {
                LinkJobNotifier.done(app, "🔗 Guardado en Descargas", savedAs, uri)
            }
        } else {
            if (dlg == null) LinkJobNotifier.done(app, "🔗 No se pudo unir", message, null)
            CastvToast.makeText(app, "No se pudo unir: $message", Toast.LENGTH_LONG).show()
        }
    }

    /** Copia el temporal a Descargas (en un hilo) y avisa en el principal. */
    private fun saveTemp(app: Context, act: Activity, dlg: AlertDialog?, tmp: File, name: String, video: Boolean) {
        thread {
            var sink: Mp3Converter.Sink? = null
            var ok = false
            var savedAs = ""
            var uri: Uri? = null
            var msg = "No se pudo guardar en Descargas"
            try {
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + (if (video) " (unido).mp4" else " (unido).m4a"), if (video) "video/mp4" else "audio/mp4")
                sink = s
                FileInputStream(tmp).use { input ->
                    val b = ByteArray(256 * 1024)
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        s.stream.write(b, 0, n)
                    }
                }
                s.stream.flush()
                savedAs = s.commit()
                uri = s.savedUri()
                ok = true
            } catch (e: Throwable) {
                msg = "No se pudo guardar en Descargas (¿falta espacio?)"
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { tmp.delete() } catch (e: Exception) { }
            }
            Handler(Looper.getMainLooper()).post { finish(app, act, dlg, ok, false, msg, savedAs, uri) }
        }
    }

    /** [VID-4b] Duración en ms de un video o audio; 0 si no se puede leer. */
    private fun durOf(ctx: Context, uri: Uri): Long {
        val mr = android.media.MediaMetadataRetriever()
        return try {
            mr.setDataSource(ctx, uri)
            mr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try { mr.release() } catch (e: Exception) { }
        }
    }

    /** Une [uris] (en ese orden) recodificando. Llamar desde el hilo principal. [names].first() da el nombre del resultado. */
    @Suppress("DEPRECATION")
    fun start(act: Activity, uris: List<Uri>, names: List<String>, video: Boolean = true, orient: Int = ORIENT_FIRST,
              photoMs: Long = 0L, isPhoto: List<Boolean>? = null, prepared: Boolean = false, fadeSec: Int = 0, dipMs: Long = 0L) {
        if (act.isFinishing || act.isDestroyed) return
        if (uris.size < 2) return
        val flags: List<Boolean> = isPhoto ?: List(uris.size) { photoMs > 0L }   // [UNIR-6] qué uris son fotos
        if (flags.size != uris.size) return
        if (photoMs > 0L && !prepared) {   // [UNIR-6] primero se preparan las fotos en un hilo y luego se sigue aquí
            val appCtx = act.applicationContext
            CastvToast.makeText(appCtx, "Preparando las fotos…", Toast.LENGTH_SHORT).show()
            thread {
                val ready = prepPhotos(appCtx, uris.filterIndexed { i, _ -> flags[i] })
                Handler(Looper.getMainLooper()).post {
                    if (ready == null) {
                        try { File(appCtx.cacheDir, PHOTO_DIR).deleteRecursively() } catch (e: Exception) { }
                        CastvToast.makeText(appCtx, "No se pudo leer alguna de las fotos", Toast.LENGTH_LONG).show()
                    } else {
                        var n = 0
                        val merged = uris.mapIndexed { i, u -> if (flags[i]) ready[n++] else u }
                        start(act, merged, names, true, orient, photoMs, flags, true, fadeSec, dipMs)
                    }
                }
            }
            return
        }
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val title = "🔗 Unir"
        cancelFlag = false
        LinkJobNotifier.cancel = false
        val dlg: AlertDialog? = if (LinkJobNotifier.enabled(app)) null else HojaAlerta(act)
            .setTitle(title)
            .setMessage("Preparando… No cierres esta pantalla.")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        if (dlg != null) {
            dlg.show()
            dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                cancelFlag = true
                dlg.setMessage("Cancelando…")
            }
        } else {
            LinkJobNotifier.progress(app, title, "Preparando…", -1)
            CastvToast.makeText(app, "En segundo plano: mira la notificación para ver el avance o cancelar", Toast.LENGTH_SHORT).show()
        }
        val tmp = File(app.cacheDir, "castv_unir.mp4")
        try { tmp.delete() } catch (e: Exception) { }
        val main = Handler(Looper.getMainLooper())
        try {
            // Tamaño de salida: el del primer video (ya con su giro), con el lado largo limitado
            val firstIsPhoto = flags[0]   // [UNIR-6] la primera es foto: su tamaño manda
            val first = if (video && !firstIsPhoto) VideoReduce.meta(app, uris[0]) else null
            if (video && !firstIsPhoto && first == null) {
                finish(app, act, dlg, false, false, "no pude leer el primer video", "", null)
                return
            }
            var ow = first?.w ?: 0
            var oh = first?.h ?: 0
            if (firstIsPhoto) {
                val d = photoSize(app, uris[0])
                ow = d.first
                oh = d.second
                if (ow <= 0 || oh <= 0) {
                    finish(app, act, dlg, false, false, "no pude leer la primera foto", "", null)
                    return
                }
            }
            val longSide = maxOf(ow, oh)
            if (video && longSide > MAX_LONG_SIDE) {
                val k = MAX_LONG_SIDE.toDouble() / longSide
                ow = (ow * k).toInt()
                oh = (oh * k).toInt()
            }
            if (video && orient != ORIENT_FIRST) {   // [UNIR-5] vertical u horizontal a elegir; lo que no encaje lleva bandas negras
                val lo = minOf(ow, oh)
                val hi = maxOf(ow, oh)
                if (orient == ORIENT_PORTRAIT) { ow = lo; oh = hi } else { ow = hi; oh = lo }
            }
            ow = even(ow)
            oh = even(oh)
            // Calidad parecida a la media de los originales (entre 1 y 12 Mbps)
            var sumBytes = 0L
            var sumMs = 0L
            for (u in uris) {
                val m = VideoReduce.meta(app, u) ?: continue
                sumBytes += m.sizeBytes
                sumMs += m.durMs
            }
            val srcBps = if (sumMs > 0L) sumBytes * 8L * 1000L / sumMs else 4_000_000L
            val vBps = (srcBps * 9L / 10L).coerceIn(1_000_000L, 12_000_000L)

            val items = ArrayList<EditedMediaItem>()
            for ((idx, u) in uris.withIndex()) {
                // [UNIR-7] fundido a negro de este clip: entra salvo el primero, sale salvo el último
                val clipMs = if (dipMs > 0L) (if (flags[idx]) photoMs else durOf(app, u)) else 0L
                val dd = if (clipMs > 0L) minOf(dipMs, clipMs / 3L) else 0L
                val dipIn = if (idx > 0) dd else 0L
                val dipOut = if (idx < uris.size - 1) dd else 0L
                if (flags[idx]) {   // [UNIR-6] foto fija: dura photoMs, 30 cuadros por segundo, sin sonido
                    val photoEffects = ArrayList<Effect>()
                    photoEffects.add(Presentation.createForWidthAndHeight(ow, oh, Presentation.LAYOUT_SCALE_TO_FIT))
                    photoEffects.addAll(VideoExtras.clipFadeVideo(dipIn, dipOut, clipMs))   // [UNIR-7]
                    val photoItem = MediaItem.Builder().setUri(u).setMimeType("image/jpeg").build()
                    items.add(EditedMediaItem.Builder(photoItem)
                        .setDurationUs(photoMs * 1000L)
                        .setFrameRate(30)
                        .setEffects(Effects(ArrayList<AudioProcessor>(), photoEffects))
                        .build())
                } else if (video) {
                    val videoEffects = ArrayList<Effect>()
                    videoEffects.add(Presentation.createForWidthAndHeight(ow, oh, Presentation.LAYOUT_SCALE_TO_FIT))
                    videoEffects.addAll(VideoExtras.clipFadeVideo(dipIn, dipOut, clipMs))   // [UNIR-7]
                    val clipAudio = ArrayList<AudioProcessor>(VideoExtras.clipFadeAudio(dipIn, dipOut, clipMs))   // [UNIR-7]
                    items.add(EditedMediaItem.Builder(MediaItem.fromUri(u))
                        .setEffects(Effects(clipAudio, videoEffects))
                        .build())
                } else {   // [UNIR-4] audios: sin video, todo a AAC
                    val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(u)).setRemoveVideo(true)
                    if (dd > 0L) audioItem.setEffects(Effects(ArrayList<AudioProcessor>(VideoExtras.clipFadeAudio(dipIn, dipOut, clipMs)), ArrayList<Effect>()))   // [UNIR-7]
                    items.add(audioItem.build())
                }
            }
            val compBuilder = Composition.Builder(EditedMediaItemSequence(items))
            if (flags.any { it } && flags.any { !it }) compBuilder.experimentalSetForceAudioTrack(true)   // [UNIR-6b] fotos con videos: silencio en las fotos
            if (fadeSec > 0) {   // [VID-4b] fundido al empezar y al terminar toda la unión
                var totalMs = 0L
                for ((i, u) in uris.withIndex()) totalMs += if (flags[i]) photoMs else durOf(app, u)
                val fx = VideoExtras(fadeIn = fadeSec, fadeOut = fadeSec)
                val vfx: List<Effect> = if (video) VideoExtras.videoEffects(fx, 0, 0, totalMs, 1f) else ArrayList<Effect>()
                compBuilder.setEffects(Effects(VideoExtras.audioEffects(fx, totalMs, 1f), vfx))
            }
            val composition = compBuilder.build()
            val encoder = DefaultEncoderFactory.Builder(app)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(vBps.toInt()).build())
                .setEnableFallback(true)
                .build()
            var finished = false
            lateinit var transformer: Transformer
            val poll = object : Runnable {
                override fun run() {
                    if (finished) return
                    if (cancelFlag || LinkJobNotifier.cancel) {
                        finished = true
                        try { transformer.cancel() } catch (e: Exception) { }
                        try { tmp.delete() } catch (e: Exception) { }
                        finish(app, act, dlg, false, true, "Cancelado", "", null)
                        return
                    }
                    val holder = ProgressHolder()
                    val st = try { transformer.getProgress(holder) } catch (e: Exception) { Transformer.PROGRESS_STATE_NOT_STARTED }
                    if (st == Transformer.PROGRESS_STATE_AVAILABLE) {
                        val text = "Uniendo (recodificando)… ${holder.progress} %"
                        if (dlg == null) LinkJobNotifier.progress(app, title, text, holder.progress)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage(text)
                    }
                    main.postDelayed(this, 500)
                }
            }
            val firstName = names.firstOrNull() ?: "unido"
            transformer = Transformer.Builder(app)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoder)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        if (dlg == null) LinkJobNotifier.progress(app, title, "Guardando en Descargas…", -1)
                        else if (!act.isFinishing && !act.isDestroyed) dlg.setMessage("Guardando en Descargas…")
                        saveTemp(app, act, dlg, tmp, firstName, video)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (finished) return
                        finished = true
                        main.removeCallbacks(poll)
                        try { tmp.delete() } catch (e: Exception) { }
                        finish(app, act, dlg, false, false, "formato no compatible o error del codificador (${exportException.errorCodeName})", "", null)
                    }
                })
                .build()
            transformer.start(composition, tmp.absolutePath)
            main.postDelayed(poll, 500)
        } catch (e: Throwable) {
            try { tmp.delete() } catch (x: Exception) { }
            finish(app, act, dlg, false, false, "Error: " + e.javaClass.simpleName, "", null)
        }
    }
}
