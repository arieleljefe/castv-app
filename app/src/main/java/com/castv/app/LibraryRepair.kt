package com.castv.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog
import kotlin.concurrent.thread

/**
 * [REPARAR-41] Reenlaza favoritos, listas, «Continuar», marcadores y estadísticas de archivos renombrados fuera de CASTV.
 * La clave de un archivo es tipo|nombre|duración (ver [Store.key]): mover de carpeta no la cambia, renombrar sí.
 * No borra nada y solo cambia lo que se confirma. En el /log van solo conteos.
 */
object LibraryRepair {

    private class Orphan(val key: String, val name: String, val sec: Int, val options: List<MediaItem>)

    fun open(act: Activity, toast: (String) -> Unit) {
        if (Guest.isOn(act)) { toast("No disponible en modo invitado"); return }
        toast("Revisando la biblioteca…")
        thread {
            val videos = try { MediaScanner.scanVideos(act) } catch (e: Exception) { DebugLog.err("REPARAR-41 videos", e); emptyList() }
            val music = try { MediaScanner.scanMusic(act) } catch (e: Exception) { DebugLog.err("REPARAR-41 música", e); emptyList() }
            val saved = Store.savedKeys()
            val byKey = HashSet<String>()
            (videos + music).forEach { byKey.add(Store.key(it)) }
            // Los archivos con datos propios no se ofrecen: así no se pisa nada
            val freeVideos = videos.filter { Store.key(it) !in saved }
            val freeMusic = music.filter { Store.key(it) !in saved }
            val orphans = saved.filter { it !in byKey }.mapNotNull { k ->
                val isMusic = k.startsWith("a|")
                // Si ese tipo no se pudo leer (permiso), no se da nada por perdido
                if ((if (isMusic) music else videos).isEmpty()) return@mapNotNull null
                val sec = k.substringAfterLast('|').toIntOrNull() ?: return@mapNotNull null
                val name = k.substring(2, k.lastIndexOf('|'))
                val pool = if (isMusic) freeMusic else freeVideos
                Orphan(k, name, sec, if (sec > 0) pool.filter { it.durationSec == sec } else emptyList())
            }.sortedBy { it.name }
            DebugLog.add("REPARAR-41: " + orphans.size + " sin archivo, " + orphans.count { it.options.isNotEmpty() } + " con sugerencia")
            act.runOnUiThread { if (!act.isFinishing) show(act, orphans, toast) }
        }
    }

    private fun time(s: Int): String = String.format("%d:%02d", s / 60, s % 60)

    private fun show(act: Activity, all: List<Orphan>, toast: (String) -> Unit) {
        val list = all.filter { it.options.isNotEmpty() }
        val rest = all.size - list.size
        if (list.isEmpty()) {
            AlertDialog.Builder(act)
                .setTitle("Reparar biblioteca")
                .setMessage(if (all.isEmpty()) "Todo lo guardado tiene su archivo."
                    else "Hay $rest con datos guardados sin archivo y sin ninguno de la misma duración que ofrecer. No se borra nada.")
                .setPositiveButton("Cerrar", null)
                .show()
            return
        }
        val labels = list.map { it.name + "  (" + time(it.sec) + ")" }.toTypedArray()
        AlertDialog.Builder(act)
            .setTitle(if (rest == 0) "Sin archivo: ${list.size}" else "Sin archivo: ${list.size} (+$rest sin sugerencia)")
            .setItems(labels) { _, i -> choose(act, list[i], toast) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun choose(act: Activity, o: Orphan, toast: (String) -> Unit) {
        var sel = -1
        val labels = o.options.map { it.name + "\n" + it.folder }.toTypedArray()
        val d = AlertDialog.Builder(act)
            .setTitle("¿Cuál es «" + o.name + "»?")
            .setSingleChoiceItems(labels, -1) { dlg, i ->
                sel = i
                (dlg as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
            }
            .setPositiveButton("Reenlazar") { _, _ ->
                if (sel >= 0) {
                    Store.renameKey(o.key, Store.key(o.options[sel]))
                    toast("Reenlazado")
                    open(act, toast)
                }
            }
            .setNegativeButton("Volver") { _, _ -> open(act, toast) }
            .create()
        d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
    }
}
