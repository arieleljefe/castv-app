package com.castv.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * [ROKU-RECEPTOR-2] El canal receptor de CASTV en el Roku (carpeta roku-receptor/, instalado en modo desarrollador, id «dev»):
 * saber si está instalado y guardar su zip en Descargas/CASTV. CASTV nunca pide ni guarda la clave de desarrollador del Roku.
 */
object RokuReceptor {

    enum class Estado { INSTALADO, NO_INSTALADO, OTRO_CANAL, SIN_DATOS }

    private const val ZIP = "castv-receptor.zip"
    private val ARCHIVOS = listOf(
        "manifest", "source/main.brs", "components/CastvScene.xml", "components/CastvScene.brs",
        "images/icono.png", "images/inicio.png"
    )

    /** Pregunta al Roku por sus apps (ECP). No llamar desde el hilo principal. */
    fun estado(ip: String): Estado {
        val apps = RokuEcp.apps(ip) ?: return Estado.SIN_DATOS
        val dev = apps.firstOrNull { it.id == "dev" }
        val e = when {
            dev == null -> Estado.NO_INSTALADO
            dev.nombre == "CASTV" -> Estado.INSTALADO
            else -> Estado.OTRO_CANAL
        }
        DebugLog.add("ROKU-RECEPTOR-2: receptor " + e.name)
        return e
    }

    fun texto(e: Estado): String = when (e) {
        Estado.INSTALADO -> "✅ Receptor CASTV: instalado"
        Estado.NO_INSTALADO -> "ℹ️ Receptor CASTV: no instalado"
        Estado.OTRO_CANAL -> "ℹ️ Hay otro canal de desarrollador en este Roku; instalar CASTV lo reemplaza"
        Estado.SIN_DATOS -> "❌ Receptor CASTV: el Roku no dejó comprobarlo (¿apagado, en otra Wi-Fi o en modo «Limitado»?)"
    }

    private fun escribir(c: Context, out: OutputStream) {
        ZipOutputStream(out).use { z ->
            for (ruta in ARCHIVOS) {
                z.putNextEntry(ZipEntry(ruta))
                c.assets.open(ruta).use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** Guarda el zip en Descargas/CASTV. Devuelve el nombre con que quedó, o null si falló. */
    fun guardarZip(c: Context): String? {
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val cr = c.contentResolver
                val col = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                try {   // la copia anterior que guardó CASTV
                    cr.delete(col, MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                        arrayOf(ZIP, "Download/CASTV/"))
                } catch (e: Exception) { }
                val v = ContentValues()
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, ZIP)
                v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/CASTV")
                val uri = cr.insert(col, v) ?: return null
                try {
                    cr.openOutputStream(uri)!!.use { escribir(c, it) }
                } catch (e: Exception) {
                    cr.delete(uri, null, null)
                    throw e
                }
                cr.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else ZIP
                } ?: ZIP
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CASTV")
                dir.mkdirs()
                File(dir, ZIP).outputStream().use { escribir(c, it) }
                ZIP
            }
        } catch (e: Exception) {
            DebugLog.err("ROKU-RECEPTOR-2 zip", e)
            null
        }
    }
}
