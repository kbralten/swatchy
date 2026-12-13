package ca.bralten.swatchy.ui.viewfinder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.calibration.CalibrationMode
import ca.bralten.swatchy.calibration.CalibrationUiState
import ca.bralten.swatchy.calibration.SampleModeState
import ca.bralten.swatchy.camera.HardwareCameraState
import java.util.Locale

@Composable
fun TopTelemetryBar(
    calibration: CalibrationUiState,
    hardwareState: HardwareCameraState,
    debugFrameLabel: String?,
    onSelectMode: (CalibrationMode) -> Unit,
    onToggleFixtureLock: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Mode selector pill
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Color(0xCC1C1C22)
            ) {
                Row(modifier = Modifier.padding(3.dp)) {
                    CalibrationMode.entries.forEach { mode ->
                        val selected = calibration.mode == mode
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(17.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
                                )
                                .clickable { onSelectMode(mode) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = mode.label,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFFD0D0DA)
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Hardware lock badge (toggleable in Fixture Mode)
                val lockClickable = calibration.mode == CalibrationMode.FIXTURE
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (hardwareState.lockRequested) Color(0xCC283329) else Color(0xCC1C1C22),
                    modifier = if (lockClickable) {
                        Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onToggleFixtureLock() }
                    } else {
                        Modifier
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (hardwareState.lockRequested) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = "AE/AWB Lock",
                            tint = if (hardwareState.lockRequested) Color(0xFF86EFAC) else Color(0xFFA1A1AA),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (hardwareState.lockRequested) "AE/AWB" else "Auto",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (hardwareState.lockRequested) Color(0xFFDCFCE7) else Color(0xFFD0D0DA)
                        )
                    }
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC1C1C22))
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Calibration status chip / Lost target warning banner
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (calibration.mode == CalibrationMode.FIXTURE && calibration.cardLost) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xE65C3B09),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Color(0xFFFBBF24),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Calibration card lost — holding last profile",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFFEF3C7)
                        )
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (calibration.hasValidCalibration) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC1C1C22)
                        ) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%s • ΔE %.1f",
                                    calibration.detectedLayout.shortLabel,
                                    calibration.meanDeltaE
                                ),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFF86EFAC),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    } else if (calibration.mode != CalibrationMode.NONE) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC1C1C22)
                        ) {
                            Text(
                                text = when (calibration.mode) {
                                    CalibrationMode.FIXTURE -> "Searching for 24-patch card…"
                                    CalibrationMode.SAMPLE -> when (calibration.sampleState) {
                                        is SampleModeState.LockingHardware -> "Locking AE/AWB…"
                                        is SampleModeState.CapturingSettledFrame -> "Capturing frame…"
                                        is SampleModeState.DetectingAndSolving -> "Detecting card…"
                                        else -> "Aim at card & tap Sample"
                                    }
                                    CalibrationMode.NONE -> ""
                                },
                                fontSize = 11.sp,
                                color = Color(0xFFB4B4BE),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    if (debugFrameLabel != null) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC2A2438)
                        ) {
                            Text(
                                text = "Photo: $debugFrameLabel",
                                fontSize = 11.sp,
                                color = Color(0xFFE9D5FF),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
