package com.castv.app

import android.widget.ImageView
import android.widget.TextView

/**
 * [MAIN-DIV-D1] Filas de las listas de la pantalla principal, sacadas de MainActivity.kt tal cual estaban (solo cambia
 * que ya no son privadas de la actividad). Ver el plan D1 a D7 en el changelog.
 */

/** Una fila de Álbumes, Carpetas, Listas o del Taller; [kind] dice de cuál de ellas es. */
internal class GroupRow(val kind: Int, val title: String, val sub: String, val rep: MediaItem?, val key: String)

/** Las vistas de una fila de la lista de «Unir» del Taller, guardadas en el `tag` para no buscarlas cada vez. */
internal class JoinRow(val icon: ImageView, val thumb: ImageView, val time: TextView,
                       val name: TextView, val info: TextView, val mark: TextView)
