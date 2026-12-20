package com.castv.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import com.castv.app.ColeccionesLogica.Col
import com.castv.app.ColeccionesLogica.Entrada

/**
 * [ETIQ-SUELTAS-1] Las etiquetas sueltas (`Etiquetas`) se ven aquí mismo: Más › Colecciones › «🏷 Etiquetas»; una etiqueta se abre como una colección de solo lectura.
 * [COLECCIONES-2] Ahora también guardan canales (c), enlaces (l) y fotos (f): el menú de un canal, el de un enlace del historial y el visor de fotos
 * suman «Añadir a colección…». Las fotos son direcciones de este teléfono: se intenta conservar el permiso de lectura y, si ya no se pueden abrir, se saltan.
 * [COLECCIONES-1] Colecciones propias («Cine en familia»): listas que guardan una referencia a cada elemento,
 * no una copia. Más › «Colecciones» las crea, renombra y borra; el ⋮ de un video o una canción las llena.
 * Se guardan en `castv_colecciones` (clave `data`, JSON) y viajan en el respaldo. No se anota nada en el `/log`.
 * Son aparte de las listas de reproducción de siempre (Store.lists): no se mezclan.
 */
object Colecciones {
    private fun prefs(c: Context) = c.getSharedPreferences("castv_colecciones", Context.MODE_PRIVATE)

