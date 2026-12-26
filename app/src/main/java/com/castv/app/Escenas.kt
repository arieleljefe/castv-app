package com.castv.app

import android.view.View
import kotlin.concurrent.thread

/**
 * [ESCENAS-1] Escenas de un toque: Cine, Música, Dormir y Salir. Cada una detiene o apaga, pone el volumen de la TV,
 * abre una sección y enciende o apaga la vigilancia de una cámara. Se guarda en `castv` (claves `esc<n>_*`, viaja en el
 * respaldo). En el /log solo queda el nombre de la escena.
 */
private val NOMBRES = arrayOf("🎬 Cine", "🎵 Música", "🌙 Dormir", "🚪 Salir")
private val VOLUMENES = intArrayOf(-1, 0, 5, 10, 15, 20, 25, 30, 40, 50)
private val ACCIONES = arrayOf("No tocar", "Detener lo que suena", "Detener y apagar la TV (Roku, LG y Samsung)")
private val SECCIONES = arrayOf("" to "Ninguna", "video" to "Videos", "music" to "Música", "channels" to "Canales", "radio" to "Radio")
private val CAMARA = arrayOf("No tocar", "Empezar a vigilar", "Dejar de vigilar")

private class Escena(val vol: Int, val tv: Int, val seccion: String, val cam: Int, val camId: String)

private fun MainActivity.prefs() = getSharedPreferences("castv", android.content.Context.MODE_PRIVATE)

private fun MainActivity.leer(n: Int): Escena {
    val p = prefs()
    return Escena(
        p.getInt("esc${n}_vol", intArrayOf(25, 20, 5, -1)[n]),
        p.getInt("esc${n}_tv", intArrayOf(0, 0, 2, 2)[n]).coerceIn(0, 2),
        p.getString("esc${n}_sec", arrayOf("video", "music", "", "")[n]) ?: "",
        p.getInt("esc${n}_cam", 0).coerceIn(0, 2),
        p.getString("esc${n}_camid", "") ?: "")
}

private fun volTexto(v: Int) = if (v < 0) "No tocar" else v.toString()
private fun secTexto(s: String) = SECCIONES.firstOrNull { it.first == s }?.second ?: "Ninguna"

private fun MainActivity.camTexto(e: Escena): String {
    if (e.cam != 1) return CAMARA[e.cam]
    val c = Cameras.all(this).firstOrNull { it.id == e.camId }
    return if (c == null) "Vigilar: falta elegir cámara" else "Vigilar «${c.name}»"
}

private fun MainActivity.resumen(n: Int): String {
    val e = leer(n)
    val partes = ArrayList<String>()
    if (e.tv == 1) partes.add("detiene")
    if (e.tv == 2) partes.add("detiene y apaga")
    if (e.vol >= 0) partes.add("volumen ${e.vol}")
    if (e.seccion.isNotEmpty()) partes.add("abre ${secTexto(e.seccion)}")
    if (e.cam != 0) partes.add(camTexto(e).replaceFirstChar { it.lowercase() })
    return if (partes.isEmpty()) "Sin acciones" else partes.joinToString(" · ")
}

internal fun MainActivity.mostrarEscenas() {
    val filas = NOMBRES.indices.map { NOMBRES[it] to resumen(it) } + ("✏️ Configurar" to "Qué hace cada escena")
    Hojas.menu(this, "Escenas", filas) { i ->
        if (i < NOMBRES.size) correrEscena(i)
        else Hojas.menu(this, "Configurar", NOMBRES.indices.map { NOMBRES[it] to resumen(it) }) { n -> editarEscena(n) }
    }
}

private fun MainActivity.editarEscena(n: Int) {
    val e = leer(n)
    fun guardarInt(k: String, v: Int) { prefs().edit().putInt("esc${n}_$k", v).apply(); editarEscena(n) }
    Hojas.menu(this, NOMBRES[n], listOf(
        "Lo que suena" to ACCIONES[e.tv],
        "Volumen de la TV" to volTexto(e.vol),
        "Abrir sección" to secTexto(e.seccion),
        "Cámara" to camTexto(e),
        "▶ Probar ahora" to resumen(n))) { i ->
        when (i) {
            0 -> Hojas.choice(this, "Lo que suena", ACCIONES, e.tv) { guardarInt("tv", it) }
            1 -> Hojas.choice(this, "Volumen de la TV", Array(VOLUMENES.size) { volTexto(VOLUMENES[it]) },
                VOLUMENES.indexOf(e.vol).coerceAtLeast(0)) { guardarInt("vol", VOLUMENES[it]) }
            2 -> Hojas.choice(this, "Abrir sección", Array(SECCIONES.size) { SECCIONES[it].second },
                SECCIONES.indexOfFirst { it.first == e.seccion }.coerceAtLeast(0)) {
                prefs().edit().putString("esc${n}_sec", SECCIONES[it].first).apply(); editarEscena(n)
            }
            3 -> Hojas.choice(this, "Cámara", CAMARA, e.cam) { if (it == 1) elegirCamara(n) else guardarInt("cam", it) }
            else -> correrEscena(n)
        }
    }
}

