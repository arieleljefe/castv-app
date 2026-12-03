package com.castv.app

import android.app.Activity
import android.content.Context
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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
    fun mostrar(act: Activity, alElegir: () -> Unit) {
        if (act.isFinishing || act.isDestroyed) return
        val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
        val guardadas = try { TvMemoria.all(act) } catch (e: Exception) { emptyList<TvMemoria.Conocida>() }
        val filas = guardadas.sortedByDescending { it.ip == ultima }
            .map { Fila(TvController.Tv(it.name.ifEmpty { it.ip }, it.ip, it.port, it.path), "comprobando…") }
        if (filas.isEmpty()) {
            buscar(act, alElegir)
            return
        }
        abrir(act, filas, ultima, alElegir)
    }

    private fun texto(f: Fila, ultima: String?): String =
        (if (f.tv.ip == ultima) "✓ " else "") + f.tv.name + "\n" + f.tv.ip + " · " + f.estado

    private fun abrir(act: Activity, filas: List<Fila>, ultima: String?, alElegir: () -> Unit) {
        val builder = AlertDialog.Builder(act)
        val ad = ArrayAdapter(builder.context, android.R.layout.simple_list_item_1, ArrayList(filas.map { texto(it, ultima) }))
        val dialog = builder
            .setTitle("¿A qué TV?")
            .setAdapter(ad) { _, i -> if (i in filas.indices) conectar(act, filas[i].tv, alElegir) }
            .setNeutralButton("🔍 Buscar TV nueva") { _, _ -> buscar(act, alElegir) }
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.show()
        dialog.listView?.setOnItemLongClickListener { _, _, i, _ ->
            if (i in filas.indices) {
                TvMemoria.forget(act, filas[i].tv.ip)
                Toast.makeText(act, "TV olvidada: " + filas[i].tv.name, Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                mostrar(act, alElegir)
            }
            true
        }
        // cuáles contestan ahora (en segundo plano, sin frenar la elección)
        for (i in filas.indices) {
            val f = filas[i]
            if (f.estado != "comprobando…") continue
            Thread {
                val ok = try {
                    Socket().use { s -> s.connect(InetSocketAddress(f.tv.ip, f.tv.port), 1500) }
                    true
                } catch (e: Exception) { false }
                act.runOnUiThread {
                    if (dialog.isShowing) {
                        f.estado = if (ok) "🟢 disponible" else "⚪ no contesta"
                        ad.setNotifyOnChange(false)
                        ad.clear()
                        ad.addAll(filas.map { texto(it, ultima) })
                        ad.notifyDataSetChanged()
                    }
                }
            }.start()
        }
    }

    private fun buscar(act: Activity, alElegir: () -> Unit) {
        var cancelado = false
        val espera = AlertDialog.Builder(act)
            .setTitle("🔎 Buscando TVs…")
            .setMessage("Unos segundos. Las TVs deben estar encendidas y en el mismo Wi-Fi.")
            .setNegativeButton("Cancelar") { _, _ -> cancelado = true }
            .setOnCancelListener { cancelado = true }
            .create()
        espera.show()
        Thread {
            val tvs = try { TvController.scanAll() } catch (e: Exception) { emptyList<TvController.Tv>() }
            act.runOnUiThread {
                if (cancelado || act.isFinishing || act.isDestroyed) return@runOnUiThread
                espera.dismiss()
                if (tvs.isEmpty()) {
                    AlertDialog.Builder(act)
                        .setTitle("No se encontró ninguna TV")
                        .setMessage("¿Está encendida y en el mismo Wi-Fi que el teléfono?")
                        .setPositiveButton("Reintentar") { _, _ -> buscar(act, alElegir) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                } else {
                    val ultima = act.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("tvIp", null)
                    abrir(act, tvs.map { Fila(it, "🟢 disponible") }, ultima, alElegir)
                }
            }
        }.start()
    }

    private fun conectar(act: Activity, tv: TvController.Tv, alElegir: () -> Unit) {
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
