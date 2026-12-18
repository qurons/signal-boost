package ai.signalboost.diagnostics

import ai.signalboost.contracts.ActionCode
import ai.signalboost.contracts.AvailabilityStatus
import ai.signalboost.contracts.ConfidenceBand
import ai.signalboost.contracts.HypothesisCode
import ai.signalboost.contracts.MeasurementStatus
import ai.signalboost.contracts.MetricValue
import ai.signalboost.contracts.NetworkSnapshot
import ai.signalboost.contracts.NetworkTransport
import ai.signalboost.contracts.OverallStatus
import ai.signalboost.contracts.PerformanceMeasurement
import ai.signalboost.contracts.QualityFlag
import ai.signalboost.contracts.Severity
import ai.signalboost.domain.ComponentScores
import ai.signalboost.domain.DiagnosticFinding
import ai.signalboost.domain.DiagnosticReport
import java.time.Instant

/**
 * Deterministic Diagnostic Rule Engine (`rules-1.0.0`, `score-1.0.0`).
 * Sources:
 *  - docs/contracts/RULES_CATALOG_V1.md
 *  - SignalDoc/04_NETWORK_DOMAIN_SPEC.md
 *  - SignalDoc/10_AI_DIAGNOSTICS_SPEC.md
 *
 * Invariants:
 *  - Pure & deterministic: same inputs + rulesetVersion => identical findings (FR-DIAG-001).
 *  - Every finding cites explicit evidenceRefs (FR-DIAG-002).
 *  - Never substitutes UNAVAILABLE/missing values with 0.
 *  - Explicitly emits INSUFFICIENT_EVIDENCE when inputs cannot support a claim (FR-DIAG-003).
 *  - Explicitly lists unknowns on every report (FR-DIAG-007).
 */
class DeterministicRuleEngine {

    companion object {
        const val RULESET_VERSION = "rules-1.0.0"
        const val SCORING_VERSION = "score-1.0.0"
        const val DIAGNOSIS_VERSION = "diag-1.0.0"
        const val RULE_COUNT = 14
    }