private fun MainActivity.elegirCamara(n: Int) {
    val camaras = Cameras.all(this)
    if (camaras.isEmpty()) { toast("No hay cámaras guardadas"); return }
    Hojas.choice(this, "Qué cámara vigilar", Array(camaras.size) { camaras[it].name },
        camaras.indexOfFirst { it.id == leer(n).camId }.coerceAtLeast(0)) { i ->
        prefs().edit().putInt("esc${n}_cam", 1).putString("esc${n}_camid", camaras[i].id).apply()
        editarEscena(n)
    }
}

private fun MainActivity.correrEscena(n: Int) {
    val e = leer(n)
    val notas = ArrayList<String>()
    DebugLog.add("ESCENA: " + NOMBRES[n].substringAfter(' '))

    if (e.tv != 0 && (playingItem != null || linkOnTv)) findViewById<View>(R.id.btnStop).performClick()

    if (e.cam != 0) {
        if (Perms.blocks(this, 34)) notas.add("cámaras no disponibles en este perfil")
        else if (e.cam == 2) { if (CamAlertaService.activa != null) CamAlertaService.stop(this) }
        else {
            val c = Cameras.all(this).firstOrNull { it.id == e.camId }
            if (c == null) notas.add("falta elegir la cámara")
            else try { CamAlertaService.start(this, c.id, 1, 0, 0, 0) }
            catch (x: Exception) { DebugLog.err("ESCENA cámara", x); notas.add("no se pudo vigilar") }
        }
    }

    when (e.seccion) {
        "video" -> { viewMode = MainActivity.ViewMode.ALL; showMovies() }
        "music" -> { viewMode = MainActivity.ViewMode.ALL; showMusic() }
        "channels" -> runMenuAction(16)
        "radio" -> runMenuAction(45)
    }

    val ip = TvController.tvIp
    val tocaTv = e.vol >= 0 || e.tv == 2
    if (tocaTv && ip == null) notas.add("no hay TV elegida")
    fun avisar() = toast(NOMBRES[n] + (if (notas.isEmpty()) ": hecho" else ": " + notas.joinToString("; ")))
    if (!tocaTv || ip == null) { avisar(); return }
    val roku = TvController.esRoku
    // [ESCENA-APAGAR-1] LG y Samsung se apagan por su propio canal de control, no por el puerto de video
    val web = TvController.esWeb
    val tv = TvController.Tv(TvController.tvName, ip, TvController.tvPort, TvController.controlPath)
    thread {
        try {
            val marca = if (!web) null else TvLista.via(applicationContext, tv)
                .takeIf { it == TvLista.Via.LG || it == TvLista.Via.SAMSUNG }
            if (marca == null && !TvController.isReachable()) notas.add("la TV no contesta")
            else {
                if (e.vol >= 0) {
                    runOnUiThread { if (!isFinishing) mandoVolumen(e.vol) }
                    Thread.sleep(1500)   // que el volumen llegue antes de apagar
                }
                if (e.tv == 2) {
                    if (marca != null) {
                        val r = TvMarcas.apagar(applicationContext, marca, ip)
                        if (!r.ok) notas.add("no se apagó: " + r.texto)
                    }
                    else if (!roku) notas.add("esta TV no se apaga desde CASTV")
                    else {
                        val r = RokuEcp.tecla(ip, "PowerOff")
                        if (r.code !in 200..299) notas.add("no se apagó: " + RokuEcp.motivo(r))
                    }
                }
            }
        } catch (x: Exception) { DebugLog.err("ESCENA TV", x); notas.add("la TV falló") }
        runOnUiThread { if (!isFinishing) avisar() }
    }
}
