# ADR-006: PostgreSQL as Primary Relational Store (PostGIS Deferred to V2)

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Architecture Owner
- **Date:** 2026-12-18

## Context
Backend data combines strongly relational entities (`account`, `device_profile`, `diagnostic_session`, `consent_record`, `retest_comparison`) with extensible semi-structured payloads (`metric_payload`, `quality_flags`, `evidence_refs`, `response_payload`).

## Decision
Use **PostgreSQL** as the single primary database for MVP, using typed columns for queryable dimensions and `JSONB` for extensible metadata payloads. Manage all schema changes with immutable forward-only migrations (Flyway or Liquibase — pick one at backend bootstrap). Defer **PostGIS** until V2 geospatial crowd aggregation is approved.

## Alternatives Considered
1. **NoSQL document database (MongoDB):** Rejected due to weaker relational integrity for consent/deletion workflows and foreign-key constraints.
2. **Separate time-series DB + relational DB in MVP:** Rejected as premature operational complexity.

## Consequences
- Strong ACID consistency, foreign keys, check constraints, and cursor pagination indexes (`(created_at, id)`).
- Strict expand/migrate/contract discipline for zero-downtime backward-compatible migrations.

## Risks & Mitigation
- *Risk:* Critical query fields buried in unindexed JSONB. *Mitigation:* Store high-value query dimensions (`transport`, `rat`, `ruleset_version`, `overall_status`, `download_bps`, `latency_ms`) in typed indexed columns.

## Migration
PostGIS extension enabled additively in V2 only if coarse geospatial queries require it.
