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

/** [ESPEJO-LLENAR-1] «Llenar la TV»: recibe la pantalla virtual (tamaño [srcW]x[srcH]) en una textura y dibuja SOLO el centro
 *  con la proporción del codificador ([outW]x[outH], 16:9) sobre la superficie de entrada del codificador [enc].
 *  Así una página con un video a pantalla completa (en horizontal) llena la TV en vez de verse con franjas.
 *  Si la pantalla se queda quieta se vuelve a dibujar el último cuadro cada 100 ms (el codificador no repite solo cuando hay GL de por medio).
 *  Todo el trabajo de EGL va en un hilo propio; [start] espera a que esté listo. Si algo falla devuelve false y el servicio
 *  vuelve al camino normal sin recorte. */
internal class MirrorGl(
    private val srcW: Int, private val srcH: Int,
    private val outW: Int, private val outH: Int,
    private val enc: Surface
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

            // Qué parte de la pantalla se dibuja: el centro con la proporción de salida
            val srcAspect = srcW.toFloat() / srcH
            val outAspect = outW.toFloat() / outH
            val fx = if (srcAspect > outAspect) outAspect / srcAspect else 1f
            val fy = if (srcAspect < outAspect) srcAspect / outAspect else 1f
            val u0 = (1f - fx) / 2f; val u1 = u0 + fx
            val v0 = (1f - fy) / 2f; val v1 = v0 + fy
            val pos = floatBuf(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            val tc = floatBuf(floatArrayOf(u0, v0, u1, v0, u0, v1, u1, v1))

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
            var hasFrame = false
            var lastNs = 0L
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
                GLES20.glViewport(0, 0, outW, outH)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                GLES20.glUseProgram(prog)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
                GLES20.glUniform1i(sTex, 0)
                GLES20.glUniformMatrix4fv(uTex, 1, false, tm, 0)
                GLES20.glEnableVertexAttribArray(aPos)
                GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 8, pos)
                GLES20.glEnableVertexAttribArray(aTc)
                GLES20.glVertexAttribPointer(aTc, 2, GLES20.GL_FLOAT, false, 8, tc)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(aPos)
                GLES20.glDisableVertexAttribArray(aTc)
                // misma hora que usa el sonido (System.nanoTime), siempre creciente
                var ns = System.nanoTime()
                if (ns <= lastNs) ns = lastNs + 1_000_000L
                lastNs = ns
                EGLExt.eglPresentationTimeANDROID(dpy, surf, ns)
                EGL14.eglSwapBuffers(dpy, surf)
                drawn++
                if (drawn == 1L) DebugLog.add("ESPEJO: «Llenar la TV» dibujó el primer cuadro (${srcW}x$srcH › ${outW}x$outH)")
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
