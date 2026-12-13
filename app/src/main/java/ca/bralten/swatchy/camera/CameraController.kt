package ca.bralten.swatchy.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.os.Looper
import android.util.Size
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class CameraFrameData(
    val rgbaBuffer: ByteBuffer,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int
)

class CameraController(
    private val context: Context,
    val hardwareLockController: HardwareLockController
) {
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SwatchyAnalysisThread")
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var boundSurfaceTexture: SurfaceTexture? = null
    private var boundLifecycleOwner: LifecycleOwner? = null
    private var isBound = false
    private val bindGeneration = AtomicInteger(0)

    @Volatile
    private var frameConsumer: ((CameraFrameData) -> Unit)? = null

    @Volatile
    private var reusableBuffer: ByteBuffer? = null

    @Volatile
    private var oneShotSettledCallback: ((Bitmap, ByteBuffer, Int, Int, Int) -> Unit)? = null

    fun setFrameConsumer(consumer: ((CameraFrameData) -> Unit)?) {
        frameConsumer = consumer
    }

    fun requestOneShotSettledFrame(callback: (Bitmap, ByteBuffer, Int, Int, Int) -> Unit) {
        oneShotSettledCallback = callback
    }

    fun bind(
        lifecycleOwner: LifecycleOwner,
        surfaceTexture: SurfaceTexture,
        onResolutionKnown: (width: Int, height: Int) -> Unit
    ) {
        val gen = bindGeneration.incrementAndGet()
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            if (gen != bindGeneration.get()) return@addListener
            if (lifecycleOwner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@addListener
            if (isBound && boundSurfaceTexture === surfaceTexture && boundLifecycleOwner === lifecycleOwner) {
                return@addListener
            }
            val provider = providerFuture.get()
            cameraProvider = provider
            bindInternal(provider, lifecycleOwner, surfaceTexture, onResolutionKnown)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bindInternal(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        surfaceTexture: SurfaceTexture,
        onResolutionKnown: (width: Int, height: Int) -> Unit
    ) {
        provider.unbindAll()

        val previewSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(1440, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()

        val previewBuilder = Preview.Builder()
            .setResolutionSelector(previewSelector)
        hardwareLockController.attachToBuilder(previewBuilder)
        val preview = previewBuilder.build()

        preview.setSurfaceProvider { request ->
            val res = request.resolution
            surfaceTexture.setDefaultBufferSize(res.width, res.height)
            onResolutionKnown(res.width, res.height)
            val surface = Surface(surfaceTexture)
            request.provideSurface(surface, ContextCompat.getMainExecutor(context)) {
                surface.release()
            }
        }

        val analysisSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(
                ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(analysisSelector)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
            handleAnalysisFrame(imageProxy)
        }

        val camera = provider.bindToLifecycle(
            lifecycleOwner,
            CameraSelector.DEFAULT_BACK_CAMERA,
            preview,
            analysis
        )
        activeCamera = camera
        boundSurfaceTexture = surfaceTexture
        boundLifecycleOwner = lifecycleOwner
        isBound = true
        hardwareLockController.inspectCapabilities(camera.cameraInfo)
        hardwareLockController.restoreOnWake(camera.cameraControl)
    }

    fun sleep() {
        bindGeneration.incrementAndGet()
        val action = Runnable {
            cameraProvider?.unbindAll()
            activeCamera = null
            boundSurfaceTexture = null
            boundLifecycleOwner = null
            isBound = false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run()
        } else {
            ContextCompat.getMainExecutor(context).execute(action)
        }
    }

    fun setHardwareLock(locked: Boolean) {
        val cam = activeCamera ?: return
        if (locked) {
            hardwareLockController.setLockedAndStabilized(cam.cameraControl)
        } else {
            hardwareLockController.setAutoUnlocked(cam.cameraControl)
        }
    }

    fun snapshotLockedSensorState(): HardwareLockSnapshot? {
        return hardwareLockController.snapshotCurrentLockedValues()
    }

    fun isCameraBound(): Boolean = isBound

    fun release() {
        sleep()
        analysisExecutor.shutdown()
    }

    private fun handleAnalysisFrame(image: ImageProxy) {
        try {
            val plane = image.planes[0]
            val width = image.width
            val height = image.height
            val rot = image.imageInfo.rotationDegrees
            val rowStride = plane.rowStride
            val srcBuf = plane.buffer
            srcBuf.rewind()

            val neededBytes = width * height * 4
            val direct = ensureDirectBuffer(neededBytes)
            direct.clear()

            if (rowStride == width * 4) {
                direct.put(srcBuf)
            } else {
                val rowBytes = ByteArray(width * 4)
                for (y in 0 until height) {
                    srcBuf.position(y * rowStride)
                    srcBuf.get(rowBytes, 0, width * 4)
                    direct.put(rowBytes)
                }
            }
            direct.rewind()

            val oneShot = oneShotSettledCallback
            if (oneShot != null) {
                oneShotSettledCallback = null
                val copyBuf = ByteBuffer.allocateDirect(neededBytes)
                copyBuf.put(direct)
                copyBuf.rewind()
                direct.rewind()

                val rawBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                rawBmp.copyPixelsFromBuffer(copyBuf)
                copyBuf.rewind()

                val uprightBmp = if (rot != 0) {
                    val m = Matrix().apply { postRotate(rot.toFloat()) }
                    val r = Bitmap.createBitmap(rawBmp, 0, 0, rawBmp.width, rawBmp.height, m, true)
                    if (r !== rawBmp) rawBmp.recycle()
                    r
                } else {
                    rawBmp
                }
                oneShot(uprightBmp, copyBuf, width, height, rot)
            }

            frameConsumer?.invoke(
                CameraFrameData(
                    rgbaBuffer = direct,
                    width = width,
                    height = height,
                    rotationDegrees = rot
                )
            )
        } finally {
            image.close()
        }
    }

    private fun ensureDirectBuffer(sizeBytes: Int): ByteBuffer {
        val cur = reusableBuffer
        if (cur != null && cur.capacity() >= sizeBytes) {
            return cur
        }
        return ByteBuffer.allocateDirect(sizeBytes).also { reusableBuffer = it }
    }
}
