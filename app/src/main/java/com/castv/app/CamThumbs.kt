package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [CAMARAS-MINI-1] Miniatura (la última imagen vista) de cada cámara para su tarjeta en Más › Cámaras.
 * Se guarda como JPEG pequeño (480 px de ancho) en la carpeta interna SIN copia de seguridad de Android (`noBackupFilesDir`):
 * no sube a la nube, no viaja en los respaldos de CASTV y se borra al quitar la cámara o con «Borrar miniatura».
 * La copia se hace con `PixelCopy` (Android 7+) a los 2,5 s de aparecer la imagen; si sale negra o falla, no se toca la anterior.
 */
object CamThumbs {
    private const val W = 480

    private fun file(ctx: Context, id: String): File {
        val d = File(ctx.applicationContext.noBackupFilesDir, "cam_thumbs")
        if (!d.exists()) d.mkdirs()
        return File(d, id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg")
    }

    fun has(ctx: Context, id: String): Boolean = try { file(ctx, id).exists() } catch (e: Exception) { false }

    fun load(ctx: Context, id: String): Bitmap? = try {
        val f = file(ctx, id)
        if (f.exists()) BitmapFactory.decodeFile(f.path) else null
    } catch (e: Throwable) { null }

    fun remove(ctx: Context, id: String) {
        try { file(ctx, id).delete() } catch (e: Exception) { DebugLog.err("CAMARA-MINI borrar", e) }
    }

    private fun find(v: View, ok: (View) -> Boolean): View? {
        if (ok(v)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), ok)?.let { return it }
        return null
    }

    /** Copia el cuadro que se ve en [layout] (un `VLCVideoLayout`) y lo guarda como miniatura de la cámara [id]. Llamar en el hilo principal. */
    fun capture(ctx: Context, id: String, layout: View) {
        val app = ctx.applicationContext
        try {
            val sv = find(layout) { it is SurfaceView } as? SurfaceView
            if (sv != null) {
                if (Build.VERSION.SDK_INT < 24 || sv.width <= 0 || sv.height <= 0 || !sv.holder.surface.isValid) return
                val bmp = Bitmap.createBitmap(W, maxOf(1, W * sv.height / sv.width), Bitmap.Config.ARGB_8888)
                PixelCopy.request(sv, bmp, PixelCopy.OnPixelCopyFinishedListener { r ->
                    if (r == PixelCopy.SUCCESS) guardar(app, id, bmp) else DebugLog.add("CAMARA-MINI: no se pudo copiar la imagen (código " + r + ")")
                }, Handler(Looper.getMainLooper()))
                return
            }
            val tv = find(layout) { it is TextureView } as? TextureView
            if (tv != null && tv.isAvailable && tv.width > 0) {
                val b = tv.getBitmap(W, maxOf(1, W * tv.height / tv.width))
                if (b != null) guardar(app, id, b)
            }
        } catch (e: Throwable) {
            DebugLog.add("CAMARA-MINI: " + e.javaClass.simpleName)
        }
    }

