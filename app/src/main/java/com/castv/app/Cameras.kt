package com.castv.app

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [CAMARAS-1] Cámaras RTSP guardadas (Más › Cámaras). Preferencias propias `castv_cams`, que NO están en `Backup.FILES`,
 * así que no viajan en los respaldos de CASTV (R9). La contraseña se guarda cifrada con una clave del Android Keystore
 * (AES-GCM): si el archivo se copiara a otro teléfono, no se podría leer. La URL con usuario y clave solo se arma
 * para reproducir y NUNCA se escribe en el registro (se usa [safeUrl]).
 */
object Cameras {
    private const val PREFS = "castv_cams"
    private const val KEY = "list"
    const val OTHER = "Otra ruta"

    class Preset(val name: String, val main: String, val sub: String)

    /** Rutas habituales por marca: flujo principal y flujo ligero (H.264, más fácil para el teléfono). */
    val presets: List<Preset> = listOf(
        Preset("Hikvision", "/Streaming/Channels/101", "/Streaming/Channels/102"),
        Preset("Dahua / Amcrest", "/cam/realmonitor?channel=1&subtype=0", "/cam/realmonitor?channel=1&subtype=1"),
        Preset("Tapo / TP-Link", "/stream1", "/stream2"),
        Preset("Reolink", "/h264Preview_01_main", "/h264Preview_01_sub"),
        Preset("Uniview", "/media/video1", "/media/video2"),
        Preset("Foscam", "/videoMain", "/videoSub"),
        Preset("Yoosee", "/onvif1", "/onvif2"),   // [CAMARAS-3] actívalo en la app Yoosee: Conectar grabador NVR › Activar conexión
        Preset("Genérica (/1)", "/1", "/2"),
        Preset("Genérica (/11)", "/11", "/12"),
        Preset("Sin ruta", "", ""),
        Preset(OTHER, "", "")
    )

    class Cam(
        val id: String,
        var name: String,
        var ip: String,
        var port: Int,
        var user: String,
        var pass: String,      // cifrada («v1:…»); vacía si no hay
        var brand: String,
        var sub: Boolean,
        var custom: String     // solo con «Otra ruta»
    )

    fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36) + (1000 + (Math.random() * 8999).toInt())

    fun all(ctx: Context): MutableList<Cam> {
        val out = ArrayList<Cam>()
        try {
            val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Cam(
                    o.optString("id"), o.optString("name"), o.optString("ip"), o.optInt("port", 554),
                    o.optString("user"), o.optString("pass"), o.optString("brand", presets[0].name),
                    o.optBoolean("sub", false), o.optString("custom")
                ))
            }
        } catch (e: Exception) { DebugLog.err("CAMARAS leer", e) }
        return out
    }

    fun save(ctx: Context, list: List<Cam>) {
        try {
            val arr = JSONArray()
            for (c in list) {
                arr.put(JSONObject()
                    .put("id", c.id).put("name", c.name).put("ip", c.ip).put("port", c.port)
                    .put("user", c.user).put("pass", c.pass).put("brand", c.brand)
                    .put("sub", c.sub).put("custom", c.custom))
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
        } catch (e: Exception) { DebugLog.err("CAMARAS guardar", e) }
    }

    fun count(ctx: Context): Int = all(ctx).size

    fun find(ctx: Context, id: String?): Cam? = all(ctx).firstOrNull { it.id == id }

    /** Ruta de la cámara según su marca y calidad. */
    fun path(c: Cam): String {
        if (c.brand == OTHER) {
            val p = c.custom.trim()
            return if (p.isEmpty() || p.startsWith("/")) p else "/$p"
        }
        val p = presets.firstOrNull { it.name == c.brand } ?: presets[0]
        return if (c.sub) p.sub else p.main
    }

    /** true si la marca elegida tiene dos calidades. */
    fun hasSub(c: Cam): Boolean = c.brand != OTHER && presets.firstOrNull { it.name == c.brand }?.sub?.isNotEmpty() == true

    /** Para el registro y la pantalla: sin usuario ni clave. */
    fun safeUrl(c: Cam): String = "rtsp://" + c.ip + ":" + c.port + path(c)

    /** Para reproducir: lleva usuario y clave (codificados). NO escribirla en ningún registro. */
    fun playUrl(c: Cam): String {
        val auth = if (c.user.isEmpty()) "" else {
            val pw = CamVault.open(c.pass)
            Uri.encode(c.user) + (if (pw.isNotEmpty()) ":" + Uri.encode(pw) else "") + "@"
        }
        return "rtsp://" + auth + c.ip + ":" + c.port + path(c)
    }
}

/** [CAMARAS-1] Cifrado de la contraseña con el Android Keystore (AES-GCM de 256 bits; la clave no sale del teléfono). */
object CamVault {
    private const val ALIAS = "castv_cam_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val have = ks.getKey(ALIAS, null)
        if (have is SecretKey) return have
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    /** Cifra [plain]; "" si está vacío; null si el teléfono no pudo cifrar (entonces NO se guarda la clave). */
    fun seal(plain: String): String? {
        if (plain.isEmpty()) return ""
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val iv = c.iv
            val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
            "v1:" + Base64.encodeToString(iv + ct, Base64.NO_WRAP)
        } catch (e: Exception) { DebugLog.err("CAMARAS cifrar", e); null }
    }

    /** Descifra; "" si no hay o no se puede (por ejemplo, tras restaurar en otro teléfono). */
    fun open(sealed: String): String {
        if (!sealed.startsWith("v1:")) return ""
        return try {
            val raw = Base64.decode(sealed.substring(3), Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, 12)
            val ct = raw.copyOfRange(12, raw.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(c.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) { DebugLog.err("CAMARAS descifrar", e); "" }
    }
}
