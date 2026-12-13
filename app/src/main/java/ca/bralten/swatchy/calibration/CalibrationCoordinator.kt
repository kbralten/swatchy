package ca.bralten.swatchy.calibration

import android.graphics.Bitmap
import android.os.SystemClock
import ca.bralten.swatchy.camera.CameraController
import ca.bralten.swatchy.camera.CameraFrameData
import ca.bralten.swatchy.camera.LoadedDebugFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class CalibrationMode(val label: String, val dbValue: String) {
    NONE("Uncalibrated", "NONE"),
    FIXTURE("Fixture", "FIXTURE"),
    SAMPLE("Sample", "SAMPLE")
}

data class CalibrationUiState(
    val mode: CalibrationMode = CalibrationMode.FIXTURE,
    val activeProfile: CalibrationProfile = CalibrationProfile.IDENTITY,
    val hasValidCalibration: Boolean = false,
    val detectedCorners: FloatArray? = null,
    val detectedLayout: CardLayout = CardLayout.AUTO,
    val confidence: Float = 0f,
    val meanDeltaE: Float = 0f,
    val cardLost: Boolean = false,
    val sampleState: SampleModeState<Bitmap> = SampleModeState.IdleUncalibrated
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CalibrationUiState) return false
        return mode == other.mode &&
            activeProfile == other.activeProfile &&
            hasValidCalibration == other.hasValidCalibration &&
            ((detectedCorners == null && other.detectedCorners == null) ||
                (detectedCorners != null && other.detectedCorners != null && detectedCorners.contentEquals(other.detectedCorners))) &&
            detectedLayout == other.detectedLayout &&
            confidence == other.confidence &&
            meanDeltaE == other.meanDeltaE &&
            cardLost == other.cardLost &&
            sampleState == other.sampleState
    }

    override fun hashCode(): Int {
        var result = mode.hashCode()
        result = 31 * result + hasValidCalibration.hashCode()
        result = 31 * result + cardLost.hashCode()
        result = 31 * result + sampleState.hashCode()
        return result
    }
}

