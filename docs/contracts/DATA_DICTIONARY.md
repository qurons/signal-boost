# SignalBoost AI — Versioned Data Dictionary

**Version:** 1.0.0  
**Source:** `SignalDoc/08_SDD_DATA_MODEL.md` (Section 7), `SignalDoc/14_SECURITY_PRIVACY.md`  
**Owner:** AG-10 (Data Engineer) / Privacy Owner  

| Entity.Field | Definition | Unit | Nullable | Source | Sensitivity | Retention | Permitted Purposes | Transformations | Owner |
|---|---|---|---|---|---|---|---|---|---|
| `account.auth_subject` | External OIDC subject identifier | none | YES | OIDC Provider | Personal | Account lifetime + deletion SLA | Auth, cloud history ownership | None (opaque string) | identity |
| `device_profile.device_family` | Coarse device family (no IMEI/IMSI/SSAID) | none | YES | Mobile App | Potentially identifying | Session/account lifetime | Capability & compatibility stats | Truncated/normalized model family | device |
| `device_profile.capability_version` | Version of platform capability probe profile | none | NO | Platform Adapter | Technical | Session lifetime | Interpreting unavailable metrics | None | device |
| `diagnostic_session.client_session_id` | Client-generated idempotency UUID | none | NO | Mobile App | Technical | Session lifetime | Deduplication | None | diagnostics |
| `diagnostic_session.ruleset_version` | Semantic version of deterministic rule set | none | NO | Rules Engine | Technical | Session lifetime | Auditability & reproducibility | None | rules |
| `network_snapshot.metric_payload` | Array of canonical `MetricValue` records (raw + numeric + unit + source + availability + quality) | per metric (`dBm`, `dB`, `Mbps`, `MHz`, etc.) | NO | Platform Adapter | Technical telemetry | Local-first; cloud only if opted in | Diagnosis, Professional Mode | Raw preserved; normalized tagged | diagnostics |
| `performance_measurement.download_bps` | Application-level download goodput | bits/sec | YES | Measurement Engine | Technical telemetry | Local-first; cloud if opted in | Throughput diagnosis & trends | `delivered_bits / interval_s` | performance |
| `performance_measurement.upload_bps` | Application-level upload goodput | bits/sec | YES | Measurement Engine | Technical telemetry | Local-first; cloud if opted in | Throughput diagnosis & trends | `delivered_bits / interval_s` | performance |
| `performance_measurement.latency_ms` | Median RTT to documented test endpoint | ms | YES | Measurement Engine | Technical telemetry | Local-first; cloud if opted in | Latency diagnosis | Median over RTT samples | performance |
| `performance_measurement.jitter_ms` | Consecutive absolute RTT delta variation | ms | YES | Measurement Engine | Technical telemetry | Local-first; cloud if opted in | Stability diagnosis | `mean(|rtt_i - rtt_{i-1}|)` | performance |
| `performance_measurement.dns_duration_ms` | Resolution duration for non-personal probe hostname | ms | YES | Measurement Engine | Technical telemetry | Local-first; cloud if opted in | DNS diagnosis (never user browsing) | End - Start monotonic clock | performance |
| `diagnostic_finding.evidence_refs` | List of metric/measurement IDs backing the finding | none | NO | Deterministic Rules | Technical | Session lifetime | Evidence Graph, AI validation | None | diagnostics |
| `ai_explanation.response_payload` | Schema-validated JSON explanation or deterministic fallback | none | NO | AI Module | Potentially sensitive (PII-redacted) | Session lifetime (retention TBD by Legal) | User explanation audit | PII redacted before LLM | ai |
| `consent_record.purpose_code` | Granular user consent purpose | none | NO | Consent Module | Legal / Audit | Audit retention (TBD by Legal) | Compliance & opt-in enforcement | None | consent |

> **Pending Legal/Business Sign-off:** Exact numeric retention durations (days) per category require jurisdiction-specific legal approval before Gate G4 (`SignalDoc/08_SDD_DATA_MODEL.md` Section 6).
