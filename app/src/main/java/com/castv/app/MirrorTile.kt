package com.castv.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/** [ESPEJO-1d] Mosaico de los ajustes rápidos: «Duplicar pantalla». Activo = se está duplicando; tocarlo lo para.
 *  Apagado: abre CASTV (que pide el permiso de captura del sistema y arranca; hace falta una TV elegida). */
@RequiresApi(24)
class MirrorTile : TileService() {

    override fun onStartListening() { refresh() }

    private fun refresh() {
        val t = qsTile ?: return
        t.state = if (ScreenMirror.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = "Duplicar pantalla"
        t.updateTile()
    }

    override fun onClick() {
        if (ScreenMirror.active) {
            ScreenMirror.stop(this)
            refresh()
            return
        }
        val i = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACT_MIRROR_TILE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 8, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
