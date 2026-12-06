package com.castv.app

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * [ETIQUETAS-2] Escribe título, artista, álbum y carátula DENTRO de un MP3 (etiqueta ID3v2.3 al principio del archivo).
 * Se conservan los demás datos de la etiqueta vieja (pista, año, género…) cuando son legibles; el audio no se toca.
 * Antes de escribir se hace una copia temporal del original (`cacheDir`) y, si algo falla a medias, se restaura.
 * Si Android pide permiso para modificar el archivo, devuelve [Result.NeedGrant] con el cuadro del sistema.
 */
object Id3Writer {
    class Req(val item: MediaItem, val title: String, val artist: String, val album: String, val cover: File?)

    sealed class Result {
        object Ok : Result()
        class Fail(val msg: String) : Result()
        class NeedGrant(val sender: IntentSender) : Result()
    }

    private val OURS = setOf("TIT2", "TPE1", "TALB", "APIC")

    /** Llamar fuera del hilo principal. */
    fun write(ctx: Context, req: Req): Result {
        val app = ctx.applicationContext
        val cr = app.contentResolver
        val uri = Uri.parse(req.item.uriString)
        if (!req.item.name.endsWith(".mp3", ignoreCase = true)) return Result.Fail("Por ahora solo se escribe dentro de archivos MP3")
        val bak = File(app.cacheDir, "id3_bak.tmp")
        val tmp = File(app.cacheDir, "id3_new.tmp")
        try {
            val inp = cr.openInputStream(uri) ?: return Result.Fail("No se pudo abrir el archivo")
            inp.use { i -> bak.outputStream().use { o -> i.copyTo(o) } }
            if (bak.length() < 128) return Result.Fail("El archivo es demasiado pequeño")
            val head = readHead(bak)
            val audioStart = head.audioStart
            val frames = ByteArrayOutputStream()
            for (f in head.keep) frames.write(f)
            if (req.title.isNotBlank()) frames.write(textFrame("TIT2", req.title.trim()))
            if (req.artist.isNotBlank()) frames.write(textFrame("TPE1", req.artist.trim()))
            if (req.album.isNotBlank()) frames.write(textFrame("TALB", req.album.trim()))
            if (req.cover != null && req.cover.isFile) frames.write(coverFrame(req.cover.readBytes()))
            else if (head.oldApic != null) frames.write(head.oldApic)
            val fb = frames.toByteArray()
            tmp.outputStream().buffered().use { o ->
                o.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
                o.write(syncsafe(fb.size))
                o.write(fb)
                bak.inputStream().use { i ->
                    var skip = audioStart
                    while (skip > 0) { val n = i.skip(skip); if (n <= 0) break; skip -= n }
                    i.copyTo(o)
                }
            }
            if (tmp.length() < bak.length() - audioStart) return Result.Fail("No se pudo preparar el archivo nuevo")
            val out: OutputStream = try {
                cr.openOutputStream(uri, "wt") ?: return Result.Fail("No se pudo escribir en el archivo")
            } catch (e: SecurityException) {
                return grant(cr, uri, e)
            }
            try {
                out.use { o -> tmp.inputStream().use { it.copyTo(o) } }
            } catch (e: Exception) {
                DebugLog.err("ID3 escribir (restaurando)", e)
                try { cr.openOutputStream(uri, "wt")?.use { o -> bak.inputStream().use { it.copyTo(o) } } } catch (e2: Exception) { DebugLog.err("ID3 restaurar", e2) }
                return Result.Fail("Falló a medias; se restauró el archivo original")
            }
            return Result.Ok
        } catch (e: Exception) {
            DebugLog.err("ID3", e)
            return Result.Fail("No se pudo escribir: " + (e.message ?: "error"))
        } finally {
            bak.delete(); tmp.delete()
        }
    }

