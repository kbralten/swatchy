package ca.bralten.swatchy.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import ca.bralten.swatchy.calibration.CalibrationCoordinator
import ca.bralten.swatchy.calibration.CalibrationMode
import ca.bralten.swatchy.calibration.CalibrationProfile
import ca.bralten.swatchy.calibration.CalibrationUiState
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.calibration.ReticleSample
import ca.bralten.swatchy.camera.CameraController
import ca.bralten.swatchy.camera.DebugImageSource
import ca.bralten.swatchy.camera.HardwareCameraState
import ca.bralten.swatchy.camera.HardwareLockController
import ca.bralten.swatchy.camera.LoadedDebugFrame
import ca.bralten.swatchy.color.ColorSpaceConverter
import ca.bralten.swatchy.color.ColorSpaceType
import ca.bralten.swatchy.color.SwatchColorValues
import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.ReticleMode
import ca.bralten.swatchy.data.SettingsStore
import ca.bralten.swatchy.data.SwatchDatabase
import ca.bralten.swatchy.data.SwatchEntity
import ca.bralten.swatchy.data.SwatchRepository
import ca.bralten.swatchy.data.UserSettings
import ca.bralten.swatchy.gl.ColorCorrectedRenderer
import ca.bralten.swatchy.gl.PauseCaptureData
import ca.bralten.swatchy.gl.ViewportTransform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ViewfinderUiState(
    val settings: UserSettings = UserSettings(),
    val calibration: CalibrationUiState = CalibrationUiState(),
    val hardwareState: HardwareCameraState = HardwareCameraState(),
    val liveSample: ReticleSample = ReticleSample(128f, 128f, 128f, 0f),
    val liveColorValues: SwatchColorValues = ColorSpaceConverter.convertFromSrgb255(128f, 128f, 128f),
    val isPaused: Boolean = false,
    val savedToastId: Long? = null,
    val debugFrameLabel: String? = null,
    val viewportTransform: ViewportTransform = ViewportTransform(),
    val hasCameraPermission: Boolean = false
)

class SwatchyViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val swatchDao = SwatchDatabase.getInstance(application).swatchDao()
    private val swatchRepo = SwatchRepository(application, swatchDao)

    private val hardwareLockController = HardwareLockController()
    val cameraController = CameraController(application, hardwareLockController)
    val coordinator = CalibrationCoordinator(viewModelScope, cameraController)

    private var renderer: ColorCorrectedRenderer? = null
    private var activeSurfaceTexture: android.graphics.SurfaceTexture? = null
    private var activeLifecycleOwner: LifecycleOwner? = null

    private val _liveSample = MutableStateFlow(ReticleSample(128f, 128f, 128f, 0f))
    private val _isPaused = MutableStateFlow(false)
    private val _savedToastId = MutableStateFlow<Long?>(null)
    private val _debugFrame = MutableStateFlow<LoadedDebugFrame?>(null)
    private val _viewportTransform = MutableStateFlow(ViewportTransform())
    private val _hasCameraPermission = MutableStateFlow(false)

    val swatches: StateFlow<List<SwatchEntity>> = swatchRepo.observeSwatches()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val baseFlow = combine(
        settingsStore.settings,
        coordinator.state,
        hardwareLockController.state,
        _liveSample,
        _isPaused
    ) { settings, calibration, hw, sample, paused ->
        BaseStateTuple(settings, calibration, hw, sample, paused)
    }

    val uiState: StateFlow<ViewfinderUiState> = combine(
        baseFlow,
        _savedToastId,
        _debugFrame,
        _viewportTransform,
        _hasCameraPermission
    ) { base, savedId, dbg, vt, hasPerm ->
        val values = ColorSpaceConverter.convertFromSrgb255(base.sample.r, base.sample.g, base.sample.b)
        ViewfinderUiState(
            settings = base.settings,
            calibration = base.calibration,
            hardwareState = base.hw,
            liveSample = base.sample,
            liveColorValues = values,
            isPaused = base.paused,
            savedToastId = savedId,
            debugFrameLabel = dbg?.label,
            viewportTransform = vt,
            hasCameraPermission = hasPerm
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ViewfinderUiState())

    init {
        cameraController.setFrameConsumer { frame ->
            if (_debugFrame.value == null) {
                coordinator.onLiveCameraFrame(frame, _isPaused.value)
            }
        }

        // Sync calibration profile & settings into GL renderer whenever they change
        viewModelScope.launch {
            combine(settingsStore.settings, coordinator.state) { settings, calib ->
                Triple(settings, calib.activeProfile, calib.mode)
            }.collect { (settings, profile, mode) ->
                coordinator.preferredLayout = settings.layoutPreference
                val strength = if (mode == CalibrationMode.NONE) 0f else 1f
                renderer?.setProfile(profile, settings.applyToneCurve, strength)
                renderer?.setReticleConfig(settings.reticleMode, settings.pinpointSize)
            }
        }
    }

    fun attachRenderer(r: ColorCorrectedRenderer) {
        renderer = r
        val st = uiState.value
        val strength = if (st.calibration.mode == CalibrationMode.NONE) 0f else 1f
        r.setProfile(st.calibration.activeProfile, st.settings.applyToneCurve, strength)
        r.setReticleConfig(st.settings.reticleMode, st.settings.pinpointSize)
        _debugFrame.value?.let { r.setDebugBitmap(it.bitmap) }
    }

    fun onCameraPermissionChanged(granted: Boolean, lifecycleOwner: LifecycleOwner) {
        _hasCameraPermission.value = granted
        activeLifecycleOwner = lifecycleOwner
        if (granted && _debugFrame.value == null && !_isPaused.value) {
            bindCameraIfReady()
        }
    }

    fun onSurfaceTextureReady(st: android.graphics.SurfaceTexture, lifecycleOwner: LifecycleOwner) {
        activeSurfaceTexture = st
        activeLifecycleOwner = lifecycleOwner
        if (_hasCameraPermission.value && _debugFrame.value == null && !_isPaused.value) {
            bindCameraIfReady()
        }
    }

    private fun bindCameraIfReady() {
        val st = activeSurfaceTexture ?: return
        val lo = activeLifecycleOwner ?: return
        if (!_hasCameraPermission.value || _debugFrame.value != null) return
        cameraController.bind(lo, st) { w, h ->
            // Portrait-locked UI: upright dimensions are min x max
            val uprightW = minOf(w, h)
            val uprightH = maxOf(w, h)
            renderer?.setCameraResolution(uprightW, uprightH)
        }
    }

    fun onViewportChanged(vt: ViewportTransform) {
        _viewportTransform.value = vt
    }

    fun onReticleSampled(sample: ReticleSample) {
        _liveSample.value = sample
    }

    fun onTogglePauseAndSave() {
        val currentlyPaused = _isPaused.value
        if (!currentlyPaused) {
            val r = renderer
            val curState = uiState.value
            val isLiveCamera = _debugFrame.value == null
            _isPaused.value = true
            r?.setPaused(true)
            if (r != null) {
                r.capturePauseData { captureData ->
                    viewModelScope.launch(Dispatchers.Main) {
                        if (curState.settings.turnOffCameraOnPause && isLiveCamera) {
                            cameraController.snapshotLockedSensorState()
                            cameraController.sleep()
                        }
                        _liveSample.value = captureData.correctedSample
                        val savedId = persistCapturedSwatch(curState, captureData)
                        _savedToastId.value = savedId
                    }
                }
            } else if (curState.settings.turnOffCameraOnPause && isLiveCamera) {
                cameraController.snapshotLockedSensorState()
                cameraController.sleep()
            }
        } else {
            _isPaused.value = false
            _savedToastId.value = null
            renderer?.setPaused(false)
            if (_debugFrame.value == null && _hasCameraPermission.value) {
                bindCameraIfReady()
            }
        }
    }

    private suspend fun persistCapturedSwatch(
        state: ViewfinderUiState,
        capture: PauseCaptureData
    ): Long {
        val corr = ColorSpaceConverter.convertFromSrgb255(
            capture.correctedSample.r,
            capture.correctedSample.g,
            capture.correctedSample.b
        )
        val raw = ColorSpaceConverter.convertFromSrgb255(
            capture.rawSample.r,
            capture.rawSample.g,
            capture.rawSample.b
        )

        val entity = SwatchEntity(
            timestampMs = System.currentTimeMillis(),
            r = corr.r,
            g = corr.g,
            b = corr.b,
            rFloat = corr.rFloat,
            gFloat = corr.gFloat,
            bFloat = corr.bFloat,
            hex = corr.hex,
            linearR = corr.linearR,
            linearG = corr.linearG,
            linearB = corr.linearB,
            labD65L = corr.labD65.l,
            labD65A = corr.labD65.a,
            labD65B = corr.labD65.b,
            labD50L = corr.labD50.l,
            labD50A = corr.labD50.a,
            labD50B = corr.labD50.b,
            hsvH = corr.hsv.h,
            hsvS = corr.hsv.s,
            hsvV = corr.hsv.v,
            cmykC = corr.cmyk.c,
            cmykM = corr.cmyk.m,
            cmykY = corr.cmyk.y,
            cmykK = corr.cmyk.k,
            rawR = raw.r,
            rawG = raw.g,
            rawB = raw.b,
            rawHex = raw.hex,
            reticleMode = if (state.settings.reticleMode == ReticleMode.PINPOINT) "PINPOINT" else "AREA",
            sampleStdDev = capture.correctedSample.stdDev,
            calibrationMode = state.calibration.mode.dbValue,
            cardLayout = state.calibration.detectedLayout.name,
            meanDeltaE = state.calibration.meanDeltaE,
            hardwareLocked = state.hardwareState.lockRequested,
            thumbnailPath = ""
        )
        return swatchRepo.saveSwatch(entity, capture.thumbnailJpeg)
    }

    // --- Mode & Calibration Controls ---

    fun setCalibrationMode(mode: CalibrationMode) {
        coordinator.setMode(mode)
        if (mode == CalibrationMode.FIXTURE) {
            _debugFrame.value?.let { coordinator.analyzeDebugFrameInFixtureMode(it) }
        }
    }

    fun toggleFixtureHardwareLock() {
        val next = !hardwareLockController.state.value.lockRequested
        cameraController.setHardwareLock(next)
    }

    fun onSampleCardClicked() {
        coordinator.startSampleCard(_debugFrame.value)
    }

    fun onReSampleCardClicked() {
        coordinator.reSampleCard()
    }

    fun onOpenManualCorners() {
        coordinator.openManualCornerAdjust(_debugFrame.value)
    }

    fun onSubmitManualCorners(corners: FloatArray) {
        coordinator.submitManualCorners(corners)
    }

    fun onCancelManualCorners() {
        coordinator.cancelManualCornerAdjust()
    }

    // --- Reticle & Settings ---

    fun toggleReticleMode() {
        val next = if (uiState.value.settings.reticleMode == ReticleMode.PINPOINT) {
            ReticleMode.AREA
        } else {
            ReticleMode.PINPOINT
        }
        viewModelScope.launch { settingsStore.setReticleMode(next) }
    }

    fun setActiveColorSpace(space: ColorSpaceType) {
        viewModelScope.launch { settingsStore.setActiveColorSpace(space) }
    }

    fun setTurnOffCameraOnPause(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setTurnOffCameraOnPause(enabled) }
    }

    fun setApplyToneCurve(enabled: Boolean) {
        viewModelScope.launch { settingsStore.setApplyToneCurve(enabled) }
    }

    fun setLayoutPreference(layout: CardLayout) {
        viewModelScope.launch {
            settingsStore.setLayoutPreference(layout)
            coordinator.preferredLayout = layout
            if (coordinator.state.value.mode == CalibrationMode.FIXTURE) {
                _debugFrame.value?.let { coordinator.analyzeDebugFrameInFixtureMode(it) }
            }
        }
    }

    fun setPinpointSize(option: PinpointSizeOption) {
        viewModelScope.launch { settingsStore.setPinpointSize(option) }
    }

    // --- Debug Photo / sample.jpg Input ---

    fun loadBundledSampleJpg() {
        viewModelScope.launch {
            val frame = withContext(Dispatchers.IO) {
                DebugImageSource.loadAssetSample(getApplication(), "sample.jpg")
            } ?: return@launch
            activateDebugFrame(frame)
        }
    }

    fun loadDebugPhotoUri(uri: Uri) {
        viewModelScope.launch {
            val frame = withContext(Dispatchers.IO) {
                DebugImageSource.loadFromUri(getApplication(), uri)
            } ?: return@launch
            activateDebugFrame(frame)
        }
    }

    private fun activateDebugFrame(frame: LoadedDebugFrame) {
        val prev = _debugFrame.value
        _debugFrame.value = frame
        coordinator.invalidateLiveStream()
        cameraController.sleep()
        _isPaused.value = false
        _savedToastId.value = null
        renderer?.setPaused(false)
        renderer?.setDebugBitmap(frame.bitmap)
        if (coordinator.state.value.mode == CalibrationMode.FIXTURE) {
            coordinator.analyzeDebugFrameInFixtureMode(frame)
        } else if (coordinator.state.value.mode == CalibrationMode.SAMPLE) {
            coordinator.reSampleCard()
        }
        prev?.bitmap?.recycle()
    }

    fun returnToLiveCamera() {
        val prev = _debugFrame.value
        _debugFrame.value = null
        coordinator.invalidateLiveStream()
        renderer?.setDebugBitmap(null)
        if (!_isPaused.value && _hasCameraPermission.value) {
            bindCameraIfReady()
        }
        prev?.bitmap?.recycle()
    }

    // --- Swatch History ---

    fun updateSwatchLabelAndNote(id: Long, label: String, note: String) {
        viewModelScope.launch {
            swatchRepo.updateLabelAndNote(id, label, note)
        }
    }

    fun deleteSwatch(entity: SwatchEntity) {
        viewModelScope.launch {
            swatchRepo.deleteSwatch(entity)
        }
    }

    override fun onCleared() {
        super.onCleared()
        coordinator.release()
        cameraController.release()
    }

    private data class BaseStateTuple(
        val settings: UserSettings,
        val calibration: CalibrationUiState,
        val hw: HardwareCameraState,
        val sample: ReticleSample,
        val paused: Boolean
    )
}
