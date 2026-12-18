# SignalBoost AI --- Operations, Incident & Support Runbook

## 1. Operational ownership

Each production component has: - primary owner; - backup owner; -
service dashboard; - alerts; - escalation contact; - rollback
procedure; - data classification.

## 2. Common incidents

### AI provider unavailable

1.  Confirm provider status and timeout rate.
2.  Check circuit breaker.
3.  Confirm deterministic fallback is active.
4.  Disable AI feature flag if necessary.
5.  Preserve local diagnosis.
6.  Record incident and cost/latency impact.

### Measurement endpoint degraded

1.  Check endpoint health and regional latency.
2.  Remove unhealthy endpoint from selection.
3.  Route to approved fallback.
4.  Mark results with endpoint-health flag.
5.  Do not combine incompatible test methods.
6.  Restore endpoint after validation.

### Database saturation

1.  Check connection pool and slow queries.
2.  Identify workload and high-cardinality query.
3.  Apply safe rate limit or workload reduction.
4.  Scale only after verifying bottleneck.
5.  Avoid destructive schema changes during incident.

### App crash regression

1.  Identify release/build and affected device/API families.
2.  Compare crash-free sessions.
3.  Roll back staged rollout or disable feature flag.
4.  Capture safe diagnostics.
5.  Reproduce on affected device.
6.  Publish fix and regression test.

### Consent/deletion pipeline failure

1.  Treat as privacy incident candidate.
2.  Stop affected collection/processing if needed.
3.  Verify consent state and queue backlog.
4.  Notify Privacy Owner.
5.  Reconcile records and downstream copies.
6.  Document user impact and remediation.

## 3. Severity

-   SEV1: confirmed large-scale sensitive data exposure, account
    compromise, or core service outage.
-   SEV2: major feature unavailable or material degradation.
-   SEV3: limited cohort/feature impact with workaround.
-   SEV4: minor issue or cosmetic defect.

Severity must be based on impact, not the number of alerts.

## 4. Incident record

-   incident ID;
-   detected time;
-   reporter;
-   affected service/version/region;
-   severity;
-   user impact;
-   data/privacy impact;
-   timeline;
-   mitigation;
-   root cause;
-   follow-up tasks;
-   owner;
-   closure approval.

## 5. Support diagnostics

Support staff must not ask users to disclose passwords, authentication
tokens, precise home/work location, or unrelated personal data.
Diagnostic exports must be reviewed for sensitive identifiers before
sharing.

## 6. Operational readiness checklist

-   dashboards exist;
-   alerts have owners;
-   runbooks tested;
-   rollback validated;
-   backups restored in a drill;
-   deletion workflow monitored;
-   AI fallback tested;
-   endpoint health monitored;
-   support escalation documented;
-   release approver assigned.
