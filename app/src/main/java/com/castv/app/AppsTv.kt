package com.castv.app

import androidx.appcompat.app.AlertDialog

/** [APPS-TV-1] Una app o una entrada (HDMI, antena…) que la TV dice tener. */
class AppTv(val id: String, val nombre: String, val entrada: Boolean = false)

/**
 * [APPS-TV-1] Lista de apps y entradas de la TV y abrir la que se toque. Sirve igual para Roku, LG y Samsung: cada mando pasa
 * cómo leer la lista [cargar] y cómo abrir una [abrir]; [ejecutar] las corre en el mismo hilo del mando (las conexiones no se cruzan).
 * Los nombres de las apps no se anotan en el `/log` ni se guardan.
 */
internal fun MainActivity.mostrarAppsTv(
    nombre: String,
    ejecutar: (() -> Unit) -> Unit,
    cargar: () -> Pair<List<AppTv>, String?>,
    abrir: (AppTv) -> String
) {
    toast("Leyendo apps y entradas de «$nombre»…")
    ejecutar {
        val leido = try { cargar() } catch (e: Exception) { DebugLog.err("APPS-TV leer", e); Pair(emptyList<AppTv>(), "no se pudo leer la lista") }
        val lista = leido.first
        val aviso = leido.second
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            if (lista.isEmpty()) { toast(aviso ?: "La TV no dio ninguna app ni entrada"); return@runOnUiThread }
            if (aviso != null) toast(aviso)
            val etiquetas = Array<CharSequence>(lista.size) { (if (lista[it].entrada) "🔌 " else "📱 ") + lista[it].nombre }
            AlertDialog.Builder(this).setTitle("Apps y entradas · $nombre")
                .setItems(etiquetas) { _, i ->
                    val a = lista[i]
                    ejecutar {
                        val res = try { abrir(a) } catch (e: Exception) { DebugLog.err("APPS-TV abrir", e); "falló" }
                        runOnUiThread { toast(a.nombre + ": " + res) }
                    }
                }
                .setNegativeButton("Cerrar", null).show()
        }
    }
}
