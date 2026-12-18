-- SignalBoost AI — PostgreSQL Initial Schema (V1)
-- Source: SignalDoc/08_SDD_DATA_MODEL.md
-- Rules:
--   - All timestamps are UTC TIMESTAMPTZ.
--   - Additive, backward-compatible migrations only; immutable after release.
--   - No stable hardware identifiers stored.
--   - PostGIS deferred until V2 Crowd Geo Intelligence gate.

CREATE TABLE account (
    id              UUID PRIMARY KEY,
    auth_subject    VARCHAR(255) UNIQUE,
    status          VARCHAR(32) NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DELETION_REQUESTED', 'DELETED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at      TIMESTAMPTZ
);

CREATE TABLE device_profile (
    id                  UUID PRIMARY KEY,
    account_id          UUID REFERENCES account(id) ON DELETE SET NULL,
    platform            VARCHAR(16) NOT NULL CHECK (platform IN ('ANDROID', 'IOS')),
    os_version          VARCHAR(64) NOT NULL,
    app_version         VARCHAR(32) NOT NULL,
    device_family       VARCHAR(128),
    capability_version  VARCHAR(64) NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE diagnostic_session (
    id                  UUID PRIMARY KEY,
    account_id          UUID REFERENCES account(id) ON DELETE SET NULL,
    device_profile_id   UUID NOT NULL REFERENCES device_profile(id),
    client_session_id   UUID NOT NULL,
    started_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ,
    transport           VARCHAR(32) NOT NULL,
    status              VARCHAR(32) NOT NULL CHECK (status IN ('CREATED', 'IN_PROGRESS', 'COMPLETED', 'PARTIAL', 'FAILED')),
    ruleset_version     VARCHAR(32) NOT NULL,
    scoring_version     VARCHAR(32) NOT NULL,
    overall_status      VARCHAR(32) NOT NULL DEFAULT 'INSUFFICIENT_EVIDENCE',
    confidence_band     VARCHAR(16) NOT NULL DEFAULT 'LOW' CHECK (confidence_band IN ('LOW', 'MEDIUM', 'HIGH')),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_diagnostic_session_device_client UNIQUE (device_profile_id, client_session_id)
);

CREATE TABLE network_snapshot (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    captured_at         TIMESTAMPTZ NOT NULL,
    transport           VARCHAR(32) NOT NULL,
    rat                 VARCHAR(32),
    metric_payload      JSONB NOT NULL,
    capability_payload  JSONB NOT NULL,
    quality_payload     JSONB NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE performance_measurement (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    test_method_version VARCHAR(32) NOT NULL,
    endpoint_id         VARCHAR(128) NOT NULL,
    endpoint_region     VARCHAR(64) NOT NULL,
    protocol            VARCHAR(32) NOT NULL,
    started_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ NOT NULL,
    download_bps        BIGINT CHECK (download_bps IS NULL OR download_bps >= 0),
    upload_bps          BIGINT CHECK (upload_bps IS NULL OR upload_bps >= 0),
    latency_ms          NUMERIC(10, 3) CHECK (latency_ms IS NULL OR latency_ms >= 0),
    jitter_ms           NUMERIC(10, 3) CHECK (jitter_ms IS NULL OR jitter_ms >= 0),
    packet_loss_ratio   NUMERIC(6, 5) CHECK (packet_loss_ratio IS NULL OR (packet_loss_ratio >= 0 AND packet_loss_ratio <= 1)),
    dns_duration_ms     NUMERIC(10, 3) CHECK (dns_duration_ms IS NULL OR dns_duration_ms >= 0),
    bytes_downloaded    BIGINT NOT NULL DEFAULT 0 CHECK (bytes_downloaded >= 0),
    bytes_uploaded      BIGINT NOT NULL DEFAULT 0 CHECK (bytes_uploaded >= 0),
    status              VARCHAR(32) NOT NULL CHECK (status IN ('COMPLETED', 'PARTIAL', 'CANCELLED', 'FAILED', 'TIMEOUT')),
    quality_flags       JSONB NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_perf_time_order CHECK (completed_at >= started_at)
);

CREATE TABLE diagnostic_finding (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    rule_id             VARCHAR(64) NOT NULL,
    rule_version        VARCHAR(32) NOT NULL,
    category            VARCHAR(64) NOT NULL,
    severity            VARCHAR(16) NOT NULL CHECK (severity IN ('INFO', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL')),
    confidence_band     VARCHAR(16) NOT NULL CHECK (confidence_band IN ('LOW', 'MEDIUM', 'HIGH')),
    evidence_refs       JSONB NOT NULL,
    limitations         JSONB NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE recommendation (
    id                  UUID PRIMARY KEY,
    finding_id          UUID NOT NULL REFERENCES diagnostic_finding(id) ON DELETE CASCADE,
    action_code         VARCHAR(64) NOT NULL,
    content_version     VARCHAR(32) NOT NULL,
    status              VARCHAR(32) NOT NULL CHECK (status IN ('SUGGESTED', 'ACKNOWLEDGED', 'COMPLETED', 'DISMISSED')),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE retest_comparison (
    id                      UUID PRIMARY KEY,
    baseline_session_id     UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    retest_session_id       UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    method_comparability    VARCHAR(32) NOT NULL CHECK (method_comparability IN ('COMPARABLE', 'PARTIALLY_COMPARABLE', 'NOT_COMPARABLE')),
    delta_payload           JSONB NOT NULL,
    outcome                 VARCHAR(32) NOT NULL CHECK (outcome IN ('IMPROVED', 'UNCHANGED', 'DEGRADED', 'INCONCLUSIVE')),
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_retest_distinct_sessions CHECK (baseline_session_id <> retest_session_id)
);

CREATE TABLE ai_explanation (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES diagnostic_session(id) ON DELETE CASCADE,
    provider            VARCHAR(64),
    model_id            VARCHAR(128),
    prompt_version      VARCHAR(32),
    schema_version      VARCHAR(16) NOT NULL,
    response_payload    JSONB NOT NULL,
    validation_status   VARCHAR(32) NOT NULL CHECK (validation_status IN ('VALID', 'FALLBACK_PROVIDER_ERROR', 'FALLBACK_SCHEMA_INVALID', 'FALLBACK_UNSUPPORTED_CLAIM', 'FALLBACK_OFFLINE')),
    fallback_used       BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE consent_record (
    id                      UUID PRIMARY KEY,
    account_id              UUID REFERENCES account(id) ON DELETE CASCADE,
    anonymous_install_id    UUID,
    purpose_code            VARCHAR(64) NOT NULL CHECK (purpose_code IN ('LOCAL_DIAGNOSTICS', 'CLOUD_HISTORY_SYNC', 'AI_EXTERNAL_EXPLANATION', 'CROWD_TELEMETRY', 'OPTIONAL_ANALYTICS')),
    policy_version          VARCHAR(32) NOT NULL,
    granted                 BOOLEAN NOT NULL,
    recorded_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    withdrawn_at            TIMESTAMPTZ,
    CONSTRAINT chk_consent_subject CHECK (account_id IS NOT NULL OR anonymous_install_id IS NOT NULL)
);

-- Indexes (SignalDoc/08_SDD_DATA_MODEL.md Section 5 + cursor pagination)
CREATE INDEX idx_session_account_started ON diagnostic_session (account_id, started_at DESC);
CREATE INDEX idx_session_cursor_pagination ON diagnostic_session (created_at DESC, id DESC);
CREATE INDEX idx_snapshot_session_captured ON network_snapshot (session_id, captured_at);
CREATE INDEX idx_perf_session_started ON performance_measurement (session_id, started_at);
CREATE INDEX idx_finding_session_category ON diagnostic_finding (session_id, category);
CREATE INDEX idx_consent_account_purpose ON consent_record (account_id, purpose_code, recorded_at DESC);
CREATE INDEX idx_consent_anon_purpose ON consent_record (anonymous_install_id, purpose_code, recorded_at DESC);
CREATE INDEX idx_device_platform_cap ON device_profile (platform, capability_version);
