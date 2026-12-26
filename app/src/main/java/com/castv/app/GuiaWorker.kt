package com.castv.app

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * [GRABA-FONDO-1] Con «Grabar solos» encendido, unas dos veces al día (red sin límite de datos y batería no baja) pone al
 * día la guía de las listas que tienen canales ★, revisa las palabras de [Follow] y avisa si programó algo nuevo.
 * Usa la copia guardada de cada lista (no la vuelve a bajar) y no toca la guía que esté abierta en Canales.
 * En el /log solo quedan cantidades (R9).
 */
class GuiaWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val app = applicationContext
        try {
            Store.init(app)
            if (!activo(app) || !Epg.enabled(app)) return Result.success()
            val favs = Store.chFavChannels()
            if (favs.isEmpty()) return Result.success()
            val urlsFav = favs.map { it.url }.toHashSet()
            val deLista = HashMap<String, M3uChannel>()   // el canal tal como viene en su lista (con su tvg-id)
            var listas = 0
            for (l in Store.m3uLists()) {
                if (isStopped) return Result.success()
                if (Xtream.isXtream(l.url)) continue      // sus canales no se graban solos (R9)
                try {
                    val copia = File(app.cacheDir, "m3u_" + l.url.hashCode() + ".txt")
                    if (!copia.exists()) continue
                    val texto = copia.readText()
                    val canales = M3uParser.parse(texto).distinctBy { it.url }
                    val mios = canales.filter { it.url in urlsFav }
                    if (mios.isEmpty()) continue
                    for (c in mios) deLista[c.url] = c
                    val guia = File(app.cacheDir, "epg_" + l.url.hashCode() + ".txt")
                    val vieja = !guia.exists() || System.currentTimeMillis() - guia.lastModified() > VIEJA_MS
                    Epg.load(app, l.url, Epg.sources(app, l.url, texto), canales, vieja, true) { false }
                    listas++
                } catch (e: Exception) { DebugLog.err("GRABA-FONDO lista", e) }
            }
            val buscados = favs.map { deLista[it.url] ?: it }
            val programas = Epg.fromCaches(app, buscados)
            if (programas.isEmpty()) return Result.success()
            val antes = claves(app)
            val frase = Follow.sync(app, buscados, programas)
            val nuevas = (claves(app) - antes).size
            DebugLog.add("GRABA-FONDO: $listas listas revisadas, $nuevas nuevas")
            if (nuevas > 0) LinkJobNotifier.done(app, "Grabar solos: $nuevas por grabar", frase, null)
        } catch (e: Exception) { DebugLog.err("GRABA-FONDO", e) }
        return Result.success()
    }

    private fun claves(c: Context): Set<String> = RecSchedule.autos(c).map { it.url + "|" + it.prog }.toSet()

    companion object {
        private const val NOMBRE = "castv_guia_fondo"
        private const val VIEJA_MS = 6L * 3600_000L

        private fun activo(c: Context) = Follow.enabled(c) && Follow.recording(c)

        /** Deja programada o quita la revisión según los interruptores. Se puede llamar muchas veces. */
        fun ajustar(c: Context) {
            try {
                val wm = WorkManager.getInstance(c.applicationContext)
                if (!activo(c)) { wm.cancelUniqueWork(NOMBRE); return }
                val condiciones = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build()
                val pedido = PeriodicWorkRequest.Builder(GuiaWorker::class.java, 12L, TimeUnit.HOURS)
                    .setConstraints(condiciones)
                    .build()
                wm.enqueueUniquePeriodicWork(NOMBRE, ExistingPeriodicWorkPolicy.KEEP, pedido)
            } catch (e: Exception) { DebugLog.err("GRABA-FONDO programar", e) }
        }
    }
}
