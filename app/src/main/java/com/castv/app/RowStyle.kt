package com.castv.app

import android.content.Context

/** [TEMAS-4] Estilo de filas de Videos: miniatura ancha 16:9 y botón ＋ (apagado por defecto). */
object RowStyle {
    fun wide(c: Context): Boolean = c.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("rowwide", false)
}
