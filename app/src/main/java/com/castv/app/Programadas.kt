package com.castv.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/** [PROGRAMADAS-42] La ventana de la noche: de 23:00 a 07:00. Sin nada de Android, para poder probarla. */
object NocheReglas {
    private const val INICIO = 23 * 60
    private const val FIN = 7 * 60

    fun esNoche(minutoDelDia: Int): Boolean = minutoDelDia >= INICIO || minutoDelDia < FIN

    /** Cuánto falta para que se pueda bajar (0 si ya es de noche). */
    fun msHastaNoche(minutoDelDia: Int): Long = if (esNoche(minutoDelDia)) 0L else (INICIO - minutoDelDia) * 60_000L

    /** Cuánto queda de la ventana (0 si es de día). */
    fun msHastaFin(minutoDelDia: Int): Long =
        if (!esNoche(minutoDelDia)) 0L else ((FIN - minutoDelDia + 24 * 60) % (24 * 60)) * 60_000L

    /** Milisegundos que hay que esperar tras [bytes] en [ms] para no pasar de [limite] bytes por segundo (0 = sin límite). */
    fun espera(bytes: Long, ms: Long, limite: Long): Long =
        if (limite <= 0) 0L else (bytes * 1000 / limite - ms).coerceIn(0L, 1000L)
}

/**
 * [PROGRAMADAS-42] La cola de la noche se guarda en el teléfono (aparte del respaldo) y la despierta [DescargaNocheJob]
 * con Wi-Fi sin límite de datos y cargando. La dirección no se escribe en el /log.
 */
object Programadas {
    private const val PREFS = "castv_prog"
    private const val JOB_ID = 71310
    const val MAX_COLA = 20

    @Volatile var corriendo = false

    fun minutoAhora(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    @Synchronized
    fun guardar(ctx: Context) {
        val arr = JSONArray()
        for (it in NavDownloads.all()) {
            if (!it.noche || it.state == NavDownloads.ST_LISTA || it.state == NavDownloads.ST_CANCELADA) continue
            arr.put(JSONObject()
                .put("id", it.id).put("url", it.url).put("ref", it.referer).put("ua", it.agent)
                .put("name", it.name).put("mime", it.mime).put("part", it.part.absolutePath)
                .put("total", it.total).put("origin", it.origin).put("limite", it.limite)
                .put("fallos", it.fallos).put("error", it.state == NavDownloads.ST_ERROR).put("msg", it.msg))
        }
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("cola", arr.toString()).apply()
    }

    fun leer(ctx: Context): List<NavDownloads.Item> {
        val out = ArrayList<NavDownloads.Item>()
        try {
            val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cola", null) ?: return out
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val it = NavDownloads.Item(o.getInt("id"), o.getString("url"), o.optString("ref"), o.optString("ua"),
                    o.getString("name"), o.optString("mime"), File(o.getString("part")))
                it.noche = true
                it.total = o.optLong("total", -1L)
                it.origin = o.optString("origin")
                it.limite = o.optLong("limite", 0L)
                it.fallos = o.optInt("fallos", 0)
                it.msg = o.optString("msg")
                it.done = it.part.length()
                it.state = if (o.optBoolean("error")) NavDownloads.ST_ERROR else NavDownloads.ST_PROGRAMADA
                out.add(it)
            }
        } catch (e: Exception) { DebugLog.err("PROGRAMADAS leer", e) }
        return out
    }

    /** Deja puesto (o quita) el aviso al sistema. [minimoMs] = espera extra antes de volver a probar. */
    fun programar(ctx: Context, minimoMs: Long = 0L) {
        if (corriendo) return   // el trabajo en marcha recoge lo nuevo; volver a ponerlo lo cortaría
        try {
            val app = ctx.applicationContext
            val js = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (NavDownloads.all().none { it.noche && it.state == NavDownloads.ST_PROGRAMADA }) { js.cancel(JOB_ID); return }
            val espera = maxOf(minimoMs, NocheReglas.msHastaNoche(minutoAhora()))
            val job = JobInfo.Builder(JOB_ID, ComponentName(app, DescargaNocheJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setRequiresCharging(true)
                .setPersisted(true)
                .setMinimumLatency(espera)
                .build()
            if (js.schedule(job) != JobScheduler.RESULT_SUCCESS) DebugLog.add("PROGRAMADAS: el sistema no aceptó el trabajo")
        } catch (e: Exception) { DebugLog.err("PROGRAMADAS programar", e) }
    }
}

/** [PROGRAMADAS-42] Baja la cola de una en una, en tramos de 8 minutos (Android corta un trabajo hacia los 10). */
class DescargaNocheJob : JobService() {

    @Volatile private var parar = false

    override fun onStartJob(params: JobParameters): Boolean {
        NavDownloads.restaurar(applicationContext)
        val queda = NocheReglas.msHastaFin(Programadas.minutoAhora())
        if (queda <= 0L) {   // se cargó de día: se deja para la próxima noche
            Thread { jobFinished(params, false); Programadas.programar(applicationContext) }.start()
            return true
        }
        parar = false
        Programadas.corriendo = true
        val corte = SystemClock.elapsedRealtime() + minOf(queda, 8L * 60 * 1000)
        Thread {
            var fallo = false
            val hechas = HashSet<Int>()
            try {
                while (!parar && SystemClock.elapsedRealtime() < corte) {
                    val it = NavDownloads.all().firstOrNull { d -> d.noche && d.state == NavDownloads.ST_PROGRAMADA && d.id !in hechas } ?: break
                    hechas.add(it.id)
                    val antes = it.fallos
                    NavDownloads.bajarDeNoche(applicationContext, it, corte)
                    if (it.fallos > antes) fallo = true
                }
            } catch (e: Exception) { DebugLog.err("PROGRAMADAS trabajo", e) }
            Programadas.corriendo = false
            if (!parar) {
                jobFinished(params, false)
                Programadas.programar(applicationContext, if (fallo) 15L * 60 * 1000 else 5000L)
            }
        }.start()
        return true
    }

    /** Se fue el Wi-Fi, se desenchufó o Android cortó: lo bajado se conserva y el sistema vuelve a llamar. */
    override fun onStopJob(params: JobParameters): Boolean {
        parar = true
        Programadas.corriendo = false
        NavDownloads.cortarNoche(applicationContext)
        return true
    }
}
