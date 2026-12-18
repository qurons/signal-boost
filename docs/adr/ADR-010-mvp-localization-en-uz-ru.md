# ADR-010: MVP Localization Baseline — English (Canonical), Uzbek, Russian

- **Status:** ACCEPTED
- **Author:** AG-08 (UX Engineer)
- **Approver:** Human Product Owner
- **Date:** 2026-12-18

## Context
`SignalDoc/13_UX_INFORMATION_ARCHITECTURE.md` Section 10 requires an explicit initial language decision, externalized UI strings (`NFR-I18N-001`), and human review of sensitive consent text.

## Decision
Support **English (`en`, canonical source)**, **Uzbek (`uz`)**, and **Russian (`ru`)** from MVP across:
- Mobile UI string resources (`values/strings.xml`, `values-uz/strings.xml`, `values-ru/strings.xml`).
- Deterministic fallback explanation templates and action descriptions in shared domain & backend `ai` module.
- AI explanation request locale parameter (`locale: en | uz | ru`).

## Consequences
- All user-facing strings must be keyed and externalized; no hardcoded UI prose.
- Sensitive permission and consent disclosures in `uz` and `ru` must undergo fluent human review before Gate G4 (Beta).
