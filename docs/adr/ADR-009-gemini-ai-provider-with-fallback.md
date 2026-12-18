# ADR-009: Gemini API Explanation Provider with Strict Guardrails & Fallback

- **Status:** ACCEPTED
- **Author:** AG-11 (AI Engineer)
- **Approver:** Human Product Owner & Security Owner
- **Date:** 2026-12-18

## Context
MVP requires natural-language explanation over validated deterministic `DiagnosticFinding` bundles (`SignalDoc/10_AI_DIAGNOSTICS_SPEC.md`).

## Decision
Implement an abstract `AiExplanationProvider` port in the `ai` backend module with:
1. A **Gemini API REST adapter** (configured strictly via environment variables `GEMINI_API_KEY`, `GEMINI_MODEL_ID`, `GEMINI_TIMEOUT_MS`; never hardcoded or shipped in mobile binaries).
2. Strict pre-call **PII redaction** and untrusted-data framing.
3. Strict post-call **JSON Schema v1.0 validation**, **evidence-reference subset validation**, **unsupported-claim check**, and **action-code allowlist enforcement**.
4. Immediate **deterministic template fallback** (`en`/`uz`/`ru`) whenever offline, API key unset, timeout, HTTP error, schema violation, or unsupported claim occurs.

## Alternatives Considered
1. **OpenAI API / Anthropic API:** Supported as future adapter implementations behind the same port.
2. **Mock only:** Retained for offline/local tests and automatic fallback.

## Consequences
- Zero vendor lock-in in domain/application layers.
- `ai_explanation` records `provider`, `model_id`, `prompt_version`, `schema_version`, `validation_status`, and `fallback_used` for full auditability.

## Risks & Mitigation
- *Risk:* API latency, quota exhaustion, or hallucination. *Mitigation:* Bounded timeout, circuit breaker, deterministic fallback, and Golden Dataset regression suite (`GOLDEN_DATASET_V1.json`).
