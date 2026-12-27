package com.castv.app

import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.widget.Toast
import androidx.work.*
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decodifica la canción, la separa por trozos y guarda dos WAV. */
class SeparaWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    companion object {
        fun pedir(c: Context, uri: String, nombre: String) {
            val datos = Data.Builder().putString("uri", uri).putString("nombre", nombre).build()
            val w = OneTimeWorkRequest.Builder(SeparaWorker::class.java).setInputData(datos).build()
            WorkManager.getInstance(c).enqueueUniqueWork("separa", ExistingWorkPolicy.KEEP, w)
            CastvToast.makeText(c, "Separando: mira el aviso. Si ya había una en marcha, espera a que acabe.", Toast.LENGTH_LONG).show()
        }
    }

    private class Salida(val flujo: OutputStream, val listo: () -> Unit, val borrar: () -> Unit)

    override fun doWork(): Result {
        val aviso = WorkPrimerPlano(this, 7370, "castv_separa", "Separar voz", "Separando voz y música", true)
        val pcm = File(applicationContext.cacheDir, "separa.pcm")
        val salidas = ArrayList<Salida>()
        var bien = false
        try {
            aviso.avance("Preparando (el modelo se baja una vez, 30 MB)", -1)
            SeparaModelo.bajar(applicationContext) { aviso.avance("Bajando el modelo", it) }
            val hz = decodificar(Uri.parse(inputData.getString("uri")), pcm)
            val origen = pcm.length() / 4
            val total = (origen * 44100L / hz).toInt()
            require(total > 0) { "La canción no tiene audio" }
            val nombre = (inputData.getString("nombre") ?: "canción").substringBeforeLast('.')
            salidas.add(crear("$nombre (voz).wav", total))
            salidas.add(crear("$nombre (música).wav", total))
            SeparaMotor(SeparaModelo.archivo(applicationContext)).use { motor ->
                RandomAccessFile(pcm, "r").use { f ->
                    val plan = motor.plan
                    val veces = plan.veces(total)
                    for (k in 0 until veces) {
                        if (isStopped) return Result.failure()
                        aviso.avance("Trozo ${k + 1} de $veces", k * 100 / veces)
                        val (izq, der) = trozo(f, plan.desde(k), plan.trozo, hz, origen, total)
                        val (vi, vd) = motor.voz(izq, der)
                        val n = minOf(plan.util, total - k * plan.util)
                        val voz = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                        val musica = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in plan.margen until plan.margen + n) {
                            voz.putShort(corto(vi[i])).putShort(corto(vd[i]))
                            musica.putShort(corto(izq[i] - vi[i])).putShort(corto(der[i] - vd[i]))
                        }
                        salidas[0].flujo.write(voz.array())
                        salidas[1].flujo.write(musica.array())
                    }
                }
            }
            salidas.forEach { it.flujo.close(); it.listo() }
            bien = true
            decir("Listo: voz y música guardadas en CASTV/Separadas")
            return Result.success()
        } catch (e: Throwable) {
            DebugLog.add("SEPARA: " + e.javaClass.simpleName + " " + e.message)
            decir("No se pudo separar: " + (e.message ?: e.javaClass.simpleName))
            return Result.failure()
        } finally {
            if (!bien) salidas.forEach { runCatching { it.flujo.close() }; runCatching { it.borrar() } }
            pcm.delete()
            aviso.terminar()
        }
    }

    private fun decir(m: String) {
        Handler(Looper.getMainLooper()).post { CastvToast.makeText(applicationContext, m, Toast.LENGTH_LONG).show() }
    }

    private fun corto(x: Float) = (x * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()

    private fun trozo(f: RandomAccessFile, desde: Int, largo: Int, hz: Int, origen: Long, total: Int): Pair<FloatArray, FloatArray> {
        val paso = hz / 44100.0
        val primero = (maxOf(desde, 0) * paso).toLong().coerceAtMost(origen)
        val bytes = ByteArray((minOf((largo * paso).toLong() + 4, origen - primero) * 4).toInt())
        f.seek(primero * 4)
        f.readFully(bytes)
        val s = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val cuadros = s.limit() / 2
        fun canal(c: Int) = FloatArray(largo) {
            val p = desde + it
            if (p < 0 || p >= total || cuadros == 0) 0f else {
                val x = p * paso - primero
                val a = x.toInt().coerceIn(0, cuadros - 1)
                val b = minOf(a + 1, cuadros - 1)
                val t = (x - a).toFloat()
                (s.get(a * 2 + c) * (1 - t) + s.get(b * 2 + c) * t) / 32768f
            }
        }
        return canal(0) to canal(1)
    }

    /** Deja en destino PCM de 16 bits estéreo y devuelve su frecuencia. */
    private fun decodificar(uri: Uri, destino: File): Int {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(applicationContext, uri, null)
            val pista = (0 until ex.trackCount).first {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val formato = ex.getTrackFormat(pista)
            ex.selectTrack(pista)
            val dec = MediaCodec.createDecoderByType(formato.getString(MediaFormat.KEY_MIME)!!)
            codec = dec
            dec.configure(formato, null, null, 0)
            dec.start()
            var hz = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var canales = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var decimal = false
            val info = MediaCodec.BufferInfo()
            var finEntrada = false
            BufferedOutputStream(FileOutputStream(destino)).use { sale ->
                while (!isStopped) {
                    if (!finEntrada) {
                        val i = dec.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val n = ex.readSampleData(dec.getInputBuffer(i)!!, 0)
                            finEntrada = n < 0
                            dec.queueInputBuffer(i, 0, maxOf(n, 0), maxOf(ex.sampleTime, 0L),
                                if (finEntrada) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                            if (!finEntrada) ex.advance()
                        }
                    }
                    val o = dec.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat
                        hz = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        canales = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        decimal = Build.VERSION.SDK_INT >= 24 && f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val b = dec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        b.position(info.offset)
                        b.limit(info.offset + info.size)
                        val ancho = if (decimal) 4 else 2
                        val n = info.size / (ancho * canales)
                        val out = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                        for (q in 0 until n) for (c in 0..1) {
                            val p = info.offset + (q * canales + minOf(c, canales - 1)) * ancho
                            out.putShort(if (decimal) corto(b.getFloat(p)) else b.getShort(p))
                        }
                        sale.write(out.array())
                        dec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            return hz
        } finally {
            runCatching { codec?.release() }
            ex.release()
        }
    }

    private fun crear(nombre: String, muestras: Int): Salida {
        val limpio = nombre.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val salida = if (Build.VERSION.SDK_INT >= 29) {
            val r = applicationContext.contentResolver
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, limpio)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/x-wav")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/CASTV/Separadas")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val u = r.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v)!!
            Salida(r.openOutputStream(u)!!, {
                r.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }, { r.delete(u, null, null) })
        } else {
            val f = File(applicationContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC), limpio)
            Salida(FileOutputStream(f), {}, { f.delete() })
        }
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + muestras * 4).put("WAVEfmt ".toByteArray())
        h.putInt(16).putShort(1).putShort(2).putInt(44100).putInt(176400).putShort(4).putShort(16)
        h.put("data".toByteArray()).putInt(muestras * 4)
        salida.flujo.write(h.array())
        return salida
    }
}
