package com.castv.app

import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

/** [ZAP-1] Cambiar de canal con ⏮ ⏭ mientras un canal de una lista M3U está en el TV.
 *  Guarda en memoria la lista de canales que se veía al mandar el canal (con búsqueda, grupo, ánimo y ocultos
 *  ya aplicados) y la posición actual. No toca el servidor ni lo ya guardado en disco. */
object Zap {
    private class Ctx(val list: List<M3uChannel>, val index: Int)

    @Volatile private var active: Ctx? = null    // la lista del canal que está en el TV
    @Volatile private var pending: Ctx? = null   // la lista del último canal enviado, a la espera de que el TV lo acepte
    @Volatile private var busy = false

    // [CANAL-MINI-1] el canal que está en el TV ahora (lo lee Canales para su barra de abajo). null = ninguno.
    @Volatile var nowTitle: String? = null
    @Volatile var nowUrl: String? = null
        set(v) {   // [ANTERIOR-1] al cambiar de canal en el TV, el que estaba queda como «anterior»
            val old = field
            if (old != null && v != null && old != v) prevUrl = old
            field = v
        }
    @Volatile var prevUrl: String? = null   // [ANTERIOR-1] enlace del canal que estaba en el TV antes del actual (solo en memoria)

    // ------------------------------------------------- [ZAP-2] ⏮ ⏭ cuando el canal suena en el teléfono
    // La lista va por memoria (no por Intent: una lista grande pasaría el límite de ~1 MB) y se entrega una sola vez.

    @Volatile private var phoneList: List<M3uChannel>? = null

    /** Se llama al abrir el canal [url] en el teléfono, con [shown] como lista visible. */
    fun rememberPhone(shown: List<M3uChannel>, url: String) {
        phoneList = if (shown.size > 1 && shown.any { it.url == url }) ArrayList(shown) else null
    }

    /** El reproductor del teléfono recoge la lista (y se borra, para no pegarla a otra reproducción). null si no hay. */
    fun takePhoneChannels(url: String?): List<M3uChannel>? {
        val l = phoneList
        phoneList = null
        return if (l != null && url != null && l.size > 1 && l.any { it.url == url }) l else null
    }

    /** Se llama al mandar [current] al TV con [shown] como lista visible. */
    fun remember(shown: List<M3uChannel>, current: M3uChannel) {
        val i = shown.indexOfFirst { it.url == current.url }
        pending = if (i >= 0 && shown.size > 1) Ctx(ArrayList(shown), i) else null
    }

    /** Se llama cuando el TV acepta un canal ([title]): si es el último enviado desde una lista, esa lista pasa a ser la activa. */
    fun confirm(title: String) {
        val p = pending ?: return
        if (p.list[p.index].name == title) { active = p; pending = null }
    }

    // ------------------------------------------------- [ZAP-RAPIDO-1] comprobar antes el canal anterior y el siguiente