    fun evaluate(
        sessionId: String,
        snapshots: List<NetworkSnapshot>,
        measurements: List<PerformanceMeasurement>,
        evaluatedAtIso: String = Instant.now().toString()
    ): DiagnosticReport {
        val findings = mutableListOf<DiagnosticFinding>()
        val unknowns = mutableListOf<String>()

        val latestSnapshot = snapshots.lastOrNull()
        val metrics = snapshots.flatMap { it.metrics }
        val latestMeasurement = measurements.lastOrNull()

        var findingCounter = 0
        fun nextFindingId(ruleId: String): String = "${sessionId}-${ruleId}-${++findingCounter}"

        // 1. Access network / Captive portal checks (R-ACC-002, R-ACC-001)
        if (latestSnapshot?.captivePortalDetected == true) {
            val refs = metrics.filter { it.code == "CAPTIVE_PORTAL" }.map { it.metricId }
                .ifEmpty { listOf(latestSnapshot.snapshotId) }
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-ACC-002"),
                ruleId = "R-ACC-002",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.ACCESS_NETWORK_UNAVAILABLE,
                severity = Severity.HIGH,
                confidence = ConfidenceBand.HIGH,
                evidenceRefs = refs,
                limitations = listOf("Captive portal detection reflects OS probe state at capture time."),
                allowedActionCodes = listOf(
                    ActionCode.COMPLETE_CAPTIVE_PORTAL_LOGIN,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
        } else if (latestSnapshot != null &&
            (latestSnapshot.transport == NetworkTransport.NONE || latestSnapshot.internetValidated == false)
        ) {
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-ACC-001"),
                ruleId = "R-ACC-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.ACCESS_NETWORK_UNAVAILABLE,
                severity = Severity.HIGH,
                confidence = ConfidenceBand.HIGH,
                evidenceRefs = listOf(latestSnapshot.snapshotId),
                limitations = listOf("No validated internet path was reported by the OS."),
                allowedActionCodes = listOf(
                    ActionCode.CHECK_AIRPLANE_AND_SIM,
                    ActionCode.TOGGLE_MOBILE_DATA,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
        }

        // 2. Device / OS radio capability check (R-CAP-001 — Pattern E)
        val radioMetricCodes = setOf(
            "LTE_RSRP", "LTE_RSRQ", "LTE_RSSI", "LTE_RSSNR",
            "NR_SS_RSRP", "NR_SS_RSRQ", "NR_SS_SINR", "WIFI_RSSI"
        )
        val radioMetrics = metrics.filter { it.code in radioMetricCodes }
        val restrictedRadioMetrics = radioMetrics.filter {
            it.availability in setOf(
                AvailabilityStatus.PERMISSION_REQUIRED,
                AvailabilityStatus.OS_RESTRICTED,
                AvailabilityStatus.DEVICE_UNSUPPORTED
            )
        }
        val freshRadioMetrics = radioMetrics.filter { it.isFreshValidNumeric() }
        val hasStaleRadio = radioMetrics.any { it.quality.contains(QualityFlag.STALE_RADIO) }

        if (radioMetrics.isNotEmpty() && freshRadioMetrics.isEmpty() && restrictedRadioMetrics.isNotEmpty()) {
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-CAP-001"),
                ruleId = "R-CAP-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.DEVICE_OR_OS_LIMITATION,
                severity = Severity.INFO,
                confidence = ConfidenceBand.HIGH,
                evidenceRefs = restrictedRadioMetrics.map { it.metricId },
                limitations = listOf("Radio metrics were unavailable due to OS restrictions or ungranted permissions."),
                allowedActionCodes = listOf(
                    ActionCode.REVIEW_OPTIONAL_PERMISSIONS,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
            unknowns += "Radio layer signal power and quality could not be read on this device or permission state."
        }

        // 3. Cellular Radio Power (R-RAD-001) & Radio Quality (R-RAD-002)
        val rsrpMetric = freshRadioMetrics.firstOrNull { it.code == "LTE_RSRP" || it.code == "NR_SS_RSRP" }
        val rsrqMetric = freshRadioMetrics.firstOrNull { it.code == "LTE_RSRQ" || it.code == "NR_SS_RSRQ" }
        val sinrMetric = freshRadioMetrics.firstOrNull { it.code == "LTE_RSSNR" || it.code == "NR_SS_SINR" }

        if (latestSnapshot?.transport == NetworkTransport.CELLULAR) {
            rsrpMetric?.let { m ->
                val v = m.numericValue!!
                if (v <= -110.0) {
                    findings += DiagnosticFinding(
                        findingId = nextFindingId("R-RAD-001"),
                        ruleId = "R-RAD-001",
                        ruleVersion = RULESET_VERSION,
                        category = HypothesisCode.RADIO_POWER_LIMITATION,
                        severity = if (v <= -115.0) Severity.HIGH else Severity.MEDIUM,
                        confidence = ConfidenceBand.MEDIUM,
                        evidenceRefs = listOf(m.metricId),
                        limitations = listOf("Received power does not directly measure cell load or backhaul capacity."),
                        allowedActionCodes = listOf(
                            ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS,
                            ActionCode.SWITCH_TO_WIFI_IF_AVAILABLE,
                            ActionCode.RETEST_SAME_NETWORK
                        )
                    )
                }
            }

            val poorQualityMetrics = buildList {
                if (rsrqMetric != null && rsrqMetric.numericValue!! <= -15.0) add(rsrqMetric)
                if (sinrMetric != null && sinrMetric.numericValue!! <= 0.0) add(sinrMetric)
            }
            if (poorQualityMetrics.isNotEmpty()) {
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-RAD-002"),
                    ruleId = "R-RAD-002",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.RADIO_QUALITY_LIMITATION,
                    severity = Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = poorQualityMetrics.map { it.metricId },
                    limitations = listOf("Radio quality reflects interference and cell load at the moment of sampling."),
                    allowedActionCodes = listOf(
                        ActionCode.MOVE_NEAR_WINDOW_OR_OUTDOORS,
                        ActionCode.RETEST_SAME_NETWORK
                    )
                )
            }
        }

        // 4. Wi-Fi Link Limitation (R-WIFI-001)
        val wifiRssi = freshRadioMetrics.firstOrNull { it.code == "WIFI_RSSI" }
        val wifiRssiVal = wifiRssi?.numericValue
        if (latestSnapshot?.transport == NetworkTransport.WIFI && wifiRssi != null && wifiRssiVal != null && wifiRssiVal <= -75.0) {
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-WIFI-001"),
                ruleId = "R-WIFI-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.WIFI_LINK_LIMITATION,
                severity = if (wifiRssiVal <= -82.0) Severity.HIGH else Severity.MEDIUM,
                confidence = ConfidenceBand.MEDIUM,
                evidenceRefs = listOf(wifiRssi.metricId),
                limitations = listOf("Wi-Fi RSSI measures local access link only, not upstream ISP capacity."),
                allowedActionCodes = listOf(
                    ActionCode.MOVE_CLOSER_TO_ROUTER,
                    ActionCode.TRY_5GHZ_OR_24GHZ_BAND,
                    ActionCode.COMPARE_WITH_CELLULAR,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
        }

        // 5. Performance measurements (R-END-001, R-DNS-001, R-LAT-001, R-JIT-001, R-LOSS-001, R-THR-001)
        val hasTransportChanged = latestMeasurement?.qualityFlags?.contains(QualityFlag.TRANSPORT_CHANGED) == true
        val hasEndpointUnhealthy = latestMeasurement?.qualityFlags?.contains(QualityFlag.ENDPOINT_UNHEALTHY) == true
        val isUsablePerf = latestMeasurement != null &&
            latestMeasurement.status !in setOf(MeasurementStatus.CANCELLED, MeasurementStatus.FAILED) &&
            !hasTransportChanged &&
            !hasEndpointUnhealthy

        if (hasEndpointUnhealthy && latestMeasurement != null) {
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-END-001"),
                ruleId = "R-END-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.ENDPOINT_LIMITATION_POSSIBLE,
                severity = Severity.MEDIUM,
                confidence = ConfidenceBand.LOW,
                evidenceRefs = listOf(latestMeasurement.measurementId),
                limitations = listOf("A degraded test server does not prove general internet outage."),
                allowedActionCodes = listOf(
                    ActionCode.RETEST_SECOND_ENDPOINT,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
        }

        var lowThroughputDetected = false
        if (isUsablePerf && latestMeasurement != null) {
            val mid = latestMeasurement.measurementId

            // R-DNS-001
            val dnsMs = latestMeasurement.dnsDurationMs
            if (dnsMs != null && dnsMs >= 250.0) {
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-DNS-001"),
                    ruleId = "R-DNS-001",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.DNS_RESOLUTION_DELAY,
                    severity = if (dnsMs >= 500.0) Severity.HIGH else Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = listOf(mid),
                    limitations = listOf("DNS timing depends on resolver path and cache warmth."),
                    allowedActionCodes = listOf(
                        ActionCode.CHECK_PRIVATE_DNS_OR_VPN,
                        ActionCode.RETEST_SAME_NETWORK,
                        ActionCode.COMPARE_WITH_CELLULAR
                    )
                )
            }

            // R-LAT-001
            val rttMs = latestMeasurement.latencyMs
            if (rttMs != null && rttMs >= 150.0) {
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-LAT-001"),
                    ruleId = "R-LAT-001",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.HIGH_RTT,
                    severity = if (rttMs >= 300.0) Severity.HIGH else Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = listOf(mid),
                    limitations = listOf("Measured RTT includes access link, routing path, and remote endpoint."),
                    alternativeHypotheses = listOf("The selected test server region or routing path may contribute to latency."),
                    allowedActionCodes = listOf(
                        ActionCode.RETEST_SECOND_ENDPOINT,
                        ActionCode.CHECK_PRIVATE_DNS_OR_VPN,
                        ActionCode.RETEST_SAME_NETWORK
                    )
                )
            }

            // R-JIT-001
            val jitterMs = latestMeasurement.jitterMs
            if (jitterMs != null && jitterMs >= 30.0) {
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-JIT-001"),
                    ruleId = "R-JIT-001",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.HIGH_JITTER,
                    severity = Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = listOf(mid),
                    limitations = listOf("Jitter reflects consecutive RTT variation (${latestMeasurement.jitterMethod ?: "documented method"})."),
                    allowedActionCodes = listOf(
                        ActionCode.RETEST_SECOND_ENDPOINT,
                        ActionCode.MOVE_CLOSER_TO_ROUTER,
                        ActionCode.RETEST_SAME_NETWORK
                    )
                )
            }

            // R-LOSS-001
            val loss = latestMeasurement.packetLossRatio
            if (loss != null && loss >= 0.02) {
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-LOSS-001"),
                    ruleId = "R-LOSS-001",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.OBSERVED_PACKET_LOSS,
                    severity = if (loss > 0.05) Severity.HIGH else Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = listOf(mid),
                    limitations = listOf("Packet loss reflects ${latestMeasurement.packetLossMethod ?: "documented probe"} only and cannot be generalized from one test."),
                    allowedActionCodes = listOf(
                        ActionCode.RETEST_SECOND_ENDPOINT,
                        ActionCode.COMPARE_WITH_CELLULAR,
                        ActionCode.RETEST_SAME_NETWORK
                    )
                )
            }

            // R-THR-001
            val dl = latestMeasurement.downloadBps
            val ul = latestMeasurement.uploadBps
            if ((dl != null && dl < 5_000_000L) || (ul != null && ul < 1_000_000L)) {
                lowThroughputDetected = true
                findings += DiagnosticFinding(
                    findingId = nextFindingId("R-THR-001"),
                    ruleId = "R-THR-001",
                    ruleVersion = RULESET_VERSION,
                    category = HypothesisCode.LOW_THROUGHPUT,
                    severity = if ((dl != null && dl < 2_000_000L) || (ul != null && ul < 500_000L)) Severity.HIGH else Severity.MEDIUM,
                    confidence = ConfidenceBand.MEDIUM,
                    evidenceRefs = listOf(mid),
                    limitations = listOf("Application goodput reflects device, access network, path, and test server together."),
                    allowedActionCodes = listOf(
                        ActionCode.RETEST_SECOND_ENDPOINT,
                        ActionCode.RETEST_SAME_NETWORK,
                        ActionCode.COMPARE_WITH_CELLULAR
                    )
                )
            }
        }

        // 6. Pattern B — Strong Radio + Low Throughput (R-PATH-001 — conflicting evidence)
        val strongCellularRadio = latestSnapshot?.transport == NetworkTransport.CELLULAR &&
            rsrpMetric != null && rsrpMetric.numericValue!! >= -95.0 &&
            (rsrqMetric == null || rsrqMetric.numericValue!! >= -10.0)
        val strongWifiRadio = latestSnapshot?.transport == NetworkTransport.WIFI &&
            wifiRssi != null && wifiRssi.numericValue!! >= -60.0

        var conflictingEvidence = false
        if (lowThroughputDetected && (strongCellularRadio || strongWifiRadio) && latestMeasurement != null) {
            conflictingEvidence = true
            val radioRefs = listOfNotNull(rsrpMetric?.metricId, rsrqMetric?.metricId, wifiRssi?.metricId)
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-PATH-001"),
                ruleId = "R-PATH-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.TRANSPORT_PATH_LIMITATION_POSSIBLE,
                severity = Severity.MEDIUM,
                confidence = ConfidenceBand.LOW,
                evidenceRefs = radioRefs + latestMeasurement.measurementId,
                limitations = listOf("Strong local signal does not explain low throughput; exact upstream element cannot be isolated from handset alone."),
                alternativeHypotheses = listOf(
                    "Upstream backhaul, peering path, test endpoint capacity, or network load may be limiting speed.",
                    "Device background traffic, VPN, or subscription plan limits may affect throughput."
                ),
                allowedActionCodes = listOf(
                    ActionCode.RETEST_SECOND_ENDPOINT,
                    ActionCode.CHECK_PRIVATE_DNS_OR_VPN,
                    ActionCode.RETEST_SAME_NETWORK
                )
            )
        }

