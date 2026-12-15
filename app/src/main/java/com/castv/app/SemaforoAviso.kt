package com.castv.app

import android.app.Activity
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.widget.CheckBox
import android.widget.FrameLayout
import androidx.appcompat.app.AlertDialog

/** [SEMAFORO-1] El aviso en pantalla. «No avisar en esta TV» recuerda ese motivo solo para la TV elegida (por su IP). */
internal object SemaforoAviso {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("castv_semaforo", Context.MODE_PRIVATE)

    /** Revisa [url] (fuera del hilo principal). Null = enviar sin preguntar. */
    fun revisar(ctx: Context, url: String): Semaforo.Aviso? {
        return filtrar(ctx, Semaforo.revisar(url) { c, u -> NavHeaders.apply(c, u) })
    }

    /** [DESCARGA-30] Igual que [revisar] pero con las cabeceras de la página dada, sin cambiar las de una TV que esté sonando. */
    fun revisarPara(ctx: Context, url: String, pageUrl: String?, ua: String?): Semaforo.Aviso? {
        return filtrar(ctx, Semaforo.revisar(url) { c, u -> NavHeaders.applyFor(c, u, url, pageUrl, ua) })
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
                // [ROKU-RECEPTOR-3] fotogramas por segundo, si el archivo los declara (puede venir entero o decimal)
                val fps = if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    try { f.getInteger(MediaFormat.KEY_FRAME_RATE) } catch (e: Exception) {
                        try { Math.round(f.getFloat(MediaFormat.KEY_FRAME_RATE)) } catch (e2: Exception) { 0 }
                    }
                } else 0
                Semaforo.pistaDe(mime, w, h, csd, fps)
            }
            filtrar(ctx, Semaforo.juzgar(pistas))
        } catch (e: Exception) {
            DebugLog.err("SEMAFORO", e)
            null
        } finally {
            try { ex.release() } catch (_: Exception) {}
        }
    }

    internal fun filtrar(ctx: Context, aviso: Semaforo.Aviso?): Semaforo.Aviso? {   // [TV-UNIVERSAL-1b] también lo usan los avisos por capacidades y por contenedor
        val a = aviso ?: return null
        DebugLog.add("SEMAFORO: " + a.clave)
        return if (prefs(ctx).getBoolean("${TvController.tvIp}|${a.clave}", false)) null else a
    }

    /** Llamar en el hilo principal. [enviar] corre si la persona decide mandarlo igual. [convertir] (solo videos del
     *  teléfono) añade «Convertir y enviar»; como un diálogo admite tres botones, «no avisar» pasa a ser una casilla. */
    fun mostrar(act: Activity, a: Semaforo.Aviso, convertir: (() -> Unit)? = null, enviar: () -> Unit) {
        fun callar() = prefs(act).edit().putBoolean("${TvController.tvIp}|${a.clave}", true).apply()
        val d = AlertDialog.Builder(act)
            .setTitle("🟡 Puede que tu TV no lo reproduzca")
            .setMessage(a.texto)
            .setNegativeButton("Cancelar", null)
        if (convertir == null) {
            d.setPositiveButton("Enviar igual") { _, _ -> enviar() }
                .setNeutralButton("No avisar en esta TV") { _, _ -> callar(); enviar() }
        } else {
            val noAvisar = CheckBox(act)
            noAvisar.text = "Si lo envío igual, no volver a avisar en esta TV"
            val margen = (20 * act.resources.displayMetrics.density).toInt()
            val box = FrameLayout(act)
            box.setPadding(margen, 0, margen, 0)
            box.addView(noAvisar)
            d.setView(box)
                .setPositiveButton("Convertir y enviar") { _, _ -> convertir() }
                .setNeutralButton("Enviar igual") { _, _ -> if (noAvisar.isChecked) callar(); enviar() }
        }
        d.show()
    }
}
