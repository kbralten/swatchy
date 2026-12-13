package ca.bralten.swatchy.calibration

sealed interface SampleModeState<out F> {
    data object IdleUncalibrated : SampleModeState<Nothing>

    data class LockingHardware(val startedAtMs: Long) : SampleModeState<Nothing>

    data object CapturingSettledFrame : SampleModeState<Nothing>

    data object DetectingAndSolving : SampleModeState<Nothing>

    data class ManualCornerAdjust<F>(
        val settledFrame: F,
        val initialCorners: FloatArray
    ) : SampleModeState<F> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ManualCornerAdjust<*>) return false
            return settledFrame == other.settledFrame && initialCorners.contentEquals(other.initialCorners)
        }

        override fun hashCode(): Int = 31 * (settledFrame?.hashCode() ?: 0) + initialCorners.contentHashCode()
    }

    data class CalibratedActive<F>(
        val profile: CalibrationProfile,
        val corners: FloatArray,
        val layout: CardLayout,
        val settledFrame: F?
    ) : SampleModeState<F> {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CalibratedActive<*>) return false
            return profile == other.profile &&
                corners.contentEquals(other.corners) &&
                layout == other.layout &&
                settledFrame == other.settledFrame
        }

        override fun hashCode(): Int = 31 * profile.hashCode() + corners.contentHashCode()
    }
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
            state = SampleModeState.CalibratedActive(
                profile = profile,
                corners = result.corners.copyOf(),
                layout = result.layout,
                settledFrame = settledFrame
            )
        } else {
            val fallbackCorners = if (result.corners.size == 8) {
                result.corners.copyOf()
            } else {
                floatArrayOf(0.2f, 0.25f, 0.8f, 0.25f, 0.8f, 0.75f, 0.2f, 0.75f)
            }
            state = SampleModeState.ManualCornerAdjust(
                settledFrame = settledFrame,
                initialCorners = fallbackCorners
            )
        }
    }

    fun onOpenManualCornerAdjust(fallbackFrame: F? = null): Boolean {
        return when (val cur = state) {
            is SampleModeState.CalibratedActive -> {
                val frame = cur.settledFrame ?: fallbackFrame ?: return false
                state = SampleModeState.ManualCornerAdjust(
                    settledFrame = frame,
                    initialCorners = cur.corners.copyOf()
                )
                true
            }
            is SampleModeState.IdleUncalibrated -> {
                val frame = fallbackFrame ?: return false
                state = SampleModeState.ManualCornerAdjust(
                    settledFrame = frame,
                    initialCorners = floatArrayOf(0.2f, 0.25f, 0.8f, 0.25f, 0.8f, 0.75f, 0.2f, 0.75f)
                )
                true
            }
            else -> false
        }
    }

    fun onManualSolveComplete(result: DetectionAndSolveResult, settledFrame: F) {
        val profile = result.profile ?: return
        state = SampleModeState.CalibratedActive(
            profile = profile,
            corners = result.corners.copyOf(),
            layout = result.layout,
            settledFrame = settledFrame
        )
    }

    fun onCancelManualAdjust(previousCalibrated: SampleModeState.CalibratedActive<F>?): SampleModeAction {
        return if (previousCalibrated != null) {
            state = previousCalibrated
            SampleModeAction.None
        } else {
            state = SampleModeState.IdleUncalibrated
            SampleModeAction.UnlockHardware
        }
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
