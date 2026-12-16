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
    internal fun listed(host: String): Boolean {
        var h = host.lowercase()
        while (h.contains('.')) {
            if (h in DOMAINS) return true
            h = h.substringAfter('.')
        }
        return false
    }

    fun blocks(ctx: Context, host: String?, pageSite: String, extraAllowed: Set<String>): Boolean {
        val h = host?.lowercase() ?: return false
        if (!listed(h) || !isOn(ctx)) return false
        if (pageSite.isNotEmpty()) {
            if (listed(pageSite)) return false   // se está visitando ese sitio a propósito
            if (extraAllowed.any { under(pageSite, it) } || allowed(ctx).any { under(pageSite, it) }) return false
        }
        return true
    }
}
