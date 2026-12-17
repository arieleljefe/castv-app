package com.castv.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import java.io.File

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
}
