package com.castv.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * [CASA-1a] Reglas al llegar y al salir de casa. «Casa» es la puerta de enlace de la Wi-Fi guardada (sin permiso de ubicación).
 * Se revisa cada 30 s con CASTV a la vista y,
 * [CASA-1b] con la app cerrada, cada 15 min o más ([CasaJob]).
 */
object CasaReglas {
    private val KEYS = arrayOf("", "video", "music", "channels", "radio", "podcasts", "cameras", "sync")
    private val NAMES = arrayOf("Nada", "Abrir Videos", "Abrir Música", "Abrir Canales", "Abrir Radio", "Abrir Podcasts", "Abrir Cámaras",
        "Ponerse al día (subidas y respaldo)")

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("castv", Context.MODE_PRIVATE)

    /** Sección que [Automations.onTv] tiene que abrir. */
    var pendiente: String? = null

    private val ui = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private val tick = object : Runnable {
        override fun run() {
            try { app?.let { revisar(it, false) } } catch (e: Exception) { DebugLog.err("CASA", e) }
            ui.postDelayed(this, 30_000L)
        }
    }

    fun start(c: Context) {
        app = c.applicationContext
        ui.removeCallbacks(tick)
        ui.postDelayed(tick, 2_000L)
        val p = sp(c)   // [CASA-1b] lo que quedó por abrir con la app cerrada (vale 30 min)
        val k = p.getString("casa_pendiente", "") ?: ""
        if (k.isNotEmpty()) {
            if (System.currentTimeMillis() - p.getLong("casa_cuando", 0L) < 1_800_000L) pendiente = k
            p.edit().remove("casa_pendiente").apply()
        }
        programar(c)
    }

    fun stop() { ui.removeCallbacks(tick) }

    internal fun red(c: Context): String {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork ?: return ""
        if (cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return ""
        val rutas = cm.getLinkProperties(n)?.routes ?: return ""
        return rutas.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress?.substringBefore('%') }
            .filter { it != "::" && it != "0.0.0.0" }.sorted().joinToString("|")
    }

    private const val JOB = 720020

    /** [CASA-1b] Programa la revisión en segundo plano, o la quita si la regla está apagada. */
    fun programar(c: Context) {
        val js = c.getSystemService(Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
        if (sp(c).getString("casa_red", "").isNullOrEmpty()) { js.cancel(JOB); return }
        if (js.allPendingJobs.any { it.id == JOB }) return
        js.schedule(android.app.job.JobInfo.Builder(JOB, android.content.ComponentName(c, CasaJob::class.java))
            .setPeriodic(900_000L).setPersisted(true).build())
    }

    private fun avisar(c: Context, texto: String, k: String) {
        if (CastvToast.pantalla?.get() != null) { CastvToast.makeText(c, texto, Toast.LENGTH_SHORT).show(); return }
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 26)
            nm.createNotificationChannel(android.app.NotificationChannel("castv_casa", "Llegar y salir de casa", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val abrir = android.app.PendingIntent.getActivity(c, JOB,
            android.content.Intent(c, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val n = androidx.core.app.NotificationCompat.Builder(c, "castv_casa")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(texto)
            .setContentText(if (k == "sync") "Poniéndose al día" else "Toca para " + NAMES[KEYS.indexOf(k).coerceAtLeast(0)].replaceFirstChar { it.lowercase() })
            .setContentIntent(abrir).setAutoCancel(true).build()
        try { nm.notify(JOB, n) } catch (e: SecurityException) { DebugLog.err("CASA aviso", e) }
    }

    /** [fondo] = revisión de [CasaJob]: con una basta, porque la siguiente tarda 15 min. */
    fun revisar(c: Context, fondo: Boolean) {
        val p = sp(c)
        val casa = p.getString("casa_red", "") ?: ""
        if (casa.isEmpty()) return
        val ahora = red(c) == casa
        val antes = p.getBoolean("casa_dentro", ahora)
        val fuera = if (ahora) 0 else p.getInt("casa_fuera", 0) + 1
        p.edit().putInt("casa_fuera", fuera).apply()
        if (!ahora && antes && !fondo && fuera < 2) return   // con la app a la vista: un corte corto no es salir
        p.edit().putBoolean("casa_dentro", ahora).apply()
        if (ahora != antes) ejecutar(c, ahora)
    }

    private fun ejecutar(c: Context, llego: Boolean) {
        val k = sp(c).getString(if (llego) "casa_llegar" else "casa_salir", "") ?: ""
        if (k.isEmpty()) return
        DebugLog.add("AUTOMAT: " + (if (llego) "llegada a casa" else "salida de casa") + "; regla «$k»")
        avisar(c, if (llego) "🏠 Llegaste a casa" else "🚶 Saliste de casa", k)
        if (k == "sync") {
            RecUpload.reintentar(c)
            FolderSync.pares(c).filter { it.activo }.forEach { FolderSync.ahora(c, it.id, WebDavLogica.esDav(it.tipo)) }
            Thread { try { RespaldoPc.correr(c, false) } catch (e: Exception) { DebugLog.err("CASA respaldo", e) } }.start()
        } else if (CastvToast.pantalla?.get() != null) pendiente = k
        else sp(c).edit().putString("casa_pendiente", k).putLong("casa_cuando", System.currentTimeMillis()).apply()
    }

    private fun nombre(c: Context, key: String) = NAMES[KEYS.indexOf(sp(c).getString(key, "")).coerceAtLeast(0)]

    fun texto(c: Context): String =
        if (sp(c).getString("casa_red", "").isNullOrEmpty()) "Llegar y salir de casa: apagada"
        else "Al llegar: " + nombre(c, "casa_llegar") + " · Al salir: " + nombre(c, "casa_salir")

    fun dialog(c: Context, onChange: () -> Unit) {
        val hay = !sp(c).getString("casa_red", "").isNullOrEmpty()
        val filas = mutableListOf("Esta Wi-Fi es mi casa")
        if (hay) filas.addAll(listOf("Al llegar: " + nombre(c, "casa_llegar"), "Al salir: " + nombre(c, "casa_salir"), "Apagar"))
        Hojas.lista(c as android.app.Activity, "Llegar y salir de casa", filas.toTypedArray()) { i ->
            if (i == 0) {
                val r = red(c)
                if (r.isNotEmpty()) sp(c).edit().putString("casa_red", r).putBoolean("casa_dentro", true).apply()
                CastvToast.makeText(c, if (r.isEmpty()) "Conéctate primero a la Wi-Fi de tu casa" else "Guardada como tu casa", Toast.LENGTH_LONG).show()
                programar(c)
                onChange()
            } else if (i == 3) {
                sp(c).edit().remove("casa_red").remove("casa_dentro").apply()
                pendiente = null
                programar(c)
                onChange()
            } else elegir(c, if (i == 1) "casa_llegar" else "casa_salir", onChange)
        }
    }

    private fun elegir(c: android.app.Activity, key: String, onChange: () -> Unit) {
        // al salir no se ofrece «Ponerse al día»: los equipos de casa ya no están al alcance
        val n = if (key == "casa_llegar") NAMES.size else NAMES.size - 1
        Hojas.una(c, if (key == "casa_llegar") "Al llegar a casa" else "Al salir de casa", NAMES.copyOf(n).map { it!! }.toTypedArray(),
            KEYS.indexOf(sp(c).getString(key, "")).coerceAtLeast(0)) { i ->
            sp(c).edit().putString(key, KEYS[i]).apply()
            onChange()
        }
    }
}
