package ca.bralten.swatchy.calibration

sealed interface SampleModeState<out F> {
    data object IdleUncalibrated : SampleModeState<Nothing>

    data class LockingHardware(val startedAtMs: Long) : SampleModeState<Nothing>

    data object CapturingSettledFrame : SampleModeState<Nothing>

    data object DetectingAndSolving : SampleModeState<Nothing>

    data class SampleReview<F>(
        val settledFrame: F,
        val corners: FloatArray,
        val resetCorners: FloatArray,
        val autoDetected: Boolean,
        val solvedProfile: CalibrationProfile?,
        val solvedLayout: CardLayout,
        val isSolving: Boolean = false
    ) : SampleModeState<F> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SampleReview<*>) return false
            return settledFrame == other.settledFrame &&
                corners.contentEquals(other.corners) &&
                resetCorners.contentEquals(other.resetCorners) &&
                autoDetected == other.autoDetected &&
                solvedProfile == other.solvedProfile &&
                solvedLayout == other.solvedLayout &&
                isSolving == other.isSolving
        }

        override fun hashCode(): Int {
            var result = settledFrame?.hashCode() ?: 0
            result = 31 * result + corners.contentHashCode()
            result = 31 * result + resetCorners.contentHashCode()
            result = 31 * result + autoDetected.hashCode()
            result = 31 * result + (solvedProfile?.hashCode() ?: 0)
            result = 31 * result + solvedLayout.hashCode()
            result = 31 * result + isSolving.hashCode()
            return result
        }
    }

    data class CalibratedActive(
        val profile: CalibrationProfile,
        val layout: CardLayout
    ) : SampleModeState<Nothing>
}

sealed interface SampleModeAction {
    data object None : SampleModeAction
    data object AssertHardwareLock : SampleModeAction
    data object GrabSettledFrame : SampleModeAction
    data object UnlockHardware : SampleModeAction
}

/**
 * Deterministic lock-first shoot-and-hold state machine for Sample Mode (srs_plan.md §4.1).
 */
class SampleModeStateMachine<F : Any>(
    private val lockTimeoutMs: Long = 1500L
) {
    var state: SampleModeState<F> = SampleModeState.IdleUncalibrated
        private set

    fun onStartSampleCard(nowMs: Long, isDebugPhotoMode: Boolean): SampleModeAction {
        return if (isDebugPhotoMode) {
            state = SampleModeState.CapturingSettledFrame
            SampleModeAction.GrabSettledFrame
        } else {
            state = SampleModeState.LockingHardware(startedAtMs = nowMs)
            SampleModeAction.AssertHardwareLock
        }
    }

    fun onHardwareStatusTick(aeLocked: Boolean, awbLocked: Boolean, nowMs: Long): SampleModeAction {
        val cur = state
        if (cur !is SampleModeState.LockingHardware) return SampleModeAction.None

        val settled = aeLocked && awbLocked
        val timedOut = (nowMs - cur.startedAtMs) >= lockTimeoutMs
        if (settled || timedOut) {
            state = SampleModeState.CapturingSettledFrame
            return SampleModeAction.GrabSettledFrame
        }
        return SampleModeAction.None
    }

    fun onSettledFrameCaptured(): SampleModeAction {
        if (state !is SampleModeState.CapturingSettledFrame) return SampleModeAction.None
        state = SampleModeState.DetectingAndSolving
        return SampleModeAction.None
    }

    fun onDetectionComplete(result: DetectionAndSolveResult, settledFrame: F) {
        if (state !is SampleModeState.DetectingAndSolving) return
        val profile = result.profile
        if (result.detected && profile != null) {
            val detected = result.corners.copyOf()
            state = SampleModeState.SampleReview(
                settledFrame = settledFrame,
                corners = detected,
                resetCorners = detected.copyOf(),
                autoDetected = true,
                solvedProfile = profile,
                solvedLayout = result.layout,
                isSolving = false
            )
        } else {
            val defaultCorners = floatArrayOf(0.2f, 0.25f, 0.8f, 0.25f, 0.8f, 0.75f, 0.2f, 0.75f)
            state = SampleModeState.SampleReview(
                settledFrame = settledFrame,
                corners = defaultCorners,
                resetCorners = defaultCorners.copyOf(),
                autoDetected = false,
                solvedProfile = null,
                solvedLayout = CardLayout.AUTO,
                isSolving = false
            )
        }
    }

    fun onReviewSolvingStarted(corners: FloatArray) {
        val cur = state as? SampleModeState.SampleReview<F> ?: return
        state = cur.copy(
            corners = corners.copyOf(),
            isSolving = true
        )
    }

    fun onReviewSolveComplete(result: DetectionAndSolveResult, corners: FloatArray) {
        val cur = state as? SampleModeState.SampleReview<F> ?: return
        state = cur.copy(
            corners = corners.copyOf(),
            solvedProfile = result.profile,
            solvedLayout = result.layout,
            isSolving = false
        )
    }

    fun onAcceptSample(): Boolean {
        val cur = state as? SampleModeState.SampleReview<F> ?: return false
        val profile = cur.solvedProfile ?: return false
        state = SampleModeState.CalibratedActive(
            profile = profile,
            layout = cur.solvedLayout
        )
        return true
    }

    fun onAcceptSolvedManual(result: DetectionAndSolveResult): Boolean {
        val cur = state as? SampleModeState.SampleReview<F> ?: return false
        val profile = result.profile
        if (profile == null) {
            state = cur.copy(isSolving = false)
            return false
        }
        state = SampleModeState.CalibratedActive(
            profile = profile,
            layout = result.layout
        )
        return true
    }

    fun onRetakeSample(): SampleModeAction {
        state = SampleModeState.IdleUncalibrated
        return SampleModeAction.UnlockHardware
    }

    fun onReSampleCard(): SampleModeAction {
        state = SampleModeState.IdleUncalibrated
        return SampleModeAction.UnlockHardware
    }

    fun reset(): SampleModeAction {
        state = SampleModeState.IdleUncalibrated
        return SampleModeAction.UnlockHardware
    }
}
