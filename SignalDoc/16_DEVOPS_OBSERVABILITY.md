# SignalBoost AI --- DevOps, SRE, Logging & Observability

## 1. Environments

-   local;
-   CI ephemeral;
-   development;
-   staging;
-   production.

Separate credentials, databases, buckets, and telemetry destinations.
Production data is not copied into dev.

## 2. CI pipeline

``` text
Checkout
→ dependency lock/verification
→ format/lint
→ static analysis
→ unit tests
→ integration tests
→ API contract validation
→ SAST/secret/dependency scans
→ build app/backend
→ SBOM
→ sign artifacts
→ deploy staging
→ smoke tests
→ human release approval
```

## 3. Build governance

-   pinned dependencies;
-   reproducible builds where possible;
-   immutable container tags;
-   signed release artifacts;
-   versioned mobile app;
-   build provenance;
-   SBOM;
-   secret scanning;
-   release notes.

## 4. Structured logging

Example:

``` json
{
  "timestamp": "2026-12-18T10:30:00Z",
  "severity": "INFO",
  "service": "diagnostics",
  "environment": "production",
  "event.name": "diagnostic.completed",
  "correlation_id": "uuid",
  "session_id": "uuid",
  "duration_ms": 840,
  "ruleset_version": "1.0.0",
  "result": "PARTIAL"
}
```

## 5. Never log

-   access/refresh tokens;
-   passwords;
-   exact GPS coordinates;
-   full raw cell identifiers tied to user;
-   stable hardware IDs;
-   payment secrets;
-   unredacted AI prompts with personal information;
-   unrelated DNS/browser history.

## 6. Metrics

### Mobile

-   cold start duration;
-   crash-free sessions;
-   measurement completion rate;
-   metric unavailable rate by capability profile;
-   speed test cancellation;
-   local diagnosis duration;
-   battery impact.

### Backend

-   request rate;
-   p50/p95/p99 latency;
-   error rate;
-   DB pool utilization;
-   queue lag if used;
-   AI provider latency/failure/fallback;
-   export job duration;
-   deletion request completion.

### Product

-   first diagnosis completion;
-   recommendation engagement;
-   retest completion;
-   useful diagnosis rate;
-   feedback helpfulness;
-   D1/D7 retention;
-   premium conversion.

Avoid high-cardinality labels such as raw session IDs in metric
dimensions. Use traces/logs for per-session correlation.

## 7. Distributed tracing

Use OpenTelemetry trace context across: - mobile-to-API request where
safe; - API controller; - application use case; - DB call; - AI provider
call; - export job.

Do not place personal data in span attributes. Sample production traces
based on cost and sensitivity.

## 8. SLO design

Define SLOs after baseline. Candidate service indicators: - API
availability; - API p95 latency; - session submit success; - AI
explanation success including fallback; - history read success; -
deletion workflow success.

Do not define aggressive uptime targets before infrastructure and cost
model are known.

## 9. Alerts

-   API error budget burn;
-   database saturation;
-   AI provider outage/fallback spike;
-   speed-test endpoint health failure;
-   app crash regression;
-   storage growth;
-   deletion queue stuck;
-   consent write failure;
-   abnormal measurement ingestion.

## 10. Incident runbooks

Every alert has: - owner; - severity; - detection; - diagnosis steps; -
mitigation; - rollback; - customer impact assessment; - postmortem
template.

## 11. Backup and disaster recovery

-   encrypted backups;
-   restore tests;
-   RPO/RTO approved by business;
-   point-in-time recovery if supported;
-   object storage lifecycle;
-   migration recovery plan;
-   credential rotation plan.

## 12. References

-   OpenTelemetry mobile conventions:
    https://opentelemetry.io/docs/specs/semconv/mobile/
-   Semantic conventions: https://opentelemetry.io/docs/specs/semconv/
