package com.castv.app

import android.content.Context

/**
 * [APRENDE-27] La calidad «Automática» (CALIDAD-2) aprende de cómo le fue a cada TV a cada hora.
 *
 * - Al cerrarse un canal en vivo enviado a la TV (`MediaServer.LiveHub`), se anota si hubo atascos reales: cuántas veces
 *   hubo que reabrir el origen, con qué calidad iba y a qué hora. Solo cuentan sesiones de 60 s o más.
 * - Si la última medida de [NetMeter] (menos de 30 min) dice que la red de casa estaba bien, el atasco se atribuye al
 *   canal y la sesión NO se anota (no es culpa de la calidad).
 * - Se guarda poco: por TV (su IP), franja de 3 horas y calidad, las últimas 8 sesiones («0» bien, «1» mal) en
 *   `castv_calidad` (fuera de los respaldos, sin enlaces ni nombres de canales, R9).
 * - [adjust]: con «Automática», si con la calidad que toca la mitad o más de las últimas 4+ sesiones de esa TV a esta
 *   franja se atascó, se baja un escalón (y otro, si hace falta). Nunca sube sola ni toca lo que Ariel fija a mano.
 */
object NetLearn {
    private const val PREFS = "castv_calidad"
    private const val KEEP = 8
    private const val MIN_SESSIONS = 4
    private const val MIN_MS = 60_000L
    private val NAMES = arrayOf("Baja", "Media", "Alta")

    @Volatile private var app: Context? = null
    @Volatile var lastNote: String = ""

    /** Lo llama `MediaServer` al abrir un canal (ya tiene contexto). */
    fun init(ctx: Context) { app = ctx.applicationContext }

    // ------------------------------------------------------------ partes puras (sin Android)

    /** Franja de 3 horas (0 a 7) de una hora del día (0 a 23). */
    internal fun slotOf(hour: Int): Int = (hour.coerceIn(0, 23)) / 3

    /** Anota un resultado al final del historial de 8. */
    internal fun push(hist: String, bad: Boolean): String = (hist + (if (bad) "1" else "0")).takeLast(KEEP)

    /** ¿Ese historial pide bajar? Con 4 sesiones o más y la mitad o más mal. */
    internal fun isBad(hist: String): Boolean = hist.length >= MIN_SESSIONS && hist.count { it == '1' } * 2 >= hist.length

    /**
     * Resultado de una sesión: -1 no se anota (corta, sin atascos, o la red estaba bien y el atasco fue del canal),
     * 0 fue bien, 1 se atascó por la red o la calidad.
     */
    internal fun classify(stalls: Int, durationMs: Long, networkOk: Boolean): Int {
        if (durationMs < MIN_MS) return -1
        if (stalls <= 0) return 0
        if (networkOk) return -1
        return if (stalls >= 2) 1 else 0   // un solo atasco suelto no culpa a la calidad
    }

    /** Baja la calidad base mientras su historial diga que se atascó. */
    internal fun lower(base: Int, hists: (Int) -> String): Int {
        var q = base.coerceIn(0, 2)
        while (q > 0 && isBad(hists(q))) q--
        return q
    }

    // ------------------------------------------------------------ guardado

    private fun key(tvIp: String, hour: Int, q: Int) = tvIp.hashCode().toString() + "_" + slotOf(hour) + "_" + q

    private fun hourNow(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)

    /** ¿La última medida reciente de la red de casa estaba bien (TV con casi nada de pérdida y poca latencia)? */
    private fun networkLooksOk(): Boolean {
        val r = NetMeter.last ?: return false
        if (System.currentTimeMillis() - NetMeter.lastAt > 30 * 60_000L) return false
        val tv = r.tv ?: return false
        return tv.samples.isNotEmpty() && tv.lossPct <= 1 && tv.median <= 40
    }

    /** Lo llama el hub al cerrarse: [q] calidad con que iba (0 a 2; -1 = no se sabe), [stalls] reaperturas del origen. */
    @Synchronized
    fun record(q: Int, stalls: Int, durationMs: Long) {
        val ctx = app ?: return
        val ip = TvController.tvIp ?: return
        if (q !in 0..2) return
        val res = classify(stalls, durationMs, networkLooksOk())
        if (res < 0) {
            DebugLog.add("APRENDE-27: sesión no anotada (${durationMs / 1000} s, $stalls atascos)")
            return
        }
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val k = key(ip, hourNow(), q)
        val h = push(sp.getString(k, "") ?: "", res == 1)
        sp.edit().putString(k, h).apply()
        DebugLog.add("APRENDE-27: ${NAMES[q]} a las ${hourNow()} h → " + (if (res == 1) "se atascó" else "bien") + " (historial $h)")
    }

    /** Calidad final de «Automática»: la de [base] (según la red) o más baja si esta TV se atascó antes a esta hora. */
    fun adjust(base: Int): Pair<Int, String> {
        val ctx = app ?: return Pair(base, "")
        val ip = TvController.tvIp ?: return Pair(base, "")
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val hour = hourNow()
        val q = lower(base) { sp.getString(key(ip, hour, it), "") ?: "" }
        if (q == base) { lastNote = ""; return Pair(base, "") }
        val h = sp.getString(key(ip, hour, base), "") ?: ""
        val note = "aprendido: a esta hora la TV se atascó ${h.count { it == '1' }} de ${h.length} veces con ${NAMES[base]}"
        lastNote = note + " → " + NAMES[q]
        return Pair(q, note)
    }

    /** Cuántas sesiones hay anotadas en total (para Ajustes). */
    fun count(ctx: Context): Int =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all.values.sumOf { (it as? String)?.length ?: 0 }

    /** Borra todo lo aprendido. */
    @Synchronized
    fun reset(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        lastNote = ""
        DebugLog.add("APRENDE-27: lo aprendido se borró")
    }
}