    private fun leer(c: Context): MutableList<Col> {
        val out = ArrayList<Col>()
        try {
            val arr = JSONArray(prefs(c).getString("data", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val col = Col(o.optString("n"))
                if (col.nombre.isEmpty()) continue
                val ea = o.optJSONArray("e") ?: JSONArray()
                for (j in 0 until ea.length()) {
                    val x = ea.getJSONObject(j)
                    val k = x.optString("k")
                    if (k.length != 1 || ColeccionesLogica.TIPOS.indexOf(k[0]) < 0) continue
                    val r = x.optString("r")
                    if (r.isEmpty()) continue
                    col.entradas.add(Entrada(k[0], r, x.optString("t")))
                }
                out.add(col)
            }
        } catch (e: Exception) { DebugLog.err("COLECCIONES leer", e) }
        return out
    }

    private fun guardar(c: Context, cols: List<Col>) {
        try {
            val arr = JSONArray()
            for (col in cols) {
                val ea = JSONArray()
                for (e in col.entradas) ea.put(JSONObject().put("k", e.tipo.toString()).put("r", e.ref).put("t", e.titulo))
                arr.put(JSONObject().put("n", col.nombre).put("e", ea))
            }
            prefs(c).edit().putString("data", arr.toString()).apply()
        } catch (e: Exception) { DebugLog.err("COLECCIONES guardar", e) }
    }

    @Synchronized fun nombres(c: Context): List<String> = leer(c).map { it.nombre }
    @Synchronized fun entradas(c: Context, nombre: String): List<Entrada> = leer(c).firstOrNull { it.nombre == nombre }?.entradas?.toList() ?: emptyList()
    @Synchronized fun contiene(c: Context, nombre: String, tipo: Char, ref: String): Boolean = ColeccionesLogica.contiene(leer(c), nombre, tipo, ref)

    @Synchronized fun crear(c: Context, nombre: String): Boolean {
        val l = leer(c)
        return ColeccionesLogica.crearEn(l, nombre).also { if (it) guardar(c, l) }
    }

    @Synchronized fun renombrar(c: Context, viejo: String, nuevo: String): Boolean {
        val l = leer(c)
        return ColeccionesLogica.renombrarEn(l, viejo, nuevo).also { if (it) guardar(c, l) }
    }

    @Synchronized fun borrar(c: Context, nombre: String) {
        val l = leer(c)
        if (ColeccionesLogica.borrarEn(l, nombre)) guardar(c, l)
    }

    /** 0 = añadido · 1 = ya estaba · 2 = llena · 3 = no existe. */
    @Synchronized fun anadir(c: Context, nombre: String, e: Entrada): Int {
        val l = leer(c)
        return ColeccionesLogica.anadirEn(l, nombre, e).also { if (it == 0) guardar(c, l) }
    }

    @Synchronized fun quitar(c: Context, nombre: String, tipo: Char, ref: String) {
        val l = leer(c)
        if (ColeccionesLogica.quitarEn(l, nombre, tipo, ref)) guardar(c, l)
    }

    // ------------------------------------------------------------ Pantallas (hojas inferiores, estilo de Más)

    private fun icono(t: Char): String = when (t) { 'v' -> "🎬"; 'a' -> "🎵"; 'c' -> "📺"; 'l' -> "🔗"; 'f' -> "🖼"; else -> "•" }
    private fun tipoTexto(t: Char): String = when (t) { 'v' -> "Video"; 'a' -> "Canción"; 'c' -> "Canal"; 'l' -> "Enlace"; 'f' -> "Foto"; else -> "" }
    private fun esMedio(t: Char) = t == 'v' || t == 'a'

    // [ETIQ-SUELTAS-1] Una etiqueta se abre con las mismas pantallas que una colección: su «nombre» lleva este marcador delante (un nombre de colección nunca lo lleva).
    private const val ETQ = "\u0001"
    private fun esEtq(n: String) = n.startsWith(ETQ)
    private fun fuente(c: Context, n: String): List<Entrada> = if (esEtq(n)) Etiquetas.entradas(c, n.substring(1)) else entradas(c, n)
    private fun nombreVisible(n: String) = if (esEtq(n)) "🏷 " + n.substring(1) else n

    /** Más › «Colecciones»: la lista de colecciones. [volver] reabre Más (null si no se vino de Más). */
    fun panel(a: MainActivity, volver: (() -> Unit)?) {
        val ns = nombres(a)
        val items = ArrayList<Pair<String, String>>()
        for (n in ns) items.add("📚 $n" to ColeccionesLogica.cuentaTexto(entradas(a, n).size))
        items.add("＋ Nueva colección…" to "")
        val nEt = Etiquetas.nombres(a).size
        items.add("🏷 Etiquetas" to (if (nEt == 0) "Ninguna aún" else "$nEt"))   // [ETIQ-SUELTAS-1]
        Hojas.menu(a, "Colecciones", items, volver) { i ->
            if (i == ns.size) nueva(a) { n -> abrir(a, n, volver) }
            else if (i == ns.size + 1) panelEtiquetas(a, volver)
            else abrir(a, ns[i], volver)
        }
    }

    /** [ETIQ-SUELTAS-1] Más › Colecciones › «🏷 Etiquetas»: cada etiqueta con cuántos elementos la llevan; tocarla abre sus elementos. */
    private fun panelEtiquetas(a: MainActivity, volver: (() -> Unit)?) {
        val ns = Etiquetas.nombres(a)
        if (ns.isEmpty()) {
            a.toast("Aún no hay etiquetas: se ponen desde «Añadir a colección…» › «🏷 Etiquetas…»")
            panel(a, volver)
            return
        }
        val items = ArrayList<Pair<String, String>>()
        for ((n, k) in ns) items.add("🏷 $n" to ColeccionesLogica.cuentaTexto(k))
        Hojas.menu(a, "Etiquetas", items, { panel(a, volver) }) { i -> abrir(a, ETQ + ns[i].first, volver) }
    }

    private fun nueva(a: MainActivity, despues: (String) -> Unit) {
        Hojas.input(a, "Nueva colección", "Nombre, por ejemplo: Cine en familia", "Crear") { txt ->
            val n = ColeccionesLogica.limpiarNombre(txt)
            when {
                n.isEmpty() -> a.toast("Escribe un nombre")
                crear(a, n) -> despues(n)
                else -> a.toast("Ya hay una colección con ese nombre, o llegaste al máximo (${ColeccionesLogica.MAX_COL})")
            }
        }
    }

    private fun abrir(a: MainActivity, nombre: String, volver: (() -> Unit)?) {
        val es = fuente(a, nombre)   // [ETIQ-SUELTAS-1]
        val etq = esEtq(nombre)
        val items = ArrayList<Pair<String, String>>()
        val acc = ArrayList<() -> Unit>()
        fun fila(label: String, detalle: String, f: () -> Unit) { items.add(label to detalle); acc.add(f) }
        if (es.any { esMedio(it.tipo) }) fila("▶ Reproducir los del teléfono", "Videos y canciones, en el orden de la colección") { reproducirTodo(a, nombre) }
        if (es.any { it.tipo == 'f' }) fila("🖼 Ver las fotos", "En el visor, en el orden de la colección") { fotos(a, es.filter { it.tipo == 'f' }, nombre, volver, false) }   // [COLECCIONES-2]
        for (e in es) fila(icono(e.tipo) + " " + e.titulo.ifEmpty { "(sin título)" }, tipoTexto(e.tipo)) { entradaMenu(a, nombre, e, volver) }
        if (etq) {   // [ETIQ-SUELTAS-1] una etiqueta no se renombra: se quita de todo y se vuelve a poner
            val tag = nombre.substring(1)
            fila("🗑 Quitar la etiqueta de todo", "Los archivos no se borran, solo la etiqueta") {
                Hojas.menu(a, "¿Quitar «$tag» de todo?", listOf("Sí, quitarla" to "", "No, dejarla" to ""), { abrir(a, nombre, volver) }) { i ->
                    if (i == 0) { Etiquetas.quitarEtiqueta(a, tag); a.toast("🗑 Etiqueta quitada"); panelEtiquetas(a, volver) } else abrir(a, nombre, volver)
                }
            }
        } else {
            fila("✏️ Renombrar colección", "") {
                Hojas.input(a, "Renombrar «$nombre»", "Nombre nuevo", "Guardar") { txt ->
                    if (renombrar(a, nombre, txt)) abrir(a, ColeccionesLogica.limpiarNombre(txt), volver)
                    else { a.toast("No se pudo: nombre vacío o repetido"); abrir(a, nombre, volver) }
                }
            }
            fila("🗑 Borrar colección", "Los archivos no se borran, solo la colección") {
                Hojas.menu(a, "¿Borrar «$nombre»?", listOf("Sí, borrar la colección" to "", "No, dejarla" to ""), { abrir(a, nombre, volver) }) { i ->
                    if (i == 0) { borrar(a, nombre); a.toast("🗑 Colección borrada"); panel(a, volver) } else abrir(a, nombre, volver)
                }
            }
        }
        Hojas.menu(a, nombreVisible(nombre) + " · " + ColeccionesLogica.cuentaTexto(es.size), items, { if (etq) panelEtiquetas(a, volver) else panel(a, volver) }) { i -> acc[i]() }
    }

    private fun entradaMenu(a: MainActivity, nombre: String, e: Entrada, volver: (() -> Unit)?) {
        val abrirTxt = when (e.tipo) { 'f' -> "🖼 Ver la foto"; 'c', 'l' -> "▶ Ver en el teléfono"; else -> "▶ Abrir" }   // [COLECCIONES-2]
        val ops = listOf(abrirTxt to "", "📺 Enviar a la TV" to "", (if (esEtq(nombre)) "➖ Quitar esta etiqueta" else "➖ Quitar de la colección") to "")
        Hojas.menu(a, e.titulo.ifEmpty { "(sin título)" }, ops, { abrir(a, nombre, volver) }) { i ->
            when (i) {
                0 -> abrirEntrada(a, nombre, volver, e, false)
                1 -> abrirEntrada(a, nombre, volver, e, true)
                else -> {
                    if (esEtq(nombre)) Etiquetas.quitarDe(a, e.tipo, e.ref, nombre.substring(1)) else quitar(a, nombre, e.tipo, e.ref)   // [ETIQ-SUELTAS-1]
                    a.toast("➖ Quitado de «" + nombreVisible(nombre) + "»")
                    if (fuente(a, nombre).isEmpty() && esEtq(nombre)) panelEtiquetas(a, volver) else abrir(a, nombre, volver)
                }
            }
        }
    }

    /** Busca en las dos bibliotecas (videos y música) los elementos con esas claves y los entrega ya en el hilo de la pantalla. */
    private fun resolver(a: MainActivity, refs: Set<String>, ok: (Map<String, MediaItem>) -> Unit) {
        val app = a.applicationContext
        thread {
            val mapa = HashMap<String, MediaItem>()
            try {
                val hidden = app.getSharedPreferences("castv", Context.MODE_PRIVATE).getStringSet("hidden_folders", emptySet()) ?: emptySet()
                if (refs.any { it.startsWith("v|") })
                    for (m in MediaScanner.scanVideos(app)) if (m.folder !in hidden) mapa[Store.key(m)] = m
                if (refs.any { it.startsWith("a|") })
                    for (m in MediaScanner.scanMusic(app)) if (m.folder !in hidden) { val t = Store.applyTag(m); mapa[Store.key(t)] = t }
            } catch (e: Exception) { DebugLog.err("COLECCIONES buscar", e) }
            a.runOnUiThread { ok(mapa) }
        }
    }

    private fun abrirEntrada(a: MainActivity, nombre: String, volver: (() -> Unit)?, e: Entrada, tv: Boolean) {
        if (e.tipo == 'f') { fotos(a, listOf(e), nombre, volver, tv); return }   // [COLECCIONES-2]
        if (e.tipo == 'c' || e.tipo == 'l') {   // [COLECCIONES-2] canales y enlaces salen por el mismo camino que el historial de enlaces
            if (!e.ref.contains("://")) { a.toast("Este elemento no tiene un enlace válido"); return }
            val tit = e.titulo.ifEmpty { null }
            if (tv) TvElegir.antesDeEnviar(a) { a.playLink(e.ref, true, tit) } else a.playLink(e.ref, false, tit)
            return
        }
        resolver(a, setOf(e.ref)) { mapa ->
            val m = mapa[e.ref]
            if (m == null) {
                a.toast("No se encontró «${e.titulo}»: puede que se haya borrado o cambiado de carpeta")
                return@resolver
            }
            if (tv) a.searchSendItemToTv(m) else a.searchPlayItem(listOf(m), 0)
        }
    }

    private fun reproducirTodo(a: MainActivity, nombre: String) {
        val es = fuente(a, nombre).filter { esMedio(it.tipo) }   // [ETIQ-SUELTAS-1]
        resolver(a, es.map { it.ref }.toSet()) { mapa ->
            val lista = es.mapNotNull { mapa[it.ref] }
            if (lista.isEmpty()) { a.toast("No se encontró ninguno: puede que se hayan borrado o cambiado de carpeta"); return@resolver }
            val faltan = es.size - lista.size
            if (faltan > 0) a.toast("$faltan no se encontraron y se saltan")
            a.searchPlayItem(lista, 0)
        }
    }

    /** [COLECCIONES-2] Abre o manda a la TV las fotos [es]: solo las que todavía se pueden leer; las demás se saltan y se dice cuántas. */
    private fun fotos(a: MainActivity, es: List<Entrada>, nombre: String, volver: (() -> Unit)?, tv: Boolean) {
        val app = a.applicationContext
        thread {
            val buenas = ArrayList<Uri>()
            var faltan = 0
            for (e in es) {
                val u = try { Uri.parse(e.ref) } catch (x: Exception) { null }
                var ok = false
                if (u != null) {
                    try { app.contentResolver.openInputStream(u)?.use { ok = true } } catch (x: Exception) { }
                }
                if (ok && u != null) buenas.add(u) else faltan++
            }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                if (buenas.isEmpty()) {
                    a.toast("No se pudo abrir: puede que la foto se haya borrado, movido o que Android ya no deje leerla")
                    return@runOnUiThread
                }
                if (faltan > 0) a.toast("$faltan no se pudieron abrir y se saltan")
                if (tv) { a.stopCurrentPlayback(); FotosTv.start(a, buenas) }
                else PhotoViewer.show(a, buenas, { abrir(a, nombre, volver) }, null) { lista -> a.stopCurrentPlayback(); FotosTv.start(a, lista) }
            }
        }
    }

