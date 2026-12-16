package com.castv.app

import android.content.Context
import android.content.Intent
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** [ESPEJO-1] Duplicar la pantalla del teléfono en la TV. Estado, calidad y arranque; el trabajo lo hace [MirrorService]
 *  y el reparto del flujo a la TV lo hace [MirrorHub] (el servidor lo entrega en /mirror/pantalla.ts). */
object ScreenMirror {
    /** true mientras se está duplicando la pantalla. */
    @Volatile var active = false

    /** El servicio en marcha (para pedir un fotograma clave cuando se conecta la TV). */
    @Volatile internal var service: MirrorService? = null

    /** [CAMTEL-1] La cámara del teléfono usa este mismo canal hacia la TV. */
    @Volatile internal var camera: CamTvService? = null

    private val names = arrayOf("Baja (480p)", "Media (720p)", "Alta (1080p)")

    fun quality(ctx: Context): Int =
        ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).getInt("q", 1).let { if (it in 0..2) it else 1 }

    fun qualityLabel(ctx: Context): String = names[quality(ctx)]

    /** [INTERFAZ-1a] Nombres y ajuste directo para los selectores de Más. */
    fun qualityNames(): Array<String> = names.copyOf()

    fun setQuality(ctx: Context, q: Int) {
        ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).edit().putInt("q", q.coerceIn(0, 2)).apply()
        TvPrefs.guardar(ctx, TvPrefs.CALIDAD_ESPEJO, q.coerceIn(0, 2))   // [PREF-TV-1]
    }

    fun fillNames(): Array<String> = arrayOf("No", "Centro 16:9", "Automático")

    fun setFill(ctx: Context, mode: Int) {
        val m = mode.coerceIn(0, 2)
        ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).edit().putInt("fm", m).putBoolean("fill", m != 0).apply()
        TvPrefs.guardar(ctx, TvPrefs.LLENAR, m)   // [PREF-TV-1]
    }

    /** Pasa a la calidad siguiente (baja › media › alta › baja) y la recuerda. */
    fun cycleQuality(ctx: Context): Int {
        val q = (quality(ctx) + 1) % 3
        ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).edit().putInt("q", q).apply()
        TvPrefs.guardar(ctx, TvPrefs.CALIDAD_ESPEJO, q)   // [PREF-TV-1]
        return q
    }

    /** [ESPEJO-LLENAR-1] [ESPEJO-LLENAR-2] «Llenar la TV al duplicar» (solo con la pantalla en horizontal): 0 = No (apagado, por defecto),
     *  1 = Centro 16:9 (recorta el centro), 2 = Automático (busca el recuadro del video por sus franjas negras y lo ajusta a la TV).
     *  Se guarda en `fm`; las copias de LLENAR-1 solo tenían `fill` (sí/no) y cuentan como 1. */
    fun fillMode(ctx: Context): Int {
        val sp = ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE)
        val m = if (sp.contains("fm")) sp.getInt("fm", 0) else if (sp.getBoolean("fill", false)) 1 else 0
        return if (m in 0..2) m else 0
    }

    fun fill(ctx: Context): Boolean = fillMode(ctx) != 0

    fun fillLabel(ctx: Context): String = arrayOf("No", "Centro 16:9", "Automático")[fillMode(ctx)]

    /** Pasa al modo siguiente (No › Centro 16:9 › Automático › No) y lo recuerda; devuelve el modo nuevo. */
    fun cycleFill(ctx: Context): Int {
        val m = (fillMode(ctx) + 1) % 3
        ctx.getSharedPreferences("castv_mirror", Context.MODE_PRIVATE).edit().putInt("fm", m).putBoolean("fill", m != 0).apply()
        TvPrefs.guardar(ctx, TvPrefs.LLENAR, m)   // [PREF-TV-1]
        return m
    }

    fun start(ctx: Context, resultCode: Int, data: Intent) {
        val i = Intent(ctx, MirrorService::class.java)
            .setAction(MirrorService.ACTION_START)
            .putExtra("code", resultCode)
            .putExtra("data", data)
        androidx.core.content.ContextCompat.startForegroundService(ctx, i)
    }

    fun stop(ctx: Context) {
        if (camera != null) { CamTvService.stop(ctx); return }   // [CAMTEL-1]
        try { ctx.startService(Intent(ctx, MirrorService::class.java).setAction(MirrorService.ACTION_STOP)) }
        catch (e: Exception) { DebugLog.err("ESPEJO parar", e) }
    }

    fun requestKeyFrame() {
        try { service?.keyFrame() } catch (e: Exception) { }
        camera?.keyFrame()   // [CAMTEL-1]
        PartyScreen.keyFrame()   // [FIESTA-27b] la pantalla de la fiesta también pide clave cuando se conecta la TV
    }
}

