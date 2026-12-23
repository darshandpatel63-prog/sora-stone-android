package com.sorastone.game

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** What the Canvas UI needs from the 3D layer that sits underneath it. */
interface R3Host {
    /** Makes the 3D layer visible above the ad banner. quality: 0 low, 1 balanced, 2 high. */
    fun show(bottomPx: Int, quality: Int)
    fun submit(frame: R3Frame)
    fun hide()
}

/** Minimal custom renderer: a sky quad, static procedural meshes, one lit shader with fog. */
class R3Renderer : GLSurfaceView.Renderer {
    @Volatile var frame: R3Frame? = null

    private class Buf(val id: Int, val count: Int)

    private var program = 0
    private var sky = 0
    private val buffers = HashMap<String, Buf>()
    private lateinit var skyQuad: FloatBuffer
    private var aPos = 0
    private var aNormal = 0
    private var aColor = 0
    private var uViewProj = 0
    private var uModel = 0
    private var uTint = 0
    private var uEmis = 0
    private var uSun = 0
    private var uFog = 0
    private var uFogColor = 0
    private var uAlpha = 0
    private var aXy = 0
    private var uTop = 0
    private var uBottom = 0

    private fun floats(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) Log.e("SoraR3", "shader: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    private fun link(v: String, f: String): Int {
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, v))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, f))
        GLES20.glLinkProgram(p)
        return p
    }

    /** Called again after the GL context is lost, so every GPU object is rebuilt here. */
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = link(R3Shaders.VERT, R3Shaders.FRAG)
        sky = link(R3Shaders.SKY_VERT, R3Shaders.SKY_FRAG)
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aNormal = GLES20.glGetAttribLocation(program, "aNormal")
        aColor = GLES20.glGetAttribLocation(program, "aColor")
        uViewProj = GLES20.glGetUniformLocation(program, "uViewProj")
        uModel = GLES20.glGetUniformLocation(program, "uModel")
        uTint = GLES20.glGetUniformLocation(program, "uTint")
        uEmis = GLES20.glGetUniformLocation(program, "uEmis")
        uSun = GLES20.glGetUniformLocation(program, "uSun")
        uFog = GLES20.glGetUniformLocation(program, "uFog")
        uFogColor = GLES20.glGetUniformLocation(program, "uFogColor")
        uAlpha = GLES20.glGetUniformLocation(program, "uAlpha")
        aXy = GLES20.glGetAttribLocation(sky, "aXy")
        uTop = GLES20.glGetUniformLocation(sky, "uTop")
        uBottom = GLES20.glGetUniformLocation(sky, "uBottom")
        skyQuad = floats(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        buffers.clear()
        val ids = IntArray(1)
        for ((name, mesh) in R3Lib.meshes) {
            GLES20.glGenBuffers(1, ids, 0)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.data.size * 4, floats(mesh.data), GLES20.GL_STATIC_DRAW)
            buffers[name] = Buf(ids[0], mesh.count)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    private fun rgb(loc: Int, c: Int) = GLES20.glUniform3f(loc, ((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f)

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0.03f, 0.05f, 0.09f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val f = frame ?: return

        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(sky)
        rgb(uTop, f.skyTop)
        rgb(uBottom, f.skyBottom)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnableVertexAttribArray(aXy)
        GLES20.glVertexAttribPointer(aXy, 2, GLES20.GL_FLOAT, false, 0, skyQuad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aXy)

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uViewProj, 1, false, f.viewProj, 0)
        GLES20.glUniform1f(uSun, f.sun)
        GLES20.glUniform2f(uFog, f.fogNear, f.fogFar)
        rgb(uFogColor, f.skyBottom)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glEnableVertexAttribArray(aNormal)
        GLES20.glEnableVertexAttribArray(aColor)
        var bound = ""
        fun draw(d: R3Draw) {
            val b = buffers[d.mesh] ?: return
            if (bound != d.mesh) {
                bound = d.mesh
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, b.id)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 36, 0)
                GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, 36, 12)
                GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, 36, 24)
            }
            GLES20.glUniformMatrix4fv(uModel, 1, false, d.model, 0)
            rgb(uTint, d.color)
            GLES20.glUniform1f(uEmis, d.emis)
            GLES20.glUniform1f(uAlpha, d.alpha)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, b.count)
        }
        for (d in f.solid) draw(d)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        for (d in f.glass) draw(d)
        GLES20.glDepthMask(true)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNormal)
        GLES20.glDisableVertexAttribArray(aColor)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }
}

/** The GL surface renders only when a new frame is submitted (no idle battery drain). */
class R3View(ctx: Context) : GLSurfaceView(ctx) {
    private val renderer = R3Renderer()
    private var quality = -1

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setQuality(q: Int) {
        if (q == quality) return
        quality = q
        post { applyScale() }
    }

    /** Low and balanced render at a reduced resolution; the system scales it up. */
    private fun applyScale() {
        val scale = floatArrayOf(0.6f, 0.82f, 1f)[quality.coerceIn(0, 2)]
        if (width <= 0 || height <= 0) return
        if (scale >= 1f) holder.setSizeFromLayout() else holder.setFixedSize((width * scale).toInt(), (height * scale).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { applyScale() }
    }

    fun submit(f: R3Frame) {
        renderer.frame = f
        requestRender()
    }
}
