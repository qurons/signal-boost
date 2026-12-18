# SignalBoost AI --- Software Design Description (SDD) & Data Model

## 1. Domain design

### Aggregate roots

-   DiagnosticSession.
-   UserAccount (optional for anonymous MVP).
-   ConsentProfile.
-   DeviceProfile.
-   ReportExportJob.

### Value objects

-   MetricValue.
-   MeasurementQuality.
-   AvailabilityStatus.
-   NetworkTransport.
-   RadioTechnology.
-   TestEndpoint.
-   DiagnosticEvidence.
-   ConfidenceAssessment.
-   RuleVersion.

## 2. Canonical data contract

``` kotlin
data class MetricValue(
    val code: String,
    val rawValue: String?,
    val numericValue: Double?,
    val unit: String?,
    val source: String,
    val observedAt: Instant?,
    val collectedAt: Instant,
    val availability: AvailabilityStatus,
    val quality: Set<QualityFlag>
)

data class NetworkSnapshot(
    val snapshotId: String,
    val sessionId: String,
    val platform: Platform,
    val transport: NetworkTransport,
    val radioTechnology: RadioTechnology?,
    val metrics: List<MetricValue>,
    val deviceCapabilityProfileId: String,
    val capturedAt: Instant
)
```

Raw values are preserved because vendor/platform mappings may change.
Normalized values must include conversion/version metadata.

## 3. Suggested PostgreSQL schema

### `account`

-   id UUID PK
-   auth_subject VARCHAR UNIQUE NULL
-   status VARCHAR
-   created_at TIMESTAMPTZ
-   deleted_at TIMESTAMPTZ NULL

### `device_profile`

-   id UUID PK
-   account_id UUID NULL FK
-   platform VARCHAR
-   os_version VARCHAR
-   app_version VARCHAR
-   device_family VARCHAR NULL
-   capability_version VARCHAR
-   created_at TIMESTAMPTZ

Avoid stable hardware identifiers. Use random app-scoped IDs if needed.

### `diagnostic_session`

-   id UUID PK
-   account_id UUID NULL
-   device_profile_id UUID FK
-   client_session_id UUID
-   started_at TIMESTAMPTZ
-   completed_at TIMESTAMPTZ NULL
-   transport VARCHAR
-   status VARCHAR
-   ruleset_version VARCHAR
-   scoring_version VARCHAR
-   overall_status VARCHAR
-   confidence_band VARCHAR
-   created_at TIMESTAMPTZ

### `network_snapshot`

-   id UUID PK
-   session_id UUID FK
-   captured_at TIMESTAMPTZ
-   transport VARCHAR
-   rat VARCHAR NULL
-   metric_payload JSONB
-   capability_payload JSONB
-   quality_payload JSONB

Use typed columns for high-value query dimensions and JSONB for
extensible low-frequency fields. Do not put all critical query data into
unindexed JSON.

### `performance_measurement`

-   id UUID PK
-   session_id UUID FK
-   test_method_version VARCHAR
-   endpoint_id VARCHAR
-   protocol VARCHAR
-   started_at TIMESTAMPTZ
-   completed_at TIMESTAMPTZ
-   download_bps BIGINT NULL
-   upload_bps BIGINT NULL
-   latency_ms NUMERIC NULL
-   jitter_ms NUMERIC NULL
-   packet_loss_ratio NUMERIC NULL
-   dns_duration_ms NUMERIC NULL
-   bytes_downloaded BIGINT
-   bytes_uploaded BIGINT
-   status VARCHAR
-   quality_flags JSONB

### `diagnostic_finding`

-   id UUID PK
-   session_id UUID FK
-   rule_id VARCHAR
-   rule_version VARCHAR
-   category VARCHAR
-   severity VARCHAR
-   confidence_band VARCHAR
-   evidence_refs JSONB
-   limitations JSONB
-   created_at TIMESTAMPTZ

### `recommendation`

-   id UUID PK
-   finding_id UUID FK
-   action_code VARCHAR
-   content_version VARCHAR
-   status VARCHAR
-   created_at TIMESTAMPTZ

### `retest_comparison`

-   id UUID PK
-   baseline_session_id UUID FK
-   retest_session_id UUID FK
-   method_comparability VARCHAR
-   delta_payload JSONB
-   outcome VARCHAR
-   created_at TIMESTAMPTZ

### `ai_explanation`

-   id UUID PK
-   session_id UUID FK
-   provider VARCHAR
-   model_id VARCHAR
-   prompt_version VARCHAR
-   schema_version VARCHAR
-   response_payload JSONB
-   validation_status VARCHAR
-   fallback_used BOOLEAN
-   created_at TIMESTAMPTZ

### `consent_record`

-   id UUID PK
-   account_id UUID NULL
-   anonymous_install_id UUID NULL
-   purpose_code VARCHAR
-   policy_version VARCHAR
-   granted BOOLEAN
-   recorded_at TIMESTAMPTZ
-   withdrawn_at TIMESTAMPTZ NULL

## 4. Data integrity

-   FK constraints for session relationships.
-   Unique idempotency key for client submission.
-   Check constraints for ranges where meaningful.
-   No silent truncation of timestamps/metric precision.
-   Store units explicitly.
-   All server timestamps UTC.
-   Raw data and derived data distinguishable.
-   Rule version and method version required.
-   Schema migrations are additive first; destructive changes deferred.

## 5. Indexes

-   session(account_id, started_at DESC)
-   snapshot(session_id, captured_at)
-   performance(session_id, started_at)
-   finding(session_id, category)
-   consent(account_id, purpose_code, recorded_at DESC)
-   device(platform, capability_version)

## 6. Retention and deletion

Define separate retention schedules for: - account/profile; -
user-visible history; - raw measurements; - aggregated statistics; - AI
provider request metadata; - security audit events; - billing records.

Exact durations require legal, business, and operational approval. A
deletion workflow must cover primary DB, object storage, derived caches,
and eligible downstream systems. Backups expire under documented backup
retention; deletion semantics must be explained accurately.

## 7. Data dictionary

Maintain a versioned dictionary with: - field name; - definition; -
unit; - nullable rules; - source; - sensitivity classification; -
retention; - permitted purposes; - transformations; - owner.

## 8. Migrations

-   Use Flyway or Liquibase, not both in one service without clear need.
-   Migration files immutable after release.
-   CI creates clean DB and upgrades from prior supported version.
-   Backward-compatible expand/migrate/contract.
-   Production rollback strategy documented.
