package com.castv.app

import android.content.Context
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * [CAMARAS-ALERTA-2b] Detector de personas y vehículos que corre en el teléfono (sin nube).
 * Modelo COCO SSD MobileNet v1 cuantizado (assets/deteccion/detect.tflite): entrada 300×300 RGB de 8 bits;
 * salidas: cajas, clases, puntajes y cuántas hay (hasta 10). Se usa solo cuando ya hubo movimiento.
 * Un solo hilo a la vez; [cerrar] es seguro aunque otro hilo esté buscando.
 */
class DetectorObjetos(ctx: Context) {
    private val interprete: Interpreter
    private val entrada = ByteBuffer.allocateDirect(LADO * LADO * 3).order(ByteOrder.nativeOrder())
    private val cajas = Array(1) { Array(MAX) { FloatArray(4) } }
    private val clases = Array(1) { FloatArray(MAX) }
    private val puntos = Array(1) { FloatArray(MAX) }
    private val cuenta = FloatArray(1)
    private var cerrado = false
    /** [ZONA-DIBUJO-1] Cajas [ymin, xmin, ymax, xmax] de lo que contó en la última búsqueda. */
    @Volatile var ultimasCajas: List<FloatArray> = emptyList()
        private set

    init {
        val bytes = ctx.assets.open(MODELO).use { it.readBytes() }
        val modelo = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder())
        modelo.put(bytes)
        modelo.rewind()
        val interp = Interpreter(modelo, Interpreter.Options().setNumThreads(2))
        if (interp.inputTensorCount != 1 || interp.getInputTensor(0).dataType() != DataType.UINT8 || interp.outputTensorCount != 4) {
            interp.close()
            throw IllegalStateException("modelo distinto del esperado")
        }
        interprete = interp
    }

    /**
     * Mira un cuadro RGBA ([buf] con su [rowStride] y [pixelStride], de [ancho] × [alto]) reducido a 300×300.
     * Devuelve la clase (0 = persona, 2 = coche…) de lo más seguro que sea persona o vehículo y esté en la [zona],
     * o -1 si no hay nada. Lanza una excepción si el modelo falla (quien llama decide qué hacer).
     */
    @Synchronized
    fun buscar(buf: ByteBuffer, rowStride: Int, pixelStride: Int, ancho: Int, alto: Int, zona: Int, cols: Int, filas: Int): Int {
        ultimasCajas = emptyList()
        if (cerrado) return -1
        var k = 0
        for (y in 0 until LADO) {
            val fila = (y * alto / LADO) * rowStride
            for (x in 0 until LADO) {
                val p = fila + (x * ancho / LADO) * pixelStride
                entrada.put(k, buf.get(p))
                entrada.put(k + 1, buf.get(p + 1))
                entrada.put(k + 2, buf.get(p + 2))
                k += 3
            }
        }
        entrada.rewind()
        val salidas = HashMap<Int, Any>()
        salidas[0] = cajas
        salidas[1] = clases
        salidas[2] = puntos
        salidas[3] = cuenta
        interprete.runForMultipleInputsOutputs(arrayOf<Any>(entrada), salidas)
        val n = cuenta[0].toInt().coerceIn(0, MAX)
        ultimasCajas = AlertaReglas.blancos(clases[0], puntos[0], cajas[0], n, MINIMO, zona, cols, filas).map { cajas[0][it].copyOf() }
        return AlertaReglas.mejorBlanco(clases[0], puntos[0], cajas[0], n, MINIMO, zona, cols, filas)
    }

    @Synchronized
    fun cerrar() {
        if (cerrado) return
        cerrado = true
        try { interprete.close() } catch (e: Throwable) { DebugLog.add("CAMARA-ALERTA detector cerrar: " + e.javaClass.simpleName) }
    }

    companion object {
        private const val MODELO = "deteccion/detect.tflite"
        private const val LADO = 300
        private const val MAX = 10
        private const val MINIMO = 0.5f
    }
}
