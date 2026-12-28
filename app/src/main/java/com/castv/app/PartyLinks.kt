package com.castv.app

import android.Manifest
import android.app.NotificationManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.app.RecoverableSecurityException
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.view.ActionMode
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.content.res.ColorStateList
import android.net.Uri
import android.media.PlaybackParams
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Equalizer
import android.view.KeyEvent
import android.widget.AbsListView
import android.widget.PopupMenu
import android.os.PowerManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.Button
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/** Menú de la fiesta y enlaces (reproducir enlace, compartir hacia la app). Funciones de extensión de [MainActivity] (MAIN-DIV-D7): el código es el mismo que antes estaba dentro de la actividad. */

internal fun MainActivity.handleShareIn(i: Intent?) {
    if (i == null || i.action != Intent.ACTION_SEND) return
    val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
    val direct = i.component?.className?.endsWith(".ShareToTv") == true   // [SHARE-IN-2] llegó por «Enviar a la TV (CASTV)»
    noRecordUrl = null   // [SHARE-IN-2b]
    i.action = null   // que no se repita al girar o volver
    if (i.component?.className?.endsWith(".ShareSong") == true) { QueSuena.recibido(this, text); return }   // [CANCION-1]
    val m = Regex("https?://\\S+", RegexOption.IGNORE_CASE).find(text)
    if (m == null) { toast("No encontré un enlace http(s) en lo compartido"); return }
    val url = m.value.trimEnd('.', ',', ';', ')', ']', '>', '"', '\'')
    val u = try { Uri.parse(url) } catch (e: Exception) { null }
    val host = u?.host
    if (u == null || host.isNullOrEmpty()) { toast("Enlace no válido"); return }
    if (!u.userInfo.isNullOrEmpty()) { toast("Los enlaces con usuario y clave no se admiten"); return }
    if (direct) {   // [SHARE-IN-2] sin menú: directo a la TV (si no hay TV elegida, el selector de siempre)
        DebugLog.add("COMPARTIR: enlace de $host directo al TV (no se anota en los historiales)")
        noRecordUrl = url   // [SHARE-IN-2b]
        TvElegir.antesDeEnviar(this) { playLink(url, true) }
        return
    }
    val opts = ArrayList<String>()
    val acts = ArrayList<() -> Unit>()
    opts.add("📺 Al TV"); acts.add { TvElegir.antesDeEnviar(this) { playLink(url, true) } }
    opts.add("📱 En el teléfono"); acts.add { playLink(url, false) }
    if (LinkDownload.check(url) == null) {
        opts.add("🎵 A MP3"); acts.add { runLinkJob(url, true) }
        opts.add("⬇ Descargar"); acts.add { runLinkJob(url, false) }
    }
    HojaAlerta(this)
        .setTitle("Enlace de $host")
        .setItems(CastvIcons.emojis(this@handleShareIn, opts)) { _, which -> if (which in acts.indices) acts[which]() }   // [ICONOS-11]
        .setNegativeButton("Cancelar", null)
        .show()
}

internal fun MainActivity.partyEntryMenu(e: Party.Entry) {
    HojaAlerta(this)
        .setTitle(e.song.title)
        .setItems(arrayOf("Sonar ahora", "Subir", "Bajar", "Quitar")) { _, i ->
            when (i) {
                0 -> { Party.toFront(e); if (PartyScreen.active) PartyScreen.skip(true) else playPartyNext() }   // [FIESTA-27b]
                1 -> Party.move(e, -1)
                2 -> Party.move(e, 1)
                else -> Party.remove(e)
            }
            showPartyQueue()
        }
        .show()
}

/** [TRASPASO-TV-1] `traspaso` = pasar lo que suena de una TV a otra: no toca la cola de enlaces, no corta lo de la TV vieja y no borra el canal que suena hasta que la nueva acepte;
 *  `desdeSeg` es el punto desde el que seguir (0 = desde el principio o en vivo); `alAceptar` se llama con el resultado del envío a la TV. */
