package com.castv.app

import androidx.appcompat.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/** [CAMTEL-1] Entrada desde «Más» y aviso visible dentro de la app. */
internal const val REQ_CAMTV = 4733
private const val BADGE_TAG = "castv_camtv_badge"

internal fun MainActivity.toggleCamTv() {
    if (ScreenMirror.camera != null) { CamTvService.stop(this); toast("Cámara apagada"); return }
    if (ScreenMirror.active || PartyScreen.active) { toast("Primero para «Duplicar pantalla» o la fiesta"); return }
    if (TvController.tvIp == null || ServerState.error != null) { toast("Elige una TV y revisa el Wi-Fi"); return }
    if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQ_CAMTV)
        return
    }
    AlertDialog.Builder(this)
        .setTitle("Cámara en la TV (teléfono en horizontal)")
        .setItems(arrayOf("Cámara trasera", "Cámara frontal")) { _, which ->
            if (ScreenMirror.active) return@setItems
            stopCurrentPlayback()
            stopLocal()
            CamTvService.start(this, which == 1)
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

/** Franja roja mientras se transmite; tocarla apaga la cámara. */
internal fun MainActivity.showCamTvBadge() {
    val root = findViewById<FrameLayout>(android.R.id.content) ?: return
    if (root.findViewWithTag<View>(BADGE_TAG) != null) return
    val d = resources.displayMetrics.density
    val badge = TextView(this).apply {
        tag = BADGE_TAG
        text = "● Cámara en la TV · Tocar para detener"
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(198, 40, 40))
        setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
        visibility = View.GONE
        setOnClickListener { CamTvService.stop(this@showCamTvBadge) }
    }
    val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    lp.topMargin = (40 * d).toInt()
    root.addView(badge, lp)
    badge.post(object : Runnable {
        override fun run() {
            badge.visibility = if (ScreenMirror.camera != null) View.VISIBLE else View.GONE
            if (badge.isAttachedToWindow) badge.postDelayed(this, 700L)
        }
    })
}
