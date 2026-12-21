package com.castv.app

import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * [MANDO-UNIVERSAL-1a] Mando de la TV por red. Roku completo (ECP, sin clave ni emparejamiento).
 * [MANDO-UNIVERSAL-1b] TV DLNA (la Vidaa): solo volumen, silencio, pausa/seguir y detener. Su mando por red exige el
 * certificado de la app oficial (puerto 36669), que no se usa.
 * Solo manda órdenes: la TV no pide archivos, así que no toca NetGuard. No cambia la TV elegida para enviar.
 */
internal fun MainActivity.showMandoTv() {
    val rokus = LinkedHashMap<String, String>()   // IP -> nombre
    try {
        TvMemoria.all(this).filter { it.port == RokuEcp.PORT }.forEach { rokus[it.ip] = it.name.ifEmpty { "Roku" } }
    } catch (e: Exception) { DebugLog.err("MANDO leer-tvs", e) }
    val elegida = TvController.tvIp
    // [MANDO-UNIVERSAL-1c] la elegida es LG o Samsung: sus teclas, aunque envíe por DLNA
    val marca = if (elegida != null) TvLista.marcaDe(this, elegida) else null
    if (elegida != null && marca != null) {
        abrirMandoMarca(marca, elegida, TvController.tvName.ifEmpty { marca.etiqueta })
        return
    }
    if (elegida != null && TvController.esRoku) {
        abrirMandoRoku(elegida, TvController.tvName.ifEmpty { "Roku" })
        return
    }
    // [MANDO-UNIVERSAL-1b] la TV elegida es DLNA: mando corto, con paso al Roku guardado si lo hay
    if (elegida != null && !TvController.esCast && !TvController.esWeb) {
        abrirMandoDlna(TvController.tvName.ifEmpty { "TV" }, rokus)
        return
    }
    if (rokus.isEmpty()) {
        toast(if (elegida != null) "«" + TvController.tvName + "»: sin mando por red por ahora"
              else "No hay un Roku guardado: búscalo en Más › Elegir TV")
        return
    }
    elegirRoku(rokus)
}

private fun MainActivity.elegirRoku(rokus: Map<String, String>) {
    val lista = rokus.entries.toList()
    if (lista.size == 1) {
        abrirMandoRoku(lista[0].key, lista[0].value)
        return
    }
    HojaAlerta(this).setTitle("Mando de la TV")
        .setItems(lista.map { it.value }.toTypedArray()) { _, i -> abrirMandoRoku(lista[i].key, lista[i].value) }
        .show()
}

private fun MainActivity.abrirMandoRoku(ip: String, nombre: String) {
    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    val hilo = java.util.concurrent.Executors.newSingleThreadExecutor()   // en orden: las teclas no se adelantan
    val sheet = BottomSheetDialog(this)
    val r = dp(20).toFloat()
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(24))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Themes.color(this@abrirMandoRoku, R.attr.castvSheetBg))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    root.addView(TextView(this).apply {
        text = "Mando · $nombre"
        textSize = Tipo.FILA
        setTextColor(col(R.color.vlc_text))
    })
    val estado = TextView(this).apply {
        text = "Roku, por la red de tu casa"
        textSize = Tipo.SECUNDARIO
        setTextColor(col(R.color.vlc_muted))
        setPadding(0, dp(4), 0, dp(8))
    }
    root.addView(estado)

    fun decir(t: String) = runOnUiThread { estado.text = t }
    fun enviar(etiqueta: String, orden: () -> String) {
        if (hilo.isShutdown) return
        hilo.execute { decir(etiqueta + ": " + orden()) }
    }
    fun resultado(res: RokuEcp.Res) = if (res.code in 200..299) "enviado" else RokuEcp.motivo(res)

    fun boton(texto: String, alPulsar: () -> Unit) = TextView(this).apply {
        text = texto
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        minimumHeight = dp(52)
        setTextColor(col(R.color.vlc_text))
        background = Tarjeta.fondo(this@abrirMandoRoku)
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); alPulsar() }
    }
    fun tecla(texto: String, key: String) = boton(texto) { enviar(texto) { resultado(RokuEcp.tecla(ip, key)) } }
    fun hueco() = android.view.View(this)
    fun fila(vararg vistas: android.view.View) {
        val f = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in vistas) f.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        root.addView(f)
    }
    fun app(texto: String) = boton(texto) {
        enviar(texto) {
            val apps = RokuEcp.apps(ip)
            val a = apps?.firstOrNull { it.nombre.equals(texto, ignoreCase = true) }
                ?: apps?.firstOrNull { it.nombre.startsWith(texto, ignoreCase = true) }
            when {
                apps == null -> "no se pudo leer las apps (¿Roku apagado o en modo «Limitado»?)"
                a == null -> "no está instalada en este Roku"
                else -> resultado(RokuEcp.lanzar(ip, a.id))
            }
        }
    }

    fila(tecla("Encender", "PowerOn"), tecla("Apagar", "PowerOff"))
    fila(tecla("TV", "InputTuner"), tecla("AV", "InputAV1"))
    fila(tecla("HDMI 1", "InputHDMI1"), tecla("HDMI 2", "InputHDMI2"), tecla("HDMI 3", "InputHDMI3"), tecla("HDMI 4", "InputHDMI4"))
    fila(tecla("Atrás", "Back"), tecla("▲", "Up"), tecla("Inicio", "Home"))
    fila(tecla("◀", "Left"), tecla("OK", "Select"), tecla("▶", "Right"))
    fila(tecla("✱ Opciones", "Info"), tecla("▼", "Down"), tecla("Salir", "Home"))
    fila(tecla("Vol −", "VolumeDown"), tecla("Silencio", "VolumeMute"), tecla("Vol +", "VolumeUp"))
    fila(tecla("Canal −", "ChannelDown"), tecla("↺ Repetir", "InstantReplay"), tecla("Canal +", "ChannelUp"))
    fila(tecla("⏪", "Rev"), tecla("⏯", "Play"), tecla("⏩", "Fwd"))
    fila(app("Netflix"), app("YouTube"))
    // [APPS-TV-1] cualquier app instalada y las entradas reales de este Roku
    fila(boton("📱 Apps y entradas") {
        mostrarAppsTv(nombre, { b -> if (!hilo.isShutdown) hilo.execute { b() } }, {
            val l = RokuEcp.appsConTipo(ip)
            if (l == null) Pair(emptyList<AppTv>(), "no se pudo leer las apps (¿Roku apagado o en modo «Limitado»?)")
            else Pair(
                l.filter { it.tipo == "tvin" && it.nombre.isNotEmpty() }.map { AppTv(it.id, it.nombre, true) } +
                    l.filter { it.tipo == "appl" && it.nombre.isNotEmpty() }.sortedBy { it.nombre.lowercase() }.map { AppTv(it.id, it.nombre) },
                null)
        }) { a -> resultado(RokuEcp.lanzar(ip, a.id)) }
    })
    // [PUNTERO-1] el Roku no tiene puntero: solo texto
    fila(boton("⌨️ Escribir en la TV") { panelPuntero(hilo, null, null) { resultado(RokuEcp.texto(ip, it)) } })
    fila(tecla("1", "Lit_1"), tecla("2", "Lit_2"), tecla("3", "Lit_3"))
    fila(tecla("4", "Lit_4"), tecla("5", "Lit_5"), tecla("6", "Lit_6"))
    fila(tecla("7", "Lit_7"), tecla("8", "Lit_8"), tecla("9", "Lit_9"))
    fila(hueco(), tecla("0", "Lit_0"), hueco())

    MandoMio.montar(this, "roku", root, estado) { false }
    sheet.setContentView(ScrollView(this).apply {
        addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    })
    sheet.setOnShowListener {
        sheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            com.google.android.material.bottomsheet.BottomSheetBehavior.from(it).apply {
                skipCollapsed = true
                this.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }
    sheet.setOnDismissListener { MandoMio.cortar(); hilo.shutdown() }
    sheet.show()
}

