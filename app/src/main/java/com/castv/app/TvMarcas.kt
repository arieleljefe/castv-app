package com.castv.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * [TV-UNIVERSAL-3a] Emparejamiento oficial con LG webOS (SSAP por WebSocket, puertos 3000 y 3001) y Samsung Tizen
 * (canal de control remoto, puertos 8001 y 8002). La TV muestra un aviso en pantalla y la persona acepta con su mando;
 * la TV entrega una clave (LG: `client-key`; Samsung: `token`) que se guarda por IP en `castv_tvtoken` y no vuelve a
 * pedir el aviso. Esta etapa solo empareja y diagnostica: todavía NO envía contenido (eso llega con el reproductor web,
 * paso 4), así que `TvLista.Via.LG` y `Via.SAMSUNG` siguen sin envío directo y nada cambia para DLNA, Roku ni Chromecast.
 * Las claves viven solo en `castv_tvtoken` (excluido de la copia en la nube y del traspaso) y nunca van al /log ni a los informes (R9).
 */
object TvMarcas {

    private const val PREF = "castv_tvtoken"
    private const val ESPERA_MS = 35000L

    class Resultado(val ok: Boolean, val texto: String)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    @Synchronized
    fun token(ctx: Context, ip: String): String? =
        try { prefs(ctx).getString("k_$ip", null)?.takeIf { it.isNotEmpty() } } catch (e: Exception) { null }

    @Synchronized
    internal fun guardar(ctx: Context, ip: String, clave: String) {
        try { prefs(ctx).edit().putString("k_$ip", clave).apply() } catch (e: Exception) { }
    }

    /** Se llama junto con [TvLista.olvidar]: la TV olvidada también pierde su clave. */
    @Synchronized
    fun olvidar(ctx: Context, ip: String) {
        try { prefs(ctx).edit().remove("k_$ip").remove("m2_$ip").apply() } catch (e: Exception) { }
    }

    /** [MANDO-UNIVERSAL-1c] La clave guardada de LG ya se dio con permiso para las teclas. */
    internal fun conPermisoDeMando(ctx: Context, ip: String): Boolean =
        try { prefs(ctx).getBoolean("m2_$ip", false) } catch (e: Exception) { false }

    internal fun guardarDeMando(ctx: Context, ip: String, clave: String) {
        guardar(ctx, ip, clave)
        try { prefs(ctx).edit().putBoolean("m2_$ip", true).apply() } catch (e: Exception) { }
    }

    fun emparejada(ctx: Context, ip: String): Boolean = token(ctx, ip) != null

    /** Empareja con la TV de este camino. [aviso] se llama (desde cualquier hilo) cuando hay que mirar la pantalla de la TV. */
    fun emparejar(ctx: Context, via: TvLista.Via, ip: String, aviso: (String) -> Unit): Resultado {
        if (!TvWebSocket.esLan(ip)) return Resultado(false, "La dirección no es de una red local; no se intenta")
        return try {
            when (via) {
                TvLista.Via.LG -> emparejarLg(ctx, ip, aviso)
                TvLista.Via.SAMSUNG -> emparejarSamsung(ctx, ip, aviso)
                else -> Resultado(false, "Este camino no usa emparejamiento")
            }
        } catch (e: Exception) {
            DebugLog.err("TV MARCAS", e)
            Resultado(false, "Se interrumpió: " + e.javaClass.simpleName)
        }
    }

    /**
     * [TV-UNIVERSAL-4] Pide a la TV que abra [url] en su navegador: LG webOS por SSAP (`system.launcher/open`) y Samsung Tizen por el
     * canal de control remoto (`ed.apps.launch`). Usa la clave del emparejamiento; si no hay, la TV pide aceptar como en [emparejar].
     */
    fun abrirNavegador(ctx: Context, via: TvLista.Via, ip: String, url: String, aviso: (String) -> Unit): Resultado {
        if (!TvWebSocket.esLan(ip)) return Resultado(false, "La dirección no es de una red local; no se intenta")
        return try {
            when (via) {
                TvLista.Via.LG -> emparejarLg(ctx, ip, aviso, url)
                TvLista.Via.SAMSUNG -> emparejarSamsung(ctx, ip, aviso, url)
                else -> Resultado(false, "Esta TV no se abre sola: usa el QR")
            }
        } catch (e: Exception) {
            DebugLog.err("TV MARCAS abrir", e)
            Resultado(false, "Se interrumpió: " + e.javaClass.simpleName)
        }
    }

