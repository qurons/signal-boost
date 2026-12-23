-- SignalBoost AI — V2 Crowd Intelligence Additive Schema (EPIC-09, ADR-005)
-- Strictly separates raw consented ingestion from the privacy-safe public read model
-- (SignalDoc/12_CROWD_GEO_INTELLIGENCE.md Sec 8).
--
-- Privacy invariants:
--   1. NO exact GPS coordinates (latitude/longitude), routes, or stable hardware IDs.
--   2. Raw ingestion enforces explicit consent_granted = TRUE.
--   3. Public read model exposes ONLY coarse spatial buckets, time buckets, and
--      sample_count_band (never exact counts, session_id, or contributor_bucket_hash).
--   4. Activation in production remains gated behind V2 Privacy Gate sign-off and
--      signalboost.crowd.upload-enabled=true.

CREATE TABLE crowd_contribution_raw (
    contribution_id         UUID PRIMARY KEY,
    session_id              VARCHAR(128) NOT NULL UNIQUE,
    contributor_bucket_hash VARCHAR(128) NOT NULL,
    coarse_cell_id          VARCHAR(64) NOT NULL,
    time_bucket             VARCHAR(64) NOT NULL,
    transport               VARCHAR(32) NOT NULL,
    radio_technology        VARCHAR(32),
    operator_code           VARCHAR(32),
    device_family           VARCHAR(128) NOT NULL,
    download_bps            BIGINT CHECK (download_bps IS NULL OR download_bps >= 0),
    upload_bps              BIGINT CHECK (upload_bps IS NULL OR upload_bps >= 0),
    latency_ms              DOUBLE PRECISION CHECK (latency_ms IS NULL OR latency_ms >= 0),
    method_version          VARCHAR(32) NOT NULL DEFAULT 'perf-1.0.0',
    consent_granted         BOOLEAN NOT NULL CHECK (consent_granted = TRUE),
    consent_policy_version  VARCHAR(32) NOT NULL,
    ingested_at             TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_crowd_raw_cohort
    ON crowd_contribution_raw (coarse_cell_id, time_bucket, transport, operator_code, method_version);

CREATE INDEX idx_crowd_raw_ingested_at
    ON crowd_contribution_raw (ingested_at);

-- Privacy-safe public read model (FR-CROWD-003, FR-CROWD-005).
-- Public map queries MUST target this table exclusively, never crowd_contribution_raw.
CREATE TABLE public_crowd_tile (
    tile_id                 UUID PRIMARY KEY,
    coarse_cell_id          VARCHAR(64) NOT NULL,
    time_bucket             VARCHAR(64) NOT NULL,
    transport               VARCHAR(32) NOT NULL,
    operator_code           VARCHAR(32),
    method_version          VARCHAR(32) NOT NULL,
    sample_count_band       VARCHAR(16) NOT NULL,
    median_download_mbps    DOUBLE PRECISION,
    p25_download_mbps       DOUBLE PRECISION,
    p75_download_mbps       DOUBLE PRECISION,
    median_upload_mbps      DOUBLE PRECISION,
    median_latency_ms       DOUBLE PRECISION,
    confidence_band         VARCHAR(16) NOT NULL,
    computed_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (coarse_cell_id, time_bucket, transport, operator_code, method_version)
);

CREATE INDEX idx_public_crowd_tile_lookup
    ON public_crowd_tile (coarse_cell_id, time_bucket, transport);
