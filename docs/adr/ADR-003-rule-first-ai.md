# ADR-003: Deterministic Rule-First Diagnostics with Guarded LLM Explanation

- **Status:** PROPOSED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Product Owner & Architecture Owner
- **Date:** 2026-12-18

## Context
Users need plain-language explanations of complex network measurements, but LLMs hallucinate metrics, overstate certainty (e.g., claiming carrier throttling), and cannot be relied on as a deterministic diagnostic oracle.

## Decision
1. All thresholds, missing/stale checks, pattern classification, confidence bands (`LOW`/`MEDIUM`/`HIGH`), and abstention (`INSUFFICIENT_EVIDENCE`) are computed by a **versioned deterministic rule engine**.
2. The LLM receives **only validated, PII-minimized `DiagnosticFinding` bundles** and must output JSON matching `AI_OUTPUT_SCHEMA_V1.json`.
3. Every `evidenceRefs` item and `actionCode` in LLM output is programmatically validated against the input bundle and an approved action allowlist.
4. Any provider timeout, error, schema failure, or unsupported claim immediately falls back to deterministic explanation templates.

## Alternatives Considered
1. **Direct raw-telemetry-to-LLM diagnosis:** Rejected due to unacceptably high hallucination, non-determinism, prompt-injection risk, and offline unavailability.
2. **Templates only (no LLM):** Viable fallback, retained as offline/error path, but less effective at synthesizing multi-layer findings into accessible language.

## Consequences
- Every finding and explanation is auditable (`rulesetVersion`, `promptVersion`, `schemaVersion`, `modelId`).
- Requires maintaining a Golden Dataset (`GOLDEN_DATASET_V1.json`) evaluated on every release candidate.

## Risks & Mitigation
- *Risk:* Prompt drift or provider behavior change. *Mitigation:* Version prompts as code, pin model IDs where supported, run regression evaluation before release.

## Migration
MVP can start with an abstract `AiExplanationProvider` port + deterministic fallback/mock until the Human Owner approves the production LLM provider and DPA.
