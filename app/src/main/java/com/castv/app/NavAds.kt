package com.castv.app

import android.content.Context

/** [NAV-ADS-1a] Bloqueo de peticiones a dominios de anuncios y rastreadores conocidos en el Navegador.
 *  La lista va dentro de la app: no se consulta ningún servidor ni sale el historial del teléfono. */
object NavAds {
    private const val PREF = "castv"
    private const val KEY_ON = "nav_ads"
    private const val KEY_ALLOW = "nav_ads_allow"

    // Sin imasdk.googleapis.com ni redes de video: bloquearlos deja reproductores en negro.
    private val DOMAINS = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com", "amazon-adsystem.com",
        "adnxs.com", "adsrvr.org", "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com",
        "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "mgid.com", "revcontent.com",
        "smartadserver.com", "advertising.com", "adform.net", "bidswitch.net", "33across.com",
        "sharethrough.com", "triplelift.com", "indexww.com", "lijit.com", "sovrn.com", "teads.tv",
        "moatads.com", "scorecardresearch.com", "quantserve.com", "hotjar.com", "mixpanel.com",
        "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "hilltopads.net", "clickadu.com", "adcash.com",
        "onclickads.net", "onclkds.com", "highperformanceformat.com", "profitablecpmrate.com",
        "connect.facebook.net", "analytics.tiktok.com", "ads-twitter.com", "static.ads-twitter.com")

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isOn(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ON, true)

    fun setOn(ctx: Context, on: Boolean) { sp(ctx).edit().putBoolean(KEY_ON, on).apply() }

    fun allowed(ctx: Context): Set<String> = sp(ctx).getStringSet(KEY_ALLOW, null)?.toSet() ?: emptySet()

    fun setAllowed(ctx: Context, site: String, allow: Boolean) {
        val s = HashSet(allowed(ctx))
        if (allow) s.add(site) else s.removeAll { under(site, it) }
        sp(ctx).edit().putStringSet(KEY_ALLOW, s).apply()
    }

    /** Sitio de una dirección, sin «www.»; vacío si no se puede leer. */
    fun site(url: String): String = try {
        (java.net.URI(url.substringBefore('?').substringBefore('#').replace(" ", "%20")).host ?: "").lowercase().removePrefix("www.")
    } catch (e: Exception) { "" }

    internal fun under(host: String, domain: String): Boolean = host == domain || host.endsWith(".$domain")

    /** Parte pura: ¿[host] es de la lista? Redes locales y TVs nunca están en ella (solo hay dominios públicos). */
    internal fun listed(ctx: Context, host: String): Boolean {
        val domains = current(ctx).domains
        var h = host.lowercase()
        while (h.contains('.')) {
            if (h in domains) return true
            h = h.substringAfter('.')
        }
        return false
    }

    // ===== [NAV-ADS-1b] Huecos (cosmético) y lista actualizable =====
    private const val LIST_URL = "https://raw.githubusercontent.com/arieleljefe/castv-app/main/listas/anuncios.txt"
    private const val FILE = "nav_ads.txt"
    private const val PREV = "nav_ads.prev"
    private val SELECTORS = listOf("""ins.adsbygoogle""", """.adsbygoogle""", """[id^="google_ads_iframe"]""", """[id^="div-gpt-ad"]""", """[data-ad-slot]""", """[data-ad-client]""", """.ad-banner""", """.ad-slot""", """.advertisement""", """[id^="taboola-"]""", """.trc_related_container""", """.OUTBRAIN""", """iframe[src*="doubleclick.net"]""", """iframe[src*="googlesyndication.com"]""")
    // Una lista descargada nunca puede bloquear estos (ni un dominio que los contenga)
    private val PROTECTED = listOf("googlevideo.com", "youtube.com", "ytimg.com", "imasdk.googleapis.com", "gstatic.com",
        "www.google.com", "cloudfront.net", "akamaized.net", "akamaihd.net", "fastly.net", "cloudflare.com", "jsdelivr.net")
    private val DOMAIN_OK = Regex("([a-z0-9-]+\\.)+[a-z]{2,}")

    class Lista(val date: String, val domains: Set<String>, val selectors: List<String>)

    @Volatile private var lista: Lista? = null

    /** Lee una lista; null si no sirve (sin fecha o con menos de 10 dominios válidos). */
    internal fun parse(text: String): Lista? {
        var date = ""
        val doms = HashSet<String>()
        val sels = ArrayList<String>()
        for (raw in text.lines()) {
            val l = raw.trim()
            if (l.startsWith("# fecha:")) date = l.substringAfter(':').trim().take(20)
            else if (l.startsWith("##")) {
                val c = l.substring(2).trim()
                if (safeSelector(c) && sels.size < 300) sels.add(c)
            } else if (l.isNotEmpty() && !l.startsWith("#")) {
                val d = l.lowercase()
                if (DOMAIN_OK.matches(d) && PROTECTED.none { under(it, d) || under(d, "googlevideo.com") }) doms.add(d)
            }
        }
        return if (date.isEmpty() || doms.size < 10) null else Lista(date, doms, sels)
    }

    private fun safeSelector(c: String): Boolean {
        val low = c.lowercase()
        return c.length in 2..200 && c.none { it in "{}<@\\" } && c.any { it in ".#[" } &&
            !low.contains("video") && !low.contains("player") && !low.startsWith("html") && !low.startsWith("body")
    }

    /** La lista en uso: la descargada si sirve; si no, la de fábrica. */
    private fun current(ctx: Context): Lista {
        lista?.let { return it }
        val saved = try {
            val f = java.io.File(ctx.filesDir, FILE)
            if (f.exists()) parse(f.readText()) else null
        } catch (e: Exception) { null }
        return (saved ?: Lista("", DOMAINS, SELECTORS)).also { lista = it }
    }

    fun listDate(ctx: Context): String = current(ctx).date.ifEmpty { "de fábrica" }

    fun hasDownloaded(ctx: Context): Boolean = java.io.File(ctx.filesDir, FILE).exists()

    /** Baja la lista (llamar fuera del hilo principal). Solo descarga: no envía nada del historial. */
    fun update(ctx: Context): String = try {
        val c = java.net.URL(LIST_URL).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        try {
            if (c.responseCode != 200) "No se pudo bajar la lista (" + c.responseCode + ")"
            else {
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                c.inputStream.use { ins ->
                    while (out.size() <= 200_000) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n) }
                }
                val text = String(out.toByteArray(), Charsets.UTF_8)
                val nueva = if (out.size() > 200_000) null else parse(text)
                if (nueva == null) "La lista bajada no sirve: se queda la actual"
                else {
                    val f = java.io.File(ctx.filesDir, FILE)
                    if (f.exists() && f.readText() == text) "Ya tienes la última lista"
                    else {
                        if (f.exists()) f.copyTo(java.io.File(ctx.filesDir, PREV), true)
                        else java.io.File(ctx.filesDir, PREV).delete()
                        f.writeText(text)
                        lista = nueva
                        DebugLog.add("NAV-ADS: lista " + nueva.date + " (" + nueva.domains.size + " dominios)")
                        "Lista actualizada: " + nueva.date
                    }
                }
            }
        } finally { c.disconnect() }
    } catch (e: Exception) { "No se pudo bajar la lista" }

    /** Vuelve a la lista anterior; si no hay, a la de fábrica. */
    fun rollback(ctx: Context): String {
        val f = java.io.File(ctx.filesDir, FILE)
        val p = java.io.File(ctx.filesDir, PREV)
        if (p.exists()) { p.copyTo(f, true); p.delete() } else f.delete()
        lista = null
        return "Lista en uso: " + listDate(ctx)
    }

    /** JavaScript que esconde los huecos, o null si aquí no toca. */
    fun hideScript(ctx: Context, pageSite: String, extraAllowed: Set<String>): String? {
        if (!isOn(ctx) || pageSite.isEmpty() || listed(ctx, pageSite)) return null
        if (extraAllowed.any { under(pageSite, it) } || allowed(ctx).any { under(pageSite, it) }) return null
        val arr = org.json.JSONArray(current(ctx).selectors).toString()
        return "(function(c){var r=document.head||document.documentElement;if(!r)return;" +
            "var s=document.getElementById('castv-ads')||document.createElement('style');s.id='castv-ads';" +
            "s.textContent=c.map(function(x){return x+'{display:none!important}'}).join(' ');r.appendChild(s)})(" + arr + ")"
    }

    fun blocks(ctx: Context, host: String?, pageSite: String, extraAllowed: Set<String>): Boolean {
        val h = host?.lowercase() ?: return false
        if (!isOn(ctx) || !listed(ctx, h)) return false
        if (pageSite.isNotEmpty()) {
            if (listed(ctx, pageSite)) return false   // se está visitando ese sitio a propósito
            if (extraAllowed.any { under(pageSite, it) } || allowed(ctx).any { under(pageSite, it) }) return false
        }
        return true
    }
}
