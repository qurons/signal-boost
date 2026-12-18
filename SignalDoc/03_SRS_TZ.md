# SignalBoost AI --- Technical Assignment (TZ) & Software Requirements Specification (SRS)

**Version:** 2.0.0 \| **Status:** Baseline for review

## 1. Scope

The system consists of Android mobile app, future iOS app, backend API,
diagnostic rules, AI explanation, performance measurement
infrastructure, local/cloud history, consent management, and later
aggregated network intelligence.

## 2. Actors

-   Anonymous app user.
-   Registered user (optional MVP).
-   Premium user.
-   Organization admin (future).
-   Support/admin operator.
-   External identity provider.
-   LLM provider.
-   Measurement endpoint.
-   Orchestrator/worker agents (development process, not runtime app
    actors).

## 3. Functional requirements

### Identity and onboarding

-   FR-ID-001: User MUST be able to start core local diagnostics without
    creating an account.
-   FR-ID-002: Account creation MUST be optional until a cloud feature
    requires it.
-   FR-ID-003: Auth tokens MUST be stored using platform secure storage.
-   FR-ID-004: Account deletion and data export MUST be available where
    applicable.

### Permissions and capabilities

-   FR-CAP-001: App MUST explain each permission before system prompt.
-   FR-CAP-002: App MUST request minimum necessary permission.
-   FR-CAP-003: User denial MUST not crash or block unrelated features.
-   FR-CAP-004: Each metric MUST expose availability and limitation
    reason.
-   FR-CAP-005: Capability detection MUST be versioned and testable.

### Network collection

-   FR-NET-001: Record active transport (cellular/Wi-Fi/other/unknown).
-   FR-NET-002: Record RAT only when API provides it.
-   FR-NET-003: Record radio metrics with units and source.
-   FR-NET-004: Preserve raw platform values and normalized
    interpretations separately.
-   FR-NET-005: Record measurement timestamp and freshness.
-   FR-NET-006: Support multiple subscriptions where platform exposes
    them.
-   FR-NET-007: Do not invent missing metrics.
-   FR-NET-008: Distinguish connected, validated internet, captive
    portal, and no network where available.

### Performance measurement

-   FR-PERF-001: Measure download throughput.
-   FR-PERF-002: Measure upload throughput.
-   FR-PERF-003: Measure latency with documented endpoint/protocol.
-   FR-PERF-004: Measure jitter only with a documented sampling method.
-   FR-PERF-005: Packet loss MUST specify transport/protocol and cannot
    be generalized from one test.
-   FR-PERF-006: DNS timing MUST identify resolver path and query
    method.
-   FR-PERF-007: Display estimated data use before large tests.
-   FR-PERF-008: User can cancel a test.
-   FR-PERF-009: Record server ID, region, protocol, test version, and
    timestamps.
-   FR-PERF-010: Test result MUST include quality/validity flags.

### Diagnostics

-   FR-DIAG-001: Rule engine MUST be deterministic for the same input
    and rule version.
-   FR-DIAG-002: Each finding MUST cite evidence IDs.
-   FR-DIAG-003: Rules MUST support insufficient-data outcome.
-   FR-DIAG-004: Confidence MUST reflect evidence quality and
    completeness.
-   FR-DIAG-005: Rules and score formula MUST be versioned.
-   FR-DIAG-006: Conflicting evidence MUST reduce confidence or produce
    multiple hypotheses.
-   FR-DIAG-007: Diagnostic report MUST state unknowns.

### AI explanation

-   FR-AI-001: AI input MUST be validated finding objects, not arbitrary
    unbounded telemetry.
-   FR-AI-002: AI MUST NOT fabricate measurements or evidence IDs.
-   FR-AI-003: Output MUST pass strict schema validation.
-   FR-AI-004: Provider failure MUST trigger deterministic fallback.
-   FR-AI-005: Model, provider, prompt, and schema versions MUST be
    auditable.
-   FR-AI-006: PII MUST be minimized/redacted before external
    processing.
-   FR-AI-007: AI must abstain when evidence is insufficient.

### UX and history

-   FR-UX-001: Provide Simple Mode and Professional Mode.
-   FR-UX-002: Both modes MUST use same canonical report.
-   FR-HIS-001: Local history MUST work offline.
-   FR-HIS-002: User can delete local sessions.
-   FR-HIS-003: Cloud sync MUST be opt-in or clearly tied to account
    feature.
-   FR-HIS-004: Before/after comparisons MUST use comparable methods and
    annotate differences.

### Crowd data

-   FR-CROWD-001: Upload MUST be opt-in and default OFF.
-   FR-CROWD-002: Exact location MUST not be uploaded by default.
-   FR-CROWD-003: Aggregation MUST enforce minimum sample thresholds.
-   FR-CROWD-004: Users can withdraw future collection consent.
-   FR-CROWD-005: Public maps MUST not expose individual sessions or
    routes.

## 4. Non-functional requirements

  -----------------------------------------------------------------------
  ID                      Requirement             Verification
  ----------------------- ----------------------- -----------------------
  NFR-PERF-001            UI remains responsive   UI profiling
                          during tests            

  NFR-PERF-002            Measurement tasks are   automated test
                          cancellable             

  NFR-BAT-001             No default continuous   code review + battery
                          background polling      test

  NFR-REL-001             Local diagnostics       offline test
                          survive backend outage  

  NFR-SEC-001             TLS for remote APIs     security test

  NFR-SEC-002             Secrets absent from     secret scan
                          repository/binary       

  NFR-PRIV-001            Permission/consent      privacy review
                          purposes documented     

  NFR-OBS-001             Correlation ID for      integration test
                          remote requests         

  NFR-ACC-001             Screen reader and       accessibility test
                          scalable text support   

  NFR-I18N-001            UI strings externalized localization test

  NFR-COMP-001            Device capability       device matrix
                          limitations surfaced    

  NFR-MAINT-001           Rules, prompts, schemas release audit
                          versioned               
  -----------------------------------------------------------------------

## 5. Error and partial-result states

-   Permission denied.
-   Unsupported API.
-   Metric unavailable.
-   Metric stale.
-   No active subscription.
-   No SIM.
-   Airplane mode.
-   Captive portal.
-   Internet unavailable.
-   Measurement endpoint unavailable.
-   Test cancelled.
-   Backend unavailable.
-   AI provider timeout.
-   Invalid AI response.
-   Local storage failure.
-   Partial data.
-   Insufficient evidence.

Partial results are first-class success states where useful. A failed
metric must not invalidate unrelated metrics.

## 6. Acceptance criteria for Quick Diagnosis

1.  Session starts with unique ID.
2.  Platform capability profile loaded.
3.  Active transport detected or marked unknown.
4.  Available measurements captured with timestamp/source/unit.
5.  Unavailable measurements explicitly marked.
6.  Performance test either completes or returns typed failure.
7.  Deterministic rule engine returns findings or insufficient evidence.
8.  AI explanation passes schema and evidence-reference validation or
    fallback runs.
9.  UI displays summary, evidence, confidence, limitations, action.
10. Session stored locally.
11. No permission denial crash.
12. No raw sensitive location or token in logs.

## 7. Requirement traceability

Every requirement ID must map to: - implementation component; - owner; -
test case; - status; - evidence artifact; - release version.

## 8. Out of scope

No RF amplification, no unauthorized modem control, no root-only MVP, no
operator-internal congestion assertion, no default background location,
no iOS RF parity promise, no user-identifiable public crowdsourced
traces.
