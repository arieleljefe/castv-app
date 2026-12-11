package com.castv.app

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [ESPEJO-LLENAR-2] Busca el recuadro del video dentro de una miniatura de la pantalla (RGBA): el rectángulo más chico que
 *  contiene todo lo que no es negro. Devuelve celdas [x0, y0, x1, y1) con la fila 0 ABAJO (como las lee OpenGL), o null si no hay nada. */
internal object BoxDetect {
    fun find(px: ByteArray, gw: Int, gh: Int): IntArray? {
        val rowMin = maxOf(2, gw / 60)
        val colMin = maxOf(2, gh / 60)
        val rows = IntArray(gh)
        val cols = IntArray(gw)
        for (y in 0 until gh) {
            var o = y * gw * 4
            for (x in 0 until gw) {
                val r = px[o].toInt() and 0xff
                val g = px[o + 1].toInt() and 0xff
                val b = px[o + 2].toInt() and 0xff
                if ((r * 3 + g * 6 + b) / 10 > 20) { rows[y]++; cols[x]++ }   // más claro que el negro de las franjas
                o += 4
            }
        }
        var y0 = 0
        while (y0 < gh && rows[y0] < rowMin) y0++
        var y1 = gh - 1
        while (y1 >= 0 && rows[y1] < rowMin) y1--
        var x0 = 0
        while (x0 < gw && cols[x0] < colMin) x0++
        var x1 = gw - 1
        while (x1 >= 0 && cols[x1] < colMin) x1--
        if (y0 > y1 || x0 > x1) return null
        return intArrayOf(x0, y0, x1 + 1, y1 + 1)
    }
}

/** [ESPEJO-LLENAR-2] Decide cuándo cambiar el recuadro del video para que no salte con una escena oscura o con los controles del
 *  reproductor: un recuadro nuevo tiene que repetirse varias lecturas seguidas (una cada 0,5 s). Ampliar es más rápido que achicar.
 *  [target] va en fracciones de la pantalla: x0, y0 (abajo), x1, y1 (arriba). Empieza con la pantalla entera. */
internal class BoxTracker(private val gw: Int, private val gh: Int) {
    val target = floatArrayOf(0f, 0f, 1f, 1f)
    private var cand: FloatArray? = null
    private var candN = 0

    /** Devuelve true si el recuadro cambió. */
    fun feed(d: IntArray?): Boolean {
        if (d == null) { cand = null; candN = 0; return false }
        var x0 = d[0]; var y0 = d[1]; var x1 = d[2]; var y1 = d[3]
        // La celda del borde se mezcla con el negro: se quita una celda solo donde hay franja
        if (x0 > 0 && x1 - x0 > 8) x0++
        if (x1 < gw && x1 - x0 > 8) x1--
        if (y0 > 0 && y1 - y0 > 8) y0++
        if (y1 < gh && y1 - y0 > 8) y1--
        val n = floatArrayOf(x0.toFloat() / gw, y0.toFloat() / gh, x1.toFloat() / gw, y1.toFloat() / gh)
        if (n[0] < 0.02f && n[1] < 0.02f && n[2] > 0.98f && n[3] > 0.98f) { n[0] = 0f; n[1] = 0f; n[2] = 1f; n[3] = 1f }   // sin franjas
        if ((n[2] - n[0]) * (n[3] - n[1]) < 0.25f) { cand = null; candN = 0; return false }   // muy chico: no es un video
        val c = cand
        if (c != null && same(c, n)) candN++ else { cand = n; candN = 1 }
        val expanding = n[0] < target[0] - 0.01f || n[1] < target[1] - 0.01f || n[2] > target[2] + 0.01f || n[3] > target[3] + 0.01f
        val need = if (expanding) 3 else 4
        if (candN >= need && !same(target, n)) {
            for (i in 0 until 4) target[i] = n[i]
            return true
        }
        return false
    }

