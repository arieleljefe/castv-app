package com.castv.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * [PUENTE-1] Grabación de cámaras en el teléfono (NVR sencillo). Hasta 3 cámaras a la vez, cada una en trozos de 10 min
 * (.ts, sin recodificar y sin audio) en la carpeta propia de la app. Por defecto el subflujo. Cuida el espacio (tope que borra
 * lo más viejo y pausa con menos de 1 GB libre) y la batería y el calor (pausa sola y vuelve sola). Si una cámara deja de
 * mandar datos la reconecta. Entre un trozo y el siguiente hay un hueco de unos segundos (se cierra y se vuelve a abrir).
 */
class GrabacionService : Service() {
    private class Gr(val cam: Cameras.Cam, val ligera: Boolean, val desde: Int = 0, val hasta: Int = 0) {
        var fuera = false   // [GRABAR-HORARIO-1] ahora mismo está fuera de su franja: no graba y espera
        var player: MediaPlayer? = null
        var archivo: File? = null
        var turno = 0
        var ultimoTam = -1L
        var quietos = 0
        var abierto = false
    }

    private val ui = Handler(Looper.getMainLooper())
    private val activas = LinkedHashMap<String, Gr>()
    private var vlc: LibVLC? = null
    private var wake: PowerManager.WakeLock? = null
    private var topeGb = 20
    private var pausa: String? = null
    private var estado = ""
    private var corriendo = false

