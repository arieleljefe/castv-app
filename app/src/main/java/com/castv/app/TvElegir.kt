package com.castv.app

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat

/**
 * [TV-ELEGIR-1] «¿A qué TV?»: antes de enviar algo se pregunta a cuál. La lista abre al instante con las TVs guardadas,
 * marca cuáles contestan, permite buscar una nueva y olvidar una (mantener pulsada). Nada se envía si se cancela.
 */
object TvElegir {

    private const val PREF = "castv"
    private const val K_ASK = "ask_tv"

    private class Fila(val tv: TvController.Tv, var estado: String)

    fun preguntar(ctx: Context): Boolean = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(K_ASK, true)

    fun cambiarPreguntar(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(K_ASK, !preguntar(ctx)).apply()
    }

    /** Para enviar algo: pregunta la TV (o sigue directo si la pregunta está apagada y ya hay una elegida). */
    fun antesDeEnviar(act: Activity, enviar: () -> Unit) {
        if (!preguntar(act) && TvController.tvIp != null) enviar() else mostrar(act, enviar)
    }

    /** Muestra el selector. [alElegir] corre en el hilo principal, con la TV ya conectada. */
    fun mostrar(act: Activity, alElegir: () -> Unit) = mostrarDesdeMas(act, null, alElegir)

    /** [MAS-VOLVER-3] Igual que [mostrar]; si se cierra con Atrás o Cancelar se llama [alVolver] (reabre «Más»). */
    fun mostrarDesdeMas(act: Activity, alVolver: (() -> Unit)?, alElegir: () -> Unit) = mostrarConTraspaso(act, alVolver, null, alElegir)

    /** [TRASPASO-TV-1] Igual que [mostrarDesdeMas]; con un [traspaso], si algo suena en la TV actual, al tocar otra sale «Pasar aquí lo que estoy viendo» o «Solo cambiar de TV». */
    fun mostrarConTraspaso(act: Activity, alVolver: (() -> Unit)?, traspaso: TvTraspaso.Plan?, alElegir: () -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
        val guardadas = try { TvMemoria.all(act) } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        val delSsdp = guardadas.sortedByDescending { it.ip == ultima }
            .map { TvController.Tv(it.name.ifEmpty { it.ip }, it.ip, it.port, it.path) }
        val vistas = delSsdp.map { it.ip }.toSet()
        val sinEnvio = TvLista.extrasComoTv(act).filter { !vistas.contains(it.ip) || it.port == TvLista.WEB_PORT }   // [TV-UNIVERSAL-1] una sola lista: también las TV de otros caminos; [TV-UNIVERSAL-4b] la fila «Navegador» sale aunque la TV ya esté por DLNA
        val filas = (delSsdp + sinEnvio)
            .map { Fila(it, "comprobando…") }
            .toMutableList()   // [TV-ELEGIR-2] la lista se reordena cuando se sabe quién contesta
        if (filas.isEmpty()) {
            buscar(act, alVolver, traspaso, alElegir)
            return
        }
        abrir(act, filas, ultima, alVolver, traspaso, alElegir)
    }

