# SignalBoost AI — File Ownership Matrix

**Source:** `SignalDoc/17_AGENT_ORCHESTRATION.md` (Section 8)  
**Maintainer:** AG-00 (Orchestrator)  
**Last updated:** 2026-12-18

> **Rule:** No agent may silently edit files outside its assigned `allowed_paths`. Shared files require Orchestrator coordination and review.

| Path Pattern | Owner Agent | Reviewer | Shared-Edit Approval | Integration Branch |
|---|---|---|---|---|
| `SignalDoc/**` | Human PO / Arch Owner | AG-00, AG-16 | Human PO + Arch Owner | `main` |
| `docs/FILE_OWNERSHIP.md`, `docs/TRACEABILITY_MATRIX.md`, `docs/RISK_REGISTER.md` | AG-00 (Orchestrator) | AG-16, Tech Lead | AG-00 | `main` |
| `docs/adr/**` | AG-03 (System Architect) | Human Arch Owner | Human Arch Owner | `main` |
| `docs/phase0/**` | AG-00 / AG-04 / AG-05 | Human PO, AG-14 | AG-00 | `main` |
| `docs/contracts/RULES_CATALOG*` | AG-04 (Network Domain) | AG-03, AG-14 | AG-00 + Human PO | `main` |
| `docs/contracts/AI_OUTPUT_SCHEMA*`, `docs/contracts/GOLDEN_DATASET*` | AG-11 (AI Engineer) | AG-04, AG-13, AG-14 | AG-00 + Human PO | `main` |
| `backend/openapi/**` | AG-03 / API Owner | AG-06, AG-09 | Contract freeze gate | `main` |
| `backend/db/**` | AG-10 (Data Engineer) | AG-03, AG-13 | AG-00 (destructive = Human) | `main` |
| `spikes/android-capability-probe/**` | AG-05 (Android Adapter) | AG-03, AG-14 | AG-00 | `main` |
| `mobile/shared/**` | AG-06 (KMP Domain) | AG-03, AG-04 | AG-00 | `main` |
| `mobile/androidApp/**` | AG-05 (Android Adapter) | AG-06, AG-13, AG-14 | AG-00 | `main` |
| `mobile/iosApp/**` | AG-07 (iOS Engineer) | AG-06, AG-13, AG-14 | AG-00 | `main` |
| `mobile/shared/presentation/**` | AG-08 (UX Engineer) | AG-06, Human PO | AG-00 | `main` |
| `backend/src/**` | AG-09 (Backend Diagnostics) | AG-03, AG-10, AG-13 | AG-00 | `main` |
| `measurement/**` | AG-12 (Measurement Engineer) | AG-04, AG-14 | AG-00 | `main` |
| `.github/**`, `infra/**` | AG-15 (DevOps Engineer) | AG-13, Tech Lead | AG-00 | `main` |
| `gradle/libs.versions.toml`, `settings.gradle.kts`, `build.gradle.kts` | AG-00 / Tech Lead | AG-05, AG-06 | AG-00 lock required | `main` |
