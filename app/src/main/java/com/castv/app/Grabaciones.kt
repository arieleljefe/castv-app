package com.castv.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File
import java.security.SecureRandom

/** [PUENTE-1] Proveedor aparte para abrir o compartir una grabación (solo la carpeta de grabaciones). */
class GrabProvider : FileProvider()

/** [PUENTE-1] Reglas de la grabación de cámaras. Sin Android, para probarlas en TESTS-1. */
object GrabReglas {
    /**
     * Índices (de [tams], ordenados del más viejo al más nuevo) que hay que borrar para que todo quepa en [tope] bytes.
     * [fijos] es lo que ya ocupa lo que se está grabando y no se puede borrar.
     */
    fun cuales(tams: List<Long>, fijos: Long, tope: Long): List<Int> {
        var total = fijos
        for (t in tams) total += t
        val out = ArrayList<Int>()
        var i = 0
        while (total > tope && i < tams.size) {
            out.add(i)
            total -= tams[i]
            i++
        }
        return out
    }

    /** Motivo para pausar (batería baja o calor), o null. Márgenes distintos para entrar y salir de la pausa. */
    fun motivoPausa(nivel: Int, cargando: Boolean, grados: Int, severo: Boolean, pausado: Boolean): String? {
        val baja = !cargando && nivel <= (if (pausado) 22 else 20)
        val caliente = severo || grados >= (if (pausado) 40 else 42)
        return when {
            caliente -> "teléfono caliente"
            baja -> "batería baja"
            else -> null
        }
    }

    /** true si queda menos de 1 GB libre (se vuelve a grabar con 1,2 GB). */
    fun faltaEspacio(libre: Long, pausado: Boolean): Boolean = libre < (if (pausado) 1_200_000_000L else 1_000_000_000L)

    /** [GRABAR-HORARIO-1] Qué hacer con una cámara según su horario: 0 = nada, 1 = parar (salió de la franja), 2 = empezar (entró en la franja). */
    fun accionHorario(dentro: Boolean, estabaFuera: Boolean): Int = when {
        !dentro && !estabaFuera -> 1
        dentro && estabaFuera -> 2
        else -> 0
    }

    /** [GRABAR-HORARIO-1] El horario en palabras: «siempre» o «de 19:00 a 06:00» (minutos desde las 0:00; 0 y 0 = siempre). */
    fun textoHorario(desde: Int, hasta: Int): String {
        if (desde == 0 && hasta == 0) return "siempre"
        fun h(m: Int): String = String.format(java.util.Locale.ROOT, "%02d:%02d", (m / 60) % 24, m % 60)
        return "de " + h(desde) + " a " + h(hasta)
    }

    // [GRABAR-LINEA-1] Reglas de la línea de tiempo (por día, con el nombre del trozo «2026-12-16_14.03.00.ts»). Sin Android, para TESTS-1.
    private val NOMBRE = Regex("(\\d{4})-(\\d{2})-(\\d{2})_(\\d{2})\\.(\\d{2})\\.(\\d{2})\\.ts")

    /** Día del trozo («2026-12-16») o null si el nombre no tiene la forma de siempre. */
    fun dia(nombre: String): String? {
        val g = NOMBRE.matchEntire(nombre)?.groupValues ?: return null
        return g[1] + "-" + g[2] + "-" + g[3]
    }

    /** Segundo del día en que empieza el trozo (0 a 86399) o null. */
    fun segundoDelDia(nombre: String): Int? {
        val g = NOMBRE.matchEntire(nombre)?.groupValues ?: return null
        val h = g[4].toInt(); val m = g[5].toInt(); val s = g[6].toInt()
        if (h > 23 || m > 59 || s > 59) return null
        return h * 3600 + m * 60 + s
    }

