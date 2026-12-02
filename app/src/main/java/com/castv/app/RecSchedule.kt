package com.castv.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/**
 * [REC-4] «Grabar a una hora»: a la hora elegida empieza sola la grabación de un canal en vivo (la misma de REC-1, LiveRecorder) durante
 * 15 min, 30 min, 1 h o 2 h. Se programa con setAlarmClock (hora exacta, sin permisos de alarma nuevos); al sonar, [RecAlarmReceiver] arranca
 * un servicio en primer plano ([RecService]) que mantiene viva la app mientras graba. Archivo propio `castv_recsched` (fuera de los
 * respaldos: R9); no se admiten canales con usuario y clave. Límites: tras reiniciar o actualizar se vuelven a poner las alarmas [ARRANQUE-1]; el teléfono debe
 * estar encendido, con red y con CASTV sin restricción de batería. Hasta 10 grabaciones programadas.
 */
object RecSchedule {
    private const val PREFS = "castv_recsched"
    private const val KEY = "list"
    private const val MAX = 10

    class Item(val id: Int, val url: String, val name: String, val at: Long, val minutes: Int)

    private fun read(ctx: Context): MutableList<Item> {
        val out = ArrayList<Item>()
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.getInt("i"), o.getString("u"), o.optString("n", "Canal"), o.getLong("t"), o.optInt("m", 30)))
            }
        } catch (e: Exception) { DebugLog.add("GRABAR-HORA: no se pudo leer la lista (" + e.javaClass.simpleName + ")") }
        return out
    }

    private fun write(ctx: Context, l: List<Item>) {
        try {
            val arr = JSONArray()
            for (x in l) arr.put(JSONObject().put("i", x.id).put("u", x.url).put("n", x.name).put("t", x.at).put("m", x.minutes))
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
        } catch (e: Exception) { DebugLog.add("GRABAR-HORA: no se pudo guardar la lista (" + e.javaClass.simpleName + ")") }
    }

    private fun firePi(ctx: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(
            ctx.applicationContext, id,
            Intent(ctx.applicationContext, RecAlarmReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /** La grabación pendiente de este canal (o null). Las ya vencidas no cuentan. */
    @Synchronized
    fun find(ctx: Context, url: String): Item? {
        val now = System.currentTimeMillis()
        return read(ctx).firstOrNull { it.url == url && it.at > now }
    }

    /** [REC-5] Las grabaciones programadas que aún no vencen, la más próxima primero. */
    @Synchronized
    fun pending(ctx: Context): List<Item> {
        val now = System.currentTimeMillis()
        return read(ctx).filter { it.at > now }.sortedBy { it.at }
    }

    /** Programa grabar [url] a la hora [at] (ms) durante [minutes] minutos. Un canal tiene una sola: la nueva reemplaza a la anterior. false si no se pudo. */
    @Synchronized
    fun schedule(ctx: Context, url: String, name: String, at: Long, minutes: Int): Boolean {
        val app = ctx.applicationContext
        try {
            val now = System.currentTimeMillis()
            val l = read(app).filter { it.at > now }.toMutableList()
            l.filter { it.url == url }.forEach { cancelAlarm(app, it.id) }
            l.removeAll { it.url == url }
            if (l.size >= MAX) return false
            val id = ((now / 1000L) % 1_000_000_000L).toInt() + l.size
            val show = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), firePi(app, id))
            l.add(Item(id, url, name, at, minutes))
            write(app, l)
            return true
        } catch (e: Exception) {
            return false
        }
    }

    private fun cancelAlarm(app: Context, id: Int) {
        try { (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(firePi(app, id)) } catch (e: Exception) { }
    }

    /** [ARRANQUE-1] Vuelve a poner en Android las alarmas vigentes de la lista y quita de ella las que ya vencieron. */
    @Synchronized
    fun rearm(ctx: Context) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val all = read(app)
        val live = all.filter { it.at > now }
        val show = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (x in live) {
            try { am.setAlarmClock(AlarmManager.AlarmClockInfo(x.at, show), firePi(app, x.id)) } catch (e: Exception) { DebugLog.err("ARRANQUE-1 grabación", e) }
        }
        if (live.size != all.size) write(app, live)
    }

    @Synchronized
    fun cancel(ctx: Context, id: Int) {
        val app = ctx.applicationContext
        cancelAlarm(app, id)
        write(app, read(app).filter { it.id != id })
    }

    /** Lo llama el receptor: saca la grabación de la lista y la devuelve (null si ya no existe). */
    @Synchronized
    internal fun take(ctx: Context, id: Int): Item? {
        val l = read(ctx)
        val it = l.firstOrNull { x -> x.id == id } ?: return null
        write(ctx, l.filter { x -> x.id != id })
        return it
    }
}

/** [REC-4] Llega la hora de una grabación programada: arranca el servicio que graba (o, si Android no lo deja, graba igual y lo avisa). */
class RecAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            val id = intent.getIntExtra("id", -1)
            if (id < 0) return
            val item = RecSchedule.take(context, id) ?: return
            val svc = Intent(context, RecService::class.java)
                .putExtra("url", item.url).putExtra("name", item.name).putExtra("min", item.minutes)
            try {
                ContextCompat.startForegroundService(context, svc)
            } catch (e: Exception) {
                DebugLog.err("REC-4 servicio", e)
                val err = LiveRecorder.start(context.applicationContext, item.name, item.url, item.minutes)
                if (err != null) LinkJobNotifier.done(context.applicationContext, "No se pudo grabar «" + item.name + "»", err, null)
            }
        } catch (e: Exception) { DebugLog.add("GRABAR-HORA: falló el arranque de la grabación (" + e.javaClass.simpleName + ")") }
    }
}

/** [REC-4] Servicio en primer plano que mantiene viva la app mientras dura una grabación programada. Se detiene solo al acabar. */
class RecService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private fun goForeground(name: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel("castv_rec_svc", "Grabaciones programadas", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = NotificationCompat.Builder(this, "castv_rec_svc")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Grabación programada")
            .setContentText(name)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7411, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(7411, n)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra("url")
        val name = intent?.getStringExtra("name") ?: "Canal"
        val mins = intent?.getIntExtra("min", 30) ?: 30
        try { goForeground(name) } catch (e: Exception) { DebugLog.err("REC-4 primer plano", e) }
        if (url == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val err = LiveRecorder.start(applicationContext, name, url, mins)
        if (err != null) {
            LinkJobNotifier.done(applicationContext, "No se pudo grabar «$name»", err, null)
            stopSelf()
            return START_NOT_STICKY
        }
        Thread {
            while (LiveRecorder.running) {
                try { Thread.sleep(2000L) } catch (e: InterruptedException) { break }
            }
            stopSelf()
        }.start()
        return START_NOT_STICKY
    }
}