    private const val READY_MS = 60_000L   // cuánto vale una comprobación hecha por adelantado
    private val ready = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val checking = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Solo con Wi-Fi o cable sin uso medido. Ante la duda, no. */
    private fun freeNetwork(ctx: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 23) return false
        return try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null &&
                (caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)) &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (e: Exception) { false }
    }

    /** Comprueba por detrás los vecinos favoritos del canal activo. No marca fallos: eso solo al enviar de verdad. */
    fun preload(ctx: Context) {
        val a = active ?: return
        val app = ctx.applicationContext
        thread {
            try {
                Thread.sleep(8_000)   // deja que el TV arranque el canal actual sin competir
                if (active !== a || !freeNetwork(app)) return@thread
                val favs = Store.chFavs()
                for (delta in intArrayOf(1, -1)) {
                    val c = a.list[Math.floorMod(a.index + delta, a.list.size)]
                    if (c.url == a.list[a.index].url || !favs.contains(c.url)) continue
                    if (!c.url.substringBefore('?').lowercase().endsWith(".m3u8")) continue
                    if (!checking.add(c.url)) continue
                    try {
                        val t0 = System.currentTimeMillis()
                        val why = MediaServer.probeLive(c.url)
                        if (why == null) ready[c.url] = System.currentTimeMillis() else ready.remove(c.url)
                        DebugLog.add("ZAP-RAPIDO: ${c.name}: ${why ?: "listo"} (${System.currentTimeMillis() - t0} ms)")
                    } finally {
                        checking.remove(c.url)
                    }
                }
            } catch (e: Exception) {
                DebugLog.add("ZAP-RAPIDO: ${e.message}")
            }
        }
    }

    /** true si [url] se comprobó hace poco; sirve una sola vez. */
    private fun takeReady(url: String): Boolean {
        val at = ready.remove(url) ?: return false
        return System.currentTimeMillis() - at < READY_MS
    }

    /** true si lo que suena en el TV es el canal de la lista activa y hay a dónde cambiar. */
    fun matches(title: String?): Boolean {
        val a = active ?: return false
        return title != null && a.list.size > 1 && a.list[a.index].name == title
    }

    /** Cambia al canal vecino ([delta] = +1 siguiente, -1 anterior; da la vuelta). Si un canal no se puede preparar,
     *  prueba el siguiente (máx. 5). [onResult] se llama desde un hilo de fondo: canal nuevo (o null) y un mensaje. */
    fun zap(ctx: Context, delta: Int, onResult: (M3uChannel?, String) -> Unit) {
        val a = active ?: return
        if (busy) return
        busy = true
        thread {
            try {
                var i = a.index
                var tries = 0
                while (tries < 5) {
                    tries++
                    i = Math.floorMod(i + delta, a.list.size)
                    if (i == a.index) break
                    val c = a.list[i]
                    val why = send(ctx, c)
                    if (why == null) {
                        active = Ctx(a.list, i)
                        pending = null
                        Store.countChannel(c)   // [TOP-CANALES-1]
                        preload(ctx)   // [ZAP-RAPIDO-1]
                        onResult(c, "📺 ${c.name}")
                        return@thread
                    }
                    DebugLog.add("ZAP: ${c.name}: $why")
                    onResult(null, "⚠️ ${c.name} no se puede preparar, probando el siguiente")
                }
                onResult(null, "❌ No pude cambiar de canal")
            } finally {
                busy = false
            }
        }
    }

    /** Manda [c] al TV con la misma lógica que M3uActivity.sendToTv. null = listo; si no, el motivo. */
    private fun send(ctx: Context, c: M3uChannel): String? = sendUrl(ctx, c.name, c.url)

    /** [AVISO-TV-1] Manda un canal suelto (nombre y enlace) al TV, sin lista para ⏮ ⏭. null = listo; si no, el motivo.
     *  Debe llamarse desde un hilo de fondo. */
    fun sendUrl(ctx: Context, name: String, url: String, tryAlt: Boolean = true): String? {
        if (TvController.tvIp == null) return "TV no encontrado todavía"
        val hls = url.substringBefore('?').lowercase().endsWith(".m3u8")
        val phoneIp = CastvNet.localIpAddress(TvController.tvIp)
        val live = hls && phoneIp != null
        val t0 = System.currentTimeMillis()
        val prepared = live && takeReady(url)   // [ZAP-RAPIDO-1]
        if (live && !prepared) {
            val why = MediaServer.probeLive(url)
            if (why != null) {
                Store.markChFail(url)   // [FUENTES-1]
                // [AUTO-FUENTE-1] si este canal no se prepara, se prueba otra fuente del mismo nombre antes de rendirse
                if (tryAlt) {
                    val alt = AltSource.firstWorking(ctx, name, url)
                    if (alt != null) {
                        DebugLog.add("AUTO-FUENTE: $name: uso otra fuente (${alt.name})")
                        val r = sendUrl(ctx, name, alt.url, false)
                        if (r == null) return null
                    }
                }
                return why
            }
        }
        ctx.sendBroadcast(Intent(MainActivity.ACT_STOP_LOCAL).setPackage(ctx.packageName))   // [LOCAL-1]
        val mime = if (live) "video/mp2t" else if (hls) "application/vnd.apple.mpegurl" else "video/mp4"
        val toTv = if (phoneIp == null) url else if (live) TvSend.liveUrl(phoneIp, url) else TvSend.relayUrl(phoneIp, url, hls)
        DebugLog.add("ZAP: $url -> $toTv")
        val t1 = System.currentTimeMillis()
        val ok = TvController.setUriAndPlay(toTv, name, mime, false)
        DebugLog.add("ZAP-RAPIDO: preparar ${t1 - t0} ms${if (prepared) " (adelantado)" else ""}, TV ${System.currentTimeMillis() - t1} ms")
        if (!ok) return "El TV no aceptó el canal"
        Store.markChOk(url)   // [FUENTES-1]
        ctx.sendBroadcast(Intent(MainActivity.ACT_CHANNEL_ON_TV).setPackage(ctx.packageName)
            .putExtra("title", name).putExtra("live", live).putExtra("url", url))   // [NOW-1] [FAV-REPRO-3]
        return null
    }
}
