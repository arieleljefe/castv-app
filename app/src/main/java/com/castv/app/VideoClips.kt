package com.castv.app

import android.app.Activity
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * [VID-1] Foto de un fotograma: guarda en Descargas el cuadro de un video del teléfono en un momento dado, a tamaño completo, como
 * «nombre (foto m-ss).jpg». Se usa desde el reproductor (⋯ › Editar este video…) y desde el Editor de video.
 * [VID-2] Video a GIF: un tramo corto (3 a 10 s) de un video del teléfono a un GIF animado «nombre (gif).gif» en Descargas.
 * El codificador de GIF es propio (paleta fija de 252 colores con tramado, compresión LZW); no usa ninguna librería nueva.
 * Mismo candado (Mp3Converter.running) que el resto. No guarda ni escribe en el /log nombres ni enlaces (R9).
 */
object VideoClips {
    private val widths = intArrayOf(240, 320, 480)
    private val spans = intArrayOf(3, 5, 8, 10)
    private val fpsList = intArrayOf(8, 10, 12)

    @Volatile private var cancelFlag = false
    private val main = Handler(Looper.getMainLooper())

    private fun busy(): Boolean = Mp3Converter.running.get() || LinkDownload.running.get()

    // ------------------------------------------------------------ VID-1 Foto de un fotograma

