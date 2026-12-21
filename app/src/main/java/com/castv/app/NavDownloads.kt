package com.castv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * [NAV-3] Descargas del navegador, con avance, pausa y reanudación (pide el resto del archivo con «Range»).
 * Se baja a una carpeta privada de la app (carpeta `nav_dl`, archivos .part) y, al terminar, pasa a Descargas/CASTV (Android 10+: MediaStore,
 * sin permisos; Android 9 o menos: carpeta propia de la app). Sigue con la pantalla apagada o fuera del navegador gracias a
 * [NavDownloadService] (aviso con Pausar, Reanudar y Cancelar). Solo http y https. Las cookies de la página se mandan solo
 * al sitio al que pertenecen. [PROGRAMADAS-42] La cola de la noche sí se guarda (ver [Programadas]). La dirección y el nombre del archivo no se escriben en el /log.
 * LÍMITES: la lista vive en memoria (si Android cierra la app, lo bajado a medias se borra al cabo de 3 días); no baja
 * enlaces `blob:` ni `data:` (los crea la propia página).
 */
object NavDownloads {
    const val CANAL = "castv_navdl"
    const val ID_RESUMEN = 7130
    private const val ID_BASE = 7200
    const val MAX_ACTIVAS = 4

    const val ST_BAJANDO = 0
    const val ST_PAUSADA = 1
    const val ST_LISTA = 2
    const val ST_ERROR = 3
    const val ST_CANCELADA = 4
    const val ST_PROGRAMADA = 5   // [PROGRAMADAS-42]

    class Item(val id: Int, val url: String, val referer: String, val agent: String, val name: String, val mime: String, val part: File) {
        @Volatile var state = ST_BAJANDO
        @Volatile var done = 0L
        @Volatile var total = -1L
        @Volatile var speed = 0L
        @Volatile var msg = ""
        @Volatile var uri: Uri? = null
        @Volatile var gen = 0
        @Volatile var conn: HttpURLConnection? = null
        @Volatile var origin = ""   // [DESCARGA-30] Origin que mandó el navegador (solo al mismo sitio)
        @Volatile var noche = false   // [PROGRAMADAS-42]
        @Volatile var privada = false // de pestaña privada: no puede pasar a la cola guardada
        @Volatile var limite = 0L     // bytes por segundo; 0 = sin límite
        @Volatile var fallos = 0
        @Volatile var corte = 0L      // hora (elapsedRealtime) en que acaba el tramo de la noche
    }

    private val items = CopyOnWriteArrayList<Item>()
    private val nextId = AtomicInteger(1)

    fun all(): List<Item> = items.toList()

    fun activas(): Int = items.count { it.state == ST_BAJANDO && !it.noche }   // las de la noche no usan el servicio

    private var restaurado = false

    /** [PROGRAMADAS-42] Devuelve a la lista la cola de la noche guardada (una vez por arranque). */
    @Synchronized
    fun restaurar(ctx: Context) {
        if (restaurado) return
        restaurado = true
        for (it in Programadas.leer(ctx.applicationContext)) {
            items.add(it)
            if (it.id >= nextId.get()) nextId.set(it.id + 1)
        }
    }

    private fun find(id: Int): Item? = items.firstOrNull { it.id == id }

    // ------------------------------------------------------------------ Nombres y tamaños

    fun limpiarNombre(raw: String?): String {
        var n = (raw ?: "").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.')
        if (n.length > 120) {
            val dot = n.lastIndexOf('.')
            n = if (dot > 0 && n.length - dot <= 10) n.substring(0, 120 - (n.length - dot)) + n.substring(dot) else n.take(120)
        }
        return n.ifEmpty { "descarga" }
    }

