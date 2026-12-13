package ca.bralten.swatchy.ui.viewfinder

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ca.bralten.swatchy.BuildConfig
import ca.bralten.swatchy.R
import ca.bralten.swatchy.calibration.CalibrationMode
import ca.bralten.swatchy.calibration.SampleModeState
import ca.bralten.swatchy.data.SwatchEntity
import ca.bralten.swatchy.gl.ColorCorrectedView
import ca.bralten.swatchy.ui.SwatchyViewModel
import ca.bralten.swatchy.ui.history.HistorySheet
import ca.bralten.swatchy.ui.history.SwatchDetailSheet
import ca.bralten.swatchy.ui.settings.SettingsSheet

@Composable
fun ViewfinderScreen(
    viewModel: SwatchyViewModel,
    onRequestCameraPermission: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val swatches by viewModel.swatches.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var showSettings by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var selectedSwatch by remember { mutableStateOf<SwatchEntity?>(null) }
    var glViewRef by remember { mutableStateOf<ColorCorrectedView?>(null) }
    var isDraggingReticle by remember { mutableStateOf(false) }

    val reviewState = uiState.calibration.sampleState as? SampleModeState.SampleReview<Bitmap>
    val isSampleCaptureStage = uiState.calibration.mode == CalibrationMode.SAMPLE &&
        uiState.calibration.sampleState !is SampleModeState.CalibratedActive
    val latestIsSampleCaptureStage by rememberUpdatedState(isSampleCaptureStage)

    DisposableEffect(lifecycleOwner, glViewRef) {
        val view = glViewRef ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    view.onResume()
                    view.requestRender()
                }
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF121214))
    ) {
        if (uiState.hasCameraPermission || uiState.debugFrameLabel != null) {
            // OpenGL ES 3.0 Viewfinder
            AndroidView(
                factory = { ctx ->
                    ColorCorrectedView(
                        context = ctx,
                        onSurfaceTextureAvailable = { st ->
                            viewModel.onSurfaceTextureReady(st, lifecycleOwner)
                        },
                        onViewportChanged = { vt ->
                            viewModel.onViewportChanged(vt)
                        },
                        onReticleSampled = { sample ->
                            viewModel.onReticleSampled(sample)
                        }
                    ).also { glView ->
                        glViewRef = glView
                        viewModel.attachRenderer(glView.renderer)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (latestIsSampleCaptureStage) return@awaitEachGesture

                            var overSlop = Offset.Zero
                            val dragChange = awaitTouchSlopOrCancellation(down.id) { change, over ->
                                overSlop = over
                                change.consume()
                            }

                            if (dragChange == null) {
                                if (currentEvent.type == PointerEventType.Release &&
                                    currentEvent.changes.any { it.id == down.id && it.changedToUp() }
                                ) {
                                    viewModel.onTogglePauseAndSave()
                                }
                            } else {
                                isDraggingReticle = true
                                try {
                                    if (overSlop != Offset.Zero) {
                                        viewModel.onDragReticleBy(overSlop.x, overSlop.y)
                                    }
                                    drag(dragChange.id) { change ->
                                        val delta = change.positionChange()
                                        change.consume()
                                        if (delta != Offset.Zero) {
                                            viewModel.onDragReticleBy(delta.x, delta.y)
                                        }
                                    }
                                } finally {
                                    isDraggingReticle = false
                                    viewModel.onReticleDragEnd()
                                }
                            }
                        }
                    }
            )

            // Quad wireframe & sampling reticle overlay
            val showQuad = uiState.calibration.mode == CalibrationMode.FIXTURE &&
                uiState.calibration.hasValidCalibration
            ReticleAndQuadOverlay(
                viewportTransform = uiState.viewportTransform,
                detectedCorners = uiState.calibration.detectedCorners,
                cardLost = uiState.calibration.cardLost,
                showQuad = showQuad,
                showReticle = !isSampleCaptureStage,
                reticleMode = uiState.settings.reticleMode,
                pinpointSize = uiState.settings.pinpointSize,
                reticlePosition = uiState.reticlePosition,
                isDraggingReticle = isDraggingReticle,
                sampleStdDev = uiState.liveSample.stdDev,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // Camera permission gate (still allows Debug sample.jpg loading!)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_swatchy_mark),
                    contentDescription = "Swatchy",
                    modifier = Modifier.size(72.dp)
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Camera Permission Required",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Swatchy needs camera access for real-time colorimeter calibration and surface swatch sampling.",
                    fontSize = 13.sp,
                    color = Color(0xFFB4B4BE),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRequestCameraPermission) {
                    Text("Grant Camera Permission")
                }
                if (BuildConfig.DEBUG) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { viewModel.loadBundledSampleJpg() }) {
                        Text("Load Debug sample.jpg")
                    }
                }
            }
        }

        // Top HUD + Bottom Dock
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            TopTelemetryBar(
                calibration = uiState.calibration,
                hardwareState = uiState.hardwareState,
                debugFrameLabel = uiState.debugFrameLabel,
                onSelectMode = { viewModel.setCalibrationMode(it) },
                onToggleFixtureLock = { viewModel.toggleFixtureHardwareLock() },
                onOpenSettings = {
                    viewModel.lockHeldSwatch()
                    showSettings = true
                }
            )

            BottomReadoutDock(
                colorValues = uiState.liveColorValues,
                activeColorSpace = uiState.settings.activeColorSpace,
                reticleMode = uiState.settings.reticleMode,
                isPaused = uiState.isPaused,
                savedToastId = uiState.savedToastId,
                savedToastText = uiState.savedToastText,
                calibration = uiState.calibration,
                latestSwatch = swatches.firstOrNull(),
                onSelectColorSpace = { viewModel.setActiveColorSpace(it) },
                onToggleReticle = { viewModel.toggleReticleMode() },
                onTogglePause = { viewModel.onTogglePauseAndSave() },
                onSampleCard = { viewModel.onSampleCardClicked() },
                onReSampleCard = { viewModel.onReSampleCardClicked() },
                onOpenHistory = {
                    viewModel.lockHeldSwatch()
                    showHistory = true
                }
            )
        }

        // Sample Mode Captured / Corner Review Modal Overlay
        if (reviewState != null) {
            SampleReviewOverlay(
                settledBitmap = reviewState.settledFrame,
                initialCorners = reviewState.corners,
                resetCorners = reviewState.resetCorners,
                autoDetected = reviewState.autoDetected,
                solvedProfile = reviewState.solvedProfile,
                solvedLayout = reviewState.solvedLayout,
                isSolving = reviewState.isSolving,
                onCornersDragEnd = { viewModel.onPreviewSampleCorners(it) },
                onApply = { viewModel.onAcceptSampleReview(it) },
                onRetake = { viewModel.onRetakeSample() }
            )
        }
    }

    if (showSettings) {
        SettingsSheet(
            settings = uiState.settings,
            isDebugPhotoActive = uiState.debugFrameLabel != null,
            onToggleCameraSleep = { viewModel.setTurnOffCameraOnPause(it) },
            onToggleToneCurve = { viewModel.setApplyToneCurve(it) },
            onSelectLayout = { viewModel.setLayoutPreference(it) },
            onSelectPinpointSize = { viewModel.setPinpointSize(it) },
            onLoadSampleJpg = { viewModel.loadBundledSampleJpg() },
            onLoadGalleryUri = { viewModel.loadDebugPhotoUri(it) },
            onReturnToLiveCamera = { viewModel.returnToLiveCamera() },
            onDismiss = { showSettings = false }
        )
    }

    if (showHistory) {
        HistorySheet(
            swatches = swatches,
            activeColorSpace = uiState.settings.activeColorSpace,
            onSelectSwatch = { swatch ->
                showHistory = false
                selectedSwatch = swatch
            },
            onDeleteSwatch = { viewModel.deleteSwatch(it) },
            onDismiss = { showHistory = false }
        )
    }

    selectedSwatch?.let { activeSwatch ->
        // Keep displaying live DB updates if label/note changed
        val current = swatches.firstOrNull { it.id == activeSwatch.id } ?: activeSwatch
        SwatchDetailSheet(
            swatch = current,
            onSaveLabelAndNote = { id, label, note ->
                viewModel.updateSwatchLabelAndNote(id, label, note)
            },
            onDismiss = { selectedSwatch = null }
        )
    }
}
