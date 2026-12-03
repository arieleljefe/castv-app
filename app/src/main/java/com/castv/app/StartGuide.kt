package com.castv.app

import android.app.Activity
import androidx.appcompat.app.AlertDialog

/**
 * [ORG-1] Guía de inicio (antes BIENVENIDA-1 dentro de MainActivity): tres pantallas cortas.
 * Sale sola en una instalación nueva y se vuelve a abrir en Ajustes › Acerca de › «Guía de inicio».
 * Vive aquí para que MainActivity y SettingsActivity la compartan sin repetir textos.
 */
object StartGuide {
    private val titles = arrayOf("👋 Bienvenido a CASTV", "📺 Mandar a la TV", "✂️ Taller, canales y más")
    private val texts = arrayOf(
        "Abajo eliges 🎬 Video o 🎵 Audio. Toca un archivo para reproducirlo; mantenlo pulsado para marcar varios (borrar, añadir a una lista, unir…). Arriba están la búsqueda y las pestañas de la biblioteca.",
        "El botón del teléfono, arriba, cambia la salida entre Teléfono y TV. Elige tu televisor en Más › «Elegir TV». Con la salida en TV, lo que reproduzcas se manda a la pantalla.",
        "✂️ La pestaña TALLER corta, une, divide, reduce el peso y convierte videos a MP3. 📡 Canales abre tus listas M3U. «Más» tiene lo que usas en el momento: filtros, listas, resumen y herramientas del reproductor. Lo que se configura una vez (tema, respaldo, red…) está en Ajustes. Esta guía vuelve a salir en Ajustes › Acerca de › «Guía de inicio».")

    fun show(act: Activity, page: Int = 0) {
        if (act.isFinishing || act.isDestroyed) return
        val p = page.coerceIn(0, titles.size - 1)
        val last = p == titles.size - 1
        val b = AlertDialog.Builder(act)
            .setTitle(titles[p] + "  ·  " + (p + 1) + "/" + titles.size)   // [VISUAL-4] en qué pantalla vas
            .setMessage(texts[p])
            .setPositiveButton(if (last) "Empezar" else "Siguiente") { _, _ -> if (!last) show(act, p + 1) }
        if (!last) b.setNegativeButton("Saltar", null)
        if (p > 0) b.setNeutralButton("Atrás") { _, _ -> show(act, p - 1) }   // [VISUAL-4]
        b.show()
    }
}
