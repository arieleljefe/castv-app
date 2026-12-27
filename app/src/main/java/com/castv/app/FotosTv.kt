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
 * [AMBIENTE-2] El modo ambiente sigue con el teléfono bloqueado: la CPU y la Wi-Fi ya las sujeta [CastvService]. Deja un aviso
 * con «Apagar» y se apaga solo con poca batería sin cargar.
 * Una sola foto en memoria a la vez. Solo hay una lista activa; elegir otra reemplaza la anterior.
 * [MEJORA-FOTO-1] El botón «✨ Mejorar foto» del panel (No, Suave, Media) pasa cada foto por [ImagenMejora] antes de recodificarla.
 * [AMBIENTE-1] El botón «🕰 Modo ambiente» cambia de foto cada minuto (justo al cambiar el minuto) y le pone la hora, la fecha y lo próximo de tus favoritos ([Ambiente]).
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
    private var appCtx: Context? = null
    private val intervals = intArrayOf(0, 3, 5, 10)   // [FOTOS-TV-1b] segundos; 0 = a mano
    private var autoIdx = 0
    private var autoBtn: android.widget.Button? = null
    @Volatile private var ambiente = false   // [AMBIENTE-1] solo vale con el panel abierto; Terminar o elegir otras fotos lo apaga
    private var ambBtn: android.widget.Button? = null
    private const val CANAL = "castv_ambiente"
    private const val ID_AVISO = 7140
    private const val APAGAR = "com.castv.app.AMBIENTE_APAGAR"
    private const val BATERIA_MINIMA = 15
    private var receptor: android.content.BroadcastReceiver? = null
    private val tick = Runnable { autoTick() }
    private val lock = Any()
    private var nextIdx = -1                 // [FOTOS-TV-1c] foto ya preparada de antemano (la siguiente)
    private var nextBytes: ByteArray? = null
    private val ui = Handler(Looper.getMainLooper())

    /** Los bytes de la foto que se acaba de mandar (solo vale el número actual; otro número = ya no existe). */
    fun bytesFor(n: Int): ByteArray? = if (n == seq) bytes else null

    /** [PANEL-TV-1] ¿Hay una presentación de «Fotos a la TV» en marcha? (el panel de la casa no la pisa). */
    fun enMarcha(): Boolean = dialog != null

    /**
     * [PANEL-TV-1] Manda a la TV elegida una imagen ya hecha (JPEG), por el mismo camino que una foto: `/foto/<n>.jpg` y `setUriAndPlay`.
     * Se llama desde un hilo, nunca desde el principal. Devuelve el motivo si falla o `null` si la TV la aceptó. Solo hay una imagen en memoria.
     */
    @Synchronized fun mandarJpeg(data: ByteArray, titulo: String): String? {
        if (dialog != null) return "«Fotos a la TV» está en marcha"
        val tv = TvController.tvIp ?: return "No hay TV elegida (Más › Elegir TV)"
        val phoneIp = CastvNet.localIpAddress(tv) ?: return "No se pudo determinar la red: conéctate al mismo Wi-Fi que la TV"
        if (ServerState.error != null) return "Sin puerto libre (8000-8010): la TV no podrá leer la imagen"
        val n = seq + 1
        bytes = data
        seq = n
        val ok = TvController.setUriAndPlay(TvSend.fotoUrl(phoneIp, n), titulo, "image/jpeg", false)
        return if (ok) null else "La TV no aceptó la imagen. ¿Está encendida?"
    }

    /** [PANEL-TV-1] Suelta la imagen que se mandó con [mandarJpeg] (no se guarda en el teléfono). */
    fun soltarJpeg() { if (dialog == null) bytes = null }

    fun start(act: androidx.appcompat.app.AppCompatActivity, picked: List<Uri>) {
        if (picked.isEmpty()) return
        uris.clear()
        names.clear()
        for (u in picked.take(MAX_FOTOS)) {
            uris.add(u)
            names.add(nameOf(act, u))
        }
        if (picked.size > MAX_FOTOS) CastvToast.makeText(act, "Máximo $MAX_FOTOS fotos a la vez", Toast.LENGTH_SHORT).show()
        index = 0
        autoIdx = 0
        ambiente = false   // [AMBIENTE-1]
        quitarAviso(act.applicationContext)   // [AMBIENTE-2]
        synchronized(lock) { nextIdx = -1; nextBytes = null }
        appCtx = act.applicationContext
        DebugLog.add("FOTOS-TV: cada foto se recodifica a JPEG nuevo, sin ubicación ni metadatos")   // [PRIVACIDAD-FOTOS-1]
        showPanel(act)
        sendCurrent(act.applicationContext)
        schedule()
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
        val dlg = HojaAlerta(act)
            .setTitle("Fotos a la TV")
            .setMessage(label())
            .setCancelable(false)
            .setView(autoView(act))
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
            autoBtn = null
            ambBtn = null
            finish()
        }
    }

    /** [FOTOS-TV-1b] Botón de la presentación automática: a mano, cada 3, 5 o 10 s. */
    private fun autoView(act: android.app.Activity): android.view.View {
        val box = android.widget.LinearLayout(act).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val p = (16 * act.resources.displayMetrics.density).toInt()
            setPadding(p, 0, p, 0)
        }
        val b = android.widget.Button(act)
        b.setOnClickListener {
            if (ambiente) { appCtx?.let { say(it, "En modo ambiente la foto cambia cada minuto; apágalo para elegir otro ritmo") }; return@setOnClickListener }   // [AMBIENTE-1]
            // [INTERFAZ-1c] se elige en un panel encima de este
            val names = Array(intervals.size) { if (intervals[it] == 0) "A mano" else "Cada ${intervals[it]} s" }
            Hojas.choice(act, "Presentación", names, autoIdx) { i ->
                autoIdx = i
                schedule()
                refreshAuto()
            }
        }
        autoBtn = b
        refreshAuto()
        box.addView(b)
        // [MEJORA-FOTO-1] mejora clásica (contraste, color y nitidez) de cada foto antes de mandarla; de fábrica No
        val m = android.widget.Button(act)
        m.setOnClickListener {
            Hojas.choice(act, "Mejorar foto al enviar", ImagenMejora.NOMBRES, ImagenMejora.nivel(act)) { i ->
                ImagenMejora.guardar(act, i)
                synchronized(lock) { nextIdx = -1; nextBytes = null }   // la foto preparada de antemano llevaba la mejora anterior
                refreshMejora(act, m)
                appCtx?.let { sendCurrent(it) }   // se ve el efecto en la TV de una vez
            }
        }
        refreshMejora(act, m)
        box.addView(m)
        // [AMBIENTE-1] hora y próximos programas sobre cada foto, una por minuto
        val a = android.widget.Button(act)
        a.setOnClickListener { alternarAmbiente(a) }
        ambBtn = a
        refreshAmbiente()
        box.addView(a)
        return box
    }

    private fun refreshMejora(ctx: Context, b: android.widget.Button) {
        val n = ImagenMejora.nivel(ctx)
        b.text = if (n == 0) "✨ Mejorar foto: No" else "✨ Mejorar foto: " + ImagenMejora.NOMBRES[n] + " (tocar para cambiar)"
    }

    /** [AMBIENTE-1] Enciende o apaga el modo ambiente: foto cada minuto con reloj. [AMBIENTE-2] La pantalla puede apagarse. */
    private fun alternarAmbiente(b: android.widget.Button) {
        ambiente = !ambiente
        appCtx?.let { if (ambiente) ponerAviso(it) else quitarAviso(it) }   // [AMBIENTE-2]
        DebugLog.add("AMBIENTE-1: " + if (ambiente) "encendido" else "apagado")
        refreshAmbiente()
        refreshAuto()
        schedule()
        appCtx?.let { sendCurrent(it) }   // se ve el efecto en la TV de una vez
    }

    /** [AMBIENTE-2] Aviso fijo mientras dura, con «Apagar»: sirve con el teléfono bloqueado o si el panel ya no está a la vista. */
    private fun ponerAviso(app: Context) {
        try {
            if (receptor == null) {
                val r = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: android.content.Intent?) { apagarAmbiente(null) }
                }
                androidx.core.content.ContextCompat.registerReceiver(app, r, android.content.IntentFilter(APAGAR),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
                receptor = r
            }
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(android.app.NotificationChannel(CANAL, "Modo ambiente", android.app.NotificationManager.IMPORTANCE_LOW))
            }
            val apagar = android.app.PendingIntent.getBroadcast(app, 0, android.content.Intent(APAGAR).setPackage(app.packageName),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            nm.notify(ID_AVISO, androidx.core.app.NotificationCompat.Builder(app, CANAL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle("CASTV · Modo ambiente")
                .setContentText("Una foto por minuto en la TV. Gasta batería y Wi-Fi.")
                .setOngoing(true)
                .addAction(0, "Apagar", apagar)
                .build())
        } catch (e: Exception) { DebugLog.err("AMBIENTE-2 aviso", e) }
    }

    private fun quitarAviso(app: Context) {
        try { (app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(ID_AVISO) } catch (e: Exception) { }
        try { receptor?.let { app.unregisterReceiver(it) } } catch (e: Exception) { }
        receptor = null
    }

    /** [AMBIENTE-2] Apaga solo el modo ambiente (la foto queda en la TV, sin reloj). [motivo] se muestra si no lo pidió Ariel. */
    private fun apagarAmbiente(motivo: String?) {
        if (!ambiente) return
        ambiente = false
        DebugLog.add("AMBIENTE-2: apagado" + (if (motivo != null) " ($motivo)" else " desde el aviso"))
        refreshAmbiente()
        refreshAuto()
        schedule()
        appCtx?.let {
            quitarAviso(it)
            if (motivo != null) say(it, "Modo ambiente apagado: $motivo")
            sendCurrent(it)
        }
    }

    private fun pocaBateria(app: Context): Boolean = try {
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
        val i = app.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val enchufado = (i?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        !enchufado && bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) in 1..BATERIA_MINIMA
    } catch (e: Exception) { false }

    private fun refreshAmbiente() {
        ambBtn?.text = if (ambiente) "🕰 Modo ambiente: Sí (tocar para apagar)" else "🕰 Modo ambiente: No"
    }

    private fun refreshAuto() {
        val sec = intervals[autoIdx]
        autoBtn?.text = if (ambiente) "⏸ Presentación: cada minuto (modo ambiente)" else if (sec == 0) "▶ Presentación: a mano" else "⏸ Presentación: cada $sec s (tocar para cambiar)"
    }

    /** Programa el siguiente cambio solo (o lo cancela si está a mano). Se vuelve a llamar tras cada foto. */
    private fun schedule() {
        ui.removeCallbacks(tick)
        if (dialog == null) return
        if (ambiente) { ui.postDelayed(tick, Ambiente.msHastaMinuto(System.currentTimeMillis())); return }   // [AMBIENTE-1] justo después del cambio de minuto
        val sec = intervals[autoIdx]
        if (sec > 0) ui.postDelayed(tick, sec * 1000L)
    }

    private fun autoTick() {
        val app = appCtx
        if (app == null || dialog == null || (intervals[autoIdx] == 0 && !ambiente) || uris.isEmpty()) return
        if (busy) { ui.postDelayed(tick, 500L); return }   // la TV aún está cargando la foto: se espera, no se acumulan envíos
        if (ambiente && pocaBateria(app)) { apagarAmbiente("poca batería"); return }   // [AMBIENTE-2]
        go(app, 1)
    }

    private fun label(): String =
        "Foto ${index + 1} de ${uris.size}\n" + (names.getOrNull(index) ?: "")

    private fun go(app: Context, delta: Int) {
        if (uris.isEmpty() || busy) return
        index = ((index + delta) % uris.size + uris.size) % uris.size
        dialog?.setMessage(label())
        sendCurrent(app)
        schedule()   // [FOTOS-TV-1b] cambiar a mano reinicia la cuenta de la presentación
    }

    /** Termina: la TV deja de mostrar la foto y se suelta la memoria. */
    private fun finish() {
        ui.removeCallbacks(tick)
        autoIdx = 0
        ambiente = false   // [AMBIENTE-1]
        appCtx?.let { quitarAviso(it) }   // [AMBIENTE-2]
        synchronized(lock) { nextIdx = -1; nextBytes = null }
        uris.clear()
        names.clear()
        bytes = null
        Thread { try { TvController.stop() } catch (e: Exception) { } }.apply { isDaemon = true }.start()
    }

    private fun say(app: Context, msg: String) {
        ui.post { CastvToast.makeText(app, msg, Toast.LENGTH_SHORT).show() }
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
                        val base = takeNext(i) ?: prepare(app, u)   // [FOTOS-TV-1c] si ya estaba preparada, sale al instante
                        val data = if (base != null && ambiente) (Ambiente.componer(app, base, System.currentTimeMillis()) ?: base) else base   // [AMBIENTE-1]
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
            preloadNext(app, i)
        }.apply { isDaemon = true }.start()
    }

    /** [FOTOS-TV-1c] La foto [i] si ya se preparó de antemano (y la suelta); si no, null. */
    private fun takeNext(i: Int): ByteArray? = synchronized(lock) {
        val b = if (nextIdx == i) nextBytes else null
        nextIdx = -1
        nextBytes = null
        b
    }

    /** [FOTOS-TV-1c] Mientras se ve una foto, prepara la siguiente (solo hacia delante; ◀ la prepara en el momento).
     *  Solo hay una de repuesto en memoria. */
    private fun preloadNext(app: Context, i: Int) {
        try {
            val n = uris.size
            if (n < 2) return
            val j = (i + 1) % n
            val u = uris.getOrNull(j) ?: return
            val data = prepare(app, u) ?: return
            synchronized(lock) {
                if (index == i) { nextIdx = j; nextBytes = data }   // si ya se cambió de foto, esta ya no sirve
            }
        } catch (e: Exception) {
            DebugLog.err("FOTOS-TV precarga", e)
        }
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
        bmp = ImagenMejora.aplicar(ctx, bmp, ImagenMejora.nivel(ctx), MAX_SIDE)   // [MEJORA-FOTO-1] No = no hace nada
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
