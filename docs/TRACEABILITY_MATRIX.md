# SignalBoost AI — Requirement Traceability Matrix

**Source:** `SignalDoc/03_SRS_TZ.md` (v2.0.0)  
**Maintainer:** AG-00 / AG-02 / AG-14  
**Status Vocabulary:** `NOT_STARTED`, `IN_SPIKE`, `CONTRACTED`, `IN_PROGRESS`, `PASS`, `FAIL`, `BLOCKED`, `WAIVED`

## 1. Functional Requirements (FR)

| Req ID | Summary | Component | Owner | Test Case / Verification | Status | Evidence Artifact | Target |
|---|---|---|---|---|---|---|---|
| FR-ID-001 | Core local diagnostics without account | `mobile/shared`, `androidApp` | AG-06 | Offline anonymous quick diagnosis E2E | NOT_STARTED | — | MVP P0 |
| FR-ID-002 | Account creation optional until cloud feature | `mobile/shared`, `backend/identity` | AG-06 | Onboarding & sync gate test | NOT_STARTED | — | MVP P0 |
| FR-ID-003 | Auth tokens stored in platform secure storage | `androidApp/secure-storage`, `iosApp/SecureStorage` | AG-05 | Keystore/Keychain unit & instrumentation test | NOT_STARTED | — | MVP P0 |
| FR-ID-004 | Account deletion and data export available | `backend/identity`, `backend/reporting` | AG-09 | `DELETE /api/v1/me/data` & export integration test | CONTRACTED | `backend/openapi/openapi.yaml` | MVP P0 |
| FR-CAP-001 | Explain each permission before system prompt | `androidApp/platform-permissions`, `presentation` | AG-08 | Permission education UI test | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-CAP-002 | Request minimum necessary permission | `androidApp/platform-permissions` | AG-05 | Manifest & runtime permission audit | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-CAP-003 | Permission denial must not crash/block unrelated features | `androidApp/platform-network` | AG-05 | Denied/revoked permission unit & device tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-CAP-004 | Each metric exposes availability and limitation reason | `shared/measurement-contracts`, `androidApp` | AG-05 | Availability mapping tests (`UNAVAILABLE` != 0) | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-CAP-005 | Capability detection versioned and testable | `androidApp/platform-network` | AG-05 | `CapabilityProfileVersion` unit tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-001 | Record active transport (cellular/Wi-Fi/other/unknown) | `androidApp/platform-network` | AG-05 | Connectivity adapter unit tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-002 | Record RAT only when API provides it | `androidApp/platform-network` | AG-05 | Telephony adapter unit tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-003 | Record radio metrics with units and source | `shared/measurement-contracts`, `androidApp` | AG-05 | Canonical envelope validation tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-004 | Preserve raw platform values and normalized values separately | `shared/measurement-contracts`, `backend/db` | AG-06 | Serialization & DB schema tests | CONTRACTED | `backend/db/schema/V1__initial_schema.sql` | MVP P0 |
| FR-NET-005 | Record measurement timestamp and freshness | `androidApp/platform-network` | AG-05 | Freshness/stale clock tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-006 | Support multiple subscriptions (Dual SIM) where exposed | `androidApp/platform-network` | AG-05 | Dual-SIM fake-gateway & device test | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-007 | Do not invent missing metrics | `androidApp`, `shared/diagnostics` | AG-05 | `CellInfo.UNAVAILABLE` boundary tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-NET-008 | Distinguish connected, validated internet, captive portal, no network | `androidApp/platform-network` | AG-05 | `NetworkCapabilities` state tests | IN_SPIKE | `spikes/android-capability-probe` | MVP P0 |
| FR-PERF-001 | Measure download throughput (goodput) | `measurement` | AG-12 | Controlled download test | NOT_STARTED | — | MVP P0 |
| FR-PERF-002 | Measure upload throughput (goodput) | `measurement` | AG-12 | Controlled upload test | NOT_STARTED | — | MVP P0 |
| FR-PERF-003 | Measure latency with documented endpoint/protocol | `measurement` | AG-12 | RTT distribution unit & integration test | NOT_STARTED | — | MVP P0 |
| FR-PERF-004 | Measure jitter with documented sampling method | `measurement` | AG-12 | Consecutive RTT delta formula test | NOT_STARTED | — | MVP P1 |
| FR-PERF-005 | Packet loss specifies transport/protocol and caveats | `measurement` | AG-12 | Protocol-labelled probe test | NOT_STARTED | — | MVP P1 |
| FR-PERF-006 | DNS timing identifies resolver path and query method | `measurement` | AG-12 | DNS resolver timing test | NOT_STARTED | — | MVP P1 |
| FR-PERF-007 | Display estimated data use before large tests | `presentation`, `measurement` | AG-08 | Pre-test disclosure UI test | NOT_STARTED | — | MVP P0 |
| FR-PERF-008 | User can cancel a test | `measurement`, `presentation` | AG-12 | Coroutine/socket cancellation test | NOT_STARTED | — | MVP P0 |
| FR-PERF-009 | Record server ID, region, protocol, test version, timestamps | `measurement`, `backend/performance` | AG-12 | Measurement contract validation test | CONTRACTED | `backend/openapi/openapi.yaml` | MVP P0 |
| FR-PERF-010 | Test result includes quality/validity flags | `measurement`, `shared/measurement-contracts` | AG-12 | Handover/cancel/timeout flag tests | CONTRACTED | `backend/openapi/openapi.yaml` | MVP P0 |
| FR-DIAG-001 | Rule engine deterministic for same input and rule version | `shared/diagnostics`, `backend/rules` | AG-04 | Determinism property tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-002 | Each finding cites evidence IDs | `shared/diagnostics` | AG-04 | Evidence reference invariant tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-003 | Rules support `INSUFFICIENT_EVIDENCE` outcome | `shared/diagnostics` | AG-04 | Empty/unavailable input tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-004 | Confidence reflects evidence quality and completeness | `shared/diagnostics` | AG-04 | Confidence band (`LOW`/`MEDIUM`/`HIGH`) tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-005 | Rules and score formula versioned | `shared/diagnostics`, `backend/rules` | AG-04 | Version metadata tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-006 | Conflicting evidence reduces confidence / multiple hypotheses | `shared/diagnostics` | AG-04 | Good radio + low throughput test | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-DIAG-007 | Diagnostic report states unknowns | `shared/diagnostics`, `backend/ai` | AG-04 | Report unknown-list invariant test | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-AI-001 | AI input is validated finding objects, not arbitrary raw telemetry | `backend/ai` | AG-11 | Input sanitizer & DTO contract test | CONTRACTED | `docs/contracts/AI_OUTPUT_SCHEMA_V1.json` | MVP P0 |
| FR-AI-002 | AI must not fabricate measurements or evidence IDs | `backend/ai` | AG-11 | Evidence-ref validator & golden-set eval | CONTRACTED | `docs/contracts/GOLDEN_DATASET_V1.json` | MVP P0 |
| FR-AI-003 | Output passes strict JSON schema validation | `backend/ai` | AG-11 | JSON Schema v1.0 validator test | CONTRACTED | `docs/contracts/AI_OUTPUT_SCHEMA_V1.json` | MVP P0 |
| FR-AI-004 | Provider failure triggers deterministic fallback | `backend/ai` | AG-11 | Timeout / malformed JSON fallback tests | CONTRACTED | `docs/contracts/RULES_CATALOG_V1.md` | MVP P0 |
| FR-AI-005 | Model, provider, prompt, and schema versions auditable | `backend/ai`, `backend/db` | AG-11 | `ai_explanation` persistence audit test | CONTRACTED | `backend/db/schema/V1__initial_schema.sql` | MVP P0 |
| FR-AI-006 | PII minimized/redacted before external processing | `backend/ai` | AG-11 | PII redaction unit & security test | NOT_STARTED | — | MVP P0 |
| FR-AI-007 | AI abstains when evidence is insufficient | `backend/ai` | AG-11 | Abstention golden-set test | CONTRACTED | `docs/contracts/GOLDEN_DATASET_V1.json` | MVP P0 |
| FR-UX-001 | Provide Simple Mode and Professional Mode | `presentation` | AG-08 | Mode toggle UI tests | NOT_STARTED | — | MVP P0 |
| FR-UX-002 | Both modes use same canonical report | `presentation`, `shared/domain` | AG-08 | Canonical report binding test | NOT_STARTED | — | MVP P0 |
| FR-HIS-001 | Local history works offline | `shared/history` | AG-06 | Offline local persistence test | NOT_STARTED | — | MVP P0 |
| FR-HIS-002 | User can delete local sessions | `shared/history` | AG-06 | Delete session local DB test | NOT_STARTED | — | MVP P0 |
| FR-HIS-003 | Cloud sync opt-in or clearly tied to account feature | `shared/consent`, `shared/history` | AG-06 | Default-off sync state test | NOT_STARTED | — | MVP P0 |
| FR-HIS-004 | Before/after comparisons use comparable methods & annotate diffs | `shared/diagnostics`, `backend/diagnostics` | AG-04 | Comparison comparability test | CONTRACTED | `backend/openapi/openapi.yaml` | MVP P1 |
| FR-CROWD-001 | Crowd upload opt-in and default OFF | `shared/consent` | AG-06 | Consent default-OFF test | CONTRACTED | `backend/db/schema/V1__initial_schema.sql` | V2 |
| FR-CROWD-002 | Exact location not uploaded by default | `shared/consent`, `backend/crowd` | AG-13 | Payload inspection security test | NOT_STARTED | — | V2 |
| FR-CROWD-003 | Aggregation enforces minimum sample thresholds | `backend/crowd` | AG-10 | Cohort suppression unit test | NOT_STARTED | — | V2 |
| FR-CROWD-004 | Users can withdraw future collection consent | `shared/consent`, `backend/consent` | AG-09 | Consent withdrawal test | CONTRACTED | `backend/openapi/openapi.yaml` | V2 |
| FR-CROWD-005 | Public maps do not expose individual sessions or routes | `backend/crowd` | AG-13 | Privacy threat scenario test | NOT_STARTED | — | V2 |

