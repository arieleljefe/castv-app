package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationCompat
import java.io.File

/** [AVISOS-46] Avisos locales, apagados por defecto (en `castv`: entran en el respaldo). «Grabación terminada» ya existía. */
object LocalNotices {
    private const val K_TV = "notice_tv"
    private const val K_BACKUP = "notice_backup"
    private const val CHANNEL = "castv_notices"
    private const val MIN_LOST_MS = 60_000L   // un corte corto del Wi-Fi no avisa

    private var seen = false
    private var lostAt = 0L

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)

    /** Se llama cada segundo desde el monitor. [visible] = la app está en pantalla (ya lo dice ella). */
    @Synchronized
    fun tvState(c: Context, online: Boolean, visible: Boolean) {
        val now = System.currentTimeMillis()
        if (!online) {
            if (seen && lostAt == 0L) lostAt = now
            return
        }
        val back = lostAt != 0L && now - lostAt >= MIN_LOST_MS
        seen = true
        lostAt = 0L
        if (back && !visible && sp(c).getBoolean(K_TV, false))
            show(c, 4601, "La TV volvió a la red", TvController.tvName.ifEmpty { "Lista para enviar" })
    }

    /** Nombre de la copia automática más nueva, o null. */
    fun newestCopy(c: Context): String? = File(c.filesDir, "autobackup").list()?.maxOrNull()

    fun backupDone(c: Context, before: String?) {
        val now = newestCopy(c) ?: return
        if (now != before && sp(c).getBoolean(K_BACKUP, false))
            show(c, 4602, "Respaldo hecho", "Copia automática guardada")
    }

    private fun show(c: Context, id: Int, title: String, text: String) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Avisos de CASTV", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(c, id, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(id, NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
        } catch (e: Exception) { DebugLog.err("AVISOS", e) }
    }

    fun summary(c: Context): String {
        val on = listOfNotNull("TV de vuelta".takeIf { sp(c).getBoolean(K_TV, false) },
            "respaldo hecho".takeIf { sp(c).getBoolean(K_BACKUP, false) })
        return if (on.isEmpty()) "Apagados" else on.joinToString(" · ")
    }

    fun dialog(c: Context, onChange: () -> Unit) {
        val keys = arrayOf(K_TV, K_BACKUP)
        val checked = BooleanArray(keys.size) { sp(c).getBoolean(keys[it], false) }
        AlertDialog.Builder(c)
            .setTitle("Avisos locales")
            .setMultiChoiceItems(arrayOf("La TV volvió a la red", "Respaldo automático hecho"), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Guardar") { _, _ ->
                val e = sp(c).edit()
                for (i in keys.indices) e.putBoolean(keys[i], checked[i])
                e.apply()
                onChange()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
