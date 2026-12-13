package ca.bralten.swatchy.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.BuildConfig
import ca.bralten.swatchy.R
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.UserSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: UserSettings,
    isDebugPhotoActive: Boolean,
    onToggleCameraSleep: (Boolean) -> Unit,
    onToggleToneCurve: (Boolean) -> Unit,
    onSelectLayout: (CardLayout) -> Unit,
    onSelectPinpointSize: (PinpointSizeOption) -> Unit,
    onLoadSampleJpg: () -> Unit,
    onLoadGalleryUri: (Uri) -> Unit,
    onReturnToLiveCamera: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            onLoadGalleryUri(uri)
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF17171B),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_swatchy_mark),
                    contentDescription = "Swatchy",
                    modifier = Modifier.size(32.dp)
                )
                Column {
                    Text(
                        text = "Instrument Settings",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = "Swatchy v${BuildConfig.VERSION_NAME}",
                        fontSize = 11.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Turn off camera when paused", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "Saves battery & thermals; restores exact exposure & WB on resume",
                        fontSize = 12.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
                Switch(
                    checked = settings.turnOffCameraOnPause,
                    onCheckedChange = onToggleCameraSleep
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Apply 50/50 Tone Curve", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "Fritsch–Carlson neutral LUT blend before CCM",
                        fontSize = 12.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }
                Switch(
                    checked = settings.applyToneCurve,
                    onCheckedChange = onToggleToneCurve
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Reference Chart Layout", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardLayout.entries.forEach { layout ->
                        FilterChip(
                            selected = settings.layoutPreference == layout,
                            onClick = { onSelectLayout(layout) },
                            label = { Text(layout.shortLabel, fontSize = 12.sp) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Pinpoint Reticle Size", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PinpointSizeOption.entries.forEach { opt ->
                        FilterChip(
                            selected = settings.pinpointSize == opt,
                            onClick = { onSelectPinpointSize(opt) },
                            label = { Text(opt.label, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (BuildConfig.DEBUG) {
                HorizontalDivider(color = Color(0xFF2D2D36))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Debug Input (Emulator / Bench)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onLoadSampleJpg()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Load sample.jpg", fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Pick Photo", fontSize = 12.sp)
                        }
                    }
                    if (isDebugPhotoActive) {
                        OutlinedButton(
                            onClick = {
                                onReturnToLiveCamera()
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Return to Live Camera")
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
