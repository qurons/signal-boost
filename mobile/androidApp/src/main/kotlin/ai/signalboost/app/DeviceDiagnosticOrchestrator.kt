package ai.signalboost.app

import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.app.platform.AndroidNetworkCollector
import ai.signalboost.app.platform.PerformanceProbeRunner
import ai.signalboost.app.platform.ProbeStep
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.diagnostics.DeterministicFallbackExplainer
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.diagnostics.RetestComparisonEngine
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.SessionStatus
import ai.signalboost.history.LocalHistoryRepository
import ai.signalboost.history.StoredSessionRecord
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/**
 * Self-contained offline-first diagnostic orchestrator inside :mobile:androidApp.
 *
 * Integration note for `:mobile:measurement`:
 * Replace or inject [probeRunner] with an adapter wrapping `:mobile:measurement`'s
 * full multi-stream measurement engine once cross-module integration is wired.
 */
class DeviceDiagnosticOrchestrator(
    private val networkCollector: AndroidNetworkCollector,
    private val probeRunner: PerformanceProbeRunner,
    private val historyRepository: LocalHistoryRepository,
    private val ruleEngine: DeterministicRuleEngine = DeterministicRuleEngine()
) {

    val estimatedDataUsageLabel: String
        get() = probeRunner.estimatedDataUsageLabel

    suspend fun runDiagnosis(
        locale: LocaleCode,
        baselineSession: DiagnosticSession? = null,
        actionTaken: ActionCode? = null,
        onStep: (ProbeStep) -> Unit = {}
    ): StoredSessionRecord = withContext(Dispatchers.IO) {
        val sessionId = "sess-${UUID.randomUUID().toString().take(12)}"
        val startedAtIso = Instant.now().toString()

        currentCoroutineContext().ensureActive()
        onStep(ProbeStep.COLLECTING_RADIO)
        val capabilities = networkCollector.collectCapabilities()
        val snapshot = networkCollector.collectSnapshot(sessionId = sessionId, capturedAtIso = startedAtIso)

        val measurements = mutableListOf<PerformanceMeasurement>()
        val skipActiveProbe = snapshot.transport == NetworkTransport.NONE ||
            snapshot.captivePortalDetected == true ||
            snapshot.internetValidated == false

        if (!skipActiveProbe) {
            currentCoroutineContext().ensureActive()
            val perf = probeRunner.measure(sessionId = sessionId, onStep = onStep)
            measurements += perf
        }

        currentCoroutineContext().ensureActive()
        onStep(ProbeStep.EVALUATING_RULES)
        val completedAtIso = Instant.now().toString()
        val report = ruleEngine.evaluate(
            sessionId = sessionId,
            snapshots = listOf(snapshot),
            measurements = measurements,
            evaluatedAtIso = completedAtIso
        )

        val explanation = DeterministicFallbackExplainer.build(
            report = report,
            locale = locale,
            status = AiValidationStatus.FALLBACK_OFFLINE
        )

        val latestPerf = measurements.lastOrNull()
        val sessionStatus = when {
            latestPerf?.status == MeasurementStatus.CANCELLED -> SessionStatus.PARTIAL
            latestPerf?.status == MeasurementStatus.FAILED -> SessionStatus.PARTIAL
            latestPerf?.status == MeasurementStatus.PARTIAL -> SessionStatus.PARTIAL
            else -> SessionStatus.COMPLETED
        }

        val session = DiagnosticSession(
            sessionId = sessionId,
            clientSessionId = sessionId,
            platform = Platform.ANDROID,
            appVersion = BuildConfig.VERSION_NAME,
            osVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceFamily = capabilities.deviceFamily,
            capabilityProfileVersion = capabilities.capabilityProfileVersion,
            transport = snapshot.transport,
            radioTechnology = snapshot.radioTechnology,
            startedAtIso = startedAtIso,
            completedAtIso = completedAtIso,
            status = sessionStatus,
            snapshots = listOf(snapshot),
            measurements = measurements,
            report = report
        )

        val comparison = baselineSession?.let { base ->
            RetestComparisonEngine.compare(
                baseline = base,
                retest = session,
                actionTakenCode = actionTaken,
                comparedAtIso = completedAtIso
            )
        }

        val record = StoredSessionRecord(
            session = session,
            explanation = explanation,
            comparison = comparison
        )

        historyRepository.save(record)
        record
    }
}
