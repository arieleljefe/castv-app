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
import java.net.InetSocketAddress
import java.net.Socket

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
    fun mostrarDesdeMas(act: Activity, alVolver: (() -> Unit)?, alElegir: () -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
        val guardadas = try { TvMemoria.all(act) } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        val delSsdp = guardadas.sortedByDescending { it.ip == ultima }
            .map { TvController.Tv(it.name.ifEmpty { it.ip }, it.ip, it.port, it.path) }
        val vistas = delSsdp.map { it.ip }.toSet()
        val sinEnvio = TvLista.extrasComoTv(act).filter { !vistas.contains(it.ip) }   // [TV-UNIVERSAL-1] una sola lista: también las TV de otros caminos
        val filas = (delSsdp + sinEnvio)
            .map { Fila(it, "comprobando…") }
            .toMutableList()   // [TV-ELEGIR-2] la lista se reordena cuando se sabe quién contesta
        if (filas.isEmpty()) {
            buscar(act, alVolver, alElegir)
            return
        }
        abrir(act, filas, ultima, alVolver, alElegir)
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
        card.addView(col)
        val marco = FrameLayout(ctx)
        marco.setPadding(dp(16), dp(4), dp(16), dp(4))
        marco.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return marco
    }

    private fun abrir(act: Activity, filas: MutableList<Fila>, ultima: String?, alVolver: (() -> Unit)?, alElegir: () -> Unit) {
        val builder = AlertDialog.Builder(act)
        val ad = object : BaseAdapter() {
            override fun getCount(): Int = filas.size
            override fun getItem(position: Int): Any = filas[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
                vista(builder.context, filas[position], filas[position].tv.ip == ultima)
        }
        val dialog = builder
            .setTitle("¿A qué TV?")
            .setAdapter(ad) { _, i -> if (i in filas.indices) conectar(act, filas[i].tv, alElegir) }
            .setNeutralButton("🔍 Buscar TV nueva") { _, _ -> buscar(act, alVolver, alElegir) }
            .setPositiveButton("¿No aparece?") { _, _ -> TvDoctor.openDesdeMas(act, alVolver, alElegir) }   // [DOCTOR-TV-1]
            .setNegativeButton("Cancelar") { _, _ -> alVolver?.invoke() }   // [MAS-VOLVER-3]
            .setOnCancelListener { alVolver?.invoke() }
            .create()
        dialog.show()
        dialog.listView?.divider = null
        dialog.listView?.setOnItemLongClickListener { _, _, i, _ ->
            if (i in filas.indices) {
                val tv = filas[i].tv
                AlertDialog.Builder(act)   // [TV-UNIVERSAL-1] mantener pulsada: probar u olvidar
                    .setTitle(DevUi.nombre(tv.name, tv.ip))
                    .setItems(if (TvLista.via(act, tv).let { it == TvLista.Via.LG || it == TvLista.Via.SAMSUNG || it == TvLista.Via.WEB })
                        arrayOf("Probar esta TV", "Olvidar esta TV", "Abrir el reproductor web (QR)")   // [TV-UNIVERSAL-4]
                        else arrayOf("Probar esta TV", "Olvidar esta TV")) { _, w ->
                        if (w == 0) {
                            TvLista.probar(act, tv)
                        } else if (w == 2) {
                            WebPlayer.dialogoQr(act, tv)   // [TV-UNIVERSAL-4]
                        } else {
                            TvMemoria.forget(act, tv.ip)
                            TvLista.olvidar(act, tv.ip)
                            Toast.makeText(act, "TV olvidada: " + tv.name, Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                            mostrarDesdeMas(act, alVolver, alElegir)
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
                val ok = try {
                    Socket().use { s -> s.connect(InetSocketAddress(f.tv.ip, f.tv.port), 1500) }
                    true
                } catch (e: Exception) { false }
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

    private fun buscar(act: Activity, alVolver: (() -> Unit)?, alElegir: () -> Unit) {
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
                    AlertDialog.Builder(act)
                        .setTitle("No se encontró ninguna TV")
                        .setMessage("¿Está encendida y en el mismo Wi-Fi que el teléfono?")
                        .setPositiveButton("Reintentar") { _, _ -> buscar(act, alVolver, alElegir) }
                        .setNeutralButton("¿No aparece?") { _, _ -> TvDoctor.openDesdeMas(act, alVolver, alElegir) }   // [DOCTOR-TV-1]
                        .setNegativeButton("Cancelar") { _, _ -> alVolver?.invoke() }
                        .setOnCancelListener { alVolver?.invoke() }
                        .show()
                } else {
                    val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
                    abrir(act, tvs.map { Fila(it, "🟢 disponible") }.toMutableList(), ultima, alVolver, alElegir)
                }
            }
        }.start()
    }

    private fun conectar(act: Activity, tv: TvController.Tv, alElegir: () -> Unit) {
        if (!TvLista.puedeEnviar(act, tv)) {   // [TV-UNIVERSAL-1] sin camino de envío todavía: se explica y no se elige
            TvLista.avisoSinEnvio(act, tv)
            return
        }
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
