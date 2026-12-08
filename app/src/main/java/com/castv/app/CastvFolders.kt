package com.castv.app

import android.os.Environment
import java.io.File

/**
 * [CARPETAS-1] Todo lo que CASTV guarda en Descargas va dentro de Descargas/CASTV, cada tipo en su subcarpeta
 * («Música editada», «Videos divididos»…). Las subcarpetas se crean solas la primera vez que se guarda algo
 * (MediaStore las crea al insertar el archivo; en la carpeta propia se hace con mkdirs). Lo ya guardado no se mueve.
 */
object CastvFolders {
    const val BASE = "CASTV"

    const val FOTOS_EDITADAS = "Fotos editadas"
    const val FOTOS_DE_VIDEOS = "Fotos de videos"
    const val VIDEO_A_FOTOS = "Video a fotos"
    const val GIFS = "GIFs"
    const val FOTOS_CAMARAS = "Fotos de cámaras"          // [CAMARAS-FOTO-1]
    const val PDF = "PDF de fotos"
    const val VIDEOS_DIVIDIDOS = "Videos divididos"
    const val VIDEOS_CORTADOS = "Videos cortados"
    const val VIDEOS_UNIDOS = "Videos unidos"
    const val VIDEOS_REDUCIDOS = "Videos reducidos"
    const val VIDEOS_SIN_AUDIO = "Videos sin audio"
    const val VIDEOS_EDITADOS = "Videos editados"
    const val GRABACIONES = "Grabaciones"                 // los .ts de LiveRecorder
    const val GRABACIONES_CONV = "Grabaciones convertidas"   // los .mp4 de RecConvert
    const val MP3 = "MP3 convertidos"
    const val MUSICA_EDITADA = "Música editada"
    const val ENLACES = "Descargas de enlaces"
    const val NAVEGADOR = "Navegador"
    const val MIS_EQUIPOS = "Mis equipos"
    const val RECIBIDOS_FTP = "Recibidos por FTP"

    /** Ruta relativa para MediaStore: «Download/CASTV/<sub>». */
    fun rel(sub: String): String =
        Environment.DIRECTORY_DOWNLOADS + "/" + BASE + (if (sub.isBlank()) "" else "/$sub")

    /** Carpeta pública Download/CASTV/<sub> (se crea al llamar a mkdirs). */
    fun publica(sub: String): File {
        val base = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), BASE)
        return if (sub.isBlank()) base else File(base, sub)
    }

    /** Subcarpeta según lo que dicen el nombre (los sufijos que ponen las herramientas) y el tipo del archivo. */
    fun forOutput(displayName: String, mime: String): String {
        val n = displayName.lowercase()
        fun has(s: String) = n.contains(s)
        return when {
            mime.startsWith("image/") -> when {
                has("(foto de cámara)") -> FOTOS_CAMARAS   // [CAMARAS-FOTO-1] antes que «(foto », que también lo contiene
                has("(foto ") -> FOTOS_DE_VIDEOS
                has("(gif)") || mime == "image/gif" -> GIFS
                else -> FOTOS_EDITADAS
            }
            mime == "application/pdf" -> PDF
            mime.startsWith("video/") -> when {
                mime == "video/mp2t" || n.endsWith(".ts") -> GRABACIONES   // [REC-CARPETA-1]
                has("(parte ") -> VIDEOS_DIVIDIDOS
                has("(corte)") -> VIDEOS_CORTADOS
                has("(unido)") -> VIDEOS_UNIDOS
                has("(reducido)") -> VIDEOS_REDUCIDOS
                has("(sin audio)") -> VIDEOS_SIN_AUDIO
                has("(grabación") -> GRABACIONES_CONV
                has("(al revés)") || has("(editado)") || has("(convertido)") -> VIDEOS_EDITADOS
                else -> ENLACES
            }
            mime.startsWith("audio/") -> if (n.endsWith(".mp3") && !has("(corte)")) MP3 else MUSICA_EDITADA
            else -> ENLACES
        }
    }
}
