package com.castv.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

/**
 * [RESPALDOPC-33] Respaldo automático diario a un equipo de «Mis equipos» (FTP o carpetas de Windows), con la misma conexión
 * de SHARE-1 ([EquipoShare.Origen]). Una vez al día, solo con Wi-Fi sin límite de datos, sube `castv_AAAA-MM-DD.json`: el mismo
 * texto que `Backup.build` (sin claves de equipos ni de Xtream). Nunca reemplaza un archivo que ya esté en el equipo.
 * No sube si el respaldo pesa menos del 30 % de la última copia del teléfono (datos vacíos), salvo que [AutoBackup] ya haya
 * guardado hoy una copia propia (pasó su revisión). Si el equipo no responde se reintenta solo; si falla 3 días seguidos avisa.
 * No borra copias viejas del equipo ([RemoteFs] no sabe borrar). Los ajustes de esta clase NO viajan en el respaldo (`castv_respaldopc`).
 * El destino se elige en Más › Mis equipos › entrar a una carpeta › «💾 Guardar mi respaldo aquí».
 */
object RespaldoPc {

    private const val P = "castv_respaldopc"
    private const val PERIODICO = "castv_respaldopc"
    private const val CANAL = "castv_respaldopc"
    private const val ID_AVISO = 7134
    private const val DIAS_AVISO = 3
    private const val MIN_RATIO = 0.30

    class Destino(val nombre: String, val tipo: String, val host: String, val port: Int, val user: String, val sellada: String, val carpeta: String)

    /** [reintentar] = true si vale la pena probar otra vez más tarde (sin red, equipo apagado). */
    class Resultado(val ok: Boolean, val texto: String, val reintentar: Boolean = false)

