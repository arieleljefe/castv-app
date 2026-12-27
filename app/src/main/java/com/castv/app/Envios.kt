package com.castv.app

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.concurrent.thread

/** [INTERFAZ-3] Textos de las tarjetas de «Últimos envíos a la TV» (sin Android, para poder probarlos). Nunca lleva el enlace entero: solo el sitio (R9). */
object EnviosLogica {
    /** El sitio de un enlace sin «www.»; vacío si no se puede leer. */
    fun sitio(url: String): String =
        try { (java.net.URI(url.trim()).host ?: "").removePrefix("www.") } catch (e: Exception) { "" }

    /** De dónde viene el envío: el sitio, o «Video» / «Música» del teléfono. */
    fun origen(e: SendHistory.Sent): String = when (e.kind) {
        SendHistory.KIND_LINK -> sitio(e.url).ifEmpty { "Enlace" }
        SendHistory.KIND_MUSIC -> "Música del teléfono"
        else -> "Video del teléfono"
    }

    /** Segunda línea de la tarjeta: origen y hace cuánto («youtube.com · hace 5 min»). */
    fun detalle(e: SendHistory.Sent, now: Long = System.currentTimeMillis()): String {
        val ago = SendHistory.ago(e.t, now)
        return if (ago.isEmpty()) origen(e) else origen(e) + " · " + ago
    }

    /** Icono de relleno mientras no hay miniatura (o si nunca la habrá, como en los enlaces). */
    fun emoji(e: SendHistory.Sent): String = when (e.kind) {
        SendHistory.KIND_MUSIC -> "🎵"
        SendHistory.KIND_VIDEO -> "🎬"
        else -> "🌐"
    }
}

/**
 * [INTERFAZ-3] «Últimos envíos a la TV» como hoja inferior con una tarjeta por envío (receta única de [Tarjeta], relleno translúcido, R14):
 * miniatura o carátula a la izquierda (videos y música del teléfono, por [Thumbs]), título, origen y hace cuánto. Tocar la tarjeta lo vuelve
 * a mandar; la ✕ lo quita del historial. Los enlaces no tienen miniatura: llevan el icono de su tipo.
 */
