package com.castv.app

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.FloatBuffer

/** Saca la voz de un trozo estéreo a 44,1 kHz. La música es la mezcla menos la voz. */
class SeparaMotor(modelo: File) : AutoCloseable {
    private val dsp = SeparaDsp(nFft = 4096, hop = 1024, dimF = 2048, dimT = 256)
    val plan = SeparaPlan(dsp.trozo, 4096)
    private val env = OrtEnvironment.getEnvironment()
    private val sesion = env.createSession(
        modelo.path,
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4))
        }
    )

    fun voz(izq: FloatArray, der: FloatArray): Pair<FloatArray, FloatArray> {
        val forma = longArrayOf(1, 4, dsp.dimF.toLong(), dsp.dimT.toLong())
        val salida = OnnxTensor.createTensor(env, FloatBuffer.wrap(dsp.stft(izq, der)), forma).use { t ->
            sesion.run(mapOf(sesion.inputNames.iterator().next() to t)).use { r ->
                val b = (r.get(0) as OnnxTensor).floatBuffer
                FloatArray(b.remaining()).also { b.get(it) }
            }
        }
        return dsp.istft(salida)
    }

    override fun close() = sesion.close()
}
