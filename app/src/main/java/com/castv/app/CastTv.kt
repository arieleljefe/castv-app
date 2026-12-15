package com.castv.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ResultCallback
import com.google.android.gms.common.images.WebImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * [TV-UNIVERSAL-2] Chromecast y Google TV con el SDK oficial de Google Cast y el receptor por defecto.
 * El teléfono sirve el contenido por HTTP ([MediaServer]) y el receptor de la TV lo pide; aquí solo se abre la sesión,
 * se manda la orden de cargar y se manejan pausa, posición, salto y volumen por esa sesión.
 * El SDK exige el hilo principal: cada llamada pasa por [enMain] y espera el resultado, así que estas funciones
 * se llaman desde hilos de trabajo (igual que el resto de [TvController]), nunca esperando algo del hilo principal.
 * Sin Google Play Services ([disponible] = false) no se ofrece este camino. No guarda nada: la sesión vive en el SDK.
 */
object CastTv {

    const val PORT = 8009

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var iniciado = false
    @Volatile private var dispOk: Boolean? = null
    @Volatile private var dispT = 0L
    @Volatile private var fallaTxt = ""
    @Volatile private var fallaT = 0L

    /** ¿Hay Google Play Services en este teléfono? (se recuerda 1 minuto: se pregunta al pintar la lista). */
    fun disponible(ctx: Context): Boolean {
        val ahora = System.currentTimeMillis()
        val c = dispOk
        if (c != null && ahora - dispT < 60000L) return c
        val ok = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(ctx.applicationContext) == ConnectionResult.SUCCESS
        } catch (e: Throwable) { false }
        dispOk = ok
        dispT = ahora
        return ok
    }

    /** Anota un fallo del SDK sin llenar el /log: el mismo texto solo se repite pasados 30 s. Nunca lleva enlaces ni IP. */
    private fun falla(e: Throwable) {
        val t = e.javaClass.simpleName + (e.message?.let { ": " + it.take(100) } ?: "")
        val ahora = System.currentTimeMillis()
        if (t == fallaTxt && ahora - fallaT < 30000L) return
        fallaTxt = t
        fallaT = ahora
        DebugLog.add("CAST: " + t)
    }

    /** Corre [bloque] en el hilo principal y espera hasta [ms]; si no llega a tiempo o falla, devuelve [defecto]. */
    private fun <T> enMain(ms: Long, defecto: T, bloque: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return try { bloque() } catch (e: Throwable) { falla(e); defecto }
        }
        val out = AtomicReference<T>(defecto)
        val l = CountDownLatch(1)
        main.post {
            try { out.set(bloque()) } catch (e: Throwable) { falla(e) }
            l.countDown()
        }
        try { l.await(ms, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { }
        return out.get()
    }

    private fun aviso(msg: String) {
        val mc = MediaServer.appContext() ?: return
        main.post {
            try { android.widget.Toast.makeText(mc, msg, android.widget.Toast.LENGTH_LONG).show() } catch (e: Exception) { }
        }
    }

    // Solo en el hilo principal.
    private fun castCtx(): CastContext? {
        val c = MediaServer.appContext() ?: return null
        return try {
            val cc = CastContext.getSharedInstance(c)
            iniciado = true
            cc
        } catch (e: Throwable) { falla(e); null }
    }

    private fun sesion(): CastSession? = if (!iniciado) null else castCtx()?.sessionManager?.currentCastSession

    private fun cliente(): RemoteMediaClient? {
        val s = sesion() ?: return null
        return if (s.isConnected) s.remoteMediaClient else null
    }

    private fun coincide(a: String?, b: String): Boolean = a != null && a.trim().equals(b.trim(), ignoreCase = true)

    private fun selector(): MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID))
        .build()

    // Solo en el hilo principal.
    private fun rutasCast(r: MediaRouter, sel: MediaRouteSelector): List<MediaRouter.RouteInfo> =
        r.routes.filter { !it.isDefault && it.matchesSelector(sel) }

    private fun sesionCon(nombre: String): Boolean = enMain(2000L, false) {
        val s = castCtx()?.sessionManager?.currentCastSession
        s != null && s.isConnected && coincide(s.castDevice?.friendlyName, nombre)
    }

    /** Deja abierta una sesión de Cast con la TV llamada [nombre] (el nombre amigable que anuncia, el mismo que muestra la lista). */
    private fun asegurarSesion(nombre: String): Boolean {
        val mc = MediaServer.appContext() ?: return false
        if (!disponible(mc)) {
            aviso("Este teléfono no tiene Google Play Services disponibles; sin ellos CASTV no puede enviar a un Chromecast.")
            return false
        }
        if (sesionCon(nombre)) return true
        val sel = selector()
        val cb = object : MediaRouter.Callback() { }
        val router = enMain<MediaRouter?>(3000L, null) {
            castCtx()
            val r = MediaRouter.getInstance(mc)
            r.addCallback(sel, cb, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            r
        } ?: return false
        try {
            var ruta: MediaRouter.RouteInfo? = null
            var vistos: List<String> = emptyList()
            val fin = System.currentTimeMillis() + 8000L
            while (ruta == null && System.currentTimeMillis() < fin) {
                val par = enMain<Pair<MediaRouter.RouteInfo?, List<String>>>(2000L, Pair(null, emptyList())) {
                    val l = rutasCast(router, sel)
                    Pair(l.firstOrNull { coincide(it.name, nombre) }, l.map { it.name })
                }
                ruta = par.first
                vistos = par.second
                if (ruta == null) {
                    try { Thread.sleep(500) } catch (e: InterruptedException) { return false }
                }
            }
            if (ruta == null) {
                DebugLog.add("CAST: Google Cast no vio la TV elegida (ve " + vistos.size + " Chromecast)")
                aviso(if (vistos.isEmpty()) "Google Cast no ve ningún Chromecast ahora mismo. Revisa que la TV esté encendida y en la misma Wi-Fi."
                      else "No encontré «" + nombre + "» entre los Chromecast que ve Google Cast (ve: " + vistos.joinToString(", ") + ").")
                return false
            }
            val elegida: MediaRouter.RouteInfo = ruta
            enMain(3000L, false) { router.selectRoute(elegida); true }
            val fin2 = System.currentTimeMillis() + 12000L
            while (System.currentTimeMillis() < fin2) {
                if (sesionCon(nombre)) {
                    DebugLog.add("CAST: sesión abierta con la TV elegida")
                    return true
                }
                try { Thread.sleep(400) } catch (e: InterruptedException) { return false }
            }
            DebugLog.add("CAST: la sesión no se abrió en 12 s")
            aviso("No se pudo abrir la sesión con el Chromecast. Prueba de nuevo; si sigue igual, apaga y enciende la TV.")
            return false
        } finally {
            enMain(3000L, false) { router.removeCallback(cb); true }
        }
    }

    /** Cierra la sesión de Cast (al elegir otra TV). Si Cast nunca se usó, no hace nada. */
    fun soltar() {
        if (!iniciado) return
        enMain(3000L, Unit) {
            castCtx()?.sessionManager?.endCurrentSession(true)
            Unit
        }
    }

    /** Manda [urlIn] al Chromecast. Los canales en vivo y la pantalla duplicada van como lista HLS (igual que al receptor del Roku). */
    fun enviar(nombre: String, urlIn: String, titulo: String, mimeIn: String, musica: Boolean, subVtt: String? = null, artUrl: String? = null): Boolean {
        var url = urlIn
        var mime = mimeIn
        var vivo = false
        if (url.contains("/mirror/")) {
            val hls = RokuEcp.espejoAHls(url)
            if (hls == null) {
                DebugLog.add("CAST: dirección de pantalla duplicada no válida")
                aviso("No se pudo preparar la pantalla para el Chromecast.")
                return false
            }
            url = hls
            vivo = true
        } else if (url.contains("/live/")) {
            val rel = RokuEcp.liveARelay(url)
            if (rel == null) {
                DebugLog.add("CAST: dirección de canal en vivo no válida")
                aviso("No se pudo preparar este canal para el Chromecast.")
                return false
            }
            url = rel
            vivo = true
        }
        val esLista = vivo || url.substringBefore('?').lowercase().endsWith(".m3u8")
        if (esLista) mime = "application/x-mpegURL"
        if (mime.isBlank()) mime = if (musica) "audio/mpeg" else "video/mp4"
        val foto = mime.startsWith("image/")
        val raro = mime.contains("matroska") || mime.contains("msvideo") || mime.contains("mp2t") || mime.contains("flv") || mime.contains("ms-wmv")
        if (raro) DebugLog.add("CAST: el formato ($mime) no siempre lo acepta el receptor de Google; se intenta igual")
        if (!asegurarSesion(nombre)) return false

        val tipoMeta = when {
            foto -> MediaMetadata.MEDIA_TYPE_PHOTO
            musica || mime.startsWith("audio/") -> MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
            else -> MediaMetadata.MEDIA_TYPE_MOVIE
        }
        val meta = MediaMetadata(tipoMeta)
        meta.putString(MediaMetadata.KEY_TITLE, titulo)
        if (artUrl != null && tipoMeta == MediaMetadata.MEDIA_TYPE_MUSIC_TRACK) {   // [TV-UNIVERSAL-2c] carátula de la canción
            meta.addImage(WebImage(android.net.Uri.parse(artUrl)))
            DebugLog.add("CAST: se anuncia la carátula junto a la canción")
        }
        val flujo = if (foto) MediaInfo.STREAM_TYPE_NONE else if (vivo) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED
        // [TV-UNIVERSAL-2b] el subtítulo va como pista de texto WebVTT (el receptor de Google no lee SRT); solo en video con archivo, no en directos
        val conSub = subVtt != null && !foto && !vivo && !musica && !mime.startsWith("audio/")
        val ib = MediaInfo.Builder(url)
            .setStreamType(flujo)
            .setContentType(mime)
            .setMetadata(meta)
        if (conSub) {
            val pista = MediaTrack.Builder(1L, MediaTrack.TYPE_TEXT)
                .setContentId(subVtt)
                .setContentType("text/vtt")
                .setSubtype(MediaTrack.SUBTYPE_SUBTITLES)
                .setName("Subtítulos")
                .setLanguage("es")
                .build()
            ib.setMediaTracks(listOf(pista))
            DebugLog.add("CAST: se anuncia el subtítulo junto al video")
        }
        val info = ib.build()
        val rb = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true)
        if (conSub) rb.setActiveTrackIds(longArrayOf(1L))
        val req = rb.build()

        val res = AtomicReference<String>("")
        val espera = CountDownLatch(1)
        val pedido = enMain(4000L, false) {
            val c = cliente()
            if (c == null) {
                res.set("sin-cliente")
                espera.countDown()
                false
            } else {
                c.load(req).setResultCallback(ResultCallback<RemoteMediaClient.MediaChannelResult> { r ->
                    res.set(if (r.status.isSuccess) "ok" else "codigo " + r.status.statusCode)
                    espera.countDown()
                })
                true
            }
        }
        if (pedido) {
            try { espera.await(20, TimeUnit.SECONDS) } catch (e: InterruptedException) { return false }
        }
        val r = res.get()
        val tipoTxt = if (foto) "foto" else if (musica) "audio" else if (vivo) "vivo" else "video"
        DebugLog.add("CAST: envío tipo=$tipoTxt formato=${mime.substringAfter('/')} -> " + (if (r.isEmpty()) "sin respuesta en 20 s" else r))
        if (r == "ok") return true
        aviso(when {
            r == "sin-cliente" -> "El Chromecast no abrió su receptor. Prueba de nuevo."
            r.isEmpty() -> "El Chromecast no respondió. Revisa que siga encendido y en la misma Wi-Fi."
            else -> "El Chromecast no pudo reproducir esto (" + r + "). Puede que no acepte ese formato; prueba con un MP4 H.264."
        })
        return false
    }

    // ------------------------------------------------------------------ controles de la sesión

    fun estado(): String = enMain(3000L, "UNKNOWN") {
        when (cliente()?.mediaStatus?.playerState) {
            MediaStatus.PLAYER_STATE_PLAYING, MediaStatus.PLAYER_STATE_BUFFERING, MediaStatus.PLAYER_STATE_LOADING -> "PLAYING"
            MediaStatus.PLAYER_STATE_PAUSED -> "PAUSED"
            MediaStatus.PLAYER_STATE_IDLE -> "STOPPED"
            else -> "UNKNOWN"
        }
    }

    /** (posición, duración) en segundos; la duración es 0 en un directo. */
    fun posicion(): Pair<Int, Int>? = enMain<Pair<Int, Int>?>(3000L, null) {
        val c = cliente()
        if (c == null) null else {
            val d = c.streamDuration
            Pair((c.approximateStreamPosition / 1000L).toInt(), if (d > 0L) (d / 1000L).toInt() else 0)
        }
    }

    fun pausar(): Boolean = enMain(3000L, false) { val c = cliente(); if (c == null) false else { c.pause(); true } }

    fun seguir(): Boolean = enMain(3000L, false) { val c = cliente(); if (c == null) false else { c.play(); true } }

    fun detener(): Boolean = enMain(3000L, false) { val c = cliente(); if (c == null) false else { c.stop(); true } }

    fun saltar(segundos: Int): Boolean = enMain(3000L, false) {
        val c = cliente()
        if (c == null) false else {
            c.seek(MediaSeekOptions.Builder().setPosition(segundos * 1000L).build())
            true
        }
    }

    /** Volumen de la TV de 0 a 100, o null si no hay sesión. */
    fun volumen(): Int? = enMain<Int?>(3000L, null) {
        val s = sesion()
        if (s == null || !s.isConnected) null else (s.volume * 100.0).toInt().coerceIn(0, 100)
    }

    fun setVolumen(v: Int): Boolean = enMain(3000L, false) {
        val s = sesion()
        if (s == null || !s.isConnected) false else { s.setVolume(v.coerceIn(0, 100) / 100.0); true }
    }

    fun silenciar(mute: Boolean): Boolean = enMain(3000L, false) {
        val s = sesion()
        if (s == null || !s.isConnected) false else { s.setMute(mute); true }
    }

    /** Para «Probar esta TV»: ¿Google Cast ve esta TV por su nombre? Espera hasta 6 s a que termine el descubrimiento. */
    fun diagnostico(nombre: String): String {
        val mc = MediaServer.appContext() ?: return "no se pudo comprobar"
        if (!disponible(mc)) return "no (sin Google Play Services)"
        val sel = selector()
        val cb = object : MediaRouter.Callback() { }
        val router = enMain<MediaRouter?>(3000L, null) {
            castCtx()
            val r = MediaRouter.getInstance(mc)
            r.addCallback(sel, cb, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN)
            r
        } ?: return "no se pudo comprobar"
        try {
            var vistos = 0
            val fin = System.currentTimeMillis() + 6000L
            while (System.currentTimeMillis() < fin) {
                val par = enMain(2000L, Pair(false, 0)) {
                    val l = rutasCast(router, sel)
                    Pair(l.any { coincide(it.name, nombre) }, l.size)
                }
                vistos = par.second
                if (par.first) return "sí, la ve por su nombre"
                try { Thread.sleep(500) } catch (e: InterruptedException) { return "no se pudo comprobar" }
            }
            return "no la ve por su nombre (ve " + vistos + " Chromecast)"
        } finally {
            enMain(3000L, false) { router.removeCallback(cb); true }
        }
    }
}
