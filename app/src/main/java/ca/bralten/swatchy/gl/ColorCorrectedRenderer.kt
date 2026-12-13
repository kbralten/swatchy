package ca.bralten.swatchy.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import ca.bralten.swatchy.calibration.CalibrationProfile
import ca.bralten.swatchy.calibration.PatchyNative
import ca.bralten.swatchy.calibration.ReticleSample
import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.ReticleMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PauseCaptureData(
    val correctedSample: ReticleSample,
    val rawSample: ReticleSample,
    val sampleImageRect: FloatArray,
    val cleanBitmap: Bitmap
)

data class PausedResampleData(
    val correctedSample: ReticleSample,
    val rawSample: ReticleSample,
    val sampleImageRect: FloatArray
)

class ColorCorrectedView(
    context: Context,
    private val onSurfaceTextureAvailable: (SurfaceTexture) -> Unit,
    private val onViewportChanged: (ViewportTransform) -> Unit,
    private val onReticleSampled: (ReticleSample) -> Unit
) : GLSurfaceView(context) {

    val renderer: ColorCorrectedRenderer

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        renderer = ColorCorrectedRenderer(
            requestRender = { requestRender() },
            onSurfaceTextureReady = onSurfaceTextureAvailable,
            onViewportChanged = onViewportChanged,
            onReticleSampled = onReticleSampled
        )
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }
}

