package com.castv.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.text.Spanned
import android.text.SpannableString
import android.text.style.ImageSpan
import android.util.TypedValue
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.text.Normalizer

/** [Etapa 14-A] Funciones de texto sin estado, sacadas de MainActivity.kt (mismo comportamiento). */
object CastvText {
    private val diacritics = Regex("\\p{InCombiningDiacriticalMarks}+")

    /** Minúsculas y sin acentos, para buscar y ordenar. */
    fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(diacritics, "").lowercase()

    /** Compara "Cap 2" antes que "Cap 10" (números por valor, no letra a letra). */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                var ei = i; while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j; while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei; j = ej
            } else {
                if (a[i] != b[j]) return a[i].compareTo(b[j])
                i++; j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    /** 75 -> "1:15"; 3725 -> "1:02:05". */
    fun fmtTime(totalSec: Int): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }
}

/** [Etapa 14-A] Red: IP del teléfono, sacada de MainActivity.kt (mismo comportamiento). */
object CastvNet {
    /** IP del teléfono en la interfaz que realmente llega al TV (no la de datos móviles). */
    fun localIpAddress(tvIp: String?): String? {
        if (tvIp != null && android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {   // [ERR-RED-1] el truco del socket UDP no va en el hilo principal: ahí se usa la lista de interfaces
            try {
                DatagramSocket().use { s ->
                    s.connect(InetAddress.getByName(tvIp), 9) // no envía nada
                    val ip = s.localAddress.hostAddress
                    if (ip != null && ip != "0.0.0.0" && !ip.startsWith("127.")) return ip
                }
            } catch (e: Exception) { DebugLog.err("RED ip-del-telefono", e) }
        }
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.name.startsWith("wlan")) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) return addr.hostAddress
                }
            }
        } catch (e: Exception) { DebugLog.err("RED ip-interfaces", e) }
        return hotspotIp()
    }

    /** [RED-HOTSPOT-1] Si el teléfono no es cliente de ningún Wi-Fi pero está dando la red (zona Wi-Fi o anclaje USB), su IP es la de esa
     *  interfaz (en Samsung `swlan0`; en otros `ap0` o `rndis0`). Solo se usa cuando no hay IP de Wi-Fi: con Wi-Fi todo sigue igual que antes. */
    private fun hotspotIp(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                val n = iface.name.lowercase()
                if (!(n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap") || n.startsWith("rndis"))) continue
                if (!iface.isUp) continue
                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) return addr.hostAddress
                }
            }
        } catch (e: Exception) { DebugLog.err("RED ip-zona-wifi", e) }
        return null
    }
}

/** [ICONOS-3] Filas de menú con «icono vectorial + texto» (el icono va dentro del texto, así se alinea y toma el color del texto). */
/** [INTERFAZ-1] Color y tamaño de los iconos de los menús (Ajustes › Interfaz). Se guardan en `castv` › `icon_color` e `icon_size`. */
object CastvIconStyle {
    val colorNames = arrayOf("Del texto (como ahora)", "Del acento", "Suave (gris)")
    val sizeNames = arrayOf("Pequeño", "Normal (como ahora)", "Grande")
    private val factors = floatArrayOf(1.0f, 1.2f, 1.45f)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE)
    fun color(ctx: Context): Int = prefs(ctx).getInt("icon_color", 0).let { if (it in 0..2) it else 0 }
    fun size(ctx: Context): Int = prefs(ctx).getInt("icon_size", 1).let { if (it in 0..2) it else 1 }
    fun factor(ctx: Context): Float = factors[size(ctx)]
}

/** [INTERFAZ-2] Estilo de la barra inferior: 0 = iconos y texto (como siempre), 1 = solo iconos, 2 = solo texto. Se guarda en `castv` › `nav_style`. */
object CastvNavStyle {
    val names = arrayOf("Iconos y texto (como ahora)", "Solo iconos", "Solo texto")
    fun saved(ctx: Context): Int {
        val p = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE)
        // [INICIO-1] con 7 entradas en la barra, una sola vez pasa a «Solo iconos» (se puede volver a cambiar en Ajustes)
        if (!p.getBoolean("nav7", false)) p.edit().putInt("nav_style", 1).putBoolean("nav7", true).apply()
        return p.getInt("nav_style", 1).let { if (it in 0..2) it else 1 }
    }
}

