package app.painter.render

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES32
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Owned by, and used exclusively on, the wet simulation's dedicated worker thread. */
internal class WetComputeContext : AutoCloseable {
    private val owner = Thread.currentThread()
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private val buffers = IntArray(4)
    private var extentLocation = -1
    private var ratesLocation = -1
    private var closed = false

    init {
        try {
            initialize()
        } catch (failure: Throwable) {
            release()
            closed = true
            throw failure
        }
    }

    private fun initialize() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { eglError("eglGetDisplay") }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { eglError("eglInitialize") }
        check(EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API)) { eglError("eglBindAPI") }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RENDERABLE_TYPE, 0x0040, // EGL_OPENGL_ES3_BIT_KHR
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        ), 0, configs, 0, 1, count, 0) && count[0] > 0) { eglError("eglChooseConfig") }
        val config = checkNotNull(configs[0])
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
            EGL14.EGL_NONE
        ), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { eglError("eglCreateContext") }
        surface = EGL14.eglCreatePbufferSurface(display, config, intArrayOf(
            EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE
        ), 0)
        check(surface != EGL14.EGL_NO_SURFACE) { eglError("eglCreatePbufferSurface") }
        makeCurrent()
        val minor = IntArray(1)
        GLES32.glGetIntegerv(GLES32.GL_MINOR_VERSION, minor, 0)
        check(minor[0] >= 1) { "Compute requires GLES 3.1" }
        // 3.1 lacks precise. The runtime parity probe rejects drivers that contract operations.
        val source = if (minor[0] >= 2) WET_COMPUTE_SHADER else
            WET_COMPUTE_SHADER.replace("320 es", "310 es").replace("precise ", "")
        val shader = GLES32.glCreateShader(GLES32.GL_COMPUTE_SHADER)
        check(shader != 0) { "Could not allocate wet compute shader" }
        try {
            GLES32.glShaderSource(shader, source)
            GLES32.glCompileShader(shader)
            val status = IntArray(1)
            GLES32.glGetShaderiv(shader, GLES32.GL_COMPILE_STATUS, status, 0)
            check(status[0] != 0) { "Wet compute compilation failed: ${GLES32.glGetShaderInfoLog(shader)}" }
            program = GLES32.glCreateProgram()
            check(program != 0) { "Could not allocate wet compute program" }
            GLES32.glAttachShader(program, shader)
            GLES32.glLinkProgram(program)
            GLES32.glGetProgramiv(program, GLES32.GL_LINK_STATUS, status, 0)
            check(status[0] != 0) { "Wet compute link failed: ${GLES32.glGetProgramInfoLog(program)}" }
        } finally {
            GLES32.glDeleteShader(shader)
        }
        extentLocation = GLES32.glGetUniformLocation(program, "extent")
        ratesLocation = GLES32.glGetUniformLocation(program, "rates")
        check(extentLocation >= 0 && ratesLocation >= 0) { "Missing wet compute uniforms" }
        GLES32.glGenBuffers(buffers.size, buffers, 0)
        check(buffers.all { it != 0 }) { "Could not allocate wet compute buffers" }
        checkGl("initialize wet compute")
    }

    fun dispatch(
        src: ByteBuffer,
        paper: ByteBuffer,
        meta: ByteBuffer,
        tiles: Int,
        width: Int,
        height: Int,
        rates: FloatArray,
        read: (ByteBuffer) -> Unit
    ) {
        checkOwner()
        check(!closed) { "Wet compute context is closed" }
        require(tiles > 0 && width > 0 && height > 0)
        require(rates.size >= 4)
        require(src.isDirect && paper.isDirect && meta.isDirect) { "Wet compute inputs must be direct buffers" }
        require(src.limit() > 0 && paper.limit() > 0 && meta.limit() > 0)
        makeCurrent()
        val bytes = src.limit()
        upload(0, src)
        GLES32.glBindBuffer(GLES32.GL_SHADER_STORAGE_BUFFER, buffers[1])
        GLES32.glBufferData(GLES32.GL_SHADER_STORAGE_BUFFER, bytes, null, GLES32.GL_DYNAMIC_COPY)
        GLES32.glBindBufferBase(GLES32.GL_SHADER_STORAGE_BUFFER, 1, buffers[1])
        upload(2, paper)
        upload(3, meta)
        GLES32.glUseProgram(program)
        GLES32.glUniform1ui(GLES32.glGetUniformLocation(program, "precisionMask"), -1)
        GLES32.glUniform2i(extentLocation, width, height)
        GLES32.glUniform4fv(ratesLocation, 1, rates, 0)
        checkGl("prepare wet compute")
        GLES32.glDispatchCompute(16, 16, tiles)
        GLES32.glMemoryBarrier(GLES32.GL_SHADER_STORAGE_BARRIER_BIT or GLES32.GL_BUFFER_UPDATE_BARRIER_BIT)
        checkGl("dispatch wet compute")
        GLES32.glBindBuffer(GLES32.GL_SHADER_STORAGE_BUFFER, buffers[1])
        val mapped = GLES32.glMapBufferRange(
            GLES32.GL_SHADER_STORAGE_BUFFER, 0, bytes, GLES32.GL_MAP_READ_BIT
        )
        check(mapped != null) { "Could not map wet compute result: GL 0x${GLES32.glGetError().toString(16)}" }
        var callbackFailure: Throwable? = null
        try {
            checkGl("map wet compute result")
            val output = (mapped as ByteBuffer).order(ByteOrder.nativeOrder())
            output.position(0)
            output.limit(bytes)
            read(output.asReadOnlyBuffer().order(ByteOrder.nativeOrder()))
        } catch (failure: Throwable) {
            callbackFailure = failure
            throw failure
        } finally {
            val valid = GLES32.glUnmapBuffer(GLES32.GL_SHADER_STORAGE_BUFFER)
            if (callbackFailure == null) {
                check(valid) { "Wet compute result became invalid while mapped" }
                checkGl("unmap wet compute result")
            }
        }
    }

    private fun upload(binding: Int, input: ByteBuffer) {
        val data = input.duplicate().order(ByteOrder.nativeOrder())
        data.position(0)
        data.limit(input.limit())
        GLES32.glBindBuffer(GLES32.GL_SHADER_STORAGE_BUFFER, buffers[binding])
        GLES32.glBufferData(GLES32.GL_SHADER_STORAGE_BUFFER, data.limit(), data, GLES32.GL_DYNAMIC_COPY)
        GLES32.glBindBufferBase(GLES32.GL_SHADER_STORAGE_BUFFER, binding, buffers[binding])
    }

    private fun makeCurrent() {
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { eglError("eglMakeCurrent") }
    }

    private fun checkOwner() {
        check(Thread.currentThread() === owner) { "Wet compute context must stay on its owning worker thread" }
    }

    override fun close() {
        checkOwner()
        if (closed) return
        closed = true
        release()
    }

    private fun release() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (context != EGL14.EGL_NO_CONTEXT && surface != EGL14.EGL_NO_SURFACE &&
            EGL14.eglMakeCurrent(display, surface, surface, context)) {
            GLES32.glDeleteBuffers(buffers.size, buffers, 0)
            if (program != 0) GLES32.glDeleteProgram(program)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        }
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        // The default EGLDisplay is shared with the application's renderer: never terminate it.
        buffers.fill(0)
        program = 0
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        display = EGL14.EGL_NO_DISPLAY
    }

    private fun eglError(operation: String) = "$operation failed: EGL 0x${EGL14.eglGetError().toString(16)}"

    private fun checkGl(operation: String) {
        val error = GLES32.glGetError()
        check(error == GLES32.GL_NO_ERROR) { "$operation failed: GL 0x${error.toString(16)}" }
    }
}