    fun tamano(b: Long): String {
        if (b < 1024) return "$b B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.getDefault(), "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.getDefault(), "%.1f MB", mb)
        return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
    }

    private fun mimeDe(it: Item): String {
        val m = it.mime.substringBefore(';').trim().lowercase()
        if (m.isNotEmpty() && m != "application/octet-stream") return m
        val ext = it.name.substringAfterLast('.', "").lowercase()
        return (if (ext.isNotEmpty()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null) ?: "application/octet-stream"
    }

    // ------------------------------------------------------------------ Empezar, pausar, reanudar, cancelar

    private fun carpeta(ctx: Context): File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "nav_dl").apply { mkdirs() }

    private fun limpiarViejas(ctx: Context) {
        try {
            val ahora = System.currentTimeMillis()
            for (f in carpeta(ctx).listFiles() ?: emptyArray()) {
                if (ahora - f.lastModified() > 3L * 24 * 60 * 60 * 1000 && items.none { it.part == f }) f.delete()
            }
        } catch (e: Exception) { DebugLog.err("NAVDL limpiar", e) }
    }

    /** Pone a bajar [url]. Devuelve null si empezó, o el motivo por el que no. */
    fun encolar(ctx: Context, url: String, referer: String, agent: String, name: String, mime: String, size: Long, origin: String = "",
                noche: Boolean = false, limite: Long = 0L, privada: Boolean = false): String? {
        val app = ctx.applicationContext
        restaurar(app)
        if (!NavStore.isWeb(url)) return "Solo se pueden bajar direcciones http y https"
        if (items.any { it.url == url && (it.state == ST_BAJANDO || it.state == ST_PAUSADA || it.state == ST_PROGRAMADA) }) return "Ese archivo ya se está bajando"
        if (noche && items.count { it.noche && it.state != ST_LISTA } >= Programadas.MAX_COLA) return "La cola de la noche está llena (${Programadas.MAX_COLA})"
        if (!noche && activas() >= MAX_ACTIVAS) return "Ya hay $MAX_ACTIVAS descargas en curso: espera a que termine alguna"
        val dir = carpeta(app)
        val libre = dir.usableSpace   // [ESPACIO-1] el aviso dice cuánto pide y cuánto queda
        if (size > 0 && libre < size + 50L * 1024 * 1024) return "No hay espacio suficiente: pide " + Espacio.texto(size) + " y quedan " + Espacio.texto(libre) + " libres"
        if (size <= 0 && libre < 100L * 1024 * 1024) return "Queda poco espacio libre (" + Espacio.texto(libre) + ") y no se sabe cuánto pesa el archivo: libera espacio y vuelve a intentar"
        limpiarViejas(app)
        val id = nextId.getAndIncrement()
        val it = Item(id, url, referer, agent, name, mime, File(dir, id.toString() + "_" + System.currentTimeMillis() + ".part"))
        if (size > 0) it.total = size
        it.origin = origin   // [DESCARGA-30]
        it.privada = privada
        items.add(it)
        if (noche) {
            it.noche = true
            it.limite = limite
            it.state = ST_PROGRAMADA
            Programadas.guardar(app)
            Programadas.programar(app)
            return null
        }
        asegurarServicio(app)
        empezarHilo(app, it)
        return null
    }

    fun pausar(ctx: Context, id: Int) {
        val it = find(id) ?: return
        synchronized(it) { if (it.state != ST_BAJANDO) return; it.state = ST_PAUSADA; it.speed = 0 }
        cerrarConexion(it)
        notificar(ctx.applicationContext, it)
        revisarServicio(ctx.applicationContext)
    }

    fun reanudar(ctx: Context, id: Int) {
        val it = find(id) ?: return
        synchronized(it) {
            if (it.state != ST_PAUSADA && it.state != ST_ERROR && it.state != ST_PROGRAMADA) return
        }
        val deNoche = it.noche   // «Bajar ya» o «Reintentar» la saca de la cola de la noche
        it.noche = false
        it.limite = 0L
        it.corte = 0L
        asegurarServicio(ctx.applicationContext)
        empezarHilo(ctx.applicationContext, it)
        if (deNoche) { Programadas.guardar(ctx.applicationContext); Programadas.programar(ctx.applicationContext) }
    }

    /** [PROGRAMADAS-42] Pasa a la noche una descarga en curso o en pausa; lo ya bajado se conserva. */
    fun aLaNoche(ctx: Context, id: Int, limite: Long) {
        val it = find(id) ?: return
        synchronized(it) {
            if (it.privada || (it.state != ST_BAJANDO && it.state != ST_PAUSADA)) return
            it.gen++
            it.noche = true
            it.limite = limite
            it.fallos = 0
            it.state = ST_PROGRAMADA
            it.speed = 0
        }
        cerrarConexion(it)
        notificar(ctx.applicationContext, it)
        Programadas.guardar(ctx.applicationContext)
        Programadas.programar(ctx.applicationContext)
        revisarServicio(ctx.applicationContext)
    }

    /** Baja en este mismo hilo (el del trabajo de la noche) hasta terminar, fallar o llegar a [corte]. */
    fun bajarDeNoche(ctx: Context, it: Item, corte: Long) {
        var mia = 0
        synchronized(it) {
            if (!it.noche || it.state != ST_PROGRAMADA) return
            it.gen++
            mia = it.gen
            it.state = ST_BAJANDO
            it.msg = ""
            it.speed = 0
            it.done = it.part.length()
            it.corte = corte
        }
        notificar(ctx, it)
        descargar(ctx, it, mia)
        Programadas.guardar(ctx)
    }

    /** El sistema paró el trabajo: lo que bajaba vuelve a la cola sin contar como fallo. */
    fun cortarNoche(ctx: Context) {
        for (it in items) {
            synchronized(it) {
                if (!it.noche || it.state != ST_BAJANDO) return@synchronized
                it.gen++
                it.state = ST_PROGRAMADA
                it.speed = 0
                cerrarConexion(it)
                notificar(ctx, it)
            }
        }
    }

    /** Cancela lo que baja o está en pausa y borra lo bajado a medias. */
    fun cancelar(ctx: Context, id: Int) {
        val it = find(id) ?: return
        synchronized(it) { it.state = ST_CANCELADA; it.gen++ }
        cerrarConexion(it)
        try { it.part.delete() } catch (e: Exception) { }
        items.remove(it)
        quitarAviso(ctx.applicationContext, it)
        if (it.noche) { Programadas.guardar(ctx.applicationContext); Programadas.programar(ctx.applicationContext) }
        revisarServicio(ctx.applicationContext)
    }

    /** Quita de la lista una descarga ya terminada (el archivo en Descargas no se toca). */
    fun quitar(ctx: Context, id: Int) {
        val it = find(id) ?: return
        if (it.state == ST_BAJANDO || it.state == ST_PAUSADA) { cancelar(ctx, id); return }
        if (it.state == ST_ERROR || it.state == ST_PROGRAMADA) { cancelar(ctx, id); return }
        items.remove(it)
        quitarAviso(ctx.applicationContext, it)
    }

    /** Las acciones de los botones del aviso llegan por [NavDownloadService]. */
    fun accion(ctx: Context, id: Int, op: String) {
        restaurar(ctx)   // [PROGRAMADAS-42]
        when (op) {
            "pause" -> pausar(ctx, id)
            "resume" -> reanudar(ctx, id)
            "cancel" -> cancelar(ctx, id)
        }
    }

    private fun cerrarConexion(it: Item) {
        val c = it.conn ?: return
        Thread { try { c.disconnect() } catch (e: Exception) { } }.start()   // soltar una lectura bloqueada (no se puede en el hilo principal)
    }

    private fun asegurarServicio(ctx: Context) {
        try { ContextCompat.startForegroundService(ctx, Intent(ctx, NavDownloadService::class.java)) }
        catch (e: Exception) { DebugLog.err("NAVDL servicio", e) }
    }

    /** Si ya no queda nada bajando, avisa al servicio para que se cierre (siempre pasa a primer plano antes, como exige Android). */
    private fun revisarServicio(ctx: Context) {
        if (activas() > 0) return
        try { ContextCompat.startForegroundService(ctx, Intent(ctx, NavDownloadService::class.java).putExtra("op", "check")) }
        catch (e: Exception) { }
    }

    private fun empezarHilo(ctx: Context, it: Item) {
        var mia = 0
        synchronized(it) {
            it.gen++
            mia = it.gen
            it.state = ST_BAJANDO
            it.msg = ""
            it.speed = 0
            it.done = it.part.length()
        }
        notificar(ctx, it)
        val th = Thread { descargar(ctx, it, mia) }
        th.name = "navdl-" + it.id
        th.isDaemon = true
        th.start()
    }

    // ------------------------------------------------------------------ El trabajo

    private fun abrir(u: String, it: Item, have: Long): HttpURLConnection {
        val c = URL(u).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false   // se siguen a mano: así las cookies van solo al sitio de cada salto
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", if (it.agent.isNotEmpty()) it.agent else "Mozilla/5.0")
        c.setRequestProperty("Accept-Encoding", "identity")
        if (NavStore.isWeb(it.referer)) c.setRequestProperty("Referer", it.referer)
        if (it.origin.isNotEmpty() && NavHeaders.site(u) == NavHeaders.site(it.url)) c.setRequestProperty("Origin", it.origin)   // [DESCARGA-30]
        val ck = try { CookieManager.getInstance().getCookie(u) } catch (e: Exception) { null }
        if (!ck.isNullOrEmpty()) c.setRequestProperty("Cookie", ck)
        if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
        return c
    }

    private fun descargar(ctx: Context, it: Item, mia: Int) {
        var conn: HttpURLConnection? = null
        try {
            val have = it.part.length()
            var target = it.url
            var code = 0
            var saltos = 0
            while (true) {
                conn = abrir(target, it, have)
                it.conn = conn
                code = conn.responseCode
                if (code in 300..399 && saltos < 6) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) throw IOException("La página mandó a ninguna parte")
                    target = URL(URL(target), loc).toString()
                    if (!NavStore.isWeb(target)) throw IOException("El sitio mandó a una dirección no permitida")
                    saltos++
                    continue
                }
                break
            }
            val c = conn ?: throw IOException("Sin conexión")
            if (code == 416 && have > 0) {   // ya estaba completo
                synchronized(it) { if (it.gen != mia || it.state != ST_BAJANDO) return }
                guardar(ctx, it)
                return
            }
            if (code !in 200..299) throw IOException("El sitio respondió $code")
            val sigue = code == 206 && have > 0
            val len = c.contentLengthLong
            val reinicia = have > 0 && !sigue
            if (it.noche && reinicia) {   // el sitio no deja continuar: que no reinicie sin fin
                it.fallos++
                if (it.fallos >= 5) throw IOException("El sitio no permite continuar la descarga")
            }
            synchronized(it) {
                if (it.gen != mia || it.state != ST_BAJANDO) return
                it.done = if (sigue) have else 0L
                if (len >= 0) it.total = it.done + len
            }
            var lastT = SystemClock.elapsedRealtime()
            var lastB = it.done
            val t0 = lastT
            val b0 = it.done
            var cortada = false
            FileOutputStream(it.part, sigue).use { out ->
                c.inputStream.use { ins ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        synchronized(it) {
                            if (it.gen != mia || it.state != ST_BAJANDO) return   // pausada, cancelada o superada por otro hilo
                            out.write(buf, 0, n)
                            it.done += n
                        }
                        if (it.noche) {
                            val pausa = NocheReglas.espera(it.done - b0, SystemClock.elapsedRealtime() - t0, it.limite)
                            if (pausa > 0) Thread.sleep(pausa)
                            if (SystemClock.elapsedRealtime() >= it.corte) { cortada = true; break }
                        }
                        val ahora = SystemClock.elapsedRealtime()
                        if (ahora - lastT >= 1000) {
                            it.speed = (it.done - lastB) * 1000 / (ahora - lastT)
                            lastT = ahora
                            lastB = it.done
                            notificar(ctx, it)
                        }
                    }
                }
            }
            if (cortada && (it.total <= 0 || it.done < it.total)) {   // fin del tramo: sigue en el próximo
                synchronized(it) {
                    if (it.gen == mia && it.state == ST_BAJANDO) {
                        it.state = ST_PROGRAMADA
                        it.speed = 0
                        if (!reinicia) it.fallos = 0
                    }
                }
                return
            }
            if (it.total > 0 && it.done < it.total) throw IOException("La descarga se cortó antes de terminar")
            synchronized(it) { if (it.gen != mia || it.state != ST_BAJANDO) return }
            guardar(ctx, it)
        } catch (e: Exception) {
            synchronized(it) {
                if (it.gen == mia && it.state == ST_BAJANDO) {
                    it.state = ST_ERROR
                    it.speed = 0
                    it.msg = when (e) {
                        is UnknownHostException -> "No se encontró el sitio (¿hay conexión?)"
                        is SocketTimeoutException -> "El sitio tardó demasiado en responder"
                        else -> e.message ?: e.javaClass.simpleName
                    }
                    DebugLog.add("NAV-DESCARGA: error (" + e.javaClass.simpleName + ")")
                    if (it.noche && it.fallos < 4) {   // de noche se reintenta solo, hasta 5 veces
                        it.fallos++
                        it.state = ST_PROGRAMADA
                    }
                }
            }
        } finally {
            try { conn?.disconnect() } catch (e: Exception) { }
            if (it.gen == mia) {
                notificar(ctx, it)
                if (!it.noche) revisarServicio(ctx)
            }
        }
    }

    /** Pasa el archivo terminado a Descargas/CASTV. */
    private fun guardar(ctx: Context, it: Item) {
        val src = it.part
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues()
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, it.name)
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mimeDe(it))
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, CastvFolders.rel(CastvFolders.NAVEGADOR))   // [CARPETAS-1]
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1)
            val r = ctx.contentResolver
            val uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IOException("No se pudo crear el archivo en Descargas")
            try {
                val o = r.openOutputStream(uri) ?: throw IOException("No se pudo escribir en Descargas")
                o.use { out -> src.inputStream().use { ins -> ins.copyTo(out, 64 * 1024) } }
                val ok = ContentValues()
                ok.put(MediaStore.MediaColumns.IS_PENDING, 0)
                r.update(uri, ok, null, null)
            } catch (e: Exception) {
                try { r.delete(uri, null, null) } catch (x: Exception) { }
                throw e
            }
            it.uri = uri
            it.msg = "Descargas/CASTV/" + CastvFolders.NAVEGADOR
        } else {
            val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
            dir.mkdirs()
            var dest = File(dir, it.name)
            var k = 1
            while (dest.exists() && k < 1000) {
                val dot = it.name.lastIndexOf('.')
                dest = File(dir, if (dot > 0) it.name.substring(0, dot) + " (" + k + ")" + it.name.substring(dot) else it.name + " (" + k + ")")
                k++
            }
            if (!src.renameTo(dest)) src.copyTo(dest, true)
            it.msg = "Android/data/" + ctx.packageName + "/files/Download"
        }
        try { src.delete() } catch (e: Exception) { }
        synchronized(it) { it.state = ST_LISTA; it.speed = 0 }
    }

    // ------------------------------------------------------------------ Avisos

    private fun canal(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CANAL) == null) {
                nm.createNotificationChannel(NotificationChannel(CANAL, "Descargas del navegador", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    private fun idAviso(it: Item): Int = ID_BASE + (it.id % 700)

    private fun quitarAviso(ctx: Context, it: Item) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(idAviso(it)) } catch (e: Exception) { }
    }

    private fun accionPI(ctx: Context, it: Item, op: String, k: Int): PendingIntent {
        val i = Intent(ctx, NavDownloadService::class.java).putExtra("op", op).putExtra("id", it.id)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val req = it.id * 8 + k
        return if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(ctx, req, i, flags)
        else PendingIntent.getService(ctx, req, i, flags)
    }

    fun avance(it: Item): String {
        val tot = if (it.total > 0) tamano(it.total) else "?"
        return tamano(it.done) + " de " + tot
    }

    fun notificar(ctx: Context, it: Item) {
        try {
            canal(ctx)
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (it.state == ST_CANCELADA) { nm.cancel(idAviso(it)); return }
            val b = NotificationCompat.Builder(ctx, CANAL).setContentTitle(it.name)
            when (it.state) {
                ST_BAJANDO -> {
                    val pct = if (it.total > 0) (it.done * 100 / it.total).toInt() else -1
                    b.setSmallIcon(android.R.drawable.stat_sys_download)
                        .setContentText(avance(it) + if (it.speed > 0) " · " + tamano(it.speed) + "/s" else "")
                        .setOngoing(true).setOnlyAlertOnce(true)
                        .setProgress(100, pct.coerceIn(0, 100), pct < 0)
                        .apply { if (!it.noche) addAction(0, "Pausar", accionPI(ctx, it, "pause", 0)) }
                        .addAction(0, "Cancelar", accionPI(ctx, it, "cancel", 2))
                }
                ST_PAUSADA -> {
                    val pct = if (it.total > 0) (it.done * 100 / it.total).toInt() else 0
                    b.setSmallIcon(android.R.drawable.ic_media_pause)
                        .setContentText("En pausa · " + avance(it))
                        .setOnlyAlertOnce(true)
                        .setProgress(100, pct.coerceIn(0, 100), false)
                        .addAction(0, "Reanudar", accionPI(ctx, it, "resume", 1))
                        .addAction(0, "Cancelar", accionPI(ctx, it, "cancel", 2))
                }
                ST_PROGRAMADA -> {
                    b.setSmallIcon(android.R.drawable.ic_menu_recent_history)
                        .setContentText("Para esta noche · " + avance(it))
                        .setOnlyAlertOnce(true)
                        .addAction(0, "Bajar ya", accionPI(ctx, it, "resume", 1))
                        .addAction(0, "Cancelar", accionPI(ctx, it, "cancel", 2))
                }
                ST_ERROR -> {
                    b.setSmallIcon(android.R.drawable.stat_notify_error)
                        .setContentText(it.msg)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(it.msg))
                        .addAction(0, "Reintentar", accionPI(ctx, it, "resume", 1))
                        .addAction(0, "Cancelar", accionPI(ctx, it, "cancel", 2))
                }
                else -> {
                    b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentText("Descarga completa · " + it.msg)
                        .setAutoCancel(true)
                    val u = it.uri
                    if (u != null) {
                        val ver = Intent(Intent.ACTION_VIEW).setDataAndType(u, mimeDe(it))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        b.setContentIntent(PendingIntent.getActivity(ctx, it.id * 8 + 3, ver, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    }
                }
            }
            nm.notify(idAviso(it), b.build())
        } catch (e: Exception) { }
    }

    /** El aviso fijo del servicio mientras algo se baja. */
    fun resumen(ctx: Context): Notification {
        canal(ctx)
        val n = activas()
        return NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("CASTV · Descargas del navegador")
            .setContentText(if (n == 1) "Bajando 1 archivo" else "Bajando $n archivos")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}