        // 7. Insufficient evidence check (R-INS-001)
        val hasActionableNonInfoFinding = findings.any { it.category != HypothesisCode.DEVICE_OR_OS_LIMITATION }
        val shouldEmitInsufficient =
            hasTransportChanged ||
                (!hasActionableNonInfoFinding && !isUsablePerf && freshRadioMetrics.isEmpty())

        if (shouldEmitInsufficient) {
            val refs = buildList {
                if (hasStaleRadio) addAll(radioMetrics.filter { it.quality.contains(QualityFlag.STALE_RADIO) }.map { it.metricId })
                latestMeasurement?.let { add(it.measurementId) }
                if (isEmpty()) latestSnapshot?.let { add(it.snapshotId) }
            }
            findings.clear()
            findings += DiagnosticFinding(
                findingId = nextFindingId("R-INS-001"),
                ruleId = "R-INS-001",
                ruleVersion = RULESET_VERSION,
                category = HypothesisCode.INSUFFICIENT_EVIDENCE,
                severity = Severity.INFO,
                confidence = ConfidenceBand.LOW,
                evidenceRefs = refs,
                limitations = listOf(
                    if (hasTransportChanged) {
                        "Network transport changed mid-test (TRANSPORT_CHANGED); results cannot be attributed cleanly."
                    } else {
                        "Collected metrics were incomplete, stale, or cancelled before completion."
                    }
                ),
                allowedActionCodes = listOf(
                    ActionCode.RETEST_SAME_NETWORK,
                    ActionCode.REVIEW_OPTIONAL_PERMISSIONS
                )
            )
        }

