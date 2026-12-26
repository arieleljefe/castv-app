package com.castv.app

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray

/**
 * [SEGUIR-26] «⏰ Seguir programas»: Ariel escribe palabras («Champions», «noticias») y, con la guía ya cargada, la app
 * revisa lo que viene en las próximas 24 h de sus canales favoritos y deja puestos los avisos de [Reminders]
 * (EPG-RECORDA-1) sola.
 *
 * - Solo se crean avisos con [Reminders.add] y se marcan con la palabra que los provocó; los que Ariel puso a mano
 *   (sin esa marca) no se tocan nunca.
 * - Se revisa cada vez que se carga o actualiza la guía en Canales. Un aviso de «Seguir programas» se quita si se
 *   apaga la función, si se quita su palabra, o si la guía nueva ya no trae ese programa. Si Ariel quita uno a mano,
 *   no se vuelve a poner ([dismiss]).
 * - Solo se miran los canales favoritos que la guía cargada cubre (emparejado por `tvg-id` o nombre, como el resto de
 *   la guía); los favoritos de otras listas se revisan cuando se cargue la guía de su lista y sus avisos no se tocan antes.
 * - No se admiten canales Xtream (su enlace lleva usuario y clave, R9). Tope: 10 palabras y 30 avisos automáticos.
 * - Preferencias propias `castv_follow` (fuera de los respaldos). Al reiniciar el teléfono las alarmas se ponen de
 *   nuevo con el mismo [Reminders.rearm] de siempre (ARRANQUE-1).
 */
object Follow {
    private const val PREFS = "castv_follow"
    private const val K_ON = "on"
    private const val K_WORDS = "words"
    private const val K_SKIP = "skip"
    private const val K_REC = "rec"      // [GRABA-PALABRAS-1]
    private const val MIN_FREE = 1024L * 1048576L
    const val MAX_WORDS = 10
    const val MAX_AUTO = 30
    private const val HORIZON_MS = 24L * 3600_000L

    private class Want(val c: M3uChannel, val p: Epg.Prog, val word: String)

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = sp(ctx).getBoolean(K_ON, false)

