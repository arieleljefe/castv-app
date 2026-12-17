package com.castv.app

import java.net.HttpURLConnection
import java.net.URL

/** JUEGOS-PC-1a: reconoce una PC con Sunshine en la red de la casa. Sin pantalla todavia. */
object JuegosPc {
    const val PUERTO = 47989

    data class Pc(val nombre: String, val ocupada: Boolean)

    /** Lee la respuesta de /serverinfo. Devuelve null si no es un servidor de juegos. */
    fun leer(xml: String): Pc? {
        val nombre = etiqueta(xml, "hostname") ?: return null
        val estado = etiqueta(xml, "state") ?: return null
        return Pc(nombre, estado.endsWith("_BUSY"))
    }

    private fun etiqueta(xml: String, tag: String): String? =
        Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

    /** Llamar fuera del hilo principal. */
    fun buscar(ip: String): Pc? {
        var c: HttpURLConnection? = null
        return try {
            c = URL("http://$ip:$PUERTO/serverinfo").openConnection() as HttpURLConnection
            c.connectTimeout = 1500
            c.readTimeout = 1500
            if (c.responseCode != 200) null
            else leer(c.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}