        // Always disclose core unknowns (FR-DIAG-007)
        unknowns += "Operator-internal cell scheduling, backhaul load, and carrier-side policies are not directly observable from the handset."
        if (latestMeasurement != null && !hasEndpointUnhealthy) {
            unknowns += "Single-endpoint tests cannot completely rule out remote server or peering-path bias without a second endpoint."
        }
        if (hasStaleRadio) {
            unknowns += "Radio metrics were marked stale and excluded from root-cause attribution."
        }

        // Compute component scores (missing dimensions remain null)
        val scores = computeComponentScores(
            transport = latestSnapshot?.transport,
            rsrp = rsrpMetric?.numericValue,
            wifiRssi = wifiRssi?.numericValue,
            measurement = if (isUsablePerf) latestMeasurement else null,
            internetValidated = latestSnapshot?.internetValidated,
            captivePortal = latestSnapshot?.captivePortalDetected
        )

        // Overall status & confidence band
        val overallStatus = when {
            findings.any { it.category == HypothesisCode.INSUFFICIENT_EVIDENCE } -> OverallStatus.INSUFFICIENT_EVIDENCE
            findings.any { it.severity == Severity.HIGH || it.severity == Severity.CRITICAL } -> OverallStatus.POOR
            findings.any { it.severity == Severity.MEDIUM } -> OverallStatus.DEGRADED
            findings.any { it.category == HypothesisCode.DEVICE_OR_OS_LIMITATION } -> OverallStatus.PARTIAL
            else -> OverallStatus.GOOD
        }

