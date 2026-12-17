package com.castv.app

import android.content.Context
import org.json.JSONObject

/**
 * [COMPAT-TV-2] Perfiles por modelo de TV: una tabla corta con lo probado y los perfiles que se importan de otra persona.
 * Al elegir una TV DLNA se reconoce su modelo por la ficha y se aplica solo. No hay servidor. El perfil que se comparte
 * lleva marca, modelo, protocolo, perfil, receta y resultado de la prueba: nunca IP, nombre, MAC ni claves.
 * La TV de perfil clásico reconocida por su puerto (la de siempre) no se toca.
 */
object TvCompat {
    private const val PREF = "castv_tvcompat"
    private const val PUERTO_CLASICO = 38400
    const val MAX_TEXTO = 2000

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun limpio(s: String): String = s.filter { !it.isISOControl() }.trim().take(80)
    private fun clave(marca: String, modelo: String) = "m_" + marca.trim().lowercase() + "|" + modelo.trim().lowercase()

    /** Perfil anotado para la TV de esta IP ("clasico" o "rapido"), o null. Lo consulta [TvProfile]. */
    fun forzado(ip: String?): String? {
        if (ip.isNullOrEmpty()) return null
        return try { MediaServer.appContext()?.let { prefs(it).getString("ip_$ip", null) } } catch (e: Exception) { null }
    }

    /** Lo probado por CASTV en TVs reales, por marca. La Vidaa clásica ya se reconoce por su puerto y Roku no usa perfil. */
    private fun deTabla(marca: String): String? = if (marca.lowercase().contains("tcl")) "rapido" else null

    fun alElegir(ctx: Context, tv: TvController.Tv, f: TvFicha.Ficha) {
        try {
            if (!f.leida || f.modelo.isBlank()) return
            val guardado = prefs(ctx).getString(clave(f.fabricante, f.modelo), null)?.let { JSONObject(it) }
            val perfil = guardado?.optString("perfil", "")?.ifEmpty { null } ?: deTabla(f.fabricante)
            val e = prefs(ctx).edit()
            if (perfil == null || tv.port == PUERTO_CLASICO) e.remove("ip_" + tv.ip) else e.putString("ip_" + tv.ip, perfil)
            e.apply()
            val receta = guardado?.optString("receta", "base") ?: "base"
            if (tv.port != PUERTO_CLASICO && receta != "base" && TvReceta.porId(receta) != null &&
                TvReceta.aprendida(ctx, tv.ip) == null) TvReceta.guardar(ctx, tv.ip, receta)
            if (perfil != null) DebugLog.add("TV COMPAT: modelo reconocido, perfil $perfil, receta $receta")
        } catch (e: Exception) { DebugLog.err("TV COMPAT aplicar", e) }
    }

    fun olvidar(ctx: Context, ip: String) {
        prefs(ctx).edit().remove("ip_$ip").apply()
    }

    /** Texto para compartir, o null si la TV no dice su modelo. Usa la red: llamar fuera del hilo principal. */
    fun exportar(ctx: Context, ip: String, port: Int, path: String): String? {
        val f = TvFicha.read(ip, port, path)
        if (!f.leida || f.modelo.isBlank()) return null
        val perfil = if (port == PUERTO_CLASICO) "clasico" else prefs(ctx).getString("ip_$ip", null) ?: "rapido"
        // De la prueba solo salen las cuentas: su texto lleva direcciones.
        val prueba = TvFicha.loadTest(ctx, ip)?.lines()?.let { l ->
            "" + l.count { it.startsWith("✅") } + " bien, " + l.count { it.startsWith("❌") } + " con fallo"
        } ?: "sin probar"
        return JSONObject().put("castv", "perfil-tv").put("v", 1)
            .put("marca", limpio(f.fabricante)).put("modelo", limpio(f.modelo)).put("protocolo", "dlna")
            .put("perfil", perfil).put("receta", TvReceta.aprendida(ctx, ip)?.id ?: "base")
            .put("prueba", prueba).toString(2)
    }

    /** Revisa un perfil recibido. Solo se quedan los campos conocidos; null si no vale. */
    fun leer(texto: String): JSONObject? {
        if (texto.length > MAX_TEXTO) return null
        return try {
            val o = JSONObject(texto.trim())
            val marca = limpio(o.optString("marca", ""))
            val modelo = limpio(o.optString("modelo", ""))
            val perfil = o.optString("perfil", "")
            val receta = o.optString("receta", "base")
            if (o.optString("castv") != "perfil-tv" || o.optInt("v") != 1 || o.optString("protocolo") != "dlna" ||
                modelo.isEmpty() || (perfil != "clasico" && perfil != "rapido") || TvReceta.porId(receta) == null) null
            else JSONObject().put("marca", marca).put("modelo", modelo).put("perfil", perfil)
                .put("receta", receta).put("prueba", limpio(o.optString("prueba", "sin probar")))
        } catch (e: Exception) { null }
    }

    fun guardar(ctx: Context, o: JSONObject) {
        prefs(ctx).edit().putString(clave(o.optString("marca"), o.optString("modelo")), o.toString()).apply()
    }
}
