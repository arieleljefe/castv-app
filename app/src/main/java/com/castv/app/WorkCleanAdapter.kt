package com.castv.app

import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * [MAIN-DIV-D2a] Lista de «Limpiar antiguos» del Taller, sacada de MainActivity.kt tal cual estaba. Usa cinco funciones de la
 * actividad (miniatura, nombre sin símbolos, fecha corta, milisegundos, nombre de carpeta) que pasaron de `private` a `internal`.
 */
internal class WorkCleanAdapter(private val act: MainActivity, private val items: List<Workshop.Project>, private val chosen: Set<String>) : BaseAdapter() {
    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val ctx = parent.context
        fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
        val p = items[position]
        val first = p.parts[0]
        val row = (convertView as? android.widget.LinearLayout) ?: android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            val pic = FrameLayout(ctx).apply {
                setBackgroundResource(R.drawable.bg_thumb)
                clipToOutline = true
                addView(ImageView(ctx), FrameLayout.LayoutParams(dp(28), dp(28), android.view.Gravity.CENTER))
                addView(ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
            addView(pic, android.widget.LinearLayout.LayoutParams(dp(80), dp(56)))
            addView(TextView(ctx).apply { textSize = Tipo.SECUNDARIO; setPadding(dp(10), 0, dp(8), 0) },
                android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(android.widget.CheckBox(ctx).apply {
                isClickable = false
                isFocusable = false
            })
        }
        val pic = row.getChildAt(0) as FrameLayout
        (pic.getChildAt(0) as ImageView).setImageResource(if (first.isMusic) R.drawable.ic_nav_audio else R.drawable.ic_nav_video)
        act.bindThumb(first, pic.getChildAt(1) as ImageView)
        // nombre real del archivo y carpeta, para saber exactamente qué se borra
        val name = if (p.parts.size > 1) p.base + " (" + p.parts.size + " archivos)" else first.name
        var info = act.workPlain(p.tool) + "  ·  " + act.shortDate(act.workMs(p.newest) / 1000)
        if (p.bytes > 0) info += "  ·  " + android.text.format.Formatter.formatShortFileSize(act, p.bytes)
        val folders = p.parts.map { act.folderLabel(it.folder) }.distinct().joinToString(", ")   // [CARPETA-RUTA-1]
        (row.getChildAt(1) as TextView).text = name + "\n" + info + "\n📁 " + folders
        (row.getChildAt(2) as android.widget.CheckBox).isChecked = p.key in chosen
        return row
    }
}
