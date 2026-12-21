package com.castv.app

import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.concurrent.thread

/** [CUARTOS-1] La música que suena en la TV, también en este teléfono. Los parlantes Wi-Fi (DLNA) están en pausa. */
internal object Cuartos {
    private class Parlante(val tv: TvController.Tv, val ruta: String)
    @Volatile private var elegidos: List<Parlante> = emptyList()
    @Volatile private var sesion = 0
    private const val PARLANTES_WIFI = false   // [CUARTOS-2] en pausa por decisión de Ariel

    private fun aviso(a: MainActivity, m: String) = a.runOnUiThread { CastvToast.makeText(a.applicationContext, m, Toast.LENGTH_LONG).show() }

    fun panel(a: MainActivity, back: (() -> Unit)?) {
        val botones = mutableListOf(
            Hojas.Boton("Sonar también en este teléfono") { AudioPrivado.empezar(a, true) })
        if (AudioPrivado.activo) botones.add(Hojas.Boton("Ajustar o terminar") { AudioPrivado.panel(a, back) })
        if (PARLANTES_WIFI) {
            botones.add(Hojas.Boton("Buscar parlantes Wi-Fi") { buscar(a) })
            if (elegidos.isNotEmpty()) {
                botones.add(Hojas.Boton("Volver a sincronizar") { sincronizar() })
                botones.add(Hojas.Boton("Detener los parlantes") { detener() })
            }
        }
        botones.add(Hojas.Boton("Cerrar") { back?.invoke() })
        Hojas.panel(a, "Música en TV y teléfono",
            "Primero envía música a la TV. El teléfono suena por su altavoz, auriculares o Bluetooth; puede oírse un pequeño eco.",
            botones = botones, onCancel = back)
    }

    private fun buscar(a: MainActivity) {
        aviso(a, "Buscando parlantes…")
        thread {
            val hay = try {
                TvController.scanAll()
                    .filter { it.ip != TvController.tvIp && it.port != RokuEcp.PORT && it.port != CastTv.PORT }
                    .mapNotNull { tv -> TvController.rutaDe(tv)?.let { Parlante(tv, it) } }
            } catch (e: Exception) { DebugLog.err("CUARTOS-1 buscar", e); emptyList() }
            a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) elegir(a, hay) }
        }
    }

    private fun elegir(a: MainActivity, hay: List<Parlante>) {
        if (hay.isEmpty()) { aviso(a, "No encontré parlantes o equipos DLNA"); return }
        val caja = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val casillas = hay.map { p ->
            CheckBox(a).apply { text = p.tv.name; setTextColor(Podcasts.colr(a, R.color.vlc_text)); caja.addView(this) }
        }
        Hojas.panel(a, "¿Dónde más?", view = caja, botones = listOf(
            Hojas.Boton("Tocar ahí") { empezar(a, hay.filterIndexed { i, _ -> casillas[i].isChecked }) },
            Hojas.Boton("Cancelar")))
    }

    /** Manda la música y sigue los cambios de pista mientras la app viva. */
    private fun empezar(a: MainActivity, lista: List<Parlante>) {
        if (lista.isEmpty()) return
        if (TvController.ultimaMusica == null) { aviso(a, "Primero envía música a la TV"); return }
        elegidos = lista
        val mia = ++sesion
        thread {
            var tocando: String? = null
            while (mia == sesion) {
                val url = TvController.ultimaMusica
                if (url != null && url != tocando) {
                    tocando = url
                    val fallos = lista.count { !TvController.parlanteTocar(it.tv, it.ruta, url) }
                    if (fallos > 0) aviso(a, "$fallos parlante(s) no aceptaron la música")
                    Thread.sleep(2500)
                    if (mia == sesion) sincronizar()
                }
                Thread.sleep(1000)
            }
        }
    }

    private fun sincronizar() {
        thread {
            val pos = TvController.getPositionInfo()?.first ?: return@thread
            for (p in elegidos) TvController.parlanteSaltar(p.tv, p.ruta, pos + 1)
        }
    }

    private fun detener() {
        sesion++
        val lista = elegidos
        elegidos = emptyList()
        thread { for (p in lista) TvController.parlanteParar(p.tv, p.ruta) }
    }
}
