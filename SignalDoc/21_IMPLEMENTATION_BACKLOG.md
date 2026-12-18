# SignalBoost AI --- Implementation Backlog & Work Breakdown Structure

**Status:** Planning baseline; task estimates require team capacity
review.

## 1. Work breakdown

### EPIC-00 --- Feasibility and research

-   SBA-0001: Android capability probe app.
-   SBA-0002: Device/OEM matrix.
-   SBA-0003: Permission behavior review.
-   SBA-0004: iOS public API capability spike.
-   SBA-0005: Speed-test methodology prototype.
-   SBA-0006: Battery/data consumption benchmark.
-   SBA-0007: Product/competitor interviews and hands-on audit.

Exit: feasibility report, risk log, approved scope, ADRs.

### EPIC-01 --- Mobile foundation

-   KMP project skeleton.
-   Version catalog and compatibility matrix.
-   Design system and navigation.
-   Domain models and Result/error model.
-   Local persistence.
-   Platform capability abstraction.
-   Logging and crash reporting with privacy review.

### EPIC-02 --- Android network collection

-   Connectivity adapter.
-   Telephony adapter.
-   Permission education and request flow.
-   LTE metrics mapping.
-   NR capability mapping.
-   Dual SIM handling.
-   Freshness/quality metadata.
-   Device test automation where feasible.

### EPIC-03 --- Performance measurement

-   Endpoint registry.
-   Download test.
-   Upload test.
-   RTT sampling.
-   Jitter method.
-   DNS query test.
-   Cancellation and data usage guard.
-   Network transition detection.
-   Test result quality flags.

### EPIC-04 --- Diagnostics

-   Canonical evidence model.
-   Rule catalog.
-   Rule versioning.
-   Radio diagnosis.
-   Wi-Fi diagnosis.
-   DNS/latency diagnosis.
-   Throughput diagnosis.
-   Insufficient-data behavior.
-   Score model and calibration plan.

### EPIC-05 --- AI Network Doctor

-   Prompt contract.
-   Structured response schema.
-   Provider adapter.
-   PII minimization.
-   Evidence reference validator.
-   Action allowlist.
-   Deterministic fallback.
-   Golden dataset and regression evaluation.
-   Cost/latency budget.

### EPIC-06 --- UX and history

-   Onboarding.
-   Capability screen.
-   Home dashboard.
-   Quick diagnosis flow.
-   Result/evidence view.
-   Recommendation screen.
-   Retest and comparison.
-   Simple/Professional Mode.
-   History and session detail.
-   Privacy settings.

### EPIC-07 --- Backend

-   API skeleton.
-   Identity/session.
-   Device registry.
-   Session ingestion.
-   Measurement ingestion.
-   Rules service.
-   AI explanation.
-   History.
-   Consent/deletion.
-   Export.
-   Rate limits and audit.

### EPIC-08 --- Quality and release

-   Unit and integration suite.
-   OEM matrix.
-   Accessibility.
-   Security review.
-   Privacy review.
-   Performance/battery test.
-   Staging and release pipeline.
-   Store listing and disclosure review.
-   Beta feedback loop.

### EPIC-09 --- Growth and advanced intelligence

-   Personal baseline.
-   Multi-endpoint comparisons.
-   Crowd consent.
-   Spatial aggregation.
-   Sample suppression.
-   Public crowd map.
-   Premium analytics.
-   B2B tenant/fleet model.

## 2. Dependency rules

-   EPIC-02 depends on EPIC-00.
-   EPIC-03 depends on EPIC-00 and measurement design.
-   EPIC-04 depends on canonical model and EPIC-02/03 sample data.
-   EPIC-05 depends on stable finding/evidence schema.
-   UX can prototype in parallel but final states depend on real
    capability findings.
-   Crowd intelligence depends on privacy design, consent, and data
    quality gates.

## 3. Prioritization

P0: capability probe, network collection, measurement, rules, basic AI
explanation, local history, privacy. P1: retest, personal baseline,
reports, advanced DNS and endpoint diagnosis. P2: crowd map, operator
comparison, B2B.

## 4. Ticket template

``` markdown
# SBA-XXXX — Title

## User/business outcome
## Requirement IDs
## Scope
## Non-scope
## Inputs/contracts
## Dependencies
## Owner
## Allowed files
## Acceptance criteria
## Test plan
## Security/privacy impact
## Observability
## Rollback/migration
## Evidence required
```

## 5. Milestone exit reports

Every milestone report includes: - scope completed; - requirements
pass/fail; - test evidence; - device matrix; - open risks; -
cost/battery/data observations; - ADRs; - next milestone recommendation.
