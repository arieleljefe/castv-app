package com.castv.app

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.Calendar

/**
 * [LIMITE-1] Minutos al día y hora de dormir por perfil (no el principal). Cuenta el tiempo con CASTV a la vista o sonando.
 * Al llegar, pausa y tapa la pantalla hasta que un adulto ponga el PIN. Se guarda en `castv_profiles`.
 */
object Limite {
    private const val PASO_MS = 5_000L
    private const val EXTRA_MS = 15 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private var instalado = false
    private var delante: WeakReference<Activity>? = null
    private var principal: WeakReference<MainActivity>? = null
    private var aviso: Dialog? = null
    private var antes = 0L
    private var resto = 0L

    private fun sp(c: Context) = c.getSharedPreferences("castv_profiles", Context.MODE_PRIVATE)
    fun minutos(c: Context, id: Int): Int = sp(c).getInt("lim_$id", 0)
    fun corte(c: Context, id: Int): Int = sp(c).getInt("bed_$id", -1)

    fun poner(c: Context, id: Int, minutos: Int, corte: Int) {
        if (id == 0) return
        sp(c).edit().putInt("lim_$id", minutos).putInt("bed_$id", corte).remove("ext_$id").apply()
    }

    fun resumen(c: Context, id: Int): String {
        val m = minutos(c, id); val h = corte(c, id)
        return (if (m == 0) "sin límite" else "$m min al día") + " · " + (if (h < 0) "sin hora" else "duerme %02d:%02d".format(h / 60, h % 60))
    }

    private fun hoy(): String = Calendar.getInstance().let { "" + it.get(Calendar.YEAR) + "-" + it.get(Calendar.DAY_OF_YEAR) }

    private fun usado(c: Context, id: Int): Int {
        val v = (sp(c).getString("use_$id", "") ?: "").split("|")
        return if (v.size == 2 && v[0] == hoy()) v[1].toIntOrNull() ?: 0 else 0
    }

    fun instalar(c: Context) {
        val app = c.applicationContext as? Application ?: return
        if (instalado) return
        instalado = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { delante = WeakReference(a); main.post { revisar(app, 0) } }
            override fun onActivityPaused(a: Activity) {
                if (delante?.get() === a) delante = null
                if (aviso?.ownerActivity === a) cerrar()
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) { if (a is MainActivity) principal = WeakReference(a) }
            override fun onActivityDestroyed(a: Activity) { if (principal?.get() === a) principal = null }
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        })
        antes = SystemClock.elapsedRealtime()
        main.postDelayed(object : Runnable {
            override fun run() {
                val ahora = SystemClock.elapsedRealtime()
                resto += (ahora - antes).coerceIn(0L, PASO_MS * 2)
                antes = ahora
                val seg = (resto / 1000).toInt()
                resto %= 1000
                try { revisar(app, seg) } catch (e: Exception) { DebugLog.err("LIMITE", e) }
                main.postDelayed(this, PASO_MS)
            }
        }, PASO_MS)
    }

    private fun revisar(c: Context, seg: Int) {
        val id = Store.activeProfile()
        val min = if (id == 0) 0 else minutos(c, id)
        val bed = if (id == 0) -1 else corte(c, id)
        if (min == 0 && bed < 0) { cerrar(); return }
        val a = delante?.get()
        val m = principal?.get()
        val suena = m?.sonandoAlgo() == true
        var total = usado(c, id)
        if (seg > 0 && aviso == null && (a != null || suena)) {
            total += seg
            sp(c).edit().putString("use_$id", hoy() + "|" + total).apply()
        }
        val t = Calendar.getInstance()
        val motivo = LimiteReglas.motivo(min, total, bed, t.get(Calendar.HOUR_OF_DAY) * 60 + t.get(Calendar.MINUTE))
        if (motivo == LimiteReglas.LIBRE || System.currentTimeMillis() < sp(c).getLong("ext_$id", 0L)) { cerrar(); return }
        if (suena) m?.pauseAll()
        (a as? VideoPlayerActivity)?.pausaPorLimite()
        if (a != null) tapar(a, id, motivo)
    }

    private fun cerrar() {
        try { aviso?.dismiss() } catch (e: Exception) { }
        aviso = null
    }

    private fun tapar(a: Activity, id: Int, motivo: Int) {
        if (a.isFinishing || aviso?.isShowing == true) return
        val d = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val texto = TextView(a).apply {
            text = if (motivo == LimiteReglas.DORMIR) "🌙\nHora de dormir" else "⏰\nSe acabó el tiempo de hoy"
            textSize = 28f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(48, 48, 48, 48)
        }
        val boton = Button(a).apply {
            text = "Soy un adulto (15 minutos más)"
            setOnClickListener {
                ParentalPin.ask(a, "PIN de un adulto") {
                    sp(a).edit().putLong("ext_$id", System.currentTimeMillis() + EXTRA_MS).apply()
                    cerrar()
                }
            }
        }
        d.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(Color.BLACK)
            addView(texto); addView(boton, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
        d.setCancelable(false)
        d.setOwnerActivity(a)
        d.show()
        aviso = d
        DebugLog.add("LIMITE: " + (if (motivo == LimiteReglas.DORMIR) "hora de dormir" else "tiempo cumplido"))
    }
}
