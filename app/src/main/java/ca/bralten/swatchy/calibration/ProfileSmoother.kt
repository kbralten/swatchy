package ca.bralten.swatchy.calibration

import ca.bralten.swatchy.color.ColorSpaceConverter
import kotlin.math.abs

/**
 * Exponential Moving Average (EMA) temporal profile smoother for Fixture Mode (FR-4.2).
 * Smooths whiteBalance[3], toneLut[256], ccm[9], and quad corners[8] with alpha = 0.25.
 * Resets immediately if mean patch DeltaE2000 jumps > 8.0 or layout changes.
 */
class ProfileSmoother(private val alpha: Float = 0.25f) {

    data class SmoothedOutput(
        val profile: CalibrationProfile,
        val corners: FloatArray,
        val didReset: Boolean
    )

    private var prevProfile: CalibrationProfile? = null
    private var prevCorners: FloatArray? = null
    private var prevSampledSrgb: FloatArray? = null

    fun update(
        newProfile: CalibrationProfile,
        newCorners: FloatArray,
        sampledSrgb: FloatArray? = null
    ): SmoothedOutput {
        val current = prevProfile
        val currentCorners = prevCorners

        if (current == null || currentCorners == null || current.layoutCode != newProfile.layoutCode) {
            return resetWith(newProfile, newCorners, sampledSrgb, didReset = current != null)
        }

        // Reset immediately if lighting jumps > 8.0 DeltaE2000 (either patch-to-patch or calibration DeltaE shift)
        val deltaEShift = abs(newProfile.meanDeltaEAfter - current.meanDeltaEAfter)
        val patchShift = computeMeanPatchDeltaE(prevSampledSrgb, sampledSrgb)
        if (deltaEShift > 8.0f || patchShift > 8.0f) {
            return resetWith(newProfile, newCorners, sampledSrgb, didReset = true)
        }

        val invAlpha = 1f - alpha
        val wb = FloatArray(3) { i ->
            invAlpha * current.whiteBalance[i] + alpha * newProfile.whiteBalance[i]
        }
        val lut = FloatArray(256) { i ->
            invAlpha * current.toneLut[i] + alpha * newProfile.toneLut[i]
        }
        val ccm = FloatArray(9) { i ->
            invAlpha * current.ccm[i] + alpha * newProfile.ccm[i]
        }
        val corners = FloatArray(8) { i ->
            invAlpha * currentCorners[i] + alpha * newCorners[i]
        }

        val smoothed = newProfile.copy(
            whiteBalance = wb,
            toneLut = lut,
            ccm = ccm
        )
        prevProfile = smoothed
        prevCorners = corners
        prevSampledSrgb = sampledSrgb?.copyOf()
        return SmoothedOutput(smoothed, corners, didReset = false)
    }

    fun reset() {
        prevProfile = null
        prevCorners = null
        prevSampledSrgb = null
    }

    private fun resetWith(
        profile: CalibrationProfile,
        corners: FloatArray,
        sampledSrgb: FloatArray?,
        didReset: Boolean
    ): SmoothedOutput {
        val copyProfile = profile.copy(
            whiteBalance = profile.whiteBalance.copyOf(),
            toneLut = profile.toneLut.copyOf(),
            ccm = profile.ccm.copyOf()
        )
        val copyCorners = corners.copyOf()
        prevProfile = copyProfile
        prevCorners = copyCorners
        prevSampledSrgb = sampledSrgb?.copyOf()
        return SmoothedOutput(copyProfile, copyCorners, didReset = didReset)
    }

    private fun computeMeanPatchDeltaE(prev: FloatArray?, curr: FloatArray?): Float {
        if (prev == null || curr == null || prev.size < 72 || curr.size < 72) return 0f
        var sum = 0.0
        for (i in 0 until 24) {
            val off = i * 3
            val lab1 = ColorSpaceConverter.srgbToLabD50(prev[off], prev[off + 1], prev[off + 2])
            val lab2 = ColorSpaceConverter.srgbToLabD50(curr[off], curr[off + 1], curr[off + 2])
            sum += ColorSpaceConverter.ciede2000(lab1, lab2)
        }
        return (sum / 24.0).toFloat()
    }
}
