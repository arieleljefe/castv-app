package com.castv.app

import android.app.Activity
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.appcompat.app.AlertDialog

/** [SEMAFORO-1] El aviso en pantalla. «No avisar en esta TV» recuerda ese motivo solo para la TV elegida (por su IP). */
internal object SemaforoAviso {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv_semaforo", Context.MODE_PRIVATE)

    /** Revisa [url] (fuera del hilo principal). Null = enviar sin preguntar. */
    fun revisar(ctx: Context, url: String): Semaforo.Aviso? {
        return filtrar(ctx, Semaforo.revisar(url) { c, u -> NavHeaders.apply(c, u) })
    }

    /** [SEMAFORO-2] Lo mismo para un video del teléfono (fuera del hilo principal). Si no se puede leer, no avisa. */
    fun revisarLocal(ctx: Context, uri: Uri): Semaforo.Aviso? {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(ctx, uri, null)
            val pistas = (0 until ex.trackCount).mapNotNull { i ->
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: return@mapNotNull null
                val w = if (f.containsKey(MediaFormat.KEY_WIDTH)) f.getInteger(MediaFormat.KEY_WIDTH) else 0
                val h = if (f.containsKey(MediaFormat.KEY_HEIGHT)) f.getInteger(MediaFormat.KEY_HEIGHT) else 0
                val csd = f.getByteBuffer("csd-0")?.let { b -> ByteArray(b.remaining()).also { b.duplicate().get(it) } }
                Semaforo.pistaDe(mime, w, h, csd)
            }
            filtrar(ctx, Semaforo.juzgar(pistas))
        } catch (e: Exception) {
            DebugLog.err("SEMAFORO", e)
            null
        } finally {
            try { ex.release() } catch (_: Exception) {}
        }
    }

    private fun filtrar(ctx: Context, aviso: Semaforo.Aviso?): Semaforo.Aviso? {
        val a = aviso ?: return null
        DebugLog.add("SEMAFORO: " + a.clave)
        return if (prefs(ctx).getBoolean("${TvController.tvIp}|${a.clave}", false)) null else a
    }

    /** Llamar en el hilo principal. [enviar] corre si la persona decide mandarlo igual. */
    fun mostrar(act: Activity, a: Semaforo.Aviso, enviar: () -> Unit) {
        AlertDialog.Builder(act)
            .setTitle("🟡 Puede que tu TV no lo reproduzca")
            .setMessage(a.texto)
            .setPositiveButton("Enviar igual") { _, _ -> enviar() }
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("No avisar en esta TV") { _, _ ->
                prefs(act).edit().putBoolean("${TvController.tvIp}|${a.clave}", true).apply()
                enviar()
            }
            .show()
    }
}