    private fun abrirLgMsg(url: String): String = JSONObject()
        .put("type", "request").put("id", "abrir_1").put("uri", "ssap://system.launcher/open")
        .put("payload", JSONObject().put("id", "com.webos.app.browser").put("params", JSONObject().put("target", url)))
        .toString()

    private fun abrirSamsungMsg(url: String): String = JSONObject()
        .put("method", "ms.channel.emit")
        .put("params", JSONObject().put("event", "ed.apps.launch").put("to", "host")
            .put("data", JSONObject().put("appId", "org.tizen.browser").put("action_type", "NATIVE_LAUNCH").put("metaTag", url)))
        .toString()

    // ------------------------------------------------------------------ [ESCENA-APAGAR-1] apagar desde una escena

    private const val APAGAR_ESPERA_MS = 6000L

    /** Apaga una LG o Samsung ya emparejada. No espera a que alguien acepte avisos en la TV. Llamar desde un hilo aparte. */
    fun apagar(ctx: Context, via: TvLista.Via, ip: String): Resultado {
        if (!TvWebSocket.esLan(ip)) return Resultado(false, "la TV no está en la red local")
        return try {
            when (via) {
                TvLista.Via.LG -> apagarLg(ctx, ip)
                TvLista.Via.SAMSUNG -> apagarSamsung(ctx, ip)
                else -> Resultado(false, "esta TV no se apaga desde CASTV")
            }
        } catch (e: Exception) {
            DebugLog.err("TV MARCAS apagar", e)
            Resultado(false, "no se pudo apagar")
        }
    }

    private fun apagarLg(ctx: Context, ip: String): Resultado {
        val clave = token(ctx, ip) ?: return Resultado(false, "empareja la TV primero en «Mando de la TV»")
        for ((puerto, seguro) in listOf(3000 to false, 3001 to true)) {
            val ws = TvWebSocket.abrir(ip, puerto, seguro, "/", 3000) ?: continue
            try {
                ws.enviar(registroLg(clave))
                var pedido = false
                val fin = System.currentTimeMillis() + APAGAR_ESPERA_MS
                while (System.currentTimeMillis() < fin) {
                    val m = ws.recibir(1000)
                    if (m == null) {
                        if (!ws.abierto) break
                        continue
                    }
                    val o = try { JSONObject(m) } catch (e: Exception) { continue }
                    val tipo = o.optString("type", "")
                    if (tipo == "registered" && !pedido) {
                        pedido = ws.enviar(JSONObject().put("type", "request").put("id", "apagar_1")
                            .put("uri", "ssap://system/turnOff").toString())
                    } else if (tipo == "error") {
                        return Resultado(false, "la LG no permitió apagar; vuelve a emparejarla en «Mando de la TV»")
                    } else if (tipo == "response" && o.optString("id", "") == "apagar_1") {
                        return if (o.optJSONObject("payload")?.optBoolean("returnValue", true) != false) Resultado(true, "apagada")
                            else Resultado(false, "la LG no se apagó")
                    }
                }
                // al apagarse puede cortar antes de contestar
                return if (pedido) Resultado(true, "apagado pedido")
                    else Resultado(false, "la LG no aceptó la clave; vuelve a emparejarla en «Mando de la TV»")
            } finally {
                ws.cerrar()
            }
        }
        return Resultado(false, "la LG no contesta")
    }

    /** KEY_POWER alterna: si la TV dice estar en reposo no se manda, para no encenderla. */
    private fun samsungEnReposo(ip: String): Boolean = try {
        val c = java.net.URL("http://$ip:8001/api/v2/").openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 2000
        c.readTimeout = 2000
        try {
            val texto = c.inputStream.bufferedReader().use { it.readText() }
            JSONObject(texto).optJSONObject("device")?.optString("PowerState", "") == "standby"
        } finally { c.disconnect() }
    } catch (e: Exception) { false }