object Envios {
    fun mostrar(
        a: Activity,
        all: List<SendHistory.Sent>,
        onResend: (SendHistory.Sent) -> Unit,
        onQueue: () -> Unit,
        onClear: () -> Unit,
        onClose: () -> Unit
    ) {
        val root = Podcasts.sheetRoot(a)
        root.addView(Podcasts.title(a, "Últimos envíos a la TV"))
        root.addView(Podcasts.note(a, "Toca uno para volver a mandarlo"))
        lateinit var sheet: BottomSheetDialog
        val locales = ArrayList<Pair<SendHistory.Sent, ImageView>>()
        for (e in all) {
            val th = ImageView(a).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                visibility = View.GONE
            }
            val marco = FrameLayout(a).apply {
                background = GradientDrawable().apply {
                    cornerRadius = Podcasts.dp(a, 10).toFloat()
                    setColor(Tarjeta.rellenoColor(a))
                }
                clipToOutline = true
                addView(TextView(a).apply {
                    text = CastvIcons.emoji(a, EnviosLogica.emoji(e))
                    textSize = Tipo.GRANDE
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(th, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            if (e.kind != SendHistory.KIND_LINK) locales.add(e to th)
            val textos = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(a).apply {
                    text = e.title.ifBlank { EnviosLogica.origen(e) }
                    textSize = Tipo.FILA
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Podcasts.colr(a, R.color.vlc_text))
                })
                addView(TextView(a).apply {
                    text = EnviosLogica.detalle(e)
                    textSize = Tipo.METADATO
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(Podcasts.colr(a, R.color.vlc_muted))
                })
            }
            val quitar = TextView(a).apply {
                text = "✕"
                textSize = Tipo.SECUNDARIO
                gravity = Gravity.CENTER
                setTextColor(Podcasts.colr(a, R.color.vlc_muted))
                contentDescription = "Quitar del historial"
            }
            val tarjeta = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Tarjeta.fila(a, false)
                setPadding(Podcasts.dp(a, 8), Podcasts.dp(a, 8), Podcasts.dp(a, 4), Podcasts.dp(a, 8))
                setOnClickListener { sheet.dismiss(); onResend(e) }
                addView(marco, LinearLayout.LayoutParams(Podcasts.dp(a, 76), Podcasts.dp(a, 56)))
                addView(textos, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Podcasts.dp(a, 12); marginEnd = Podcasts.dp(a, 4) })
                addView(quitar, LinearLayout.LayoutParams(Podcasts.dp(a, 40), Podcasts.dp(a, 40)))
            }
            quitar.setOnClickListener {
                // [DESHACER-3] en su lugar queda «Deshacer»; al tocarlo vuelve la misma tarjeta
                SendHistory.remove(a.applicationContext, e.key)
                val donde = root.indexOfChild(tarjeta)
                val medidas = tarjeta.layoutParams
                root.removeViewAt(donde)
                lateinit var fila: View
                fila = Hojas.filaDeshacer(a, "Quitado del historial") {
                    SendHistory.restore(a.applicationContext, e)
                    val i = root.indexOfChild(fila)
                    root.removeViewAt(i)
                    root.addView(tarjeta, i, medidas)
                }
                root.addView(fila, donde, LinearLayout.LayoutParams(medidas as LinearLayout.LayoutParams))
            }
            root.addView(tarjeta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(Podcasts.dp(a, 16), Podcasts.dp(a, 4), Podcasts.dp(a, 16), Podcasts.dp(a, 4))
            })
        }
        val cola = Podcasts.action(a, "➕ Armar cola", "") { sheet.dismiss(); onQueue() }
        Hojas.hide(cola, "")
        root.addView(cola)
        val borrar = Podcasts.action(a, "Borrar historial", "") { sheet.dismiss(); onClear() }
        Hojas.hide(borrar, "")
        root.addView(borrar)
        val cerrar = Podcasts.action(a, "Cerrar", "") { sheet.cancel() }
        Hojas.hide(cerrar, "")
        root.addView(cerrar)
        sheet = Hojas.mostrar(a, root)
        sheet.setOnCancelListener { onClose() }   // Atrás, tocar fuera, «Cerrar» o quitar el último
        miniaturas(a, sheet, locales)
    }

    private fun poner(img: ImageView, b: Bitmap) {
        img.setImageBitmap(b)
        img.visibility = View.VISIBLE
    }

    /** Busca en segundo plano los archivos del teléfono que siguen en la biblioteca y les pone su miniatura (la misma caché de [Thumbs]). */
    private fun miniaturas(a: Activity, sheet: BottomSheetDialog, locales: List<Pair<SendHistory.Sent, ImageView>>) {
        if (locales.isEmpty()) return
        val app = a.applicationContext
        thread {
            val videos: Map<Long, MediaItem> = if (locales.any { it.first.kind == SendHistory.KIND_VIDEO })
                try { MediaScanner.scanVideos(app).associateBy { it.id } } catch (ex: Exception) { emptyMap() } else emptyMap()
            val musica: Map<Long, MediaItem> = if (locales.any { it.first.kind == SendHistory.KIND_MUSIC })
                try { MediaScanner.scanMusic(app).associateBy { it.id } } catch (ex: Exception) { emptyMap() } else emptyMap()
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed || !sheet.isShowing) return@runOnUiThread
                for ((e, img) in locales) {
                    val item = (if (e.kind == SendHistory.KIND_MUSIC) musica[e.id] else videos[e.id]) ?: continue
                    val ya = Thumbs.cached(item)
                    if (ya != null) { poner(img, ya); continue }
                    if (Thumbs.isKnownMissing(item)) continue
                    Thumbs.load(app, item) { bmp -> if (bmp != null && sheet.isShowing) poner(img, bmp) }
                }
            }
        }
    }
}
