# SignalBoost AI

**SignalBoost AI** is a mobile connectivity diagnostics and network-experience intelligence assistant. It combines permitted device/network observations, controlled end-to-end performance measurements, and deterministic rule-based diagnostics to explain *why* a connection is underperforming and guide users through safe, reversible troubleshooting and verification retests.

> **Product Promise:** *"Understand why your connection is underperforming, see the evidence, and know the next useful step."*

---

## 1. Mission & Non-Goals

### Closed Diagnostic Loop
`Observe` -> `Measure` -> `Diagnose` -> `Explain` -> `Recommend` -> `User Action` -> `Retest` -> `Verify Outcome`

### Explicit Non-Goals
SignalBoost AI **never**:
- Physically amplifies RF signal, increases handset transmit power, or creates cellular coverage.
- Controls cell tower scheduling or accesses operator-internal telemetry without an authorized integration.
- Substitutes unavailable or restricted platform metrics (`CellInfo.UNAVAILABLE` / `Int.MAX_VALUE`) with `0`.
- Lets an LLM invent diagnostic measurements, `evidenceRefs`, or unapproved remediation actions.
- Runs unconsented continuous background polling or requests `ACCESS_BACKGROUND_LOCATION` in MVP.

---

## 2. Architecture & Module Map

| Module / Path | Responsibility | Platform Scope |
|---|---|---|
| `shared/measurement-contracts/` | Canonical `MetricValue`, `NetworkSnapshot`, `PerformanceMeasurement`, `AvailabilityStatus`, `QualityFlag`, `LocaleCode` DTOs. | Platform-agnostic Kotlin (zero Android imports) |
| `shared/domain/` | Canonical `DiagnosticFinding`, `DiagnosticReport`, `RetestComparison`, and session domain models. | Platform-agnostic Kotlin |
| `shared/ai-contracts/` | `AiExplanation` v1.0 DTOs, `AiExplanationValidator` (schema, evidence subset, forbidden claims, action allowlist), and `PiiRedactor`. | Platform-agnostic Kotlin |
| `shared/consent/` | Purpose-scoped `ConsentStateMachine` (`LOCAL_DIAGNOSTICS` active; cloud sync, external AI, crowd telemetry default OFF). | Platform-agnostic Kotlin |
| `shared/history/` | Offline-first `LocalHistoryRepository` contract and storage primitives. | Platform-agnostic Kotlin |
| `shared/diagnostics/` | `DeterministicRuleEngine` (`rules-1.0.0`), `DeterministicFallbackExplainer` (`en`/`uz`/`ru`), `RetestComparisonEngine`, and 12-case Golden Dataset suite. | Platform-agnostic Kotlin |
| `backend/` | Kotlin + Spring Boot 4.0.2 modular monolith: REST API (`backend/openapi/openapi.yaml`, 18 operations), PostgreSQL Flyway migrations (`V1__initial_schema.sql` 10 tables + `V2__crowd_aggregation_tables.sql`), hardened `Dockerfile`, `docker-compose.yml`, and Gemini explanation adapter with deterministic fallback. | JVM 21 / Spring Boot |
| `mobile/measurement/` | Coroutine-based active performance engine (`perf-1.0.0`): bounded goodput download/upload, RTT distribution, `CONSECUTIVE_ABS_DIFF_MEAN` jitter, DNS timing, cooperative cancellation, and quality flags. | Platform-agnostic Kotlin/JVM |
| `mobile/androidApp/` | Android app (`minSdk 26`, `compileSdk/targetSdk 36`): public Telephony/Connectivity adapters, Future Intelligence Dark/Light UI, Simple & Professional modes, offline local diagnosis/history, R8 + env-based release signing, and `en`/`uz`/`ru` string resources (163 keys). | Android |
| `spikes/android-capability-probe/` | Phase 0 (`SBA-0001`) standalone Android capability probe spike (`:contracts`, `:app`) validating public API availability and permission-denial safety. | Android + JVM |
| `docs/` | ADRs (`docs/adr/ADR-000`..`ADR-010`), machine-readable contracts (`docs/contracts/`), Phase 0 feasibility/OEM/measurement plans (`docs/phase0/`), `TRACEABILITY_MATRIX.md`, `RISK_REGISTER.md`, and `FILE_OWNERSHIP.md`. | Documentation & Contracts |
| `SignalDoc/` | Governing specifications: Master Charter, PRD, SRS/TZ, domain/platform/backend/AI/measurement/UX/QA/DevOps specs, and agent orchestration rules. | Governing Spec Baseline |

---

## 3. Pinned Toolchain

All versions are pinned in [`gradle/libs.versions.toml`](gradle/libs.versions.toml) (no dynamic versions allowed; see `ADR-002` and `ADR-008`):

| Tool / Framework | Pinned Version |
|---|---|
| JDK | **21 (LTS)** (Temurin in CI) |
| Gradle | **9.5.0** |
| Kotlin | **2.3.10** |
| Spring Boot | **4.0.2** |
| Android Gradle Plugin (AGP) | **9.2.0** (`compileSdk = 36`, `minSdk = 26`) |
| `kotlinx-serialization-json` | **1.11.0** |
| `kotlinx-coroutines-core` | **1.11.0** |
| Flyway / PostgreSQL JDBC | **11.7.2** / **42.7.5** |

