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
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [CAMTEL-4] Gira la imagen de la cámara con OpenGL antes de codificarla. La salida es siempre del mismo tamaño
 *  (horizontal); con el teléfono en vertical la imagen va centrada con franjas negras. */
internal class CamGl(private val w: Int, private val h: Int, private val output: Surface) {

    @Volatile var sensor = 90          // orientación del sensor de la cámara en uso
    @Volatile var front = false
    @Volatile var device = 270         // giro del teléfono en grados (270 = horizontal, parte de arriba a la izquierda)

    private val thread = HandlerThread("castv-camgl")
    private var handler: Handler? = null
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var egl: EGLSurface = EGL14.EGL_NO_SURFACE
    private var st: SurfaceTexture? = null
    private var input: Surface? = null
    private var program = 0
    private var tex = 0
    private val matrix = FloatArray(16)
    private var failed = false

    private fun buffer(v: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(v); position(0) }

    private val pos = buffer(FloatArray(8))
    private val uv = buffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

    /** La superficie donde debe dibujar la cámara, o null si OpenGL no arrancó. */
    fun start(): Surface? {
        thread.start()
        val hd = Handler(thread.looper)
        handler = hd
        val done = CountDownLatch(1)
        hd.post {
            try { setup(hd) } catch (e: Exception) { DebugLog.err("CAMTEL OpenGL", e); input = null }
            done.countDown()
        }
        if (!done.await(2, TimeUnit.SECONDS)) return null
        return input
    }

    private fun setup(hd: Handler) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize" }
        val attrs = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "sin configuración EGL" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        egl = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, egl, egl, context)) { "eglMakeCurrent" }
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 p; attribute vec2 t; uniform mat4 m; varying vec2 v; " +
                "void main() { gl_Position = vec4(p, 0.0, 1.0); v = (m * vec4(t, 0.0, 1.0)).xy; }"))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER,
            "#extension GL_OES_EGL_image_external : require\nprecision mediump float; uniform samplerExternalOES s; " +
                "varying vec2 v; void main() { gl_FragColor = texture2D(s, v); }"))
        GLES20.glLinkProgram(program)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "programa OpenGL" }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        tex = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val s = SurfaceTexture(tex)
        s.setDefaultBufferSize(w, h)
        s.setOnFrameAvailableListener({ draw() }, hd)
        st = s
        input = Surface(s)
    }

    private fun shader(type: Int, code: String): Int {
        val id = GLES20.glCreateShader(type)
        GLES20.glShaderSource(id, code)
        GLES20.glCompileShader(id)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(id) }
        return id
    }

    private fun draw() {
        val s = st ?: return
        try {
            s.updateTexImage()
            s.getTransformMatrix(matrix)
            // la matriz de la cámara deja la imagen derecha con el teléfono vertical; luego se gira según el teléfono
            val mirror = front
            val rot = if (mirror) (360 - device) % 360 else device
            val portraitSource = sensor % 180 != 0
            val portrait = portraitSource != (rot % 180 != 0)
            val vw = if (portrait) h * h / w else w
            val corners = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            for (i in 0 until 4) {
                var x = corners[i * 2]
                var y = corners[i * 2 + 1]
                if (mirror) x = -x                       // la frontal se ve como la ven los demás, sin espejo
                for (k in 0 until rot / 90) { val old = x; x = y; y = -old }
                pos.put(i * 2, x)
                pos.put(i * 2 + 1, y)
            }
            GLES20.glViewport(0, 0, w, h)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glViewport((w - vw) / 2, 0, vw, h)
            GLES20.glUseProgram(program)
            val p = GLES20.glGetAttribLocation(program, "p")
            val t = GLES20.glGetAttribLocation(program, "t")
            GLES20.glEnableVertexAttribArray(p)
            GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, pos)
            GLES20.glEnableVertexAttribArray(t)
            GLES20.glVertexAttribPointer(t, 2, GLES20.GL_FLOAT, false, 0, uv)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, matrix, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGLExt.eglPresentationTimeANDROID(display, egl, s.timestamp)
            EGL14.eglSwapBuffers(display, egl)
        } catch (e: Exception) {
            if (!failed) { failed = true; DebugLog.err("CAMTEL dibujar", e) }
        }
    }

    fun release() {
        handler?.post {
            st?.setOnFrameAvailableListener(null)
            input?.release()
            st?.release()
            st = null
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (egl != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, egl)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
            }
        }
        thread.quitSafely()
        try { thread.join(600) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
    }
}