object CastvIcons {
    /** [ctx] debe ser el contexto del diálogo (`builder.context`) para que el icono tome el color de sus textos. [tint] fuerza el color del icono (p. ej. el del texto de una etiqueta fuera de un diálogo). */
    fun item(ctx: Context, res: Int, label: String, tint: Int? = null): CharSequence {
        val d = ContextCompat.getDrawable(ctx, res)?.mutate() ?: return label
        var color = Color.GRAY
        if (tint != null) {
            color = tint
        } else {
            val attrs = intArrayOf(android.R.attr.textColorAlertDialogListItem, android.R.attr.textColorPrimary)
            for (a in attrs) {
                val ta = ctx.obtainStyledAttributes(intArrayOf(a))
                val c = ta.getColorStateList(0)
                ta.recycle()
                if (c != null) { color = c.defaultColor; break }
            }
            when (CastvIconStyle.color(ctx)) {   // [INTERFAZ-1]
                1 -> color = Themes.accentNow(ctx)   // [TEMAS-8a-2]
                2 -> color = (color and 0x00FFFFFF) or (0x99 shl 24)
            }
        }
        d.setTint(color)
        val px = (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f * CastvIconStyle.factor(ctx), ctx.resources.displayMetrics)).toInt()
        d.setBounds(0, 0, px, px)
        val sp = SpannableString("\u00A0 $label")
        sp.setSpan(ImageSpan(d, ImageSpan.ALIGN_BASELINE), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sp
    }

    /** [ICONOS-11] Emoji que ya tienen un icono vectorial propio (INTERFAZ-PRO punto 5). Solo se cambia el emoji del INICIO del texto; ✅ ❌ ⚠ y los avisos no se tocan. */
    private val EMOJI: List<Pair<String, Int>> = listOf(
        "📺" to R.drawable.ic_vp_tv, "📱" to R.drawable.ic_vp_phone, "🎵" to R.drawable.ic_nav_audio,
        "🎬" to R.drawable.ic_nav_video, "📡" to R.drawable.ic_nav_channels, "🔎" to R.drawable.ic_search,
        "🔍" to R.drawable.ic_search, "📁" to R.drawable.ic_mas_folder, "🎤" to R.drawable.ic_mas_person,
        "💿" to R.drawable.ic_mas_album, "📃" to R.drawable.ic_mas_list, "👁" to R.drawable.ic_visibility,
        "🗑" to R.drawable.ic_delete, "📤" to R.drawable.ic_mn_share, "🔗" to R.drawable.ic_mas_link,
        "🔄" to R.drawable.ic_mas_refresh, "🔊" to R.drawable.ic_vol_on, "🎚" to R.drawable.ic_mas_eq,
        "🎛" to R.drawable.ic_mas_eq, "🕘" to R.drawable.ic_mn_history, "📊" to R.drawable.ic_mas_chart,
        "😴" to R.drawable.ic_vp_sleep, "⬇" to R.drawable.ic_mn_download, "⬆" to R.drawable.ic_mn_upload,
        "🌐" to R.drawable.ic_mas_globe, "🔁" to R.drawable.ic_repeat, "➕" to R.drawable.ic_add,
        "⭐" to R.drawable.ic_vp_star, "📋" to R.drawable.ic_mas_list, "📥" to R.drawable.ic_mn_download)   // [ICONOS-12]

    /**
     * [ICONOS-11] Si [text] empieza con uno de esos emoji, devuelve el mismo texto con su icono vectorial delante (igual que [item]);
     * si no, devuelve [text] sin cambios. Sin [tint], el icono toma el color de los textos de un diálogo (se usa el tema del diálogo
     * de la app, así no hace falta el `builder.context`); con [tint] (p. ej. `textView.currentTextColor`) toma ese color.
     */
    fun emoji(ctx: Context, text: String, tint: Int? = null): CharSequence {
        for ((e, res) in EMOJI) {
            if (!text.startsWith(e)) continue
            val rest = text.substring(e.length).removePrefix("\uFE0F").trimStart()
            val c: Context = if (tint == null) android.view.ContextThemeWrapper(ctx, R.style.ThemeOverlay_Castv_Dialog) else ctx
            return item(c, res, rest, tint)
        }
        return text
    }

    /** [ICONOS-11] [emoji] para cada etiqueta de una lista de diálogo. */
    fun emojis(ctx: Context, labels: List<String>): Array<CharSequence> =
        Array<CharSequence>(labels.size) { emoji(ctx, labels[it]) }
}

