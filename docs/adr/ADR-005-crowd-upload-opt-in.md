# ADR-005: Privacy-First Crowd Intelligence Opt-In (Default OFF, Deferred to V2)

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Privacy Owner & Product Owner
- **Date:** 2026-12-18

## Context
Crowdsourced network experience maps can create a long-term moat, but collecting location-linked telemetry creates high privacy, re-identification, and store-policy rejection risks (`SignalDoc/12_CROWD_GEO_INTELLIGENCE.md`, `SignalDoc/14_SECURITY_PRIVACY.md`).

## Decision
1. Crowd telemetry upload is **strictly opt-in and default OFF** (`FR-CROWD-001`).
2. MVP excludes `ACCESS_BACKGROUND_LOCATION`, exact GPS uploads, and public crowd maps.
3. Public crowd aggregation is deferred to **V2** and gated behind separate Product, Privacy, Security, Statistics, and Legal sign-offs (coarse spatial bucketing, k-anonymity minimum sample thresholds, separate raw vs public read models).

## Alternatives Considered
1. **Collect background GPS & cell traces from MVP day 1:** Rejected due to Google Play policy risk, battery impact, and severe privacy exposure.

## Consequences
- Faster, cleaner MVP launch and store review.
- `consent_record` schema still models `CROWD_TELEMETRY` purpose from day 1 (default `granted = false`) so future opt-in is auditable.

## Risks & Mitigation
- *Risk:* Delayed crowd dataset accumulation. *Mitigation:* Deliver immediate personal-baseline value locally (V1.1) before launching public crowd insights (V2).

## Migration
Additive schema and pipeline activation in V2 after Privacy Gate approval.
