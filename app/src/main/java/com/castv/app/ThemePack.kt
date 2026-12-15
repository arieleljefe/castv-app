package com.castv.app

import android.content.Context
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * [TEMAS-PAQUETE-1] Un tema completo como un solo archivo `.castvtema` (un zip con dos cosas como máximo):
 * `tema.json` (los mismos datos que el código `CASTV-TEMA:` de [Themes.shareCode]: modo, acento, fondo, forma, letra, arte, texto, iconos y acento exacto,
 * más el oscurecido y el desenfoque si trae imagen) y `fondo.jpg` (la imagen de fondo propia, ya reducida por [BgImage]).
 * Al leer, el archivo es solo DATOS: los nombres de dentro del zip nunca se usan como ruta (solo se aceptan `tema.json` y `fondo.jpg`),
 * cada parte tiene un tope de tamaño, el tema pasa por la misma validación que el código de texto ([Themes.parseShared]) y la imagen se comprueba decodificando su tamaño.
 * No lleva claves, enlaces ni nada de las listas, el respaldo ni los ajustes de la TV.
 */
object ThemePack {
    const val EXT = "castvtema"
    private const val JSON_MAX = 8 * 1024
    private const val IMG_MAX = 5 * 1024 * 1024
    private const val SIDE_MAX = 4000

    /** [tema] null = no sirvió (el motivo va en [msg]). [imagen] es un archivo temporal en la caché: quien lo recibe lo borra. */
    class Result(val tema: Themes.MyTheme?, val imagen: File?, val dim: Int, val blur: Int, val msg: String)

    /** Nombre del archivo a compartir: solo letras y números. */
    fun fileName(t: Themes.MyTheme): String {
        val base = t.name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").trim('_').take(24).ifEmpty { "tema" }
        return "CASTV-" + base + "." + EXT
    }

    /** Escribe el paquete. Devuelve -1 si falló, 0 si salió solo el tema y 1 si salió con la imagen de fondo. */
    fun write(ctx: Context, t: Themes.MyTheme, conImagen: Boolean, out: OutputStream): Int {
        return try {
            val o = JSONObject(Themes.shareCode(t).substring(Themes.SHARE_PREFIX.length))
            o.put("v", 1)
            val img = File(File(ctx.filesDir, "bg"), "bg.jpg")
            val llevaImagen = conImagen && img.isFile && img.length() in 1..IMG_MAX.toLong()
            if (llevaImagen) o.put("bd", BgImage.dim(ctx)).put("bl", BgImage.blur(ctx))
            val zip = ZipOutputStream(out)
            zip.putNextEntry(ZipEntry("tema.json"))
            zip.write(o.toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            if (llevaImagen) {
                zip.putNextEntry(ZipEntry("fondo.jpg"))
                img.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            zip.finish()
            zip.flush()
            if (llevaImagen) 1 else 0
        } catch (e: Exception) {
            DebugLog.err("TEMA PAQUETE escribir", e)
            -1
        }
    }

    private fun leer(zis: ZipInputStream, max: Int): ByteArray? {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = zis.read(buf)
            if (n < 0) break
            if (bos.size() + n > max) return null
            bos.write(buf, 0, n)
        }
        return bos.toByteArray()
    }

    private fun copiar(zis: ZipInputStream, dest: File, max: Int): Boolean {
        var total = 0
        dest.outputStream().use { o ->
            val buf = ByteArray(8192)
            while (true) {
                val n = zis.read(buf)
                if (n < 0) break
                total += n
                if (total > max) return false
                o.write(buf, 0, n)
            }
        }
        return total > 0
    }

    private fun fallo(m: String) = Result(null, null, 0, 0, m)

    /** Lee un paquete. Llamar fuera del hilo principal. */
    fun read(ctx: Context, input: InputStream): Result {
        var json: String? = null
        var img: File? = null
        try {
            ZipInputStream(input).use { zis ->
                var n = 0
                while (true) {
                    val e = zis.nextEntry ?: break
                    n++
                    if (n > 4) return fallo("El archivo trae demasiadas cosas: no parece un tema de CASTV.")
                    if (e.isDirectory) continue
                    if (e.name == "tema.json") {
                        val b = leer(zis, JSON_MAX) ?: return fallo("Los datos del tema son demasiado grandes: no parece un tema de CASTV.")
                        json = String(b, Charsets.UTF_8)
                    } else if (e.name == "fondo.jpg") {
                        val f = File(ctx.cacheDir, "tema_import.jpg")
                        if (!copiar(zis, f, IMG_MAX)) { f.delete(); return fallo("La imagen del archivo es demasiado grande.") }
                        img = f
                    }
                }
            }
        } catch (e: Exception) {
            img?.delete()
            return fallo("No pude leer el archivo: no parece un tema de CASTV.")
        }
        val j = json
        if (j == null) { img?.delete(); return fallo("El archivo no trae un tema de CASTV.") }
        val tema = Themes.parseShared(Themes.SHARE_PREFIX + j)
        if (tema == null) { img?.delete(); return fallo("El tema del archivo no es válido.") }
        var dim = 50
        var blur = 0
        try {
            val o = JSONObject(j)
            dim = o.optInt("bd", 50).coerceIn(0, 90)
            blur = o.optInt("bl", 0).coerceIn(0, 2)
        } catch (e: Exception) { }
        var imagen = img
        if (imagen != null) {   // la imagen se comprueba decodificando solo su tamaño
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            try { BitmapFactory.decodeFile(imagen.path, b) } catch (e: Exception) { }
            if (b.outWidth <= 0 || b.outHeight <= 0 || maxOf(b.outWidth, b.outHeight) > SIDE_MAX) {
                imagen.delete()
                imagen = null
            }
        }
        return Result(tema, imagen, dim, blur, "")
    }
}