    private fun apagarSamsung(ctx: Context, ip: String): Resultado {
        if (samsungEnReposo(ip)) return Resultado(true, "ya estaba apagada")
        val nombre = URLEncoder.encode(android.util.Base64.encodeToString("CASTV".toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP), "UTF-8")
        val previa = token(ctx, ip)
        for ((puerto, seguro) in listOf(8002 to true, 8001 to false)) {
            val ruta = "/api/v2/channels/samsung.remote.control?name=$nombre" +
                (if (seguro && previa != null) "&token=" + URLEncoder.encode(previa, "UTF-8") else "")
            val ws = TvWebSocket.abrir(ip, puerto, seguro, ruta, 3000) ?: continue
            try {
                val fin = System.currentTimeMillis() + APAGAR_ESPERA_MS
                while (System.currentTimeMillis() < fin) {
                    val m = ws.recibir(1000)
                    if (m == null) {
                        if (!ws.abierto) break
                        continue
                    }
                    val o = try { JSONObject(m) } catch (e: Exception) { continue }
                    val evento = o.optString("event", "")
                    if (evento == "ms.channel.unauthorized") break
                    if (evento == "ms.channel.connect") {
                        val tecla = JSONObject().put("method", "ms.remote.control").put("params",
                            JSONObject().put("Cmd", "Click").put("DataOfCmd", "KEY_POWER").put("Option", "false")
                                .put("TypeOfRemote", "SendRemoteKey"))
                        if (!ws.enviar(tecla.toString())) break
                        try { Thread.sleep(500) } catch (e: InterruptedException) { }
                        return Resultado(true, "apagado pedido")
                    }
                }
            } finally {
                ws.cerrar()
            }
        }
        return Resultado(false, "la Samsung no contesta o falta permitir CASTV («Mando de la TV»)")
    }

    // ------------------------------------------------------------------ LG webOS

    internal fun registroLg(clave: String?): String {
        val permisos = JSONArray()
        for (p in listOf("LAUNCH", "LAUNCH_WEBAPP", "CONTROL_AUDIO", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_POWER",
            "READ_INSTALLED_APPS", "READ_RUNNING_APPS", "READ_POWER_STATE", "READ_NETWORK_STATE",
            "CONTROL_MOUSE_AND_KEYBOARD", "CONTROL_INPUT_TV", "CONTROL_INPUT_TEXT")) permisos.put(p)
        val nombres = JSONObject().put("", "CASTV")
        val manifiesto = JSONObject()
            .put("manifestVersion", 1)
            .put("appVersion", "1.0")
            .put("permissions", permisos)
            .put("localizedAppNames", nombres)
        val payload = JSONObject()
            .put("forcePairing", false)
            .put("pairingType", "PROMPT")
            .put("manifest", manifiesto)
        if (clave != null) payload.put("client-key", clave)
        return JSONObject().put("type", "register").put("id", "register_0").put("payload", payload).toString()
    }

    private fun emparejarLg(ctx: Context, ip: String, aviso: (String) -> Unit, url: String? = null): Resultado {
        val previa = token(ctx, ip)
        var conecto = false
        var detalle = ""
        for ((puerto, seguro) in listOf(3000 to false, 3001 to true)) {
            val ws = TvWebSocket.abrir(ip, puerto, seguro, "/", 3000) ?: continue
            conecto = true
            try {
                ws.enviar(registroLg(previa))
                val fin = System.currentTimeMillis() + ESPERA_MS
                var avisado = false
                while (System.currentTimeMillis() < fin) {
                    val m = ws.recibir(2000)
                    if (m == null) {
                        if (!ws.abierto) break
                        continue
                    }
                    val o = try { JSONObject(m) } catch (e: Exception) { continue }
                    val tipo = o.optString("type", "")
                    val carga = o.optJSONObject("payload")
                    when (tipo) {
                        "registered" -> {
                            val k = carga?.optString("client-key", "") ?: ""
                            if (k.isNotEmpty()) guardar(ctx, ip, k)
                            DebugLog.add("TV MARCAS: LG emparejada" + (if (previa != null) " (ya tenía clave)" else ""))
                            if (url == null) return Resultado(true, if (previa != null) "LG webOS: ya estaba emparejada" else "LG webOS: emparejada")
                            ws.enviar(abrirLgMsg(url))   // [TV-UNIVERSAL-4] sigue esperando la respuesta de «abrir_1»
                        }
                        "response" -> {
                            if (url != null && o.optString("id", "") == "abrir_1") {
                                return if (carga?.optBoolean("returnValue", true) != false) Resultado(true, "LG webOS: navegador abierto")
                                    else Resultado(false, "LG webOS: la TV no pudo abrir el navegador")
                            }
                            if (!avisado && carga?.optString("pairingType", "") == "PROMPT") {
                                avisado = true
                                aviso("Mira la pantalla de la TV y acepta con el mando")
                            }
                        }
                        "error" -> {
                            detalle = (o.optString("error", "") + " " + (carga?.optString("errorText", "") ?: "")).trim().take(80)
                            DebugLog.add("TV MARCAS: LG rechazó la orden")
                            if (detalle.isEmpty()) detalle = "sin detalle"
                            val quien = if (o.optString("id", "") == "abrir_1") "abrir el navegador" else "el registro"
                            return Resultado(false, "LG webOS: la TV rechazó $quien ($detalle)")
                        }
                    }
                }
            } finally {
                ws.cerrar()
            }
            if (previa != null) break
        }
        if (!conecto) return Resultado(false, "LG webOS: no abre su canal de control (puertos 3000 y 3001). Revisa que la TV esté encendida y que «Conectar con el móvil» o el control por LAN esté activo")
        return Resultado(false, "LG webOS: nadie aceptó el aviso en la TV (esperó 35 s). Vuelve a probar y acepta con el mando")
    }

