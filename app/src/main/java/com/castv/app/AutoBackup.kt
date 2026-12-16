package com.castv.app

import android.content.Context
import java.io.File

/**
 * [AUTORESPALDO-1] Copia automática diaria de los datos del usuario.
 *
 * Al abrir la app se guarda `castv_auto_AAAA-MM-DD.json` en la carpeta interna de la app
 * (`filesDir/autobackup`; nada va a Download), como mucho una vez al día, y se conservan las últimas 3.
 * Usa el mismo formato que el respaldo completo (`Backup.build`), así que se restaura con `Backup.restore`.
 *
 * Seguro: si la copia nueva pesa menos del 30 % de la más reciente (señal de datos vacíos o dañados)
 * NO se guarda y se avisa para el /log.
 *
 * [RESPALDO-VER-1] Si la copia pequeña se repite con un peso parecido (±10 %) al del último descarte, no era un fallo
 * sino que los datos de verdad bajaron (por ejemplo, se limpió el historial): se guarda, para no quedarse sin copias
 * nuevas para siempre. El aviso dice qué claves pesan más.
 */
object AutoBackup {
    private const val DIR = "autobackup"
    private const val KEEP = 3
    private const val MIN_RATIO = 0.30
    private const val SKIP = "castv_auto.skip"   // [RESPALDO-VER-1] peso de la última copia descartada por pequeña
    private val NAME = Regex("""castv_auto_\d{4}-\d{2}-\d{2}\.json""")

    /** Una copia guardada: archivo, día (AAAA-MM-DD) y tamaño en bytes. */
    data class Copy(val file: File, val day: String, val size: Long) {
        val kb: Long get() = maxOf(1L, size / 1024)
    }

    /** [RESPALDO-VER-1] Las 3 claves que más pesan en la copia (archivo/clave y bytes), para el /log. */
    private fun heavy(bytes: ByteArray): String {
        try {
            val prefs = org.json.JSONObject(String(bytes, Charsets.UTF_8)).optJSONObject("prefs") ?: return "?"
            val l = ArrayList<Pair<String, Int>>()
            prefs.keys().forEach { f ->
                val o = prefs.optJSONObject(f)
                if (o != null) o.keys().forEach { k -> l.add(Pair("$f/$k", o.opt(k).toString().length)) }
            }
            return l.sortedByDescending { it.second }.take(3).joinToString(", ") { it.first + " " + it.second + " B" }
        } catch (e: Exception) {
            return "?"
        }
    }

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR)

    /** [RESPALDO-VERIF-1] true si la copia se lee entera y pasa la revisión (lo mismo que hace «restaurar», sin cambiar nada). */
    fun sana(c: Copy): Boolean = try { Backup.verify(c.file.readText(Charsets.UTF_8)).ok } catch (e: Exception) { false }

    /** Copias guardadas, la más reciente primero. */
    fun list(ctx: Context): List<Copy> {
        val files = dir(ctx).listFiles() ?: return emptyList()
        return files.filter { it.isFile && NAME.matches(it.name) }
            .sortedByDescending { it.name }
            .map { Copy(it, it.name.removePrefix("castv_auto_").removeSuffix(".json"), it.length()) }
    }

    /**
     * Guarda la copia de hoy si hace falta. Devuelve un texto para el /log cuando pasa algo que valga
     * la pena anotar (copia hecha o descartada), o null si no hubo nada que hacer.
     */
    fun runIfNeeded(ctx: Context): String? {
        val d = dir(ctx)
        if (!d.exists() && !d.mkdirs()) return "RESPALDO-AUTO: no se pudo crear la carpeta"
        File(d, "castv_auto.tmp").delete()   // resto de una copia interrumpida

        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val target = File(d, "castv_auto_$day.json")
        if (target.exists()) {
            if (sana(Copy(target, day, target.length()))) return null   // ya hay copia de hoy
            target.delete()   // [RESPALDO-VERIF-1] la de hoy está dañada: se rehace
            DebugLog.add("RESPALDO-AUTO: la copia de $day estaba dañada; se rehace")
        }

        val bytes = Backup.build(ctx).toByteArray(Charsets.UTF_8)
        val rev = Backup.verify(String(bytes, Charsets.UTF_8))   // [RESPALDO-VERIF-1] lo armado se revisa antes de guardarlo
        if (!rev.ok) return "RESPALDO-AUTO: copia de $day NO guardada: no pasó la revisión (${rev.motivo})"
        val last = list(ctx).firstOrNull()
        if (last != null && last.size > 0 && bytes.size < last.size * MIN_RATIO) {
            val skipF = File(d, SKIP)
            val prev = try { skipF.readText().trim().toLong() } catch (e: Exception) { -1L }
            val estable = prev > 0 && Math.abs(bytes.size - prev) <= prev / 10
            if (!estable) {
                try { skipF.writeText(bytes.size.toString()) } catch (e: Exception) { }
                return "RESPALDO-AUTO: copia de $day NO guardada: pesa ${bytes.size} B y la última (${last.day}) ${last.size} B (¿datos vacíos?). Pesan más: ${heavy(bytes)}. Si mañana pesa parecido, se guardará"
            }
        }

        val tmp = File(d, "castv_auto.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.readBytes().contentEquals(bytes)) { tmp.delete(); return "RESPALDO-AUTO: la copia de $day salió dañada al guardarla y se descartó; se intentará de nuevo" }   // [RESPALDO-VERIF-1]
        if (!tmp.renameTo(target)) { tmp.delete(); return "RESPALDO-AUTO: no se pudo guardar la copia de $day" }

        File(d, SKIP).delete()   // [RESPALDO-VER-1]
        for (old in list(ctx).drop(KEEP)) old.file.delete()   // quedan las 3 más recientes
        return "RESPALDO-AUTO: copia de $day guardada (${bytes.size} B)"
    }
}
