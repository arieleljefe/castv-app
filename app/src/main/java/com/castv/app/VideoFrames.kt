package com.castv.app

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import kotlin.concurrent.thread

/**
 * [VID-8] Video a fotos: saca un fotograma cada cierto tiempo (1, 2, 5, 10 o 30 s) de todo el video o del tramo elegido en el Editor de
 * video, a tamaño completo, como JPG en Descargas dentro de una carpeta «nombre (fotos)». Hasta 200 fotos por vez. Solo Android 10 o más
 * (MediaStore con carpeta). El video no se toca. Mismo candado (Mp3Converter.running) que el resto; no guarda ni escribe en el /log
 * nombres ni enlaces (R9).
 */
object VideoFrames {
    private val STEPS = intArrayOf(1, 2, 5, 10, 30)
    private val LABELS = arrayOf("Cada 1 segundo", "Cada 2 segundos", "Cada 5 segundos", "Cada 10 segundos", "Cada 30 segundos")
    private const val MAX_FRAMES = 200

    @Volatile private var cancelFlag = false
    private val main = Handler(Looper.getMainLooper())

    /** Pregunta cada cuánto sacar una foto. [fromMs] y [toMs] acotan el tramo (toMs 0 = hasta el final). */
    fun show(act: Activity, uri: Uri, name: String, fromMs: Long, toMs: Long) {
        if (act.isFinishing || act.isDestroyed) return
        val app = act.applicationContext
        if (Build.VERSION.SDK_INT < 29) {
            CastvToast.makeText(app, "Video a fotos necesita Android 10 o más", Toast.LENGTH_LONG).show()
            return
        }
        if (Mp3Converter.running.get() || LinkDownload.running.get()) {
            CastvToast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        var total = 0L
        val mr = MediaMetadataRetriever()
        try {
            mr.setDataSource(app, uri)
            total = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
        } finally {
            try { mr.release() } catch (e: Exception) { }
        }
        if (total < 1000L) {
            CastvToast.makeText(app, "No pude leer este video", Toast.LENGTH_SHORT).show()
            return
        }
        val from = fromMs.coerceIn(0L, total - 500L)
        val to = if (toMs <= 0L || toMs > total) total else toMs
        if (to - from < 500L) {
            CastvToast.makeText(app, "El tramo es muy corto", Toast.LENGTH_SHORT).show()
            return
        }
        val items = Array(STEPS.size) { i -> val c = count(from, to, STEPS[i]); LABELS[i] + " · " + c + (if (c == 1) " foto" else " fotos") }
        HojaAlerta(act)
            .setTitle("Video a fotos")
            .setItems(items) { _, which ->
                val c = count(from, to, STEPS[which])
                if (c > MAX_FRAMES) {
                    CastvToast.makeText(app, "Serían $c fotos y el máximo es $MAX_FRAMES: elige un tiempo más largo", Toast.LENGTH_LONG).show()
                } else {
                    start(act, uri, name, from, to, STEPS[which])
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
            .also { it.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Themes.accentNow(act)) }   // [PULIDO-DIALOGOS-1] botón con el color de acento
    }

    private fun count(from: Long, to: Long, stepSec: Int): Int = ((to - from - 1L) / (stepSec * 1000L)).toInt() + 1

    private fun start(act: Activity, uri: Uri, name: String, from: Long, to: Long, stepSec: Int) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val total = count(from, to, stepSec)
        val title = Mp3Converter.cleanTitle(name).let { if (it == "audio") "Video" else it }
        val folder = "$title (fotos)"
        cancelFlag = false
        val dlg = HojaAlerta(act)
            .setTitle("Video a fotos")
            .setMessage("Preparando…")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Themes.accentNow(act))   // [PULIDO-DIALOGOS-1]
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancelFlag = true
            dlg.setMessage("Cancelando…")
        }
        thread {
            var saved = 0
            var failed = false
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(app, uri)
                val cr = app.contentResolver
                for (i in 0 until total) {
                    if (cancelFlag) break
                    val at = from + i * stepSec * 1000L
                    val bmp = mr.getFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (bmp != null) {
                        val fileName = title + " " + String.format(java.util.Locale.ROOT, "%03d", i + 1) + " (" +
                            CutAudio.fmt(at).replace(':', '-') + ").jpg"
                        val cv = ContentValues()
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, CastvFolders.rel(CastvFolders.VIDEO_A_FOTOS) + "/" + folder)   // [CARPETAS-1]
                        cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
                        val u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                        if (u != null) {
                            var ok = false
                            try {
                                cr.openOutputStream(u)?.use { os -> ok = bmp.compress(Bitmap.CompressFormat.JPEG, 92, os) }
                            } catch (e: Exception) {
                                ok = false
                            }
                            if (ok) {
                                val done = ContentValues()
                                done.put(MediaStore.MediaColumns.IS_PENDING, 0)
                                cr.update(u, done, null, null)
                                saved++
                            } else {
                                try { cr.delete(u, null, null) } catch (e: Exception) { }
                                failed = true
                            }
                        } else {
                            failed = true
                        }
                        bmp.recycle()
                        if (failed) break   // sin espacio o sin permiso: no seguir
                    }
                    val n = i + 1
                    main.post { if (!act.isFinishing && !act.isDestroyed) dlg.setMessage("Foto $n de $total…") }
                }
            } catch (e: Throwable) {
                failed = true
            } finally {
                try { mr.release() } catch (e: Exception) { }
            }
            val n = saved
            val bad = failed
            val stopped = cancelFlag
            main.post {
                Mp3Converter.running.set(false)
                try { dlg.dismiss() } catch (e: Exception) { }
                val msg = when {
                    n == 0 -> "No se pudo sacar ninguna foto"
                    stopped -> "Se guardaron $n fotos en Descargas › $folder (cancelado)"
                    bad -> "Se guardaron $n fotos en Descargas › $folder (se detuvo: ¿falta espacio?)"
                    else -> "Se guardaron $n fotos en Descargas › $folder"
                }
                CastvToast.makeText(app, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
}
