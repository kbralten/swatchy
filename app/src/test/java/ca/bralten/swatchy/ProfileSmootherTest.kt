package ca.bralten.swatchy

import ca.bralten.swatchy.calibration.CalibrationProfile
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.calibration.ProfileSmoother
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ProfileSmootherTest {

    private fun makeProfile(
        wbR: Float,
        deAfter: Float,
        layout: CardLayout = CardLayout.FLIPPED_1_3
    ) = CalibrationProfile(
        whiteBalance = floatArrayOf(wbR, 1.0f, 1.0f),
        toneLut = FloatArray(256) { i -> i / 255f },
        ccm = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f),
        layoutCode = layout.code,
        meanDeltaEBefore = 8.0f,
        meanDeltaEAfter = deAfter,
        maxDeltaEAfter = deAfter * 2f,
        meanDeltaEMatrixOnly = deAfter + 0.5f
    )

    @Test
    fun emaSmoothsSteadyFramesWithAlpha025() {
        val smoother = ProfileSmoother(alpha = 0.25f)
        val c1 = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)
        val c2 = floatArrayOf(0.2f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)

        val out1 = smoother.update(makeProfile(wbR = 1.0f, deAfter = 1.5f), c1)
        assertFalse(out1.didReset)
        assertTrue(abs(out1.profile.whiteBalance[0] - 1.0f) < 1e-5f)

        val out2 = smoother.update(makeProfile(wbR = 2.0f, deAfter = 1.6f), c2)
        assertFalse(out2.didReset)
        // 0.75 * 1.0 + 0.25 * 2.0 = 1.25
        assertTrue(abs(out2.profile.whiteBalance[0] - 1.25f) < 1e-5f)
        // 0.75 * 0.1 + 0.25 * 0.2 = 0.125
        assertTrue(abs(out2.corners[0] - 0.125f) < 1e-5f)
    }

    @Test
    fun resetsImmediatelyWhenDeltaEJumpsOver8() {
        val smoother = ProfileSmoother(alpha = 0.25f)
        val c = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f)

        smoother.update(makeProfile(wbR = 1.0f, deAfter = 1.5f), c)
        val outJump = smoother.update(makeProfile(wbR = 2.4f, deAfter = 10.5f), c)
        assertTrue(outJump.didReset)
        assertTrue(abs(outJump.profile.whiteBalance[0] - 2.4f) < 1e-5f)
    }
}