---

## 4. Local Build & Test Commands

Ensure JDK 21 is active (`JAVA_HOME` pointing to JDK 21). Use the checked-in **Gradle Wrapper** (`./gradlew`), which pins **Gradle 9.5.0** — a system Gradle install is not required.

### Run Shared, Backend & Measurement Tests
```bash
./gradlew :shared:consent:test :shared:diagnostics:test :shared:networking:test :backend:test :mobile:measurement:test
```

### Run Android Unit Tests & Build Debug + AndroidTest APKs
```bash
./gradlew :mobile:androidApp:testDebugUnitTest :mobile:androidApp:assembleDebug :mobile:androidApp:assembleDebugAndroidTest
```

### Run Android Instrumented Tests Headlessly in `apksim` (Docker, No KVM)
```bash
mkdir -p apksim-out && cp mobile/androidApp/build/outputs/apk/debug/androidApp-debug.apk mobile/androidApp/build/outputs/apk/androidTest/debug/androidApp-debug-androidTest.apk apksim-out/
docker run --rm -v "$PWD/apksim-out:/work" --entrypoint instrument.py ghcr.io/aglose/apksim:0.102.0 \
  androidApp-debug.apk androidApp-debug-androidTest.apk --xml /work/junit.xml
```

### Run Phase 0 Android Capability Probe Spike Tests
```bash
./gradlew -p spikes/android-capability-probe :contracts:test :app:testDebugUnitTest
```

### Run Backend Locally
```bash
# Optional: start local PostgreSQL (for DB-backed integration runs)
docker compose -f backend/docker-compose.yml up -d

# Start Spring Boot API on http://localhost:8080/api/v1
./gradlew :backend:bootRun
```

---

## 5. Environment Variables

The backend works **completely offline with zero API keys configured**. External AI explanation is strictly optional and degrades cleanly to the deterministic template explainer (`fallbackUsed = true`, `validationStatus = FALLBACK_OFFLINE`).

| Variable | Required | Default | Description |
|---|---|---|---|
| `GEMINI_API_KEY` | **No** (Optional) | *(empty — deterministic fallback active)* | Server-side Gemini API key (`ADR-009`). Never commit to source control and never ship inside mobile binaries. |
| `GEMINI_MODEL_ID` | No | `gemini-2.5-flash` | Gemini model identifier audited on `ai_explanation` records. |
| `GEMINI_BASE_URL` | No | `https://generativelanguage.googleapis.com` | Base endpoint for Gemini REST requests. |
| `GEMINI_TIMEOUT_MS` | No | `8000` | Bounded HTTP timeout before automatic deterministic fallback. |
| `SIGNALBOOST_AI_ENABLED` | No | `true` | Feature kill-switch to force deterministic fallback globally. |
| `PORT` | No | `8080` | Backend HTTP port. |
| `SIGNALBOOST_RELEASE_STORE_FILE` | **No** (Play release only) | *(unsigned release)* | Path to Android release keystore file (used by `:mobile:androidApp:assembleRelease` / `bundleRelease` alongside `SIGNALBOOST_RELEASE_STORE_PASSWORD`, `SIGNALBOOST_RELEASE_KEY_ALIAS`, `SIGNALBOOST_RELEASE_KEY_PASSWORD`). |

---

## 6. Localization

Per [`ADR-010`](docs/adr/ADR-010-mvp-localization-en-uz-ru.md), MVP supports three locales with externalized strings (`NFR-I18N-001`):
- **English (`en`)** — Canonical source
- **Uzbek (`uz`)** — Mobile UI strings, deterministic fallback templates, and AI explanation locale
- **Russian (`ru`)** — Mobile UI strings, deterministic fallback templates, and AI explanation locale

---

## 7. Privacy & Safety Invariants

- **Rule-First Truth (`ADR-003`):** Deterministic rules (`rules-1.0.0`) are the sole source of diagnostic findings. Every finding cites concrete `evidenceRefs`; every LLM response is validated against `docs/contracts/AI_OUTPUT_SCHEMA_V1.json`, evidence subsets, forbidden-claim checks, and the approved `actionCode` allowlist.
- **No Fabricated Metrics:** `CellInfo.UNAVAILABLE` (`Int.MAX_VALUE`) and permission/OS-restricted fields are never mapped to `0`; they emit `numericValue = null` with explicit `AvailabilityStatus` and `limitationReason`.
- **Local-First & Opt-In Privacy (`ADR-004`, `ADR-005`):** Core diagnostics and local session history run offline without an account. Cloud sync, external AI explanation, and V2 crowd telemetry are opt-in and default **OFF**.
- **Minimum Permissions & Zero Background Polling:** `ACCESS_BACKGROUND_LOCATION` is prohibited across all `AndroidManifest.xml` files and enforced in CI (`.github/workflows/ci.yml`).
- **Zero Hardcoded Secrets & Strict Logging Redaction (`NFR-SEC-002`):** CI scans tracked source files for hardcoded API keys (`AIza*`, `sk-*`). Logs never emit access/refresh tokens, exact GPS coordinates, raw cell IDs tied to a user, stable hardware IDs, or unredacted PII.
