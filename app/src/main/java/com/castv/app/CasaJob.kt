package com.castv.app

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper

/** [CASA-1b] Revisa la regla de casa con la app cerrada. Deja un minuto para que arranquen las subidas. */
class CasaJob : JobService() {
    private val ui = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        try { CasaReglas.revisar(applicationContext, true) } catch (e: Exception) { DebugLog.err("CASA fondo", e) }
        ui.postDelayed({ jobFinished(params, false) }, 60_000L)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        ui.removeCallbacksAndMessages(null)
        return false
    }
}
