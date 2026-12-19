package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import kotlin.math.roundToInt

/**
 * [MEJORA-FOTO-1] Mejora clásica de una foto antes de mandarla a la TV: más contraste si la foto está apagada, un poco más de
 * color y más nitidez. NO es inteligencia artificial: son cuentas sobre los píxeles, sin modelo ni internet, y el efecto es
 * moderado. Si la foto es chica (lado largo menor de 1280) se agranda hasta 2 veces con un filtro suave antes de afinarla.
 * Se elige en «Fotos a la TV» (No, Suave o Media; de fábrica No) y se guarda en el archivo `castv`, que ya viaja entero en el respaldo.
 * Con el Guardián encendido y poca batería o el teléfono caliente se omite (ver [BatteryGuard.ahorrar]). Si falta memoria,
 * la foto sale sin mejorar. La original no se toca: la mejora se hace sobre la copia en memoria que ya se recodifica.
 * La parte de píxeles ([mejorarPixeles]) no usa Android, así que se prueba con JUnit.
 */
object ImagenMejora {
    val NOMBRES = arrayOf("No", "Suave", "Media")
    const val MAX_NIVEL = 2

    private const val PREF = "castv"
    private const val CLAVE = "foto_mejora"
    private const val UMBRAL = 2           // diferencias de luz menores no se afinan (es ruido, no borde)

