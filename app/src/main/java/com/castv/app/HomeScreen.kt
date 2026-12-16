package com.castv.app

import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * [INICIO-1] Inicio («Para ti»): primera sección de la barra. Junta en una pantalla lo que la app ya guarda: continuar,
 * favoritos, recién reproducido, recién añadido, lo más visto, últimos envíos a la TV y accesos rápidos.
 * No guarda nada, no usa cuentas ni servicios externos y no escribe enlaces en el /log (R9).
 * En incógnito no muestra la actividad (continuar, recientes, lo más visto ni envíos). Con PIN en Canales, no muestra canales.
 * Las tarjetas usan la receta única de `Tarjeta` (translúcida, R14).
 */
object HomeScreen {
    /** Videos y música del teléfono ya leídos (sin carpetas ocultas). */
    class Data(val videos: List<MediaItem>, val music: List<MediaItem>)

    private const val MAX_ROW = 10
    private const val MAX_FAVS = 12

    fun build(a: MainActivity, host: LinearLayout, data: Data?) {
        host.removeAllViews()
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val cText = a.col(R.color.vlc_text)
        val cMuted = a.col(R.color.vlc_muted)
        val cAcc = a.accentColor()
        val guest = Guest.isOn(a)   // [INVITADO-17] sin favoritos, actividad, envíos ni perfiles
        val incog = Store.incognito || guest
        var shown = 0

        host.addView(TextView(a).apply {
            setText("Para ti")
            setTextSize(TypedValue.COMPLEX_UNIT_PX, a.resources.getDimension(R.dimen.tipo_pantalla))
            setTextColor(cText)
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(5f, 0f, 1f, 0xCC000000.toInt())
            setPadding(dp(16), dp(10), dp(16), dp(4))
        })

        // ---- accesos rápidos
        fun chip(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
            text = CastvIcons.emoji(a, label)
            setTextColor(cAcc)
            textSize = Tipo.SECUNDARIO
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(16), 0, dp(16), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply { marginEnd = dp(8) }
            setOnClickListener { onClick() }
        }
        val quick = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(6), dp(20), dp(6))
        }
        val me = Store.profiles().firstOrNull { it.id == Store.activeProfile() }   // [PERFILES-14b]
        if (!guest) quick.addView(chip("● " + (me?.name ?: "Principal")) { a.showProfiles() }.apply { if (me != null && me.color != 0) setTextColor(me.color) })
        quick.addView(chip("🌐 Navegador") { SectionBar.open(a, SectionBar.BROWSER) })
        quick.addView(chip("📡 Canales") { SectionBar.open(a, SectionBar.CHANNELS) })
        quick.addView(chip("📺 Enviar al TV") { a.runMenuAction(10) })
        // [REORDENAR-CASA-1b]
        if (!guest) quick.addView(chip("🖼 Fotos") { a.showFotosMenu() })
        quick.addView(chip("🔗 Reproducir enlace") { a.runMenuAction(15) })
        quick.addView(chip("▶ Cola") { a.showQueue() })
        host.addView(scroller(a, quick) { v -> dp(v) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- piezas
        fun label(title: String, more: (() -> Unit)? = null) {
            host.addView(TextView(a).apply {
                text = CastvIcons.emoji(a, if (more != null) "$title  ›" else title)
                setTextColor(cMuted)
                textSize = Tipo.SECUNDARIO
                typeface = Typeface.DEFAULT_BOLD
                setShadowLayer(5f, 0f, 1f, 0xCC000000.toInt())
                setPadding(dp(16), dp(14), dp(16), dp(2))
                if (more != null) setOnClickListener { more() }
            })
        }

        fun rowBox(): LinearLayout {
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(12), dp(6), dp(20), dp(6))
            }
            host.addView(scroller(a, row) { v -> dp(v) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return row
        }

        fun card(): LinearLayout = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = Tarjeta.fila(a, false)
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(dp(148), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) }
        }

        fun itemCard(item: MediaItem, sub: String, list: List<MediaItem>, idx: Int): View {
            val c = card()
            val thumb = ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0x33888888)
                layoutParams = LinearLayout.LayoutParams(dp(136), dp(77))
            }
            a.bindThumb(item, thumb)
            thumb.visibility = View.VISIBLE
            c.addView(thumb)
            c.addView(TextView(a).apply {
                text = a.prettyTitle(item)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textSize = Tipo.METADATO
                setTextColor(cText)
                setPadding(0, dp(4), 0, 0)
            })
            if (sub.isNotBlank()) c.addView(TextView(a).apply {
                text = sub
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = Tipo.METADATO
                setTextColor(cAcc)
            })
            c.setOnClickListener { a.playFromHome(list, idx) }
            c.setOnLongClickListener { a.homeItemMenu(list, idx); true }   // [ENVIAR-TV-13c]
            return c
        }

        fun itemsRow(title: String, list: List<MediaItem>, sub: (MediaItem) -> String) {
            label(title)
            val row = rowBox()
            for ((i, item) in list.withIndex()) row.addView(itemCard(item, sub(item), list, i))
            shown++
        }

        fun channelCard(c: M3uChannel): View {
            val card = card()
            card.addView(TextView(a).apply {
                text = CastvIcons.emoji(a, "📡 " + c.name)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                textSize = Tipo.METADATO
                setTextColor(cText)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                minHeight = dp(77)
            })
            if (c.group.isNotBlank()) card.addView(TextView(a).apply {
                text = c.group
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = Tipo.METADATO
                setTextColor(cAcc)
                setPadding(dp(4), 0, dp(4), dp(2))
            })
            card.setOnClickListener { SectionBar.open(a, SectionBar.CHANNELS, c.name) }
            card.setOnLongClickListener { a.homeChannelMenu(c.url, c.name); true }   // [ENVIAR-TV-13c]
            return card
        }

        // ---- contenido
        val all = ((data?.videos ?: emptyList()) + (data?.music ?: emptyList())).distinctBy { Store.key(it) }

        if (data == null) {
            host.addView(TextView(a).apply {
                text = "Buscando tus videos y música…"
                setTextColor(cMuted)
                textSize = Tipo.METADATO
                setPadding(dp(16), dp(12), dp(16), dp(4))
            })
        }

        if (!incog) {
            val cont = all.filter { Store.resumeAt(it) >= 10 && it.durationSec > 0 }
                .sortedByDescending { Store.lastPlayed(it) }.take(MAX_ROW)
            if (cont.isNotEmpty()) itemsRow("⏩ Continuar", cont) { "⏩ ${a.fmt(Store.resumeAt(it))} / ${a.fmt(it.durationSec)}" }
        }

        val favs = if (guest) emptyList<MediaItem>() else all.filter { Store.isFav(it) }.sortedBy { a.prettyTitle(it).lowercase() }.take(MAX_FAVS)
        val chFavs = if (guest || ParentalPin.guardsChannels(a)) emptyList() else Store.chFavChannels().take(MAX_ROW)
        if (favs.isNotEmpty() || chFavs.isNotEmpty()) {
            label("⭐ Favoritos")
            val row = rowBox()
            for ((i, item) in favs.withIndex()) {
                row.addView(itemCard(item, if (item.isMusic) item.artist else (if (item.durationSec > 0) a.fmt(item.durationSec) else ""), favs, i))
            }
            for (c in chFavs) row.addView(channelCard(c))
            shown++
        }

        if (!incog) {
            val recent = all.filter { Store.lastPlayed(it) > 0L }.sortedByDescending { Store.lastPlayed(it) }.take(MAX_ROW)
            if (recent.isNotEmpty()) itemsRow("🕘 Reproducido hace poco", recent) { SendHistory.ago(Store.lastPlayed(it)) }
        }

        val limit = System.currentTimeMillis() / 1000L - 30L * 86400L
        val fresh = all.filter { it.dateAdded.toLong() >= limit }.sortedByDescending { it.dateAdded.toLong() }.take(MAX_ROW)
        if (fresh.isNotEmpty()) itemsRow("🆕 Recién añadidas", fresh) {
            if (it.dateAdded > 0) java.text.SimpleDateFormat("d MMM", java.util.Locale("es")).format(java.util.Date(it.dateAdded.toLong() * 1000L)) else ""
        }

        if (!incog) {
            val top = all.filter { Store.playCount(it) > 0 }
                .sortedWith(compareByDescending<MediaItem> { Store.playCount(it) }.thenByDescending { Store.watchSec(it) })
                .take(MAX_ROW)
            if (top.isNotEmpty()) itemsRow("🔥 Lo más visto", top) { val n = Store.playCount(it); if (n == 1) "1 vez" else "$n veces" }

            val sends = SendHistory.list(a.applicationContext).take(3)
            if (sends.isNotEmpty()) {
                label("📤 Últimos envíos a la TV") { a.showSendHistory() }
                val box = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Tarjeta.pulsable(a)
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(16); marginEnd = dp(16); topMargin = dp(6)
                    }
                    setOnClickListener { a.showSendHistory() }
                }
                for (e in sends) {
                    val icon = when (e.kind) { SendHistory.KIND_MUSIC -> "🎵 "; SendHistory.KIND_VIDEO -> "🎬 "; else -> "🌐 " }
                    box.addView(TextView(a).apply {
                        text = CastvIcons.emoji(a, icon + e.title + "  ·  " + SendHistory.ago(e.t))
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        textSize = Tipo.METADATO
                        setTextColor(cText)
                        setPadding(0, dp(4), 0, dp(4))
                    })
                }
                host.addView(box)
                shown++
            }
        }

        if (incog) host.addView(TextView(a).apply {
            text = CastvIcons.emoji(a, if (guest) "🔒 Modo invitado: tus listas, favoritos, historial, cámaras y equipos están ocultos." else "🕵️ Incógnito: aquí no se muestra tu actividad (continuar, recientes, lo más visto y envíos).")
            setTextColor(cMuted)
            textSize = Tipo.METADATO
            setPadding(dp(16), dp(16), dp(16), dp(4))
        })

        if (shown == 0 && data != null && !guest) host.addView(TextView(a).apply {
            text = "Aquí aparecerán lo que veas y escuches, tus favoritos y lo que envíes a la TV."
            setTextColor(cMuted)
            textSize = Tipo.METADATO
            setPadding(dp(16), dp(16), dp(16), dp(4))
        })
    }

    /** Fila que se desliza con el borde difuminado (como las de Canales, SECCIONES-7). */
    private fun scroller(a: MainActivity, row: LinearLayout, dp: (Int) -> Int): HorizontalScrollView =
        HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
        }
}
