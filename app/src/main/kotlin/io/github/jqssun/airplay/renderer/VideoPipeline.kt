package io.github.jqssun.airplay.renderer

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

// The decoder owns a persistent texture. Only the display window changes on a resize,
// privacy toggle or PiP transition. One GL looper consumes frames and handles display changes.
class VideoPipeline {
    private val lock = Object()
    private var thread: Thread? = null
    private var handler: Handler? = null
    @Volatile private var running = false
    @Volatile var failed = false; private set

    private var egl: EglCore? = null
    private lateinit var window: EGLSurface
    private var winW = 0
    private var winH = 0

    private var oesTex = 0
    private var program = 0
    private var aPos = 0
    private var aTex = 0
    private var uTexMatrix = 0
    private val texMatrix = FloatArray(16)
    private var hasFrame = false
    @Volatile internal var firstFrames: FirstFrames? = null

    @Volatile private var surfaceTexture: SurfaceTexture? = null
    @Volatile var inputSurface: Surface? = null; private set

    private var frameAvailable = false
    private var drawQueued = false
    private var pendingDisplay: Surface? = null
    private var attachedDisplay: Surface? = null
    private var displayDirty = false
    private var retries = 0
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    private val draw = Runnable { drawPending() }
    private val retry = Runnable {
        synchronized(lock) {
            if (running && pendingDisplay != null) {
                displayDirty = true
                queueDraw()
            }
        }
    }

