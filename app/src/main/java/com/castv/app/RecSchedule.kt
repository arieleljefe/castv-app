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
 * [REC-REPETIR-1] Una grabación puede repetirse (todos los días, de lunes a viernes o cada semana, a la misma hora): al sonar la alarma
 * se deja ya puesta la siguiente vez; si el teléfono estuvo apagado, esa vez se pierde y sigue con la próxima [ARRANQUE-1].
 */
object RecSchedule {
    private const val PREFS = "castv_recsched"
    private const val KEY = "list"
    private const val MAX = 10

    const val REP_NONE = 0       // [REC-REPETIR-1]
    const val REP_DAILY = 1
    const val REP_WEEKDAYS = 2   // lunes a viernes
    const val REP_WEEKLY = 3

    /** [GRABA-PALABRAS-1] [word] y [prog] solo en las que puso «Seguir programas» (palabra e inicio del programa). */
    class Item(val id: Int, val url: String, val name: String, val at: Long, val minutes: Int, val repeat: Int = REP_NONE,
               val word: String = "", val prog: Long = 0L)

    const val MAX_AUTO = 6   // [GRABA-PALABRAS-1] deja sitio para las puestas a mano

    /** [GRABA-PALABRAS-1] ¿Se pisan dos grabaciones? (inicio en ms y duración en minutos). */
    fun overlaps(a: Long, aMin: Int, b: Long, bMin: Int): Boolean = a < b + bMin * 60_000L && b < a + aMin * 60_000L

    /** [REC-REPETIR-1] Texto corto de la repetición para las listas (vacío si no se repite). */
    fun repeatLabel(r: Int): String = when (r) {
        REP_DAILY -> "todos los días"
        REP_WEEKDAYS -> "de lunes a viernes"
        REP_WEEKLY -> "cada semana"
        else -> ""
    }

