package com.castv.app

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

/**
 * [FTP-1] Servidor FTP pequeño para la red local. Solo modo pasivo (PASV/EPSV). Solo lee las carpetas de [roots] y solo
 * deja subir archivos NUEVOS a «Recibidos» ([inbox]): no borra, no renombra y no sobrescribe. Solo acepta equipos de la
 * misma red /24 y pide usuario y clave. FTP no cifra: es para el Wi-Fi de casa.
 */
class FtpServer(
    private val ip: String,
    private val user: String,
    private val pass: String,
    private val roots: LinkedHashMap<String, File>,
    private val inbox: String,
    private val full: Boolean,   // [FTP-2] control total: borrar, renombrar, crear carpetas, subir y reemplazar
    private val onEvent: (String) -> Unit
) {
    private var server: ServerSocket? = null
    @Volatile private var running = false
    private val clients: MutableSet<Socket> = Collections.synchronizedSet(HashSet<Socket>())
    private val failures = AtomicInteger(0)

    /** Abre el primer puerto libre desde 2121; devuelve el puerto o null si no se pudo. */
    fun start(): Int? {
        for (port in 2121..2130) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(InetAddress.getByName(ip), port))
                server = s
                running = true
                Thread { accept(s) }.apply { isDaemon = true }.start()
                return port
            } catch (e: IOException) {
                DebugLog.err("FTP abrir $port", e)
            }
        }
        return null
    }

    fun stop() {
        running = false
        try { server?.close() } catch (e: IOException) { }
        val open = synchronized(clients) { clients.toList() }
        for (c in open) { try { c.close() } catch (e: IOException) { } }
    }

    private fun accept(s: ServerSocket) {
        while (running) {
            val c = try { s.accept() } catch (e: IOException) { break }
            val from = c.inetAddress.hostAddress ?: ""
            if (from.substringBeforeLast('.') != ip.substringBeforeLast('.') || clients.size >= 8) {
                try { c.close() } catch (e: IOException) { }
                continue
            }
            clients.add(c)
            Thread {
                try {
                    Session(c, from).run()
                } catch (e: Exception) {
                    if (running) DebugLog.add("FTP: sesión de $from terminada (${e.javaClass.simpleName})")
                } finally {
                    clients.remove(c)
                    try { c.close() } catch (e: IOException) { }
                }
            }.apply { isDaemon = true }.start()
        }
    }

    private inner class Session(private val ctl: Socket, private val from: String) {
        private val out: OutputStream = ctl.getOutputStream()
        private var cwd: List<String> = emptyList()
        private var name = ""
        private var logged = false
        private var passive: ServerSocket? = null
        private var rest = 0L
        private var renameFrom: File? = null

        private fun reply(s: String) {
            out.write((s + "\r\n").toByteArray(Charsets.UTF_8))
            out.flush()
        }

        fun run() {
            ctl.soTimeout = 300_000
            val input = ctl.getInputStream().bufferedReader(Charsets.UTF_8)
            reply("220 CASTV FTP")
            try {
                while (running) {
                    val line = input.readLine() ?: break
                    if (line.length > 1024) break
                    val cmd = line.substringBefore(' ').uppercase(Locale.US)
                    val arg = if (line.contains(' ')) line.substringAfter(' ') else ""
                    if (cmd == "QUIT") { reply("221 Adiós"); break }
                    handle(cmd, arg)
                }
            } finally {
                closePassive()
            }
        }

        private fun handle(cmd: String, arg: String) {
            when (cmd) {
                "USER" -> { name = arg; logged = false; reply("331 Falta la clave") }
                "PASS" -> {
                    if (failures.get() >= 10) reply("421 Demasiados intentos; reinicia el servidor")
                    else if (name == user && arg == pass) {
                        logged = true
                        onEvent("Conectado: $from")
                        reply("230 Listo")
                    } else {
                        failures.incrementAndGet()
                        try { Thread.sleep(1000) } catch (e: InterruptedException) { }
                        onEvent("Clave incorrecta desde $from")
                        reply("530 Usuario o clave incorrectos")
                    }
                }
                "SYST" -> reply("215 UNIX Type: L8")
                "FEAT" -> reply("211-Funciones\r\n UTF8\r\n SIZE\r\n MDTM\r\n EPSV\r\n REST STREAM\r\n211 Fin")
                "OPTS" -> reply("200 OK")
                "NOOP" -> reply("200 OK")
                else -> if (!logged) reply("530 Primero inicia sesión") else handleLogged(cmd, arg)
            }
        }

        private fun handleLogged(cmd: String, arg: String) {
            when (cmd) {
                "PWD", "XPWD" -> reply("257 \"/" + cwd.joinToString("/").replace("\"", "\"\"") + "\"")
                "CWD" -> changeDir(arg)
                "CDUP" -> changeDir("..")
                "TYPE" -> reply("200 OK")
                "PASV" -> {
                    val p = openPassive()
                    reply("227 Entering Passive Mode (" + ip.replace('.', ',') + "," + (p / 256) + "," + (p % 256) + ")")
                }
                "EPSV" -> reply("229 Entering Extended Passive Mode (|||" + openPassive() + "|)")
                "LIST" -> list(arg, false)
                "NLST" -> list(arg, true)
                "SIZE" -> {
                    val f = fileOf(parts(arg))
                    if (f != null && f.isFile) reply("213 " + f.length()) else reply("550 No existe")
                }
                "MDTM" -> {
                    val f = fileOf(parts(arg))
                    if (f != null && f.isFile) {
                        val fmt = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                        fmt.timeZone = TimeZone.getTimeZone("UTC")
                        reply("213 " + fmt.format(Date(f.lastModified())))
                    } else reply("550 No existe")
                }
                "REST" -> {
                    rest = arg.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                    reply("350 Continuará desde $rest")
                }
                "RETR" -> send(arg)
                "STOR" -> receive(arg)
                "DELE", "RMD", "XRMD", "MKD", "XMKD", "RNFR", "RNTO" ->
                    if (full) change(cmd, arg) else reply("550 Activa «Control total» en el teléfono")
                "APPE" -> reply("550 No permitido en CASTV")
                else -> reply("502 No disponible (usa modo pasivo)")
            }
        }

        /** Ruta virtual en partes; resuelve «.» y «..» sin salir nunca de la raíz. */
        private fun parts(path: String): List<String> {
            val result = ArrayList<String>()
            if (!path.startsWith("/")) result.addAll(cwd)
            for (p in path.split('/')) {
                if (p.isEmpty() || p == ".") continue
                if (p == "..") { if (result.isNotEmpty()) result.removeAt(result.size - 1) } else result.add(p)
            }
            return result
        }

        /** Archivo real de una ruta virtual; null si queda fuera de las carpetas compartidas. */
        private fun fileOf(p: List<String>): File? {
            if (p.isEmpty()) return null
            val base = roots[p[0]] ?: return null
            var f: File = base
            for (i in 1 until p.size) f = File(f, p[i])
            val real = f.canonicalPath
            val top = base.canonicalPath
            return if (real == top || real.startsWith(top + File.separator)) f else null
        }

        private fun changeDir(arg: String) {
            val p = parts(arg)
            if (p.isEmpty() || fileOf(p)?.isDirectory == true) {
                cwd = p
                reply("250 OK")
            } else reply("550 No existe esa carpeta")
        }

        /** Archivo que se puede cambiar: nunca una carpeta compartida en sí. */
        private fun editable(arg: String): File? {
            val p = parts(arg)
            return if (p.size < 2) null else fileOf(p)
        }

        private fun change(cmd: String, arg: String) {
            val f = editable(arg)
            if (f == null) { reply("550 No permitido ahí"); return }
            when (cmd) {
                "DELE" -> if (f.isFile && f.delete()) { onEvent("Borrado: " + f.name); reply("250 Borrado") } else reply("550 No se pudo borrar")
                // File.delete() solo quita carpetas vacías
                "RMD", "XRMD" -> if (f.isDirectory && f.delete()) { onEvent("Carpeta borrada: " + f.name); reply("250 Borrada") } else reply("550 La carpeta no está vacía o no se puede borrar")
                "MKD", "XMKD" -> if (f.mkdir()) reply("257 \"" + arg.replace("\"", "\"\"") + "\"") else reply("550 No se pudo crear")
                "RNFR" -> if (f.exists()) { renameFrom = f; reply("350 Falta el nombre nuevo") } else reply("550 No existe")
                "RNTO" -> {
                    val old = renameFrom
                    renameFrom = null
                    if (old != null && !f.exists() && old.renameTo(f)) { onEvent("Renombrado: " + f.name); reply("250 Renombrado") }
                    else reply("550 No se pudo renombrar")
                }
            }
        }

        private fun closePassive() {
            try { passive?.close() } catch (e: IOException) { }
            passive = null
        }

        private fun openPassive(): Int {
            closePassive()
            val s = ServerSocket(0, 1, InetAddress.getByName(ip))
            s.soTimeout = 15_000
            passive = s
            return s.localPort
        }

        /** Conexión de datos: solo se acepta si viene del mismo equipo que dio la orden. */
        private fun withData(block: (Socket) -> Unit) {
            val s = passive
            if (s == null) { reply("425 Usa modo pasivo"); return }
            try {
                reply("150 Abriendo datos")
                s.accept().use { d ->
                    if (d.inetAddress.hostAddress != from) throw IOException("equipo distinto")
                    d.soTimeout = 60_000
                    block(d)
                }
                reply("226 Terminado")
            } catch (e: IOException) {
                DebugLog.add("FTP: transferencia cortada con $from (${e.javaClass.simpleName})")
                reply("426 Transferencia cortada")
            } finally {
                closePassive()
            }
        }

        private fun list(arg: String, onlyNames: Boolean) {
            val path = if (arg.startsWith("-")) arg.substringAfter(' ', "") else arg   // ignora «-a», «-l»
            val p = parts(path)
            val entries: List<Pair<String, File>> = if (p.isEmpty()) {
                roots.entries.map { it.key to it.value }
            } else {
                val dir = fileOf(p)
                if (dir == null || !dir.isDirectory) { reply("550 No existe esa carpeta"); return }
                (dir.listFiles() ?: emptyArray<File>()).filter { !it.name.startsWith(".") }
                    .sortedBy { it.name.lowercase(Locale.getDefault()) }.map { it.name to it }
            }
            val recent = SimpleDateFormat("MMM dd HH:mm", Locale.US)
            val old = SimpleDateFormat("MMM dd  yyyy", Locale.US)
            val limit = System.currentTimeMillis() - 180L * 24 * 3600 * 1000
            val text = StringBuilder()
            for ((n, f) in entries) {
                if (onlyNames) text.append(n)
                else {
                    val t = f.lastModified()
                    text.append(if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--")
                        .append(" 1 castv castv ").append(if (f.isDirectory) 0L else f.length()).append(' ')
                        .append((if (t > limit) recent else old).format(Date(t))).append(' ').append(n)
                }
                text.append("\r\n")
            }
            withData { d -> d.getOutputStream().apply { write(text.toString().toByteArray(Charsets.UTF_8)); flush() } }
        }

        private fun send(arg: String) {
            val f = fileOf(parts(arg))
            val skip = rest
            rest = 0L
            if (f == null || !f.isFile || !f.canRead()) { reply("550 No se puede leer"); return }
            onEvent("Enviando: " + f.name)
            withData { d ->
                f.inputStream().use { input ->
                    input.channel.position(skip)
                    input.copyTo(d.getOutputStream(), 65536)
                }
                d.getOutputStream().flush()
            }
        }

        /** Con control total: sube a cualquier carpeta compartida; reemplaza solo cuando la copia llegó entera. */
        private fun receiveFull(arg: String) {
            val target = editable(arg)
            val dir = target?.parentFile
            if (target == null || dir == null || !dir.isDirectory || target.isDirectory) { reply("550 No se puede subir ahí"); return }
            val part = try { File.createTempFile(".castv", ".part", dir) } catch (e: IOException) { reply("550 Android no deja escribir ahí"); return }
            var done = false
            try {
                withData { d ->
                    part.outputStream().use { d.getInputStream().copyTo(it, 65536) }
                    if (!part.renameTo(target)) throw IOException("no se pudo guardar")
                    done = true
                }
            } finally {
                if (done) onEvent("Recibido: " + target.name) else part.delete()
            }
        }

        private fun receive(arg: String) {
            rest = 0L
            if (full) { receiveFull(arg); return }
            val p = parts(arg)
            val dir = if (p.size == 2 && p[0] == inbox) roots[inbox] else null
            if (dir == null) { reply("550 Solo se puede subir dentro de /$inbox"); return }
            val wanted = p[1]
            val dot = wanted.lastIndexOf('.')
            val stem = if (dot > 0) wanted.substring(0, dot) else wanted
            val ext = if (dot > 0) wanted.substring(dot) else ""
            var target = File(dir, wanted)
            var n = 2
            while (target.exists()) target = File(dir, "$stem ($n)$ext").also { n++ }
            var done = false
            try {
                withData { d ->
                    target.outputStream().use { d.getInputStream().copyTo(it, 65536) }
                    done = true
                }
            } finally {
                if (done) onEvent("Recibido: " + target.name) else target.delete()   // no dejar archivos a medias
            }
        }
    }
}
