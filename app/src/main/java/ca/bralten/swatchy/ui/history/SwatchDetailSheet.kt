package ca.bralten.swatchy.ui.history

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.color.ColorSpaceConverter
import ca.bralten.swatchy.data.SwatchEntity
import ca.bralten.swatchy.data.SwatchExporter
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwatchDetailSheet(
    swatch: SwatchEntity,
    onSaveLabelAndNote: (Long, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var label by remember(swatch.id) { mutableStateOf(swatch.label) }
    var note by remember(swatch.id) { mutableStateOf(swatch.note) }
    var showFullScreenImage by remember(swatch.id) { mutableStateOf(false) }

    val values = remember(swatch) {
        ColorSpaceConverter.convertFromSrgb255(swatch.rFloat, swatch.gFloat, swatch.bFloat)
    }
    val rawLab = remember(swatch) {
        ColorSpaceConverter.srgbToLabD50(swatch.rawR.toFloat(), swatch.rawG.toFloat(), swatch.rawB.toFloat())
    }
    val shiftDeltaE = remember(swatch) {
        ColorSpaceConverter.ciede2000(rawLab, values.labD50)
    }
    val thumb = remember(swatch.thumbnailPath) {
        if (swatch.thumbnailPath.isNotEmpty() && File(swatch.thumbnailPath).exists()) {
            BitmapFactory.decodeFile(swatch.thumbnailPath)?.asImageBitmap()
        } else {
            null
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (label != swatch.label || note != swatch.note) {
                onSaveLabelAndNote(swatch.id, label, note)
            }
            onDismiss()
        },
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Raw vs Corrected Comparison Banner
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(swatch.rawR, swatch.rawG, swatch.rawB))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Raw ${swatch.rawHex}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFB4B4BE))
                }

                Column(
                    modifier = Modifier.weight(1.4f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(swatch.r, swatch.g, swatch.b))
                            .border(1.dp, Color.White.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        String.format(Locale.US, "Corrected %s (ΔE shift %.1f)", swatch.hex, shiftDeltaE),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }

                if (thumb != null) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF101014))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(12.dp))
                            .clickable { showFullScreenImage = true }
                    ) {
                        Image(
                            bitmap = thumb,
                            contentDescription = "Captured frame thumbnail",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.matchParentSize()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(Color(0xAA121214)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInFull,
                                contentDescription = "View full screen",
                                tint = Color.White,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }

            // Label & Note
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Swatch Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note / Surface Details") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )

            // Multi-space numerical breakdown
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF222228),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DetailRow("sRGB / Hex", "${swatch.hex}  (${swatch.r}, ${swatch.g}, ${swatch.b})")
                    DetailRow("Lab (D65)", String.format(Locale.US, "%.2f, %.2f, %.2f", values.labD65.l, values.labD65.a, values.labD65.b))
                    DetailRow("Lab (D50)", String.format(Locale.US, "%.2f, %.2f, %.2f", values.labD50.l, values.labD50.a, values.labD50.b))
                    DetailRow("LCh (D65)", String.format(Locale.US, "%.1f, %.1f, %.1f°", values.lchD65.l, values.lchD65.c, values.lchD65.h))
                    DetailRow("LCh (D50)", String.format(Locale.US, "%.1f, %.1f, %.1f°", values.lchD50.l, values.lchD50.c, values.lchD50.h))
                    DetailRow("HSV", String.format(Locale.US, "%.0f°, %.0f%%, %.0f%%", values.hsv.h, values.hsv.s, values.hsv.v))
                    DetailRow("HSL", String.format(Locale.US, "%.0f°, %.0f%%, %.0f%%", values.hsl.h, values.hsl.s, values.hsl.l))
                    DetailRow("CMYK", String.format(Locale.US, "%.0f%%, %.0f%%, %.0f%%, %.0f%%", values.cmyk.c, values.cmyk.m, values.cmyk.y, values.cmyk.k))
                    val reticleLabel = when (swatch.reticleMode) {
                        "PINPOINT" -> "Pinpoint"
                        "AREA", "AREA_1_9" -> "Area"
                        else -> swatch.reticleMode
                    }
                    DetailRow("Reticle / σ", "$reticleLabel  (σ ${String.format(Locale.US, "%.1f", swatch.sampleStdDev)})")
                    DetailRow("Calibration", "${swatch.calibrationMode} • ${swatch.cardLayout} • ΔE ${String.format(Locale.US, "%.2f", swatch.meanDeltaE)}")
                }
            }

            // Export Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val updated = swatch.copy(label = label, note = note)
                        clipboard.setText(AnnotatedString(SwatchExporter.toJson(updated)))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("JSON", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        val updated = swatch.copy(label = label, note = note)
                        clipboard.setText(AnnotatedString(SwatchExporter.toCsv(updated)))
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("CSV", fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        val updated = swatch.copy(label = label, note = note)
                        onSaveLabelAndNote(swatch.id, label, note)
                        val uri = SwatchExporter.exportSwatchCardPngUri(context, updated)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share Swatch Card"))
                    },
                    modifier = Modifier.weight(1.3f)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Share PNG", fontSize = 12.sp)
                }
            }
        }
    }

    if (showFullScreenImage && thumb != null) {
        FullScreenSwatchImageDialog(
            swatch = swatch,
            imageBitmap = thumb,
            onDismiss = { showFullScreenImage = false }
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 12.sp, color = Color(0xFF9E9EA8))
        Text(text = value, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Color.White)
    }
}
