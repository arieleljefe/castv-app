package com.castv.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [PANEL-TV-1] Dibuja el Panel de la casa como una imagen de 1920×1080 para la TV: hora y fecha, cuántos contestan y una lista
 * de TV, cámaras y equipos con su punto verde, rojo o gris. Lleva SOLO nombres y estado: nunca IP, puertos, claves ni direcciones.
 * Es puro dibujo (no lee la red ni guarda nada); lo manda [FotosTv.mandarJpeg] desde `PanelCasaActivity`.
 */
object PanelTv {
    class Linea(val grupo: String, val icono: String, val nombre: String, val ok: Boolean?)

    /** [PANEL-TV-2] Lo que dan en un canal favorito; [ahora] o [sigue] pueden venir vacíos. */
    class Prox(val canal: String, val ahora: String, val sigue: String)

    private const val W = 1920
    private const val H = 1080
    private const val ARRIBA = 250
    private const val FILA = 68
    private const val POR_COLUMNA = 11
    private const val POR_COLUMNA_CON_GUIA = 7   // [PANEL-TV-2] deja sitio abajo para la programación
    private const val GUIA_Y = 770
    private const val COL_W = 840
    private const val X1 = 80
    private const val X2 = 1000

    private const val VERDE = 0xFF2ECC71.toInt()
    private const val ROJO = 0xFFE74C3C.toInt()
    private const val GRIS = 0xFF7F8C8D.toInt()
    private const val BLANCO = 0xFFFFFFFF.toInt()
    private const val TENUE = 0xFF9AA5B1.toInt()

    private class Celda(val cabecera: String?, val linea: Linea?)

    private fun mayuscula(s: String) = if (s.isEmpty()) s else s.substring(0, 1).uppercase() + s.substring(1)

    fun dibujar(lineas: List<Linea>, ahora: Long, proximos: List<Prox> = emptyList()): ByteArray {
        val porColumna = if (proximos.isEmpty()) POR_COLUMNA else POR_COLUMNA_CON_GUIA
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF101418.toInt())
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val d = Date(ahora)
        val loc = Locale.getDefault()

        // cabecera
        tp.color = BLANCO; tp.typeface = Typeface.DEFAULT_BOLD; tp.textSize = 72f; tp.textAlign = Paint.Align.LEFT
        c.drawText("Panel de la casa", X1.toFloat(), 120f, tp)
        tp.textSize = 120f; tp.textAlign = Paint.Align.RIGHT
        c.drawText(SimpleDateFormat("HH:mm", loc).format(d), (W - X1).toFloat(), 130f, tp)
        tp.typeface = Typeface.DEFAULT; tp.color = TENUE; tp.textSize = 38f
        c.drawText(mayuscula(SimpleDateFormat("EEEE d 'de' MMMM", loc).format(d)), (W - X1).toFloat(), 190f, tp)
        val bien = lineas.count { it.ok == true }
        val mal = lineas.count { it.ok == false }
        tp.textAlign = Paint.Align.LEFT; tp.textSize = 42f
        tp.color = if (mal > 0) ROJO else VERDE
        c.drawText(if (lineas.isEmpty()) "" else if (mal > 0) "$mal no contesta" + (if (mal == 1) "" else "n") + " · $bien bien" else "Todo contesta ($bien)", X1.toFloat(), 190f, tp)

        if (lineas.isEmpty()) {
            tp.color = TENUE; tp.textSize = 44f
            c.drawText("Aún no hay TV, cámaras ni equipos guardados.", X1.toFloat(), (ARRIBA + 90).toFloat(), tp)
        }

