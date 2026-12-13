package ca.bralten.swatchy.ui.viewfinder

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.ReticleMode
import ca.bralten.swatchy.gl.ReticlePosition
import ca.bralten.swatchy.gl.ViewportTransform
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun ReticleAndQuadOverlay(
    viewportTransform: ViewportTransform,
    detectedCorners: FloatArray?,
    cardLost: Boolean,
    showQuad: Boolean,
    showReticle: Boolean = true,
    reticleMode: ReticleMode,
    pinpointSize: PinpointSizeOption,
    reticlePosition: ReticlePosition = ReticlePosition.CENTER,
    isDraggingReticle: Boolean = false,
    sampleStdDev: Float,
    modifier: Modifier = Modifier
) {
    val quadAlpha by animateFloatAsState(
        targetValue = if (cardLost) 0.35f else 0.9f,
        label = "quadAlpha"
    )

    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Detected calibration card [0,6] x [0,4] patch perimeter wireframe
            if (showQuad && detectedCorners != null && detectedCorners.size == 8) {
                val p0 = Offset(
                    viewportTransform.normalizedToViewX(detectedCorners[0]),
                    viewportTransform.normalizedToViewY(detectedCorners[1])
                )
                val p1 = Offset(
                    viewportTransform.normalizedToViewX(detectedCorners[2]),
                    viewportTransform.normalizedToViewY(detectedCorners[3])
                )
                val p2 = Offset(
                    viewportTransform.normalizedToViewX(detectedCorners[4]),
                    viewportTransform.normalizedToViewY(detectedCorners[5])
                )
                val p3 = Offset(
                    viewportTransform.normalizedToViewX(detectedCorners[6]),
                    viewportTransform.normalizedToViewY(detectedCorners[7])
                )

                val path = Path().apply {
                    moveTo(p0.x, p0.y)
                    lineTo(p1.x, p1.y)
                    lineTo(p2.x, p2.y)
                    lineTo(p3.x, p3.y)
                    close()
                }
                val quadColor = if (cardLost) {
                    Color(0xFFF59E0B).copy(alpha = quadAlpha)
                } else {
                    Color(0xFF4ADE80).copy(alpha = quadAlpha)
                }
                drawPath(path = path, color = quadColor, style = Stroke(width = 2.5.dp.toPx()))
                for (pt in listOf(p0, p1, p2, p3)) {
                    drawCircle(color = quadColor, radius = 4.dp.toPx(), center = pt)
                }
            }

            // Sampling reticle
            if (showReticle) {
                val cx = w * reticlePosition.x
                val cy = h * reticlePosition.y

                when (reticleMode) {
                    ReticleMode.PINPOINT -> {
                        val sampleBoxPx = when (pinpointSize) {
                            PinpointSizeOption.PX_7 -> 7f
                            PinpointSizeOption.PCT_05 -> max(5f, 0.005f * min(w, h))
                        }
                        val ringRadius = max(14.dp.toPx(), sampleBoxPx * 1.8f)
                        val haloWidth = if (isDraggingReticle) 4.25.dp.toPx() else 3.5.dp.toPx()
                        val ringWidth = if (isDraggingReticle) 2.5.dp.toPx() else 1.75.dp.toPx()

                        // Subtle dark halo for contrast on bright surfaces
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.55f),
                            radius = ringRadius,
                            center = Offset(cx, cy),
                            style = Stroke(width = haloWidth)
                        )
                        drawCircle(
                            color = Color.White,
                            radius = ringRadius,
                            center = Offset(cx, cy),
                            style = Stroke(width = ringWidth)
                        )

                        val gap = 6.dp.toPx()
                        val arm = ringRadius + 8.dp.toPx()
                        val lines = listOf(
                            Offset(cx - arm, cy) to Offset(cx - gap, cy),
                            Offset(cx + gap, cy) to Offset(cx + arm, cy),
                            Offset(cx, cy - arm) to Offset(cx, cy - gap),
                            Offset(cx, cy + gap) to Offset(cx, cy + arm)
                        )
                        for ((a, b) in lines) {
                            drawLine(Color.Black.copy(alpha = 0.55f), a, b, strokeWidth = 3.dp.toPx())
                            drawLine(Color.White, a, b, strokeWidth = 1.5.dp.toPx())
                        }
                    }

                    ReticleMode.AREA -> {
                        val side = min(w, h) / 3f
                        val x0 = cx - side * 0.5f
                        val y0 = cy - side * 0.5f
                        val x1 = cx + side * 0.5f
                        val y1 = cy + side * 0.5f

                        // Subtle alignment guides matching square edges
                        val guideColor = Color.White.copy(alpha = 0.20f)
                        drawLine(guideColor, Offset(x0, 0f), Offset(x0, h), strokeWidth = 1.dp.toPx())
                        drawLine(guideColor, Offset(x1, 0f), Offset(x1, h), strokeWidth = 1.dp.toPx())
                        drawLine(guideColor, Offset(0f, y0), Offset(w, y0), strokeWidth = 1.dp.toPx())
                        drawLine(guideColor, Offset(0f, y1), Offset(w, y1), strokeWidth = 1.dp.toPx())

                        val haloWidth = if (isDraggingReticle) 4.75.dp.toPx() else 4.dp.toPx()
                        val boxWidth = if (isDraggingReticle) 2.75.dp.toPx() else 2.dp.toPx()

                        drawRect(
                            color = Color.Black.copy(alpha = 0.5f),
                            topLeft = Offset(x0, y0),
                            size = Size(side, side),
                            style = Stroke(width = haloWidth)
                        )
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(x0, y0),
                            size = Size(side, side),
                            style = Stroke(width = boxWidth)
                        )
                        if (isDraggingReticle) {
                            val dotRadius = 3.5.dp.toPx()
                            for (pt in listOf(
                                Offset(x0, y0),
                                Offset(x1, y0),
                                Offset(x1, y1),
                                Offset(x0, y1)
                            )) {
                                drawCircle(color = Color.White, radius = dotRadius, center = pt)
                            }
                        }
                    }
                }
            }
        }

        // Surface non-uniformity indicator (FR-1.4), positioned cleanly near the reticle
        if (showReticle && sampleStdDev > 18f) {
            val (offsetXPx, offsetYPx) = with(density) {
                val viewW = constraints.maxWidth.toFloat()
                val viewH = constraints.maxHeight.toFloat()
                val cx = viewW * reticlePosition.x
                val cy = viewH * reticlePosition.y
                val baseHalf = when (reticleMode) {
                    ReticleMode.PINPOINT -> 26.dp.toPx()
                    ReticleMode.AREA -> min(viewW, viewH) / 6f
                }
                val halfW = viewW * 0.5f
                val marginPx = 96.dp.toPx()
                val ox = if (halfW > marginPx) {
                    (cx - halfW).coerceIn(-(halfW - marginPx), (halfW - marginPx))
                } else {
                    0f
                }
                val belowY = cy + baseHalf + 16.dp.toPx()
                val aboveY = cy - baseHalf - 40.dp.toPx()
                val oy = if (belowY > viewH * 0.70f && aboveY > 64.dp.toPx()) aboveY else belowY
                ox.roundToInt() to oy.roundToInt()
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xCC2B2212),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset { IntOffset(offsetXPx, offsetYPx) }
            ) {
                Text(
                    text = String.format(Locale.US, "Textured surface (σ %.1f)", sampleStdDev),
                    fontSize = 11.sp,
                    color = Color(0xFFFCD34D),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}