    private fun same(a: FloatArray, b: FloatArray): Boolean {
        for (i in 0 until 4) if (Math.abs(a[i] - b[i]) > 0.015f) return false
        return true
    }
}

/** [ESPEJO-LLENAR-1] «Llenar la TV»: recibe la pantalla virtual (tamaño [srcW]x[srcH]) en una textura y dibuja una parte
 *  de ella sobre la superficie de entrada del codificador [enc] ([outW]x[outH], 16:9).
 *  [mode] 1 = «Centro 16:9»: recorta el centro con la proporción de salida.
 *  [mode] 2 = «Automático» [ESPEJO-LLENAR-2]: cada 0,5 s mira una miniatura de la pantalla, busca el recuadro del video por sus franjas
 *  negras ([BoxDetect], [BoxTracker]) y lo ajusta a la TV sin cortarlo (si no es 16:9 quedan franjas); sin franjas se ve la pantalla entera.
 *  El cambio de recuadro es suave (unos 0,15 s).
 *  Si la pantalla se queda quieta se vuelve a dibujar el último cuadro cada 100 ms (el codificador no repite solo cuando hay GL de por medio).
 *  Todo el trabajo de EGL va en un hilo propio; [start] espera a que esté listo. Si algo falla devuelve false y el servicio
 *  vuelve al camino normal sin recorte. */