    fun nivel(ctx: Context): Int = try {
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE).getInt(CLAVE, 0).coerceIn(0, MAX_NIVEL)
    } catch (e: Exception) { 0 }

    fun guardar(ctx: Context, n: Int) {
        try {
            ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putInt(CLAVE, n.coerceIn(0, MAX_NIVEL)).apply()
        } catch (e: Exception) { DebugLog.err("MEJORA-FOTO-1 guardar", e) }
    }

    /** Devuelve la foto mejorada (otro Bitmap; la recibida se suelta) o la misma si no hay nada que hacer. */
    fun aplicar(ctx: Context, src: Bitmap, nivel: Int, ladoMax: Int): Bitmap {
        if (nivel <= 0) return src
        if (BatteryGuard.ahorrar(ctx)) {
            DebugLog.add("MEJORA-FOTO-1: omitida (poca batería o teléfono caliente)")
            return src
        }
        val t0 = SystemClock.elapsedRealtime()
        var cur = src   // siempre es un Bitmap válido: el anterior se suelta solo cuando ya existe el nuevo
        return try {
            val lado = maxOf(cur.width, cur.height)
            if (lado < 1280) {
                val k = minOf(2f, ladoMax.toFloat() / lado)
                if (k > 1.05f) {
                    val grande = Bitmap.createScaledBitmap(cur, (cur.width * k).toInt().coerceAtLeast(1), (cur.height * k).toInt().coerceAtLeast(1), true)
                    if (grande !== cur) { cur.recycle(); cur = grande }
                }
            }
            val w = cur.width
            val h = cur.height
            val px = IntArray(w * h)
            cur.getPixels(px, 0, w, 0, 0, w, h)
            mejorarPixeles(px, w, h, nivel)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(px, 0, w, 0, 0, w, h)
            cur.recycle()
            cur = out
            DebugLog.add("MEJORA-FOTO-1: nivel $nivel, ${w}x$h, ${SystemClock.elapsedRealtime() - t0} ms")
            cur
        } catch (e: OutOfMemoryError) {
            DebugLog.add("MEJORA-FOTO-1: sin memoria, la foto sale sin mejorar")
            cur
        } catch (e: Exception) {
            DebugLog.err("MEJORA-FOTO-1", e)
            cur
        }
    }

    /**
     * Mejora en su sitio los píxeles ARGB (se espera una foto opaca). 1 = suave, 2 = media; 0 no hace nada.
     * Pasos: (1) contraste en torno a la luz media, con tope; (2) un poco más de color; (3) máscara de enfoque sobre la luz.
     */
    fun mejorarPixeles(px: IntArray, w: Int, h: Int, nivel: Int) {
        if (nivel <= 0 || w < 8 || h < 8 || px.size < w * h) return
        val n = w * h
        val hist = IntArray(256)
        for (i in 0 until n) hist[luz(px[i])]++
        val lut = tablaContraste(hist, n, nivel)
        val satQ = if (nivel >= 2) 287 else 269   // 1,12 y 1,05 en 1/256
        val lum = IntArray(n)
        for (i in 0 until n) {
            val c = px[i]
            val r = lut[(c shr 16) and 255]
            val g = lut[(c shr 8) and 255]
            val b = lut[c and 255]
            val l = (77 * r + 150 * g + 29 * b) shr 8
            lum[i] = l
            val r2 = (l + (((r - l) * satQ) shr 8)).coerceIn(0, 255)
            val g2 = (l + (((g - l) * satQ) shr 8)).coerceIn(0, 255)
            val b2 = (l + (((b - l) * satQ) shr 8)).coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r2 shl 16) or (g2 shl 8) or b2
        }
        val radio = if (maxOf(w, h) < 1000) 1 else 2
        val borrosa = desenfocar(lum, w, h, radio)
        val cantidadQ = if (nivel >= 2) 230 else 128   // 0,9 y 0,5 en 1/256
        for (i in 0 until n) {
            val d = lum[i] - borrosa[i]
            if (d > UMBRAL || d < -UMBRAL) {
                val e = ((if (d > 0) d - UMBRAL else d + UMBRAL) * cantidadQ) / 256
                val c = px[i]
                val r = (((c shr 16) and 255) + e).coerceIn(0, 255)
                val g = (((c shr 8) and 255) + e).coerceIn(0, 255)
                val b = ((c and 255) + e).coerceIn(0, 255)
                px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    private fun luz(c: Int): Int = (77 * ((c shr 16) and 255) + 150 * ((c shr 8) and 255) + 29 * (c and 255)) shr 8

    /** Tabla de 256 valores: más contraste en torno a la luz media. Foto plana o que ya usa todo el rango: sin cambios. */
    internal fun tablaContraste(hist: IntArray, n: Int, nivel: Int): IntArray {
        val lut = IntArray(256) { it }
        if (n <= 0) return lut
        val corte = n * (if (nivel >= 2) 5 else 3) / 1000   // 0,5 % o 0,3 % de los píxeles en cada punta no cuentan
        val gMax = if (nivel >= 2) 1.6f else 1.35f
        var lo = 0
        var acc = 0
        while (lo < 255) { acc += hist[lo]; if (acc > corte) break; lo++ }
        var hi = 255
        acc = 0
        while (hi > 0) { acc += hist[hi]; if (acc > corte) break; hi-- }
        if (hi - lo < 40) return lut           // foto casi de un solo tono: no hay nada que estirar
        if (lo <= 3 && hi >= 252) return lut   // ya usa todo el rango
        var suma = 0L
        for (x in 0..255) suma += x.toLong() * hist[x]
        val media = suma.toFloat() / n
        val g = minOf(gMax, 255f / (hi - lo))
        for (x in 0..255) lut[x] = (media + (x - media) * g).roundToInt().coerceIn(0, 255)
        return lut
    }

    /** Desenfoque de caja de radio [r] (bordes repetidos) con sumas corridas: horizontal y luego vertical. */
    internal fun desenfocar(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val k = 2 * r + 1
        val tmp = IntArray(src.size)
        val out = IntArray(src.size)
        for (y in 0 until h) {
            val fila = y * w
            var suma = 0
            for (i in -r..r) suma += src[fila + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[fila + x] = suma / k
                suma += src[fila + minOf(x + r + 1, w - 1)] - src[fila + maxOf(x - r, 0)]
            }
        }
        for (x in 0 until w) {
            var suma = 0
            for (i in -r..r) suma += tmp[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                out[y * w + x] = suma / k
                suma += tmp[minOf(y + r + 1, h - 1) * w + x] - tmp[maxOf(y - r, 0) * w + x]
            }
        }
        return out
    }
}