    private fun guardar(app: Context, id: String, bmp: Bitmap) {
        Thread {
            try {
                // una imagen casi negra (el decodificador aún no pintó) no reemplaza a la buena
                var suma = 0L
                var n = 0
                for (yy in 1..11) for (xx in 1..19) {
                    val c = bmp.getPixel(bmp.width * xx / 20, bmp.height * yy / 12)
                    suma += (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
                    n++
                }
                if (suma / n < 10) { DebugLog.add("CAMARA-MINI: la imagen salió negra, no se guarda"); return@Thread }
                val f = file(app, id)
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 70, it) }
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                DebugLog.add("CAMARA-MINI: miniatura guardada (" + (f.length() / 1024) + " KB)")
            } catch (e: Throwable) {
                DebugLog.add("CAMARA-MINI guardar: " + e.javaClass.simpleName)
            }
        }.start()
    }

    /**
     * [CAMARAS-FOTO-1] Foto del cuadro que se ve ahora en [layout] (un `VLCVideoLayout`), guardada como JPG (calidad 92) en
     * Descargas/CASTV/Fotos de cámaras. Tiene el tamaño con que la imagen se ve en pantalla. Llamar en el hilo principal;
     * [done] recibe siempre (también en el hilo principal) el aviso para mostrar. Una imagen casi negra no se guarda.
     * En el `/log` solo queda el resultado y el tamaño: nunca la IP, el usuario ni la clave de la cámara.
     */
    fun photo(ctx: Context, camName: String, layout: View, done: (String) -> Unit) {
        val app = ctx.applicationContext
        val ui = Handler(Looper.getMainLooper())
        fun fin(msg: String) { ui.post { done(msg) } }
        try {
            val sv = find(layout) { it is SurfaceView } as? SurfaceView
            if (sv != null) {
                if (Build.VERSION.SDK_INT < 24) { DebugLog.add("CAMARA-FOTO: Android 6 o menos, sin PixelCopy"); fin("Esta versión de Android no permite sacar fotos de la cámara"); return }
                if (sv.width <= 0 || sv.height <= 0 || !sv.holder.surface.isValid) { DebugLog.add("CAMARA-FOTO: sin imagen todavía"); fin("Aún no hay imagen para guardar"); return }
                val bmp = Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888)
                PixelCopy.request(sv, bmp, PixelCopy.OnPixelCopyFinishedListener { r ->
                    if (r == PixelCopy.SUCCESS) guardarFoto(app, camName, bmp) { m -> fin(m) }
                    else { DebugLog.add("CAMARA-FOTO: no se pudo copiar la imagen (código " + r + ")"); fin("No se pudo copiar la imagen") }
                }, ui)
                return
            }
            val tv = find(layout) { it is TextureView } as? TextureView
            val b = if (tv != null && tv.isAvailable && tv.width > 0) tv.getBitmap() else null
            if (b != null) { guardarFoto(app, camName, b) { m -> fin(m) }; return }
            DebugLog.add("CAMARA-FOTO: sin imagen para copiar")
            fin("Aún no hay imagen para guardar")
        } catch (e: Throwable) {
            DebugLog.add("CAMARA-FOTO: " + e.javaClass.simpleName)
            fin("No se pudo guardar la foto")
        }
    }

    private fun casiNegra(bmp: Bitmap): Boolean {
        var suma = 0L
        var n = 0
        for (yy in 1..11) for (xx in 1..19) {
            val c = bmp.getPixel(bmp.width * xx / 20, bmp.height * yy / 12)
            suma += (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
            n++
        }
        return suma / n < 10
    }

    private fun guardarFoto(app: Context, camName: String, bmp: Bitmap, fin: (String) -> Unit) {
        Thread {
            var sink: Mp3Converter.Sink? = null
            try {
                if (casiNegra(bmp)) {
                    DebugLog.add("CAMARA-FOTO: la imagen salió negra, no se guarda")
                    fin("La imagen salió negra y no se guardó. Prueba la calidad «ligera» y toca «Reintentar».")
                    return@Thread
                }
                val bytes = ByteArrayOutputStream()
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, 92, bytes)) { fin("No se pudo guardar la foto"); return@Thread }
                val nombre = camName.replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), " ").trim().ifEmpty { "Cámara" }
                val fecha = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
                val s = Mp3Converter.openSink(app, nombre + " (foto de cámara) " + fecha + ".jpg", "image/jpeg", sub = CastvFolders.FOTOS_CAMARAS)
                sink = s
                s.stream.write(bytes.toByteArray())
                s.commit()
                sink = null
                DebugLog.add("CAMARA-FOTO: guardada (" + (bytes.size() / 1024) + " KB)")
                fin("Foto guardada en Descargas/CASTV/Fotos de cámaras")
            } catch (e: Throwable) {
                try { sink?.abort() } catch (x: Exception) { }
                DebugLog.add("CAMARA-FOTO guardar: " + e.javaClass.simpleName)
                fin("No se pudo guardar la foto")
            }
        }.start()
    }
}
