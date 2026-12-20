package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import com.castv.app.ColeccionesLogica.Entrada
import com.castv.app.EtiquetasLogica.Elem

/**
 * [ETIQ-SUELTAS-1] Etiquetas sueltas: palabras cortas que se ponen a un video, una canción, un canal, un enlace o una foto sin armar una colección.
 * Se ponen desde el mismo «Añadir a colección…» (última fila, «🏷 Etiquetas…») y se ven en Más › Colecciones › «🏷 Etiquetas».
 * Se guardan en `castv_etiquetas` (clave `data`, JSON con tipo, referencia, título y etiquetas) y viajan en el respaldo con la misma limpieza que las
 * colecciones (sin fotos ni canales y enlaces con usuario y clave). No se anota nada en el `/log`.
 */
object Etiquetas {
    private fun prefs(c: Context) = c.getSharedPreferences("castv_etiquetas", Context.MODE_PRIVATE)

    private fun leer(c: Context): MutableList<Elem> {
        val out = ArrayList<Elem>()
        try {
            val arr = JSONArray(prefs(c).getString("data", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val k = o.optString("k")
                if (k.length != 1 || ColeccionesLogica.TIPOS.indexOf(k[0]) < 0) continue
                val r = o.optString("r")
                if (r.isEmpty()) continue
                val ga = o.optJSONArray("g") ?: continue
                val tags = ArrayList<String>()
                for (j in 0 until ga.length()) { val t = ga.optString(j); if (t.isNotEmpty()) tags.add(t) }
                if (tags.isEmpty()) continue
                out.add(Elem(k[0], r, o.optString("t"), tags))
            }
        } catch (e: Exception) { DebugLog.err("ETIQUETAS leer", e) }
        return out
    }

    private fun guardar(c: Context, es: List<Elem>) {
        try {
            val arr = JSONArray()
            for (e in es) {
                val ga = JSONArray()
                for (t in e.tags) ga.put(t)
                arr.put(JSONObject().put("k", e.tipo.toString()).put("r", e.ref).put("t", e.titulo).put("g", ga))
            }
            prefs(c).edit().putString("data", arr.toString()).apply()
        } catch (e: Exception) { DebugLog.err("ETIQUETAS guardar", e) }
    }

    /** Cada etiqueta con cuántos elementos la llevan, en orden alfabético. */
    @Synchronized fun nombres(c: Context): List<Pair<String, Int>> {
        val es = leer(c)
        return EtiquetasLogica.distintas(es).map { it to EtiquetasLogica.cuenta(es, it) }
    }

    @Synchronized fun de(c: Context, tipo: Char, ref: String): List<String> = EtiquetasLogica.de(leer(c), tipo, ref)

    /** [FILTRO-BUSCAR-1] Las etiquetas de cada elemento por su clave (`EtiquetasLogica.clave`): para que «Buscar en todo» las encuentre. */
    @Synchronized fun mapa(c: Context): Map<String, List<String>> = EtiquetasLogica.mapa(leer(c))

    @Synchronized fun entradas(c: Context, tag: String): List<Entrada> =
        EtiquetasLogica.con(leer(c), tag).map { Entrada(it.tipo, it.ref, it.titulo) }

    /** 0 = guardado · 2 = demasiadas en un elemento · 3 = demasiados elementos · 4 = demasiadas etiquetas distintas. */
    @Synchronized fun poner(c: Context, tipo: Char, ref: String, titulo: String, nuevas: List<String>): Int {
        val l = leer(c)
        return EtiquetasLogica.poner(l, tipo, ref, titulo, nuevas).also { if (it == 0) guardar(c, l) }
    }

    @Synchronized fun quitarEtiqueta(c: Context, tag: String): Int {
        val l = leer(c)
        return EtiquetasLogica.quitarEtiqueta(l, tag).also { if (it > 0) guardar(c, l) }
    }

    @Synchronized fun quitarDe(c: Context, tipo: Char, ref: String, tag: String) {
        val l = leer(c)
        if (EtiquetasLogica.quitarDe(l, tipo, ref, tag)) guardar(c, l)
    }

    private fun aviso(a: Context, msg: String) { Toast.makeText(a, msg, Toast.LENGTH_SHORT).show() }

    /**
     * Diálogo de etiquetas de UN elemento: casillas con todas las que ya existen, «Guardar» y «＋ Nueva». [marcadas] = lo que estaba elegido
     * antes de crear una etiqueta nueva (null la primera vez: se parte de lo que el elemento ya lleva).
     */
    fun dialogo(a: Activity, tipo: Char, ref: String, titulo: String, marcadas: Set<String>? = null) {
        val actuales = (marcadas ?: de(a, tipo, ref).toSet()).map { it.lowercase() }.toSet()
        val lista = ArrayList<String>()
        for ((n, _) in nombres(a)) lista.add(n)
        for (m in marcadas ?: emptySet()) if (lista.none { EtiquetasLogica.mismo(it, m) }) lista.add(m)
        lista.sortBy { it.lowercase() }
        val checks = BooleanArray(lista.size) { lista[it].lowercase() in actuales }
        fun elegidas(): List<String> = lista.indices.filter { checks[it] }.map { lista[it] }
        val b = androidx.appcompat.app.AlertDialog.Builder(a).setTitle("Etiquetas · " + titulo.take(30))
        if (lista.isEmpty()) b.setMessage("Aún no hay etiquetas. Toca «＋ Nueva» para crear la primera, por ejemplo: familia.")
        else b.setMultiChoiceItems(lista.toTypedArray(), checks) { _, i, on -> checks[i] = on }
        b.setPositiveButton("Guardar") { _, _ ->
            when (poner(a, tipo, ref, titulo, elegidas())) {
                0 -> aviso(a, "🏷 Etiquetas guardadas")
                2 -> aviso(a, "Máximo ${EtiquetasLogica.MAX_POR_ELEM} etiquetas por elemento")
                3 -> aviso(a, "Ya hay ${EtiquetasLogica.MAX_ELEM} elementos con etiquetas (el máximo)")
                else -> aviso(a, "Ya hay ${EtiquetasLogica.MAX_DISTINTAS} etiquetas distintas (el máximo)")
            }
        }
        b.setNeutralButton("＋ Nueva") { _, _ ->
            val previas = elegidas().toSet()
            pedirNueva(a, { n -> dialogo(a, tipo, ref, titulo, previas + n) }, { dialogo(a, tipo, ref, titulo, previas) })
        }
        b.setNegativeButton("Cancelar", null)
        b.show()
    }

    private fun pedirNueva(a: Activity, ok: (String) -> Unit, cancelar: () -> Unit) {
        val et = android.widget.EditText(a)
        et.hint = "Etiqueta, por ejemplo: familia"
        et.setSingleLine(true)
        val caja = android.widget.FrameLayout(a)
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        caja.setPadding(pad, pad / 2, pad, 0)
        caja.addView(et)
        androidx.appcompat.app.AlertDialog.Builder(a)
            .setTitle("Nueva etiqueta")
            .setView(caja)
            .setPositiveButton("Crear") { _, _ ->
                val n = EtiquetasLogica.limpiar(et.text.toString())
                if (n.isEmpty()) { aviso(a, "Escribe una etiqueta"); cancelar() } else ok(n)
            }
            .setNegativeButton("Cancelar") { _, _ -> cancelar() }
            .setOnCancelListener { cancelar() }
            .show()
    }
}