/** [COMPACTO-1] «Filas compactas» (Ajustes › Interfaz): filas más bajas en Pistas, Videos y Canales. Se guarda en `castv` › `compact` (apagado por defecto). */
object CastvCompact {
    fun on(ctx: Context): Boolean = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("compact", false)
}

/** [SOFA-1] «Botones grandes (modo sofá)» (Ajustes › Interfaz): botones más grandes en el reproductor de música, el de video y el widget. Se guarda en `castv` › `sofa` (apagado por defecto). */
object CastvSofa {
    fun on(ctx: Context): Boolean = ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getBoolean("sofa", false)
    fun scale(ctx: Context): Float = if (on(ctx)) 1.35f else 1f
}

/** [TEXTO-TAM-1] Tamaño del texto de la app: 0 = Pequeño, 1 = Normal (el del sistema, sin tocar), 2 = Grande. Se guarda en `castv` › `text_size`. */
object CastvTextSize {
    val names = arrayOf("Pequeño", "Normal (el del sistema)", "Grande")
    private val factors = floatArrayOf(0.9f, 1f, 1.15f)

    fun saved(ctx: Context): Int =
        ctx.getSharedPreferences("castv", Context.MODE_PRIVATE).getInt("text_size", 1).let { if (it in 0..2) it else 1 }

    /** Con «Normal» devuelve el mismo contexto; con otro tamaño, uno cuyo `fontScale` es el del sistema por el factor elegido. */
    fun wrap(base: Context): Context {
        val idx = saved(base)
        if (idx == 1) return base
        val cfg = Configuration(base.resources.configuration)
        cfg.fontScale = cfg.fontScale * factors[idx]
        return base.createConfigurationContext(cfg)
    }
}