        val overallConfidence = when {
            findings.any { it.category == HypothesisCode.INSUFFICIENT_EVIDENCE } -> ConfidenceBand.LOW
            conflictingEvidence || hasEndpointUnhealthy || hasStaleRadio -> ConfidenceBand.LOW
            findings.any { it.category == HypothesisCode.DEVICE_OR_OS_LIMITATION } -> ConfidenceBand.LOW
            findings.any { it.category == HypothesisCode.ACCESS_NETWORK_UNAVAILABLE } -> ConfidenceBand.HIGH
            findings.isEmpty() && isUsablePerf && freshRadioMetrics.isNotEmpty() -> ConfidenceBand.HIGH
            else -> ConfidenceBand.MEDIUM
        }

        return DiagnosticReport(
            sessionId = sessionId,
            diagnosisVersion = DIAGNOSIS_VERSION,
            rulesetVersion = RULESET_VERSION,
            scoringVersion = SCORING_VERSION,
            findings = findings,
            componentScores = scores,
            overallStatus = overallStatus,
            confidence = overallConfidence,
            unknowns = unknowns.distinct(),
            createdAtIso = evaluatedAtIso
        )
    }

    private fun computeComponentScores(
        transport: NetworkTransport?,
        rsrp: Double?,
        wifiRssi: Double?,
        measurement: PerformanceMeasurement?,
        internetValidated: Boolean?,
        captivePortal: Boolean?
    ): ComponentScores {
        val radioScore: Int? = when {
            transport == NetworkTransport.CELLULAR && rsrp != null ->
                (((rsrp + 125.0) / 45.0) * 100.0).toInt().coerceIn(0, 100)
            transport == NetworkTransport.WIFI && wifiRssi != null ->
                (((wifiRssi + 95.0) / 45.0) * 100.0).toInt().coerceIn(0, 100)
            else -> null
        }

        val internetScore: Int? = measurement?.downloadBps?.let { dl ->
            when {
                dl >= 50_000_000L -> 95
                dl >= 20_000_000L -> 80
                dl >= 10_000_000L -> 65
                dl >= 5_000_000L -> 50
                dl >= 2_000_000L -> 30
                else -> 15
            }
        }

        val latencyVal = measurement?.latencyMs
        val jitterVal = measurement?.jitterMs
        val stabilityScore: Int? = when {
            latencyVal != null && jitterVal != null -> {
                val latPenalty = (latencyVal / 4.0).toInt()
                val jitPenalty = (jitterVal * 1.2).toInt()
                (100 - latPenalty - jitPenalty).coerceIn(0, 100)
            }
            latencyVal != null -> {
                (100 - (latencyVal / 3.5).toInt()).coerceIn(0, 100)
            }
            else -> null
        }

        val dnsVal = measurement?.dnsDurationMs
        val dnsScore: Int? = when {
            captivePortal == true -> 10
            internetValidated == false -> 0
            dnsVal != null ->
                (100 - (dnsVal / 6.0).toInt()).coerceIn(0, 100)
            internetValidated == true -> 85
            else -> null
        }

        val presentDimensions = listOf(radioScore, internetScore, stabilityScore, dnsScore).count { it != null }
        val completeness = (presentDimensions * 25).coerceIn(0, 100)

        return ComponentScores(
            scoringVersion = SCORING_VERSION,
            radioQuality = radioScore,
            internetPerformance = internetScore,
            stability = stabilityScore,
            dnsReachability = dnsScore,
            dataCompleteness = completeness
        )
    }
}
