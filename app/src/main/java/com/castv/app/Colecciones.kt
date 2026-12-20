package com.castv.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread
import com.castv.app.ColeccionesLogica.Col
import com.castv.app.ColeccionesLogica.Entrada

/**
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

    /** Más › «Colecciones»: la lista de colecciones. [volver] reabre Más (null si no se vino de Más). */
    fun panel(a: MainActivity, volver: (() -> Unit)?) {
        val ns = nombres(a)
        val items = ArrayList<Pair<String, String>>()
        for (n in ns) items.add("📚 $n" to ColeccionesLogica.cuentaTexto(entradas(a, n).size))
        items.add("＋ Nueva colección…" to "")
        Hojas.menu(a, "Colecciones", items, volver) { i ->
            if (i == ns.size) nueva(a) { n -> abrir(a, n, volver) }
            else abrir(a, ns[i], volver)
        }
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
        val es = entradas(a, nombre)
        val items = ArrayList<Pair<String, String>>()
        val acc = ArrayList<() -> Unit>()
        fun fila(label: String, detalle: String, f: () -> Unit) { items.add(label to detalle); acc.add(f) }
        if (es.any { esMedio(it.tipo) }) fila("▶ Reproducir los del teléfono", "Videos y canciones, en el orden de la colección") { reproducirTodo(a, nombre) }
        for (e in es) fila(icono(e.tipo) + " " + e.titulo.ifEmpty { "(sin título)" }, tipoTexto(e.tipo)) { entradaMenu(a, nombre, e, volver) }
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
        Hojas.menu(a, nombre + " · " + ColeccionesLogica.cuentaTexto(es.size), items, { panel(a, volver) }) { i -> acc[i]() }
    }

    private fun entradaMenu(a: MainActivity, nombre: String, e: Entrada, volver: (() -> Unit)?) {
        val ops = listOf("▶ Abrir" to "", "📺 Enviar a la TV" to "", "➖ Quitar de la colección" to "")
        Hojas.menu(a, e.titulo.ifEmpty { "(sin título)" }, ops, { abrir(a, nombre, volver) }) { i ->
            when (i) {
                0 -> abrirEntrada(a, e, false)
                1 -> abrirEntrada(a, e, true)
                else -> { quitar(a, nombre, e.tipo, e.ref); a.toast("➖ Quitado de «$nombre»"); abrir(a, nombre, volver) }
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

    private fun abrirEntrada(a: MainActivity, e: Entrada, tv: Boolean) {
        if (!esMedio(e.tipo)) { a.toast("Este tipo de elemento se abre en la siguiente entrega"); return }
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
        val es = entradas(a, nombre).filter { esMedio(it.tipo) }
        resolver(a, es.map { it.ref }.toSet()) { mapa ->
            val lista = es.mapNotNull { mapa[it.ref] }
            if (lista.isEmpty()) { a.toast("No se encontró ninguno: puede que se hayan borrado o cambiado de carpeta"); return@resolver }
            val faltan = es.size - lista.size
            if (faltan > 0) a.toast("$faltan no se encontraron y se saltan")
            a.searchPlayItem(lista, 0)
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
        Hojas.menu(a, "Añadir a colección", items) { i ->
            if (i == ns.size) nueva(a) { n -> alternar(a, n, item, tipo, ref) }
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
