package ca.bralten.swatchy.calibration

import java.nio.ByteBuffer

object PatchyNative {
    init {
        System.loadLibrary("patchy_calibration")
    }

    fun detectAndSolve(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0,
        preferredLayout: CardLayout = CardLayout.AUTO
    ): DetectionAndSolveResult {
        require(rgbaBuffer.isDirect) { "rgbaBuffer must be a direct ByteBuffer" }
        return nativeDetectAndSolve(rgbaBuffer, width, height, rotationDegrees, preferredLayout.code)
    }

    fun solveWithManualCorners(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int = 0,
        corners: FloatArray,
        preferredLayout: CardLayout = CardLayout.AUTO
    ): DetectionAndSolveResult {
        require(rgbaBuffer.isDirect) { "rgbaBuffer must be a direct ByteBuffer" }
        require(corners.size == 8) { "corners must have 8 floats [TLx,TLy,TRx,TRy,BRx,BRy,BLx,BLy]" }
        return nativeSolveWithManualCorners(rgbaBuffer, width, height, rotationDegrees, corners, preferredLayout.code)
    }

    fun correctRgbaBuffer(
        srcRgbaBuffer: ByteBuffer,
        dstRgbaBuffer: ByteBuffer,
        pixelCount: Int,
        profile: CalibrationProfile,
        applyToneCurve: Boolean = true,
        strength: Float = 1.0f
    ) {
        require(srcRgbaBuffer.isDirect && dstRgbaBuffer.isDirect) { "Buffers must be direct" }
        nativeCorrectRgbaBuffer(
            srcRgbaBuffer,
            dstRgbaBuffer,
            pixelCount,
            profile.whiteBalance,
            profile.toneLut,
            profile.ccm,
            applyToneCurve,
            strength
        )
    }

    fun aggregateReticleRgba(rgbaBuffer: ByteBuffer, pixelCount: Int): ReticleSample {
        require(rgbaBuffer.isDirect) { "rgbaBuffer must be direct" }
        val res = nativeAggregateReticleRgba(rgbaBuffer, pixelCount)
        return ReticleSample(r = res[0], g = res[1], b = res[2], stdDev = res[3])
    }

    private external fun nativeDetectAndSolve(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        preferredLayoutCode: Int
    ): DetectionAndSolveResult

    private external fun nativeSolveWithManualCorners(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        corners: FloatArray,
        preferredLayoutCode: Int
    ): DetectionAndSolveResult

    private external fun nativeCorrectRgbaBuffer(
        srcRgbaBuffer: ByteBuffer,
        dstRgbaBuffer: ByteBuffer,
        pixelCount: Int,
        whiteBalance: FloatArray,
        toneLut: FloatArray,
        ccm: FloatArray,
        applyToneCurve: Boolean,
        strength: Float
    )

    private external fun nativeAggregateReticleRgba(
        rgbaBuffer: ByteBuffer,
        pixelCount: Int
    ): FloatArray
}
