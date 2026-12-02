package com.castv.app

import android.content.Context
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * [TEMAS-10] Respaldo de «Mi imagen» (files/bg/bg.jpg) y «Mis fondos» (files/bg/gal/) en un .zip aparte.
 * No entra en el respaldo JSON: 30 imágenes pasarían el límite de 5 MB y harían pesada la copia automática y el envío por QR.
 * Al importar se AÑADEN a lo que ya hay (las repetidas se saltan); no se borra ni se cambia nada.
 */
object FondosBackup {
    private const val MAX_ENTRY = 6_000_000   // bytes por imagen
    private const val MAX_PIXELS = 6000       // lado máximo aceptado

    /** [ok] = se pudo leer el archivo; [msg] = aviso listo para mostrar. */
    class Result(val ok: Boolean, val added: Int, val msg: String)

    private fun bgFile(c: Context) = File(File(c.filesDir, "bg"), "bg.jpg")
    private fun galDir(c: Context) = File(File(c.filesDir, "bg"), "gal")

    /** Cuántas imágenes se guardarían (Mi imagen + Mis fondos). */
    fun count(c: Context): Int = (if (bgFile(c).isFile) 1 else 0) + BgImage.gallery(c).size

    /** Escribe el zip en [out] y devuelve cuántas imágenes metió. Llamar fuera del hilo principal. */
    fun write(c: Context, out: OutputStream): Int {
        var n = 0
        ZipOutputStream(out).use { zip ->
            val b = bgFile(c)
            if (b.isFile) { put(zip, "bg.jpg", b); n++ }
            for (f in BgImage.gallery(c)) { put(zip, "gal/" + f.name, f); n++ }
        }
        return n
    }

    private fun put(zip: ZipOutputStream, name: String, f: File) {
        zip.putNextEntry(ZipEntry(name))
        f.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }

    private fun readLimited(ins: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        var total = 0
        while (true) {
            val n = ins.read(chunk)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(chunk, 0, n)
        }
        return out.toByteArray()
    }

    private fun looksLikeImage(b: ByteArray): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        return o.outWidth in 1..MAX_PIXELS && o.outHeight in 1..MAX_PIXELS
    }

    private fun hash(b: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    /** Lee el zip y añade sus imágenes. Solo se aceptan `bg.jpg` y `gal/` con archivos .jpg (los nombres se rehacen, nunca se usan como ruta). */
    fun restore(c: Context, ins: InputStream): Result {
        val imgs = ArrayList<Pair<String, ByteArray>>()
        try {
            ZipInputStream(ins).use { zin ->
                while (imgs.size <= BgImage.GAL_MAX) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name
                    val isBg = name == "bg.jpg"
                    val isGal = name.startsWith("gal/") && name.indexOf('/', 4) < 0 && name.endsWith(".jpg")
                    if (!isBg && !isGal) continue
                    val bytes = readLimited(zin, MAX_ENTRY) ?: continue
                    if (!looksLikeImage(bytes)) continue
                    imgs.add(Pair(name, bytes))
                }
            }
        } catch (ex: Exception) {
            return Result(false, 0, "Ese archivo no es un zip de fondos de CASTV.")
        }
        if (imgs.isEmpty()) return Result(false, 0, "No encontré imágenes en ese archivo.")

        val dir = File(c.filesDir, "bg")
        val gal = galDir(c)
        dir.mkdirs()
        gal.mkdirs()
        val have = HashSet<String>()   // lo que ya tienes, para no repetirlo
        try {
            if (bgFile(c).isFile) have.add(hash(bgFile(c).readBytes()))
            for (f in BgImage.gallery(c)) have.add(hash(f.readBytes()))
        } catch (ex: Exception) { }

        var added = 0
        var dup = 0
        var full = 0
        var i = 0
        val stamp = System.currentTimeMillis()
        for ((name, bytes) in imgs) {
            try {
                val h = hash(bytes)
                if (!have.add(h)) { dup++; continue }
                if (name == "bg.jpg" && !bgFile(c).isFile) {   // Mi imagen solo vuelve si ahora no hay ninguna
                    val tmp = File(dir, "bg.tmp")
                    tmp.writeBytes(bytes)
                    if (tmp.renameTo(bgFile(c))) added++ else tmp.delete()
                    continue
                }
                if (BgImage.gallery(c).size >= BgImage.GAL_MAX) { full++; continue }
                i++
                File(gal, "g_" + stamp + "_" + (1000 + i) + ".jpg").writeBytes(bytes)
                added++
            } catch (ex: Exception) { DebugLog.add("FONDOS: un fondo no se pudo restaurar (" + ex.javaClass.simpleName + ")") }
        }
        val bits = ArrayList<String>()
        bits.add(if (added == 1) "Añadida 1 imagen" else "Añadidas $added imágenes")
        if (dup > 0) bits.add("$dup ya las tenías")
        if (full > 0) bits.add("$full no caben (máximo ${BgImage.GAL_MAX})")
        return Result(true, added, bits.joinToString(" · "))
    }
}
