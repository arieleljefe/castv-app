package com.castv.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * [CASA-1a] Reglas al llegar y al salir de casa. «Casa» es la puerta de enlace de la Wi-Fi guardada (sin permiso de ubicación).
 * Se revisa mientras hay una pantalla de CASTV a la vista; con la app cerrada todavía no.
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
    private var fuera = 0
    private val tick = object : Runnable {
        override fun run() {
            try { revisar() } catch (e: Exception) { DebugLog.err("CASA", e) }
            ui.postDelayed(this, 30_000L)
        }
    }

    fun start(c: Context) {
        app = c.applicationContext
        ui.removeCallbacks(tick)
        ui.postDelayed(tick, 2_000L)
    }

    fun stop() { ui.removeCallbacks(tick) }

    private fun red(c: Context): String {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork ?: return ""
        if (cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return ""
        val rutas = cm.getLinkProperties(n)?.routes ?: return ""
        return rutas.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress?.substringBefore('%') }
            .filter { it != "::" && it != "0.0.0.0" }.sorted().joinToString("|")
    }

    private fun revisar() {
        val c = app ?: return
        val p = sp(c)
        val casa = p.getString("casa_red", "") ?: ""
        if (casa.isEmpty()) return
        val ahora = red(c) == casa
        val antes = p.getBoolean("casa_dentro", ahora)
        if (ahora) fuera = 0
        else if (antes && ++fuera < 2) return   // dos revisiones seguidas: un corte corto no es salir
        p.edit().putBoolean("casa_dentro", ahora).apply()
        if (ahora != antes) ejecutar(c, ahora)
    }

    private fun ejecutar(c: Context, llego: Boolean) {
        val k = sp(c).getString(if (llego) "casa_llegar" else "casa_salir", "") ?: ""
        if (k.isEmpty()) return
        DebugLog.add("AUTOMAT: " + (if (llego) "llegada a casa" else "salida de casa") + "; regla «$k»")
        CastvToast.makeText(c, if (llego) "🏠 Llegaste a casa" else "🚶 Saliste de casa", Toast.LENGTH_SHORT).show()
        if (k == "sync") {
            RecUpload.reintentar(c)
            FolderSync.pares(c).filter { it.activo }.forEach { FolderSync.ahora(c, it.id) }
            Thread { try { RespaldoPc.correr(c, false) } catch (e: Exception) { DebugLog.err("CASA respaldo", e) } }.start()
        } else pendiente = k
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
                onChange()
            } else if (i == 3) {
                sp(c).edit().remove("casa_red").remove("casa_dentro").apply()
                pendiente = null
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
