package com.example.record

import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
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
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mesin perekam video terpotong di GPU:
 * VirtualDisplay -> SurfaceTexture -> OpenGL ES 2.0 (crop area) -> MediaCodec H.264 -> MediaMuxer.
 *
 * Tidak pernah menulis frame layar penuh ke file; hanya area yang dipilih yang dirender
 * ke surface input encoder pada 30 fps dengan ukuran genap tanpa memperbesar.
 */
class GlCropRecorderEngine(
    private val mediaProjection: MediaProjection,
    private val request: RecordRequest,
    private val muxerCoordinator: SharedMuxerCoordinator,
    private val startTimeNs: Long,
) {

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null
    private var drainThread: Thread? = null

    private var virtualDisplay: VirtualDisplay? = null
    private var surfaceTexture: SurfaceTexture? = null
    private var virtualSurface: Surface? = null
    private var videoEncoder: MediaCodec? = null
    private var encoderInputSurface: Surface? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var programId = 0
    private var textureId = 0
    private var aPositionLoc = -1
    private var aTexCoordLoc = -1
    private var uTexMatrixLoc = -1
    private var vertexBuffer: FloatBuffer? = null
    private var texCoordBuffer: FloatBuffer? = null
    private val stMatrix = FloatArray(16)

    private var outputWidth = 0
    private var outputHeight = 0
    private var lastFrameSwapNs = 0L
    private var hasReceivedFrame = false
    private val running = AtomicBoolean(false)

    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            val nowNs = System.nanoTime()
            if (hasReceivedFrame && nowNs - lastFrameSwapNs >= STATIC_KEEPALIVE_NS) {
                renderCurrentTexture(nowNs)
            }
            glHandler?.postDelayed(this, STATIC_KEEPALIVE_MS)
        }
    }

    fun start(): Result<Pair<Int, Int>> {
        if (!running.compareAndSet(false, true)) {
            return Result.success(outputWidth to outputHeight)
        }

        val initLatch = CountDownLatch(1)
        var initError: Throwable? = null

        val thread = HandlerThread("TangkapAreaGlRecord").also { it.start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            try {
                setupEncoderAndEgl()
                setupGlProgramAndQuad()
                setupSurfaceTextureAndVirtualDisplay(handler)
                startDrainThread()
                handler.postDelayed(keepAliveRunnable, STATIC_KEEPALIVE_MS)
            } catch (t: Throwable) {
                initError = t
                Log.e(LOG_TAG, "Gagal memulai GlCropRecorderEngine: ${t.message}", t)
                releaseOnGlThread()
                running.set(false)
            } finally {
                initLatch.countDown()
            }
        }

        val completed = initLatch.await(INIT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!completed) {
            stop()
            return Result.failure(IllegalStateException("Timeout saat menyiapkan encoder GL."))
        }
        val err = initError
        if (err != null) {
            stop()
            return Result.failure(err)
        }
        return Result.success(outputWidth to outputHeight)
    }

    fun stop() {
        if (!running.getAndSet(false) && glThread == null) return

        val handler = glHandler
        handler?.removeCallbacks(keepAliveRunnable)

        // Sinyal EOS ke encoder agar drain thread menutup stream H.264 dengan rapi
        runCatching { videoEncoder?.signalEndOfInputStream() }
        runCatching { drainThread?.join(DRAIN_JOIN_TIMEOUT_MS) }
        drainThread = null

        val thread = glThread
        if (handler != null && thread != null && thread.isAlive) {
            val releaseLatch = CountDownLatch(1)
            handler.post {
                releaseOnGlThread()
                releaseLatch.countDown()
            }
            releaseLatch.await(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } else {
            releaseOnGlThread()
        }

        runCatching { thread?.quitSafely() }
        runCatching { thread?.join(500L) }
        glThread = null
        glHandler = null
    }

    private fun setupEncoderAndEgl() {
        val cropW = request.cropRect.width().coerceAtLeast(2)
        val cropH = request.cropRect.height().coerceAtLeast(2)

        val encoder = createAvcEncoderForCrop(cropW, cropH)
        videoEncoder = encoder
        encoderInputSurface = encoder.createInputSurface()
        encoder.start()

        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
            error("Tidak dapat membuka EGL display.")
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            error("eglInitialize gagal.")
        }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0) ||
            configs[0] == null
        ) {
            error("Tidak ada konfigurasi EGL yang cocok.")
        }
        val eglConfig = configs[0]!!

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE,
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) {
            error("eglCreateContext gagal.")
        }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(
            eglDisplay,
            eglConfig,
            encoderInputSurface,
            surfaceAttribs,
            0,
        )
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            error("eglCreateWindowSurface gagal.")
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
            error("eglMakeCurrent gagal.")
        }
    }

    private fun createAvcEncoderForCrop(cropW: Int, cropH: Int): MediaCodec {
        val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val avcCodecInfo = codecList.codecInfos.firstOrNull { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MIME_AVC, ignoreCase = true) }
        }

        val caps = avcCodecInfo?.getCapabilitiesForType(MIME_AVC)?.videoCapabilities
        val size = if (caps != null) {
            var candidate = VideoSizeCalculator.computeTargetVideoSize(
                cropWidth = cropW,
                cropHeight = cropH,
                minSupportedWidth = caps.supportedWidths.lower,
                maxSupportedWidth = caps.supportedWidths.upper,
                minSupportedHeight = caps.supportedHeights.lower,
                maxSupportedHeight = caps.supportedHeights.upper,
                widthAlignment = caps.widthAlignment,
                heightAlignment = caps.heightAlignment,
            )
            // Jika kombinasi tertentu ditolak encoder, turunkan ukuran bertahap tanpa memperbesar
            var guard = 0
            while (!caps.isSizeSupported(candidate.first, candidate.second) && guard < 12) {
                val shrunkW = (candidate.first * 0.85f).toInt()
                val shrunkH = (candidate.second * 0.85f).toInt()
                candidate = VideoSizeCalculator.computeTargetVideoSize(
                    cropWidth = shrunkW,
                    cropHeight = shrunkH,
                    minSupportedWidth = caps.supportedWidths.lower,
                    maxSupportedWidth = caps.supportedWidths.upper,
                    minSupportedHeight = caps.supportedHeights.lower,
                    maxSupportedHeight = caps.supportedHeights.upper,
                    widthAlignment = caps.widthAlignment,
                    heightAlignment = caps.heightAlignment,
                )
                guard++
            }
            candidate
        } else {
            VideoSizeCalculator.computeTargetVideoSize(
                cropWidth = cropW,
                cropHeight = cropH,
                minSupportedWidth = 64,
                maxSupportedWidth = 1920,
                minSupportedHeight = 64,
                maxSupportedHeight = 1920,
                widthAlignment = 2,
                heightAlignment = 2,
            )
        }

        outputWidth = size.first
        outputHeight = size.second

        val format = MediaFormat.createVideoFormat(MIME_AVC, outputWidth, outputHeight).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, VideoSizeCalculator.computeVideoBitrate(outputWidth, outputHeight))
            setInteger(MediaFormat.KEY_FRAME_RATE, TARGET_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
        }

        val codec = if (avcCodecInfo != null) {
            runCatching { MediaCodec.createByCodecName(avcCodecInfo.name) }
                .getOrElse { MediaCodec.createEncoderByType(MIME_AVC) }
        } else {
            MediaCodec.createEncoderByType(MIME_AVC)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        return codec
    }

    private fun setupGlProgramAndQuad() {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vertexShader)
            GLES20.glAttachShader(prog, fragmentShader)
            GLES20.glLinkProgram(prog)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] == 0) {
                val msg = GLES20.glGetProgramInfoLog(prog)
                GLES20.glDeleteProgram(prog)
                error("Gagal link shader GL: $msg")
            }
        }
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")

        val quadCoords = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f,
        )
        vertexBuffer = ByteBuffer.allocateDirect(quadCoords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(quadCoords)
                position(0)
            }

        val srcW = request.sourceWidth.coerceAtLeast(1).toFloat()
        val srcH = request.sourceHeight.coerceAtLeast(1).toFloat()
        val safeCrop = Rect(
            request.cropRect.left.coerceIn(0, request.sourceWidth - 1),
            request.cropRect.top.coerceIn(0, request.sourceHeight - 1),
            request.cropRect.right.coerceIn(1, request.sourceWidth),
            request.cropRect.bottom.coerceIn(1, request.sourceHeight),
        )

        val uLeft = safeCrop.left / srcW
        val uRight = safeCrop.right / srcW
        // Koordinat tekstur SurfaceTexture memiliki origin bawah-kiri sebelum transform matrix
        val vBottom = 1f - (safeCrop.bottom / srcH)
        val vTop = 1f - (safeCrop.top / srcH)

        val texCoords = floatArrayOf(
            uLeft, vBottom,
            uRight, vBottom,
            uLeft, vTop,
            uRight, vTop,
        )
        texCoordBuffer = ByteBuffer.allocateDirect(texCoords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(texCoords)
                position(0)
            }

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun setupSurfaceTextureAndVirtualDisplay(handler: Handler) {
        val tex = SurfaceTexture(textureId).apply {
            setDefaultBufferSize(request.sourceWidth, request.sourceHeight)
            setOnFrameAvailableListener(
                { st ->
                    if (!running.get()) return@setOnFrameAvailableListener
                    runCatching {
                        st.updateTexImage()
                        st.getTransformMatrix(stMatrix)
                        hasReceivedFrame = true
                        val nowNs = System.nanoTime()
                        if (lastFrameSwapNs == 0L || nowNs - lastFrameSwapNs >= MIN_FRAME_INTERVAL_NS) {
                            renderCurrentTexture(nowNs)
                        }
                    }.onFailure {
                        Log.w(LOG_TAG, "Gagal update frame SurfaceTexture: ${it.message}")
                    }
                },
                handler,
            )
        }
        surfaceTexture = tex
        val surface = Surface(tex)
        virtualSurface = surface

        virtualDisplay = mediaProjection.createVirtualDisplay(
            "TangkapAreaRecord",
            request.sourceWidth,
            request.sourceHeight,
            request.densityDpi.coerceAtLeast(160),
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            handler,
        )
    }

    private fun renderCurrentTexture(nowNs: Long) {
        if (!running.get() || eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) return

        lastFrameSwapNs = nowNs
        GLES20.glViewport(0, 0, outputWidth, outputHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, stMatrix, 0)

        vertexBuffer?.position(0)
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer?.position(0)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        val ptsNs = (nowNs - startTimeNs).coerceAtLeast(0L)
        EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun startDrainThread() {
        val encoder = videoEncoder ?: return
        drainThread = Thread(
            {
                val bufferInfo = MediaCodec.BufferInfo()
                var postStopTryAgainCount = 0
                while (true) {
                    val outIndex = try {
                        encoder.dequeueOutputBuffer(bufferInfo, DRAIN_TIMEOUT_US)
                    } catch (t: Throwable) {
                        Log.w(LOG_TAG, "dequeueOutputBuffer video berhenti: ${t.message}")
                        break
                    }

                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!running.get()) {
                                postStopTryAgainCount++
                                if (postStopTryAgainCount >= 120) {
                                    break
                                }
                            }
                        }

                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            muxerCoordinator.addVideoTrack(encoder.outputFormat)
                        }

                        outIndex >= 0 -> {
                            val outBuffer = encoder.getOutputBuffer(outIndex)
                            if (outBuffer != null) {
                                muxerCoordinator.writeVideoSample(outBuffer, bufferInfo)
                            }
                            encoder.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            },
            "TangkapAreaVideoDrain",
        ).apply { start() }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val msg = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("Gagal compile shader GL: $msg")
        }
        return shader
    }

    private fun releaseOnGlThread() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { virtualSurface?.release() }
        virtualSurface = null
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null

        if (programId != 0) {
            runCatching { GLES20.glDeleteProgram(programId) }
            programId = 0
        }
        if (textureId != 0) {
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0) }
            textureId = 0
        }

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglReleaseThread() }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }

        runCatching { encoderInputSurface?.release() }
        encoderInputSurface = null
        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaRecord"
        private const val MIME_AVC = "video/avc"
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        private const val TARGET_FPS = 30
        private const val MIN_FRAME_INTERVAL_NS = 28_000_000L // ~30 fps dengan toleransi jitter
        private const val STATIC_KEEPALIVE_NS = 120_000_000L
        private const val STATIC_KEEPALIVE_MS = 100L
        private const val I_FRAME_INTERVAL_SEC = 1

        private const val DRAIN_TIMEOUT_US = 10_000L
        private const val INIT_TIMEOUT_MS = 4_000L
        private const val DRAIN_JOIN_TIMEOUT_MS = 2_000L
        private const val RELEASE_TIMEOUT_MS = 1_500L

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """
    }
}
