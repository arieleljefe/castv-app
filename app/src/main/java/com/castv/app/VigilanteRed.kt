package com.castv.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * [VIGILANTE-RED-1] Vigilante de red (idea 12). Apagado de fábrica. Cada ~30 min, con el teléfono en un Wi-Fi sin límite de datos
 * y con batería suficiente, hace el mismo barrido de «Mi red» y: (1) deja que AVISO-NUEVO-1 avise de un equipo que nunca se había
 * visto (si ese aviso está encendido) y (2) anota quién se conectó y quién se fue, con la hora. Todo queda en el teléfono
 * (`castv_vigilante`); no entra en el respaldo ni en el /log (R9: sin IP ni nombres). Los barridos a mano también anotan.
 */
object VigilanteRed {

    private const val PREFS = "castv_vigilante"
    private const val K_ON = "on"
    private const val K_LOG = "log"
    private const val TRABAJO = "castv-vigilante"

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun encendido(c: Context): Boolean = sp(c).getBoolean(K_ON, false)

    /** Al encender se empieza de cero: el primer barrido toma la base y no avisa de lo que ya estaba. */
    fun poner(c: Context, on: Boolean) {
        val e = sp(c).edit().putBoolean(K_ON, on)
        for (k in sp(c).all.keys) if (k.startsWith("est_") || k.startsWith("nom_")) e.remove(k)
        e.apply()
        try {
            val wm = WorkManager.getInstance(c.applicationContext)
            if (on) wm.enqueueUniquePeriodicWork(TRABAJO, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequest.Builder(VigilanteWorker::class.java, 30, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                    .build())
            else wm.cancelUniqueWork(TRABAJO)
        } catch (e: Exception) { DebugLog.err("VIGILANTE programar", e) }
    }

    fun eventos(c: Context): List<VigilanteRedLogica.Evento> = VigilanteRedLogica.leerEventos(sp(c).getString(K_LOG, "") ?: "")

    fun borrarHistorial(c: Context) { sp(c).edit().remove(K_LOG).apply() }

    fun historialTexto(c: Context): String = VigilanteRedLogica.historial(eventos(c)) { TvMemoria.fecha(it) }

    fun resumen(c: Context): String = VigilanteRedLogica.resumen(eventos(c), System.currentTimeMillis() - 24L * 3600_000L)

    private fun clave(d: NetScan.Device): String = d.udn.ifEmpty { d.ip }

    private fun limpio(s: String): String = s.replace("&quot;", "\"").replace("&amp;", "&")

    private fun nombre(c: Context, d: NetScan.Device): String {
        val mio = try { InventarioRed.de(c, d.ip, d.udn).nombre } catch (e: Exception) { "" }
        return limpio(mio.ifBlank { d.name.ifEmpty { d.type } })
    }

    /** nombre e IP de lo último visto, por clave: para poder decir quién se fue. */
    private fun leerNombres(s: String): HashMap<String, Pair<String, String>> {
        val m = HashMap<String, Pair<String, String>>()
        for (l in s.split('\n')) {
            val p = l.split('\t')
            if (p.size == 3 && p[0].isNotEmpty()) m[p[0]] = p[1] to p[2]
        }
        return m
    }

    private fun limpioTab(s: String) = s.replace('\t', ' ').replace('\n', ' ')

    /** Tras cada barrido (a mano o del vigilante). No hace nada si está apagado. */
    @Synchronized
    fun registrar(c: Context, res: NetScan.Result, ahora: Long = System.currentTimeMillis()) {
        if (!encendido(c)) return
        val p = sp(c)
        val kEst = "est_" + res.prefix
        val kNom = "nom_" + res.prefix
        val antes = VigilanteRedLogica.leerEstado(p.getString(kEst, null))
        val vistos = res.devices.filter { !it.isPhone }.associateBy { clave(it) }
        val paso = VigilanteRedLogica.comparar(antes, vistos.keys)
        val nombres = leerNombres(p.getString(kNom, "") ?: "")
        for ((k, d) in vistos) nombres[k] = nombre(c, d) to d.ip
        val nuevos = ArrayList<VigilanteRedLogica.Evento>()
        for (k in paso.entran) nombres[k]?.let { nuevos.add(VigilanteRedLogica.Evento(ahora, true, k, it.first, it.second)) }
        for (k in paso.salen) { val n = nombres[k]; nuevos.add(VigilanteRedLogica.Evento(ahora, false, k, n?.first ?: "", n?.second ?: k)) }
        val seguir = paso.estado.presentes
        val e = p.edit()
            .putString(kEst, VigilanteRedLogica.codificarEstado(paso.estado))
            .putString(kNom, nombres.filterKeys { it in seguir }.entries.joinToString("\n") { it.key + "\t" + limpioTab(it.value.first) + "\t" + it.value.second })
        if (nuevos.isNotEmpty()) e.putString(K_LOG, VigilanteRedLogica.codificarEventos(VigilanteRedLogica.agregar(eventos(c), nuevos)))
        e.apply()
        if (nuevos.isNotEmpty()) DebugLog.add("VIGILANTE: " + paso.entran.size + " entran, " + paso.salen.size + " salen")
    }

    /** Se llama desde un hilo de fondo (el trabajo programado). */
    fun revisar(c: Context, cancelado: () -> Boolean) {
        if (!encendido(c)) return
        val res = NetScan.scan(cancelado) { } ?: return
        try { LocalNotices.redBarrido(c, res) } catch (e: Exception) { DebugLog.err("VIGILANTE aviso", e) }
        registrar(c, res)
    }
}

/** [VIGILANTE-RED-1] */
class VigilanteWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        try { VigilanteRed.revisar(applicationContext) { isStopped } } catch (e: Exception) { DebugLog.err("VIGILANTE revisar", e) }
        return Result.success()
    }
}