    // ------------------------------------------------------------------ Samsung Tizen

    private fun emparejarSamsung(ctx: Context, ip: String, aviso: (String) -> Unit, url: String? = null): Resultado {
        val nombre = URLEncoder.encode(android.util.Base64.encodeToString("CASTV".toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP), "UTF-8")
        val previa = token(ctx, ip)
        var conecto = false
        for ((puerto, seguro) in listOf(8002 to true, 8001 to false)) {
            val ruta = "/api/v2/channels/samsung.remote.control?name=$nombre" +
                (if (seguro && previa != null) "&token=" + URLEncoder.encode(previa, "UTF-8") else "")
            val ws = TvWebSocket.abrir(ip, puerto, seguro, ruta, 3000) ?: continue
            conecto = true
            try {
                val fin = System.currentTimeMillis() + ESPERA_MS
                var avisado = false
                while (System.currentTimeMillis() < fin) {
                    val m = ws.recibir(2000)
                    if (m == null) {
                        if (!ws.abierto) break
                        if (!avisado) { avisado = true; aviso("Mira la pantalla de la TV y elige «Permitir»") }
                        continue
                    }
                    val o = try { JSONObject(m) } catch (e: Exception) { continue }
                    when (o.optString("event", "")) {
                        "ms.channel.connect" -> {
                            val t = o.optJSONObject("data")?.optString("token", "") ?: ""
                            if (t.isNotEmpty()) guardar(ctx, ip, t)
                            DebugLog.add("TV MARCAS: Samsung emparejada")
                            if (url != null) {   // [TV-UNIVERSAL-4] abrir el navegador de la TV en la página del teléfono
                                ws.enviar(abrirSamsungMsg(url))
                                try { Thread.sleep(800) } catch (e: InterruptedException) { }
                                return Resultado(true, "Samsung: se pidió abrir el navegador")
                            }
                            return Resultado(true, "Samsung: emparejada" + (if (t.isEmpty() && seguro) " (la TV no entregó clave)" else ""))
                        }
                        "ms.channel.unauthorized" -> {
                            DebugLog.add("TV MARCAS: Samsung denegó el acceso")
                            return Resultado(false, "Samsung: la TV denegó el acceso. En la TV, Ajustes › General › Administrador de dispositivos externos › Notificación de acceso, y vuelve a probar")
                        }
                        "ms.channel.timeOut" -> return Resultado(false, "Samsung: la TV cerró el aviso por falta de respuesta. Vuelve a probar y elige «Permitir»")
                    }
                }
            } finally {
                ws.cerrar()
            }
        }
        if (!conecto) return Resultado(false, "Samsung: no abre su canal de control (puertos 8002 y 8001). Revisa que la TV esté encendida y que el acceso desde el móvil esté permitido")
        return Resultado(false, "Samsung: nadie aceptó el aviso en la TV (esperó 35 s). Vuelve a probar y elige «Permitir»")
    }
}
