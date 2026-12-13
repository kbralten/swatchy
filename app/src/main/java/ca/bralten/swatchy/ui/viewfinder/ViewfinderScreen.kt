package ca.bralten.swatchy.ui.viewfinder

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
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

    val manualState = uiState.calibration.sampleState as? SampleModeState.ManualCornerAdjust<Bitmap>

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
                        viewModel.attachRenderer(glView.renderer)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = {
                            viewModel.onTogglePauseAndSave()
                        })
                    }
            )

            // Quad wireframe & center reticle overlay
            val showQuad = when (uiState.calibration.mode) {
                CalibrationMode.FIXTURE -> uiState.calibration.hasValidCalibration
                CalibrationMode.SAMPLE -> uiState.calibration.sampleState is SampleModeState.CalibratedActive<*>
                CalibrationMode.NONE -> false
            }
            ReticleAndQuadOverlay(
                viewportTransform = uiState.viewportTransform,
                detectedCorners = uiState.calibration.detectedCorners,
                cardLost = uiState.calibration.cardLost,
                showQuad = showQuad,
                reticleMode = uiState.settings.reticleMode,
                pinpointSize = uiState.settings.pinpointSize,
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
                onOpenSettings = { showSettings = true }
            )

            BottomReadoutDock(
                colorValues = uiState.liveColorValues,
                activeColorSpace = uiState.settings.activeColorSpace,
                reticleMode = uiState.settings.reticleMode,
                isPaused = uiState.isPaused,
                savedToastId = uiState.savedToastId,
                calibration = uiState.calibration,
                latestSwatch = swatches.firstOrNull(),
                onSelectColorSpace = { viewModel.setActiveColorSpace(it) },
                onToggleReticle = { viewModel.toggleReticleMode() },
                onTogglePause = { viewModel.onTogglePauseAndSave() },
                onSampleCard = { viewModel.onSampleCardClicked() },
                onReSampleCard = { viewModel.onReSampleCardClicked() },
                onOpenManualCorners = { viewModel.onOpenManualCorners() },
                onOpenHistory = { showHistory = true }
            )
        }

        // Sample Mode Manual Corner Adjustment Overlay
        if (manualState != null) {
            ManualCornerOverlay(
                settledBitmap = manualState.settledFrame,
                initialCorners = manualState.initialCorners,
                onConfirm = { viewModel.onSubmitManualCorners(it) },
                onCancel = { viewModel.onCancelManualCorners() }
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
