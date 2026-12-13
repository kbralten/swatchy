package ca.bralten.swatchy

import ca.bralten.swatchy.calibration.CalibrationProfile
import ca.bralten.swatchy.calibration.CardLayout
import ca.bralten.swatchy.calibration.DetectionAndSolveResult
import ca.bralten.swatchy.calibration.SampleModeAction
import ca.bralten.swatchy.calibration.SampleModeState
import ca.bralten.swatchy.calibration.SampleModeStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SampleModeStateMachineTest {

    private fun successResult(layout: CardLayout = CardLayout.FLIPPED_1_3): DetectionAndSolveResult {
        return DetectionAndSolveResult(
            detected = true,
            confidence = 0.91f,
            layoutCode = layout.code,
            corners = floatArrayOf(0.1f, 0.1f, 0.9f, 0.1f, 0.9f, 0.9f, 0.1f, 0.9f),
            sampledSrgb = FloatArray(72),
            profile = CalibrationProfile.IDENTITY.copy(meanDeltaEAfter = 1.4f)
        )
    }

    @Test
    fun autoDetectTransitionsToSampleReviewThenAcceptActivatesAndResampleUnlocks() {
        val sm = SampleModeStateMachine<String>(lockTimeoutMs = 1500L)
        assertEquals(SampleModeState.IdleUncalibrated, sm.state)

        val act1 = sm.onStartSampleCard(nowMs = 1000L, isDebugPhotoMode = false)
        assertEquals(SampleModeAction.AssertHardwareLock, act1)
        assertTrue(sm.state is SampleModeState.LockingHardware)

        // Not yet locked and before timeout
        assertEquals(SampleModeAction.None, sm.onHardwareStatusTick(aeLocked = true, awbLocked = false, nowMs = 1500L))
        assertTrue(sm.state is SampleModeState.LockingHardware)

        // Settled lock
        assertEquals(SampleModeAction.GrabSettledFrame, sm.onHardwareStatusTick(aeLocked = true, awbLocked = true, nowMs = 1700L))
        assertEquals(SampleModeState.CapturingSettledFrame, sm.state)

        sm.onSettledFrameCaptured()
        assertEquals(SampleModeState.DetectingAndSolving, sm.state)

        sm.onDetectionComplete(successResult(), "frame1")
        val review = sm.state as? SampleModeState.SampleReview<String>
        assertNotNull(review)
        assertTrue(review!!.autoDetected)
        assertNotNull(review.solvedProfile)

        assertTrue(sm.onAcceptSample())
        assertTrue(sm.state is SampleModeState.CalibratedActive)

        val actUnlock = sm.onReSampleCard()
        assertEquals(SampleModeAction.UnlockHardware, actUnlock)
        assertEquals(SampleModeState.IdleUncalibrated, sm.state)
    }

    @Test
    fun retakeFromSampleReviewUnlocksAndReturnsToIdle() {
        val sm = SampleModeStateMachine<String>(lockTimeoutMs = 1500L)
        sm.onStartSampleCard(nowMs = 1000L, isDebugPhotoMode = true)
        assertEquals(SampleModeState.CapturingSettledFrame, sm.state)
        sm.onSettledFrameCaptured()
        sm.onDetectionComplete(successResult(), "frame1")
        assertTrue(sm.state is SampleModeState.SampleReview)

        val action = sm.onRetakeSample()
        assertEquals(SampleModeAction.UnlockHardware, action)
        assertEquals(SampleModeState.IdleUncalibrated, sm.state)
    }

    @Test
    fun failedAutoDetectOpensSampleReviewWithNullProfileAndManualSolveApplies() {
        val sm = SampleModeStateMachine<String>(lockTimeoutMs = 1500L)
        sm.onStartSampleCard(nowMs = 1000L, isDebugPhotoMode = false)

        // Timeout at 2500ms even if AWB never reported LOCKED
        val act = sm.onHardwareStatusTick(aeLocked = false, awbLocked = false, nowMs = 2500L)
        assertEquals(SampleModeAction.GrabSettledFrame, act)
        sm.onSettledFrameCaptured()

        val failResult = DetectionAndSolveResult(
            detected = false,
            confidence = 0.2f,
            layoutCode = CardLayout.AUTO.code,
            corners = floatArrayOf(0.2f, 0.25f, 0.8f, 0.25f, 0.8f, 0.75f, 0.2f, 0.75f),
            sampledSrgb = FloatArray(72),
            profile = null
        )
        sm.onDetectionComplete(failResult, "frame2")
        val review = sm.state as? SampleModeState.SampleReview<String>
        assertNotNull(review)
        assertFalse(review!!.autoDetected)
        assertNull(review.solvedProfile)
        assertFalse(sm.onAcceptSample())

        val newCorners = floatArrayOf(0.15f, 0.2f, 0.85f, 0.2f, 0.85f, 0.8f, 0.15f, 0.8f)
        sm.onReviewSolvingStarted(newCorners)
        assertTrue((sm.state as SampleModeState.SampleReview<*>).isSolving)

        sm.onReviewSolveComplete(successResult(), newCorners)
        val solvedReview = sm.state as SampleModeState.SampleReview<*>
        assertFalse(solvedReview.isSolving)
        assertNotNull(solvedReview.solvedProfile)

        assertTrue(sm.onAcceptSample())
        assertTrue(sm.state is SampleModeState.CalibratedActive)
    }
}