    fun start() = synchronized(lock) {
        if (running || failed) return@synchronized
        running = true
        thread = Thread({ loop() }, "VideoPipeline").also { it.start() }
        val deadline = SystemClock.elapsedRealtime() + 1500
        while (inputSurface == null && running) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) {
                failed = true
                running = false
                break
            }
            lock.wait(remaining)
        }
    }

    // Called with lock held. Several queued SurfaceTexture callbacks can share one draw.
    private fun queueDraw() {
        if (!drawQueued && running) drawQueued = handler?.post(draw) == true
    }

    fun setDisplaySurface(surface: Surface?) = synchronized(lock) {
        pendingDisplay = surface
        displayDirty = true
        retries = 0
        handler?.removeCallbacks(retry)
        queueDraw()
    }

    fun setVideoSize(w: Int, h: Int) {
        if (videoW == w && videoH == h) return
        videoW = w
        videoH = h
        runCatching { surfaceTexture?.setDefaultBufferSize(w, h) }
    }

    fun release() {
        val worker = synchronized(lock) {
            running = false
            pendingDisplay = null
            handler?.looper?.quit()
            lock.notifyAll()
            thread.also { thread = null }
        }
        // The instance is retired. A stuck vendor driver must not hang service shutdown.
        if (worker !== Thread.currentThread()) {
            try { worker?.join(350) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
    }

    private fun loop() {
        try {
            Looper.prepare()
            val owner = Handler(checkNotNull(Looper.myLooper()))
            window = EGL14.EGL_NO_SURFACE
            egl = EglCore()
            _initGl(owner)
            Matrix.setIdentityM(texMatrix, 0)
            val input = Surface(surfaceTexture)
            synchronized(lock) {
                if (!running) {
                    input.release()
                    return
                }
                handler = owner
                inputSurface = input
                if (displayDirty) queueDraw()
                lock.notifyAll()
            }
            Looper.loop()
        } catch (e: Exception) {
            failed = true
            Log.e(TAG, "Mirror display unavailable", e)
        } catch (e: LinkageError) {
            failed = true
            Log.e(TAG, "Mirror graphics driver unavailable", e)
        } finally {
            synchronized(lock) {
                running = false
                handler = null
                lock.notifyAll()
            }
            runCatching { Looper.myLooper()?.quit() }
            _releaseGl()
        }
    }

    // All texture operations below run on the owning GL thread, including the listener.
    // Keep the context current between swaps instead of rebinding it for each frame.
    private fun drawPending() {
        val changed: Boolean
        val nextDisplay: Surface?
        val newFrame: Boolean
        synchronized(lock) {
            drawQueued = false
            if (!running) return
            changed = displayDirty
            displayDirty = false
            nextDisplay = pendingDisplay
            newFrame = frameAvailable
            frameAvailable = false
        }
        if (changed) bindDisplay(nextDisplay)
        val st = surfaceTexture ?: return
        if (newFrame) {
            // Keep draining while hidden to prevent back pressure on the decoder.
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            hasFrame = true
        }
        val display = attachedDisplay ?: return
        if (!hasFrame || !running) return
        // Repaint an idle source too. A static slide might never send another frame.
        val timing = firstFrames
        if (!display.isValid || !render(display, if (newFrame) st.timestamp else 0L)) {
            retryDisplay(display)
        } else synchronized(lock) {
            if (pendingDisplay === display) {
                retries = 0
                if (timing != null && timing.submitted == null && running && display.isValid)
                    timing.displayed(SystemClock.elapsedRealtime())
            }
        }
    }

    private fun detachWindow() {
        val core = egl ?: return
        attachedDisplay = null
        if (window != EGL14.EGL_NO_SURFACE) {
            check(core.makeCurrent()) { "Offscreen EGL context lost" }
            core.destroySurface(window)
            window = EGL14.EGL_NO_SURFACE
        }
    }

    private fun bindDisplay(surface: Surface?) {
        val core = egl ?: return
        detachWindow()
        if (surface == null) return
        if (surface.isValid) {
            try {
                window = core.windowSurface(surface)
                if (window != EGL14.EGL_NO_SURFACE && core.makeCurrent(window)) {
                    winW = core.query(window, EGL14.EGL_WIDTH)
                    winH = core.query(window, EGL14.EGL_HEIGHT)
                    if (winW > 0 && winH > 0) {
                        attachedDisplay = surface
                        return
                    }
                }
            } catch (_: RuntimeException) {
                // A Surface can detach between isValid and eglCreateWindowSurface.
            }
        }
        retryDisplay(surface)
    }

    private fun retryDisplay(surface: Surface) {
        detachWindow()
        synchronized(lock) {
            if (!running || displayDirty || pendingDisplay !== surface) return
            if (retries == 0) Log.w(TAG, "Mirror window unavailable, retrying")
            if (retries < RETRY_MS.size) {
                handler?.postDelayed(retry, RETRY_MS[retries++])
            }
        }
    }

    private fun render(display: Surface, deadlineNs: Long): Boolean {
        GLES20.glViewport(0, 0, winW, winH)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, POS)
        GLES20.glEnableVertexAttribArray(aTex)
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, TEX)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aTex)
        synchronized(lock) {
            if (!running || pendingDisplay !== display || displayDirty) return true
        }
        return try { egl?.swap(window, deadlineNs) == true } catch (_: RuntimeException) { false }
    }

    private fun _initGl(owner: Handler) {
        program = _buildProgram()
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aTex = GLES20.glGetAttribLocation(program, "aTex")
        uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        oesTex = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        surfaceTexture = SurfaceTexture(oesTex).also {
            if (videoW > 0 && videoH > 0) it.setDefaultBufferSize(videoW, videoH)
            it.setOnFrameAvailableListener({
                synchronized(lock) {
                    if (running) {
                        frameAvailable = true
                        queueDraw()
                    }
                }
            }, owner)
        }
    }

    private fun _buildProgram(): Int {
        val vs = _shader(GLES20.GL_VERTEX_SHADER, VERT)
        val fs = _shader(GLES20.GL_FRAGMENT_SHADER, FRAG)
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vs)
            GLES20.glAttachShader(it, fs)
            GLES20.glLinkProgram(it)
            val linked = IntArray(1)
            GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, linked, 0)
            check(linked[0] != 0) { "Mirror shader link failed" }
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
        }
    }

    private fun _shader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src)
            GLES20.glCompileShader(it)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "Mirror shader compile failed" }
        }
    }

    private fun _releaseGl() {
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { inputSurface?.release() }
        inputSurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null
        attachedDisplay = null
        egl?.let { core ->
            runCatching { if (window != EGL14.EGL_NO_SURFACE) core.destroySurface(window) }
            runCatching { core.close() }
        }
        egl = null
    }

    companion object {
        private const val TAG = "VideoPipeline"
        private val RETRY_MS = longArrayOf(32, 120, 360, 900)

        private val POS = _fb(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val TEX = _fb(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))

        private fun _fb(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer().apply { put(a); position(0) }

        private const val VERT =
            "attribute vec2 aPos;\n" +
            "attribute vec2 aTex;\n" +
            "uniform mat4 uTexMatrix;\n" +
            "varying vec2 vTex;\n" +
            "void main() {\n" +
            "  gl_Position = vec4(aPos, 0.0, 1.0);\n" +
            "  vTex = (uTexMatrix * vec4(aTex, 0.0, 1.0)).xy;\n" +
            "}\n"

        private const val FRAG =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "varying vec2 vTex;\n" +
            "uniform samplerExternalOES sTex;\n" +
            "void main() {\n" +
            "  gl_FragColor = texture2D(sTex, vTex);\n" +
            "}\n"
    }
}
