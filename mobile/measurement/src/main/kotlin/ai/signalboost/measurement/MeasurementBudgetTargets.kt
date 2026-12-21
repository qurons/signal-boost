package ai.signalboost.measurement

/**
 * Engineering budget targets for Phase 0 (`SBA-0006`) from
 * `docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` Sec 10.1.
 *
 * These constants drive software enforcement (hard byte cap, profile configs) and offline
 * compliance checks. Physical battery/thermal validation remains device-gated.
 */
object MeasurementBudgetTargets {
    const val BYTES_PER_MEGABYTE: Long = 1_000_000L

    /** Quick Health Check (radio + DNS + RTT/jitter, no throughput). */
    const val QUICK_HEALTH_MAX_BYTES: Long = 250_000L // 0.25 MB
    const val QUICK_HEALTH_MAX_DURATION_MS: Long = 5_000L

    /** Standard Full Diagnosis typical / hard caps. */
    const val STANDARD_TYPICAL_MAX_BYTES: Long = 15L * BYTES_PER_MEGABYTE
    const val STANDARD_HARD_BYTE_CAP: Long = 40L * BYTES_PER_MEGABYTE
    const val STANDARD_MAX_DURATION_MS: Long = 20_000L

    /** Active battery impact target across 5 consecutive full diagnostics. */
    const val ACTIVE_BATTERY_DELTA_PERCENT_MAX: Double = 1.0

    /** Idle / background app-attributed drain (`NFR-BAT-001`). */
    const val IDLE_BACKGROUND_DRAIN_PERCENT_MAX: Double = 0.0

    /** UI progress update throttle during active transfer (`NFR-PERF-001`). */
    const val UI_PROGRESS_MAX_HZ: Int = 4

    /** Cancellation-to-idle target (`FR-PERF-008`, `NFR-PERF-002`). */
    const val CANCEL_TO_IDLE_MAX_MS: Long = 500L
}
