package com.castv.app

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * [CRASH-1] Registro general de cierres inesperados. El registro en memoria (`DebugLog`) se pierde cuando la app se cierra,
 * así que el motivo se guarda en disco ANTES de que el sistema mate el proceso. Se guardan los últimos 5 cierres (hilo, versión,
 * hora y la traza, ya pasada por `DebugLog.redact`: sin usuario, clave ni token de enlaces, R9) y se muestran en
 * Ajustes › Avanzado › Desarrollo › Servidor › «Cierres inesperados» y dentro del informe completo.
 * Además, en Android 11 o más, se listan los cierres que el sistema anotó por su cuenta (no respondía, sin memoria, error nativo),
 * que un manejador de excepciones no puede ver. Convive con [CamCrash] (el de Cámaras): los dos se encadenan.
 */
object CrashLog {
    private const val PREFS = "castv_crashlog"
    private const val KEY = "list"
    const val MAX = 5
    private const val MAX_TEXT = 3500
    private const val STREAK = "seguidos"   // [MODO-SEGURO-1] cierres sin un rato estable entre ellos
    /** [MODO-SEGURO-1] Tiempo a la vista sin cerrarse para dar la app por sana. */
    const val STABLE_MS = 30_000L

    data class Entry(val at: Long, val version: String, val thread: String, val text: String)

    private class Handler(
        private val app: Context,
        private val prev: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try { record(app, t.name, e) } catch (x: Throwable) { /* no estorbar al cierre */ }
            prev?.uncaughtException(t, e)
        }
    }

    @Volatile private var installed = false   // una sola vez por proceso (CamCrash se pone encima del nuestro y no se debe duplicar)

    /** Se llama al abrir cualquier pantalla y al arrancar el servicio; repetirlo no hace nada. */
    @Synchronized
    fun install(ctx: Context) {
        if (installed) return
        try {
            Thread.setDefaultUncaughtExceptionHandler(Handler(ctx.applicationContext, Thread.getDefaultUncaughtExceptionHandler()))
            installed = true
        } catch (e: Exception) { /* sin registro de cierres, la app sigue igual */ }
    }

    private fun record(ctx: Context, thread: String, e: Throwable) {
        val sw = java.io.StringWriter()
        e.printStackTrace(java.io.PrintWriter(sw))
        val text = DebugLog.redact(shorten(sw.toString()))
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = push(decode(sp.getString(KEY, null)), Entry(System.currentTimeMillis(), version(ctx), thread, text), MAX)
        sp.edit().putString(KEY, encode(now)).putInt(STREAK, sp.getInt(STREAK, 0) + 1).commit()
    }

    @Suppress("DEPRECATION")
    private fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    fun list(ctx: Context): List<Entry> = try {
        decode(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    } catch (e: Exception) { emptyList() }

    /** [MODO-SEGURO-1] true si la app se cerró dos veces seguidas. */
    fun needsSafeMode(ctx: Context): Boolean = try {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(STREAK, 0) >= 2
    } catch (e: Exception) { false }

    fun markStable(ctx: Context) {
        try { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(STREAK).apply() } catch (e: Exception) { }
    }

    fun clear(ctx: Context) {
        try { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply() } catch (e: Exception) { }
    }

    /** Cierres que el sistema anotó (Android 11 o más): no respondía, sin memoria, error nativo o error de la app. */
    fun exits(ctx: Context): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val out = ArrayList<String>()
            for (r in am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)) {
                val why = exitName(r.reason)
                if (why == null) continue
                val d = r.description
                out.add(TvMemoria.ago(r.timestamp) + " · " + why + (if (d.isNullOrBlank()) "" else " · " + DebugLog.redact(d.take(160))))
            }
            out
        } catch (e: Throwable) { emptyList() }
    }

    /** Texto para el diálogo y para el informe completo. «ninguno» si no hay nada. */
    fun report(ctx: Context): String {
        val l = list(ctx)
        val x = exits(ctx)
        if (l.isEmpty() && x.isEmpty()) return "ninguno"
        val sb = StringBuilder()
        if (l.isNotEmpty()) sb.append(render(l) { TvMemoria.ago(it) })
        if (x.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("Anotados por Android:\n")
            for (s in x) sb.append("• ").append(s).append('\n')
        }
        return sb.toString().trimEnd()
    }

    // ---- partes sin Android (con pruebas) ----

    /** Nombre del motivo de salida del sistema, o null si no es un cierre inesperado (el usuario cerró la app, etc.). */
    internal fun exitName(reason: Int): String? = when (reason) {
        android.app.ApplicationExitInfo.REASON_ANR -> "no respondía (ANR)"
        android.app.ApplicationExitInfo.REASON_CRASH -> "cierre por error"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "cierre por error nativo"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "el sistema la cerró por falta de memoria"
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "falló al arrancar"
        else -> null
    }

    /** Si la traza es larga se conserva el principio y el final (ahí suele estar «Caused by», la causa real). */
    internal fun shorten(s: String): String {
        if (s.length <= MAX_TEXT) return s
        return s.substring(0, 2300) + "\n…\n" + s.substring(s.length - 1100)
    }

    /** El más nuevo primero y como mucho [max]. */
    internal fun push(old: List<Entry>, e: Entry, max: Int): List<Entry> = (listOf(e) + old).take(max)

    internal fun encode(list: List<Entry>): String {
        val a = JSONArray()
        for (e in list) {
            val o = JSONObject()
            o.put("at", e.at)
            o.put("v", e.version)
            o.put("t", e.thread)
            o.put("x", e.text)
            a.put(o)
        }
        return a.toString()
    }

    internal fun decode(json: String?): List<Entry> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val a = JSONArray(json)
            val out = ArrayList<Entry>()
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                out.add(Entry(o.optLong("at", 0L), o.optString("v", "?"), o.optString("t", "?"), o.optString("x", "")))
            }
            out
        } catch (e: Exception) { emptyList() }
    }

    internal fun render(list: List<Entry>, ago: (Long) -> String): String {
        val sb = StringBuilder()
        for ((i, e) in list.withIndex()) {
            if (i > 0) sb.append('\n')
            sb.append('#').append(i + 1).append(" · ").append(ago(e.at)).append(" · versión ").append(e.version)
                .append(" · hilo ").append(e.thread).append('\n').append(e.text.trimEnd()).append('\n')
        }
        return sb.toString()
    }
}
