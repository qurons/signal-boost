package ai.signalboost.app

import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveMonitorControllerTest {

    private fun fakeSnapshot(seq: Int) = NetworkSnapshot(
        snapshotId = "snap-$seq",
        sessionId = "live-session",
        platform = Platform.ANDROID,
        capturedAtIso = "2026-12-22T10:00:00Z",
        transport = NetworkTransport.CELLULAR,
        capabilityProfileVersion = "android-v1",
        metrics = emptyList()
    )

    @Test
    fun `NFR-BAT-001 clamps max duration to 60s and sampling interval to at least 2000ms`() {
        val controller = LiveMonitorController(
            snapshotProvider = { fakeSnapshot(1) },
            maxDurationMs = 300_000L, // attempts 5 min -> must clamp to 60s
            samplingIntervalMs = 250L // attempts 250ms -> must clamp to 2000ms
        )

        assertEquals(LiveMonitorController.ABSOLUTE_MAX_DURATION_MS, controller.effectiveMaxDurationMs)
        assertEquals(LiveMonitorController.MIN_SAMPLING_INTERVAL_MS, controller.effectiveSamplingIntervalMs)
        assertEquals(60, controller.maxDurationSeconds)
    }

    @Test
    fun `NFR-BAT-001 auto-stops cleanly when time cap expires with zero background polling`() = runBlocking {
        var nowMs = 0L
        var count = 0
        val observedDelays = mutableListOf<Long>()

        val controller = LiveMonitorController(
            snapshotProvider = { fakeSnapshot(++count) },
            maxDurationMs = 6_000L,
            samplingIntervalMs = 2_000L,
            clockMs = { nowMs },
            delayFn = { waitMs ->
                observedDelays += waitMs
                nowMs += waitMs
            }
        )

        val job = controller.start(this)
        job.join()

        val finalState = controller.state.value
        assertFalse(finalState.isRunning)
        assertTrue(finalState.stoppedByCap)
        assertEquals(0, finalState.remainingSeconds)
        assertEquals(3, finalState.sampleCount)
        assertTrue(observedDelays.all { it >= 2_000L })
    }

    @Test
    fun `NFR-BAT-001 explicit stop cancels immediately and marks stoppedByCap false`() = runBlocking {
        var nowMs = 0L
        var count = 0
        lateinit var controller: LiveMonitorController

        controller = LiveMonitorController(
            snapshotProvider = { fakeSnapshot(++count) },
            maxDurationMs = 60_000L,
            samplingIntervalMs = 2_000L,
            clockMs = { nowMs },
            delayFn = { waitMs ->
                nowMs += waitMs
                if (count >= 2) {
                    controller.stop()
                }
            }
        )

        val job = controller.start(this)
        job.join()

        val finalState = controller.state.value
        assertFalse(finalState.isRunning)
        assertFalse(finalState.stoppedByCap)
        assertEquals(2, finalState.sampleCount)
    }
}
