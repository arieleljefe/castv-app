package com.castv.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * [ARRANQUE-1] Android borra las alarmas al reiniciar el teléfono y al actualizar la app. Las listas de grabaciones a una hora,
 * avisos de canal y avisos de programas sí se guardan, así que aquí se vuelven a poner las que siguen vigentes.
 * Se llama al arrancar el teléfono, al actualizar CASTV y al abrir la app. Repetirlo no duplica nada: cada alarma
 * usa siempre el mismo identificador y Android la reemplaza.
 */
object Rearm {
    fun all(ctx: Context) {
        val app = ctx.applicationContext
        try { RecSchedule.rearm(app) } catch (e: Exception) { DebugLog.err("ARRANQUE-1 grabaciones", e) }
        try { ChannelAlarm.rearm(app) } catch (e: Exception) { DebugLog.err("ARRANQUE-1 avisos de canal", e) }
        try { Reminders.rearm(app) } catch (e: Exception) { DebugLog.err("ARRANQUE-1 avisos de programas", e) }
    }
}

/** [ARRANQUE-1] Se despierta al terminar de arrancar el teléfono o al actualizar CASTV y vuelve a poner las alarmas. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val a = intent.action
        if (a == Intent.ACTION_BOOT_COMPLETED || a == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Rearm.all(context)
            DebugLog.add("ARRANQUE-1: alarmas puestas de nuevo tras $a")
        }
    }
}
