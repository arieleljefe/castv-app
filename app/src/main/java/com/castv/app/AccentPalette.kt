package com.castv.app

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import java.io.File
import kotlin.math.abs

/**
 * [TEMAS-8a] Paleta ampliada de acentos. Los 10 de siempre son los números 0 a 9; esta paleta ocupa
 * del 10 al 137 (posición 0 a 127 aquí): 24 tonos x 5 matices (vivo, suave, profundo, apagado, claro)
 * y 8 grises. El acento es un atributo del tema de Android y no se puede cambiar con un color
 * cualquiera mientras la app corre: por eso el código hex y los deslizadores eligen el color MÁS
 * CERCANO de esta paleta ([nearest]). NO cambiar el orden: los temas guardados usan estos números.
 */
object AccentPalette {
    const val HUES = 24
    const val TONES = 5
    const val COUNT = HUES * TONES + 8   // 128

    private val hueNames = arrayOf(
        "Rojo", "Bermellón", "Naranja", "Ámbar", "Amarillo", "Lima", "Verde lima", "Verde hoja",
        "Verde", "Esmeralda", "Verde mar", "Menta", "Turquesa", "Cian", "Celeste", "Azul cielo",
        "Azul", "Añil", "Violeta", "Morado", "Magenta", "Fucsia", "Rosa", "Frambuesa"
    )
    val toneTitles = arrayOf("Vivos", "Suaves", "Profundos", "Apagados", "Claros")
    private val toneNames = arrayOf("vivo", "suave", "profundo", "apagado", "claro")
    private val grayNames = arrayOf(
        "Gris muy claro", "Gris claro", "Plata", "Gris medio", "Gris", "Gris oscuro", "Grafito", "Carbón"
    )

    // Saturación y luminosidad media (entre día y noche) de cada matiz; solo para buscar el más cercano
    private val toneS = floatArrayOf(0.80f, 0.55f, 0.85f, 0.30f, 0.70f)
    private val toneL = floatArrayOf(0.49f, 0.585f, 0.41f, 0.54f, 0.675f)
    private fun grayMid(i: Int): Float = 0.70f - 0.045f * i

    val names: Array<String> = Array(COUNT) { p ->
        if (p < HUES * TONES) hueNames[p % HUES] + " " + toneNames[p / HUES] else grayNames[p - HUES * TONES]
    }

