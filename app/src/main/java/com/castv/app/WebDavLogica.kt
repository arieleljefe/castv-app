package com.castv.app

import java.io.ByteArrayInputStream
import java.net.URI
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * [WEBDAV-1] Lógica pura de WebDAV / Nextcloud (sin Android, para probarla): cómo se guarda el tipo de equipo, cómo se arma la
 * dirección de cada archivo y cómo se lee la respuesta de PROPFIND.
 *
 * El tipo de un equipo WebDAV es un texto «dav|s|/remote.php/dav/files/usuario» (s = https, p = http, y la ruta base del servidor).
 * Así viaja tal cual por Mis equipos, el respaldo y «Ver en la TV», que solo lo pasan sin mirarlo.
 */
object WebDavLogica {

    class Fila(val nombre: String, val carpeta: Boolean, val peso: Long)

    private const val PREFIJO = "dav|"

    fun esDav(tipo: String): Boolean = tipo.startsWith(PREFIJO)

    /** Deja la ruta base con «/» delante y sin «/» al final; vacía si no hay. */
    fun rutaBase(r: String): String {
        val t = r.trim().replace('\\', '/').trim('/')
        return if (t.isEmpty()) "" else "/$t"
    }

    fun tipo(https: Boolean, ruta: String): String = PREFIJO + (if (https) "s" else "p") + "|" + rutaBase(ruta)

    fun https(tipo: String): Boolean = tipo.split('|').getOrNull(1) == "s"

    fun ruta(tipo: String): String = tipo.split('|', limit = 3).getOrNull(2) ?: ""

    /** «https://host:puerto/ruta» sin «/» al final. */
    fun baseUrl(host: String, puerto: Int, tipo: String): String =
        (if (https(tipo)) "https://" else "http://") + host + ":" + puerto + ruta(tipo)

    private fun codificar(seg: String): String = URLEncoder.encode(seg, "UTF-8").replace("+", "%20")

    /** Dirección de [path] («/», «/Fotos/a b.jpg») bajo [base]; cada tramo codificado. «/» da la carpeta base con «/» al final. */
    fun url(base: String, path: String): String {
        val segs = path.split('/').filter { it.isNotEmpty() }
        return base.trimEnd('/') + "/" + segs.joinToString("/") { codificar(it) } + (if (segs.isNotEmpty() && path.endsWith("/")) "/" else "")
    }

    private fun decodificarRuta(href: String): String = try { URI(href.trim()).path ?: href } catch (e: Exception) { href }

    /**
     * Lee la respuesta de PROPFIND con profundidad 1. [carpetaPath] = la carpeta pedida («/Fotos»): su propia fila no se lista.
     * [rutaBase] = la ruta base del servidor, que viene delante de cada href. Carpetas primero, por nombre.
     */
    fun leerListado(xml: String, rutaBase: String, carpetaPath: String): List<Fila> {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) { }
        val doc = f.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        val propias = carpetaPath.trim('/')
        val base = rutaBase.trim('/')
        val out = ArrayList<Fila>()
        val respuestas = doc.getElementsByTagNameNS("*", "response")
        for (i in 0 until respuestas.length) {
            val r = respuestas.item(i) as? Element ?: continue
            val href = r.getElementsByTagNameNS("*", "href").item(0)?.textContent ?: continue
            var p = decodificarRuta(href).trim('/')
            if (base.isNotEmpty() && (p == base || p.startsWith("$base/"))) p = p.removePrefix(base).trim('/')
            if (p == propias) continue
            val nombre = p.substringAfterLast('/')
            if (nombre.isEmpty()) continue
            val esCarpeta = r.getElementsByTagNameNS("*", "collection").length > 0
            val peso = r.getElementsByTagNameNS("*", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull() ?: 0L
            out.add(Fila(nombre, esCarpeta, if (esCarpeta) 0L else peso))
        }
        return out.sortedWith(compareBy<Fila>({ !it.carpeta }, { it.nombre.lowercase() }))
    }

    /** Peso de la respuesta de PROPFIND con profundidad 0, o -1. */
    fun leerPeso(xml: String): Long = try {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = true
        try { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (e: Exception) { }
        val doc = f.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
        doc.getElementsByTagNameNS("*", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull() ?: -1L
    } catch (e: Exception) { -1L }

    const val CUERPO_PROPFIND = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:propfind xmlns:d=\"DAV:\"><d:prop>" +
        "<d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"
}
