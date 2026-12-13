package ca.bralten.swatchy.calibration

enum class CardLayout(val code: Int, val displayName: String, val shortLabel: String) {
    AUTO(0, "Auto", "Auto"),
    STANDARD(1, "Standard 24", "Std24"),
    FLIPPED_1_3(2, "SpyderCHECKR 24", "Spyder24");

    companion object {
        fun fromCode(code: Int): CardLayout = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

data class CalibrationProfile(
    val whiteBalance: FloatArray,
    val toneLut: FloatArray,
    val ccm: FloatArray,
    val layoutCode: Int,
    val meanDeltaEBefore: Float,
    val meanDeltaEAfter: Float,
    val maxDeltaEAfter: Float,
    val meanDeltaEMatrixOnly: Float
) {
    val layout: CardLayout
        get() = CardLayout.fromCode(layoutCode)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CalibrationProfile) return false
        return whiteBalance.contentEquals(other.whiteBalance) &&
            toneLut.contentEquals(other.toneLut) &&
            ccm.contentEquals(other.ccm) &&
            layoutCode == other.layoutCode &&
            meanDeltaEBefore == other.meanDeltaEBefore &&
            meanDeltaEAfter == other.meanDeltaEAfter &&
            maxDeltaEAfter == other.maxDeltaEAfter &&
            meanDeltaEMatrixOnly == other.meanDeltaEMatrixOnly
    }

    override fun hashCode(): Int {
        var result = whiteBalance.contentHashCode()
        result = 31 * result + toneLut.contentHashCode()
        result = 31 * result + ccm.contentHashCode()
        result = 31 * result + layoutCode
        return result
    }

    companion object {
        val IDENTITY: CalibrationProfile by lazy {
            CalibrationProfile(
                whiteBalance = floatArrayOf(1f, 1f, 1f),
                toneLut = FloatArray(256) { i -> i / 255f },
                ccm = floatArrayOf(
                    1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, 1f
                ),
                layoutCode = CardLayout.AUTO.code,
                meanDeltaEBefore = 0f,
                meanDeltaEAfter = 0f,
                maxDeltaEAfter = 0f,
                meanDeltaEMatrixOnly = 0f
            )
        }
    }
}

data class DetectionAndSolveResult(
    val detected: Boolean,
    val confidence: Float,
    val layoutCode: Int,
    val corners: FloatArray,
    val sampledSrgb: FloatArray,
    val profile: CalibrationProfile?
) {
    val layout: CardLayout
        get() = CardLayout.fromCode(layoutCode)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DetectionAndSolveResult) return false
        return detected == other.detected &&
            confidence == other.confidence &&
            layoutCode == other.layoutCode &&
            corners.contentEquals(other.corners) &&
            sampledSrgb.contentEquals(other.sampledSrgb) &&
            profile == other.profile
    }

    override fun hashCode(): Int {
        var result = detected.hashCode()
        result = 31 * result + confidence.hashCode()
        result = 31 * result + layoutCode
        result = 31 * result + corners.contentHashCode()
        return result
    }
}

data class ReticleSample(
    val r: Float,
    val g: Float,
    val b: Float,
    val stdDev: Float
)