        // celdas: cabecera de grupo + sus filas, en dos columnas
        val celdas = ArrayList<Celda>()
        var grupo = ""
        for (l in lineas) {
            if (l.grupo != grupo) { grupo = l.grupo; celdas.add(Celda(grupo, null)) }
            celdas.add(Celda(null, l))
        }
        val cupo = porColumna * 2
        var slot = 0
        var pintadas = 0
        for (i in celdas.indices) {
            val ce = celdas[i]
            if (ce.cabecera != null && slot % porColumna == porColumna - 1) slot++   // una cabecera no se queda sola al pie de la columna
            val ultima = i == celdas.size - 1
            if (slot >= cupo || (slot == cupo - 1 && !ultima)) {   // no cabe todo: aviso en la última casilla
                val s = minOf(slot, cupo - 1)
                tp.color = TENUE; tp.typeface = Typeface.DEFAULT; tp.textSize = 36f; tp.textAlign = Paint.Align.LEFT
                c.drawText("+ " + (lineas.size - pintadas) + " más en el teléfono", (if (s >= porColumna) X2 else X1).toFloat(), (ARRIBA + (s % porColumna) * FILA + 44).toFloat(), tp)
                break
            }
            val x = if (slot >= porColumna) X2 else X1
            val y = ARRIBA + (slot % porColumna) * FILA + 44
            if (ce.cabecera != null) {
                tp.color = TENUE; tp.typeface = Typeface.DEFAULT_BOLD; tp.textSize = 32f; tp.textAlign = Paint.Align.LEFT
                c.drawText(ce.cabecera.uppercase(), x.toFloat(), y.toFloat(), tp)
            } else {
                val l = ce.linea!!
                p.color = when (l.ok) { true -> VERDE; false -> ROJO; null -> GRIS }
                c.drawCircle((x + 20).toFloat(), (y - 13).toFloat(), 14f, p)
                tp.typeface = Typeface.DEFAULT; tp.textAlign = Paint.Align.LEFT; tp.color = BLANCO; tp.textSize = 40f
                c.drawText(l.icono, (x + 52).toFloat(), y.toFloat(), tp)
                val estado = when (l.ok) { true -> "contesta"; false -> "no contesta"; null -> "comprobando" }
                tp.textSize = 32f
                val ancho = tp.measureText(estado)
                tp.textSize = 40f
                val nombre = TextUtils.ellipsize(l.nombre, tp, COL_W - 120f - ancho - 30f, TextUtils.TruncateAt.END).toString()
                c.drawText(nombre, (x + 112).toFloat(), y.toFloat(), tp)
                tp.textSize = 32f; tp.textAlign = Paint.Align.RIGHT
                tp.typeface = if (l.ok == false) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tp.color = when (l.ok) { true -> VERDE; false -> ROJO; null -> TENUE }
                c.drawText(estado, (x + COL_W).toFloat(), y.toFloat(), tp)
                pintadas++
            }
            slot++
        }

        // [PANEL-TV-2] próximo programa, a todo el ancho
        if (proximos.isNotEmpty()) {
            tp.color = TENUE; tp.typeface = Typeface.DEFAULT_BOLD; tp.textSize = 32f; tp.textAlign = Paint.Align.LEFT
            c.drawText("PRÓXIMO PROGRAMA", X1.toFloat(), GUIA_Y.toFloat(), tp)
            fun corto(t: String, ancho: Float) = TextUtils.ellipsize(t, tp, ancho, TextUtils.TruncateAt.END).toString()
            tp.textSize = 36f
            for ((i, p2) in proximos.take(4).withIndex()) {
                val y = (GUIA_Y + 58 + i * 54).toFloat()
                tp.typeface = Typeface.DEFAULT_BOLD; tp.color = BLANCO
                c.drawText(corto(p2.canal, 400f), X1.toFloat(), y, tp)
                tp.typeface = Typeface.DEFAULT
                c.drawText(corto(p2.ahora, 700f), (X1 + 430).toFloat(), y, tp)
                tp.color = TENUE
                c.drawText(corto(p2.sigue, 590f), (X1 + 1170).toFloat(), y, tp)
            }
        }

        // pie
        tp.color = TENUE; tp.typeface = Typeface.DEFAULT; tp.textSize = 30f; tp.textAlign = Paint.Align.LEFT
        c.drawText("Actualizado " + SimpleDateFormat("HH:mm:ss", loc).format(d) + " · se renueva cada 30 s mientras el teléfono tiene el panel abierto", X1.toFloat(), (H - 36).toFloat(), tp)

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
