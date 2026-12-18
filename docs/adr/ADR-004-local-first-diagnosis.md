# ADR-004: Local-First, Offline-Capable Diagnostics & Optional Account

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Product Owner & Architecture Owner
- **Date:** 2026-12-18

## Context
Users often run SignalBoost AI precisely when their internet connection is degraded or completely broken. Requiring login or backend connectivity to run basic diagnostics would break core product utility (`FR-ID-001`, `NFR-REL-001`).

## Decision
Run capability discovery, snapshot collection, deterministic rule evaluation, deterministic explanation fallback, and local history storage **entirely on-device without requiring an account or cloud reachability**. Account creation (OIDC Authorization Code + PKCE) and cloud sync are strictly optional and opt-in.

## Alternatives Considered
1. **Cloud-only diagnostics & mandatory sign-in:** Rejected because it fails during outages, increases friction, and unnecessarily collects PII.

## Consequences
- Deterministic rule engine lives in `mobile/shared/diagnostics` and mirrors backend `rules` versioning (`rulesetVersion`).
- Local SQLite storage must support full session deletion (`FR-HIS-002`) and clean offline/online sync reconciliation when opted in.

## Risks & Mitigation
- *Risk:* Rule version divergence between mobile and backend. *Mitigation:* Shared test vectors (`GOLDEN_DATASET_V1.json`) and explicit `rulesetVersion` tagging on every session.

## Migration
None (day-1 design invariant).
