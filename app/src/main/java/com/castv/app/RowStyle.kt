package com.castv.app

import android.content.Context

/** [TEMAS-4] Estilo de filas de Videos: miniatura ancha 16:9 y botón ＋ ([VIDEOS-12c] encendido por defecto; quien ya lo eligió conserva su ajuste). */
object RowStyle {
    fun wide(c: Context): Boolean = c.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("rowwide", true)

    /** [VIDEO-GRID-1] Videos en cuadrícula de dos columnas (apagado por defecto; clave `videogrid` en las preferencias `castv`). */
    fun grid(c: Context): Boolean = c.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("videogrid", false)

    fun setGrid(c: Context, on: Boolean) {
        c.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putBoolean("videogrid", on).apply()
    }

    /** [DESLIZAR-1] Deslizar una fila: → añade a la cola, ← favorito (encendido por defecto; clave `rowswipe`). */
    fun swipe(c: Context): Boolean = c.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("rowswipe", true)

    fun setSwipe(c: Context, on: Boolean) {
        c.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putBoolean("rowswipe", on).apply()
    }
}
