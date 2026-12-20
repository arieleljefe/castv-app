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
    private const val K_NEW = "notice_newdev"   // [AVISO-NUEVO-1]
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

    /** [VIGILANTE-RED-1] ¿Está encendido el aviso de equipo nuevo? */
    fun avisoNuevoActivo(c: Context): Boolean = sp(c).getBoolean(K_NEW, false)

    /** [AVISO-NUEVO-1] Clave de un equipo: su UDN si lo publica; si no, su IP. */
    private fun devKey(d: NetScan.Device): String = d.udn.ifEmpty { d.ip }

    private fun limpio(s: String): String = s.replace("&quot;", "\"").replace("&amp;", "&")

    /**
     * [AVISO-NUEVO-1] Al terminar un barrido: compara con lo ya visto en ESA red. El primer barrido de cada red solo toma la base
     * (no avisa de los que ya estaban); la base crece en cada barrido aunque el aviso esté apagado, y lo que se va y vuelve no
     * cuenta como nuevo. Apagado por defecto.
     */
    fun redBarrido(c: Context, res: NetScan.Result) {
        val p = c.applicationContext.getSharedPreferences("castv_netscan", Context.MODE_PRIVATE)
        val k = "base_" + res.prefix
        val habia = p.contains(k)
        val base = (p.getString(k, "") ?: "").split('\n').filter { it.isNotEmpty() }.toMutableSet()
        val vistos = res.devices.filter { !it.isPhone }
        val nuevos = if (habia) vistos.filter { devKey(it) !in base } else emptyList()
        base.addAll(vistos.map { devKey(it) })
        p.edit().putString(k, base.joinToString("\n")).apply()
        if (nuevos.isEmpty() || !sp(c).getBoolean(K_NEW, false)) return
        val texto = if (nuevos.size == 1) limpio(nuevos[0].name.ifEmpty { nuevos[0].type }) + " · " + nuevos[0].ip
            else nuevos.size.toString() + " equipos nuevos: " + nuevos.take(3).joinToString(", ") { limpio(it.name.ifEmpty { it.ip }) } +
                (if (nuevos.size > 3) " y " + (nuevos.size - 3) + " más" else "")
        show(c, 4603, "Equipo nuevo en tu red", texto)
    }

    /** [INVENTARIO-RED-2] La vuelta reemplaza a la caída. */
    fun internet(c: Context, title: String, text: String) = show(c, 4604, title, text)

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
            "respaldo hecho".takeIf { sp(c).getBoolean(K_BACKUP, false) },
            "equipo nuevo".takeIf { sp(c).getBoolean(K_NEW, false) })
        return if (on.isEmpty()) "Apagados" else on.joinToString(" · ")
    }

    fun dialog(c: Context, onChange: () -> Unit) {
        val keys = arrayOf(K_TV, K_BACKUP, K_NEW)
        val checked = BooleanArray(keys.size) { sp(c).getBoolean(keys[it], false) }
        AlertDialog.Builder(c)
            .setTitle("Avisos locales")
            .setMultiChoiceItems(arrayOf("La TV volvió a la red", "Respaldo automático hecho", "Equipo nuevo en la red (al barrer o con el vigilante)"), checked) { _, i, on -> checked[i] = on }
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
