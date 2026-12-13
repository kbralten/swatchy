package ca.bralten.swatchy.ui.viewfinder

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.calibration.CalibrationProfile
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.gl.ViewportTransform
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
fun SampleReviewOverlay(
    settledBitmap: Bitmap,
    initialCorners: FloatArray,
    resetCorners: FloatArray,
    autoDetected: Boolean,
    solvedProfile: CalibrationProfile?,
    solvedLayout: CardLayout,
    isSolving: Boolean,
    onCornersDragEnd: (FloatArray) -> Unit,
    onApply: (FloatArray) -> Unit,
    onRetake: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onRetake() }

    val imageBitmap = remember(settledBitmap) { settledBitmap.asImageBitmap() }
    var corners by remember(settledBitmap) { mutableStateOf(initialCorners.copyOf()) }
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }
    var activeHandleIdx by remember { mutableIntStateOf(-1) }
    var dragViewPos by remember { mutableStateOf<Offset?>(null) }

    val vt = remember(boxSize, settledBitmap) {
        ViewportTransform.compute(
            viewWidth = boxSize.width,
            viewHeight = boxSize.height,
            imageWidth = settledBitmap.width,
            imageHeight = settledBitmap.height,
            centerCrop = false
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E10))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (autoDetected) "Sample Captured" else "Card Not Auto-Detected",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp
                )
                Spacer(Modifier.width(8.dp))
                val (badgeBg, badgeFg, badgeText) = when {
                    isSolving -> Triple(
                        Color(0xFF282830),
                        Color(0xFFD0D0DA),
                        "Solving…"
                    )
                    solvedProfile != null -> Triple(
                        Color(0xFF1F3626),
                        Color(0xFF86EFAC),
                        String.format(Locale.US, "%s • ΔE %.1f", solvedLayout.shortLabel, solvedProfile.meanDeltaEAfter)
                    )
                    else -> Triple(
                        Color(0xFF3F2B0D),
                        Color(0xFFFCD34D),
                        "Place corners on card"
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = badgeBg
                ) {
                    Text(
                        text = badgeText,
                        color = badgeFg,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                text = if (autoDetected) {
                    "Drag any corner handle to adjust, or apply calibration."
                } else {
                    "Drag the 4 handles to the outer corners of the 6×4 color patches."
                },
                color = Color(0xFFB4B4BE),
                fontSize = 12.sp
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { boxSize = it }
                .pointerInput(vt) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            var bestIdx = -1
                            var bestDist = 72.dp.toPx()
                            for (i in 0 until 4) {
                                val hx = vt.normalizedToViewX(corners[i * 2])
                                val hy = vt.normalizedToViewY(corners[i * 2 + 1])
                                val d = hypot(startOffset.x - hx, startOffset.y - hy)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestIdx = i
                                }
                            }
                            activeHandleIdx = bestIdx
                            if (bestIdx >= 0) {
                                dragViewPos = Offset(
                                    vt.normalizedToViewX(corners[bestIdx * 2]),
                                    vt.normalizedToViewY(corners[bestIdx * 2 + 1])
                                )
                            }
                        },
                        onDragEnd = {
                            if (activeHandleIdx >= 0) {
                                onCornersDragEnd(corners.copyOf())
                            }
                            activeHandleIdx = -1
                            dragViewPos = null
                        },
                        onDragCancel = {
                            activeHandleIdx = -1
                            dragViewPos = null
                        },
                        onDrag = { change, dragAmount ->
                            val idx = activeHandleIdx
                            if (idx < 0) return@detectDragGestures
                            change.consume()
                            val curX = vt.normalizedToViewX(corners[idx * 2]) + dragAmount.x
                            val curY = vt.normalizedToViewY(corners[idx * 2 + 1]) + dragAmount.y
                            val nx = vt.viewToNormalizedX(curX)
                            val ny = vt.viewToNormalizedY(curY)
                            val updated = corners.copyOf()
                            updated[idx * 2] = nx
                            updated[idx * 2 + 1] = ny
                            corners = updated
                            dragViewPos = Offset(
                                vt.normalizedToViewX(nx),
                                vt.normalizedToViewY(ny)
                            )
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawImage(
                    image = imageBitmap,
                    dstOffset = IntOffset(vt.offsetX.roundToInt(), vt.offsetY.roundToInt()),
                    dstSize = IntSize(vt.drawnWidth.roundToInt(), vt.drawnHeight.roundToInt())
                )

                val viewPts = List(4) { i ->
                    Offset(
                        vt.normalizedToViewX(corners[i * 2]),
                        vt.normalizedToViewY(corners[i * 2 + 1])
                    )
                }

                // Draw perspective-projected 6x4 internal subdivision grid
                val homography = solve4PointHomography(
                    dstX = floatArrayOf(viewPts[0].x, viewPts[1].x, viewPts[2].x, viewPts[3].x),
                    dstY = floatArrayOf(viewPts[0].y, viewPts[1].y, viewPts[2].y, viewPts[3].y)
                )
                if (homography != null) {
                    val gridColor = Color(0xFF4ADE80).copy(alpha = 0.72f)
                    for (c in 1..5) {
                        val a = projectHomography(homography, c.toFloat(), 0f)
                        val b = projectHomography(homography, c.toFloat(), 4f)
                        drawLine(gridColor, a, b, strokeWidth = 1.25.dp.toPx())
                    }
                    for (r in 1..3) {
                        val a = projectHomography(homography, 0f, r.toFloat())
                        val b = projectHomography(homography, 6f, r.toFloat())
                        drawLine(gridColor, a, b, strokeWidth = 1.25.dp.toPx())
                    }
                }

                // Outer perimeter
                val border = Path().apply {
                    moveTo(viewPts[0].x, viewPts[0].y)
                    lineTo(viewPts[1].x, viewPts[1].y)
                    lineTo(viewPts[2].x, viewPts[2].y)
                    lineTo(viewPts[3].x, viewPts[3].y)
                    close()
                }
                drawPath(border, color = Color(0xFF4ADE80), style = Stroke(width = 2.5.dp.toPx()))

                // Corner handles
                viewPts.forEachIndexed { idx, pt ->
                    val isDragging = idx == activeHandleIdx
                    val radius = if (isDragging) 14.dp.toPx() else 11.dp.toPx()
                    drawCircle(color = Color.Black.copy(alpha = 0.65f), radius = radius + 2.dp.toPx(), center = pt)
                    drawCircle(
                        color = if (isDragging) Color(0xFFFACC15) else Color(0xFF4ADE80),
                        radius = radius,
                        center = pt
                    )
                    drawCircle(color = Color.White, radius = 3.dp.toPx(), center = pt)
                }

                // 2.5x circular magnifier loupe offset above active finger
                val activeIdx = activeHandleIdx
                val fingerPt = dragViewPos
                if (activeIdx >= 0 && fingerPt != null) {
                    val loupeRadius = 56.dp.toPx()
                    val loupeCenter = Offset(
                        x = fingerPt.x.coerceIn(loupeRadius + 8f, size.width - loupeRadius - 8f),
                        y = (fingerPt.y - 108.dp.toPx()).let { candidate ->
                            if (candidate < loupeRadius + 8f) fingerPt.y + 108.dp.toPx() else candidate
                        }
                    )
                    val zoom = 2.5f
                    val imgCenterX = vt.offsetX + vt.drawnWidth * corners[activeIdx * 2]
                    val imgCenterY = vt.offsetY + vt.drawnHeight * corners[activeIdx * 2 + 1]

                    val clipCircle = Path().apply {
                        addOval(
                            Rect(
                                loupeCenter.x - loupeRadius,
                                loupeCenter.y - loupeRadius,
                                loupeCenter.x + loupeRadius,
                                loupeCenter.y + loupeRadius
                            )
                        )
                    }
                    drawCircle(Color.Black, radius = loupeRadius + 3.dp.toPx(), center = loupeCenter)
                    clipPath(clipCircle) {
                        drawRect(
                            color = Color(0xFF121214),
                            topLeft = Offset(loupeCenter.x - loupeRadius, loupeCenter.y - loupeRadius),
                            size = androidx.compose.ui.geometry.Size(loupeRadius * 2, loupeRadius * 2)
                        )
                        val scaledLeft = loupeCenter.x - (imgCenterX - vt.offsetX) * zoom
                        val scaledTop = loupeCenter.y - (imgCenterY - vt.offsetY) * zoom
                        drawImage(
                            image = imageBitmap,
                            dstOffset = IntOffset(scaledLeft.roundToInt(), scaledTop.roundToInt()),
                            dstSize = IntSize(
                                (vt.drawnWidth * zoom).roundToInt(),
                                (vt.drawnHeight * zoom).roundToInt()
                            )
                        )
                        // Crosshair inside loupe
                        drawLine(
                            Color(0xFF4ADE80),
                            Offset(loupeCenter.x - 18f, loupeCenter.y),
                            Offset(loupeCenter.x + 18f, loupeCenter.y),
                            strokeWidth = 2f
                        )
                        drawLine(
                            Color(0xFF4ADE80),
                            Offset(loupeCenter.x, loupeCenter.y - 18f),
                            Offset(loupeCenter.x, loupeCenter.y + 18f),
                            strokeWidth = 2f
                        )
                    }
                    drawCircle(
                        color = Color.White,
                        radius = loupeRadius,
                        center = loupeCenter,
                        style = Stroke(width = 2.5.dp.toPx())
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onRetake,
                modifier = Modifier.weight(1f)
            ) {
                Text("Retake")
            }
            OutlinedButton(
                onClick = {
                    val reset = resetCorners.copyOf()
                    corners = reset
                    onCornersDragEnd(reset.copyOf())
                },
                modifier = Modifier.weight(1f)
            ) {
                Text("Reset")
            }
            Button(
                onClick = { onApply(corners.copyOf()) },
                enabled = !isSolving,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4ADE80), contentColor = Color.Black),
                modifier = Modifier.weight(1.3f)
            ) {
                Text(
                    text = if (isSolving) "Solving…" else "Apply",
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

private fun solve4PointHomography(dstX: FloatArray, dstY: FloatArray): FloatArray? {
    val srcX = floatArrayOf(0f, 6f, 6f, 0f)
    val srcY = floatArrayOf(0f, 0f, 4f, 4f)
    val a = Array(8) { DoubleArray(9) }
    for (i in 0 until 4) {
        val sx = srcX[i].toDouble()
        val sy = srcY[i].toDouble()
        val dx = dstX[i].toDouble()
        val dy = dstY[i].toDouble()
        a[i * 2] = doubleArrayOf(sx, sy, 1.0, 0.0, 0.0, 0.0, -dx * sx, -dx * sy, dx)
        a[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, sx, sy, 1.0, -dy * sx, -dy * sy, dy)
    }

    for (col in 0 until 8) {
        var pivot = col
        var maxVal = abs(a[col][col])
        for (r in col + 1 until 8) {
            if (abs(a[r][col]) > maxVal) {
                maxVal = abs(a[r][col])
                pivot = r
            }
        }
        if (maxVal < 1e-9) return null
        if (pivot != col) {
            val tmp = a[col]; a[col] = a[pivot]; a[pivot] = tmp
        }
        val inv = 1.0 / a[col][col]
        for (r in col + 1 until 8) {
            val f = a[r][col] * inv
            for (c in col until 9) a[r][c] -= f * a[col][c]
        }
    }

    val h = DoubleArray(9)
    h[8] = 1.0
    for (r in 7 downTo 0) {
        var sum = a[r][8]
        for (c in r + 1 until 8) sum -= a[r][c] * h[c]
        h[r] = sum / a[r][r]
    }
    return FloatArray(9) { i -> h[i].toFloat() }
}

private fun projectHomography(h: FloatArray, x: Float, y: Float): Offset {
    val w = h[6] * x + h[7] * y + h[8]
    val safeW = if (abs(w) > 1e-6f) w else 1e-6f
    return Offset(
        (h[0] * x + h[1] * y + h[2]) / safeW,
        (h[3] * x + h[4] * y + h[5]) / safeW
    )
}
