package ca.bralten.swatchy.ui.history

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.R
import ca.bralten.swatchy.color.ColorFormatters
import ca.bralten.swatchy.color.ColorSpaceConverter
import ca.bralten.swatchy.color.ColorSpaceType
import ca.bralten.swatchy.data.SwatchEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistorySheet(
    swatches: List<SwatchEntity>,
    activeColorSpace: ColorSpaceType,
    onSelectSwatch: (SwatchEntity) -> Unit,
    onDeleteSwatch: (SwatchEntity) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isGridView by remember { mutableStateOf(false) }
    var fullScreenSwatch by remember { mutableStateOf<Pair<SwatchEntity, ImageBitmap>?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF17171B),
        contentColor = Color.White
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Swatch History",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                    Text(
                        text = "${swatches.size} saved swatches",
                        fontSize = 12.sp,
                        color = Color(0xFF9E9EA8)
                    )
                }

                IconButton(onClick = { isGridView = !isGridView }) {
                    Icon(
                        imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                        contentDescription = "Toggle list or grid",
                        tint = Color.White
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (swatches.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_swatchy_mark),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp)
                    )
                    Text(
                        text = "Tap the viewfinder or Hold button to capture and log swatches.",
                        fontSize = 13.sp,
                        color = Color(0xFF9E9EA8),
                        textAlign = TextAlign.Center
                    )
                }
            } else if (isGridView) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    items(swatches, key = { it.id }) { item ->
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF222228))
                                .clickable { onSelectSwatch(item) }
                                .padding(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1.2f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(item.r, item.g, item.b))
                                    .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = item.hex,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1
                            )
                            Text(
                                text = if (item.calibrationMode == "NONE") "Uncalib" else String.format(Locale.US, "ΔE %.1f", item.meanDeltaE),
                                fontSize = 10.sp,
                                color = Color(0xFFA1A1AA),
                                maxLines = 1
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    items(swatches, key = { it.id }) { item ->
                        SwatchHistoryRow(
                            swatch = item,
                            activeColorSpace = activeColorSpace,
                            onClick = { onSelectSwatch(item) },
                            onImageClick = { bmp -> fullScreenSwatch = item to bmp },
                            onDelete = { onDeleteSwatch(item) }
                        )
                    }
                }
            }
        }
    }

    fullScreenSwatch?.let { (swatch, bmp) ->
        FullScreenSwatchImageDialog(
            swatch = swatch,
            imageBitmap = bmp,
            onDismiss = { fullScreenSwatch = null }
        )
    }
}

@Composable
private fun SwatchHistoryRow(
    swatch: SwatchEntity,
    activeColorSpace: ColorSpaceType,
    onClick: () -> Unit,
    onImageClick: (ImageBitmap) -> Unit,
    onDelete: () -> Unit
) {
    val values = remember(swatch) {
        ColorSpaceConverter.convertFromSrgb255(swatch.rFloat, swatch.gFloat, swatch.bFloat)
    }
    val readout = ColorFormatters.formatPrimaryReadout(values, activeColorSpace)
    val dateText = remember(swatch.timestampMs) {
        SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(swatch.timestampMs))
    }
    val thumb = remember(swatch.thumbnailPath) {
        if (swatch.thumbnailPath.isNotEmpty() && File(swatch.thumbnailPath).exists()) {
            BitmapFactory.decodeFile(swatch.thumbnailPath)?.asImageBitmap()
        } else {
            null
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF222228),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(swatch.r, swatch.g, swatch.b))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.width(10.dp))
            if (thumb != null) {
                Image(
                    bitmap = thumb,
                    contentDescription = "View saved sample image",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF101014))
                        .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(8.dp))
                        .clickable { onImageClick(thumb) }
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = swatch.label.ifBlank { readout },
                    fontFamily = if (swatch.label.isBlank()) FontFamily.Monospace else FontFamily.SansSerif,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (swatch.label.isNotBlank()) {
                    Text(
                        text = readout,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = Color(0xFFD0D0DA),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "$dateText • ${swatch.calibrationMode}" +
                        if (swatch.calibrationMode != "NONE") String.format(Locale.US, " • ΔE %.1f", swatch.meanDeltaE) else "",
                    fontSize = 11.sp,
                    color = Color(0xFF9E9EA8),
                    maxLines = 1
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete swatch",
                    tint = Color(0xFF9E9EA8)
                )
            }
        }
    }
}
