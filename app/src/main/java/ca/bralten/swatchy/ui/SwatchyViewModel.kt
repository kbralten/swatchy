package ca.bralten.swatchy.ui

import android.app.Application
import android.graphics.Bitmap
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
import ca.bralten.swatchy.data.SampleImageOverlay
import ca.bralten.swatchy.data.SettingsStore
import ca.bralten.swatchy.data.SwatchDatabase
import ca.bralten.swatchy.data.SwatchEntity
import ca.bralten.swatchy.data.SwatchRepository
import ca.bralten.swatchy.data.UserSettings
import ca.bralten.swatchy.gl.ColorCorrectedRenderer
import ca.bralten.swatchy.gl.PauseCaptureData
import ca.bralten.swatchy.gl.PausedResampleData
import ca.bralten.swatchy.gl.ReticlePosition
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
    val savedToastText: String? = null,
    val debugFrameLabel: String? = null,
    val viewportTransform: ViewportTransform = ViewportTransform(),
    val hasCameraPermission: Boolean = false,
    val reticlePosition: ReticlePosition = ReticlePosition.CENTER
)

class SwatchyViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsStore = SettingsStore(application)
    private val swatchDao = SwatchDatabase.getInstance(application).swatchDao()
    private val swatchRepo = SwatchRepository(application, swatchDao)

    private val hardwareLockController = HardwareLockController()
    val cameraController = CameraController(application, hardwareLockController)
    val coordinator = CalibrationCoordinator(viewModelScope, cameraController)

    @Volatile
    private var renderer: ColorCorrectedRenderer? = null
    @Volatile
    private var activeSurfaceTexture: android.graphics.SurfaceTexture? = null
    @Volatile
    private var activeLifecycleOwner: LifecycleOwner? = null

    private val _liveSample = MutableStateFlow(ReticleSample(128f, 128f, 128f, 0f))
    private val _isPaused = MutableStateFlow(false)
    private val _savedToast = MutableStateFlow<Pair<Long, String>?>(null)
    private val _debugFrame = MutableStateFlow<LoadedDebugFrame?>(null)
    private val _viewportTransform = MutableStateFlow(ViewportTransform())
    private val _hasCameraPermission = MutableStateFlow(false)
    private val _reticlePosition = MutableStateFlow(ReticlePosition.CENTER)

    private data class HeldSwatchSession(
        val swatchId: Long,
        val entity: SwatchEntity,
        val cleanBitmap: Bitmap
    )

    private var heldSession: HeldSwatchSession? = null
    private var holdInitInFlight = false
    private var holdNeedsResampleAfterInit = false
    private var holdSessionEpoch = 0
    private var holdResampleSeq = 0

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

    private val viewportMetaFlow = combine(
        _viewportTransform,
        _hasCameraPermission,
        _reticlePosition
    ) { vt, hasPerm, pos ->
        Triple(vt, hasPerm, pos)
    }

    val uiState: StateFlow<ViewfinderUiState> = combine(
        baseFlow,
        _savedToast,
        _debugFrame,
        viewportMetaFlow
    ) { base, savedToast, dbg, meta ->
        val (vt, hasPerm, reticlePos) = meta
        val values = ColorSpaceConverter.convertFromSrgb255(base.sample.r, base.sample.g, base.sample.b)
        ViewfinderUiState(
            settings = base.settings,
            calibration = base.calibration,
            hardwareState = base.hw,
            liveSample = base.sample,
            liveColorValues = values,
            isPaused = base.paused,
            savedToastId = savedToast?.first,
            savedToastText = savedToast?.second,
            debugFrameLabel = dbg?.label,
            viewportTransform = vt,
            hasCameraPermission = hasPerm,
            reticlePosition = reticlePos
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
        val pos = _reticlePosition.value
        r.setReticlePosition(pos.x, pos.y)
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
        viewModelScope.launch(Dispatchers.Main.immediate) {
            activeSurfaceTexture = st
            activeLifecycleOwner = lifecycleOwner
            if (_hasCameraPermission.value && _debugFrame.value == null && !_isPaused.value) {
                bindCameraIfReady()
            }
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
        val cur = _reticlePosition.value
        val settings = uiState.value.settings
        val clamped = ReticlePosition.clamp(
            normX = cur.x,
            normY = cur.y,
            vt = vt,
            reticleMode = settings.reticleMode,
            pinpointSize = settings.pinpointSize
        )
        if (clamped != cur) {
            _reticlePosition.value = clamped
            renderer?.setReticlePosition(clamped.x, clamped.y)
        }
    }

    fun onDragReticleBy(dxPx: Float, dyPx: Float) {
        val vt = _viewportTransform.value
        if (vt.viewWidth <= 1 || vt.viewHeight <= 1) return
        val cur = _reticlePosition.value
        val settings = uiState.value.settings
        val next = ReticlePosition.clamp(
            normX = cur.x + dxPx / vt.viewWidth.toFloat(),
            normY = cur.y + dyPx / vt.viewHeight.toFloat(),
            vt = vt,
            reticleMode = settings.reticleMode,
            pinpointSize = settings.pinpointSize
        )
        if (next != cur) {
            _reticlePosition.value = next
            if (_isPaused.value && heldSession == null && !holdInitInFlight) {
                _savedToast.value = null
            }
            renderer?.setReticlePosition(next.x, next.y)
        }
    }

    fun onReticleDragEnd() {
        if (_isPaused.value && (heldSession != null || holdInitInFlight)) {
            refreshHeldSwatchSample()
        }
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
            val epoch = ++holdSessionEpoch
            holdResampleSeq++
            heldSession = null
            holdInitInFlight = r != null
            holdNeedsResampleAfterInit = false
            _savedToast.value = null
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
                        val savedEntity = persistCapturedSwatch(curState, captureData)
                        if (_isPaused.value && epoch == holdSessionEpoch) {
                            heldSession = HeldSwatchSession(
                                swatchId = savedEntity.id,
                                entity = savedEntity,
                                cleanBitmap = captureData.cleanBitmap
                            )
                            holdInitInFlight = false
                            _savedToast.value = savedEntity.id to "Saved to History • Drag reticle to adjust"
                            if (holdNeedsResampleAfterInit) {
                                holdNeedsResampleAfterInit = false
                                refreshHeldSwatchSample()
                            }
                        } else {
                            holdInitInFlight = false
                        }
                    }
                }
            } else if (curState.settings.turnOffCameraOnPause && isLiveCamera) {
                cameraController.snapshotLockedSensorState()
                cameraController.sleep()
            }
        } else {
            lockHeldSwatch()
            _isPaused.value = false
            renderer?.setPaused(false)
            if (_debugFrame.value == null && _hasCameraPermission.value) {
                bindCameraIfReady()
            }
        }
    }

    fun lockHeldSwatch() {
        heldSession = null
        holdInitInFlight = false
        holdNeedsResampleAfterInit = false
        holdSessionEpoch++
        _savedToast.value = null
    }

    private fun refreshHeldSwatchSample(overrideReticleMode: ReticleMode? = null) {
        if (!_isPaused.value) return
        if (holdInitInFlight) {
            holdNeedsResampleAfterInit = true
            return
        }
        val session = heldSession ?: return
        val epoch = holdSessionEpoch
        val seq = ++holdResampleSeq
        val reticleMode = overrideReticleMode ?: uiState.value.settings.reticleMode
        val curState = uiState.value
        renderer?.capturePausedResample { resample: PausedResampleData ->
            viewModelScope.launch(Dispatchers.Main) {
                if (seq != holdResampleSeq) return@launch
                _liveSample.value = resample.correctedSample
                val jpegBytes = withContext(Dispatchers.IO) {
                    SampleImageOverlay.encodeWithOverlayJpeg(
                        cleanBitmap = session.cleanBitmap,
                        reticleMode = reticleMode,
                        sampleImageRect = resample.sampleImageRect
                    )
                }
                if (seq != holdResampleSeq) return@launch
                val latest = heldSession?.takeIf { it.swatchId == session.swatchId }?.entity ?: session.entity
                val candidate = buildSwatchEntity(
                    id = latest.id,
                    timestampMs = latest.timestampMs,
                    label = latest.label,
                    note = latest.note,
                    state = curState,
                    reticleMode = reticleMode,
                    correctedSample = resample.correctedSample,
                    rawSample = resample.rawSample,
                    thumbnailPath = latest.thumbnailPath
                )
                val updated = swatchRepo.updateSwatchSample(
                    entity = candidate,
                    oldThumbnailPath = latest.thumbnailPath,
                    newThumbnailJpeg = jpegBytes
                )
                if (epoch == holdSessionEpoch && heldSession?.swatchId == updated.id) {
                    heldSession = session.copy(entity = updated)
                    _savedToast.value = updated.id to "Sample updated in History"
                }
            }
        }
    }

    private suspend fun persistCapturedSwatch(
        state: ViewfinderUiState,
        capture: PauseCaptureData
    ): SwatchEntity {
        val reticleMode = state.settings.reticleMode
        val jpegBytes = withContext(Dispatchers.IO) {
            SampleImageOverlay.encodeWithOverlayJpeg(
                cleanBitmap = capture.cleanBitmap,
                reticleMode = reticleMode,
                sampleImageRect = capture.sampleImageRect
            )
        }
        val entity = buildSwatchEntity(
            id = 0L,
            timestampMs = System.currentTimeMillis(),
            label = "",
            note = "",
            state = state,
            reticleMode = reticleMode,
            correctedSample = capture.correctedSample,
            rawSample = capture.rawSample,
            thumbnailPath = ""
        )
        return swatchRepo.saveSwatchEntity(entity, jpegBytes)
    }

    private fun buildSwatchEntity(
        id: Long,
        timestampMs: Long,
        label: String,
        note: String,
        state: ViewfinderUiState,
        reticleMode: ReticleMode,
        correctedSample: ReticleSample,
        rawSample: ReticleSample,
        thumbnailPath: String
    ): SwatchEntity {
        val corr = ColorSpaceConverter.convertFromSrgb255(
            correctedSample.r,
            correctedSample.g,
            correctedSample.b
        )
        val raw = ColorSpaceConverter.convertFromSrgb255(
            rawSample.r,
            rawSample.g,
            rawSample.b
        )

        return SwatchEntity(
            id = id,
            timestampMs = timestampMs,
            label = label,
            note = note,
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
            reticleMode = if (reticleMode == ReticleMode.PINPOINT) "PINPOINT" else "AREA",
            sampleStdDev = correctedSample.stdDev,
            calibrationMode = state.calibration.mode.dbValue,
            cardLayout = state.calibration.detectedLayout.name,
            meanDeltaE = state.calibration.meanDeltaE,
            hardwareLocked = state.hardwareState.lockRequested,
            thumbnailPath = thumbnailPath
        )
    }

    // --- Mode & Calibration Controls ---

    private fun resumeLiveViewIfPaused() {
        if (_isPaused.value) {
            lockHeldSwatch()
            _isPaused.value = false
            renderer?.setPaused(false)
            if (_debugFrame.value == null && _hasCameraPermission.value) {
                bindCameraIfReady()
            }
        }
    }

    fun setCalibrationMode(mode: CalibrationMode) {
        lockHeldSwatch()
        if (mode == CalibrationMode.SAMPLE) {
            resumeLiveViewIfPaused()
        }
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
        resumeLiveViewIfPaused()
        coordinator.reSampleCard()
    }

    fun onPreviewSampleCorners(corners: FloatArray) {
        coordinator.previewManualCorners(corners)
    }

    fun onAcceptSampleReview(corners: FloatArray) {
        coordinator.acceptSampleReview(corners)
    }

    fun onRetakeSample() {
        coordinator.retakeSample()
    }

    // --- Reticle & Settings ---

    fun toggleReticleMode() {
        val next = if (uiState.value.settings.reticleMode == ReticleMode.PINPOINT) {
            ReticleMode.AREA
        } else {
            ReticleMode.PINPOINT
        }
        _reticlePosition.value = ReticlePosition.CENTER
        renderer?.setReticleConfig(next, uiState.value.settings.pinpointSize)
        renderer?.setReticlePosition(ReticlePosition.CENTER.x, ReticlePosition.CENTER.y)
        viewModelScope.launch { settingsStore.setReticleMode(next) }
        if (_isPaused.value && (heldSession != null || holdInitInFlight)) {
            refreshHeldSwatchSample(overrideReticleMode = next)
        } else if (_isPaused.value) {
            _savedToast.value = null
        }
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
        lockHeldSwatch()
        val prev = _debugFrame.value
        _debugFrame.value = frame
        coordinator.invalidateLiveStream()
        cameraController.sleep()
        _isPaused.value = false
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
        lockHeldSwatch()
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
