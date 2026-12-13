package ca.bralten.swatchy.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.TonemapCurve
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraInfo
import androidx.camera.core.ExtendableBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.pow

data class HardwareLockSnapshot(
    val exposureTimeNs: Long,
    val sensitivityIso: Int,
    val frameDurationNs: Long,
    val colorCorrectionGains: RggbChannelVector?,
    val colorCorrectionTransform: ColorSpaceTransform?
)

data class HardwareCameraState(
    val lockRequested: Boolean = false,
    val aeSettledLocked: Boolean = false,
    val awbSettledLocked: Boolean = false,
    val aeState: Int = CaptureResult.CONTROL_AE_STATE_INACTIVE,
    val awbState: Int = CaptureResult.CONTROL_AWB_STATE_INACTIVE,
    val supportsManualSensor: Boolean = false,
    val snapshot: HardwareLockSnapshot? = null
)

@OptIn(ExperimentalCamera2Interop::class)
class HardwareLockController {

    private val _state = MutableStateFlow(HardwareCameraState())
    val state: StateFlow<HardwareCameraState> = _state.asStateFlow()

    @Volatile
    private var availableTonemapModes: IntArray = intArrayOf()

    @Volatile
    private var supportsManualSensor: Boolean = false

    @Volatile
    private var supportsManualPostProc: Boolean = false

    @Volatile
    private var lastCapturedSnapshot: HardwareLockSnapshot? = null

    private val srgbLinearizedTonemapCurve: TonemapCurve by lazy {
        // 16-point linear-ish curve approximating sRGB transfer to prevent dynamic HDR+ tone shifts
        val pts = FloatArray(32)
        for (i in 0 until 16) {
            val x = i / 15f
            val y = if (x <= 0.0031308f) 12.92f * x else (1.055f * x.pow(1f / 2.4f) - 0.055f).coerceIn(0f, 1f)
            pts[i * 2] = x
            pts[i * 2 + 1] = y
        }
        TonemapCurve(pts, pts, pts)
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val aeState = result.get(CaptureResult.CONTROL_AE_STATE) ?: CaptureResult.CONTROL_AE_STATE_INACTIVE
            val awbState = result.get(CaptureResult.CONTROL_AWB_STATE) ?: CaptureResult.CONTROL_AWB_STATE_INACTIVE
            val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
            val dur = result.get(CaptureResult.SENSOR_FRAME_DURATION) ?: 33_333_333L
            val gains = result.get(CaptureResult.COLOR_CORRECTION_GAINS)
            val transform = result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)

            if (exp > 0L && iso > 0) {
                lastCapturedSnapshot = HardwareLockSnapshot(
                    exposureTimeNs = exp,
                    sensitivityIso = iso,
                    frameDurationNs = dur,
                    colorCorrectionGains = gains,
                    colorCorrectionTransform = transform
                )
            }

            val cur = _state.value
            val aeLocked = aeState == CaptureResult.CONTROL_AE_STATE_LOCKED
            val awbLocked = awbState == CaptureResult.CONTROL_AWB_STATE_LOCKED
            if (cur.aeState != aeState || cur.awbState != awbState ||
                cur.aeSettledLocked != aeLocked || cur.awbSettledLocked != awbLocked
            ) {
                _state.value = cur.copy(
                    aeState = aeState,
                    awbState = awbState,
                    aeSettledLocked = aeLocked,
                    awbSettledLocked = awbLocked
                )
            }
        }
    }

    fun <T> attachToBuilder(builder: ExtendableBuilder<T>) {
        Camera2Interop.Extender(builder).setSessionCaptureCallback(captureCallback)
    }

    fun inspectCapabilities(cameraInfo: CameraInfo) {
        val c2Info = Camera2CameraInfo.from(cameraInfo)
        val caps = c2Info.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        supportsManualSensor = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        supportsManualPostProc = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
        availableTonemapModes = c2Info.getCameraCharacteristic(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()

        _state.value = _state.value.copy(supportsManualSensor = supportsManualSensor)
    }

    fun snapshotCurrentLockedValues(): HardwareLockSnapshot? {
        val snap = lastCapturedSnapshot
        _state.value = _state.value.copy(snapshot = snap)
        return snap
    }

    fun setAutoUnlocked(cameraControl: CameraControl) {
        _state.value = _state.value.copy(
            lockRequested = false,
            snapshot = null
        )
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, false)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
            .apply {
                if (availableTonemapModes.contains(CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)) {
                    setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_HIGH_QUALITY)
                }
            }
            .build()
        Camera2CameraControl.from(cameraControl).setCaptureRequestOptions(options)
    }

    fun setLockedAndStabilized(cameraControl: CameraControl) {
        val snap = lastCapturedSnapshot
        _state.value = _state.value.copy(
            lockRequested = true,
            snapshot = snap
        )
        val builder = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        applyStabilizedTonemap(builder)
        Camera2CameraControl.from(cameraControl).setCaptureRequestOptions(builder.build())
    }

    fun restoreOnWake(cameraControl: CameraControl) {
        val cur = _state.value
        if (!cur.lockRequested) {
            setAutoUnlocked(cameraControl)
            return
        }

        val snap = cur.snapshot
        if (snap != null && supportsManualSensor && snap.exposureTimeNs > 0L && snap.sensitivityIso > 0) {
            val builder = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, snap.exposureTimeNs)
                .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, snap.sensitivityIso)
                .setCaptureRequestOption(CaptureRequest.SENSOR_FRAME_DURATION, snap.frameDurationNs)

            if (supportsManualPostProc && snap.colorCorrectionGains != null) {
                builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
                builder.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_MODE,
                    CaptureRequest.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
                )
                builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_GAINS, snap.colorCorrectionGains)
                snap.colorCorrectionTransform?.let {
                    builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it)
                }
            } else {
                builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
            }
            applyStabilizedTonemap(builder)
            Camera2CameraControl.from(cameraControl).setCaptureRequestOptions(builder.build())
        } else {
            setLockedAndStabilized(cameraControl)
        }
    }

    private fun applyStabilizedTonemap(builder: CaptureRequestOptions.Builder) {
        when {
            availableTonemapModes.contains(CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE) -> {
                builder.setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                builder.setCaptureRequestOption(CaptureRequest.TONEMAP_CURVE, srgbLinearizedTonemapCurve)
            }
            availableTonemapModes.contains(CaptureRequest.TONEMAP_MODE_FAST) -> {
                builder.setCaptureRequestOption(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_FAST)
            }
        }
    }
}
