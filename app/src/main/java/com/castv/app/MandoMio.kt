package com.castv.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.json.JSONArray
import org.json.JSONObject

/**
 * [MANDO-UNIVERSAL-1d] «Mi mando» (orden y botones quitados, por tipo de TV) y macros.
 * Reutiliza los botones ya armados de cada mando: una macro solo puede pulsar lo que esa TV tiene.
 * Se guarda en `castv_mando` (viaja en el respaldo): solo nombres de botones y esperas, sin IP ni claves.
 */
internal object MandoMio {
    private val reloj = Handler(Looper.getMainLooper())
    private val ESPERAS = listOf(1, 2, 3, 5, 10, 20)

    private fun sp(a: Context) = a.getSharedPreferences("castv_mando", Context.MODE_PRIVATE)
    private fun lista(a: Context, k: String): JSONArray =
        try { JSONArray(sp(a).getString(k, "[]") ?: "[]") } catch (e: Exception) { JSONArray() }
    private fun guardar(a: Context, k: String, v: JSONArray) = sp(a).edit().putString(k, v.toString()).apply()
    private fun textos(a: JSONArray) = (0 until a.length()).map { a.optString(it) }.toMutableList()

    fun cortar() = reloj.removeCallbacksAndMessages(null)

    fun montar(a: MainActivity, tipo: String, root: LinearLayout, estado: TextView?, ocupado: () -> Boolean) {
        fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
        val filas = (0 until root.childCount).map { root.getChildAt(it) }
            .filterIsInstance<LinearLayout>().filter { it.orientation == LinearLayout.HORIZONTAL }
        // nombre -> botón; los repetidos («▶» flecha y «▶» reproducir) llevan número
        val botones = LinkedHashMap<String, TextView>()
        for (f in filas) for (i in 0 until f.childCount) {
            val b = f.getChildAt(i) as? TextView ?: continue
            var k = b.text.toString()
            var n = 2
            while (k in botones) k = b.text.toString() + " (" + n++ + ")"
            botones[k] = b
        }
        val inicio = if (filas.isEmpty()) root.childCount else root.indexOfChild(filas.first())

        fun boton(t: String, alPulsar: () -> Unit) = TextView(a).apply {
            text = t
            textSize = Tipo.FILA
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setTextColor(a.col(R.color.vlc_text))
            background = Tarjeta.fondo(a)
            setOnClickListener { alPulsar() }
        }
        fun enFilas(vistas: List<View>, desde: Int) {
            var pos = desde
            for (grupo in vistas.chunked(3)) {
                val f = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                for (v in grupo) f.addView(v, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                root.addView(f, pos++)
            }
        }

        fun pintar() {
            while (root.childCount > inicio) root.removeViewAt(inicio)
            for (f in filas) f.removeAllViews()
            val mio = textos(lista(a, "orden_$tipo")).filter { it in botones }
            if (mio.isEmpty()) {
                // de fábrica: las filas originales, tal cual
                for (f in filas) {
                    for (v in (f.tag as List<*>)) {
                        val vista = v as View
                        (vista.parent as? LinearLayout)?.removeView(vista)
                        f.addView(vista, LinearLayout.LayoutParams(0, dp(52), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                    }
                    root.addView(f)
                }
            } else {
                val vistas = mio.mapNotNull { botones[it] }
                for (v in vistas) (v.parent as? LinearLayout)?.removeView(v)
                enFilas(vistas, inicio)
            }
            val ms = lista(a, "macros")
            val macros = (0 until ms.length()).mapNotNull { ms.optJSONObject(it) }
                .map { m -> boton("▶▶ " + m.optString("n")) { ejecutar(a, m, botones, estado, ocupado) } }
            enFilas(macros, inicio)
            enFilas(listOf(boton("✏️ Mi mando") { editarMando(a, tipo, botones.keys.toList()) { pintar() } },
                           boton("⚡ Macros") { elegirMacro(a, botones.keys.toList()) { pintar() } }), root.childCount)
        }
        // se anota qué había en cada fila (incluidos los huecos) para volver de fábrica
        for (f in filas) f.tag = (0 until f.childCount).map { f.getChildAt(it) }
        pintar()
    }

    private fun editarMando(a: MainActivity, tipo: String, todos: List<String>, listo: () -> Unit) {
        val mio = textos(lista(a, "orden_$tipo")).filter { it in todos }.toMutableList()
        if (mio.isEmpty()) mio.addAll(todos)
        fun ver() {
            val filas = mio + todos.filter { it !in mio }.map { "＋ $it" }
            AlertDialog.Builder(a).setTitle("Toca un botón")
                .setItems(filas.toTypedArray()) { _, i ->
                    if (i >= mio.size) { mio.add(todos.filter { it !in mio }[i - mio.size]); ver() }
                    else AlertDialog.Builder(a).setTitle(mio[i])
                        .setItems(arrayOf("Subir", "Bajar", "Poner primero", "Quitar")) { _, op ->
                            val b = mio.removeAt(i)
                            when (op) {
                                0 -> mio.add(maxOf(0, i - 1), b)
                                1 -> mio.add(minOf(mio.size, i + 1), b)
                                2 -> mio.add(0, b)
                            }
                            ver()
                        }.setOnCancelListener { ver() }.show()
                }
                .setPositiveButton("Guardar") { _, _ -> guardar(a, "orden_$tipo", JSONArray(mio)); listo() }
                .setNeutralButton("De fábrica") { _, _ -> sp(a).edit().remove("orden_$tipo").apply(); listo() }
                .setNegativeButton("Cancelar", null).show()
        }
        ver()
    }

    private fun elegirMacro(a: MainActivity, todos: List<String>, listo: () -> Unit) {
        val ms = lista(a, "macros")
        val nombres = (0 until ms.length()).map { ms.getJSONObject(it).optString("n") } + "＋ Nueva macro"
        AlertDialog.Builder(a).setTitle("Editar macro")
            .setItems(nombres.toTypedArray()) { _, i -> editarMacro(a, i, todos, listo) }.show()
    }

    private fun editarMacro(a: MainActivity, i: Int, todos: List<String>, listo: () -> Unit) {
        val ms = lista(a, "macros")
        val m = ms.optJSONObject(i) ?: JSONObject().put("n", "Cine")
        val pasos = m.optJSONArray("p") ?: JSONArray()
        val campo = EditText(a).apply { setText(m.optString("n")); setSingleLine() }
        fun anotar() { m.put("n", campo.text.toString().trim().ifEmpty { "Macro" }).put("p", pasos) }
        fun ver() {
            (campo.parent as? android.view.ViewGroup)?.removeView(campo)
            val caja = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 16, 48, 16) }
            caja.addView(campo)
            var d: AlertDialog? = null
            fun linea(t: String, alPulsar: () -> Unit) = caja.addView(TextView(a).apply {
                text = t
                textSize = Tipo.FILA
                setPadding(0, 28, 0, 28)
                setTextColor(a.col(R.color.vlc_text))
                setOnClickListener { d?.dismiss(); alPulsar() }
            })
            for (n in 0 until pasos.length()) {
                val p = pasos.getJSONObject(n)
                linea("${n + 1}. ${p.optString("b")} · espera ${p.optInt("s", 2)} s") {
                    AlertDialog.Builder(a).setTitle(p.optString("b"))
                        .setItems(arrayOf("Cambiar espera", "Quitar paso")) { _, op ->
                            if (op == 0) p.put("s", ESPERAS[(ESPERAS.indexOf(p.optInt("s", 2)) + 1) % ESPERAS.size])
                            else pasos.remove(n)
                            ver()
                        }.setOnCancelListener { ver() }.show()
                }
            }
            linea("＋ Añadir paso") {
                AlertDialog.Builder(a).setTitle("Botón de esta TV")
                    .setItems(todos.toTypedArray()) { _, k -> pasos.put(JSONObject().put("b", todos[k]).put("s", 2)); ver() }
                    .setOnCancelListener { ver() }.show()
            }
            d = AlertDialog.Builder(a).setTitle("Macro").setView(ScrollView(a).apply { addView(caja) })
                .setPositiveButton("Guardar") { _, _ ->
                    anotar()
                    if (i < ms.length()) ms.put(i, m) else ms.put(m)
                    guardar(a, "macros", ms); listo()
                }
                .setNeutralButton("Borrar") { _, _ -> if (i < ms.length()) { ms.remove(i); guardar(a, "macros", ms); listo() } }
                .setNegativeButton("Cancelar", null).show()
        }
        ver()
    }

    private fun ejecutar(a: MainActivity, m: JSONObject, botones: Map<String, TextView>, estado: TextView?, ocupado: () -> Boolean) {
        val arr = m.optJSONArray("p") ?: JSONArray()
        val pasos = (0 until arr.length()).map { arr.getJSONObject(it) }
        val faltan = pasos.map { it.optString("b") }.filter { it !in botones }.distinct()
        val sirven = pasos.filter { it.optString("b") in botones }
        fun correr() {
            cortar()
            val hecho = StringBuilder()
            val d = AlertDialog.Builder(a).setTitle(m.optString("n")).setMessage("Empezando…")
                .setNegativeButton("Cancelar", null).setCancelable(false).create()
            d.setOnDismissListener { cortar() }
            d.show()
            fun paso(n: Int) {
                if (n >= sirven.size) {
                    d.setMessage(hecho.toString() + "Terminada.")
                    d.getButton(AlertDialog.BUTTON_NEGATIVE)?.text = "Cerrar"
                    return
                }
                // si la TV aún está emparejando, el toque se perdería: se espera
                if (ocupado()) { reloj.postDelayed({ paso(n) }, 500); return }
                val b = sirven[n].optString("b")
                d.setMessage(hecho.toString() + "Enviando: $b…")
                botones[b]?.performClick()
                fun cerrarPaso() {
                    if (ocupado()) { reloj.postDelayed({ cerrarPaso() }, 500); return }
                    val r = estado?.text?.toString().orEmpty()
                    hecho.append(if (r.startsWith(b.substringBefore(" ("))) r else "$b: pulsado").append('\n')
                    paso(n + 1)
                }
                reloj.postDelayed({ cerrarPaso() }, sirven[n].optInt("s", 2) * 1000L)
            }
            paso(0)
        }
        when {
            pasos.isEmpty() -> a.toast("Esta macro no tiene pasos")
            faltan.isEmpty() -> correr()
            else -> AlertDialog.Builder(a).setTitle("Esta TV no tiene: " + faltan.joinToString())
                .setMessage(if (sirven.isEmpty()) "Ningún paso se puede hacer aquí." else "Esos pasos no se harán.")
                .apply { if (sirven.isNotEmpty()) setPositiveButton("Hacer el resto") { _, _ -> correr() } }
                .setNegativeButton("Cancelar", null).show()
        }
    }
}
