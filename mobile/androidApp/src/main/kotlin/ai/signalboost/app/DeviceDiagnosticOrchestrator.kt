package ai.signalboost.app

import ai.signalboost.ai.AiExplanation
import ai.signalboost.ai.AiExplanationValidator
import ai.signalboost.ai.AiValidationResult
import ai.signalboost.ai.AiValidationStatus
import ai.signalboost.app.platform.AndroidNetworkCollector
import ai.signalboost.app.platform.PerformanceProbeRunner
import ai.signalboost.app.platform.ProbeStep
import ai.signalboost.consent.ConsentPurpose
import ai.signalboost.consent.ConsentStateMachine
import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.LocaleCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.Platform
import ai.signalboost.diagnostics.DeterministicFallbackExplainer
import ai.signalboost.diagnostics.DeterministicRuleEngine
import ai.signalboost.diagnostics.RetestComparisonEngine
import ai.signalboost.domain.AppResult
import ai.signalboost.domain.DiagnosticReport
import ai.signalboost.domain.DiagnosticSession
import ai.signalboost.domain.SessionStatus
import ai.signalboost.history.LocalHistoryRepository
import ai.signalboost.history.StoredSessionRecord
import ai.signalboost.networking.SecureTokenStore
import ai.signalboost.networking.SignalBoostApiClient
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/**
 * Offline-first diagnostic orchestrator inside :mobile:androidApp.
 *
 * - Runs deterministic radio/connectivity collection and `:mobile:measurement` active probes
 *   (including secondary endpoint selection for `RETEST_SECOND_ENDPOINT`).
 * - Always executes deterministic rules locally (`DeterministicRuleEngine`).
 * - Optionally requests a redacted cloud AI explanation via [SignalBoostApiClient] ONLY when
 *   [ConsentPurpose.AI_EXTERNAL_EXPLANATION] is explicitly granted, cloud AI is enabled, and a
 *   backend base URL is configured, validating output locally and seamlessly falling back to
 *   [DeterministicFallbackExplainer] on any error or offline condition (`NFR-REL-001`).
 */
class DeviceDiagnosticOrchestrator(
    private val networkCollector: AndroidNetworkCollector,
    private val probeRunner: PerformanceProbeRunner,
    private val historyRepository: LocalHistoryRepository,
    private val ruleEngine: DeterministicRuleEngine = DeterministicRuleEngine(),
    private val consentStateMachine: ConsentStateMachine? = null,
    private val tokenStore: SecureTokenStore? = null,
    private val backendBaseUrlProvider: () -> String? = { null },
    private val cloudAiEnabledProvider: () -> Boolean = { false }
) {

    val estimatedDataUsageLabel: String
        get() = probeRunner.estimatedDataUsageLabel

    val estimatedDataUsageRangeMb: ClosedFloatingPointRange<Double>
        get() = probeRunner.estimatedDataUsageRangeMb

    suspend fun runDiagnosis(
        locale: LocaleCode,
        uiMode: UiMode = UiMode.SIMPLE,
        baselineSession: DiagnosticSession? = null,
        actionTaken: ActionCode? = null,
        excludeEndpointId: String? = null,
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
            val perf = probeRunner.measure(
                sessionId = sessionId,
                excludeEndpointId = excludeEndpointId,
                onStep = onStep
            )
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

        val explanation = resolveExplanation(
            session = session,
            report = report,
            locale = locale,
            uiMode = uiMode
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

    private suspend fun resolveExplanation(
        session: DiagnosticSession,
        report: DiagnosticReport,
        locale: LocaleCode,
        uiMode: UiMode
    ): AiExplanation {
        val consent = consentStateMachine
        val baseUrl = backendBaseUrlProvider()?.trim().orEmpty()
        val shouldUseCloudAi = cloudAiEnabledProvider() &&
            consent != null &&
            consent.isGranted(ConsentPurpose.AI_EXTERNAL_EXPLANATION) &&
            (baseUrl.startsWith("http://", ignoreCase = true) ||
                baseUrl.startsWith("https://", ignoreCase = true))

        if (!shouldUseCloudAi) {
            return DeterministicFallbackExplainer.build(
                report = report,
                locale = locale,
                status = AiValidationStatus.FALLBACK_OFFLINE
            )
        }

        val result = try {
            val apiClient = SignalBoostApiClient(
                baseUrl = baseUrl,
                consentState = consent,
                tokenStore = tokenStore
            )
            apiClient.requestCloudExplanation(
                session = session,
                locale = locale,
                mode = uiMode.name
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return DeterministicFallbackExplainer.build(
                report = report,
                locale = locale,
                status = AiValidationStatus.FALLBACK_PROVIDER_ERROR
            )
        }

        return when (result) {
            is AppResult.Ok -> {
                when (val validation = AiExplanationValidator.validate(result.value, report)) {
                    is AiValidationResult.Valid -> result.value
                    is AiValidationResult.Invalid -> DeterministicFallbackExplainer.build(
                        report = report,
                        locale = locale,
                        status = validation.status
                    )
                }
            }
            is AppResult.Err -> DeterministicFallbackExplainer.build(
                report = report,
                locale = locale,
                status = AiValidationStatus.FALLBACK_PROVIDER_ERROR
            )
        }
    }
}
