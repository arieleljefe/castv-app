package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import java.io.ByteArrayOutputStream

/**
 * [FOTOS-TV-1a] Más › «Fotos a la TV»: se eligen fotos con el selector del sistema y se mandan a la TV una a una por DLNA.
 * Cada foto se reduce (lado largo máx. 1920), se gira según EXIF y se pasa a JPEG en memoria; MediaServer la sirve en
 * /foto/<n>.jpg (ver `serveFoto`) y `TvController.setUriAndPlay` la manda como imagen. El número <n> cambia con cada foto
 * para que la TV no reutilice la anterior. La TV elegida ya está en NetGuard (R15): `TvController.tvIp` se anota solo.
 * Una sola foto en memoria a la vez. Solo hay una lista activa; elegir otra reemplaza la anterior.
 */
object FotosTv {
    private const val MAX_SIDE = 1920
    private const val MAX_FOTOS = 200

    private val uris = ArrayList<Uri>()
    private val names = ArrayList<String>()
    @Volatile private var index = 0
    @Volatile private var seq = 0
    @Volatile private var bytes: ByteArray? = null
    @Volatile private var busy = false
    private var dialog: AlertDialog? = null
    private val ui = Handler(Looper.getMainLooper())

    /** Los bytes de la foto que se acaba de mandar (solo vale el número actual; otro número = ya no existe). */
    fun bytesFor(n: Int): ByteArray? = if (n == seq) bytes else null

    fun start(act: androidx.appcompat.app.AppCompatActivity, picked: List<Uri>) {
        if (picked.isEmpty()) return
        uris.clear()
        names.clear()
        for (u in picked.take(MAX_FOTOS)) {
            uris.add(u)
            names.add(nameOf(act, u))
        }
        if (picked.size > MAX_FOTOS) Toast.makeText(act, "Máximo $MAX_FOTOS fotos a la vez", Toast.LENGTH_SHORT).show()
        index = 0
        showPanel(act)
        sendCurrent(act.applicationContext)
    }

    private fun nameOf(ctx: Context, u: Uri): String {
        var nm = "foto"
        try {
            ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) nm = c.getString(0) ?: "foto"
            }
        } catch (e: Exception) { }
        return nm
    }

    private fun showPanel(act: androidx.appcompat.app.AppCompatActivity) {
        try { dialog?.dismiss() } catch (e: Exception) { }
        val dlg = AlertDialog.Builder(act)
            .setTitle("Fotos a la TV")
            .setMessage(label())
            .setCancelable(false)
            .setNeutralButton("◀ Anterior", null)
            .setPositiveButton("Siguiente ▶", null)
            .setNegativeButton("Terminar", null)
            .create()
        dlg.show()
        dialog = dlg
        val app = act.applicationContext
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { go(app, -1) }
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { go(app, 1) }
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            try { dlg.dismiss() } catch (e: Exception) { }
            dialog = null
            finish()
        }
    }

    private fun label(): String =
        "Foto ${index + 1} de ${uris.size}\n" + (names.getOrNull(index) ?: "")

    private fun go(app: Context, delta: Int) {
        if (uris.isEmpty() || busy) return
        index = ((index + delta) % uris.size + uris.size) % uris.size
        dialog?.setMessage(label())
        sendCurrent(app)
    }

    /** Termina: la TV deja de mostrar la foto y se suelta la memoria. */
    private fun finish() {
        uris.clear()
        names.clear()
        bytes = null
        Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true }.start()
    }

    private fun say(app: Context, msg: String) {
        ui.post { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
    }

    private fun sendCurrent(app: Context) {
        if (busy || uris.isEmpty()) return
        val i = index
        val u = uris[i]
        val title = names.getOrNull(i) ?: "foto"
        busy = true
        Thread {
            try {
                val tv = TvController.tvIp
                val phoneIp = if (tv != null) CastvNet.localIpAddress(tv) else null
                when {
                    tv == null -> say(app, "⚠️ No hay TV elegida: Más › Elegir TV")
                    phoneIp == null -> say(app, "⚠️ No se pudo determinar la red. Conéctate al mismo Wi-Fi que el TV.")
                    ServerState.error != null -> say(app, "⚠️ Sin puerto libre (8000-8010): el TV no podrá leer la foto")
                    else -> {
                        val data = prepare(app, u)
                        if (data == null) {
                            say(app, "No se pudo leer esa foto")
                        } else {
                            val n = seq + 1
                            bytes = data
                            seq = n
                            DebugLog.add("FOTOS-TV: foto ${i + 1} de ${uris.size} «$title» ${data.size / 1024} KB")
                            val ok = TvController.setUriAndPlay(TvSend.fotoUrl(phoneIp, n), title, "image/jpeg", false)
                            if (!ok) say(app, "❌ La TV no aceptó la foto. ¿Está encendida? Revisa el /log")
                        }
                    }
                }
            } catch (e: Exception) {
                DebugLog.err("FOTOS-TV enviar", e)
                say(app, "❌ No se pudo enviar la foto")
            } finally {
                busy = false
            }
        }.apply { isDaemon = true }.start()
    }

    /** Foto → JPEG de lado largo máx. 1920, ya girada. Fondo blanco si la imagen tiene transparencia. */
    private fun prepare(ctx: Context, u: Uri): ByteArray? {
        val cr = ctx.contentResolver
        val bo = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bo) }
        if (bo.outWidth <= 0 || bo.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bo.outWidth, bo.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp: Bitmap = cr.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val deg = rotation(ctx, u)
        val longSide = maxOf(bmp.width, bmp.height)
        val m = Matrix()
        if (longSide > MAX_SIDE) {
            val k = MAX_SIDE.toFloat() / longSide
            m.postScale(k, k)
        }
        if (deg != 0) m.postRotate(deg.toFloat())
        if (!m.isIdentity) {
            val nb = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (nb !== bmp) { bmp.recycle(); bmp = nb }
        }
        if (bmp.hasAlpha()) {
            val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val cv = Canvas(flat)
            cv.drawColor(android.graphics.Color.WHITE)
            cv.drawBitmap(bmp, 0f, 0f, null)
            bmp.recycle()
            bmp = flat
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun rotation(ctx: Context, u: Uri): Int {
        if (Build.VERSION.SDK_INT < 24) return 0   // la lectura de EXIF desde un flujo pide Android 7; antes la foto sale sin girar
        return try {
            ctx.contentResolver.openInputStream(u)?.use { s ->
                when (android.media.ExifInterface(s).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90
                    3 -> 180
                    8 -> 270
                    else -> 0
                }
            } ?: 0
        } catch (e: Exception) { 0 }
    }
}
