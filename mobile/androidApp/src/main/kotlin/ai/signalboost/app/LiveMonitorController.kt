package ai.signalboost.app

import ai.signalboost.contracts.NetworkSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Snapshot of the user-initiated Foreground Live Monitor session state.
 */
data class LiveMonitorState(
    val isRunning: Boolean = false,
    val sampleCount: Int = 0,
    val latestSnapshot: NetworkSnapshot? = null,
    val elapsedSeconds: Int = 0,
    val remainingSeconds: Int = LiveMonitorController.DEFAULT_MAX_DURATION_SECONDS,
    val maxDurationSeconds: Int = LiveMonitorController.DEFAULT_MAX_DURATION_SECONDS,
    val stoppedByCap: Boolean = false
)

/**
 * Pure Kotlin controller for the user-initiated Foreground Live Monitor
 * (`SignalDoc/05_ANDROID_PLATFORM_SPEC.md` Sec 3.2 & 9, `NFR-BAT-001`).
 *
 * Enforces strict battery & privacy guardrails:
 * - Hard maximum duration cap (default and absolute maximum: 60 seconds).
 * - Minimum sampling interval strictly `>= 2000 ms`.
 * - Explicit foreground-only lifecycle: caller MUST invoke [stop] in `Activity.onStop()`.
 * - Automatic stop when the time cap expires — zero background polling.
 */
class LiveMonitorController(
    private val snapshotProvider: () -> NetworkSnapshot,
    maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
    samplingIntervalMs: Long = MIN_SAMPLING_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    companion object {
        const val DEFAULT_MAX_DURATION_MS: Long = 60_000L
        const val ABSOLUTE_MAX_DURATION_MS: Long = 60_000L
        const val MIN_SAMPLING_INTERVAL_MS: Long = 2_000L
        const val DEFAULT_MAX_DURATION_SECONDS: Int = 60
    }

    val effectiveMaxDurationMs: Long = maxDurationMs.coerceIn(1_000L, ABSOLUTE_MAX_DURATION_MS)
    val effectiveSamplingIntervalMs: Long = samplingIntervalMs.coerceAtLeast(MIN_SAMPLING_INTERVAL_MS)
    val maxDurationSeconds: Int = (effectiveMaxDurationMs / 1_000L).toInt().coerceAtLeast(1)

    private val _state = MutableStateFlow(
        LiveMonitorState(
            isRunning = false,
            sampleCount = 0,
            latestSnapshot = null,
            elapsedSeconds = 0,
            remainingSeconds = maxDurationSeconds,
            maxDurationSeconds = maxDurationSeconds,
            stoppedByCap = false
        )
    )
    val state: StateFlow<LiveMonitorState> = _state.asStateFlow()

    val isRunning: Boolean
        get() = _state.value.isRunning

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeListener: ((LiveMonitorState) -> Unit)? = null

    private val stateLock = Any()

    /**
     * Starts a foreground live monitoring session bound to [scope].
     * If already running, returns the existing active [Job].
     */
    fun start(
        scope: CoroutineScope,
        onStateChanged: (LiveMonitorState) -> Unit = {}
    ): Job {
        synchronized(stateLock) {
            val existing = activeJob
            if (existing != null && existing.isActive) {
                return existing
            }
            activeListener = onStateChanged
            val startedAtMs = clockMs()
            var sampleCount = 0
            var latestSnapshot: NetworkSnapshot? = null

            val initialState = LiveMonitorState(
                isRunning = true,
                sampleCount = 0,
                latestSnapshot = null,
                elapsedSeconds = 0,
                remainingSeconds = maxDurationSeconds,
                maxDurationSeconds = maxDurationSeconds,
                stoppedByCap = false
            )
            emitState(initialState)

            val job = scope.launch {
                try {
                    while (currentCoroutineContext().isActive) {
                        val elapsedMs = (clockMs() - startedAtMs).coerceAtLeast(0L)
                        if (elapsedMs >= effectiveMaxDurationMs) {
                            break
                        }

                        val snapshot = snapshotProvider()
                        sampleCount++
                        latestSnapshot = snapshot

                        val postSampleElapsedMs = (clockMs() - startedAtMs).coerceAtLeast(0L)
                        val remainingMs = (effectiveMaxDurationMs - postSampleElapsedMs).coerceAtLeast(0L)
                        val elapsedSec = (postSampleElapsedMs / 1_000L).toInt().coerceAtMost(maxDurationSeconds)
                        val remainingSec = ((remainingMs + 999L) / 1_000L).toInt().coerceIn(0, maxDurationSeconds)

                        emitState(
                            LiveMonitorState(
                                isRunning = true,
                                sampleCount = sampleCount,
                                latestSnapshot = latestSnapshot,
                                elapsedSeconds = elapsedSec,
                                remainingSeconds = remainingSec,
                                maxDurationSeconds = maxDurationSeconds,
                                stoppedByCap = false
                            )
                        )

                        if (remainingMs <= 0L) {
                            break
                        }

                        val waitMs = minOf(effectiveSamplingIntervalMs, remainingMs)
                        delayFn(waitMs)
                    }

                    if (currentCoroutineContext().isActive) {
                        // Hard time cap reached cleanly
                        emitState(
                            LiveMonitorState(
                                isRunning = false,
                                sampleCount = sampleCount,
                                latestSnapshot = latestSnapshot,
                                elapsedSeconds = maxDurationSeconds,
                                remainingSeconds = 0,
                                maxDurationSeconds = maxDurationSeconds,
                                stoppedByCap = true
                            )
                        )
                    }
                } catch (_: CancellationException) {
                    // Explicit stop() or scope cancellation; stop() already emitted stopped state.
                } finally {
                    synchronized(stateLock) {
                        if (activeJob === coroutineContext[Job]) {
                            activeJob = null
                        }
                    }
                }
            }
            activeJob = job
            return job
        }
    }

    /**
     * Immediately stops live monitoring (e.g. user pressed Stop or `Activity.onStop()`).
     */
    fun stop() {
        val listener: ((LiveMonitorState) -> Unit)?
        val stoppedState: LiveMonitorState
        synchronized(stateLock) {
            val job = activeJob
            activeJob = null
            job?.cancel()
            listener = activeListener
            val current = _state.value
            stoppedState = if (current.isRunning) {
                current.copy(isRunning = false, stoppedByCap = false)
            } else {
                current
            }
            _state.value = stoppedState
        }
        listener?.invoke(stoppedState)
    }

    private fun emitState(newState: LiveMonitorState) {
        _state.value = newState
        activeListener?.invoke(newState)
    }
}