    val styles = intArrayOf(
        R.style.AccentOverlayP000, R.style.AccentOverlayP001, R.style.AccentOverlayP002, R.style.AccentOverlayP003,
        R.style.AccentOverlayP004, R.style.AccentOverlayP005, R.style.AccentOverlayP006, R.style.AccentOverlayP007,
        R.style.AccentOverlayP008, R.style.AccentOverlayP009, R.style.AccentOverlayP010, R.style.AccentOverlayP011,
        R.style.AccentOverlayP012, R.style.AccentOverlayP013, R.style.AccentOverlayP014, R.style.AccentOverlayP015,
        R.style.AccentOverlayP016, R.style.AccentOverlayP017, R.style.AccentOverlayP018, R.style.AccentOverlayP019,
        R.style.AccentOverlayP020, R.style.AccentOverlayP021, R.style.AccentOverlayP022, R.style.AccentOverlayP023,
        R.style.AccentOverlayP024, R.style.AccentOverlayP025, R.style.AccentOverlayP026, R.style.AccentOverlayP027,
        R.style.AccentOverlayP028, R.style.AccentOverlayP029, R.style.AccentOverlayP030, R.style.AccentOverlayP031,
        R.style.AccentOverlayP032, R.style.AccentOverlayP033, R.style.AccentOverlayP034, R.style.AccentOverlayP035,
        R.style.AccentOverlayP036, R.style.AccentOverlayP037, R.style.AccentOverlayP038, R.style.AccentOverlayP039,
        R.style.AccentOverlayP040, R.style.AccentOverlayP041, R.style.AccentOverlayP042, R.style.AccentOverlayP043,
        R.style.AccentOverlayP044, R.style.AccentOverlayP045, R.style.AccentOverlayP046, R.style.AccentOverlayP047,
        R.style.AccentOverlayP048, R.style.AccentOverlayP049, R.style.AccentOverlayP050, R.style.AccentOverlayP051,
        R.style.AccentOverlayP052, R.style.AccentOverlayP053, R.style.AccentOverlayP054, R.style.AccentOverlayP055,
        R.style.AccentOverlayP056, R.style.AccentOverlayP057, R.style.AccentOverlayP058, R.style.AccentOverlayP059,
        R.style.AccentOverlayP060, R.style.AccentOverlayP061, R.style.AccentOverlayP062, R.style.AccentOverlayP063,
        R.style.AccentOverlayP064, R.style.AccentOverlayP065, R.style.AccentOverlayP066, R.style.AccentOverlayP067,
        R.style.AccentOverlayP068, R.style.AccentOverlayP069, R.style.AccentOverlayP070, R.style.AccentOverlayP071,
        R.style.AccentOverlayP072, R.style.AccentOverlayP073, R.style.AccentOverlayP074, R.style.AccentOverlayP075,
        R.style.AccentOverlayP076, R.style.AccentOverlayP077, R.style.AccentOverlayP078, R.style.AccentOverlayP079,
        R.style.AccentOverlayP080, R.style.AccentOverlayP081, R.style.AccentOverlayP082, R.style.AccentOverlayP083,
        R.style.AccentOverlayP084, R.style.AccentOverlayP085, R.style.AccentOverlayP086, R.style.AccentOverlayP087,
        R.style.AccentOverlayP088, R.style.AccentOverlayP089, R.style.AccentOverlayP090, R.style.AccentOverlayP091,
        R.style.AccentOverlayP092, R.style.AccentOverlayP093, R.style.AccentOverlayP094, R.style.AccentOverlayP095,
        R.style.AccentOverlayP096, R.style.AccentOverlayP097, R.style.AccentOverlayP098, R.style.AccentOverlayP099,
        R.style.AccentOverlayP100, R.style.AccentOverlayP101, R.style.AccentOverlayP102, R.style.AccentOverlayP103,
        R.style.AccentOverlayP104, R.style.AccentOverlayP105, R.style.AccentOverlayP106, R.style.AccentOverlayP107,
        R.style.AccentOverlayP108, R.style.AccentOverlayP109, R.style.AccentOverlayP110, R.style.AccentOverlayP111,
        R.style.AccentOverlayP112, R.style.AccentOverlayP113, R.style.AccentOverlayP114, R.style.AccentOverlayP115,
        R.style.AccentOverlayP116, R.style.AccentOverlayP117, R.style.AccentOverlayP118, R.style.AccentOverlayP119,
        R.style.AccentOverlayP120, R.style.AccentOverlayP121, R.style.AccentOverlayP122, R.style.AccentOverlayP123,
        R.style.AccentOverlayP124, R.style.AccentOverlayP125, R.style.AccentOverlayP126, R.style.AccentOverlayP127
    )