## 2. Non-Functional Requirements (NFR)

| Req ID | Requirement | Owner | Verification | Status | Target |
|---|---|---|---|---|---|
| NFR-PERF-001 | UI remains responsive during tests | AG-08 | UI profiling / dispatcher isolation | NOT_STARTED | MVP P0 |
| NFR-PERF-002 | Measurement tasks are cancellable | AG-12 | Automated cancellation test | NOT_STARTED | MVP P0 |
| NFR-BAT-001 | No default continuous background polling | AG-05 | Code review + battery test | IN_SPIKE | MVP P0 |
| NFR-REL-001 | Local diagnostics survive backend outage | AG-06 | Offline test | NOT_STARTED | MVP P0 |
| NFR-SEC-001 | TLS for remote APIs | AG-13 | Security test / network config | NOT_STARTED | MVP P0 |
| NFR-SEC-002 | Secrets absent from repository/binary | AG-13 | Secret scan in CI | NOT_STARTED | MVP P0 |
| NFR-PRIV-001 | Permission/consent purposes documented | AG-13 | Privacy review | NOT_STARTED | MVP P0 |
| NFR-OBS-001 | Correlation ID for remote requests | AG-15 | Integration test | CONTRACTED | MVP P0 |
| NFR-ACC-001 | Screen reader and scalable text support | AG-08 | Accessibility test | NOT_STARTED | MVP P0 |
| NFR-I18N-001 | UI strings externalized | AG-08 | Localization test | NOT_STARTED | MVP P0 |
| NFR-COMP-001 | Device capability limitations surfaced | AG-05 | Device matrix | IN_SPIKE | MVP P0 |
| NFR-MAINT-001 | Rules, prompts, schemas versioned | AG-03 | Release audit | CONTRACTED | MVP P0 |
