package com.castv.app

import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbAuthException
import jcifs.smb.SmbFile
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.Properties

/**
 * [SMB-1] Cliente de carpetas compartidas de Windows (SMB 2 y 3; SMB 1 queda apagado por inseguro) con jcifs-ng.
 * La ruta «/» es el equipo (lista sus recursos compartidos); «/Recurso/carpeta» entra en ellos.
 * Todo se llama desde un hilo de fondo.
 */
class SmbClient(private val host: String) : RemoteFs {

    private var ctx: CIFSContext? = null

    /** No abre la red todavía: el usuario y la clave se comprueban al listar, y entonces falla con [FtpClient.BadLogin]. */
    fun connect(user: String, pass: String) {
        val props = Properties()
        props.setProperty("jcifs.smb.client.minVersion", "SMB202")
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311")
        props.setProperty("jcifs.smb.client.connTimeout", "8000")
        props.setProperty("jcifs.smb.client.responseTimeout", "20000")
        props.setProperty("jcifs.smb.client.soTimeout", "20000")
        props.setProperty("jcifs.resolveOrder", "DNS")
        val base = BaseContext(PropertyConfiguration(props))
        val (dominio, usuario) = splitUser(user)
        // [SMB-2] sin usuario se entra de invitado (usuario GUEST sin clave); `withGuestCredentials` no existe en jcifs-ng 2.1.10
        ctx = if (usuario.isEmpty()) base.withCredentials(NtlmPasswordAuthenticator("", "GUEST", ""))
        else base.withCredentials(NtlmPasswordAuthenticator(dominio, usuario, pass))
    }

    private fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: SmbAuthException) {
        throw FtpClient.BadLogin()
    }

    /** Llega a [path] paso a paso, con los nombres tal cual (sin tener que codificarlos como dirección web). */
    private fun node(path: String, dir: Boolean): SmbFile {
        val c = ctx ?: throw IOException("Sin conexión")
        var f = SmbFile("smb://$host/", c)
        val segs = segments(path)
        for ((i, s) in segs.withIndex()) {
            val last = i == segs.size - 1
            f = SmbFile(f, if (last && !dir) s else "$s/")
        }
        return f
    }

    override fun list(path: String): List<FtpClient.Entry> = guard {
        val enRaiz = segments(path).isEmpty()
        val out = ArrayList<FtpClient.Entry>()
        for (f in node(path, true).listFiles()) {
            val n = f.name.trimEnd('/')
            if (n.isEmpty() || (enRaiz && n.endsWith('$'))) continue   // C$, IPC$, ADMIN$: recursos de administración
            val d = f.isDirectory
            out.add(FtpClient.Entry(n, d, if (d) 0L else f.length()))
        }
        out.sortedWith(compareBy<FtpClient.Entry>({ !it.dir }, { it.name.lowercase(Locale.getDefault()) }))
    }

    override fun download(path: String, out: OutputStream, progress: (Long) -> Unit) = guard {
        node(path, false).openInputStream().use { copy(it, out, progress) }
    }

    override fun exists(path: String): Boolean = guard { node(path, false).exists() }

    override fun size(path: String): Long = guard { node(path, false).length() }

    /** [FTP-6] En jcifs-ng `skip` solo mueve la posición: no baja lo que se salta. */
    override fun open(path: String, offset: Long): InputStream = guard {
        val s = node(path, false).openInputStream()
        var left = offset
        while (left > 0) {
            val n = s.skip(left)
            if (n <= 0) {
                s.close()
                throw IOException("No se pudo avanzar en el archivo")
            }
            left -= n
        }
        s
    }

    /** [SYNC-2] Crea la carpeta si no existe. */
    override fun mkdir(path: String) = guard {
        val d = node(path, true)
        if (!d.exists()) { d.mkdir() }
        Unit
    }

    override fun upload(path: String, source: InputStream, progress: (Long) -> Unit) = guard {
        node(path, false).openOutputStream().use { o ->
            copy(source, o, progress)
            o.flush()
        }
    }

    private fun copy(from: InputStream, to: OutputStream, progress: (Long) -> Unit) {
        val buf = ByteArray(65536)
        var total = 0L
        while (true) {
            val n = from.read(buf)
            if (n < 0) break
            to.write(buf, 0, n)
            total += n
            progress(total)
        }
    }

    override fun close() {
        try { ctx?.close() } catch (e: Exception) { }
    }

    companion object {
        /** «/Datos/fotos» → [Datos, fotos]; «/» → []. */
        internal fun segments(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }

        /** «DOMINIO\usuario» → (DOMINIO, usuario); sin barra, dominio vacío. */
        internal fun splitUser(s: String): Pair<String, String> {
            val t = s.trim()
            val i = t.indexOf('\\')
            return if (i > 0) t.substring(0, i) to t.substring(i + 1) else "" to t
        }
    }
}