class CalibrationCoordinator(
    private val scope: CoroutineScope,
    private val cameraController: CameraController
) {
    private val dispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SingleThreadCalibrationDispatcher")
    }.asCoroutineDispatcher()

    private val smoother = ProfileSmoother(alpha = 0.25f)
    private val sampleMachine = SampleModeStateMachine<Bitmap>(lockTimeoutMs = 1500L)
    private var previousCalibratedBeforeManual: SampleModeState.CalibratedActive<Bitmap>? = null

    private val isProcessing = AtomicBoolean(false)
    @Volatile
    private var sourceEpoch = 0
    private var lastFixtureRunMs = 0L
    private var lastDetectedMs = 0L
    private var consecutiveMisses = 0
    private var sampleLockMonitorJob: Job? = null

    @Volatile
    var preferredLayout: CardLayout = CardLayout.AUTO

    private val _state = MutableStateFlow(CalibrationUiState())
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    fun setMode(newMode: CalibrationMode) {
        sampleLockMonitorJob?.cancel()
        smoother.reset()
        consecutiveMisses = 0
        lastDetectedMs = 0L

        if (newMode != CalibrationMode.SAMPLE) {
            val action = sampleMachine.reset()
            if (action == SampleModeAction.UnlockHardware && _state.value.mode == CalibrationMode.SAMPLE) {
                cameraController.setHardwareLock(false)
            }
        }

        _state.value = CalibrationUiState(
            mode = newMode,
            activeProfile = CalibrationProfile.IDENTITY,
            hasValidCalibration = false,
            sampleState = sampleMachine.state
        )
    }

    fun invalidateLiveStream() {
        sourceEpoch++
    }

    fun onLiveCameraFrame(frame: CameraFrameData, isPaused: Boolean) {
        if (isPaused) return
        if (_state.value.mode != CalibrationMode.FIXTURE) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastFixtureRunMs < 150L) return
        if (!isProcessing.compareAndSet(false, true)) return
        lastFixtureRunMs = now

        val epochAtDispatch = sourceEpoch
        val copyBuf = ByteBuffer.allocateDirect(frame.rgbaBuffer.remaining())
        copyBuf.put(frame.rgbaBuffer)
        copyBuf.rewind()
        val w = frame.width
        val h = frame.height
        val rot = frame.rotationDegrees

        scope.launch(dispatcher) {
            try {
                if (epochAtDispatch != sourceEpoch) return@launch
                val res = PatchyNative.detectAndSolve(copyBuf, w, h, rot, preferredLayout)
                if (epochAtDispatch == sourceEpoch && _state.value.mode == CalibrationMode.FIXTURE) {
                    applyFixtureResult(res)
                }
            } finally {
                isProcessing.set(false)
            }
        }
    }

    fun analyzeDebugFrameInFixtureMode(debugFrame: LoadedDebugFrame) {
        if (_state.value.mode != CalibrationMode.FIXTURE) return
        val epochAtDispatch = ++sourceEpoch

        val buf = ByteBuffer.allocateDirect(debugFrame.rgbaBuffer.capacity())
        debugFrame.rgbaBuffer.rewind()
        buf.put(debugFrame.rgbaBuffer)
        buf.rewind()
        debugFrame.rgbaBuffer.rewind()

        scope.launch(dispatcher) {
            smoother.reset()
            val res = PatchyNative.detectAndSolve(buf, debugFrame.width, debugFrame.height, 0, preferredLayout)
            if (epochAtDispatch == sourceEpoch && _state.value.mode == CalibrationMode.FIXTURE) {
                applyFixtureResult(res)
            }
        }
    }

    private fun applyFixtureResult(res: DetectionAndSolveResult) {
        val now = SystemClock.elapsedRealtime()
        val profile = res.profile
        if (res.detected && profile != null) {
            lastDetectedMs = now
            consecutiveMisses = 0
            val smoothed = smoother.update(profile, res.corners, res.sampledSrgb)
            _state.update {
                it.copy(
                    activeProfile = smoothed.profile,
                    hasValidCalibration = true,
                    detectedCorners = smoothed.corners,
                    detectedLayout = res.layout,
                    confidence = res.confidence,
                    meanDeltaE = smoothed.profile.meanDeltaEAfter,
                    cardLost = false
                )
            }
        } else {
            consecutiveMisses++
            val hadProfile = _state.value.hasValidCalibration
            val lost = hadProfile && consecutiveMisses >= 3 && (now - lastDetectedMs > 400L)
            _state.update {
                it.copy(cardLost = lost)
            }
        }
    }

    // --- Sample Mode Actions ---

    fun startSampleCard(debugFrame: LoadedDebugFrame?) {
        if (_state.value.mode != CalibrationMode.SAMPLE) return
        sampleLockMonitorJob?.cancel()

        val now = SystemClock.elapsedRealtime()
        val isDebug = debugFrame != null
        val action = sampleMachine.onStartSampleCard(now, isDebug)
        syncSampleState()

        when (action) {
            SampleModeAction.AssertHardwareLock -> {
                cameraController.setHardwareLock(true)
                sampleLockMonitorJob = scope.launch {
                    while (isActive) {
                        delay(50L)
                        val hw = cameraController.hardwareLockController.state.value
                        val tickAction = sampleMachine.onHardwareStatusTick(
                            aeLocked = hw.aeSettledLocked,
                            awbLocked = hw.awbSettledLocked,
                            nowMs = SystemClock.elapsedRealtime()
                        )
                        if (tickAction == SampleModeAction.GrabSettledFrame) {
                            syncSampleState()
                            cameraController.snapshotLockedSensorState()
                            requestLiveSettledFrame()
                            break
                        }
                    }
                }
            }
            SampleModeAction.GrabSettledFrame -> {
                if (debugFrame != null) {
                    runSampleDetectionOnDebugFrame(debugFrame)
                }
            }
            else -> Unit
        }
    }

    private fun requestLiveSettledFrame() {
        cameraController.requestOneShotSettledFrame { uprightBmp, rawBuf, w, h, rot ->
            sampleMachine.onSettledFrameCaptured()
            syncSampleState()

            scope.launch(dispatcher) {
                val res = PatchyNative.detectAndSolve(rawBuf, w, h, rot, preferredLayout)
                sampleMachine.onDetectionComplete(res, uprightBmp)
                applySampleMachineResult()
            }
        }
    }

    private fun runSampleDetectionOnDebugFrame(debugFrame: LoadedDebugFrame) {
        sampleMachine.onSettledFrameCaptured()
        syncSampleState()

        val buf = ByteBuffer.allocateDirect(debugFrame.rgbaBuffer.capacity())
        debugFrame.rgbaBuffer.rewind()
        buf.put(debugFrame.rgbaBuffer)
        buf.rewind()
        debugFrame.rgbaBuffer.rewind()

        val bmpCopy = debugFrame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        scope.launch(dispatcher) {
            val res = PatchyNative.detectAndSolve(buf, debugFrame.width, debugFrame.height, 0, preferredLayout)
            sampleMachine.onDetectionComplete(res, bmpCopy)
            applySampleMachineResult()
        }
    }

    fun openManualCornerAdjust(debugFrame: LoadedDebugFrame? = null) {
        val cur = sampleMachine.state
        previousCalibratedBeforeManual = cur as? SampleModeState.CalibratedActive<Bitmap>
        if (sampleMachine.onOpenManualCornerAdjust(null)) {
            syncSampleState()
            return
        }
        // If IdleUncalibrated, grab a frame first
        if (debugFrame != null) {
            val bmpCopy = debugFrame.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            if (sampleMachine.onOpenManualCornerAdjust(bmpCopy)) {
                syncSampleState()
            }
        } else {
            cameraController.setHardwareLock(true)
            cameraController.requestOneShotSettledFrame { uprightBmp, _, _, _, _ ->
                cameraController.snapshotLockedSensorState()
                sampleMachine.onOpenManualCornerAdjust(uprightBmp)
                syncSampleState()
            }
        }
    }

    fun submitManualCorners(corners: FloatArray) {
        val manualState = sampleMachine.state as? SampleModeState.ManualCornerAdjust<Bitmap> ?: return
        val bmp = manualState.settledFrame
        val buf = ByteBuffer.allocateDirect(bmp.byteCount)
        bmp.copyPixelsToBuffer(buf)
        buf.rewind()

        scope.launch(dispatcher) {
            val res = PatchyNative.solveWithManualCorners(
                rgbaBuffer = buf,
                width = bmp.width,
                height = bmp.height,
                rotationDegrees = 0,
                corners = corners,
                preferredLayout = preferredLayout
            )
            sampleMachine.onManualSolveComplete(res, bmp)
            previousCalibratedBeforeManual = null
            applySampleMachineResult()
        }
    }

    fun cancelManualCornerAdjust() {
        val action = sampleMachine.onCancelManualAdjust(previousCalibratedBeforeManual)
        previousCalibratedBeforeManual = null
        if (action == SampleModeAction.UnlockHardware) {
            cameraController.setHardwareLock(false)
        }
        applySampleMachineResult()
    }

    fun reSampleCard() {
        sampleLockMonitorJob?.cancel()
        previousCalibratedBeforeManual = null
        val action = sampleMachine.onReSampleCard()
        if (action == SampleModeAction.UnlockHardware) {
            cameraController.setHardwareLock(false)
        }
        _state.update {
            it.copy(
                activeProfile = CalibrationProfile.IDENTITY,
                hasValidCalibration = false,
                detectedCorners = null,
                detectedLayout = CardLayout.AUTO,
                confidence = 0f,
                meanDeltaE = 0f,
                cardLost = false,
                sampleState = sampleMachine.state
            )
        }
    }

    private fun applySampleMachineResult() {
        val st = sampleMachine.state
        if (st is SampleModeState.CalibratedActive<Bitmap>) {
            _state.update {
                it.copy(
                    activeProfile = st.profile,
                    hasValidCalibration = true,
                    detectedCorners = st.corners,
                    detectedLayout = st.layout,
                    confidence = 1f,
                    meanDeltaE = st.profile.meanDeltaEAfter,
                    cardLost = false,
                    sampleState = st
                )
            }
        } else {
            syncSampleState()
        }
    }

    private fun syncSampleState() {
        _state.update { it.copy(sampleState = sampleMachine.state) }
    }

    fun release() {
        sampleLockMonitorJob?.cancel()
        dispatcher.close()
    }
}
