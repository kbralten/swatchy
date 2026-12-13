package ca.bralten.swatchy.gl

import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.ReticleMode
import kotlin.math.max
import kotlin.math.min

/**
 * Normalized viewport coordinates [0,1]x[0,1] (top-left origin) for the sampling reticle center.
 */
data class ReticlePosition(
    val x: Float = 0.5f,
    val y: Float = 0.5f
) {
    companion object {
        val CENTER = ReticlePosition(0.5f, 0.5f)

        fun clamp(
            normX: Float,
            normY: Float,
            vt: ViewportTransform,
            reticleMode: ReticleMode,
            pinpointSize: PinpointSizeOption
        ): ReticlePosition {
            if (vt.viewWidth <= 1 || vt.viewHeight <= 1) {
                return ReticlePosition(normX.coerceIn(0f, 1f), normY.coerceIn(0f, 1f))
            }
            val vw = vt.viewWidth.toFloat()
            val vh = vt.viewHeight.toFloat()

            // Visible rendered image region inside the viewport (respects letterbox bars in centerFit)
            val imgLeft = max(0f, vt.offsetX)
            val imgRight = min(vw, vt.offsetX + vt.drawnWidth)
            val imgTop = max(0f, vt.offsetY)
            val imgBottom = min(vh, vt.offsetY + vt.drawnHeight)

            val halfSidePx = when (reticleMode) {
                ReticleMode.PINPOINT -> {
                    val sampleBoxPx = when (pinpointSize) {
                        PinpointSizeOption.PX_7 -> 7f
                        PinpointSizeOption.PCT_05 -> max(5f, 0.005f * min(vw, vh))
                    }
                    max(12f, sampleBoxPx * 0.5f)
                }
                ReticleMode.AREA -> (min(vw, vh) / 3f) * 0.5f
            }

            val minX = imgLeft + halfSidePx
            val maxX = imgRight - halfSidePx
            val clampedPxX = if (minX <= maxX) {
                (normX * vw).coerceIn(minX, maxX)
            } else {
                (imgLeft + imgRight) * 0.5f
            }

            val minY = imgTop + halfSidePx
            val maxY = imgBottom - halfSidePx
            val clampedPxY = if (minY <= maxY) {
                (normY * vh).coerceIn(minY, maxY)
            } else {
                (imgTop + imgBottom) * 0.5f
            }

            return ReticlePosition(
                x = (clampedPxX / vw).coerceIn(0f, 1f),
                y = (clampedPxY / vh).coerceIn(0f, 1f)
            )
        }
    }
}