    /** Momento (milisegundos) en que empieza el trozo, en la zona dada, o null si el nombre no vale. */
    fun inicioMs(nombre: String, zona: java.util.TimeZone = java.util.TimeZone.getDefault()): Long? {
        val g = NOMBRE.matchEntire(nombre)?.groupValues ?: return null
        return try {
            val c = java.util.Calendar.getInstance(zona)
            c.clear()
            c.isLenient = false
            c.set(g[1].toInt(), g[2].toInt() - 1, g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            c.timeInMillis
        } catch (e: Exception) { null }
    }

    /**
     * Cuándo empieza y cuándo acaba un trozo, en segundos del día. El final sale de la última modificación del archivo
     * si da entre 1 s y 11 min; si no (reloj raro, archivo copiado), se cuentan 10 min, que es lo que dura un trozo.
     */
    fun segmento(nombre: String, modificadoMs: Long, zona: java.util.TimeZone = java.util.TimeZone.getDefault()): Pair<Int, Int>? {
        val ini = segundoDelDia(nombre) ?: return null
        val ms = inicioMs(nombre, zona) ?: return null
        val med = (modificadoMs - ms) / 1000L
        val dur = if (med in 1L..660L) med.toInt() else 600
        return ini to minOf(ini + dur, 86400)
    }

    /** Días que tienen trozos, el más nuevo primero y sin repetir. */
    fun dias(nombres: List<String>): List<String> = nombres.mapNotNull { dia(it) }.distinct().sortedDescending()

    /** Posición del trozo más cercano al segundo [seg] (0 si cae dentro) si queda a [max] segundos o menos; si no, -1. */
    fun masCercano(segs: List<Pair<Int, Int>>, seg: Int, max: Int): Int {
        var mejor = -1
        var dist = Int.MAX_VALUE
        for ((i, s) in segs.withIndex()) {
            val d = if (seg < s.first) s.first - seg else if (seg > s.second) seg - s.second else 0
            if (d < dist) { dist = d; mejor = i }
        }
        return if (mejor >= 0 && dist <= max) mejor else -1
    }

    /** Segundos realmente cubiertos (sin contar dos veces lo que se pisa). */
    fun cubierto(segs: List<Pair<Int, Int>>): Int {
        var total = 0
        var fin = -1
        for (s in segs.sortedBy { it.first }) {
            val ini = maxOf(s.first, fin)
            if (s.second > ini) total += s.second - ini
            if (s.second > fin) fin = s.second
        }
        return total
    }

    /** «3 h 20 min», «45 min», «1 h», «menos de 1 min». */
    fun duracionTexto(seg: Int): String {
        val m = seg / 60
        if (m < 1) return "menos de 1 min"
        val h = m / 60
        val r = m % 60
        return when {
            h == 0 -> "$r min"
            r == 0 -> "$h h"
            else -> "$h h $r min"
        }
    }

    /** Hora en palabras simples: «14:03». */
    fun hora(seg: Int): String = String.format(java.util.Locale.ROOT, "%02d:%02d", (seg / 3600) % 24, (seg / 60) % 60)

    /** «Hoy», «Ayer» o el día tal cual. */
    fun nombreDia(dia: String, hoy: String, ayer: String): String = when (dia) {
        hoy -> "Hoy"
        ayer -> "Ayer"
        else -> dia
    }

    /** Tamaño en palabras simples: «812 MB», «1,4 GB». */
    fun tamano(bytes: Long): String {
        if (bytes >= 1_000_000_000L) {
            val d = bytes / 100_000_000L
            return (d / 10).toString() + "," + (d % 10) + " GB"
        }
        return (bytes / 1_000_000L).toString() + " MB"
    }
}

/** [PUENTE-1] Carpeta, lista, tope de espacio y enlaces de las grabaciones de cámaras (en la carpeta propia de la app). */
object Grabaciones {
    fun raiz(ctx: Context): File? = try {
        ctx.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.let { File(it, "Grabaciones") }
    } catch (e: Exception) { null }

    fun dirDe(ctx: Context, camId: String): File? = raiz(ctx)?.let { File(it, camId.replace(Regex("[^A-Za-z0-9_-]"), "_")) }

    private fun esTs(f: File): Boolean = f.isFile && f.name.endsWith(".ts")

    /** Grabaciones terminadas de una cámara, la más nueva primero (el nombre es la fecha y la hora). */
    fun listar(ctx: Context, camId: String): List<File> {
        val d = dirDe(ctx, camId) ?: return emptyList()
        val enUso = GrabacionService.enUso
        return (d.listFiles() ?: emptyArray<File>()).filter { esTs(it) && it.absolutePath !in enUso }.sortedByDescending { it.name }
    }

    fun todos(ctx: Context): List<File> {
        val r = raiz(ctx) ?: return emptyList()
        val out = ArrayList<File>()
        for (d in r.listFiles() ?: emptyArray<File>()) if (d.isDirectory) for (f in d.listFiles() ?: emptyArray<File>()) if (esTs(f)) out.add(f)
        return out
    }

    /** Borra lo más viejo hasta que todo quepa en [tope] bytes. Devuelve cuántos trozos borró. */
    @Synchronized
    fun aplicarTope(ctx: Context, tope: Long, enUso: Set<String>): Int {
        val todos = todos(ctx)
        var fijos = 0L
        val borrables = ArrayList<File>()
        for (f in todos) if (f.absolutePath in enUso) fijos += f.length() else borrables.add(f)
        borrables.sortBy { it.name }
        var n = 0
        for (i in GrabReglas.cuales(borrables.map { it.length() }, fijos, tope)) if (borrables[i].delete()) n++
        if (n > 0) DebugLog.add("GRABAR: borrados $n trozos viejos por el tope de espacio")
        return n
    }

