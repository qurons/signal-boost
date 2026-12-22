package ai.signalboost.app

import ai.signalboost.diagnostics.MultiEndpointComparisonEngine
import ai.signalboost.diagnostics.MultiEndpointComparisonResult
import ai.signalboost.history.StoredSessionRecord

/**
 * Pure Kotlin helper that evaluates multi-endpoint consistency for a [StoredSessionRecord]
 * by combining its own measurements with a linked baseline retest session on the same
 * transport when available (EPIC-09 / RSK-004).
 */
object MultiEndpointSessionHelper {

    fun evaluate(
        record: StoredSessionRecord,
        history: List<StoredSessionRecord>
    ): MultiEndpointComparisonResult {
        val combined = mutableListOf<ai.signalboost.contracts.PerformanceMeasurement>()

        val baselineId = record.comparison?.baselineSessionId
        if (!baselineId.isNullOrBlank()) {
            val baselineRecord = history.firstOrNull {
                it.session.sessionId == baselineId &&
                    it.session.transport == record.session.transport
            }
            if (baselineRecord != null) {
                combined += baselineRecord.session.measurements
            }
        }
        combined += record.session.measurements

        return MultiEndpointComparisonEngine.compareMeasurements(
            sessionId = record.session.sessionId,
            measurements = combined
        )
    }
}