/** [MANDO-UNIVERSAL-1b] Solo lo que DLNA puede hacer: lo demás no sale. */
private fun MainActivity.abrirMandoDlna(nombre: String, rokus: Map<String, String>) {
    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    val sheet = BottomSheetDialog(this)
    val r = dp(20).toFloat()
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(24))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(Themes.color(this@abrirMandoDlna, R.attr.castvSheetBg))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    root.addView(TextView(this).apply {
        text = "Mando · $nombre"
        textSize = Tipo.FILA
        setTextColor(col(R.color.vlc_text))
    })
    root.addView(TextView(this).apply {
        text = "Por DLNA: volumen y lo que envíe CASTV. Sin flechas, menú, entradas, puntero, teclado ni apagado."
        textSize = Tipo.SECUNDARIO
        setTextColor(col(R.color.vlc_muted))
        setPadding(0, dp(4), 0, dp(8))
    })

    fun boton(texto: String, alPulsar: () -> Unit) = TextView(this).apply {
        text = texto
        textSize = Tipo.FILA
        gravity = Gravity.CENTER
        setTextColor(col(R.color.vlc_text))
        background = Tarjeta.fondo(this@abrirMandoDlna)
        setOnClickListener { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); alPulsar() }
    }
    fun fila(vararg vistas: android.view.View) {
        val f = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in vistas) f.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        root.addView(f)
    }
    fun salidaEnTv(): Boolean {
        if (localActive) toast("La salida está en el Teléfono")
        return !localActive
    }
    // La TV dice 0 hasta que se le fija un volumen: sin dato, no se sube ni baja a ciegas
    fun mover(delta: Int) {
        if (!salidaEnTv()) return
        if (volSeek.progress == 0 && TvController.lastVol < 0) toast("Primero toca un nivel: la TV aún no dice su volumen")
        else mandoVolumen((volSeek.progress + delta).coerceIn(0, 100))
    }
    fun nivel(v: Int) = boton("Vol $v") { if (salidaEnTv()) mandoVolumen(v) }

    fila(boton("Vol −") { mover(-5) }, boton("Silencio") { if (salidaEnTv()) btnMute.performClick() }, boton("Vol +") { mover(5) })
    fila(nivel(10), nivel(20), nivel(35))
    fila(boton("⏯ Pausa / Seguir") { if (!mandoPausa()) toast("CASTV no está enviando nada a la TV") },
         boton("⏹ Detener") { if (!mandoDetener()) toast("CASTV no está enviando nada a la TV") })
    fila(boton("📱 Apps y entradas") { toast("Esta TV (solo DLNA) no deja abrir apps ni entradas desde CASTV: usa su mando") })   // [APPS-TV-1]
    if (rokus.isNotEmpty()) fila(boton("Mando del Roku") { sheet.dismiss(); elegirRoku(rokus) })

    MandoMio.montar(this, "dlna", root, null) { false }
    sheet.setContentView(ScrollView(this).apply { addView(root) })
    sheet.setOnShowListener {
        sheet.findViewById<android.view.View>(com.google.android.material.R.id.design_bottom_sheet)?.let {
            it.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            com.google.android.material.bottomsheet.BottomSheetBehavior.from(it).apply {
                skipCollapsed = true
                this.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }
    sheet.setOnDismissListener { MandoMio.cortar() }
    sheet.show()
}
