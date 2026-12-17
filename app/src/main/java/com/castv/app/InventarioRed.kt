package com.castv.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONObject
import java.io.File

/**
 * [INVENTARIO-RED-1] Lo que Ariel anota de cada aparato de su red (nombre, cuarto y foto) y desde cuándo se ve.
 * Todo queda en el teléfono (`castv_inventario` y `files/inventario/`); no entra en el respaldo ni en el /log.
 * El aparato se reconoce por su identificador UPnP si lo publica y, si no, por su IP (si la IP cambia, cuenta como otro).
 */
object InventarioRed {

    class Ficha(val key: String, val nombre: String, val cuarto: String, val foto: String,
                val primero: Long, val ultimo: Long, val veces: Int, val ip: String)

    private const val PREFS = "castv_inventario"
    private const val KEY = "todo"
    private const val MAX = 200
    private const val LADO = 480

    private fun leer(ctx: Context): JSONObject =
        try { JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "{}") ?: "{}") }
        catch (e: Exception) { DebugLog.err("INVENTARIO leer", e); JSONObject() }

    private fun guardar(ctx: Context, o: JSONObject) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, o.toString()).apply()
    }

    private fun ficha(key: String, o: JSONObject) = Ficha(key, o.optString("n"), o.optString("r"), o.optString("f"),
        o.optLong("a"), o.optLong("b"), o.optInt("v"), o.optString("ip"))

    /** La clave con la que ya está anotado el aparato o, si es nuevo, la que le toca. */
    private fun clave(o: JSONObject, ip: String, udn: String): String = when {
        udn.isNotBlank() && o.has(udn) -> udn
        o.has(ip) -> ip
        udn.isNotBlank() -> udn
        else -> ip
    }

    @Synchronized
    fun de(ctx: Context, ip: String, udn: String): Ficha {
        val o = leer(ctx)
        val k = clave(o, ip, udn)
        return ficha(k, o.optJSONObject(k) ?: JSONObject().put("ip", ip))
    }

    @Synchronized
    fun todas(ctx: Context): List<Ficha> {
        val o = leer(ctx)
        val out = ArrayList<Ficha>()
        for (k in o.keys()) o.optJSONObject(k)?.let { out.add(ficha(k, it)) }
        return out
    }

    /** Tras cada barrido: anota cuándo se vio cada uno. Si no caben, salen los sin nombre ni cuarto más antiguos. */
    @Synchronized
    fun visto(ctx: Context, devices: List<NetScan.Device>, ahora: Long = System.currentTimeMillis()) {
        val o = leer(ctx)
        for (d in devices) {
            if (d.isPhone) continue
            val k = clave(o, d.ip, d.udn)
            val x = o.optJSONObject(k) ?: JSONObject().put("a", ahora)
            if (x.optLong("a") == 0L) x.put("a", ahora)
            x.put("b", ahora).put("v", x.optInt("v") + 1).put("ip", d.ip)
            o.put(k, x)
        }
        if (o.length() > MAX) {
            val sobran = o.keys().asSequence().toList()
                .filter { k -> o.optJSONObject(k)?.let { it.optString("n").isEmpty() && it.optString("r").isEmpty() && it.optString("f").isEmpty() } == true }
                .sortedBy { o.optJSONObject(it)?.optLong("b") ?: 0L }
                .take(o.length() - MAX)
            for (k in sobran) o.remove(k)
        }
        guardar(ctx, o)
    }

    /** [campo]: «n» nombre, «r» cuarto, «f» foto. Vacío lo quita. */
    @Synchronized
    fun anotar(ctx: Context, key: String, ip: String, campo: String, valor: String) {
        val o = leer(ctx)
        val x = o.optJSONObject(key) ?: JSONObject().put("ip", ip)
        x.put(campo, valor.trim().take(60))
        o.put(key, x)
        guardar(ctx, o)
    }

    fun archivoFoto(ctx: Context, nombre: String) = File(File(ctx.filesDir, "inventario"), nombre)

    /** Copia la foto elegida, reducida. Devuelve el nombre del archivo o null. */
    fun copiarFoto(ctx: Context, uri: Uri, lado: Int = LADO): String? = try {
        val medir = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, medir) }
        var salto = 1
        while (maxOf(medir.outWidth, medir.outHeight) / (salto * 2) >= lado) salto *= 2
        val op = BitmapFactory.Options().apply { inSampleSize = salto }
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, op) }
        if (bmp == null) null else {
            val nombre = "f" + System.currentTimeMillis() + ".jpg"
            val f = archivoFoto(ctx, nombre)
            f.parentFile?.mkdirs()
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            nombre
        }
    } catch (e: Exception) { DebugLog.err("INVENTARIO foto", e); null }
}
