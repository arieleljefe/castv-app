package com.castv.app

import android.content.Context
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [RED-1] Quién puede pedirle videos, canales y el /log al servidor del teléfono.
 * Entran solo este mismo teléfono y las TV que Ariel eligió: la actual y las anteriores, que se recuerdan.
 * Se apaga en Ajustes > Red > Proteger el servidor. Apagado es como antes, abierto a toda la Wi-Fi.
 * Los QR de listas y de respaldo no pasan por aquí porque ya tienen su propia clave.
 */
object NetGuard {
    private const val PREF = "castv"
    private const val KEY_ON = "net_guard"
    private const val KEY_TVS = "net_guard_tvs"
    private const val MAX_TVS = 6

    private val tvs = CopyOnWriteArrayList<String>()
    private val warned = ConcurrentHashMap<String, Long>()
    @Volatile private var loaded = false
    @Volatile private var selfIps: Set<String> = emptySet()
    @Volatile private var selfAt = 0L

    fun isOn(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    fun setOn(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
    }

    /** Deja la dirección sin el nombre de interfaz de las IPv6 y sin el prefijo de las IPv4 disfrazadas. */
    internal fun clean(a: String): String {
        var s = a.trim().lowercase()
        val pct = s.indexOf('%')
        if (pct >= 0) s = s.substring(0, pct)
        if (s.startsWith("::ffff:") && s.indexOf('.') >= 0) s = s.substring(7)
        return s
    }

    /** Parte pura de la decisión, para probarla sin Android. */
    internal fun decide(remote: String, tvList: Collection<String>, selfList: Collection<String>): Boolean {
        val r = clean(remote)
        if (r.isEmpty()) return true
        if (r == "::1" || r.startsWith("127.")) return true
        if (tvList.contains(r)) return true
        return selfList.contains(r)
    }

    fun allow(ctx: Context, remote: String, uri: String): Boolean {
        if (!isOn(ctx)) return true
        load(ctx)
        noteTv(ctx, TvController.tvIp)
        if (decide(remote, tvs, self(false))) return true
        if (decide(remote, tvs, self(true))) return true
        warn(clean(remote), uri)
        return false
    }

    /**
     * [DLNA-1a] ¿Es una de las TV elegidas (la actual o una recordada)? A diferencia de [allow], NO depende del interruptor
     * «Proteger el servidor»: la biblioteca del teléfono solo se enseña a TV elegidas, aunque la protección esté apagada.
     */
    fun isKnownTv(ctx: Context, remote: String): Boolean {
        load(ctx)
        noteTv(ctx, TvController.tvIp)
        val r = clean(remote)
        return r.isNotEmpty() && tvs.contains(r)
    }

    /** [DLNA-1a] Las TV elegidas, para avisarles directamente (sin multicast) al encender y apagar la biblioteca. */
    fun knownTvs(ctx: Context): List<String> {
        load(ctx)
        noteTv(ctx, TvController.tvIp)
        return tvs.toList()
    }

    /** [DLNA-1a] ¿Hay alguna TV elegida? Sin ella no tiene sentido encender la biblioteca. */
    fun hasTvs(ctx: Context): Boolean = knownTvs(ctx).isNotEmpty()

    private fun load(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (!loaded) {
                val saved = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_TVS, "") ?: ""
                for (p in saved.split(',')) {
                    val c = clean(p)
                    if (c.isNotEmpty() && !tvs.contains(c)) tvs.add(c)
                }
                loaded = true
            }
        }
    }

    private fun noteTv(ctx: Context, ip: String?) {
        if (ip == null) return
        val c = clean(ip)
        if (c.isEmpty() || tvs.contains(c)) return
        synchronized(this) {
            if (!tvs.contains(c)) {
                tvs.add(c)
                while (tvs.size > MAX_TVS) tvs.removeAt(0)
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                    .putString(KEY_TVS, tvs.joinToString(",")).apply()
            }
        }
    }

    /** Direcciones del propio teléfono, con una copia guardada unos segundos. [force] la rehace, como mucho cada 2 segundos. */
    private fun self(force: Boolean): Set<String> {
        val now = System.currentTimeMillis()
        val age = now - selfAt
        if (selfIps.isNotEmpty() && ((!force && age < 15_000L) || (force && age < 2_000L))) return selfIps
        val out = HashSet<String>()
        try {
            val en = NetworkInterface.getNetworkInterfaces()
            while (en != null && en.hasMoreElements()) {
                val addrs = en.nextElement().inetAddresses
                while (addrs.hasMoreElements()) {
                    val h = addrs.nextElement().hostAddress
                    if (h != null) out.add(clean(h))
                }
            }
        } catch (e: Exception) {
            DebugLog.err("RED-1 direcciones propias", e)
        }
        selfIps = out
        selfAt = now
        return out
    }

    /** Anota en el /log un rechazo, una vez por minuto y por dirección, para poder diagnosticar. */
    private fun warn(r: String, uri: String) {
        val now = System.currentTimeMillis()
        val last = warned[r]
        if (last != null && now - last < 60_000L) return
        if (warned.size > 50) warned.clear()
        warned[r] = now
        val first = uri.trim('/').substringBefore('/').take(10)
        DebugLog.add("RED-1: rechazado $r, que no es la TV elegida ni este teléfono, pidió /$first")
    }
}