    private fun grant(cr: android.content.ContentResolver, uri: Uri, e: SecurityException): Result {
        return try {
            if (Build.VERSION.SDK_INT >= 30) Result.NeedGrant(MediaStore.createWriteRequest(cr, listOf(uri)).intentSender)
            else if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) Result.NeedGrant(e.userAction.actionIntent.intentSender)
            else Result.Fail("Android no deja modificar este archivo")
        } catch (e2: Exception) {
            DebugLog.err("ID3 permiso", e2)
            Result.Fail("Android no deja modificar este archivo")
        }
    }

    // ------------------------------------------------- lectura de la etiqueta vieja

    private class Head(val audioStart: Long, val keep: List<ByteArray>, val oldApic: ByteArray?)

    private fun readHead(f: File): Head {
        f.inputStream().buffered().use { s ->
            val h = ByteArray(10)
            if (!readFully(s, h) || h[0] != 'I'.code.toByte() || h[1] != 'D'.code.toByte() || h[2] != '3'.code.toByte()) return Head(0, emptyList(), null)
            val ver = h[3].toInt()
            val flags = h[5].toInt()
            val size = unsyncsafe(h, 6)
            val footer = if (ver == 4 && (flags and 0x10) != 0) 10 else 0
            val end = 10L + size + footer
            if (size <= 0 || size > 24 * 1024 * 1024 || end > f.length()) return Head(0, emptyList(), null)
            val keep = ArrayList<ByteArray>()
            var oldApic: ByteArray? = null
            // v2.3 con «desincronización» global o v2.2: no se leen los datos viejos (solo se reemplaza la etiqueta)
            if ((ver == 3 || ver == 4) && !(ver == 3 && (flags and 0x80) != 0)) {
                val body = ByteArray(size)
                if (!readFully(s, body)) return Head(end, emptyList(), null)
                var p = 0
                if ((flags and 0x40) != 0) {   // cabecera extendida: se salta
                    if (body.size < 4) return Head(end, emptyList(), null)
                    val ext = if (ver == 4) unsyncsafe(body, 0) else (be32(body, 0) + 4)
                    p = ext
                }
                while (p + 10 <= body.size) {
                    val id = String(body, p, 4, Charsets.ISO_8859_1)
                    if (body[p].toInt() == 0 || !id.all { it in 'A'..'Z' || it in '0'..'9' }) break
                    val fs = if (ver == 4) unsyncsafe(body, p + 4) else be32(body, p + 4)
                    val f2 = body[p + 9].toInt()
                    if (fs < 0 || p + 10 + fs > body.size) break
                    val bad = if (ver == 4) (f2 and 0x4F) != 0 else (f2 and 0xE0) != 0
                    if (!bad && fs > 0 && fs < 16 * 1024 * 1024) {
                        val fr = ByteArray(10 + fs)
                        System.arraycopy(id.toByteArray(Charsets.ISO_8859_1), 0, fr, 0, 4)
                        fr[4] = (fs ushr 24).toByte(); fr[5] = (fs ushr 16).toByte(); fr[6] = (fs ushr 8).toByte(); fr[7] = fs.toByte()
                        System.arraycopy(body, p + 10, fr, 10, fs)
                        if (id == "APIC") oldApic = fr
                        else if (id !in OURS) {
                            // v2.4: los frames con «desincronización» ya se descartaron arriba; el resto pasa igual a v2.3
                            keep.add(fr)
                        }
                    }
                    p += 10 + fs
                }
            }
            return Head(end, keep, oldApic)
        }
    }

    // ------------------------------------------------- escritura de frames

    private fun frame(id: String, data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(10 + data.size)
        o.write(id.toByteArray(Charsets.ISO_8859_1))
        o.write(byteArrayOf((data.size ushr 24).toByte(), (data.size ushr 16).toByte(), (data.size ushr 8).toByte(), data.size.toByte(), 0, 0))
        o.write(data)
        return o.toByteArray()
    }

    private fun textFrame(id: String, text: String): ByteArray {
        val t = text.take(200).toByteArray(Charsets.UTF_16LE)
        val d = ByteArrayOutputStream()
        d.write(1); d.write(0xFF); d.write(0xFE); d.write(t)   // codificación 1 = UTF-16 con BOM
        return frame(id, d.toByteArray())
    }

    private fun coverFrame(jpg: ByteArray): ByteArray {
        val d = ByteArrayOutputStream(jpg.size + 32)
        d.write(0)                                        // texto en ISO-8859-1
        d.write("image/jpeg".toByteArray(Charsets.ISO_8859_1)); d.write(0)
        d.write(3)                                        // carátula frontal
        d.write(0)                                        // sin descripción
        d.write(jpg)
        return frame("APIC", d.toByteArray())
    }

    private fun syncsafe(n: Int): ByteArray =
        byteArrayOf(((n ushr 21) and 0x7F).toByte(), ((n ushr 14) and 0x7F).toByte(), ((n ushr 7) and 0x7F).toByte(), (n and 0x7F).toByte())

    private fun unsyncsafe(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or ((b[o + 1].toInt() and 0x7F) shl 14) or ((b[o + 2].toInt() and 0x7F) shl 7) or (b[o + 3].toInt() and 0x7F)

    private fun be32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun readFully(s: InputStream, b: ByteArray): Boolean {
        var n = 0
        while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) return false; n += r }
        return true
    }
}
