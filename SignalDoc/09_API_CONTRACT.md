# SignalBoost AI --- API Contract & Integration Specification

## 1. API standards

-   Base path `/api/v1`.
-   REST/JSON over HTTPS.
-   OpenAPI is the contract source.
-   UTC ISO-8601 timestamps.
-   UUID IDs.
-   JSON camelCase.
-   Explicit nullable fields.
-   Versioned enums and schemas.
-   Pagination for list endpoints.
-   Idempotency for retryable writes.
-   Correlation ID in every response/error.

## 2. Authentication

MVP supports anonymous local use. Cloud sync and account features use
OIDC Authorization Code with PKCE. Mobile client secrets are never
embedded in app binaries.

Authorization checks are server-side. A client-supplied user ID is never
trusted as ownership proof.

## 3. Endpoint inventory

  Method   Path                                   Purpose
  -------- -------------------------------------- ---------------------------
  GET      `/api/v1/app-config`                   safe remote configuration
  GET      `/api/v1/capabilities`                 supported server features
  POST     `/api/v1/sessions`                     create diagnostic session
  POST     `/api/v1/sessions/{id}/snapshots`      submit snapshot
  POST     `/api/v1/sessions/{id}/measurements`   submit test result
  POST     `/api/v1/sessions/{id}/diagnose`       server-side diagnosis
  POST     `/api/v1/sessions/{id}/explanation`    AI explanation
  GET      `/api/v1/sessions/{id}`                session report
  GET      `/api/v1/sessions`                     paginated history
  POST     `/api/v1/sessions/{id}/comparison`     baseline/retest compare
  GET      `/api/v1/rules/metadata`               rule set version
  GET      `/api/v1/consents`                     consent state
  PUT      `/api/v1/consents/{purpose}`           set consent
  POST     `/api/v1/exports`                      create export job
  GET      `/api/v1/exports/{id}`                 export job status
  DELETE   `/api/v1/me/data`                      request deletion

## 4. Create session

Request:

``` json
{
  "clientSessionId": "uuid",
  "platform": "ANDROID",
  "appVersion": "1.0.0",
  "osVersion": "api-level-or-version",
  "transport": "CELLULAR",
  "radioTechnology": "LTE",
  "startedAt": "2026-12-18T10:30:00Z",
  "capabilityProfileVersion": "android-v1"
}
```

Response:

``` json
{
  "sessionId": "uuid",
  "status": "CREATED",
  "rulesetVersion": "rules-1.0.0",
  "correlationId": "uuid"
}
```

## 5. Submit snapshot

Request fields: - snapshotId; - capturedAt; - transport; - RAT; -
metrics array; - capability profile; - quality flags.

Server validates: - known metric code or controlled extension; - unit
compatibility; - numeric bounds; - timestamp skew; - payload size; -
session ownership; - idempotency.

## 6. Submit performance result

Must include: - measurement method version; - endpoint ID and region; -
protocol; - start/end times; - throughput; - latency; - jitter method; -
packet loss method; - bytes transferred; - status; - quality flags.

## 7. Diagnose response

``` json
{
  "sessionId": "uuid",
  "diagnosisVersion": "diag-1.0.0",
  "findings": [
    {
      "findingId": "uuid",
      "ruleId": "HIGH_LATENCY",
      "severity": "MEDIUM",
      "confidence": "MEDIUM",
      "evidenceRefs": ["measurement-id"],
      "limitations": ["The remote endpoint may affect the result"]
    }
  ],
  "overallStatus": "PARTIAL",
  "createdAt": "2026-12-18T10:35:00Z"
}
```

## 8. AI explanation response

Must validate against schema: - headline; - plainLanguageSummary; -
likelyCauses; - evidenceRefs; - alternativeExplanations; - unknowns; -
recommendedActions; - retestRecommended; - schemaVersion.

AI cannot introduce new evidence references.

## 9. Error envelope

``` json
{
  "error": {
    "code": "MEASUREMENT_INVALID",
    "messageKey": "error.measurement.invalid",
    "correlationId": "uuid",
    "retryable": false,
    "details": []
  }
}
```

Do not expose stack traces, SQL errors, provider credentials, or
internal hostnames.

## 10. Pagination

Use cursor pagination for potentially large histories. Stable sort by
`(createdAt, id)`. Avoid offset pagination for unbounded large tables.

## 11. API security

-   rate limits;
-   request body size caps;
-   schema validation;
-   authorization per resource;
-   replay/idempotency protection;
-   safe error messages;
-   audit sensitive admin operations;
-   signed export URLs with short expiry;
-   no API keys embedded in app.

## 12. Contract governance

Any API change requires: 1. OpenAPI update; 2. compatibility check; 3.
consumer/provider contract tests; 4. migration note; 5. versioning
decision; 6. mobile/backend release coordination.

The full OpenAPI YAML should be maintained in
`backend/openapi/openapi.yaml`; this document defines behavior and
conventions, not every generated schema detail.