internal class MirrorGl(
    private val srcW: Int, private val srcH: Int,
    private val outW: Int, private val outH: Int,
    private val enc: Surface,
    private val mode: Int
) {
    /** La superficie a la que debe dibujar la pantalla virtual (válida tras [start] = true). */
    @Volatile var input: Surface? = null
        private set

    private val lock = Object()
    private var newFrame = false
    @Volatile private var running = true
    private var thread: Thread? = null
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false

    fun start(): Boolean {
        thread = Thread { loop() }.apply { isDaemon = true; name = "castv-mirror-gl"; start() }
        try { ready.await(4, TimeUnit.SECONDS) } catch (e: InterruptedException) { }
        return ok
    }

    fun release() {
        running = false
        synchronized(lock) { lock.notifyAll() }
        try { thread?.join(800) } catch (e: InterruptedException) { }
    }

    private fun loop() {
        var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        var surf: EGLSurface = EGL14.EGL_NO_SURFACE
        var prog = 0
        var tex = 0
        var fbo = 0
        var fboTex = 0
        var st: SurfaceTexture? = null
        var inSurface: Surface? = null
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            if (dpy == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(dpy, ver, 0, ver, 1)) throw IllegalStateException("EGL: sin pantalla")
            val want = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142, 1,   // EGL_RECORDABLE_ANDROID: superficie de un codificador
                EGL14.EGL_NONE)
            val cfgs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            if (!EGL14.eglChooseConfig(dpy, want, 0, cfgs, 0, 1, n, 0) || n[0] <= 0 || cfgs[0] == null) throw IllegalStateException("EGL: sin configuración")
            ctx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            if (ctx == EGL14.EGL_NO_CONTEXT) throw IllegalStateException("EGL: sin contexto")
            surf = EGL14.eglCreateWindowSurface(dpy, cfgs[0], enc, intArrayOf(EGL14.EGL_NONE), 0)
            if (surf == EGL14.EGL_NO_SURFACE) throw IllegalStateException("EGL: sin superficie del codificador")
            if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) throw IllegalStateException("EGL: no quedó activo")

            prog = buildProgram()
            val aPos = GLES20.glGetAttribLocation(prog, "aPos")
            val aTc = GLES20.glGetAttribLocation(prog, "aTc")
            val uTex = GLES20.glGetUniformLocation(prog, "uTex")
            val sTex = GLES20.glGetUniformLocation(prog, "sTex")

            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            tex = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            // Recuadro de la pantalla que se dibuja (x0, y0 abajo, x1, y1 arriba, en fracciones). Centro 16:9: fijo. Automático: lo mueve el detector.
            val srcAspect = srcW.toFloat() / srcH
            val outAspect = outW.toFloat() / outH
            val cur = floatArrayOf(0f, 0f, 1f, 1f)
            var tgt = floatArrayOf(0f, 0f, 1f, 1f)
            if (mode == 1) {
                val fx = if (srcAspect > outAspect) outAspect / srcAspect else 1f
                val fy = if (srcAspect < outAspect) srcAspect / outAspect else 1f
                tgt = floatArrayOf((1f - fx) / 2f, (1f - fy) / 2f, (1f - fx) / 2f + fx, (1f - fy) / 2f + fy)
                for (i in 0 until 4) cur[i] = tgt[i]
            }
            val pos = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val tc = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            val fullPos = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            val fullTc = floatBuf(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

            // Detector del video (solo Automático): la pantalla entera en una miniatura de unos 160 px de ancho
            val gw = 160
            val gh = maxOf(16, (gw.toFloat() * srcH / srcW + 0.5f).toInt())
            var detect = false
            val tracker = BoxTracker(gw, gh)
            val pix = ByteBuffer.allocateDirect(gw * gh * 4).order(ByteOrder.nativeOrder())
            val pixArr = ByteArray(gw * gh * 4)
            if (mode == 2) {
                val a = IntArray(1)
                GLES20.glGenTextures(1, a, 0)
                fboTex = a[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, gw, gh, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val f = IntArray(1)
                GLES20.glGenFramebuffers(1, f, 0)
                fbo = f[0]
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
                detect = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                if (!detect) DebugLog.add("ESPEJO: Automático sin detector (el búfer de lectura no quedó completo); se ve la pantalla entera")
            }

            val t = SurfaceTexture(tex)
            st = t
            t.setDefaultBufferSize(srcW, srcH)
            t.setOnFrameAvailableListener { synchronized(lock) { newFrame = true; lock.notifyAll() } }
            inSurface = Surface(t)
            input = inSurface
            ok = true
            ready.countDown()

            val tm = FloatArray(16)
            android.opengl.Matrix.setIdentityM(tm, 0)

            // Dibuja el cuadrilátero [p] con las coordenadas de textura [c] en el destino actual
            fun drawQuad(p: FloatBuffer, c: FloatBuffer) {
                GLES20.glUseProgram(prog)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
                GLES20.glUniform1i(sTex, 0)
                GLES20.glUniformMatrix4fv(uTex, 1, false, tm, 0)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, p)
                GLES20.glEnableVertexAttribArray(aTc)
                GLES20.glVertexAttribPointer(aTc, 2, GLES20.GL_FLOAT, false, 8, c)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(aPos)
                GLES20.glDisableVertexAttribArray(aTc)
            }

            var hasFrame = false
            var lastNs = 0L
            var lastDrawNs = System.nanoTime()
            var lastSampleNs = 0L
            var drawn = 0L
            while (running) {
                var got = false
                synchronized(lock) {
                    if (!newFrame && running) { try { lock.wait(100) } catch (e: InterruptedException) { } }
                    got = newFrame
                    newFrame = false
                }
                if (!running) break
                if (got) {
                    t.updateTexImage()
                    t.getTransformMatrix(tm)
                    hasFrame = true
                }
                if (!hasFrame) continue   // todavía no llegó ningún cuadro
                val now = System.nanoTime()

                // [ESPEJO-LLENAR-2] cada 0,5 s: miniatura de la pantalla entera › recuadro del video
                if (detect && now - lastSampleNs > 500_000_000L) {
                    lastSampleNs = now
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
                    GLES20.glViewport(0, 0, gw, gh)
                    drawQuad(fullPos, fullTc)
                    pix.clear()
                    GLES20.glReadPixels(0, 0, gw, gh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pix)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    pix.rewind()
                    pix.get(pixArr)
                    if (tracker.feed(BoxDetect.find(pixArr, gw, gh))) {
                        tgt = tracker.target.copyOf()
                        DebugLog.add("ESPEJO: recuadro del video x " + (tgt[0] * 100).toInt() + "% a " + (tgt[2] * 100).toInt() + "%, y " +
                            (tgt[1] * 100).toInt() + "% a " + (tgt[3] * 100).toInt() + "%")
                    }
                }

                // el recuadro se mueve suave hacia el objetivo
                val dt = ((now - lastDrawNs) / 1e9).coerceIn(0.0, 0.25)
                lastDrawNs = now
                val k = (1.0 - Math.exp(-dt / 0.15)).toFloat()
                for (i in 0 until 4) {
                    cur[i] += (tgt[i] - cur[i]) * k
                    if (Math.abs(tgt[i] - cur[i]) < 0.001f) cur[i] = tgt[i]
                }

                // El recuadro se ajusta a la salida sin deformarlo: sobran franjas negras si su proporción no es la de la TV
                val boxA = ((cur[2] - cur[0]) * srcW) / ((cur[3] - cur[1]) * srcH)
                var px = 1f
                var py = 1f
                if (boxA > outAspect) py = outAspect / boxA else px = boxA / outAspect
                pos.clear(); pos.put(floatArrayOf(-px, -py, px, -py, -px, py, px, py)); pos.position(0)
                tc.clear(); tc.put(floatArrayOf(cur[0], cur[1], cur[2], cur[1], cur[0], cur[3], cur[2], cur[3])); tc.position(0)

                GLES20.glViewport(0, 0, outW, outH)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                drawQuad(pos, tc)
                // misma hora que usa el sonido (System.nanoTime), siempre creciente
                var ns = System.nanoTime()
                if (ns <= lastNs) ns = lastNs + 1_000_000L
                lastNs = ns
                EGLExt.eglPresentationTimeANDROID(dpy, surf, ns)
                EGL14.eglSwapBuffers(dpy, surf)
                drawn++
                if (drawn == 1L) DebugLog.add("ESPEJO: «Llenar la TV» (" + (if (mode == 2) "automático" else "centro") + ") dibujó el primer cuadro (${srcW}x$srcH › ${outW}x$outH)")
            }
        } catch (e: Exception) {
            if (running) DebugLog.err("ESPEJO llenar", e)
            ok = false
        } finally {
            ready.countDown()   // por si falló antes de estar listo
            input = null
            try { inSurface?.release() } catch (e: Exception) { }
            try { st?.release() } catch (e: Exception) { }
            try { if (prog != 0) GLES20.glDeleteProgram(prog) } catch (e: Exception) { }
            try { if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0) } catch (e: Exception) { }
            try { if (fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0) } catch (e: Exception) { }
            try { if (fboTex != 0) GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0) } catch (e: Exception) { }
            try {
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf)
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx)
                    EGL14.eglTerminate(dpy)
                }
            } catch (e: Exception) { }
        }
    }

    private fun floatBuf(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private fun buildProgram(): Int {
        val vs = "uniform mat4 uTex;\nattribute vec4 aPos;\nattribute vec2 aTc;\nvarying vec2 vTc;\n" +
            "void main() {\n  gl_Position = aPos;\n  vTc = (uTex * vec4(aTc, 0.0, 1.0)).xy;\n}\n"
        val fs = "#extension GL_OES_EGL_image_external : require\nprecision mediump float;\nvarying vec2 vTc;\n" +
            "uniform samplerExternalOES sTex;\nvoid main() {\n  gl_FragColor = texture2D(sTex, vTc);\n}\n"
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val st = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, st, 0)
        if (st[0] != GLES20.GL_TRUE) throw IllegalStateException("GL: no enlazó el programa")
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val st = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, st, 0)
        if (st[0] != GLES20.GL_TRUE) throw IllegalStateException("GL: no compiló el shader (" + GLES20.glGetShaderInfoLog(s) + ")")
        return s
    }
}