    /** [VISUAL-1] Una fila: tarjeta con icono, nombre y estado; la última usada lleva borde de acento. */
    private fun vista(ctx: Context, f: Fila, ultima: Boolean): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = Themes.accentNow(ctx)
        val card = LinearLayout(ctx)
        card.gravity = Gravity.CENTER_VERTICAL
        card.setPadding(dp(14), dp(12), dp(14), dp(12))
        val bg = DevUi.card(ctx)
        if (ultima) bg.setStroke(dp(2), accent)
        card.background = bg
        // [TV-ELEGIR-3] icono vectorial de TV con el acento (antes el emoji 📺), como el resto de la app (INTERFAZ-PRO punto 5)
        val icono = android.widget.ImageView(ctx)
        icono.setImageResource(R.drawable.ic_vp_tv)
        icono.setColorFilter(accent)
        icono.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        icono.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val ilp = LinearLayout.LayoutParams(dp(28), dp(28))
        ilp.marginEnd = dp(14)
        card.addView(icono, ilp)
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        val n = TextView(ctx)
        n.text = DevUi.nombre(f.tv.name, f.tv.ip)
        n.textSize = Tipo.PANTALLA
        n.setTypeface(null, Typeface.BOLD)
        n.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_text))
        col.addView(n)
        val e = TextView(ctx)
        e.text = f.estado + (if (ultima) " · última usada" else "")
        e.textSize = Tipo.SECUNDARIO
        e.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_muted))
        col.addView(e)
        val via = TextView(ctx)   // [TV-UNIVERSAL-1] camino que usará CASTV y marca/modelo si se saben
        via.text = TvLista.insignia(ctx, f.tv)
        via.textSize = Tipo.SECUNDARIO
        via.setTextColor(accent)
        col.addView(via)
        val ip = TextView(ctx)
        ip.text = f.tv.ip + " · " + TvLista.capacidades(ctx, f.tv)
        ip.textSize = Tipo.METADATO
        ip.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_muted))
        col.addView(ip)
        val enc = TextView(ctx)   // [ENCENDER-TV-1] si esta TV se enciende sola al enviarle, si falta la MAC o por qué no se puede
        enc.text = TvEncender.linea(ctx, f.tv)
        enc.textSize = Tipo.METADATO
        enc.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_muted))
        col.addView(enc)
        card.addView(col)
        val marco = FrameLayout(ctx)
        marco.setPadding(dp(16), dp(4), dp(16), dp(4))
        marco.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return marco
    }

    /** [TV-UNIVERSAL-4b] Última fila de la lista: para una TV con navegador que ninguna búsqueda encuentra (se escribe su IP). */
    private fun vistaAgregar(ctx: Context): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = Themes.accentNow(ctx)
        val card = LinearLayout(ctx)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(14), dp(12), dp(14), dp(12))
        card.background = DevUi.card(ctx)
        val t = TextView(ctx)
        t.text = "➕ Otra TV con navegador"
        t.textSize = Tipo.PANTALLA
        t.setTypeface(null, Typeface.BOLD)
        t.setTextColor(accent)
        card.addView(t)
        val s = TextView(ctx)
        s.text = "Para una TV que no aparece: escribe su IP y ábrela con el QR"
        s.textSize = Tipo.SECUNDARIO
        s.setTextColor(ContextCompat.getColor(ctx, R.color.vlc_muted))
        card.addView(s)
        val marco = FrameLayout(ctx)
        marco.setPadding(dp(16), dp(4), dp(16), dp(4))
        marco.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return marco
    }

    /** [TV-UNIVERSAL-4b] Pide la IP de una TV con navegador, la anota con el camino «Navegador» y muestra el QR para abrir el reproductor web. */
    private fun agregarWeb(act: Activity, alVolver: (() -> Unit)?, traspaso: TvTraspaso.Plan?, alElegir: () -> Unit) {
        val d = act.resources.displayMetrics.density
        val campo = android.widget.EditText(act)
        campo.hint = "192.168.1.50"
        campo.setSingleLine(true)
        campo.inputType = android.text.InputType.TYPE_CLASS_TEXT
        val caja = FrameLayout(act)
        caja.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        caja.addView(campo)
        AlertDialog.Builder(act)
            .setTitle("Otra TV con navegador")
            .setMessage("Escribe la IP de la TV (la ves en los ajustes de red de la TV). Debe estar en el mismo Wi-Fi que el teléfono. Después se abre el reproductor web con un QR.")
            .setView(caja)
            .setPositiveButton("Usar") { _, _ ->
                val tv = TvLista.agregarNavegador(act, campo.text.toString())
                if (tv == null) {
                    Toast.makeText(act, "Esa IP no es válida o no es de una red local", Toast.LENGTH_LONG).show()
                    mostrarConTraspaso(act, alVolver, traspaso, alElegir)
                } else {
                    act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
                    WebPlayer.dialogoQr(act, tv, alElegir)
                }
            }
            .setNegativeButton("Cancelar") { _, _ -> mostrarConTraspaso(act, alVolver, traspaso, alElegir) }
            .setOnCancelListener { mostrarConTraspaso(act, alVolver, traspaso, alElegir) }
            .show()
    }

    private fun abrir(act: Activity, filas: MutableList<Fila>, ultima: String?, alVolver: (() -> Unit)?, traspaso: TvTraspaso.Plan?, alElegir: () -> Unit, titulo: String = "¿A qué TV?") {
        val builder = AlertDialog.Builder(act)
        val ad = object : BaseAdapter() {
            override fun getCount(): Int = filas.size + 1   // [TV-UNIVERSAL-4b] la última fila agrega una TV con navegador
            override fun getItem(position: Int): Any = if (position < filas.size) filas[position] else "agregar"
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
                if (position < filas.size) vista(builder.context, filas[position], filas[position].tv.ip == ultima) else vistaAgregar(builder.context)
        }
        val dialog = builder
            .setTitle(titulo)
            .setAdapter(ad) { _, i -> if (i in filas.indices) conectar(act, filas[i].tv, traspaso, alElegir) else if (i == filas.size) agregarWeb(act, alVolver, traspaso, alElegir) }
            .setNeutralButton("🔍 Buscar TV nueva") { _, _ -> buscar(act, alVolver, traspaso, alElegir) }
            .setPositiveButton("¿No aparece?") { _, _ -> TvDoctor.openDesdeMas(act, alVolver, alElegir) }   // [DOCTOR-TV-1]
            .setNegativeButton("Cancelar") { _, _ -> alVolver?.invoke() }   // [MAS-VOLVER-3]
            .setOnCancelListener { alVolver?.invoke() }
            .create()
        dialog.show()
        dialog.listView?.divider = null
        dialog.listView?.setOnItemLongClickListener { _, _, i, _ ->
            if (i in filas.indices) {
                val tv = filas[i].tv
                val opciones = mutableListOf("Probar esta TV", "Olvidar esta TV")   // [ENCENDER-TV-1] el menú se arma por texto, no por posición
                if (TvLista.via(act, tv).let { it == TvLista.Via.LG || it == TvLista.Via.SAMSUNG || it == TvLista.Via.WEB }) opciones.add("Abrir el reproductor web (QR)")   // [TV-UNIVERSAL-4]
                opciones.add("Encender al enviar…")
                AlertDialog.Builder(act)   // [TV-UNIVERSAL-1] mantener pulsada: probar u olvidar
                    .setTitle(DevUi.nombre(tv.name, tv.ip))
                    .setItems(opciones.toTypedArray()) { _, w ->
                        when (opciones[w]) {
                            "Probar esta TV" -> TvLista.probar(act, tv)
                            "Abrir el reproductor web (QR)" -> WebPlayer.dialogoQr(act, tv)   // [TV-UNIVERSAL-4]
                            "Encender al enviar…" -> TvEncender.dialogo(act, tv)   // [ENCENDER-TV-1]
                            else -> {
                                if (tv.port == TvLista.WEB_PORT) {
                                    TvLista.quitarNavegador(act, tv.ip)   // [TV-UNIVERSAL-4b] solo la fila «Navegador»: la TV por DLNA, si la hay, queda como estaba
                                } else {
                                    TvMemoria.forget(act, tv.ip)
                                    TvLista.olvidar(act, tv.ip)
                                    TvEncender.olvidar(act, tv.ip)   // [ENCENDER-TV-1]
                                }
                                Toast.makeText(act, "TV olvidada: " + tv.name, Toast.LENGTH_SHORT).show()
                                dialog.dismiss()
                                mostrarConTraspaso(act, alVolver, traspaso, alElegir)
                            }
                        }
                    }
                    .setNegativeButton("Cancelar", null)
                    .show()
            }
            true
        }
        // cuáles contestan ahora (en segundo plano, sin frenar la elección)
        val pendientes = java.util.concurrent.atomic.AtomicInteger(filas.count { it.estado == "comprobando…" })   // [TV-ELEGIR-2]
        for (i in filas.indices) {
            val f = filas[i]
            if (f.estado != "comprobando…") continue
            Thread {
                val ok = TvLista.contesta(act, f.tv)   // [TV-UNIVERSAL-4b] el camino «Navegador» no tiene puerto
                act.runOnUiThread {
                    f.estado = if (ok) "🟢 disponible" else "⚪ no contesta"
                    val ultimaComprobacion = pendientes.decrementAndGet() == 0
                    if (!dialog.isShowing) return@runOnUiThread
                    if (ultimaComprobacion) {
                        // [TV-ELEGIR-2] ya se sabe quién contesta: las disponibles suben (la última usada sigue arriba).
                        // Se reordena UNA sola vez, al terminar todas las comprobaciones, para que las filas no salten mientras se elige.
                        val orden = filas.sortedWith(compareByDescending<Fila> { it.tv.ip == ultima }.thenByDescending { it.estado.startsWith("🟢") })
                        filas.clear()
                        filas.addAll(orden)
                    }
                    ad.notifyDataSetChanged()
                }
            }.start()
        }
    }

    private fun buscar(act: Activity, alVolver: (() -> Unit)?, traspaso: TvTraspaso.Plan?, alElegir: () -> Unit) {
        var cancelado = false
        val espera = AlertDialog.Builder(act)
            .setTitle("🔎 Buscando TVs…")
            .setMessage("Unos segundos. Las TVs deben estar encendidas y en el mismo Wi-Fi.")
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true; alVolver?.invoke() }
            .setOnCancelListener { cancelado = true; alVolver?.invoke() }
            .create()
        espera.show()
        Thread {
            val tvs = try { TvLista.buscarTodo(act) } catch (e: Exception) { emptyList<TvController.Tv>() }   // [TV-UNIVERSAL-1] SSDP + mDNS + sonda de puertos, una sola lista
            act.runOnUiThread {
                if (cancelado || act.isFinishing || act.isDestroyed) return@runOnUiThread
                espera.dismiss()
                if (tvs.isEmpty()) {
                    // [TV-UNIVERSAL-4b] sin resultados: la misma lista, que ahora siempre trae la fila «Otra TV con navegador» (antes solo Reintentar)
                    val ultima0 = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
                    abrir(act, mutableListOf(), ultima0, alVolver, traspaso, alElegir, "No se encontró ninguna TV")
                } else {
                    val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
                    abrir(act, tvs.map { Fila(it, "🟢 disponible") }.toMutableList(), ultima, alVolver, traspaso, alElegir)
                }
            }
        }.start()
    }

    private fun conectar(act: Activity, tv: TvController.Tv, traspaso: TvTraspaso.Plan?, alElegir: () -> Unit) {
        if (!TvLista.puedeEnviar(act, tv)) {   // [TV-UNIVERSAL-1] sin camino de envío todavía: se explica y no se elige
            TvLista.avisoSinEnvio(act, tv, alElegir)   // [TV-UNIVERSAL-5] una TV con AirPlay de otra marca puede pasarse al camino «Navegador» desde el aviso
            return
        }
        // [TRASPASO-TV-1] si algo suena en la TV actual y se toca otra, se ofrece pasarlo (solo desde Más › Elegir TV)
        val actual = TvController.tvIp
        val que = if (traspaso != null && actual != null && actual != tv.ip) traspaso.que() else null
        if (traspaso != null && que != null) {
            val dondeEsta = DevUi.nombre(TvController.tvName, actual ?: "")
            AlertDialog.Builder(act)
                .setTitle("Pasar a " + DevUi.nombre(tv.name, tv.ip))
                .setMessage("«" + que.titulo + "» está en " + dondeEsta + ". ¿Pasarlo aquí desde el mismo punto?" +
                    (if (que.envivo) "\n\nEs un canal en vivo: sigue en vivo, no tiene punto." else ""))
                .setPositiveButton("Pasar aquí lo que estoy viendo") { _, _ -> TvTraspaso.pasar(act, tv, que, traspaso, alElegir) }
                .setNeutralButton("Solo cambiar de TV") { _, _ -> conectarSolo(act, tv, alElegir) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        conectarSolo(act, tv, alElegir)
    }

    private fun conectarSolo(act: Activity, tv: TvController.Tv, alElegir: () -> Unit) {
        act.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("tvIp", tv.ip).apply()
        Toast.makeText(act, "🔌 " + tv.name, Toast.LENGTH_SHORT).show()
        Thread {
            try {
                TvController.select(tv)
                act.runOnUiThread { if (!act.isFinishing && !act.isDestroyed) alElegir() }
            } catch (e: Exception) {
                DebugLog.err("TV ELEGIR", e)
                act.runOnUiThread { Toast.makeText(act, "No se pudo conectar con esa TV", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }
}
