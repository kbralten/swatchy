package ca.bralten.swatchy

import ca.bralten.swatchy.data.PinpointSizeOption
import ca.bralten.swatchy.data.ReticleMode
import ca.bralten.swatchy.gl.ReticlePosition
import ca.bralten.swatchy.gl.ViewportTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

class ViewportTransformTest {

    @Test
    fun squareAreaTargetMapsToSquareImageRegionInCenterCropAndCenterFit() {
        val viewW = 1080
        val viewH = 2400
        val imgW = 1080
        val imgH = 1440

        val sidePx = min(viewW, viewH) / 3f
        val halfW = (sidePx * 0.5f) / viewW
        val halfH = (sidePx * 0.5f) / viewH

        for (centerCrop in listOf(true, false)) {
            val vt = ViewportTransform.compute(viewW, viewH, imgW, imgH, centerCrop = centerCrop)
            val uv = vt.viewNormRectToFboUvRect(0.5f - halfW, 0.5f - halfH, 0.5f + halfW, 0.5f + halfH)

            val sampledImgW = (uv[2] - uv[0]) * imgW
            val sampledImgH = (uv[3] - uv[1]) * imgH
            assertEquals(
                "Area target must be square in image pixels (centerCrop=$centerCrop)",
                sampledImgW,
                sampledImgH,
                0.5f
            )
        }
    }

    @Test
    fun clampedOffCenterAreaReticleStaysInsideBoundsAndSquare() {
        val viewW = 1080
        val viewH = 2400
        val imgW = 1080
        val imgH = 1440

        val sidePx = min(viewW, viewH) / 3f
        val halfW = (sidePx * 0.5f) / viewW
        val halfH = (sidePx * 0.5f) / viewH

        for (centerCrop in listOf(true, false)) {
            val vt = ViewportTransform.compute(viewW, viewH, imgW, imgH, centerCrop = centerCrop)
            val clamped = ReticlePosition.clamp(
                normX = 0.0f,
                normY = 0.0f,
                vt = vt,
                reticleMode = ReticleMode.AREA,
                pinpointSize = PinpointSizeOption.PX_7
            )

            // Must stay inside visible image region + half-box margin
            val leftPx = clamped.x * viewW - sidePx * 0.5f
            val topPx = clamped.y * viewH - sidePx * 0.5f
            assertTrue("Left edge ($leftPx) must be >= 0", leftPx >= -0.5f)
            assertTrue("Top edge ($topPx) must be >= offsetY (${vt.offsetY})", topPx >= vt.offsetY - 0.5f)

            val uv = vt.viewNormRectToFboUvRect(
                clamped.x - halfW,
                clamped.y - halfH,
                clamped.x + halfW,
                clamped.y + halfH
            )
            val sampledImgW = (uv[2] - uv[0]) * imgW
            val sampledImgH = (uv[3] - uv[1]) * imgH
            assertEquals(
                "Off-center area target must remain square (centerCrop=$centerCrop)",
                sampledImgW,
                sampledImgH,
                0.5f
            )
        }
    }

    @Test
    fun clampedPinpointStaysInsideLetterboxedImageAndCenterDefaultIsHalf() {
        assertEquals(0.5f, ReticlePosition.CENTER.x, 1e-6f)
        assertEquals(0.5f, ReticlePosition.CENTER.y, 1e-6f)

        val viewW = 1080
        val viewH = 2400
        val vtFit = ViewportTransform.compute(viewW, viewH, 1080, 1440, centerCrop = false)

        val topClamped = ReticlePosition.clamp(
            normX = 0.5f,
            normY = 0.0f,
            vt = vtFit,
            reticleMode = ReticleMode.PINPOINT,
            pinpointSize = PinpointSizeOption.PX_7
        )
        val yPx = topClamped.y * viewH
        assertTrue("Pinpoint must stay inside letterboxed image top (${vtFit.offsetY}), got $yPx", yPx >= vtFit.offsetY)

        val bottomClamped = ReticlePosition.clamp(
            normX = 0.5f,
            normY = 1.0f,
            vt = vtFit,
            reticleMode = ReticleMode.PINPOINT,
            pinpointSize = PinpointSizeOption.PX_7
        )
        val bottomYPx = bottomClamped.y * viewH
        assertTrue(
            "Pinpoint must stay inside letterboxed image bottom (${vtFit.offsetY + vtFit.drawnHeight}), got $bottomYPx",
            bottomYPx <= vtFit.offsetY + vtFit.drawnHeight
        )
    }

    @Test
    fun fboUvRectToImageNormRectMapsTopAndBottomCorrectly() {
        val viewW = 1080
        val viewH = 2400
        val imgW = 1080
        val imgH = 1440
        val vt = ViewportTransform.compute(viewW, viewH, imgW, imgH, centerCrop = true)

        val halfW = 3.5f / viewW
        val halfH = 3.5f / viewH

        // Top quarter of viewport -> top half of upright image (ny < 0.5)
        val topUv = vt.viewNormRectToFboUvRect(0.5f - halfW, 0.25f - halfH, 0.5f + halfW, 0.25f + halfH)
        val topImg = ViewportTransform.fboUvRectToImageNormRect(topUv)
        assertTrue("Expected top ny0 < ny1 < 0.5, got ${topImg[1]}..${topImg[3]}", topImg[1] < topImg[3] && topImg[3] < 0.5f)

        // Bottom quarter of viewport -> bottom half of upright image (ny > 0.5)
        val botUv = vt.viewNormRectToFboUvRect(0.5f - halfW, 0.75f - halfH, 0.5f + halfW, 0.75f + halfH)
        val botImg = ViewportTransform.fboUvRectToImageNormRect(botUv)
        assertTrue("Expected bottom 0.5 < ny0 < ny1 <= 1, got ${botImg[1]}..${botImg[3]}", botImg[1] > 0.5f && botImg[1] < botImg[3] && botImg[3] <= 1f)

        // Off-center Area rect stays square in image pixels
        val sidePx = min(viewW, viewH) / 3f
        val areaHalfW = (sidePx * 0.5f) / viewW
        val areaHalfH = (sidePx * 0.5f) / viewH
        val areaUv = vt.viewNormRectToFboUvRect(0.35f - areaHalfW, 0.4f - areaHalfH, 0.35f + areaHalfW, 0.4f + areaHalfH)
        val areaImg = ViewportTransform.fboUvRectToImageNormRect(areaUv)
        assertEquals((areaImg[2] - areaImg[0]) * imgW, (areaImg[3] - areaImg[1]) * imgH, 0.5f)
    }
}