/** [ESPEJO-1] Reparte los fotogramas ya empaquetados a cada conexión de la TV. Una conexión nueva espera al siguiente
 *  fotograma clave (que lleva PAT y PMT) para empezar limpia; si una TV va lenta y se llena su cola, se salta al próximo clave. */
internal object MirrorHub {
    val END = ByteArray(0)

    class Sub {
        val q = LinkedBlockingQueue<ByteArray>(120)
        @Volatile var waitKey = true
        @Volatile var closed = false
    }

    private val subs = CopyOnWriteArrayList<Sub>()

    fun subscribe(): Sub {
        val s = Sub()
        subs.add(s)
        ScreenMirror.requestKeyFrame()
        return s
    }

    fun unsubscribe(s: Sub) { subs.remove(s); s.closed = true }

    fun publish(chunk: ByteArray, key: Boolean) {
        for (s in subs) {
            if (s.waitKey) {
                if (!key) continue
                s.waitKey = false
            }
            if (!s.q.offer(chunk)) {
                s.q.clear()
                if (key) s.q.offer(chunk) else s.waitKey = true
            }
        }
    }

    fun closeAll() {
        for (s in subs) { s.closed = true; s.q.offer(END) }
        subs.clear()
    }
}

/** [ESPEJO-1] Lo que lee el servidor para responderle a la TV: fotogramas y, si la pantalla no cambia, paquetes TS nulos
 *  cada segundo para que la TV no cierre la conexión. */
internal class MirrorStream(private val sub: MirrorHub.Sub) : InputStream() {
    private var cur: ByteArray? = null
    private var pos = 0
    private var enviados = 0L   // [ESPEJO-DIAG-1] bytes que la TV ya leyó
    private val desde = System.currentTimeMillis()
    private var cerrado = false
    private val nulls = ByteArray(188 * 4).also {
        for (k in 0 until 4) {
            val o = k * 188
            it[o] = 0x47; it[o + 1] = 0x1F; it[o + 2] = 0xFF.toByte(); it[o + 3] = 0x10
            for (j in 4 until 188) it[o + j] = 0xFF.toByte()
        }
    }

    override fun read(): Int {
        val b = ByteArray(1)
        return if (read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        while (true) {
            val c = cur
            if (c != null && pos < c.size) {
                val n = minOf(len, c.size - pos)
                System.arraycopy(c, pos, b, off, n)
                pos += n
                enviados += n
                return n
            }
            val next = try { sub.q.poll(1, TimeUnit.SECONDS) } catch (e: InterruptedException) { return -1 }
            if (next === MirrorHub.END) return -1
            if (next == null) {
                if (!ScreenMirror.active || sub.closed) return -1
                cur = nulls; pos = 0
                continue
            }
            cur = next; pos = 0
        }
    }

    override fun close() {
        MirrorHub.unsubscribe(sub)
        if (!cerrado) {   // [ESPEJO-DIAG-1] cuánto leyó la TV antes de cerrar: dice si rechazó el flujo o lo cortó después
            cerrado = true
            DebugLog.add("  ESPEJO: conexión de la TV cerrada tras " + (enviados / 1024) + " KB en " + ((System.currentTimeMillis() - desde) / 1000.0) + " s")
        }
    }
}
