package ca.bralten.swatchy.ui.viewfinder

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.calibration.CalibrationMode
import ca.bralten.swatchy.calibration.CalibrationUiState
import ca.bralten.swatchy.calibration.SampleModeState
import ca.bralten.swatchy.color.ColorFormatters
import ca.bralten.swatchy.color.ColorSpaceType
import ca.bralten.swatchy.color.SwatchColorValues
import ca.bralten.swatchy.data.ReticleMode
import ca.bralten.swatchy.data.SwatchEntity

@Composable
fun BottomReadoutDock(
    colorValues: SwatchColorValues,
    activeColorSpace: ColorSpaceType,
    reticleMode: ReticleMode,
    isPaused: Boolean,
    savedToastId: Long?,
    calibration: CalibrationUiState,
    latestSwatch: SwatchEntity?,
    onSelectColorSpace: (ColorSpaceType) -> Unit,
    onToggleReticle: () -> Unit,
    onTogglePause: () -> Unit,
    onSampleCard: () -> Unit,
    onReSampleCard: () -> Unit,
    onOpenManualCorners: () -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val readoutText = ColorFormatters.formatPrimaryReadout(colorValues, activeColorSpace)
    val copyText = ColorFormatters.formatClipboardText(colorValues, activeColorSpace)

    Surface(
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = Color(0xE6141418),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AnimatedVisibility(visible = isPaused && savedToastId != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1F3626),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = Color(0xFF86EFAC),
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Saved to History",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFDCFCE7)
                        )
                    }
                }
            }

            // Live Swatch Card
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E1E24))
                    .clickable {
                        clipboard.setText(AnnotatedString(copyText))
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(colorValues.r, colorValues.g, colorValues.b))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = readoutText,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = Color.White
                    )
                    Text(
                        text = "Tap to copy $copyText",
                        fontSize = 11.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = "Copy color",
                    tint = Color(0xFFA1A1AA),
                    modifier = Modifier.size(18.dp)
                )
            }

            // Color space selector chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ColorSpaceType.entries.forEach { space ->
                    val selected = space == activeColorSpace
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary else Color(0xFF23232A)
                            )
                            .clickable { onSelectColorSpace(space) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = space.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else Color(0xFFD0D0DA)
                        )
                    }
                }
            }

            // Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Left: Reticle Toggle
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF23232A),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onToggleReticle() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (reticleMode == ReticleMode.PINPOINT) {
                                Icons.Default.CenterFocusStrong
                            } else {
                                Icons.Default.CropFree
                            },
                            contentDescription = "Reticle Mode",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (reticleMode == ReticleMode.PINPOINT) "Pinpoint" else "Area",
                            fontSize = 12.sp,
                            color = Color.White
                        )
                    }
                }

                // Center: Primary Pause/Hold <-> Resume
                Button(
                    onClick = onTogglePause,
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isPaused) Color(0xFF4ADE80) else Color.White,
                        contentColor = Color(0xFF111113)
                    ),
                    modifier = Modifier.height(44.dp)
                ) {
                    Icon(
                        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = if (isPaused) "Resume" else "Hold Swatch",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (isPaused) "Resume" else "Hold",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }

                // Right: Sample Mode action + History button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (calibration.mode == CalibrationMode.SAMPLE) {
                        when (calibration.sampleState) {
                            is SampleModeState.IdleUncalibrated -> {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color(0xFF2B3A2E),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { onSampleCard() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.GridOn,
                                            contentDescription = "Sample Card",
                                            tint = Color(0xFF86EFAC),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "Sample",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color(0xFFDCFCE7)
                                        )
                                    }
                                }
                            }

                            is SampleModeState.LockingHardware,
                            is SampleModeState.CapturingSettledFrame,
                            is SampleModeState.DetectingAndSolving -> {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color(0xFF282830)
                                ) {
                                    Text(
                                        text = "Locking…",
                                        fontSize = 12.sp,
                                        color = Color(0xFFD0D0DA),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                                    )
                                }
                            }

                            is SampleModeState.CalibratedActive<*> -> {
                                IconButton(
                                    onClick = onOpenManualCorners,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF23232A))
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Tune,
                                        contentDescription = "Adjust Corners",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = onReSampleCard,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF23232A))
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Re-sample Card",
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            is SampleModeState.ManualCornerAdjust<*> -> Unit
                        }
                    }

                    // History thumbnail button
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (latestSwatch != null) {
                                    Color(latestSwatch.r, latestSwatch.g, latestSwatch.b)
                                } else {
                                    Color(0xFF23232A)
                                }
                            )
                            .border(1.5.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                            .clickable { onOpenHistory() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (latestSwatch == null) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = "History",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