    fun photo(act: Activity, uri: Uri, name: String, posMs: Long) {
        if (act.isFinishing || act.isDestroyed) return
        val app = act.applicationContext
        if (busy() || !Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val at = posMs.coerceAtLeast(0L)
        thread {
            var savedAs = ""
            var savedUri: Uri? = null
            var sink: Mp3Converter.Sink? = null
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(app, uri)
                val b = mr.getFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST) ?: throw IllegalStateException("sin fotograma")
                val bos = ByteArrayOutputStream()
                b.compress(Bitmap.CompressFormat.JPEG, 95, bos)
                b.recycle()
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (foto " + CutAudio.fmt(at).replace(':', '-') + ").jpg", "image/jpeg")
                sink = s
                s.stream.write(bos.toByteArray())
                s.stream.flush()
                savedAs = s.commit()
                savedUri = s.savedUri()
                sink = null
            } catch (e: Throwable) {
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { mr.release() } catch (e: Exception) { }
            }
            val n = savedAs
            val u = savedUri
            main.post {
                Mp3Converter.running.set(false)
                if (n.isEmpty()) {
                    CastvToast.makeText(app, "No se pudo sacar la foto de este momento", Toast.LENGTH_LONG).show()
                } else if (act.isFinishing || act.isDestroyed) {
                    CastvToast.makeText(app, "Foto guardada en Descargas", Toast.LENGTH_LONG).show()
                } else {
                    SavedFile.offer(act, "📷", n, u)
                }
            }
        }
    }

    // ------------------------------------------------------------ VID-2 Video a GIF

    /** Recuadro para elegir inicio, duración, ancho y cuadros por segundo; [startMs] es el inicio que se propone. */
    fun gif(act: Activity, uri: Uri, name: String, startMs: Long) {
        if (act.isFinishing || act.isDestroyed) return
        val app = act.applicationContext
        if (busy()) {
            CastvToast.makeText(app, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        var w = 0
        var h = 0
        var totalMs = 0L
        val mr = MediaMetadataRetriever()
        try {
            mr.setDataSource(app, uri)
            w = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            h = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
            totalMs = mr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
        } finally {
            try { mr.release() } catch (e: Exception) { }
        }
        if (w <= 0 || h <= 0 || totalMs < 1000L) {
            CastvToast.makeText(app, "No pude leer este video", Toast.LENGTH_SHORT).show()
            return
        }
        val vw = w
        val vh = h
        val total = totalMs
        val dens = act.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * dens).toInt()
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT

        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), dp(4))
        val head = TextView(act)
        head.text = "Dura " + CutAudio.fmt(total) + ". Escribe dónde empieza el GIF como m:ss. Se guarda en Descargas; el video no se toca."
        head.textSize = Tipo.SECUNDARIO
        box.addView(head, LinearLayout.LayoutParams(match, wrap))

        fun spinnerRow(label: String, options: Array<String>, sel: Int): Pair<LinearLayout, Spinner> {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            val tv = TextView(act)
            tv.text = label
            tv.textSize = Tipo.FILA
            val spn = Spinner(act)
            spn.adapter = ArrayAdapter(act, android.R.layout.simple_spinner_dropdown_item, options)
            spn.setSelection(sel)
            row.addView(tv, LinearLayout.LayoutParams(wrap, wrap))
            row.addView(spn, LinearLayout.LayoutParams(0, wrap, 1f).apply { leftMargin = dp(12) })
            return Pair(row, spn)
        }
        val startRow = LinearLayout(act)
        startRow.orientation = LinearLayout.HORIZONTAL
        startRow.gravity = Gravity.CENTER_VERTICAL
        val startLb = TextView(act)
        startLb.text = "Inicio"
        startLb.textSize = Tipo.FILA
        val etStart = EditText(act)
        etStart.setText(CutAudio.fmt(startMs.coerceIn(0L, maxOf(0L, total - 1000L))))
        etStart.inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        etStart.setSingleLine(true)
        etStart.setSelectAllOnFocus(true)
        startRow.addView(startLb, LinearLayout.LayoutParams(dp(72), wrap))
        startRow.addView(etStart, LinearLayout.LayoutParams(0, wrap, 1f))
        box.addView(startRow, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(8) })
        val spanRow = spinnerRow("Duración", arrayOf("3 s", "5 s · ideal", "8 s", "10 s"), 1)
        val widthRow = spinnerRow("Ancho", arrayOf("240 px · liviano", "320 px · ideal", "480 px"), 1)
        val fpsRow = spinnerRow("Cuadros", arrayOf("8 por segundo", "10 por segundo · ideal", "12 por segundo"), 1)
        box.addView(spanRow.first, LinearLayout.LayoutParams(match, wrap))
        box.addView(widthRow.first, LinearLayout.LayoutParams(match, wrap))
        box.addView(fpsRow.first, LinearLayout.LayoutParams(match, wrap))
        val note = TextView(act)
        note.text = "Tarda: busca cada cuadro del video, así que un GIF de 5 s puede llevar medio minuto. Se ve mejor con ancho de 320 px o menos."
        note.textSize = Tipo.SECUNDARIO
        note.setPadding(0, dp(12), 0, 0)
        box.addView(note, LinearLayout.LayoutParams(match, wrap))

        val scroll = ScrollView(act)
        scroll.addView(box, ViewGroup.LayoutParams(match, wrap))
        val dlg = HojaAlerta(act)
            .setTitle("Video a GIF")
            .setView(scroll)
            .setPositiveButton("Crear GIF", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val st = CutAudio.parse(etStart.text.toString())
            if (st == null || st > total - 1000L) {
                CastvToast.makeText(app, "Revisa el inicio: debe quedar al menos 1 s antes del final", Toast.LENGTH_SHORT).show()
            } else {
                val span = spans[spanRow.second.selectedItemPosition.coerceIn(0, spans.size - 1)] * 1000L
                val wd = widths[widthRow.second.selectedItemPosition.coerceIn(0, widths.size - 1)]
                val fps = fpsList[fpsRow.second.selectedItemPosition.coerceIn(0, fpsList.size - 1)]
                dlg.dismiss()
                runGif(act, uri, name, st, minOf(span, total - st), vw, vh, wd, fps)
            }
        }
    }

    private fun runGif(act: Activity, uri: Uri, name: String, startMs: Long, spanMs: Long, vw: Int, vh: Int, wantW: Int, fps: Int) {
        if (!Mp3Converter.running.compareAndSet(false, true)) {
            CastvToast.makeText(act.applicationContext, "Ya hay una conversión o descarga en curso", Toast.LENGTH_SHORT).show()
            return
        }
        val app = act.applicationContext
        val ow = maxOf(2, minOf(wantW, vw))
        val oh = maxOf(2, (ow.toLong() * vh / vw).toInt())
        val frames = maxOf(2, (spanMs * fps / 1000L).toInt())
        val delay = Math.round(100f / fps.toFloat())
        cancelFlag = false
        val dlg = HojaAlerta(act)
            .setTitle("Video a GIF")
            .setMessage("Preparando… 1 de $frames")
            .setCancelable(false)
            .setNegativeButton("Cancelar", null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            cancelFlag = true
            dlg.setMessage("Cancelando…")
        }
        thread {
            var savedAs = ""
            var savedUri: Uri? = null
            var cancelled = false
            var error = ""
            var sink: Mp3Converter.Sink? = null
            val mr = MediaMetadataRetriever()
            try {
                mr.setDataSource(app, uri)
                val s = Mp3Converter.openSink(app, Mp3Converter.cleanTitle(name) + " (gif).gif", "image/gif")
                sink = s
                val os = BufferedOutputStream(s.stream, 64 * 1024)
                writeHeader(os, ow, oh)
                val px = IntArray(ow * oh)
                val idx = ByteArray(ow * oh)
                var have = false
                var written = 0
                for (i in 0 until frames) {
                    if (cancelFlag) { cancelled = true; break }
                    main.post {
                        if (!act.isFinishing && !act.isDestroyed && dlg.isShowing && !cancelFlag) dlg.setMessage("Cuadro " + (i + 1) + " de " + frames + "…")
                    }
                    val us = (startMs + i * 1000L / fps) * 1000L
                    val bmp = try { frameAt(mr, us, ow, oh) } catch (e: Throwable) { null }
                    if (bmp != null) {
                        bmp.getPixels(px, 0, ow, 0, 0, ow, oh)
                        bmp.recycle()
                        quantize(px, ow, oh, idx)
                        have = true
                    }
                    if (!have) continue
                    writeFrame(os, ow, oh, idx, delay)
                    written++
                }
                if (!cancelled) {
                    if (written == 0) throw IllegalStateException("sin cuadros")
                    os.write(0x3B)
                    os.flush()
                    savedAs = s.commit()
                    savedUri = s.savedUri()
                    sink = null
                } else {
                    sink = null
                    try { s.abort() } catch (x: Exception) { }
                }
            } catch (e: Throwable) {
                error = "Error: " + e.javaClass.simpleName
                try { sink?.abort() } catch (x: Exception) { }
            } finally {
                try { mr.release() } catch (e: Exception) { }
            }
            val n = savedAs
            val u = savedUri
            main.post {
                Mp3Converter.running.set(false)
                try { dlg.dismiss() } catch (e: Exception) { }
                if (cancelled) {
                    CastvToast.makeText(app, "GIF cancelado", Toast.LENGTH_SHORT).show()
                } else if (n.isEmpty()) {
                    CastvToast.makeText(app, "No se pudo crear el GIF" + (if (error.isNotEmpty()) " ($error)" else ""), Toast.LENGTH_LONG).show()
                } else if (act.isFinishing || act.isDestroyed) {
                    CastvToast.makeText(app, "GIF guardado en Descargas", Toast.LENGTH_LONG).show()
                } else {
                    SavedFile.offer(act, "🎞", n, u)
                }
            }
        }
    }

    /** Cuadro del video cerca de [us], ya del tamaño [w] por [h]; null si no se pudo leer. */
    private fun frameAt(mr: MediaMetadataRetriever, us: Long, w: Int, h: Int): Bitmap? {
        val b = if (Build.VERSION.SDK_INT >= 27) mr.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, w, h)
        else mr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST)
        if (b == null) return null
        if (b.width == w && b.height == h) return b
        val sc = Bitmap.createScaledBitmap(b, w, h, true)
        if (sc !== b) b.recycle()
        return sc
    }

    // ------------------------------------------------------------ Codificador de GIF (propio)

    private val bayer = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

    /** Paleta fija: 6 niveles de rojo, 7 de verde y 6 de azul (252 colores) y 4 negros de relleno. */
    private fun quantize(px: IntArray, w: Int, h: Int, out: ByteArray) {
        var k = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = px[k]
                val th = bayer[(y and 3) * 4 + (x and 3)] * 2 - 15
                val r = (((p shr 16) and 255) + th * 51 / 32).coerceIn(0, 255)
                val g = (((p shr 8) and 255) + th * 43 / 32).coerceIn(0, 255)
                val b = ((p and 255) + th * 51 / 32).coerceIn(0, 255)
                val ri = (r * 5 + 127) / 255
                val gi = (g * 6 + 127) / 255
                val bi = (b * 5 + 127) / 255
                out[k] = (ri * 42 + gi * 6 + bi).toByte()
                k++
            }
        }
    }

    private fun writeShort(os: OutputStream, v: Int) {
        os.write(v and 0xFF)
        os.write((v shr 8) and 0xFF)
    }

    private fun writeHeader(os: OutputStream, w: Int, h: Int) {
        os.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(os, w)
        writeShort(os, h)
        os.write(0xF7)
        os.write(0)
        os.write(0)
        for (i in 0 until 256) {
            if (i < 252) {
                val ri = i / 42
                val rem = i % 42
                val gi = rem / 6
                val bi = rem % 6
                os.write(ri * 255 / 5)
                os.write(gi * 255 / 6)
                os.write(bi * 255 / 5)
            } else {
                os.write(0)
                os.write(0)
                os.write(0)
            }
        }
        os.write(0x21)
        os.write(0xFF)
        os.write(0x0B)
        os.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        os.write(3)
        os.write(1)
        os.write(0)
        os.write(0)
        os.write(0)
    }

    private fun writeFrame(os: OutputStream, w: Int, h: Int, idx: ByteArray, delay: Int) {
        os.write(0x21)
        os.write(0xF9)
        os.write(4)
        os.write(0x04)
        writeShort(os, delay)
        os.write(0)
        os.write(0)
        os.write(0x2C)
        writeShort(os, 0)
        writeShort(os, 0)
        writeShort(os, w)
        writeShort(os, h)
        os.write(0)
        os.write(8)
        val data = Lzw().encode(idx, w * h)
        var off = 0
        while (off < data.size) {
            val n = minOf(255, data.size - off)
            os.write(n)
            os.write(data, off, n)
            off += n
        }
        os.write(0)
    }

    /** Compresión LZW de GIF con códigos de 9 a 12 bits (índices de 8 bits). */
    private class Lzw {
        private val clear = 256
        private val eof = 257
        private val initBits = 9
        private val hsize = 16384
        private val mask = hsize - 1
        private val keys = IntArray(hsize)
        private val vals = IntArray(hsize)
        private val res = ByteArrayOutputStream()
        private var nBits = initBits
        private var maxCode = (1 shl initBits) - 1
        private var free = clear + 2
        private var clearFlag = false
        private var cur = 0
        private var curBits = 0

        private fun output(code: Int) {
            cur = cur or (code shl curBits)
            curBits += nBits
            while (curBits >= 8) {
                res.write(cur and 0xFF)
                cur = cur ushr 8
                curBits -= 8
            }
            if (free > maxCode || clearFlag) {
                if (clearFlag) {
                    nBits = initBits
                    maxCode = (1 shl nBits) - 1
                    clearFlag = false
                } else {
                    nBits++
                    maxCode = if (nBits == 12) 4096 else (1 shl nBits) - 1
                }
            }
        }

        private fun clearBlock() {
            java.util.Arrays.fill(keys, -1)
            free = clear + 2
            clearFlag = true
            output(clear)
        }

        fun encode(px: ByteArray, n: Int): ByteArray {
            java.util.Arrays.fill(keys, -1)
            output(clear)
            var ent = px[0].toInt() and 0xFF
            for (i in 1 until n) {
                val c = px[i].toInt() and 0xFF
                val key = (c shl 12) or ent
                var h = ((c shl 8) xor ent) and mask
                var found = -1
                while (true) {
                    val k = keys[h]
                    if (k == key) { found = vals[h]; break }
                    if (k == -1) break
                    h = (h + 1) and mask
                }
                if (found >= 0) {
                    ent = found
                    continue
                }
                output(ent)
                ent = c
                if (free < 4096) {
                    keys[h] = key
                    vals[h] = free
                    free++
                } else {
                    clearBlock()
                }
            }
            output(ent)
            output(eof)
            if (curBits > 0) res.write(cur and 0xFF)
            return res.toByteArray()
        }
    }
}
