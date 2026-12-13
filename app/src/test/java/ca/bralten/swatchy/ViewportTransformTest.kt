package ca.bralten.swatchy

import ca.bralten.swatchy.gl.ViewportTransform
import org.junit.Assert.assertEquals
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
}
