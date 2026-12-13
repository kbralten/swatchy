package ca.bralten.swatchy.calibration

import ca.bralten.swatchy.color.ColorSpaceConverter
import kotlin.math.abs

/**
 * Exponential Moving Average (EMA) temporal profile smoother for Fixture Mode (FR-4.2).
 * Smooths whiteBalance[3], toneLut[256], and ccm[9] with alpha = 0.25.
 * Resets immediately if mean patch DeltaE2000 jumps > 8.0 or layout changes.
 */
class ProfileSmoother(private val alpha: Float = 0.25f) {

    data class SmoothedOutput(
        val profile: CalibrationProfile,
        val didReset: Boolean
    )

    private var prevProfile: CalibrationProfile? = null
    private var prevSampledSrgb: FloatArray? = null

    fun update(
        newProfile: CalibrationProfile,
        sampledSrgb: FloatArray? = null
    ): SmoothedOutput {
        val current = prevProfile

        if (current == null || current.layoutCode != newProfile.layoutCode) {
            return resetWith(newProfile, sampledSrgb, didReset = current != null)
        }

        // Reset immediately if lighting jumps > 8.0 DeltaE2000 (either patch-to-patch or calibration DeltaE shift)
        val deltaEShift = abs(newProfile.meanDeltaEAfter - current.meanDeltaEAfter)
        val patchShift = computeMeanPatchDeltaE(prevSampledSrgb, sampledSrgb)
        if (deltaEShift > 8.0f || patchShift > 8.0f) {
            return resetWith(newProfile, sampledSrgb, didReset = true)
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

        val smoothed = newProfile.copy(
            whiteBalance = wb,
            toneLut = lut,
            ccm = ccm
        )
        prevProfile = smoothed
        prevSampledSrgb = sampledSrgb?.copyOf()
        return SmoothedOutput(smoothed, didReset = false)
    }

    fun reset() {
        prevProfile = null
        prevSampledSrgb = null
    }

    private fun resetWith(
        profile: CalibrationProfile,
        sampledSrgb: FloatArray?,
        didReset: Boolean
    ): SmoothedOutput {
        val copyProfile = profile.copy(
            whiteBalance = profile.whiteBalance.copyOf(),
            toneLut = profile.toneLut.copyOf(),
            ccm = profile.ccm.copyOf()
        )
        prevProfile = copyProfile
        prevSampledSrgb = sampledSrgb?.copyOf()
        return SmoothedOutput(copyProfile, didReset = didReset)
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