/** [TEXTO-TAM-1] Base de las pantallas: aplican el tamaño de texto elegido en Ajustes. */
open class CastvActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        CrashLog.install(this)   // [CRASH-1] guarda el motivo si la app se cierra sola
        super.onCreate(savedInstanceState)
    }

    // [NOCHE-15] mientras la pantalla está a la vista se revisa cada 30 s si toca atenuar
    private val nightTick = object : Runnable {
        override fun run() {
            NightDim.apply(this@CastvActivity)
            window.decorView.postDelayed(this, 30_000L)
        }
    }

    override fun onResume() {
        super.onResume()
        window.decorView.removeCallbacks(nightTick)
        window.decorView.post(nightTick)
        CasaReglas.start(this)   // [CASA-1a]
        CastvToast.pantalla = java.lang.ref.WeakReference(this)   // [INTERFAZ-1o]
    }

    override fun onPause() {
        window.decorView.removeCallbacks(nightTick)
        hideNote(false)
        CasaReglas.stop()
        if (CastvToast.pantalla?.get() === this) CastvToast.pantalla = null
        super.onPause()
    }

    // [INTERFAZ-1b] Aviso propio común a todas las pantallas; si no hay pantalla a la vista, el aviso normal de Android.
    /** true mientras Más o el menú de Audio siguen abiertos: el aviso propio quedaría tapado. */
    internal var overSheet = false
    /** El último aviso de Android mostrado desde aquí. */
    protected var noteToast: Toast? = null
    private var noteView: View? = null   // [DESHACER-2] puede ser el aviso solo o el aviso con su botón
    private var noteText = ""
    private val noteHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val noteHide = Runnable { hideNote() }

    /** Vista sobre la que se apoya el aviso; sin ella va a 96 dp del borde inferior. */
    protected open fun noteAnchor(): View? = null
    protected open fun noteAccent(): Int = Themes.accentNow(this)
    /** true si algo tapa la pantalla entera (video del Navegador a pantalla completa). */
    protected open fun noteCovered(): Boolean = false

    internal fun castvAviso(msg: String) {
        val over = overSheet
        noteHandler.post { deliver(msg, over, true) }
    }

    /** [DESHACER-2] Aviso con un botón «Deshacer» (unos 6 s). Si no hay pantalla a la vista queda el aviso de Android, sin botón. */
    internal fun castvAvisoDeshacer(msg: String, onUndo: () -> Unit) {
        val over = overSheet
        noteHandler.post { deliver(msg, over, true, onUndo) }
    }

    private fun deliver(msg: String, over: Boolean, retry: Boolean, undo: (() -> Unit)? = null) {
        val host = findViewById<ViewGroup>(android.R.id.content)
        val visible = !over && !noteCovered() && host != null && !isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            !(Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode)
        if (visible && host != null) {
            if (hasWindowFocus()) { showNote(msg, host, undo); return }
            // un diálogo que se está cerrando todavía tiene el foco: se espera un momento
            if (retry) { noteHandler.postDelayed({ deliver(msg, over, false, undo) }, 300L); return }
        }
        plainToast(msg)
    }

    private fun plainToast(msg: String) {
        val t = Toast.makeText(applicationContext, msg, if (msg.length > 60) Toast.LENGTH_LONG else Toast.LENGTH_SHORT)
        noteToast = t
        t.show()
    }

    private fun showNote(msg: String, host: ViewGroup, undo: (() -> Unit)? = null) {
        hideNote(false)
        val d = resources.displayMetrics.density
        val tv = TextView(this)
        tv.text = msg
        tv.setTextColor(0xFFF2F5F9.toInt())
        tv.textSize = Tipo.SECUNDARIO
        tv.maxLines = 5
        tv.ellipsize = android.text.TextUtils.TruncateAt.END
        tv.gravity = android.view.Gravity.CENTER
        tv.setPadding((18 * d).toInt(), (11 * d).toInt(), (18 * d).toInt(), (11 * d).toInt())
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(0xF2151A21.toInt())
        bg.cornerRadius = 24 * d
        bg.setStroke(maxOf(1, (1.2f * d).toInt()), noteAccent())
        tv.background = bg
        tv.elevation = 12 * d
        tv.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        tv.setOnClickListener { hideNote() }
        if (host.width > 0) tv.maxWidth = host.width - (32 * d).toInt() - (if (undo != null) (96 * d).toInt() else 0)
        // [DESHACER-2] con botón: el mismo fondo y borde, el texto a la izquierda y «Deshacer» con el color de acento a la derecha
        val note: View = if (undo == null) tv else android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            tv.background = null
            tv.setPadding((18 * d).toInt(), (11 * d).toInt(), (8 * d).toInt(), (11 * d).toInt())
            addView(tv)
            addView(TextView(this@CastvActivity).apply {
                text = "Deshacer"
                textSize = Tipo.SECUNDARIO
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(noteAccent())
                setPadding((10 * d).toInt(), (11 * d).toInt(), (18 * d).toInt(), (11 * d).toInt())
                setOnClickListener { hideNote(); undo() }
            })
            background = bg
            elevation = 12 * d
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL)
        lp.bottomMargin = (96 * d).toInt()
        val ref = noteAnchor()
        if (ref != null && host.height > 0) {
            val hp = IntArray(2)
            val rp = IntArray(2)
            host.getLocationOnScreen(hp)
            ref.getLocationOnScreen(rp)
            lp.bottomMargin = maxOf(0, host.height - (rp[1] - hp[1])) + (10 * d).toInt()
        }
        note.alpha = 0f
        note.translationY = 12 * d
        host.addView(note, lp)
        note.animate().alpha(1f).translationY(0f).setDuration(180).start()
        noteView = note
        noteText = msg
        noteHandler.postDelayed(noteHide, if (undo != null) 6500L else (1800L + msg.length * 45L).coerceIn(2200L, 5000L))
    }

    private fun hideNote(animate: Boolean = true) {
        noteHandler.removeCallbacks(noteHide)
        val v = noteView ?: return
        noteView = null
        if (!animate) {
            (v.parent as? ViewGroup)?.removeView(v)
            // la pantalla se cierra con el aviso a medio leer: sigue como aviso de Android
            if (isFinishing) plainToast(noteText)
            return
        }
        v.animate().alpha(0f).translationY(8 * resources.displayMetrics.density).setDuration(160)
            .withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(CastvTextSize.wrap(newBase))
    }

    // Receta conocida de AppCompat: que el cambio de tema (uiMode) no pierda el fontScale del contexto base
    override fun applyOverrideConfiguration(overrideConfiguration: Configuration?) {
        if (overrideConfiguration != null) {
            val uiMode = overrideConfiguration.uiMode
            overrideConfiguration.setTo(baseContext.resources.configuration)
            overrideConfiguration.uiMode = uiMode
        }
        super.applyOverrideConfiguration(overrideConfiguration)
    }
}
