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
    /** [FTP-6] Peso del archivo en bytes, o -1 si el equipo no lo dice. */
    fun size(path: String): Long
    /** [FTP-6] Lee el archivo a partir del byte [offset]. Es el último uso de la conexión: después hay que cerrar el cliente. */
    fun open(path: String, offset: Long): InputStream
    /** [SYNC-2] Crea la carpeta [path] si no existe (no falla si ya está). Los equipos que no lo sepan hacer avisan con un error. */
    fun mkdir(path: String) { throw java.io.IOException("Este equipo no permite crear carpetas") }
    /** [14c] Portada pequeña (los bytes de la imagen) del elemento, o null si no tiene. Solo los servidores de medios la dan. */
    fun portada(path: String): ByteArray? = null
    /** [14c] Marca el archivo como visto o no visto en el servidor. Solo los servidores de medios lo permiten. */
    fun marcarVisto(path: String, visto: Boolean) { throw java.io.IOException("Este equipo no permite marcar como visto") }
}
