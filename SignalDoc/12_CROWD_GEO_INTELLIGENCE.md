# SignalBoost AI --- Crowd Network Intelligence & Geospatial Data Specification

## 1. Purpose

Create a long-term network-experience intelligence asset from consented
measurements without exposing individual users' locations, routines, or
routes.

This is not an MVP dependency. Do not build public maps before privacy,
data quality, and sample adequacy are approved.

## 2. Product value

Potential outputs: - aggregated network experience by coarse area; -
quality distribution by time window; - operator comparison where samples
are sufficient; - indoor/outdoor context if user voluntarily supplies
it; - 4G/5G experience distribution; - trend over time; - confidence and
sample-size labels.

## 3. Data collection boundary

Upload only: - minimum network metrics required; - coarse spatial bucket
or no location; - broad time bucket; - network technology; - operator
category/identifier only if reliably and lawfully available; - device
capability family, not stable device ID; - consent version; -
measurement method version.

Do not upload: - exact GPS by default; - continuous route; - personal
contacts; - browsing/DNS history; - stable hardware identifiers; -
precise home/work inference; - raw user-entered free text unless
separately reviewed.

## 4. Consent

-   crowd participation default OFF;
-   separate from account and crash analytics consent;
-   plain-language purpose;
-   preview of data categories;
-   withdrawal action;
-   withdrawal timestamp and policy version;
-   no dark patterns;
-   no functionality penalty for declining.

## 5. Spatial aggregation

Potential methods: - fixed grid cells; - geohash truncation; - H3 cells
at an approved resolution; - administrative area aggregation.

Resolution must be chosen through privacy risk analysis and
sample-density testing, not convenience. Sparse areas should be
suppressed or merged to a larger region.

## 6. Minimum sample threshold

Public aggregates require: - minimum distinct contributors; - minimum
independent sessions; - time window; - outlier handling; - device
diversity checks; - no single contributor dominance.

Thresholds are not universal constants. Select them with privacy and
statistical review. Suppress small cohorts.

## 7. Statistical quality

For each aggregate display: - sample count band, not necessarily exact
count; - time range; - median and percentile range; - confidence/quality
grade; - freshness; - method version; - device mix warning; - selection
bias warning.

Avoid ranking operators where sample distribution is biased or sample
count is inadequate.

## 8. Data pipeline

``` mermaid
flowchart LR
  App --> ConsentCheck
  ConsentCheck --> Ingest
  Ingest --> Validate
  Validate --> Minimize
  Minimize --> SpatialBucket
  SpatialBucket --> QualityFilter
  QualityFilter --> Aggregate
  Aggregate --> PrivacyThreshold
  PrivacyThreshold --> PublicReadModel
  PrivacyThreshold --> InternalAnalytics
```

Raw ingestion and public read models must be separate. Public map never
queries raw event rows.

## 9. Geospatial storage

PostGIS can support aggregation and region queries. Avoid storing exact
coordinates unless a specific approved purpose requires them. If exact
coordinates are briefly processed to derive a coarse cell, delete the
precise input promptly and document that lifecycle.

## 10. Anti-abuse and data quality

-   rate-limit submissions;
-   detect impossible speed/coordinate jumps;
-   detect replay/duplicate session IDs;
-   flag suspicious measurement patterns;
-   do not over-trust device-reported metadata;
-   quality-score samples;
-   avoid hard bans based only on noisy heuristics;
-   maintain auditability.

## 11. Privacy threat scenarios

-   home/work inference from repeated samples;
-   sparse cell revealing a contributor;
-   operator/SIM plus timestamp identifying a person;
-   route reconstruction;
-   device fingerprinting;
-   public query differencing to isolate a single sample.

Mitigations: - coarse time and spatial buckets; - k-anonymity-like
minimum sample thresholds; - query limits; - suppression; -
aggregation; - data minimization; - deletion and retention policy; -
privacy review before launch.

## 12. Governance

Crowd Intelligence requires separate approval: - Product Owner; -
Privacy Owner; - Security Owner; - Data Science/Statistics Owner; -
Legal review where required.

Do not launch merely because the data pipeline works.
