package com.castv.app

import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/** [REORDENAR-CASA-1c] Mando web y biblioteca en la TV (antes en Ajustes › Red; el código es el mismo). */
object TvCompartir {

    // ------------------------------------------------- [DLNA-1a] Biblioteca del teléfono en la TV

    fun estadoBiblioteca(act: AppCompatActivity): String {
        if (!DlnaServer.isOn(act)) return "Mostrar mi biblioteca en la TV: apagado"
        val hasta = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(DlnaServer.untilMs(act)))
        return "Mostrar mi biblioteca en la TV: encendido hasta las $hasta"
    }

    fun biblioteca(act: AppCompatActivity, done: () -> Unit) {
        if (DlnaServer.isOn(act)) {
            DlnaServer.turnOff(act)
            act.castvAviso("📺 Biblioteca oculta de nuevo")
            done()
            return
        }
        if (!NetGuard.hasTvs(act)) {
            AlertDialog.Builder(act)
                .setTitle("Primero elige tu TV")
                .setMessage("La biblioteca solo se muestra a la TV que ya elegiste en CASTV. Envía algo a tu TV una vez y vuelve a probar.")
                .setPositiveButton("Entendido") { _, _ -> done() }
                .show()
            return
        }
        AlertDialog.Builder(act)
            .setTitle("Mostrar mi biblioteca en la TV")
            .setMessage("La TV que elegiste verá «CASTV» en su menú «Compartir contenido» (o «Medios») y podrá reproducir los videos de este teléfono con su control remoto. No se muestran las carpetas ocultas. Las demás TV y equipos de la red no la ven. Se apaga sola a las 4 horas.")
            .setPositiveButton("Encender") { _, _ ->
                DlnaServer.turnOn(act)
                act.castvAviso("📺 Biblioteca visible en la TV")
                done()
            }
            .setNegativeButton("Cancelar") { _, _ -> done() }
            .show()
    }

    // ------------------------------------------------- [MANDO-WEB-1] Mando web

    fun estadoMando(): String =
        if (!MandoWeb.isOn()) "Mando web: apagado"
        else "Mando web: encendido · " + MandoWeb.sessionCount() + " conectado(s)"

    fun mando(act: AppCompatActivity, done: () -> Unit) {
        if (MandoWeb.isOn()) { showMando(act, done); return }
        AlertDialog.Builder(act)
            .setTitle(CastvIcons.item(android.view.ContextThemeWrapper(act, R.style.ThemeOverlay_Castv_Dialog), R.drawable.ic_vp_tv, "Mando web"))   // [ICONOS-13]
            .setMessage("Abre una página en tu Wi-Fi para mandar órdenes a la TV (pausa, volumen, ±10 s, siguiente, reenviar y pegar un enlace) " +
                "desde otro celular o la PC.\n\n" +
                "• Hace falta una clave de 6 dígitos, de un solo uso, que caduca a los 10 minutos.\n" +
                "• Solo se puede abrir /mando: videos, canales y el /log siguen protegidos.\n" +
                "• Es HTTP sin cifrar dentro de tu Wi-Fi. No muestra la pantalla de la TV ni tus listas.\n" +
                "• Se apaga al cerrar la app.")
            .setNegativeButton("Cancelar") { _, _ -> done() }
            .setPositiveButton("Encender") { _, _ -> startMando(act, done) }
            .show()
    }

    /** Comprueba que haya Wi-Fi y que el servidor de CASTV responda; si sí, enciende el mando y muestra la clave y el QR. */
    private fun startMando(act: AppCompatActivity, done: () -> Unit) {
        val ip = CastvNet.localIpAddress(TvController.tvIp)
        if (ip == null) { act.castvAviso("Conéctate a un Wi-Fi para usar esto"); return }
        Thread {
            val ok = try {
                java.net.Socket().use { it.connect(java.net.InetSocketAddress("127.0.0.1", ServerPort.port), 700) }
                true
            } catch (e: Exception) { false }
            act.runOnUiThread {
                if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                if (ok) { MandoWeb.turnOn(); showMando(act, done) }
                else act.castvAviso("El servidor de CASTV no está activo. Abre la pantalla principal y vuelve a intentarlo.")
            }
        }.start()
    }

    /** Recuadro con el QR, la dirección y la clave (nunca va al /log, R9). Botones: clave nueva, apagar, cerrar. */
    private fun showMando(act: AppCompatActivity, done: () -> Unit) {
        fun dp(v: Int): Int = (v * act.resources.displayMetrics.density).toInt()
        var again = false
        val ip = CastvNet.localIpAddress(TvController.tvIp)
        if (!MandoWeb.isOn() || ip == null) { done(); return }
        val addr = "http://$ip:${ServerPort.port}/mando"
        val box = LinearLayout(act)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        val bmp = QrImage.make(addr, dp(220))
        if (bmp != null) {
            val img = android.widget.ImageView(act)
            img.setImageBitmap(bmp)
            box.addView(img, LinearLayout.LayoutParams(dp(220), dp(220)))
        }
        val code = MandoWeb.currentCode()
        val t = TextView(act)
        t.text = "Con otro dispositivo del mismo Wi-Fi, escanea el QR o abre:\n$addr\n\n" +
            (if (code != null) "Clave: $code  (caduca en ${(MandoWeb.codeLeftSec() + 59) / 60} min; sirve una sola vez)"
             else "La clave ya se usó o caducó. Toca «Clave nueva».") +
            "\n\nHasta ${MandoWeb.MAX_SESSIONS} dispositivos a la vez. Si el teléfono cambia de IP, escanea de nuevo."
        t.textSize = Tipo.SECUNDARIO
        t.setTextColor(androidx.core.content.ContextCompat.getColor(act, R.color.vlc_muted))
        t.setPadding(0, dp(12), 0, 0)
        t.setTextIsSelectable(true)
        box.addView(t)
        AlertDialog.Builder(act)
            .setTitle(CastvIcons.item(android.view.ContextThemeWrapper(act, R.style.ThemeOverlay_Castv_Dialog), R.drawable.ic_vp_tv, "Mando web"))   // [ICONOS-13]
            .setView(box)
            .setPositiveButton("Clave nueva") { _, _ -> again = true; MandoWeb.newCode(); showMando(act, done) }
            .setNeutralButton("Apagar") { _, _ ->
                MandoWeb.turnOff()
                act.castvAviso("🎮 Mando web apagado")
            }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { if (!again) done() }
            .show()
    }
}
