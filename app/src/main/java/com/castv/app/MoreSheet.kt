package com.castv.app

import android.Manifest
import android.app.NotificationManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.app.RecoverableSecurityException
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.content.res.ColorStateList
import android.net.Uri
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Equalizer
import android.view.KeyEvent
import android.widget.AbsListView
import android.widget.PopupMenu
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Button
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/** Hoja «Más». Función de extensión de [MainActivity] (MAIN-DIV-D5): el código es el mismo que antes estaba dentro de la actividad. */

internal fun MainActivity.showMoreSheet() {
    fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    // Lee las opciones de un menú auxiliar (sin mostrarlo) para no duplicar textos.
    val aux = PopupMenu(this, navMore)
    fillMainMenu(aux.menu)
    val titles = LinkedHashMap<Int, String>()
    for (i in 0 until aux.menu.size()) {
        val mi = aux.menu.getItem(i)
        titles[mi.itemId] = mi.title?.toString() ?: ""
    }

    val groups = ArrayList<Pair<String, List<Int>>>()
    // [ORG-1] Más = lo que haces ahora (acciones y vistas); lo que se configura una vez vive en Ajustes.
    // [UI-MAS-1] Primero lo más nuevo (Internet y equipos), «Biblioteca» partida en «Ver» y «Organizar»;
    // cada grupo se pliega tocando su título y la hoja tiene buscador. Ninguna opción está en dos grupos (R16).
    // [MAS-ORDEN-1] Lo de escuchar va arriba y «TV» se reparte en tres grupos cortos. Ninguna opción está en dos grupos (R16).
    groups.add("Reproducir" to listOf(43, 1002, 25, 55, 62, 66))
    groups.add("TV" to listOf(10, 58, 3, 1003, 57, 60, 61, 65))
    groups.add("En la sala" to listOf(50, 52, 69, 70, 71, 75))
    groups.add("Sonido y voz" to listOf(76, 77, 78, 79, 80, 81, 82, 83))
    groups.add("Casa" to listOf(53, 34, 59, 54, 63, 64, 73))   // [PORTAPAPELES-1]
    groups.add("Equipos" to listOf(37, 36, 74))
    groups.add("Privacidad" to listOf(19, 51, 72))
    titles.remove(49)   // [REORDENAR-CASA-1a] «Últimos envíos» ya está en Inicio
    if (Guest.isOn(this)) listOf(59, 60, 61, 62, 63, 64, 65, 66, 67, 68, 69, 70, 71, 76, 77, 78, 79, 80, 83).forEach { titles.remove(it) }   // [SECCIONES-ORDEN-1] 67
    if (allItems.none { Store.isFav(it) }) titles.remove(22)
    if (allItems.none { Store.resumeAt(it) >= 10 }) titles.remove(23)
    if (dupIds.isEmpty()) titles.remove(2)
    if (Guest.isOn(this)) for (gid in Guest.HIDDEN) titles.remove(gid)   // [INVITADO-17]
    for (pid in Perms.hiddenIds(this)) titles.remove(pid)   // [PERMISOS-1]
    // [SECCIONES-8] Entradas que repiten lo que ya tiene su sitio (favoritos, recientes, lo más visto…) o son hermanas (Radio y Mis radios)
    // se agrupan en UNA fila que abre su lista; ninguna función se quita y la búsqueda de Más sigue encontrando cada una.
    val subMenus = linkedMapOf(1001 to listOf(22, 23, 32, 33, 21, 26), 1002 to listOf(45, 46), 1003 to listOf(40, 41, 48))
    val subNames = mapOf(1001 to "Mi biblioteca", 1002 to "Radio", 1003 to "Duplicar pantalla")
    val subStates = mapOf(1001 to "Favoritos, continuar, recientes, lo más visto y resumen", 1002 to "Emisoras y Mis radios",
        1003 to (if (ScreenMirror.active && ScreenMirror.camera == null) "Activada" else "Apagada") + " · calidad " + ScreenMirror.qualityLabel(this) + " · llenar " + ScreenMirror.fillLabel(this))   // [INTERFAZ-2a]
    for ((vid, mem) in subMenus) if (mem.any { titles.containsKey(it) }) titles[vid] = subNames[vid] + ": " + subStates[vid]
    // [REORDENAR-CASA-1b] ahora viven en Video/Audio e Inicio; se quitan de Más para no repetirlos
    listOf(1001, 22, 23, 32, 33, 21, 26, 4, 18, 20, 29, 2, 31, 15, 42, 47).forEach { titles.remove(it) }
    val known = groups.flatMap { it.second }.toSet() + subMenus.values.flatten()
    val inSettings = setOf(11, 12, 13, 14, 16, 17, 1, 5, 6, 7, 8, 9, 28, 35, 44)   // [UI-1b] viven en Ajustes · [MAS-AUDIO-1] 1, 5, 6, 7, 8, 9 y 28 viven en el ⋮
    val extra = titles.keys.filter { it !in known && it !in inSettings }.sorted()
    if (extra.isNotEmpty()) groups.add("Más" to extra)

    val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
    val r = dp(20).toFloat()
    // [MAS-FONDO-1] el mismo fondo que Ajustes (imagen o arte con su capa que oscurece); null = sin fondo elegido
    val fondoImg = BgImage.windowDrawable(this)
    // como en Ajustes [INTERFAZ-d2]: sobre la imagen, el gris se acerca al color del texto para que se lea
    val gris = if (fondoImg == null) col(R.color.vlc_muted)
        else androidx.core.graphics.ColorUtils.blendARGB(col(R.color.vlc_muted), col(R.color.vlc_text), 0.4f)
    val root = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(0, dp(12), 0, dp(20))
        if (fondoImg == null) background = android.graphics.drawable.GradientDrawable().apply {
            // [MAS-VIDRIO-1] el color del tema al 80 %, con o sin imagen de fondo: se ve lo de atrás
            setColor((Themes.color(this@showMoreSheet, R.attr.castvSheetBg) and 0x00FFFFFF) or (0xCC shl 24))
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }
    val sel = android.util.TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackground, sel, true)

    // [UI-MAS-1] Qué grupos están abiertos se recuerda en sus propias preferencias (`castv_more`, fuera de los respaldos).
    val sp = getSharedPreferences("castv_more", android.content.Context.MODE_PRIVATE)
    // [UI-MAS-2] Las funciones nuevas llevan la marca «NUEVO» las 3 primeras veces que se abre Más.
    val newIds = setOf(71, 70, 69, 68, 67, 66, 65, 64, 59, 58, 55, 34, 35, 36, 37, 40, 42, 43, 44, 45, 46, 47, 49, 50, 52, 53, 54, 57, 1002)   // Cámaras, Añadir cámara, Compartir con PC, Mis equipos…
    val opens = sp.getInt("opens", 0)
    if (opens < 3) sp.edit().putInt("opens", opens + 1).apply()
    val showNew = opens < 3
    val content = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
    fun norm(t: String): String =
        java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    fun iconFor(id: Int): Int = when (id) {
        52 -> R.drawable.ic_menu_personas   // [MAS-ESTILO-1]
        53 -> R.drawable.ic_menu_casa   // [MAS-ESTILO-1]
        60 -> R.drawable.ic_menu_mundo   // [MAS-ESTILO-1]
        64 -> R.drawable.ic_menu_escena   // [MAS-ESTILO-1]
        69 -> R.drawable.ic_menu_megafono   // [MAS-ESTILO-1]
        70 -> R.drawable.ic_menu_mic   // [MAS-ESTILO-1]
        71 -> R.drawable.ic_menu_juego   // [MAS-ESTILO-1]
        76 -> R.drawable.ic_menu_llamada   // [MAS-ESTILO-1]
        77 -> R.drawable.ic_menu_campana   // [MAS-ESTILO-1]
        78 -> R.drawable.ic_menu_mic   // [MAS-ESTILO-1]
        79 -> R.drawable.ic_menu_hablar   // [MAS-ESTILO-1]
        80 -> R.drawable.ic_menu_lupa   // [MAS-ESTILO-1]
        81 -> R.drawable.ic_menu_auriculares   // [MAS-ESTILO-1]
        83 -> R.drawable.ic_menu_parlante   // [MAS-ESTILO-1]
        75 -> R.drawable.ic_menu_lapiz
        1001 -> R.drawable.ic_mas_list   // [SECCIONES-8]
        1002 -> R.drawable.ic_mas_eq   // [SECCIONES-8]
        1003 -> R.drawable.ic_mas_mirror   // [INTERFAZ-2a]
        1 -> R.drawable.ic_mas_sort
        2 -> R.drawable.ic_mas_copy
        3 -> if (outPhone) R.drawable.ic_phone else R.drawable.ic_tv
        4 -> R.drawable.ic_mas_list
        5 -> R.drawable.ic_mas_person
        6 -> R.drawable.ic_mas_album
        7 -> R.drawable.ic_mas_timer
        8 -> R.drawable.ic_mas_speed
        9 -> R.drawable.ic_mas_eq
        10 -> R.drawable.ic_tv
        40 -> R.drawable.ic_mas_mirror   // [ESPEJO-1]
        57 -> R.drawable.ic_mas_camera   // [CAMTEL-1]
        41 -> R.drawable.ic_mas_eq   // [ESPEJO-1]
        48 -> R.drawable.ic_tv   // [ESPEJO-LLENAR-1]
        42 -> R.drawable.ic_mas_album   // [FOTOS-TV-1a]
        47 -> R.drawable.ic_mas_folder   // [FOTOS-APP-1]
        49 -> R.drawable.ic_mas_refresh   // [ENVIOS-TV-1]
        50 -> R.drawable.ic_nav_audio   // [FIESTA-27a]
        55 -> R.drawable.ic_vp_play   // [COCHE-42]
        61 -> R.drawable.ic_tv
        62 -> R.drawable.ic_mas_list   // [VIAJE-1]
        63 -> R.drawable.ic_mas_link   // [PORTAPAPELES-1]
        65 -> R.drawable.ic_mas_timer   // [AUTOPRUEBA-1]
        66 -> R.drawable.ic_mas_album   // [BIBLIO-ORDEN]
        67 -> R.drawable.ic_mas_sort   // [SECCIONES-ORDEN-1]
        68 -> R.drawable.ic_mas_list   // [COLECCIONES-1]
        82 -> R.drawable.ic_mas_eq   // [SALA-1]
        59 -> R.drawable.ic_dev_net   // [REORDENAR-CASA-1a]
        54 -> R.drawable.ic_phone   // [ENVIAR-QR-32]
        15 -> R.drawable.ic_mas_link
        25 -> R.drawable.ic_vp_mp3   // [VIDEO-MP3-1b]
        18 -> R.drawable.ic_mas_folder
        19 -> R.drawable.ic_mas_incognito   // [ICONOS-MAS-1]
        51 -> R.drawable.ic_mas_incognito   // [INVITADO-17]
        20 -> R.drawable.ic_mn_visibility   // [ICONOS-MAS-1] No vistos
        21 -> R.drawable.ic_mas_trending   // [TOP-1] [ICONOS-MAS-1]
        32 -> R.drawable.ic_mas_timer   // [LISTAS-INT-1]
        33 -> R.drawable.ic_mn_visibility   // [LISTAS-INT-1]
        28 -> R.drawable.ic_vol_on   // [VOLUMEN-1]
        29 -> R.drawable.ic_mas_album   // [VIDEO-GRID-1]
        31 -> R.drawable.ic_mas_refresh   // [ORG-1] Re-escanear biblioteca
        34 -> R.drawable.ic_mas_camera    // [CAMARAS-1]
        35 -> R.drawable.ic_mas_cam_add   // [CAMARAS-1]
        36 -> R.drawable.ic_mas_folder   // [FTP-1]
        37 -> R.drawable.ic_phone   // [FTP-3]
        43 -> R.drawable.ic_vol_on   // [PODCASTS-1a]
        44 -> R.drawable.ic_mas_link   // [PODCASTS-1a]
        45 -> R.drawable.ic_mas_eq   // [RADIO-1a]
        46 -> R.drawable.ic_mas_list   // [RADIO-1b]
        26 -> R.drawable.ic_mas_chart   // [RESUMEN-1] [ICONOS-MAS-1]
        22 -> R.drawable.ic_vp_star   // [TABS-1]
        23 -> R.drawable.ic_vp_play   // [TABS-1]
        else -> R.drawable.ic_nav_more
    }

    // [MAS-ICONOS-1] icono con el color de acento en su círculo translúcido, igual que la portada de Ajustes
    fun circleIcon(res: Int) = android.widget.ImageView(this).apply {
        setImageResource(res)
        val acc = accentColor()
        setColorFilter(acc)
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor((acc and 0x00FFFFFF) or 0x2B000000)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = android.widget.LinearLayout.LayoutParams(dp(44), dp(44))
    }
    fun groupIcon(name: String): Int = when (name) {
        "Reproducir" -> R.drawable.ic_vp_play
        "TV" -> R.drawable.ic_tv
        "En la sala" -> R.drawable.ic_menu_personas
        "Sonido y voz" -> R.drawable.ic_menu_parlante
        "Casa" -> R.drawable.ic_menu_casa
        "Equipos" -> R.drawable.ic_dev_net
        "Privacidad" -> R.drawable.ic_mas_incognito
        else -> R.drawable.ic_nav_more
    }

    var render: (String) -> Unit = { _ -> }
    var lastQuery = ""
    // [INTERFAZ-1a] Vuelve a leer el texto de una fila y repinta sin cerrar la hoja.
    fun refresh(id: Int) {
        val m = PopupMenu(this, navMore)
        fillMainMenu(m.menu)
        val t = m.menu.findItem(id)?.title?.toString()
        if (t != null) titles[id] = t else titles.remove(id)
        render(lastQuery)
    }
    fun overMore(block: () -> Unit) {
        overSheet = true
        try { block() } finally { overSheet = false }
    }
    fun mirrorNote() = if (ScreenMirror.active) " (se aplica al duplicar de nuevo)" else ""
    // [SECCIONES-8] [INTERFAZ-2a] Lista de una entrada agrupada en una hoja: elegir una hace lo mismo que antes; Atrás o tocar fuera vuelve a Más.
    // Calidad y llenar la TV se eligen en su panel y, al terminar, se vuelve a esta lista con el estado al día.
    fun showSub(vid: Int) {
        val ids = (subMenus[vid] ?: emptyList()).filter { titles.containsKey(it) }
        val items = ids.map { sid ->
            val full = (titles[sid] ?: "").removePrefix("📁 ")
            val cut = full.indexOf(": ")
            (if (cut > 0) full.substring(0, cut) else full) to (if (cut > 0) full.substring(cut + 2) else "")
        }
        Hojas.menuIconos(this, subNames[vid] ?: "", items, { circleIcon(iconFor(ids[it])) }, { showMoreSheet() }) { i ->   // [MAS-ICONOS-2]
            val sid = ids[i]
            if (sid == 41) {
                Hojas.choice(this@showMoreSheet, "Calidad al duplicar", ScreenMirror.qualityNames(), ScreenMirror.quality(this@showMoreSheet), { showSub(vid) }) { q ->
                    ScreenMirror.setQuality(this@showMoreSheet, q)
                    if (ScreenMirror.active) overMore { toast("Calidad al duplicar: " + ScreenMirror.qualityLabel(this@showMoreSheet) + mirrorNote()) }
                    refresh(41)
                    showSub(vid)
                }
            } else if (sid == 48) {
                Hojas.choice(this@showMoreSheet, "Llenar la TV al duplicar", ScreenMirror.fillNames(), ScreenMirror.fillMode(this@showMoreSheet), { showSub(vid) }) { q ->
                    ScreenMirror.setFill(this@showMoreSheet, q)
                    if (ScreenMirror.active) overMore { toast("Llenar la TV: " + ScreenMirror.fillLabel(this@showMoreSheet) + mirrorNote()) }
                    refresh(48)
                    showSub(vid)
                }
            } else {
                fromMore = true
                try { runMenuAction(sid) } finally { fromMore = false }
            }
        }
    }
    render = { query: String ->
        lastQuery = query
        content.removeAllViews()
        val q = norm(query.trim())
        val filtering = q.isNotEmpty()
        var any = false
        for ((name, ids) in groups) {
            val expanded = if (filtering) ids.flatMap { subMenus[it] ?: listOf(it) } else ids   // [SECCIONES-8] al buscar salen las opciones sueltas
            val shown = expanded.filter { titles.containsKey(it) && (!filtering || norm(titles[it] ?: "").contains(q)) }
            if (shown.isEmpty()) continue
            any = true
            val isOpen = sp.getBoolean("open2_" + name, name == "Reproducir" || name == "TV")
            val head = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                // [MAS-ESTILO-1] cada título va en su panel translúcido: se lee sobre la imagen y se ve que se toca
                setPadding(dp(16), dp(8), dp(16), dp(8))
                minimumHeight = dp(44)
                // [MAS-TITULOS-2] la sección abierta va más fuerte y con borde de 2 dp que las plegadas
                background = if (isOpen && !filtering) Tarjeta.activa(this@showMoreSheet, 0x66) else Tarjeta.cabecera(this@showMoreSheet)
                if (!filtering) {
                    foreground = ContextCompat.getDrawable(this@showMoreSheet, sel.resourceId)
                    setOnClickListener {
                        sp.edit().putBoolean("open2_" + name, !isOpen).apply()
                        render(query)
                    }
                }
            }
            head.addView(circleIcon(groupIcon(name)))   // [MAS-ICONOS-1]
            head.addView(TextView(this).apply {
                text = if (!filtering && !isOpen) name + " · " + shown.size else name
                textSize = Tipo.FILA
                setTypeface(null, android.graphics.Typeface.BOLD)   // [MAS-TITULOS-1]
                setTextColor(col(R.color.vlc_text))
                layoutParams = android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
            })
            if (!filtering) {
                head.addView(TextView(this).apply {
                    text = if (isOpen) "▾" else "▸"
                    textSize = 22f
                    setTextColor(accentColor())   // [MAS-TITULOS-1]
                })
            }
            content.addView(head, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(8), dp(16), dp(4)) })
            if (!filtering && !isOpen) continue
            // [MAS-CLAUDE-1] Una tarjeta redondeada por grupo, una opción por fila y línea fina entre filas.
            // El relleno sigue siendo translúcido (R14): mismo tono que el buscador.
            val card = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                background = Tarjeta.fondo(this@showMoreSheet)   // [TARJETA-1] receta única
                clipToOutline = true
            }
            run {
                for ((idx, id) in shown.withIndex()) {
                    if (idx > 0) {
                        card.addView(View(this).apply {
                            setBackgroundColor((col(R.color.vlc_muted) and 0x00FFFFFF) or 0x33000000)
                        }, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(74) })
                    }
                    // [MAS-1] Fila con icono propio, título y estado en texto gris pequeño debajo.
                    val full = (titles[id] ?: "").removePrefix("📁 ")
                    val cut = full.indexOf(": ")
                    val label = if (cut > 0) full.substring(0, cut) else full
                    val state = if (cut > 0) full.substring(cut + 2) else ""
            val iconRes = iconFor(id)
                    val row = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.HORIZONTAL
                        gravity = android.view.Gravity.CENTER_VERTICAL
                        minimumHeight = dp(50)   // [MAS-ESTILO-1] filas más bajas
                        setPadding(dp(16), dp(5), dp(14), dp(5))
                        setBackgroundResource(sel.resourceId)
                        setOnClickListener {
                            if (id in subMenus) { sheet.dismiss(); showSub(id); return@setOnClickListener }   // [SECCIONES-8]
                            if (id == 2 || id == 19 || id == 20 || id == 29) {   // [INTERFAZ-1a] interruptores: Más se queda
                                overMore { runMenuAction(id) }
                                refresh(id)
                                return@setOnClickListener
                            }
                            if (id == 41) {   // [INTERFAZ-1a] selector encima de Más
                                Hojas.choice(this@showMoreSheet, "Calidad al duplicar", ScreenMirror.qualityNames(), ScreenMirror.quality(this@showMoreSheet)) { i ->
                                    ScreenMirror.setQuality(this@showMoreSheet, i)
                                    if (ScreenMirror.active) overMore { toast("Calidad al duplicar: " + ScreenMirror.qualityLabel(this@showMoreSheet) + mirrorNote()) }
                                    refresh(41)
                                }
                                return@setOnClickListener
                            }
                            if (id == 48) {
                                Hojas.choice(this@showMoreSheet, "Llenar la TV al duplicar", ScreenMirror.fillNames(), ScreenMirror.fillMode(this@showMoreSheet)) { i ->
                                    ScreenMirror.setFill(this@showMoreSheet, i)
                                    if (ScreenMirror.active) overMore { toast("Llenar la TV: " + ScreenMirror.fillLabel(this@showMoreSheet) + mirrorNote()) }
                                    refresh(48)
                                }
                                return@setOnClickListener
                            }
                            if (id in 34..39 || id == 53 || id == 54) MainActivity.moreReturn = true   // [MAS-VOLVER-1] pantallas que se abren desde Más
                            sheet.dismiss()
                            fromMore = true   // [MAS-VOLVER-2]
                            try { runMenuAction(id) } finally { fromMore = false }
                        }
                    }
                    row.addView(circleIcon(iconRes))   // [MAS-ICONOS-1]
                    val texts = android.widget.LinearLayout(this).apply {
                        orientation = android.widget.LinearLayout.VERTICAL
                        layoutParams = android.widget.LinearLayout.LayoutParams(
                            0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }   // [MENUS-2] [MAS-CLAUDE-1]
                    }
                    texts.addView(TextView(this).apply {
                        text = label
                        textSize = Tipo.FILA   // [MENUS-2] [MAS-CLAUDE-1]
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setTextColor(col(R.color.vlc_text))
                    })
                    if (state.isNotEmpty()) {
                        texts.addView(TextView(this).apply {
                            text = state
                            textSize = Tipo.METADATO   // [MENUS-2][MAS-12SP]
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            setTextColor(gris)
                        })
                    }
                    row.addView(texts)
                    if (showNew && id in newIds) {   // [UI-MAS-2] relleno de acento y letra oscura, 11 sp
                        row.addView(TextView(this).apply {
                            text = "NUEVO"
                            textSize = Tipo.METADATO
                            setTypeface(null, android.graphics.Typeface.BOLD)
                            setTextColor(0xFF111111.toInt())
                            setPadding(dp(6), dp(2), dp(6), dp(2))
                            background = android.graphics.drawable.GradientDrawable().apply {
                                setColor(accentColor())
                                cornerRadius = dp(8).toFloat()
                            }
                        })
                    }
                    card.addView(row, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))   // [MAS-CLAUDE-1]
                }
            }
            content.addView(card, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), 0, dp(16), dp(2)) })
        }
        // [MAS-AJUSTES-1] «Ajustes» casi al final, en su propia tarjeta [MAS-AUDIO-1] (mismo relleno translúcido, R14); pantalla Ajustes.
        if (!filtering || norm("Ajustes interfaz video tv respaldo red").contains(q)) {
            any = true
            val setCard = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                background = Tarjeta.fondo(this@showMoreSheet)   // [TARJETA-1] receta única
                clipToOutline = true
            }
            val setRow = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(58)
                setPadding(dp(16), dp(8), dp(14), dp(8))
                setBackgroundResource(sel.resourceId)
                setOnClickListener {
                    if (Perms.blocksSettings(this@showMoreSheet)) { toast("🔒 Ajustes no está disponible en este perfil"); return@setOnClickListener }   // [PERMISOS-1]
                    MainActivity.moreReturn = true   // [MAS-VOLVER-1]
                    sheet.dismiss()
                    startActivityForResult(Intent(this@showMoreSheet, SettingsActivity::class.java), reqSettings)
                }
            }
            setRow.addView(circleIcon(R.drawable.ic_mas_settings))   // [MAS-ICONOS-1]
            val setTexts = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) }
            }
            setTexts.addView(TextView(this).apply {
                text = "Ajustes"
                textSize = Tipo.FILA
                setTextColor(col(R.color.vlc_text))
            })
            setTexts.addView(TextView(this).apply {
                text = "Interfaz, video, TV, respaldo y más"
                textSize = Tipo.METADATO
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(gris)
            })
            setRow.addView(setTexts)
            setCard.addView(setRow, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            content.addView(setCard, android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(14), dp(16), dp(4)) })
        }
        if (!any) {
            content.addView(TextView(this).apply {
                text = "No hay opciones con «" + query.trim() + "»"
                textSize = Tipo.SECUNDARIO
                setTextColor(gris)
                setPadding(dp(20), dp(16), dp(20), dp(8))
            })
        }
    }

    // [UI-MAS-1] Buscador: relleno translúcido (R14), icono y sin teclado al abrir.
    val search = android.widget.EditText(this).apply {
        hint = "Buscar opción…"
        textSize = Tipo.SECUNDARIO
        isSingleLine = true
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        setTextColor(col(R.color.vlc_text))
        setHintTextColor(col(R.color.vlc_muted))
        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
        compoundDrawableTintList = android.content.res.ColorStateList.valueOf(col(R.color.vlc_muted))
        compoundDrawablePadding = dp(8)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (fondoImg == null) (col(R.color.vlc_muted) and 0x00FFFFFF) or 0x26000000
                else Themes.color(this@showMoreSheet, R.attr.castvChipBg))   // [MAS-FONDO-1] como el buscador de Ajustes
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
        })
        setOnEditorActionListener { v, _, _ ->
            val imm = this@showMoreSheet.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.hideSoftInputFromWindow(v.windowToken, 0)
            true
        }
    }
    root.addView(search, android.widget.LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(16), dp(2), dp(16), dp(4)) })
    root.addView(content)
    render("")

    val scroll = androidx.core.widget.NestedScrollView(this)
    scroll.addView(root)
    if (fondoImg != null) {   // [MAS-FONDO-1] el fondo va en el marco que no se desplaza: la imagen queda quieta
        scroll.background = fondoImg
        scroll.isFillViewport = true
        scroll.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height + r.toInt(), r)   // solo se redondea arriba
            }
        }
        scroll.clipToOutline = true
    }
    sheet.setContentView(scroll)
    if (fondoImg != null) {   // a toda la altura, para que la transparencia sea igual en todo el menú
        for (v in listOfNotNull(scroll, scroll.parent as? View)) {
            v.layoutParams = v.layoutParams.apply { height = ViewGroup.LayoutParams.MATCH_PARENT }
        }
        sheet.behavior.skipCollapsed = true
    }
    (scroll.parent as? View)?.setBackgroundColor(0)   // deja ver las esquinas redondeadas
    sheet.window?.setSoftInputMode(
        android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    // [SECCIONES-5] mientras la hoja sube, un velo más oscuro tapa los textos de detrás; al llegar, vuelve al de siempre
    val dim = 0.35f   // [MAS-VIDRIO-1] velo suave para que la transparencia se note
    sheet.window?.setDimAmount(dim)
    // [MAS-VIDRIO-1] desde Android 12, lo de atrás se ve desenfocado (si el teléfono lo permite) y el texto se lee mejor
    if (fondoImg == null && Build.VERSION.SDK_INT >= 31) sheet.window?.let { w ->
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        w.attributes = w.attributes.apply { blurBehindRadius = dp(24) }
    }
    val animScale = CastvMotion.scale(this)
    if (animScale > 0f) sheet.window?.setDimAmount(0.9f)
    sheet.setOnShowListener {
        sheet.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        if (animScale > 0f) android.animation.ValueAnimator.ofFloat(0.9f, dim).apply {
            startDelay = (260 * animScale).toLong()
            duration = 200
            addUpdateListener { if (sheet.isShowing) sheet.window?.setDimAmount(it.animatedValue as Float) }
            start()
        }
    }
    sheet.show()
}

// ------------------------------------------- [TOP-1] Lo más visto
