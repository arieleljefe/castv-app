package com.castv.app

import android.content.Context
import org.json.JSONObject

/**
 * [PREF-TV-1] Preferencias por TV: cada televisor recuerda su «Calidad en TV» (canales en vivo), su «Calidad al duplicar» y su «Llenar la TV».
 * Se reconoce por el nombre de la TV (la IP cambia) y, [PREF-TV-2], por su UDN cuando la TV lo dio al buscarla: así dos TVs con
 * el mismo nombre ya no comparten ajustes. Solo se guarda lo que se cambia estando una TV elegida; al elegir esa TV
 * se vuelven a poner solas. Una TV sin nada guardado deja lo que ya hay.
 */
object TvPrefs {
    private const val PREF = "castv_tvprefs"
    const val CALIDAD_TV = "tq"        // castv › tv_quality (0..3)
    const val CALIDAD_ESPEJO = "mq"    // castv_mirror › q (0..2)
    const val LLENAR = "fm"            // castv_mirror › fm (0..2)

    private fun clave(nombre: String) = "tv_" + nombre.trim().lowercase()

    /** [PREF-TV-2] UDN de la TV con esa IP según [TvMemoria] (vacío si no se sabe). */
    private fun udnDe(ctx: Context, ip: String?): String {
        if (ip.isNullOrEmpty()) return ""
        return try { TvMemoria.all(ctx).firstOrNull { it.ip == ip }?.udn ?: "" } catch (e: Exception) { "" }
    }

    private fun claveUdn(udn: String, nombre: String) = "u_" + udn.trim().lowercase() + "|" + nombre.trim().lowercase()

    /**
     * [PREF-TV-2] Clave de una TV: con UDN, «u_<udn>|<nombre>» (el nombre se suma porque algunas TV repiten un UDN de fábrica);
     * sin UDN, por nombre como antes. La primera vez que una TV con UDN usa su clave nueva, se le copia lo que ya tenía por nombre
     * (no se borra el dato viejo: otra TV con el mismo nombre empieza igual que antes).
     */
    private fun claveDe(ctx: Context, nombre: String, ip: String?): String {
        val porNombre = clave(nombre)
        val udn = udnDe(ctx, ip)
        if (udn.isEmpty()) return porNombre
        val k = claveUdn(udn, nombre)
        try {
            val sp = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            if (!sp.contains(k)) {
                val viejo = sp.getString(porNombre, null)
                if (viejo != null) {
                    sp.edit().putString(k, viejo).apply()
                    DebugLog.add("PREF-TV-2: «$nombre» pasa a reconocerse por su UDN (se copian sus ajustes)")
                }
            }
        } catch (e: Exception) { DebugLog.err("PREF-TV-2 clave", e) }
        return k
    }

    private fun nombreActual(): String? {
        if (TvController.tvIp.isNullOrEmpty()) return null
        return TvController.tvName.trim().ifEmpty { null }
    }

    /** Guarda un valor para la TV que está elegida ahora (si no hay ninguna, no hace nada). */
    fun guardar(ctx: Context, campo: String, valor: Int) {
        val n = nombreActual() ?: return
        try {
            val sp = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            val k = claveDe(ctx, n, TvController.tvIp)   // [PREF-TV-2]
            val o = try { JSONObject(sp.getString(k, "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
            if (o.optInt(campo, -1) == valor) return
            o.put(campo, valor)
            sp.edit().putString(k, o.toString()).apply()
            DebugLog.add("PREF-TV: «$n» recuerda $campo=$valor")
        } catch (e: Exception) { DebugLog.err("PREF-TV guardar", e) }
    }

    /** Texto para los avisos: dice que el cambio se queda para la TV elegida (vacío si no hay TV elegida). */
    fun nota(): String {
        val n = nombreActual() ?: return ""
        return " · queda guardado para «$n»"
    }

    /** Al elegir una TV: pone sus valores guardados (si tiene). Escribe directo, sin pasar por los avisos de [guardar]. */
    fun alElegir(ctx: Context, nombre: String) {
        if (nombre.isBlank()) return
        try {
            val app = ctx.applicationContext
            val txt = app.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(claveDe(app, nombre, TvController.tvIp), null) ?: return   // [PREF-TV-2]
            val o = JSONObject(txt)
            val puestos = ArrayList<String>()
            if (o.has(CALIDAD_TV)) {
                val v = o.optInt(CALIDAD_TV, 0).let { if (it in 0..3) it else 0 }
                app.getSharedPreferences("castv", Context.MODE_PRIVATE).edit().putInt("tv_quality", v).apply()
                MediaServer.liveQuality = v
                puestos.add("calidad en TV $v")
            }
            val mir = app.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).edit()
            var tocoMirror = false
            if (o.has(CALIDAD_ESPEJO)) {
                val v = o.optInt(CALIDAD_ESPEJO, 1).let { if (it in 0..2) it else 1 }
                mir.putInt("q", v); tocoMirror = true; puestos.add("calidad al duplicar $v")
            }
            if (o.has(LLENAR)) {
                val v = o.optInt(LLENAR, 0).let { if (it in 0..2) it else 0 }
                mir.putInt("fm", v).putBoolean("fill", v != 0); tocoMirror = true; puestos.add("llenar la TV $v")
            }
            if (tocoMirror) mir.apply()
            if (puestos.isNotEmpty()) DebugLog.add("PREF-TV: «$nombre» elegida; se aplican " + puestos.joinToString(", "))
        } catch (e: Exception) { DebugLog.err("PREF-TV aplicar", e) }
    }

    /**
     * Al olvidar una TV se olvidan también sus preferencias. [conNombre] y [conUdn] los decide quien llama: son falsos si otra TV
     * guardada sigue usando esa misma clave (mismo nombre, o mismo UDN y nombre).
     */
    fun olvidar(ctx: Context, nombre: String?, udn: String = "", conNombre: Boolean = true, conUdn: Boolean = true) {
        if (nombre.isNullOrBlank()) return
        try {
            val ed = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            if (conNombre) ed.remove(clave(nombre))
            if (conUdn && udn.isNotBlank()) ed.remove(claveUdn(udn, nombre))   // [PREF-TV-2]
            ed.apply()
        } catch (e: Exception) { DebugLog.err("PREF-TV olvidar", e) }
    }
}