class ColorCorrectedRenderer(
    private val requestRender: () -> Unit,
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onViewportChanged: (ViewportTransform) -> Unit,
    private val onReticleSampled: (ReticleSample) -> Unit
) : GLSurfaceView.Renderer {

    private var oesProgram: ShaderProgram? = null
    private var tex2dProgram: ShaderProgram? = null
    private var blitProgram: ShaderProgram? = null

    private var oesTexId = 0
    private var debugTexId = 0
    private var toneLutTexId = 0
    private var surfaceTexture: SurfaceTexture? = null

    // Corrected FBO
    private var correctedFboId = 0
    private var correctedFboTexId = 0
    private var fboWidth = 1080
    private var fboHeight = 1440

    // Raw FBO (only rendered on pause capture)
    private var rawFboId = 0
    private var rawFboTexId = 0

    // Small 32x32 readback FBO for reticle & 320x426 thumbnail FBO
    private var readbackFboId = 0
    private var readbackTexId = 0
    private var thumbFboId = 0
    private var thumbTexId = 0

    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val flipYMatrix = FloatArray(16).apply {
        Matrix.setIdentityM(this, 0)
        Matrix.translateM(this, 0, 0f, 1f, 0f)
        Matrix.scaleM(this, 0, 1f, -1f, 1f)
    }

    private val fullQuadPos: FloatBuffer = floatBufferOf(
        -1f, -1f,
         1f, -1f,
        -1f,  1f,
         1f,  1f
    )
    private val fullQuadUv: FloatBuffer = floatBufferOf(
        0f, 0f,
        1f, 0f,
        0f, 1f,
        1f, 1f
    )
    private val dynamicPos: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val dynamicUv: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private val readbackBuffer: ByteBuffer = ByteBuffer.allocateDirect(32 * 32 * 4)
    private var thumbWidth = 0
    private var thumbHeight = 0
    private var thumbReadbackBuffer: ByteBuffer? = null

    @Volatile
    private var viewWidth = 1
    @Volatile
    private var viewHeight = 1
    @Volatile
    private var sourceUprightW = 1080
    @Volatile
    private var sourceUprightH = 1440
    @Volatile
    private var isDebugPhotoMode = false
    @Volatile
    private var pendingDebugBitmap: Bitmap? = null
    private val hasNewCameraFrame = AtomicBoolean(false)
    @Volatile
    private var isPaused = false
    @Volatile
    private var activeProfile: CalibrationProfile = CalibrationProfile.IDENTITY
    @Volatile
    private var applyToneCurve = true
    @Volatile
    private var correctionStrength = 1.0f
    @Volatile
    private var profileDirty = true
    @Volatile
    private var lutDirty = true
    @Volatile
    private var reticleDirty = true
    @Volatile
    private var reticleMode = ReticleMode.PINPOINT
    @Volatile
    private var pinpointSize = PinpointSizeOption.PX_7
    @Volatile
    private var reticleNormX = 0.5f
    @Volatile
    private var reticleNormY = 0.5f
    @Volatile
    private var lastSampleTimeMs = 0L
    @Volatile
    private var currentViewportTransform = ViewportTransform()

    @Volatile
    private var pendingPauseCapture: ((PauseCaptureData) -> Unit)? = null
    @Volatile
    private var pendingPausedResample: ((PausedResampleData) -> Unit)? = null

    fun setCameraResolution(uprightW: Int, uprightH: Int) {
        if (uprightW <= 0 || uprightH <= 0) return
        sourceUprightW = uprightW
        sourceUprightH = uprightH
        updateViewportTransform()
        requestRender()
    }

    fun setDebugBitmap(bitmap: Bitmap?) {
        if (bitmap == null) {
            isDebugPhotoMode = false
            pendingDebugBitmap = null
        } else {
            isDebugPhotoMode = true
            pendingDebugBitmap = bitmap
            sourceUprightW = bitmap.width
            sourceUprightH = bitmap.height
            updateViewportTransform()
        }
        profileDirty = true
        reticleDirty = true
        requestRender()
    }

    fun setProfile(profile: CalibrationProfile, applyTone: Boolean, strength: Float) {
        activeProfile = profile
        applyToneCurve = applyTone
        correctionStrength = strength
        lutDirty = true
        profileDirty = true
        reticleDirty = true
        requestRender()
    }

    fun setPaused(paused: Boolean) {
        isPaused = paused
        requestRender()
    }

    fun setReticleConfig(mode: ReticleMode, pinpoint: PinpointSizeOption) {
        reticleMode = mode
        pinpointSize = pinpoint
        reticleDirty = true
        requestRender()
    }

    fun setReticlePosition(normX: Float, normY: Float) {
        reticleNormX = normX.coerceIn(0f, 1f)
        reticleNormY = normY.coerceIn(0f, 1f)
        reticleDirty = true
        requestRender()
    }

    fun capturePauseData(callback: (PauseCaptureData) -> Unit) {
        pendingPauseCapture = callback
        requestRender()
    }

    fun capturePausedResample(callback: (PausedResampleData) -> Unit) {
        pendingPausedResample = callback
        requestRender()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.07f, 0.07f, 0.08f, 1f)

        oesProgram = ShaderProgram(ShaderProgram.QUAD_VERTEX_SHADER, ShaderProgram.OES_STAGE4_FRAGMENT_SHADER)
        tex2dProgram = ShaderProgram(ShaderProgram.QUAD_VERTEX_SHADER, ShaderProgram.TEX2D_STAGE4_FRAGMENT_SHADER)
        blitProgram = ShaderProgram(ShaderProgram.BLIT_VERTEX_SHADER, ShaderProgram.BLIT_FRAGMENT_SHADER)

        val texIds = IntArray(3)
        GLES30.glGenTextures(3, texIds, 0)
        oesTexId = texIds[0]
        debugTexId = texIds[1]
        toneLutTexId = texIds[2]

        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, debugTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, toneLutTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        createOrResizeFbos(fboWidth, fboHeight)
        createUtilityFbos()
        lutDirty = true

        surfaceTexture?.setOnFrameAvailableListener(null)
        surfaceTexture?.release()
        hasNewCameraFrame.set(false)

        val st = SurfaceTexture(oesTexId)
        st.setOnFrameAvailableListener {
            hasNewCameraFrame.set(true)
            if (!isPaused && !isDebugPhotoMode) {
                requestRender()
            }
        }
        surfaceTexture = st
        onSurfaceTextureReady(st)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = max(1, width)
        viewHeight = max(1, height)
        updateViewportTransform()
    }

    override fun onDrawFrame(gl: GL10?) {
        val st = surfaceTexture
        if (st != null && !isPaused && !isDebugPhotoMode && hasNewCameraFrame.getAndSet(false)) {
            try {
                st.updateTexImage()
                st.getTransformMatrix(texMatrix)
            } catch (_: RuntimeException) {
                // SurfaceTexture may be detached/released during surface recreation
            }
        }

        val dbgBmp = pendingDebugBitmap
        if (dbgBmp != null) {
            pendingDebugBitmap = null
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, debugTexId)
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, dbgBmp, 0)
            profileDirty = true
        }

        ensureFboMatchesSource()

        if (lutDirty) {
            uploadToneLut(activeProfile.toneLut)
            lutDirty = false
        }

        val pauseCb = pendingPauseCapture
        val shouldRenderPass1 = (!isPaused && (!isDebugPhotoMode || profileDirty)) || (pauseCb != null)
        if (shouldRenderPass1) {
            renderStage4ToFbo(correctedFboId, correctionStrength)
            profileDirty = false
        }

        if (pauseCb != null) {
            pendingPauseCapture = null
            renderStage4ToFbo(rawFboId, 0f)
            val uvRect = computeReticleFboUvRect()
            val imageRect = ViewportTransform.fboUvRectToImageNormRect(uvRect)
            val correctedSample = readReticleFromFbo(correctedFboTexId, uvRect)
            val rawSample = readReticleFromFbo(rawFboTexId, uvRect)
            val cleanBmp = captureCleanBitmap(correctedFboTexId)
            pauseCb(PauseCaptureData(correctedSample, rawSample, imageRect, cleanBmp))
        }

        val resampleCb = pendingPausedResample
        if (resampleCb != null) {
            pendingPausedResample = null
            val uvRect = computeReticleFboUvRect()
            val imageRect = ViewportTransform.fboUvRectToImageNormRect(uvRect)
            val correctedSample = readReticleFromFbo(correctedFboTexId, uvRect)
            val rawSample = readReticleFromFbo(rawFboTexId, uvRect)
            resampleCb(PausedResampleData(correctedSample, rawSample, imageRect))
        }

        // Pass 2: blit correctedFboTexId to screen
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        val vt = currentViewportTransform
        val x0 = (vt.offsetX / viewWidth) * 2f - 1f
        val x1 = ((vt.offsetX + vt.drawnWidth) / viewWidth) * 2f - 1f
        val yTop = 1f - (vt.offsetY / viewHeight) * 2f
        val yBottom = 1f - ((vt.offsetY + vt.drawnHeight) / viewHeight) * 2f

        dynamicPos.clear()
        dynamicPos.put(floatArrayOf(x0, yBottom, x1, yBottom, x0, yTop, x1, yTop)).position(0)

        val prog = blitProgram ?: return
        prog.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, correctedFboTexId)
        GLES30.glUniform1i(prog.uniformLocation("uTex"), 0)

        drawQuad(dynamicPos, fullQuadUv)

        // Throttled live reticle sampling (~15 Hz) or immediate update when dirty (even while paused)
        val now = System.currentTimeMillis()
        if (reticleDirty || (!isPaused && now - lastSampleTimeMs >= 66L)) {
            lastSampleTimeMs = now
            reticleDirty = false
            val sample = readReticleFromFbo(correctedFboTexId)
            onReticleSampled(sample)
        }
    }

    private fun renderStage4ToFbo(targetFboId: Int, strength: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFboId)
        GLES30.glViewport(0, 0, fboWidth, fboHeight)

        val prog = (if (isDebugPhotoMode) tex2dProgram else oesProgram) ?: return
        prog.use()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (isDebugPhotoMode) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, debugTexId)
            GLES30.glUniformMatrix4fv(prog.uniformLocation("uTexMatrix"), 1, false, flipYMatrix, 0)
        } else {
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES30.glUniformMatrix4fv(prog.uniformLocation("uTexMatrix"), 1, false, texMatrix, 0)
        }
        GLES30.glUniform1i(prog.uniformLocation("uSourceTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, toneLutTexId)
        GLES30.glUniform1i(prog.uniformLocation("uToneLut"), 1)

        val wb = activeProfile.whiteBalance
        GLES30.glUniform3f(prog.uniformLocation("uWhiteBalance"), wb[0], wb[1], wb[2])

        // Pack row-major CCM into column-major order for GLSL mat3 with transpose = false
        val m = activeProfile.ccm
        val colMajor = floatArrayOf(
            m[0], m[3], m[6],
            m[1], m[4], m[7],
            m[2], m[5], m[8]
        )
        GLES30.glUniformMatrix3fv(prog.uniformLocation("uCcm"), 1, false, colMajor, 0)
        GLES30.glUniform1i(prog.uniformLocation("uApplyToneCurve"), if (applyToneCurve) 1 else 0)
        GLES30.glUniform1f(prog.uniformLocation("uStrength"), strength)

        drawQuad(fullQuadPos, fullQuadUv)
    }

    private fun computeReticleFboUvRect(): FloatArray {
        val vt = currentViewportTransform
        val cx = reticleNormX
        val cy = reticleNormY
        return when (reticleMode) {
            ReticleMode.PINPOINT -> {
                val sidePx = when (pinpointSize) {
                    PinpointSizeOption.PX_7 -> 7f
                    PinpointSizeOption.PCT_05 -> max(5f, 0.005f * min(vt.viewWidth, vt.viewHeight))
                }
                val halfW = (sidePx * 0.5f) / max(1, vt.viewWidth)
                val halfH = (sidePx * 0.5f) / max(1, vt.viewHeight)
                vt.viewNormRectToFboUvRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            }
            ReticleMode.AREA -> {
                val sidePx = min(vt.viewWidth, vt.viewHeight) / 3f
                val halfW = (sidePx * 0.5f) / max(1, vt.viewWidth)
                val halfH = (sidePx * 0.5f) / max(1, vt.viewHeight)
                vt.viewNormRectToFboUvRect(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            }
        }
    }

    private fun readReticleFromFbo(
        sourceTexId: Int,
        uvRect: FloatArray = computeReticleFboUvRect()
    ): ReticleSample {
        val sampleDim = if (reticleMode == ReticleMode.PINPOINT) 7 else 32
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFboId)
        GLES30.glViewport(0, 0, sampleDim, sampleDim)

        val prog = blitProgram ?: return ReticleSample(0f, 0f, 0f, 0f)
        prog.use()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexId)
        GLES30.glUniform1i(prog.uniformLocation("uTex"), 0)

        val u0 = uvRect[0]
        val v0 = uvRect[1]
        val u1 = uvRect[2]
        val v1 = uvRect[3]
        dynamicUv.clear()
        dynamicUv.put(floatArrayOf(u0, v0, u1, v0, u0, v1, u1, v1)).position(0)
        drawQuad(fullQuadPos, dynamicUv)

        readbackBuffer.clear()
        GLES30.glReadPixels(0, 0, sampleDim, sampleDim, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, readbackBuffer)
        readbackBuffer.rewind()
        return PatchyNative.aggregateReticleRgba(readbackBuffer, sampleDim * sampleDim)
    }

    private fun captureCleanBitmap(sourceTexId: Int): Bitmap {
        val maxDim = 1080
        val w = fboWidth.coerceAtLeast(16)
        val h = fboHeight.coerceAtLeast(16)
        val scale = if (max(w, h) > maxDim) maxDim.toFloat() / max(w, h).toFloat() else 1f
        val tw = (w * scale).roundToInt().coerceAtLeast(16)
        val th = (h * scale).roundToInt().coerceAtLeast(16)

        ensureCaptureFbo(tw, th)
        val buf = thumbReadbackBuffer!!

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFboId)
        GLES30.glViewport(0, 0, tw, th)

        val prog = blitProgram
        if (prog != null) {
            prog.use()
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexId)
            GLES30.glUniform1i(prog.uniformLocation("uTex"), 0)

            // Flip Y in UV so readPixels yields upright Bitmap directly
            dynamicUv.clear()
            dynamicUv.put(floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)).position(0)
            drawQuad(fullQuadPos, dynamicUv)

            buf.clear()
            GLES30.glReadPixels(0, 0, tw, th, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
        }

        val bmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        if (prog != null) {
            bmp.copyPixelsFromBuffer(buf)
        }
        return bmp
    }

    private fun ensureCaptureFbo(tw: Int, th: Int) {
        if (tw == thumbWidth && th == thumbHeight && thumbReadbackBuffer != null) return
        thumbWidth = tw
        thumbHeight = th
        thumbReadbackBuffer = ByteBuffer.allocateDirect(tw * th * 4)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, thumbTexId)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, tw, th, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFboId)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, thumbTexId, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun uploadToneLut(lut: FloatArray) {
        val bytes = ByteBuffer.allocateDirect(256).apply {
            for (i in 0 until 256) {
                put((lut[i].coerceIn(0f, 1f) * 255f).roundToInt().toByte())
            }
            rewind()
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, toneLutTexId)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_R8,
            256,
            1,
            0,
            GLES30.GL_RED,
            GLES30.GL_UNSIGNED_BYTE,
            bytes
        )
    }

    private fun ensureFboMatchesSource() {
        val maxDim = 1440
        val w = sourceUprightW.coerceAtLeast(16)
        val h = sourceUprightH.coerceAtLeast(16)
        val scale = if (max(w, h) > maxDim) maxDim.toFloat() / max(w, h).toFloat() else 1f
        val targetW = (w * scale).roundToInt().coerceAtLeast(16)
        val targetH = (h * scale).roundToInt().coerceAtLeast(16)
        if (targetW != fboWidth || targetH != fboHeight) {
            createOrResizeFbos(targetW, targetH)
        }
    }

    private fun createOrResizeFbos(w: Int, h: Int) {
        fboWidth = w
        fboHeight = h

        if (correctedFboId != 0) {
            GLES30.glDeleteFramebuffers(2, intArrayOf(correctedFboId, rawFboId), 0)
            GLES30.glDeleteTextures(2, intArrayOf(correctedFboTexId, rawFboTexId), 0)
        }

        val fbos = IntArray(2)
        val texs = IntArray(2)
        GLES30.glGenFramebuffers(2, fbos, 0)
        GLES30.glGenTextures(2, texs, 0)
        correctedFboId = fbos[0]; correctedFboTexId = texs[0]
        rawFboId = fbos[1]; rawFboTexId = texs[1]

        for (i in 0 until 2) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texs[i])
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbos[i])
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texs[i], 0)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun createUtilityFbos() {
        val fbos = IntArray(2)
        val texs = IntArray(2)
        GLES30.glGenFramebuffers(2, fbos, 0)
        GLES30.glGenTextures(2, texs, 0)
        readbackFboId = fbos[0]; readbackTexId = texs[0]
        thumbFboId = fbos[1]; thumbTexId = texs[1]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, readbackTexId)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 32, 32, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, readbackFboId)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, readbackTexId, 0)

        thumbWidth = 0
        thumbHeight = 0
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, thumbTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun drawQuad(pos: FloatBuffer, uv: FloatBuffer) {
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, pos)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 0, uv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    private fun updateViewportTransform() {
        val vt = ViewportTransform.compute(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            imageWidth = sourceUprightW,
            imageHeight = sourceUprightH,
            centerCrop = !isDebugPhotoMode
        )
        currentViewportTransform = vt
        onViewportChanged(vt)
    }

    private fun floatBufferOf(vararg floats: Float): FloatBuffer {
        return ByteBuffer.allocateDirect(floats.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(floats)
                position(0)
            }
    }
}
