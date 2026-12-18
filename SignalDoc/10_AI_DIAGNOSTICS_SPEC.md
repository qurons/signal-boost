# SignalBoost AI --- AI Network Doctor & Diagnostics Intelligence Specification

## 1. Mission

Translate validated network measurements and deterministic findings into
useful, accurate, understandable explanations and safe next steps.

AI is an explanation and interaction layer, not the measurement source
of truth.

## 2. Architecture

``` mermaid
flowchart LR
  Raw[Raw measurements] --> Validate[Input validation]
  Validate --> Normalize[Normalization]
  Normalize --> Rules[Deterministic rules]
  Rules --> Evidence[Evidence bundle]
  Evidence --> LLM[LLM explanation]
  LLM --> Schema[JSON schema validation]
  Schema --> Claims[Evidence/claim validator]
  Claims --> Safety[Safety/action allowlist]
  Safety --> Result[User result]
  Schema -->|invalid| Fallback[Deterministic fallback]
  Claims -->|unsupported claim| Fallback
```

## 3. Diagnostic engine vs LLM

Deterministic engine: - computes thresholds; - checks missing/stale
data; - classifies known patterns; - assigns rule IDs; - attaches
evidence; - computes calibrated confidence bands; - decides abstention.

LLM: - summarizes findings; - explains technical terms; - orders likely
causes; - selects approved recommendations; - describes uncertainty in
natural language.

LLM must not: - invent metrics; - claim access to carrier internal
telemetry; - assert congestion without sufficient evidence; - suggest
unsafe device modifications; - claim it changed phone settings; - infer
exact tower distance from Timing Advance; - convert weak evidence into
certainty.

## 4. Finding model

Each finding: - findingId; - ruleId and version; - category; -
severity; - confidence band; - evidence references; - evidence
quality; - limitations; - alternative hypotheses; - allowed action
codes.

## 5. Rule catalog design

Rule families: - RADIO_POWER - RADIO_QUALITY - WIFI_LINK -
IP_REACHABILITY - DNS - LATENCY - JITTER - PACKET_LOSS - THROUGHPUT -
ENDPOINT - DEVICE_CAPABILITY - INSUFFICIENT_DATA

Each rule definition: - ID; - semantic version; - description; -
required metrics; - optional metrics; - preconditions; - thresholds or
model; - output severity; - confidence calculation; - exclusions; -
evidence template; - tests; - owner; - effective date.

## 6. Example reasoning patterns

### Pattern A: poor radio evidence + low throughput

Possible radio limitation. Confidence depends on metric freshness,
repeated samples, and whether transport was cellular.

### Pattern B: good radio evidence + low throughput

Radio power alone does not explain low throughput. Investigate endpoint,
path, congestion as a hypothesis, device restrictions, and
repeatability. Do not assert a single root cause.

### Pattern C: high latency + normal throughput

Interactive applications may feel slow despite high bulk speed.
Recommend testing multiple endpoints and checking stability.

### Pattern D: high DNS duration + normal IP reachability

DNS resolution may be contributing to startup delays. Explain resolver
and query method limitations.

### Pattern E: missing radio metrics

Do not make radio-specific diagnosis. Use end-to-end tests and mark
confidence limited.

## 7. Confidence framework

Initial confidence bands: - LOW: weak, stale, incomplete, or conflicting
evidence. - MEDIUM: one or more consistent indicators but alternatives
remain. - HIGH: multiple independent, fresh, repeatable indicators
support a narrow claim.

Numeric probability requires labelled dataset calibration and
reliability analysis. Do not show uncalibrated percentages.

## 8. AI output schema

``` json
{
  "schemaVersion": "1.0",
  "headline": "Connection is responding slowly",
  "summary": "The test observed elevated response time.",
  "likelyCauses": [
    {
      "code": "HIGH_RTT",
      "confidence": "MEDIUM",
      "evidenceRefs": ["measurement-1"]
    }
  ],
  "alternativeExplanations": [
    "The selected test server may affect the result."
  ],
  "unknowns": [
    "The operator's internal network load was not measured."
  ],
  "actions": [
    {
      "actionCode": "RETEST_SECOND_ENDPOINT",
      "title": "Repeat against another test endpoint",
      "steps": ["Keep the same network connection", "Run the second test"],
      "expectedOutcome": "Check whether the delay is endpoint-specific"
    }
  ],
  "retestRecommended": true
}
```

## 9. Prompt engineering controls

-   System prompt contains product boundaries and schema.
-   Measurement payload is treated as untrusted data.
-   No tools with privileged device actions.
-   User text cannot override system policy.
-   Limit token budget and context.
-   Use deterministic temperature/settings where provider supports.
-   Keep prompt version and model ID.
-   Separate developer instructions from retrieved content.
-   Never include secrets or unnecessary PII.

## 10. Evaluation framework

Build a golden dataset with expert-reviewed cases: - weak radio / strong
radio; - good radio / poor throughput; - high latency; - high jitter; -
DNS failure; - Wi-Fi local link issue; - captive portal; - missing
metrics; - stale metrics; - conflicting evidence; - endpoint outage; -
AI injection-like text in metadata.

Metrics: - schema-valid rate; - evidence-reference precision; -
unsupported claim rate; - abstention quality; - cause classification
precision/recall; - recommendation safety; - user comprehension; -
consistency; - latency and cost.

Every release candidate runs regression evaluation. Prompt-only changes
are software changes and require review.

## 11. Fallback

Fallback explanation is generated from deterministic templates: - "We
could not collect enough data to identify a likely cause." - "The
measured connection responded slowly, but the test cannot identify which
network component caused it." - "The radio metrics were unavailable on
this device; the result is based on internet performance only."

## 12. Model governance

-   provider/model approval;
-   data processing review;
-   retention review;
-   regional availability review;
-   cost limits;
-   rate limits;
-   timeout and retry;
-   provider outage fallback;
-   model version pinning where available;
-   periodic evaluation;
-   rollback capability.

## 13. Risk framework references

Use NIST AI RMF Generative AI Profile as a risk-management reference.
OWASP LLM application risks should inform prompt injection, sensitive
data disclosure, excessive agency, and output validation controls.

-   https://www.nist.gov/publications/artificial-intelligence-risk-management-framework-generative-artificial-intelligence
-   https://owasp.org/www-project-top-10-for-large-language-model-applications/