    /** Borra las grabaciones terminadas de una cámara. */
    fun borrarCamara(ctx: Context, camId: String): Int {
        var n = 0
        for (f in listar(ctx, camId)) if (f.delete()) n++
        return n
    }

    fun uri(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".grabaciones", f)

    /** [PUENTE-1b] Nombre de la carpeta de una cámara (el mismo que usa [dirDe]). */
    fun carpetaDe(camId: String): String = camId.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** [PUENTE-1b] Fecha y hora legibles del nombre de un trozo: «2026-12-16 14:03:00». */
    fun fechaDe(f: File): String = f.name.removeSuffix(".ts").replace('_', ' ').replace('.', ':')

    /** [PUENTE-1b] Las [max] grabaciones terminadas más nuevas de todas las cámaras, con el nombre de su cámara. */
    fun recientes(ctx: Context, max: Int): List<Pair<File, String>> {
        val nombres = HashMap<String, String>()
        try { for (c in Cameras.all(ctx)) nombres[carpetaDe(c.id)] = c.name } catch (e: Exception) { }
        val enUso = GrabacionService.enUso
        return todos(ctx).filter { it.absolutePath !in enUso }
            .sortedByDescending { it.name }
            .take(max)
            .map { it to (nombres[it.parentFile?.name ?: ""] ?: "Cámara") }
    }

    /**
     * [PUENTE-1b] Manda un trozo terminado a la TV elegida, por el mismo camino de siempre ([TvController.setUriAndPlay], R15).
     * Bloquea: llamar desde un hilo. Devuelve null si salió bien o el aviso en palabras simples si no.
     * El enlace lleva una clave al azar ([GrabEnvio]), nunca el nombre del archivo ni de la cámara (R9).
     */
    fun mandarALaTv(ctx: Context, f: File): String? {
        if (TvController.tvIp == null && !TvController.esWeb) return "Primero elige una TV"
        val puerto = MediaServer.port()
        if (puerto <= 0) return "El servidor del teléfono no está encendido"
        val clave = GrabEnvio.registrar(raiz(ctx), f) ?: return "Esa grabación ya no está"
        val ip = (try { CastvNet.localIpAddress(TvController.tvIp) } catch (e: Exception) { null })
            ?: return "No encuentro la dirección del teléfono en el Wi-Fi"
        val url = "http://$ip:$puerto/grab/$clave.ts"
        DebugLog.add("GRABAR: mando un trozo a la TV (" + GrabReglas.tamano(f.length()) + ")")
        val ok = try {
            TvController.setUriAndPlay(url, "Grabación " + fechaDe(f), "video/mp2t", false)
        } catch (e: Exception) { DebugLog.err("GRABAR a la TV", e); false }
        if (!ok) DebugLog.add("GRABAR: la TV no aceptó el trozo (algunas TV no abren .ts como archivo)")
        return if (ok) null else "La TV no lo aceptó. Algunas TV no abren este formato"
    }
}

/**
 * [PUENTE-1b] Claves al azar para que la TV pida un trozo de grabación por `/grab/<clave>.ts`.
 * Solo en memoria (se pierden al cerrar la app), máximo [MAX] a la vez; nunca llevan el nombre del archivo.
 * Solo se sirven archivos `.ts` que están DENTRO de la carpeta de grabaciones (se compara la ruta real, sin `..` ni enlaces).
 */
object GrabEnvio {
    const val MAX = 16
    private val RE = Regex("[0-9a-f]{12}")
    private val rnd = SecureRandom()
    private val mapa = LinkedHashMap<String, File>()

    fun claveValida(s: String): Boolean = RE.matches(s)

    /** ¿Es un `.ts` que existe y cuya ruta real está dentro de [raiz]? */
    fun valido(raiz: File?, f: File): Boolean {
        if (raiz == null) return false
        return try {
            val r = raiz.canonicalFile
            val c = f.canonicalFile
            c.isFile && c.name.endsWith(".ts") && c.path.startsWith(r.path + File.separator)
        } catch (e: Exception) { false }
    }

    /** Clave para [f] (la misma si ya tenía), o null si no es un trozo válido. */
    @Synchronized fun registrar(raiz: File?, f: File): String? {
        if (!valido(raiz, f)) return null
        val c = try { f.canonicalFile } catch (e: Exception) { return null }
        for ((k, v) in mapa) if (v == c) return k
        val b = ByteArray(6)
        rnd.nextBytes(b)
        val k = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        mapa[k] = c
        while (mapa.size > MAX) mapa.remove(mapa.keys.first())
        return k
    }

    /** El archivo de una clave, o null si la clave no existe, no tiene forma de clave o el trozo ya no está. */
    @Synchronized fun buscar(raiz: File?, clave: String): File? {
        if (!claveValida(clave)) return null
        val f = mapa[clave] ?: return null
        if (!valido(raiz, f)) { mapa.remove(clave); return null }
        return f
    }
}