    /** [REC-REPETIR-1] La próxima vez posterior a [from] (ms), a la misma hora del reloj aunque cambie el horario de verano. */
    fun nextAfter(at: Long, repeat: Int, from: Long): Long {
        if (repeat == REP_NONE) return at
        val c = java.util.Calendar.getInstance()
        c.timeInMillis = at
        var guard = 0
        do {
            when (repeat) {
                REP_WEEKLY -> c.add(java.util.Calendar.DAY_OF_YEAR, 7)
                REP_WEEKDAYS -> {
                    do { c.add(java.util.Calendar.DAY_OF_YEAR, 1) }
                    while (c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SATURDAY || c.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.SUNDAY)
                }
                else -> c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            guard++
        } while (c.timeInMillis <= from && guard < 4000)
        return c.timeInMillis
    }

    private fun read(ctx: Context): MutableList<Item> {
        val out = ArrayList<Item>()
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.getInt("i"), o.getString("u"), o.optString("n", "Canal"), o.getLong("t"), o.optInt("m", 30), o.optInt("r", REP_NONE), o.optString("w", ""), o.optLong("p", 0L)))
            }
        } catch (e: Exception) { DebugLog.add("GRABAR-HORA: no se pudo leer la lista (" + e.javaClass.simpleName + ")") }
        return out
    }

    private fun write(ctx: Context, l: List<Item>) {
        try {
            val arr = JSONArray()
            for (x in l) arr.put(JSONObject().put("i", x.id).put("u", x.url).put("n", x.name).put("t", x.at).put("m", x.minutes).put("r", x.repeat).put("w", x.word).put("p", x.prog))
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
        return read(ctx).filter { it.url == url && it.at > now }
            .sortedWith(compareBy<Item>({ it.word.isNotEmpty() }, { it.at })).firstOrNull()   // [GRABA-PALABRAS-1] primero la de mano
    }

    /** [REC-5] Las grabaciones programadas que aún no vencen, la más próxima primero. */
    @Synchronized
    fun pending(ctx: Context): List<Item> {
        val now = System.currentTimeMillis()
        return read(ctx).filter { it.at > now }.sortedBy { it.at }
    }

    /** Programa grabar [url] a la hora [at] (ms) durante [minutes] minutos. Un canal tiene una sola: la nueva reemplaza a la anterior. false si no se pudo. */
    @Synchronized
    fun schedule(ctx: Context, url: String, name: String, at: Long, minutes: Int, repeat: Int = REP_NONE): Boolean {
        val app = ctx.applicationContext
        try {
            val now = System.currentTimeMillis()
            val l = read(app).filter { it.at > now || it.repeat != REP_NONE }.toMutableList()   // [REC-REPETIR-1] una repetición atrasada se conserva
            // [GRABA-PALABRAS-1] la de mano manda: reemplaza la de este canal y quita las automáticas que se pisen
            val out = l.filter { (it.url == url && it.word.isEmpty()) || (it.word.isNotEmpty() && overlaps(at, minutes, it.at, it.minutes)) }
            out.forEach { cancelAlarm(app, it.id) }
            l.removeAll(out)
            if (l.size >= MAX) return false
            val id = ((now / 1000L) % 1_000_000_000L).toInt() + l.size
            val show = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), firePi(app, id))
            l.add(Item(id, url, name, at, minutes, repeat))
            write(app, l)
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /** [GRABA-PALABRAS-1] Grabación de «Seguir programas»: no quita ni pisa ninguna otra. false si se pisa, no cabe o falla. */
    @Synchronized
    fun scheduleAuto(ctx: Context, url: String, name: String, at: Long, minutes: Int, word: String, prog: Long): Boolean {
        val app = ctx.applicationContext
        try {
            val now = System.currentTimeMillis()
            val l = read(app).filter { it.at > now || it.repeat != REP_NONE }.toMutableList()
            if (l.size >= MAX || l.count { it.word.isNotEmpty() } >= MAX_AUTO) return false
            if (l.any { overlaps(at, minutes, it.at, it.minutes) }) return false
            var id = ((now / 1000L) % 1_000_000_000L).toInt() + l.size
            while (l.any { it.id == id }) id++
            val show = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), firePi(app, id))
            l.add(Item(id, url, name, at, minutes, REP_NONE, word, prog))
            write(app, l)
            return true
        } catch (e: Exception) {
            DebugLog.err("GRABA-PALABRAS programar", e)
            return false
        }
    }

    /** [GRABA-PALABRAS-1] Las automáticas que aún no empiezan. */
    fun autos(ctx: Context): List<Item> = pending(ctx).filter { it.word.isNotEmpty() }

    private fun cancelAlarm(app: Context, id: Int) {
        try { (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(firePi(app, id)) } catch (e: Exception) { }
    }

    /** [ARRANQUE-1] Vuelve a poner en Android las alarmas vigentes de la lista y quita de ella las que ya vencieron. */
    @Synchronized
    fun rearm(ctx: Context) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val all = read(app)
        val live = ArrayList<Item>()
        var moved = false
        for (x in all) {
            if (x.at > now) live.add(x)
            else if (x.repeat != REP_NONE) {   // [REC-REPETIR-1] se perdió esa vez (teléfono apagado): sigue con la próxima
                live.add(Item(x.id, x.url, x.name, nextAfter(x.at, x.repeat, now), x.minutes, x.repeat))
                moved = true
            }
        }
        val show = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (x in live) {
            try { am.setAlarmClock(AlarmManager.AlarmClockInfo(x.at, show), firePi(app, x.id)) } catch (e: Exception) { DebugLog.err("ARRANQUE-1 grabación", e) }
        }
        if (moved || live.size != all.size) write(app, live)
    }

    fun cancel(ctx: Context, id: Int, byUser: Boolean = true) {
        val app = ctx.applicationContext
        val old = synchronized(this) {
            val l = read(app)
            cancelAlarm(app, id)
            write(app, l.filter { it.id != id })
            l.firstOrNull { it.id == id }
        }
        // fuera del candado: Follow.sync llama aquí con el suyo tomado. Lo que Ariel quita no se vuelve a poner.
        if (byUser && old != null && old.word.isNotEmpty()) Follow.dismiss(app, "rec:" + old.url, old.prog)
    }

    /** [REC-REPETIR-1] Cambia la repetición de una grabación pendiente (la hora no cambia). false si ya no existe. */
    @Synchronized
    fun setRepeat(ctx: Context, id: Int, repeat: Int): Boolean {
        val app = ctx.applicationContext
        val l = read(app)
        val x = l.firstOrNull { y -> y.id == id } ?: return false
        write(app, l.map { y -> if (y.id == id) Item(x.id, x.url, x.name, x.at, x.minutes, repeat) else y })
        return true
    }

    /** Lo llama el receptor: devuelve la grabación (null si ya no existe). Si no se repite, sale de la lista;
     *  si se repite [REC-REPETIR-1], se queda con la hora de la próxima vez y su alarma ya puesta. */
    @Synchronized
    internal fun take(ctx: Context, id: Int): Item? {
        val l = read(ctx)
        val it = l.firstOrNull { x -> x.id == id } ?: return null
        if (it.repeat == REP_NONE) {
            write(ctx, l.filter { x -> x.id != id })
            return it
        }
        val app = ctx.applicationContext
        val next = nextAfter(it.at, it.repeat, System.currentTimeMillis())
        val rest = ArrayList<Item>(l.filter { x -> x.id != id })
        rest.add(Item(it.id, it.url, it.name, next, it.minutes, it.repeat))
        write(app, rest)
        try {
            val show = PendingIntent.getActivity(
                app, 0, Intent(app, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .setAlarmClock(AlarmManager.AlarmClockInfo(next, show), firePi(app, it.id))
        } catch (e: Exception) { DebugLog.err("REC-REPETIR-1 siguiente vez", e) }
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

    private fun goForeground(name: String, title: String) {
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
            .setContentTitle(title)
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
        try { goForeground(name, if (intent?.getBooleanExtra("now", false) == true) "Grabando" else "Grabación programada") }   // [RADIOGRAB-21]
        catch (e: Exception) { DebugLog.err("REC-4 primer plano", e) }
        if (url == null) {
            if (!LiveRecorder.running) stopSelf()
            return START_NOT_STICKY
        }
        val err = LiveRecorder.start(applicationContext, name, url, mins)
        if (err != null) {
            LinkJobNotifier.done(applicationContext, "No se pudo grabar «$name»", err, null)
            if (!LiveRecorder.running) stopSelf()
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