internal fun MainActivity.playLink(url: String, toTv: Boolean, titleOverride: String? = null, skipCheck: Boolean = false, desdeSeg: Int = 0, traspaso: Boolean = false, alAceptar: ((Boolean) -> Unit)? = null) {
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
        setStatus("⚠️ El enlace debe empezar con http:// o https://")
        alAceptar?.invoke(false)
        return
    }
    val title = titleOverride?.takeIf { it.isNotBlank() } ?: linkTitle(url)
    // [RED-1] enlace en el móvil con datos móviles: se pregunta antes de gastar datos (Ajustes › Red)
    if (!toTv && !skipCheck && getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).getBoolean("warn_mobile", true) && onMobileData()) {
        HojaAlerta(this)
            .setTitle("📶 Estás usando datos móviles")
            .setMessage("Reproducir \"$title\" en el teléfono gastará datos de tu plan. ¿Seguir?")
            .setPositiveButton("Reproducir") { _, _ -> playLink(url, false, titleOverride, true) }
            .setNegativeButton("Cancelar", null)
            .show()
        return
    }
    // [AHORRO-RED-1] enlace o canal de internet al TV desde una Wi-Fi de uso medido: el teléfono lo baja y lo retransmite, y gasta datos de esa red.
    // Los archivos del teléfono no pasan por aquí (van por la red local, sin gastar datos). La cola no se detiene a preguntar.
    if (toTv && !skipCheck && meteredOkUrl == url) {
        meteredOkUrl = null   // ya aceptado: vale una sola vez
    } else if (toTv && !skipCheck && !fromLinkQueue &&
        getSharedPreferences("castv", android.content.Context.MODE_PRIVATE).getBoolean("warn_metered", true) && onMeteredWifi()) {
        val hls = isHls(url)
        DebugLog.add("AHORRO-RED-1: Wi-Fi de uso medido, se pregunta antes de enviar" + (if (hls) " (canal)" else " (enlace)"))
        fun seguir(baja: Boolean) {
            MediaServer.liveLowUntil = if (baja) System.currentTimeMillis() + 5 * 60_000L else 0L
            if (baja) DebugLog.add("AHORRO-RED-1: calidad menor durante 5 minutos")
            meteredOkUrl = url
            playLink(url, true, titleOverride, false)
        }
        val b = HojaAlerta(this)
            .setTitle("📶 Wi-Fi de uso medido")
            .setMessage("Esta Wi-Fi está marcada como de uso medido (por ejemplo, la zona Wi-Fi de otro teléfono). \"$title\" se baja de internet por tu teléfono y pasa al TV: gastará datos de esa red." +
                (if (hls) "" else "\n\nUn enlace mp4 no se puede mandar en menor calidad sin recodificarlo.") +
                "\n\nPuedes apagar este aviso en Ajustes › Red.")
            .setNegativeButton("Cancelar", null)
        if (hls) b.setPositiveButton("📉 Calidad menor") { _, _ -> seguir(true) }.setNeutralButton("Enviar igual") { _, _ -> seguir(false) }
        else b.setPositiveButton("Enviar igual") { _, _ -> seguir(false) }
        b.show()
        return
    }
    // [AVISO-HLS-2] canal HLS al TV: antes de tocar nada (historial, lo que suena), se revisa que se pueda preparar
    if (toTv && !skipCheck && isHls(url)) {
        setStatus("🔎 Revisando el canal…")
        thread {
            val why = if (TvController.tvIp != null && getLocalIpAddress() != null) MediaServer.probeLive(url) else null
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (why == null) {
                    playLink(url, true, titleOverride, true)
                } else {
                    DebugLog.add("AVISO-HLS: $title: $why")
                    setStatus("⚠️ $title: no se pudo preparar")
                    warnLink(url, title, why, titleOverride)
                }
            }
        }
        return
    }
    // [SEMAFORO-1] MP4 al TV: se mira el índice antes de tocar nada; la cola no se detiene a preguntar
    if (toTv && !skipCheck && !isHls(url) && !fromLinkQueue) {
        setStatus("🔎 Revisando el video…")
        thread {
            MediaServer.detectarHls(url)   // [HLS-OCULTO-1] si es una lista, no se revisa como MP4
            val aviso = if (TvController.tvIp != null && !isHls(url)) SemaforoAviso.revisar(this, url) else null
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (aviso == null) playLink(url, true, titleOverride, true)
                else {
                    setStatus("🟡 $title: puede que el TV no lo reproduzca")
                    SemaforoAviso.mostrar(this, aviso) { playLink(url, true, titleOverride, true) }
                }
            }
        }
        return
    }
    if (url != noRecordUrl) Store.addLink(url, title)   // historial de enlaces [SHARE-IN-2b]
    if (!fromLinkQueue && !traspaso) linkQueue.clear()   // [COLA-TV-1] un envío nuevo reemplaza la cola; [TRASPASO-TV-1] pasar de TV no la toca
    Party.waiting = false; Party.now = ""   // [FIESTA-27a]
    val fromQueueNow = fromLinkQueue
    fromLinkQueue = false
    if (!traspaso) { Zap.nowTitle = null; linkOnTv = false }   // [PAUSA-1] se vuelve a marcar solo si el TV acepta este enlace; [TRASPASO-TV-1] en un traspaso se queda como está hasta que la nueva acepte
    val gen0 = if (traspaso) linkGen else { linkDurSec = 0; ++linkGen }   // [PROG-1d] enlace nuevo: duración en cero
    if (playingItem != null && !traspaso) stopCurrentPlayback()   // detiene lo que suene antes de cambiar de destino
    stopLocal()
    adapter.playingId = -1
    adapter.notifyDataSetChanged()
    if (!toTv) {
        val i = Intent(this, VideoPlayerActivity::class.java)
            .putExtra("url", url).putExtra("urlTitle", title).putExtra("pod", podNext == url)   // [PODCASTS-1d]
        @Suppress("DEPRECATION")
        startActivityForResult(i, reqVideo)
        return
    }
    val queued = fromQueueNow || linkQueue.isNotEmpty()   // [COMPAT-1] una cola no se detiene a preguntar
    if (!traspaso) resetProgress()   // [PROG-1] barra en cero para el enlace nuevo; [TRASPASO-TV-1] en un traspaso se reinicia al aceptar la nueva
    // Directo al TV por DLNA: no pasa por el servidor interno
    if (url.startsWith("https://")) setStatus("🚀 Enviando enlace https al TV (algunos TV lo rechazan)…")
    else setStatus("🚀 Enviando enlace al TV…")
    thread {
        if (TvController.tvIp == null) {
            runOnUiThread { setStatus("⚠️ TV no encontrado todavía. Espera unos segundos o usa Más › Elegir TV.") }
            alAceptar?.invoke(false)
            return@thread
        }
        MediaServer.detectarHls(url)   // [HLS-OCULTO-1] cubre la cola y lo que se manda sin revisar antes
        val live = isHls(url)   // [LIVE-1b] canal en vivo: el teléfono lo entrega como un solo flujo TS (/live)
        val mime = if (live) "video/mp2t" else "video/mp4"
        // [Etapa 13-A.2] mp4: el TV pide el video al teléfono (/relay) y el teléfono lo baja del enlace
        // (https, redirecciones).
        // [Etapa 13-A.3] HLS (.m3u8) también va por /relay: el teléfono reescribe la lista y sirve los
        // trozos, así el TV solo habla http con el teléfono. La extensión (.m3u8 o .mp4) le dice al relay qué es.
        val phoneIp = getLocalIpAddress()
        val sendUrl = if (phoneIp != null) (if (live) TvSend.liveUrl(phoneIp, url) else TvSend.relayUrl(phoneIp, url, false)) else url   // [Etapa 14-C] [LIVE-1b]
        DebugLog.add("ENLACE: $url -> $sendUrl")
        if (traspaso) { pendingResume = if (live) 0 else desdeSeg; resumeTries = 0; wasPlaying = false; playStartedAt = SystemClock.elapsedRealtime() }   // [TRASPASO-TV-1] el salto de minuto lo hace el mismo vigilante de siempre cuando la TV ya reproduce
        val inicioVisto = maxOf(desdeSeg, TvController.inicioSeg)   // [TRASPASO-TV-1] cuánto llevaba ya visto (el Roku lo recibe por inicioSeg y no por salto)
        val ok = TvController.setUriAndPlay(sendUrl, title, mime, false)
        val gen = if (traspaso && ok) { linkDurSec = 0; ++linkGen } else gen0   // [TRASPASO-TV-1] el enlace nuevo solo reemplaza al viejo si la TV lo aceptó
        if (ok) linkOnTv = true   // [PAUSA-1] ⏸/▶ ahora controlan el enlace del TV
        if (ok && url != noRecordUrl) SendHistory.add(applicationContext, SendHistory.link(url, title))   // [ENVIOS-TV-1] [SHARE-IN-2b]
        noRecordUrl = null   // [SHARE-IN-2b] vale solo para este envío
        if (ok) linkStartedAt = SystemClock.elapsedRealtime() - (if (traspaso) inicioVisto * 1000L else 0L)   // [COLA-TV-1] [TRASPASO-TV-1] lo ya visto cuenta como reproducido: así la cola sí avanza al terminar (regla de los 30 s)
        if (ok && !live) readLinkDuration(sendUrl, gen)   // [PROG-1d] (en vivo no hay duración: se evita abrir un segundo flujo)
        alAceptar?.invoke(ok)   // [TRASPASO-TV-1]
        runOnUiThread {
            if (ok) {
                if (traspaso) resetProgress()   // [TRASPASO-TV-1]
                tvNowPlaying.text = title   // [PROG-1] título del enlace en el reproductor
                setNowArtist(null)   // [PLAYER-ARTISTA-1]
                nowBigArt.tag = null; nowBigArt.visibility = View.GONE   // [UI-3a]
                linkTitleNow = title; linkIsLive = live; lastNotifKey = ""   // [NOW-1] la notificación también lo muestra
                linkUrlNow = url; updateNowFav(); updateMiniCompact()   // [FAV-REPRO-3]
            }
            setStatus(
                if (ok) "✅ Enlace en el TV"
                else "❌ El TV no aceptó el enlace. ¿Está encendido y en el mismo Wi-Fi? Prueba otro enlace mp4.")
            // [COMPAT-1] si la TV no lo reproduce, cadena de rescate
            if (phoneIp != null && !queued) {
                LinkRescue.watch(this, url, title, live, ok, phoneIp, { gen == linkGen && (!ok || linkOnTv) },
                    retry = { playLink(url, true, titleOverride, true, desdeSeg, traspaso) }) {   // [ERRORES-2]
                    linkOnTv = true; linkStartedAt = SystemClock.elapsedRealtime()
                    tvNowPlaying.text = title; linkTitleNow = title; linkIsLive = live; linkUrlNow = url; lastNotifKey = ""
                    updateNowFav(); updateMiniCompact()
                    setStatus("✅ Enlace en el TV")
                }
            }
        }
    }
}