    private val tick = object : Runnable {
        override fun run() {
            if (!corriendo) return
            try { vigilar() } catch (e: Throwable) { DebugLog.add("GRABAR vigilar: " + e.javaClass.simpleName) }
            ui.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (intent.action == ACTION_STOP_CAM) {
            quitar(intent.getStringExtra("cam_id"))
            if (activas.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        try {
            crearCanal()
            val n = fija("Preparando…")
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID_FIJA, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID_FIJA, n)
        } catch (e: Exception) { DebugLog.err("GRABAR inicio", e); stopSelf(); return START_NOT_STICKY }
        val c = Cameras.find(this, intent.getStringExtra("cam_id"))
        val raiz = Grabaciones.raiz(this)
        if (c == null || raiz == null || !(raiz.isDirectory || raiz.mkdirs())) {
            if (raiz == null) DebugLog.add("GRABAR: no hay carpeta donde guardar")
            if (activas.isEmpty()) stopSelf()
            return START_NOT_STICKY
        }
        topeGb = intent.getIntExtra("tope_gb", 20).coerceIn(1, 500)
        if (activas.containsKey(c.id)) quitar(c.id)
        else if (activas.size >= MAX) { DebugLog.add("GRABAR: ya hay $MAX cámaras"); return START_NOT_STICKY }
        val g = Gr(c, intent.getBooleanExtra("ligera", true), intent.getIntExtra("desde", 0).coerceIn(0, 1439), intent.getIntExtra("hasta", 0).coerceIn(0, 1439))
        g.fuera = !dentro(g)   // [GRABAR-HORARIO-1]
        activas[c.id] = g
        ids.add(c.id)
        if (!corriendo) {
            corriendo = true
            ui.postDelayed(tick, TICK_MS)
        }
        candado()
        DebugLog.add("GRABAR: empieza (" + activas.size + (if (activas.size == 1) " cámara)" else " cámaras)"))
        quitarViejos()
        if (pausa == null && !g.fuera) abrirCam(g)
        poner()
        return START_NOT_STICKY
    }

    /** [GRABAR-HORARIO-1] ¿Ahora está dentro de su franja? Sin franja (0 y 0) siempre. Es la misma regla que «Vigilar movimiento». */
    private fun dentro(g: Gr): Boolean {
        if (g.desde == 0 && g.hasta == 0) return true
        val r = Calendar.getInstance()
        return AlertaReglas.enHorario(r.get(Calendar.HOUR_OF_DAY) * 60 + r.get(Calendar.MINUTE), g.desde, g.hasta)
    }

    /** Un candado de CPU de 3 min que se renueva en cada vuelta: si el servicio muere, se suelta solo. */
    private fun candado() {
        try {
            val w = wake ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "castv:grabar").also { it.setReferenceCounted(false); wake = it }
            w.acquire(3 * 60_000L)
        } catch (e: Exception) { DebugLog.err("GRABAR candado", e) }
    }

    private fun quitarViejos() {
        val app = applicationContext
        val tope = topeGb * 1_000_000_000L
        val usados = enUso.toSet()
        Thread { try { Grabaciones.aplicarTope(app, tope, usados) } catch (e: Throwable) { DebugLog.add("GRABAR tope: " + e.javaClass.simpleName) } }.start()
    }

    private fun vigilar() {
        candado()
        var motivo: String? = null
        val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (b != null) {
            val scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val nivel = b.getIntExtra(BatteryManager.EXTRA_LEVEL, scale) * 100 / scale
            val cargando = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val grados = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
            val severo = Build.VERSION.SDK_INT >= 29 &&
                (getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
            motivo = GrabReglas.motivoPausa(nivel, cargando, grados, severo, pausa != null)
        }
        if (motivo == null) {
            val libre = libre()
            if (libre >= 0 && GrabReglas.faltaEspacio(libre, pausa != null)) motivo = "poco espacio"
        }
        if (motivo != null && pausa == null) { pausar(motivo); return }
        if (motivo == null && pausa != null) { reanudar(); return }
        if (motivo != null) {
            if (motivo != pausa) { pausa = motivo; poner() }
            return
        }
        for (g in activas.values.toList()) {
            when (GrabReglas.accionHorario(dentro(g), g.fuera)) {   // [GRABAR-HORARIO-1] cada 15 s: sale o entra de su franja
                1 -> { g.fuera = true; cerrarTrozo(g); DebugLog.add("GRABAR: fuera de horario, espera"); poner(); continue }
                2 -> { g.fuera = false; DebugLog.add("GRABAR: entra en su horario"); abrirCam(g); poner(); continue }
            }
            if (g.fuera) continue
            val f = g.archivo
            if (!g.abierto || f == null) continue
            val t = f.length()
            if (t > g.ultimoTam) { g.ultimoTam = t; g.quietos = 0 } else g.quietos++
            if (g.quietos >= 4) {
                DebugLog.add("GRABAR: sin datos, se reconecta")
                cerrarTrozo(g)
                abrirCam(g)
            }
        }
    }

    private fun libre(): Long = try {
        val r = Grabaciones.raiz(this)
        if (r == null) -1L else StatFs(r.path).availableBytes
    } catch (e: Throwable) { -1L }

    private fun pausar(motivo: String) {
        pausa = motivo
        DebugLog.add("GRABAR: pausa ($motivo)")
        for (g in activas.values.toList()) cerrarTrozo(g)
        poner()
    }

    private fun reanudar() {
        pausa = null
        DebugLog.add("GRABAR: sigue tras la pausa")
        for (g in activas.values.toList()) { g.fuera = !dentro(g); if (!g.fuera) abrirCam(g) }   // [GRABAR-HORARIO-1] solo las que están en su franja
        poner()
    }

    private fun quitar(id: String?) {
        if (id == null) return
        val g = activas.remove(id) ?: return
        ids.remove(id)
        cerrarTrozo(g)
        poner()
    }

    /** Busca por dónde llegar a la cámara (en un hilo) y empieza un trozo nuevo. */
    private fun abrirCam(g: Gr) {
        val mi = ++g.turno
        g.abierto = false
        val c = g.cam
        val app = applicationContext
        Thread {
            val usar = if (Cameras.hasSub(c)) CamRemoto.conCalidad(c, g.ligera) else c
            val ruta = try { CamRemoto.ruta(app, usar, 1500).route } catch (e: Throwable) { Cameras.resolve(usar) }
            ui.post { if (g.turno == mi && activas[c.id] === g && pausa == null) empezar(g, usar, ruta) }
        }.start()
    }

    private fun empezar(g: Gr, c: Cameras.Cam, r: Cameras.Route) {
        try {
            val dir = Grabaciones.dirDe(this, c.id) ?: throw IllegalStateException("sin carpeta")
            dir.mkdirs()
            val lib = vlc ?: LibVLC(applicationContext, arrayListOf("--rtsp-tcp")).also { vlc = it }
            val f = File(dir, SimpleDateFormat("yyyy-MM-dd_HH.mm.ss", Locale.US).format(Date()) + ".ts")
            val p = MediaPlayer(lib)
            g.player = p
            val m = Media(lib, Uri.parse(Cameras.urlFor(c, r)))
            m.addOption(":sout=#std{access=file,mux=ts,dst=" + f.absolutePath + "}")
            m.addOption(":no-audio")
            m.addOption(":network-caching=1000")
            if (c.user.isNotEmpty()) {
                m.addOption(":rtsp-user=" + c.user)
                m.addOption(":rtsp-pwd=" + CamVault.open(c.pass))
            }
            p.media = m
            m.release()
            p.play()
            g.archivo = f
            g.ultimoTam = -1L
            g.quietos = 0
            g.abierto = true
            enUso.add(f.absolutePath)
            val mi = g.turno
            ui.postDelayed({ if (g.turno == mi && activas[c.id] === g && pausa == null) rotar(g) }, TROZO_MS)
        } catch (e: Throwable) {
            DebugLog.add("GRABAR abrir: " + DebugLog.redact(e.javaClass.simpleName + ": " + (e.message ?: "")))
            g.abierto = false
            val mi = g.turno
            ui.postDelayed({ if (g.turno == mi && activas[c.id] === g && pausa == null && !g.abierto && !g.fuera) abrirCam(g) }, 30_000L)
        }
    }

    private fun rotar(g: Gr) {
        cerrarTrozo(g)
        quitarViejos()
        abrirCam(g)
    }

    /** Cierra el trozo de [g]; si quedó casi vacío lo borra. */
    private fun cerrarTrozo(g: Gr) {
        g.turno++
        g.abierto = false
        val p = g.player
        g.player = null
        if (p != null) try { p.stop(); p.release() } catch (e: Throwable) { DebugLog.add("GRABAR cerrar: " + e.javaClass.simpleName) }
        val f = g.archivo
        g.archivo = null
        if (f != null) {
            enUso.remove(f.absolutePath)
            val t = f.length()
            if (t < 50_000L) f.delete() else {
                DebugLog.add("GRABAR: trozo guardado (" + (t / 1_000_000L) + " MB)")
                RecUpload.alTerminarTrozo(applicationContext, f)   // [GRABAR-PC-1] lo copia al equipo elegido si Ariel lo activó
            }
        }
    }

    private fun crearCanal() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CANAL, "Grabación de cámaras", NotificationManager.IMPORTANCE_LOW))
    }

    private fun fija(texto: String): Notification {
        val stop = PendingIntent.getService(this, ID_FIJA, Intent(this, GrabacionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, CANAL)
            .setContentTitle("CASTV: grabando cámaras")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_media_pause, "Detener todo", stop)
            .build()
    }

    private fun poner() {
        val n = activas.size
        val espera = activas.values.count { it.fuera }   // [GRABAR-HORARIO-1]
        val t = (if (n == 1) "1 cámara" else "$n cámaras") + (if (espera > 0) " · $espera esperando su horario" else "") + (pausa?.let { " · en pausa: $it" } ?: "")
        if (t == estado) return
        estado = t
        try { getSystemService(NotificationManager::class.java).notify(ID_FIJA, fija(t)) } catch (e: Exception) { DebugLog.err("GRABAR aviso", e) }
    }

    override fun onDestroy() {
        corriendo = false
        ui.removeCallbacksAndMessages(null)
        for (g in activas.values.toList()) cerrarTrozo(g)
        activas.clear()
        ids.clear()
        enUso.clear()
        try { wake?.let { if (it.isHeld) it.release() } } catch (e: Exception) { DebugLog.err("GRABAR candado", e) }
        wake = null
        try { vlc?.release() } catch (e: Throwable) { DebugLog.add("GRABAR vlc: " + e.javaClass.simpleName) }
        vlc = null
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.castv.app.GRABAR_STOP"
        private const val ACTION_STOP_CAM = "com.castv.app.GRABAR_STOP_CAM"
        private const val CANAL = "castv_grabar"
        private const val ID_FIJA = 7321
        private const val TROZO_MS = 10 * 60_000L
        private const val TICK_MS = 15_000L

        /** Máximo de cámaras grabando a la vez (cada una abre su propia conexión). */
        const val MAX = 3

        /** Rutas de los trozos que se están grabando ahora (no se listan ni se borran). */
        val enUso: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()

        fun graba(camId: String): Boolean = camId in ids
        fun cuenta(): Int = ids.size

        /** [GRABAR-HORARIO-1] [desde] y [hasta] en minutos desde las 0:00; 0 y 0 = sin franja (graba siempre). */
        fun start(ctx: Context, camId: String, ligera: Boolean, topeGb: Int, desde: Int = 0, hasta: Int = 0) {
            ContextCompat.startForegroundService(ctx,
                Intent(ctx, GrabacionService::class.java).putExtra("cam_id", camId).putExtra("ligera", ligera).putExtra("tope_gb", topeGb)
                    .putExtra("desde", desde).putExtra("hasta", hasta))
        }

        fun stopCam(ctx: Context, camId: String) {
            ctx.startService(Intent(ctx, GrabacionService::class.java).setAction(ACTION_STOP_CAM).putExtra("cam_id", camId))
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, GrabacionService::class.java))
        }
    }
}
