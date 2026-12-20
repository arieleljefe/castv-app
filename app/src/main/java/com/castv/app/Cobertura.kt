package com.castv.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import com.castv.app.CoberturaLogica.Punto
import com.castv.app.CoberturaLogica.Red

/**
 * [COBERTURA-1] Mi red › «📶 Mapa de cobertura»: un punto por cuarto con la señal, la velocidad del enlace y la latencia al router
 * (usa el mismo medidor de `NetMeter`), y «Canales de Wi-Fi», que mira las redes de alrededor y dice qué canal está menos cargado.
 * Los puntos se guardan en `castv_cobertura` (clave `data`) y se quedan en este teléfono: no entran en el respaldo. Nada sale a internet.
 * Ver las redes de alrededor pide el permiso de ubicación (Android lo exige); no se guardan sus nombres ni la posición. Nada al `/log` con nombres (R9).
 */
object Cobertura {
    private fun prefs(c: Context) = c.getSharedPreferences("castv_cobertura", Context.MODE_PRIVATE)

    private fun leer(c: Context): MutableList<Punto> {
        val out = ArrayList<Punto>()
        try {
            val arr = JSONArray(prefs(c).getString("data", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val n = o.optString("c")
                if (n.isEmpty()) continue
                out.add(Punto(n, o.optInt("r", -100), o.optInt("l", 0), o.optString("b"), o.optLong("m", -1L), o.optInt("x", -1), o.optLong("h", 0L)))
            }
        } catch (e: Exception) { DebugLog.err("COBERTURA leer", e) }
        return out
    }

    private fun guardar(c: Context, ps: List<Punto>) {
        try {
            val arr = JSONArray()
            for (p in ps) arr.put(JSONObject().put("c", p.cuarto).put("r", p.rssi).put("l", p.linkMbps).put("b", p.banda).put("m", p.medianaMs).put("x", p.perdidaPct).put("h", p.hora))
            prefs(c).edit().putString("data", arr.toString()).apply()
        } catch (e: Exception) { DebugLog.err("COBERTURA guardar", e) }
    }

    @Synchronized fun todos(c: Context): List<Punto> = leer(c)

    /** 0 = punto nuevo · 1 = reemplazó el de ese cuarto · 2 = lleno. */
    @Synchronized fun guardarPunto(c: Context, p: Punto): Int {
        val l = leer(c)
        return CoberturaLogica.ponerPunto(l, p).also { if (it != 2) guardar(c, l) }
    }

    @Synchronized fun quitar(c: Context, cuarto: String) {
        val l = leer(c)
        if (CoberturaLogica.quitarPunto(l, cuarto)) guardar(c, l)
    }

    @Synchronized fun borrarTodo(c: Context) { prefs(c).edit().remove("data").apply() }

    /** Mide aquí (unos 5 s, fuera del hilo principal). null = sin Wi-Fi o cancelado. */
    fun medir(ctx: Context, cuarto: String, cancelled: () -> Boolean, onProgress: (String) -> Unit): Punto? {
        val res = NetMeter.run(ctx, cancelled, onProgress)
        if (cancelled()) return null
        val w = res.wifi ?: return null
        val r = res.router
        val mediana = if (r != null && r.samples.isNotEmpty()) r.median else -1L
        val perdida = if (r != null && r.samples.isNotEmpty()) r.lossPct else -1
        DebugLog.add("COBERTURA: punto medido " + w.rssi + " dBm " + w.band + " " + w.linkMbps + " Mbps router " + (if (mediana < 0) "sin medir" else mediana.toString() + " ms"))
        return Punto(CoberturaLogica.limpiarNombre(cuarto), w.rssi, w.linkMbps, w.band, mediana, perdida, System.currentTimeMillis())
    }

    fun hayPermiso(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Las redes de alrededor (solo frecuencia y señal). null = falta el permiso. Tarda unos 4 s; llamar fuera del hilo principal. */
    @SuppressLint("MissingPermission")
    fun escanear(ctx: Context): List<Red>? {
        if (!hayPermiso(ctx)) return null
        return try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val lanzado = wm.startScan()
            try { Thread.sleep(if (lanzado) 3500L else 300L) } catch (e: InterruptedException) { }
            wm.scanResults.map { Red(it.frequency, it.level) }
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            DebugLog.err("COBERTURA escanear", e)
            emptyList()
        }
    }
}