    // ------------------------------------------------------------ [COLECCIONES-2] Desde un canal, un enlace o una foto (cualquier pantalla)

    /** Las colecciones no están en modo invitado ni donde Perms las bloquea (el mismo id 68 de Más). */
    fun disponible(c: Context): Boolean = !Guest.isOn(c) && !Perms.blocks(c, 68)

    private fun aviso(a: Context, msg: String) { Toast.makeText(a, msg, Toast.LENGTH_SHORT).show() }

    /** Diálogo «Añadir a colección» para un canal ('c'), un enlace ('l') o una foto ('f'): ✓ en las que ya lo tienen; tocar una con ✓ lo quita. */
    fun anadirDialog(a: Activity, tipo: Char, ref: String, titulo: String) {
        val ns = nombres(a)
        val labels = ArrayList<String>()
        for (n in ns) labels.add((if (contiene(a, n, tipo, ref)) "✓ " else "") + n)
        labels.add("＋ Nueva colección…")
        labels.add("🏷 Etiquetas…" + Etiquetas.de(a, tipo, ref).let { if (it.isEmpty()) "" else "  (" + it.joinToString(", ").take(40) + ")" })   // [ETIQ-SUELTAS-1]
        androidx.appcompat.app.AlertDialog.Builder(a)
            .setTitle("Colecciones y etiquetas")
            .setItems(labels.toTypedArray()) { _, i ->
                if (i == ns.size) nuevaGeneral(a) { n -> alternarGeneral(a, n, tipo, ref, titulo) }
                else if (i == ns.size + 1) Etiquetas.dialogo(a, tipo, ref, titulo)
                else alternarGeneral(a, ns[i], tipo, ref, titulo)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Desde el visor de fotos: intenta conservar el permiso de lectura de la foto y abre el diálogo. */
    fun anadirFoto(a: Activity, u: Uri) {
        try { a.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) { }   // si el selector no lo permitió, sigue sin él
        anadirDialog(a, 'f', u.toString(), nombreDeFoto(a, u))
    }

    /** La acción «📚» del visor de fotos, o null donde las colecciones no están (invitado, permisos). */
    fun accionFoto(a: Activity): ((Uri) -> Unit)? {
        if (!disponible(a)) return null
        return { u -> anadirFoto(a, u) }
    }

    private fun nombreDeFoto(a: Context, u: Uri): String {
        try {
            a.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) { val s = c.getString(0); if (!s.isNullOrBlank()) return s }
            }
        } catch (e: Exception) { }
        return "Foto"
    }

