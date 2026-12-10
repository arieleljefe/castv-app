package com.castv.app

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/** [FTP-3] Cliente FTP pequeño (modo pasivo). Todo se llama desde un hilo de fondo. */
class FtpClient(private val host: String, private val port: Int) : RemoteFs {

    class Entry(val name: String, val dir: Boolean, val size: Long)

    class BadLogin : IOException("Usuario o clave incorrectos")

    private val ctl = Socket()
    private lateinit var input: InputStream
    private lateinit var output: OutputStream

    fun connect(user: String, pass: String) {
        ctl.connect(InetSocketAddress(host, port), 5000)
        ctl.soTimeout = 20_000
        input = ctl.getInputStream().buffered()
        output = ctl.getOutputStream()
        expect(read(), 2)
        var r = send("USER " + user.ifEmpty { "anonymous" })
        if (r.first / 100 == 3) r = send("PASS $pass")
        if (r.first == 530) throw BadLogin()
        expect(r, 2)
        send("OPTS UTF8 ON")
        expect(send("TYPE I"), 2)
    }

    private fun readLine(): String {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw IOException("El equipo cerró la conexión")
            if (b == '\n'.code) break
            if (b != '\r'.code) bytes.write(b)
            if (bytes.size() > 4096) throw IOException("Respuesta demasiado larga")
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }

    /** Respuesta del servidor (junta las de varias líneas). */
    private fun read(): Pair<Int, String> {
        val first = readLine()
        val code = first.take(3).toIntOrNull() ?: throw IOException("No parece un servidor FTP")
        val all = StringBuilder(first)
        if (first.length > 3 && first[3] == '-') {
            var line: String
            do {
                line = readLine()
                all.append('\n').append(line)
            } while (!line.startsWith("$code "))
        }
        return code to all.toString()
    }

    private fun send(cmd: String): Pair<Int, String> {
        if (cmd.contains('\r') || cmd.contains('\n')) throw IOException("Nombre no válido")
        output.write((cmd + "\r\n").toByteArray(Charsets.UTF_8))
        output.flush()
        return read()
    }

    private fun expect(r: Pair<Int, String>, family: Int) {
        if (r.first / 100 != family) throw IOException(r.second.take(120))
    }

    /** Conexión de datos: siempre a la misma dirección del equipo, solo se toma el puerto que contesta. */
    private fun data(): Socket {
        var r = send("EPSV")
        var p: Int? = if (r.first == 229) Regex("\\|\\|\\|(\\d+)\\|").find(r.second)?.groupValues?.get(1)?.toIntOrNull() else null
        if (p == null) {
            r = send("PASV")
            val m = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(r.second)
                ?: throw IOException("El equipo no admite modo pasivo")
            p = m.groupValues[5].toInt() * 256 + m.groupValues[6].toInt()
        }
        val s = Socket()
        s.connect(InetSocketAddress(ctl.inetAddress, p), 8000)
        s.soTimeout = 60_000
        return s
    }

    private fun transfer(cmd: String, block: (Socket) -> Unit) {
        data().use { d ->
            expect(send(cmd), 1)
            block(d)
        }
        expect(read(), 2)
    }

    override fun list(path: String): List<Entry> {
        expect(send("CWD $path"), 2)
        var text = ""
        transfer("LIST") { d -> text = d.getInputStream().readBytes().toString(Charsets.UTF_8) }
        return text.split('\n').mapNotNull { parse(it.trimEnd('\r')) }
            .filter { it.name != "." && it.name != ".." }
            .sortedWith(compareBy<Entry>({ !it.dir }, { it.name.lowercase(Locale.getDefault()) }))
    }

    /** Formato Unix (CASTV, FileZilla, Linux) o Windows/DOS (IIS). */
    private fun parse(line: String): Entry? {
        val unix = Regex("^([\\-dl])\\S{9}\\S*\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+\\S+\\s+\\d+\\s+[\\d:]+ (.+)$").find(line)
        if (unix != null) {
            val (kind, size, name) = unix.destructured
            return Entry(if (kind == "l") name.substringBefore(" -> ") else name, kind == "d", size.toLongOrNull() ?: 0L)
        }
        val dos = Regex("^\\d{2}-\\d{2}-\\d{2,4}\\s+\\d{1,2}:\\d{2}\\s*(?:[AP]M)?\\s+(<DIR>|\\d+)\\s+(.+)$").find(line) ?: return null
        val (size, name) = dos.destructured
        return Entry(name, size == "<DIR>", size.toLongOrNull() ?: 0L)
    }

    /** Baja [path] a [out]; [progress] recibe los bytes acumulados. */
    override fun download(path: String, out: OutputStream, progress: (Long) -> Unit) {
        transfer("RETR $path") { d -> copy(d.getInputStream(), out, progress) }
    }

    /** ¿Ya existe un archivo con ese nombre? */
    override fun exists(path: String): Boolean = send("SIZE $path").first == 213

    override fun size(path: String): Long {
        val r = send("SIZE $path")
        return if (r.first == 213) r.second.substringAfter(' ').trim().toLongOrNull() ?: -1L else -1L
    }

    /** [FTP-6] REST + RETR: el equipo empieza a mandar desde [offset]. La conexión queda ocupada hasta [close]. */
    override fun open(path: String, offset: Long): InputStream {
        val d = data()
        try {
            if (offset > 0) expect(send("REST $offset"), 3)
            expect(send("RETR $path"), 1)
            return object : java.io.FilterInputStream(d.getInputStream()) {
                override fun close() {
                    try { d.close() } catch (e: IOException) { }
                }
            }
        } catch (e: Exception) {
            d.close()
            throw e
        }
    }

    /** [SYNC-2] MKD; si contesta que no (lo normal cuando ya existe), se comprueba entrando en ella. Las rutas son siempre completas. */
    override fun mkdir(path: String) {
        val r = send("MKD $path")
        if (r.first / 100 == 2) return
        if (send("CWD $path").first / 100 != 2) throw IOException(r.second.take(120))
    }

    override fun upload(path: String, source: InputStream, progress: (Long) -> Unit) {
        transfer("STOR $path") { d ->
            val o = d.getOutputStream()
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
        try { ctl.close() } catch (e: IOException) { }
    }
}