    val colors = intArrayOf(
        R.color.acp_000, R.color.acp_001, R.color.acp_002, R.color.acp_003,
        R.color.acp_004, R.color.acp_005, R.color.acp_006, R.color.acp_007,
        R.color.acp_008, R.color.acp_009, R.color.acp_010, R.color.acp_011,
        R.color.acp_012, R.color.acp_013, R.color.acp_014, R.color.acp_015,
        R.color.acp_016, R.color.acp_017, R.color.acp_018, R.color.acp_019,
        R.color.acp_020, R.color.acp_021, R.color.acp_022, R.color.acp_023,
        R.color.acp_024, R.color.acp_025, R.color.acp_026, R.color.acp_027,
        R.color.acp_028, R.color.acp_029, R.color.acp_030, R.color.acp_031,
        R.color.acp_032, R.color.acp_033, R.color.acp_034, R.color.acp_035,
        R.color.acp_036, R.color.acp_037, R.color.acp_038, R.color.acp_039,
        R.color.acp_040, R.color.acp_041, R.color.acp_042, R.color.acp_043,
        R.color.acp_044, R.color.acp_045, R.color.acp_046, R.color.acp_047,
        R.color.acp_048, R.color.acp_049, R.color.acp_050, R.color.acp_051,
        R.color.acp_052, R.color.acp_053, R.color.acp_054, R.color.acp_055,
        R.color.acp_056, R.color.acp_057, R.color.acp_058, R.color.acp_059,
        R.color.acp_060, R.color.acp_061, R.color.acp_062, R.color.acp_063,
        R.color.acp_064, R.color.acp_065, R.color.acp_066, R.color.acp_067,
        R.color.acp_068, R.color.acp_069, R.color.acp_070, R.color.acp_071,
        R.color.acp_072, R.color.acp_073, R.color.acp_074, R.color.acp_075,
        R.color.acp_076, R.color.acp_077, R.color.acp_078, R.color.acp_079,
        R.color.acp_080, R.color.acp_081, R.color.acp_082, R.color.acp_083,
        R.color.acp_084, R.color.acp_085, R.color.acp_086, R.color.acp_087,
        R.color.acp_088, R.color.acp_089, R.color.acp_090, R.color.acp_091,
        R.color.acp_092, R.color.acp_093, R.color.acp_094, R.color.acp_095,
        R.color.acp_096, R.color.acp_097, R.color.acp_098, R.color.acp_099,
        R.color.acp_100, R.color.acp_101, R.color.acp_102, R.color.acp_103,
        R.color.acp_104, R.color.acp_105, R.color.acp_106, R.color.acp_107,
        R.color.acp_108, R.color.acp_109, R.color.acp_110, R.color.acp_111,
        R.color.acp_112, R.color.acp_113, R.color.acp_114, R.color.acp_115,
        R.color.acp_116, R.color.acp_117, R.color.acp_118, R.color.acp_119,
        R.color.acp_120, R.color.acp_121, R.color.acp_122, R.color.acp_123,
        R.color.acp_124, R.color.acp_125, R.color.acp_126, R.color.acp_127
    )

    /** Posición (0 a 127) del color de la paleta más parecido a [color]. */
    fun nearest(color: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(color, hsl)   // tono 0..360, saturación 0..1, luminosidad 0..1
        if (hsl[1] < 0.12f) {
            var bi = 0
            var bd = Float.MAX_VALUE
            for (i in 0 until 8) {
                val d = abs(hsl[2] - grayMid(i))
                if (d < bd) { bd = d; bi = i }
            }
            return HUES * TONES + bi
        }
        var best = 0
        var bd = Float.MAX_VALUE
        for (p in 0 until HUES * TONES) {
            val t = p / HUES
            var dh = abs(hsl[0] - (p % HUES) * 15f)
            if (dh > 180f) dh = 360f - dh
            val dh2 = dh / 30f
            val ds = (hsl[1] - toneS[t]) / 0.25f
            val dl = (hsl[2] - toneL[t]) / 0.15f
            val d = dh2 * dh2 + ds * ds + dl * dl
            if (d < bd) { bd = d; best = p }
        }
        return best
    }

    /** Color dominante de la imagen de fondo (los colores vivos pesan más), o null si no hay imagen o es casi gris. */
    fun fromBackground(c: Context): Int? {
        return try {
            val f = File(File(c.filesDir, "bg"), "bg.jpg")
            if (!f.isFile) return null
            val o = BitmapFactory.Options()
            o.inSampleSize = 4
            val big = BitmapFactory.decodeFile(f.absolutePath, o) ?: return null
            val s = android.graphics.Bitmap.createScaledBitmap(big, 24, 24, true)
            var r = 0.0; var g = 0.0; var b = 0.0; var wSum = 0.0
            val hsv = FloatArray(3)
            for (y in 0 until 24) for (x in 0 until 24) {
                val p = s.getPixel(x, y)
                Color.colorToHSV(p, hsv)
                val w = (hsv[1] * hsv[2]).toDouble()
                r += Color.red(p) * w
                g += Color.green(p) * w
                b += Color.blue(p) * w
                wSum += w
            }
            if (wSum < 24 * 24 * 0.05) null
            else Color.rgb((r / wSum).toInt(), (g / wSum).toInt(), (b / wSum).toInt())
        } catch (e: Exception) { null }
    }
}
