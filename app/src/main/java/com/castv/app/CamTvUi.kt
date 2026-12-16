package com.castv.app

import androidx.appcompat.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** [CAMTEL-1] Entrada desde «Más» y aviso visible dentro de la app. */
internal const val REQ_CAMTV = 4733
internal const val REQ_CAMTV_MIC = 4734
private var pendingFront = false
private const val BADGE_TAG = "castv_camtv_badge"

internal fun MainActivity.toggleCamTv() {
    if (ScreenMirror.camera != null) { CamTvService.stop(this); toast("Cámara apagada"); return }
    if (ScreenMirror.active || PartyScreen.active) { toast("Primero para «Duplicar pantalla» o la fiesta"); return }
    if (TvController.tvIp == null || ServerState.error != null) { toast("Elige una TV y revisa el Wi-Fi"); return }
    if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(arrayOf(android.Manifest.permission.CAMERA), REQ_CAMTV)
        return
    }
    val pad = (20 * resources.displayMetrics.density).toInt()
    val check = CheckBox(this).apply { text = "Enviar también el micrófono" }
    val box = FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(check) }
    AlertDialog.Builder(this)
        .setTitle("Cámara en la TV (teléfono en horizontal)")
        .setView(box)
        .setPositiveButton("Trasera") { _, _ -> launchCamTv(false, check.isChecked) }
        .setNeutralButton("Frontal") { _, _ -> launchCamTv(true, check.isChecked) }
        .setNegativeButton("Cancelar", null)
        .show()
}

private fun MainActivity.launchCamTv(front: Boolean, mic: Boolean) {
    if (ScreenMirror.active) return
    if (mic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        pendingFront = front
        requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_CAMTV_MIC)
        return
    }
    stopCurrentPlayback()
    stopLocal()
    CamTvService.start(this, front, mic)
}

internal fun MainActivity.onCamTvPermission(requestCode: Int, granted: Boolean) {
    when {
        requestCode == REQ_CAMTV && granted -> toggleCamTv()
        requestCode == REQ_CAMTV -> toast("Sin permiso de cámara no puedo transmitir")
        granted -> launchCamTv(pendingFront, true)
        else -> { toast("Sin permiso de micrófono: va solo la imagen"); launchCamTv(pendingFront, false) }
    }
}

/** Franja roja mientras se transmite: detener, cambiar de cámara y linterna. */
internal fun MainActivity.showCamTvBadge() {
    val root = findViewById<FrameLayout>(android.R.id.content) ?: return
    if (root.findViewWithTag<View>(BADGE_TAG) != null) return
    val d = resources.displayMetrics.density
    fun button(label: String, action: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        setOnClickListener { action() }
    }
    val title = button("") { CamTvService.stop(this) }
    val row = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        addView(button("🔄 Cambiar cámara") { CamTvService.switchCamera(this@showCamTvBadge) })
        addView(button("🔦 Linterna") { CamTvService.toggleTorch(this@showCamTvBadge) })
    }
    val badge = LinearLayout(this).apply {
        tag = BADGE_TAG
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.rgb(198, 40, 40))
        visibility = View.GONE
        addView(title)
        addView(row)
    }
    val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    lp.topMargin = (40 * d).toInt()
    root.addView(badge, lp)
    badge.post(object : Runnable {
        override fun run() {
            badge.visibility = if (ScreenMirror.camera != null) View.VISIBLE else View.GONE
            title.text = if (CamTvService.micOn) "● Cámara y micrófono en la TV · Tocar para detener" else "● Cámara en la TV · Tocar para detener"
            if (badge.isAttachedToWindow) badge.postDelayed(this, 700L)
        }
    })
}
