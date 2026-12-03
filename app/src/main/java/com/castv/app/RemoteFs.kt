package com.castv.app

import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/**
 * [SMB-1] Lo que «Mis equipos» necesita de otro equipo, sea por FTP ([FtpClient]) o por carpetas de Windows ([SmbClient]).
 * Todo se llama desde un hilo de fondo. Los errores de usuario o clave se lanzan como [FtpClient.BadLogin].
 */
interface RemoteFs : Closeable {
    fun list(path: String): List<FtpClient.Entry>
    fun download(path: String, out: OutputStream, progress: (Long) -> Unit)
    fun upload(path: String, source: InputStream, progress: (Long) -> Unit)
    fun exists(path: String): Boolean
}
