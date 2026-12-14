package com.castv.app

import android.webkit.CookieManager
import java.net.HttpURLConnection
import java.net.URL

/** [NAV-TV-2] Lo que el navegador mandó al pedir un video, para que el relay del teléfono pida lo mismo al bajarlo para la TV.
 *  Muchos sitios de video rechazan un pedido sin `Referer` (la página o el reproductor que lo pidió), sin las cookies del sitio o
 *  con otro `User-Agent`. Solo se guarda en memoria y NUNCA se escribe en el /log (R9). Las cookies y las cabeceras van solo a pedidos
 *  del mismo sitio que el video o que el reproductor (ej. `cdn.sitio.com` y `sitio.com`), nunca a otros. */
object NavHeaders {
    private class Seen(val referer: String?, val origin: String?)
    private class Active(val sites: Set<String>, val referer: String?, val origin: String?, val ua: String?)

    /** Los últimos 40 videos que pidió el navegador, con el Referer y el Origin de ese pedido. */
    private val seen = object : LinkedHashMap<String, Seen>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>?): Boolean = size > 40
    }

    @Volatile private var active: Active? = null

    /** Corre en un hilo del WebView: anota con qué Referer y Origin pidió el navegador el video [url]. */
    fun noteSeen(url: String, referer: String?, origin: String?) {
        if (referer.isNullOrEmpty() && origin.isNullOrEmpty()) return
        synchronized(seen) { seen[url] = Seen(referer, origin) }
    }

    /** Se llama justo antes de mandar [videoUrl] a la TV: deja listas las cabeceras que el relay usará con ese sitio.
     *  Si el navegador no mostró el Referer de ese video se usa la dirección de la página ([pageUrl]). */
    fun register(videoUrl: String, pageUrl: String?, ua: String?) {
        val s = synchronized(seen) { seen[videoUrl] }
        val referer = (s?.referer ?: pageUrl)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val origin = s?.origin?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val sites = HashSet<String>()
        site(videoUrl)?.let { sites.add(it) }
        site(referer)?.let { sites.add(it) }
        active = Active(sites, referer, origin, ua?.takeIf { it.isNotBlank() })
    }

    /** [DESCARGA-30] Referer y Origin que el navegador mostró al pedir [url] (null si no los anotó). Solo lectura. */
    fun refererFor(url: String): String? = synchronized(seen) { seen[url]?.referer }?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    fun originFor(url: String): String? = synchronized(seen) { seen[url]?.origin }?.takeIf { it.startsWith("http://") || it.startsWith("https://") }

    /** [DESCARGA-30] Como [apply], pero con las cabeceras dadas y SIN tocar las de la TV que esté sonando (no usa ni cambia `active`).
     *  Solo para pedidos al mismo sitio que el video o que la página. */
    fun applyFor(c: HttpURLConnection, url: String?, videoUrl: String, pageUrl: String?, ua: String?) {
        if (url == null) return
        try {
            val s = site(url) ?: return
            if (s != site(videoUrl) && s != site(pageUrl)) return
            (refererFor(videoUrl) ?: pageUrl)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { c.setRequestProperty("Referer", it) }
            originFor(videoUrl)?.let { c.setRequestProperty("Origin", it) }
            ua?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("User-Agent", it) }
            val ck = CookieManager.getInstance().getCookie(url)
            if (!ck.isNullOrEmpty()) c.setRequestProperty("Cookie", ck)
        } catch (e: Exception) { }
    }

    /** Agrega a [c] (un pedido a [url]) lo que mandó el navegador, solo si [url] es del mismo sitio. Siempre después de las cabeceras de siempre. */
    fun apply(c: HttpURLConnection, url: String?) {   // [NAV-TV-2b] url puede ser null (el relay lo recibe como String?)
        if (url == null) return
        val a = active ?: return
        try {
            val s = site(url) ?: return
            if (!a.sites.contains(s)) return
            a.referer?.let { c.setRequestProperty("Referer", it) }
            a.origin?.let { c.setRequestProperty("Origin", it) }
            a.ua?.let { c.setRequestProperty("User-Agent", it) }
            val ck = CookieManager.getInstance().getCookie(url)
            if (!ck.isNullOrEmpty()) c.setRequestProperty("Cookie", ck)
        } catch (e: Exception) { }
    }

    /** Sitio aproximado de una dirección: las dos últimas partes del nombre (tres en casos como `sitio.co.uk`). Una IP se deja entera. */
    fun site(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val h = try { URL(url).host?.lowercase() } catch (e: Exception) { null }
        if (h.isNullOrEmpty()) return null
        if (h.all { it.isDigit() || it == '.' || it == ':' }) return h
        val p = h.split('.')
        if (p.size <= 2) return h
        val last = p[p.size - 1]
        val prev = p[p.size - 2]
        return if (last.length == 2 && prev.length <= 3) p.takeLast(3).joinToString(".") else p.takeLast(2).joinToString(".")
    }
}