    /** Enciende o apaga. Al apagar se quitan los avisos que puso esta función (los de mano no). */
    @Synchronized
    fun setEnabled(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_ON, on).apply()
        if (!on) clearAuto(ctx)
        GuiaWorker.ajustar(ctx)   // [GRABA-FONDO-1]
    }

    /** [GRABA-PALABRAS-1] «Grabar solos» los programas que coinciden. Apagado de fábrica. */
    fun recording(ctx: Context): Boolean = sp(ctx).getBoolean(K_REC, false)

    @Synchronized
    fun setRecording(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean(K_REC, on).apply()
        if (!on) clearRecs(ctx)
        GuiaWorker.ajustar(ctx)   // [GRABA-FONDO-1]
    }

    private fun clearRecs(ctx: Context, word: String? = null) {
        for (x in RecSchedule.autos(ctx)) if (word == null || x.word == word) RecSchedule.cancel(ctx, x.id, false)
    }

    fun words(ctx: Context): List<String> {
        val out = ArrayList<String>()
        try {
            val arr = JSONArray(sp(ctx).getString(K_WORDS, "[]"))
            for (i in 0 until arr.length()) {
                val w = arr.optString(i, "").trim()
                if (w.isNotEmpty()) out.add(w)
            }
        } catch (e: Exception) { DebugLog.add("SEGUIR-26: no se pudo leer las palabras (" + e.javaClass.simpleName + ")") }
        return out
    }

    private fun saveWords(ctx: Context, l: List<String>) {
        val arr = JSONArray()
        for (w in l) arr.put(w)
        sp(ctx).edit().putString(K_WORDS, arr.toString()).apply()
    }

    /** Añade una palabra. Devuelve null si entró o el motivo si no (muy corta, repetida o ya hay 10). */
    @Synchronized
    fun addWord(ctx: Context, raw: String): String? {
        val w = raw.trim().replace(Regex("\\s+"), " ").take(40)
        if (Epg.fold(w).length < 2) return "Escribe al menos 2 letras"
        val l = words(ctx).toMutableList()
        if (l.any { Epg.fold(it) == Epg.fold(w) }) return "Esa palabra ya está"
        if (l.size >= MAX_WORDS) return "Máximo $MAX_WORDS palabras"
        l.add(w)
        saveWords(ctx, l)
        return null
    }

    /** Quita la palabra y, al momento, los avisos que ella había puesto. */
    @Synchronized
    fun removeWord(ctx: Context, w: String) {
        saveWords(ctx, words(ctx).filter { it != w })
        clearRecs(ctx, w)
        for (o in Reminders.autos(ctx)) {
            if (o.optString("w") == w) Reminders.remove(ctx, o.optString("url"), o.optLong("start", 0L), false)
        }
    }

    private fun clearAuto(ctx: Context) {
        clearRecs(ctx)
        for (o in Reminders.autos(ctx)) Reminders.remove(ctx, o.optString("url"), o.optLong("start", 0L), false)
    }

    // ------------------------------------------------------------ Avisos que Ariel quitó a mano

    private fun skipKey(url: String, start: Long) = url.hashCode().toString() + "|" + start

    private fun skipped(ctx: Context): MutableSet<String> {
        val out = HashSet<String>()
        try {
            val arr = JSONArray(sp(ctx).getString(K_SKIP, "[]"))
            for (i in 0 until arr.length()) out.add(arr.getString(i))
        } catch (e: Exception) { }
        return out
    }

    /** Ariel quitó a mano un aviso que había puesto esta función: no se vuelve a poner ese mismo programa. */
    @Synchronized
    fun dismiss(ctx: Context, url: String, start: Long) {
        try {
            val old = System.currentTimeMillis() - 2 * 3600_000L
            val l = skipped(ctx).filter { (it.substringAfter('|').toLongOrNull() ?: 0L) >= old }.toMutableList()
            l.add(skipKey(url, start))
            val arr = JSONArray()
            for (x in l.takeLast(200)) arr.put(x)
            sp(ctx).edit().putString(K_SKIP, arr.toString()).apply()
        } catch (e: Exception) { DebugLog.add("SEGUIR-26: no se pudo anotar el aviso quitado (" + e.javaClass.simpleName + ")") }
    }

    // ------------------------------------------------------------ Revisar la guía

    /**
     * Revisa [favs] contra la guía cargada y deja los avisos al día. Llamar desde un hilo aparte (lee la guía y
     * programa alarmas). Con [guia] (enlace del canal → programas) se usa esa en lugar de la cargada [GRABA-FONDO-1]. Devuelve una frase corta para avisar a Ariel (también va al `/log`, sin enlaces ni títulos, R9).
     */
    @Synchronized
    fun sync(ctx: Context, favs: List<M3uChannel>, guia: Map<String, List<Epg.Prog>>? = null): String {
        val app = ctx.applicationContext
        if (!enabled(app)) return "Seguir programas está apagado"
        GuiaWorker.ajustar(app)   // quien ya lo tenía encendido queda programado al cargar la guía
        val ws = words(app)
        // una palabra quitada (por otra vía) ya no sostiene sus avisos
        for (o in Reminders.autos(app)) {
            if (!ws.contains(o.optString("w"))) Reminders.remove(app, o.optString("url"), o.optLong("start", 0L), false)
        }
        for (x in RecSchedule.autos(app)) if (!ws.contains(x.word)) RecSchedule.cancel(app, x.id, false)
        if (ws.isEmpty()) return "Añade una palabra para seguir"
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) {
            DebugLog.add("SEGUIR-26: notificaciones apagadas, no se ponen avisos")
            return "Activa las notificaciones de CASTV para recibir los avisos"
        }
        val folded = ws.map { Epg.fold(it) }
        val now = System.currentTimeMillis()
        val skip = skipped(app)
        val checked = HashSet<String>()          // favoritos que la guía cubre (se pudieron revisar)
        val wanted = LinkedHashMap<String, Want>()
        for (c in favs) {
            if (Xtream.isXtream(c.url)) continue                 // R9: enlace con usuario y clave
            if (if (guia != null) !guia.containsKey(c.url) else !Epg.covers(c)) continue
            checked.add(c.url)
            for (p in if (guia != null) guia[c.url].orEmpty() else Epg.upcoming(c, 400)) {
                if (p.start <= now || p.start > now + HORIZON_MS) continue
                val t = Epg.fold(p.title)
                val i = folded.indexOfFirst { it.isNotEmpty() && t.contains(it) }
                if (i < 0) continue
                val k = c.url + "|" + p.start
                if (skip.contains(skipKey(c.url, p.start))) continue
                if (!wanted.containsKey(k)) wanted[k] = Want(c, p, ws[i])
            }
        }
        if (checked.isEmpty()) {
            DebugLog.add("SEGUIR-26: la guía cargada no cubre ningún favorito")
            return "La guía cargada no trae programas de tus favoritos"
        }
        // los avisos automáticos de canales revisados que la guía ya no trae
        var removed = 0
        for (o in Reminders.autos(app)) {
            val url = o.optString("url")
            val st = o.optLong("start", 0L)
            if (checked.contains(url) && !wanted.containsKey(url + "|" + st)) {
                Reminders.remove(app, url, st, false)
                removed++
            }
        }
        // los que faltan, del más cercano al más lejano, hasta el tope
        var autoCount = Reminders.autos(app).size
        var added = 0
        var capped = false
        for (w in wanted.values.sortedBy { it.p.start }) {
            if (Reminders.has(app, w.c.url, w.p.start)) continue   // ya hay uno (a mano o automático)
            if (autoCount >= MAX_AUTO) { capped = true; break }
            if (Reminders.add(app, w.c.name, w.c.url, w.p.title, w.p.start, w.word)) { added++; autoCount++ }
        }
        DebugLog.add("SEGUIR-26: ${checked.size} favoritos revisados, ${wanted.size} coinciden, +$added −$removed, " +
            "$autoCount avisos automáticos" + (if (capped) " (tope $MAX_AUTO)" else ""))
        val rec = if (recording(app)) syncRecs(app, checked, wanted, skip) else ""
        val tot = Reminders.autos(app).size
        return rec + when {
            capped -> "⏰ $tot avisos puestos (tope de $MAX_AUTO)"
            tot == 0 -> "No hay programas con tus palabras en las próximas 24 h"
            added > 0 -> "⏰ +$added avisos nuevos ($tot en total)"
            else -> "⏰ $tot avisos al día"
        }
    }

    /** [GRABA-PALABRAS-1] Programa las grabaciones de lo que coincide, de lo más cercano a lo más lejano, sin pisar ninguna. */
    private fun syncRecs(app: Context, checked: Set<String>, wanted: Map<String, Want>, skip: Set<String>): String {
        // las que la guía nueva ya no trae
        for (x in RecSchedule.autos(app)) {
            if (checked.contains(x.url) && !wanted.containsKey(x.url + "|" + x.prog)) RecSchedule.cancel(app, x.id, false)
        }
        val free = try { android.os.StatFs(android.os.Environment.getDataDirectory().path).availableBytes }
            catch (e: Exception) { Long.MAX_VALUE }
        if (free < MIN_FREE) {
            clearRecs(app)
            DebugLog.add("GRABA-PALABRAS: poco espacio, no se programa")
            return "⚠ Sin grabar: quedan ${Espacio.texto(free)} (hace falta 1 GB). "
        }
        var left = 0
        for (w in wanted.values.sortedBy { it.p.start }) {
            if (skip.contains(skipKey("rec:" + w.c.url, w.p.start))) continue
            if (RecSchedule.autos(app).any { it.url == w.c.url && it.prog == w.p.start }) continue
            val now = System.currentTimeMillis()
            val at = if (w.p.start - 60_000L > now + 5_000L) w.p.start - 60_000L else w.p.start
            if (at <= now) continue
            // un minuto antes y dos después, máximo 4 horas
            val end = w.p.stop + 120_000L
            val mins = ((end - at + 59_999L) / 60_000L).toInt().coerceIn(1, 240)
            if (!RecSchedule.scheduleAuto(app, w.c.url, w.c.name, at, mins, w.word, w.p.start)) left++
        }
        val n = RecSchedule.autos(app).size
        DebugLog.add("GRABA-PALABRAS: $n programadas, $left sin sitio, libre ${Espacio.texto(free)}")
        return "⏺ $n por grabar" + (if (left > 0) " ($left se pisan o no caben)" else "") + ". "
    }
}
