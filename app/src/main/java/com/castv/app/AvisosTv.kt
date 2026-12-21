package com.castv.app

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.Executors

/**
 * [AVISOS-TV-1] Avisos del teléfono sobre el video: Roku (receptor CASTV) o TV con navegador, solo si hay algo sonando.
 * Sale «App · título de la notificación», nunca el texto. Nada se guarda ni va al /log.
 */
class AvisosTv : NotificationListenerService() {
    private val hilo = Executors.newSingleThreadExecutor()
    private var ultimo = ""
    private var cuando = 0L

    override fun onNotificationPosted(n: StatusBarNotification) {
        val pkg = n.packageName
        if (pkg == packageName || pkg !in elegidas(this) || Guest.isOn(this)) return
        val f = n.notification.flags
        val llamada = n.notification.category == Notification.CATEGORY_CALL
        if (f and Notification.FLAG_GROUP_SUMMARY != 0 || (!llamada && f and Notification.FLAG_ONGOING_EVENT != 0)) return
        val titulo = n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val texto = (nombre(this, pkg) + if (titulo.isEmpty()) "" else " · $titulo").take(90)
        val ahora = System.currentTimeMillis()
        if (texto == ultimo && ahora - cuando < 30000L) return
        ultimo = texto
        cuando = ahora
        hilo.execute { enviar(texto) }
    }

    override fun onDestroy() {
        hilo.shutdown()
        super.onDestroy()
    }

    private fun enviar(texto: String) {
        try {
            if (TvController.getTransportState() != "PLAYING") return
            if (TvController.esWeb) WebPlayer.notificar(texto)
            else if (TvController.esRoku) {
                val ip = TvController.tvIp ?: return
                if (RokuEcp.appActiva(ip) == "dev") RokuEcp.notificar(ip, texto)
            }
        } catch (e: Exception) { DebugLog.err("AVISOS-TV-1", e) }
    }

    companion object {
        private fun sp(c: Context) = c.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)
        fun elegidas(c: Context): Set<String> = sp(c).getStringSet("avisos_apps", emptySet()) ?: emptySet()

        private fun nombre(c: Context, pkg: String): String = try {
            c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg.substringAfterLast('.') }

        private fun conAcceso(c: Context): Boolean {
            val yo = ComponentName(c, AvisosTv::class.java).flattenToString()
            return Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners")?.split(':')?.contains(yo) == true
        }

        private fun pedirAcceso(c: Context) {
            try { c.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            catch (e: Exception) { DebugLog.err("AVISOS-TV-1 ajustes", e) }
        }

        fun panel(act: MainActivity, volver: (() -> Unit)?) {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = act.packageManager.queryIntentActivities(main, 0)
                .map { it.activityInfo.packageName }.distinct().filter { it != act.packageName }
                .map { it to nombre(act, it) }.sortedBy { it.second.lowercase() }
            val antes = elegidas(act)
            val marcas = BooleanArray(apps.size) { apps[it].first in antes }
            val titulo = if (conAcceso(act)) "Avisos en la TV: marca las apps" else "Avisos en la TV: falta dar acceso"
            Hojas.casillas(act, titulo, apps.map { it.second }, marcas,
                extra = listOf(Hojas.Boton("Dar acceso…") { pedirAcceso(act) })) {
                val nuevas = apps.filterIndexed { i, _ -> marcas[i] }.map { it.first }.toSet()
                sp(act).edit().putStringSet("avisos_apps", nuevas).apply()
                if (nuevas.isNotEmpty() && !conAcceso(act)) pedirAcceso(act) else volver?.invoke()
            }
        }
    }
}