    private fun nuevaGeneral(a: Activity, despues: (String) -> Unit) {
        val et = android.widget.EditText(a)
        et.hint = "Nombre, por ejemplo: Cine en familia"
        et.setSingleLine(true)
        val caja = android.widget.FrameLayout(a)
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        caja.setPadding(pad, pad / 2, pad, 0)
        caja.addView(et)
        androidx.appcompat.app.AlertDialog.Builder(a)
            .setTitle("Nueva colección")
            .setView(caja)
            .setPositiveButton("Crear") { _, _ ->
                val n = ColeccionesLogica.limpiarNombre(et.text.toString())
                when {
                    n.isEmpty() -> aviso(a, "Escribe un nombre")
                    crear(a, n) -> despues(n)
                    else -> aviso(a, "Ya hay una colección con ese nombre, o llegaste al máximo (${ColeccionesLogica.MAX_COL})")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun alternarGeneral(a: Activity, nombre: String, tipo: Char, ref: String, titulo: String) {
        if (contiene(a, nombre, tipo, ref)) {
            quitar(a, nombre, tipo, ref)
            aviso(a, "➖ Quitado de «$nombre»")
            return
        }
        when (anadir(a, nombre, Entrada(tipo, ref, titulo.ifEmpty { "(sin título)" }))) {
            0 -> aviso(a, "➕ En «$nombre»: " + titulo.take(40))
            2 -> aviso(a, "«$nombre» está llena (máximo ${ColeccionesLogica.MAX_ENT})")
            else -> aviso(a, "No se pudo añadir")
        }
    }

    // ------------------------------------------------------------ Desde el ⋮ de un video o una canción

    fun anadirDialog(a: MainActivity, item: MediaItem) {
        val tipo = if (item.isMusic) 'a' else 'v'
        val ref = Store.key(item)
        val ns = nombres(a)
        val items = ArrayList<Pair<String, String>>()
        for (n in ns) items.add((if (contiene(a, n, tipo, ref)) "✓ " else "") + n to "")
        items.add("＋ Nueva colección…" to "")
        items.add("🏷 Etiquetas…" to Etiquetas.de(a, tipo, ref).joinToString(", ").take(40))   // [ETIQ-SUELTAS-1]
        Hojas.menu(a, "Colecciones y etiquetas", items) { i ->
            if (i == ns.size) nueva(a) { n -> alternar(a, n, item, tipo, ref) }
            else if (i == ns.size + 1) Etiquetas.dialogo(a, tipo, ref, a.prettyTitle(item))
            else alternar(a, ns[i], item, tipo, ref)
        }
    }

    private fun alternar(a: MainActivity, nombre: String, item: MediaItem, tipo: Char, ref: String) {
        if (contiene(a, nombre, tipo, ref)) {
            quitar(a, nombre, tipo, ref)
            a.toast("➖ Quitado de «$nombre»")
            return
        }
        when (anadir(a, nombre, Entrada(tipo, ref, a.prettyTitle(item)))) {
            0 -> a.toast("➕ En «$nombre»: " + a.prettyTitle(item))
            2 -> a.toast("«$nombre» está llena (máximo ${ColeccionesLogica.MAX_ENT})")
            else -> a.toast("No se pudo añadir")
        }
    }
}