    @Volatile private var corriendo = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE)

    private fun hoy(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())

    fun destino(ctx: Context): Destino? {
        return try {
            val o = JSONObject(prefs(ctx).getString("dest", null) ?: return null)
            Destino(o.optString("nombre"), o.optString("tipo", "ftp"), o.optString("host"), o.optInt("port", 2121), o.optString("user"),
                o.optString("sellada"), o.optString("carpeta", "/"))
        } catch (e: Exception) {
            DebugLog.err("RESPALDO-PC destino", e)
            null
        }
    }

    /** Guarda el destino y deja programado el trabajo diario. */
    fun guardar(ctx: Context, d: Destino) {
        val o = JSONObject().put("nombre", d.nombre).put("tipo", d.tipo).put("host", d.host).put("port", d.port)
            .put("user", d.user).put("sellada", d.sellada).put("carpeta", d.carpeta)
        prefs(ctx).edit().clear().putString("dest", o.toString()).apply()
        programar(ctx)
    }

    fun quitar(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        programar(ctx)
    }

    /** Texto corto para Ajustes: destino, última copia subida y días seguidos con fallo. */
    fun resumen(ctx: Context): String {
        val d = destino(ctx) ?: return "Apagado · se activa en Más › Mis equipos"
        val p = prefs(ctx)
        val u = p.getString("ultima", null)
        val f = p.getInt("fallos", 0)
        return d.nombre + " · " + d.carpeta +
            (if (u != null) " · última: $u" else " · aún no se ha subido") +
            (if (f > 0) " · falló $f día(s)" else "")
    }

    /** Deja el trabajo diario puesto si hay destino; si no, lo cancela. WorkManager lo recuerda aunque se reinicie el teléfono. */
    fun programar(ctx: Context) {
        try {
            val wm = WorkManager.getInstance(ctx.applicationContext)
            if (destino(ctx) != null) {
                val c = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build()
                val req = PeriodicWorkRequest.Builder(RespaldoPcWorker::class.java, 12, TimeUnit.HOURS).setConstraints(c).build()
                wm.enqueueUniquePeriodicWork(PERIODICO, ExistingPeriodicWorkPolicy.KEEP, req)
            } else wm.cancelUniqueWork(PERIODICO)
        } catch (e: Exception) { DebugLog.err("RESPALDO-PC programar", e) }
    }

    /** Conexión al equipo con la clave que tenga ahora en «Mis equipos»; si ya no está allí, la guardada con el destino. */
    private fun origen(ctx: Context, d: Destino): EquipoShare.Origen {
        try {
            val a = JSONArray(ctx.getSharedPreferences("castv_devices", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                if (o.optString("host") == d.host && o.optInt("port", 2121) == d.port && o.optString("tipo", "ftp") == d.tipo) {
                    return EquipoShare.Origen(d.tipo, d.host, d.port, o.optString("user"), o.optString("pass"))
                }
            }
        } catch (x: Exception) { DebugLog.err("RESPALDO-PC equipo", x) }
        return EquipoShare.Origen(d.tipo, d.host, d.port, d.user, d.sellada)
    }

    private fun unir(carpeta: String, n: String) = if (carpeta.endsWith("/")) carpeta + n else "$carpeta/$n"

    /**
     * Sube el respaldo de hoy. [forzar] = «Subir ahora» (si ya se subió hoy, solo comprueba que esté). Se llama fuera del hilo principal.
     * El /log solo lleva conteos y el día: nunca la IP, el usuario ni claves (R9).
     */
    fun correr(ctx: Context, forzar: Boolean): Resultado {
        val app = ctx.applicationContext
        val d = destino(app) ?: return Resultado(true, "No hay equipo elegido")
        val dia = hoy()
        if (!forzar && prefs(app).getString("ultima", null) == dia) return Resultado(true, "Ya se subió hoy")
        synchronized(this) {
            if (corriendo) return Resultado(false, "Ya se está subiendo", true)
            corriendo = true
        }
        try {
            val bytes = Backup.build(app).toByteArray(Charsets.UTF_8)
            val ultima = AutoBackup.list(app).firstOrNull()
            if (ultima != null && ultima.size > 0 && ultima.day != dia && bytes.size < ultima.size * MIN_RATIO) {
                DebugLog.add("RESPALDO-PC: copia de $dia NO subida: pesa ${bytes.size} B y la última del teléfono (${ultima.day}) ${ultima.size} B (¿datos vacíos?)")
                return Resultado(false, "No se subió: el respaldo pesa mucho menos que el último (¿datos vacíos?)")
            }
            val ruta = unir(d.carpeta, "castv_$dia.json")
            var yaEstaba = false
            origen(app, d).conectar().use { r ->
                yaEstaba = r.exists(ruta)   // nunca reemplaza
                if (!yaEstaba) {
                    r.upload(ruta, ByteArrayInputStream(bytes)) { }
                    val remoto = try { r.size(ruta) } catch (x: Exception) { -1L }
                    if (remoto >= 0L && remoto != bytes.size.toLong()) throw java.io.IOException("peso distinto en el equipo")
                }
            }
            prefs(app).edit().putString("ultima", dia).putLong("ultimaMs", System.currentTimeMillis())
                .putInt("fallos", 0).remove("falloDia").remove("avisoDia").apply()
            return if (yaEstaba) {
                DebugLog.add("RESPALDO-PC: la copia de $dia ya estaba en el equipo")
                Resultado(true, "Hoy ya hay un respaldo en " + d.nombre)
            } else {
                DebugLog.add("RESPALDO-PC: copia de $dia subida (${bytes.size} B)")
                Resultado(true, "Respaldo subido a " + d.nombre)
            }
        } catch (e: FtpClient.BadLogin) {
            return fallar(app, d, dia, e, "No se pudo subir: usuario o clave del equipo no valen")
        } catch (e: Exception) {
            return fallar(app, d, dia, e, "No se pudo subir: el equipo no responde (¿apagado o en otra Wi-Fi?)")
        } finally {
            corriendo = false
        }
    }

    /** Anota el fallo (una vez por día) y avisa si ya van [DIAS_AVISO] días seguidos. */
    private fun fallar(app: Context, d: Destino, dia: String, e: Exception, texto: String): Resultado {
        DebugLog.err("RESPALDO-PC subir", e)
        val p = prefs(app)
        var n = p.getInt("fallos", 0)
        if (p.getString("falloDia", null) != dia) {
            n++
            p.edit().putInt("fallos", n).putString("falloDia", dia).apply()
        }
        if (n >= DIAS_AVISO && p.getString("avisoDia", null) != dia) {
            avisar(app, d, n)
            p.edit().putString("avisoDia", dia).apply()
        }
        return Resultado(false, texto, true)
    }

    /** Notificación (un Toast no se ve con la app cerrada). Solo el nombre del equipo y los días (R9). */
    private fun avisar(ctx: Context, d: Destino, dias: Int) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANAL) == null) {
                nm.createNotificationChannel(NotificationChannel(CANAL, "Respaldo a la PC", NotificationManager.IMPORTANCE_LOW))
            }
            val texto = "No se pudo subir el respaldo a " + d.nombre + " desde hace " + dias + " días. Revisa que esté encendido y en la misma Wi-Fi."
            val b = NotificationCompat.Builder(ctx, CANAL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle("CASTV · Respaldo a la PC")
                .setContentText(texto)
                .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
            val abrir = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
            if (abrir != null) b.setContentIntent(PendingIntent.getActivity(ctx, 5, abrir,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            nm.notify(ID_AVISO, b.build())
        } catch (x: Exception) { DebugLog.err("RESPALDO-PC aviso", x) }
    }
}

/** [RESPALDOPC-33] El trabajo diario que WorkManager lanza (cada 12 h, con Wi-Fi sin límite de datos); hace una sola copia por día. */
class RespaldoPcWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        val r = try {
            RespaldoPc.correr(applicationContext, false)
        } catch (e: Exception) {
            DebugLog.err("RESPALDO-PC worker", e)
            return if (runAttemptCount < 4) Result.retry() else Result.success()
        }
        return if (r.reintentar && runAttemptCount < 4) Result.retry() else Result.success()
    }
}
