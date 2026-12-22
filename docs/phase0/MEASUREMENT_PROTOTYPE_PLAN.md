# Phase 0 (`SBA-0005` & `SBA-0006`) — Network Measurement Prototype & Budget Plan

**Method Version:** `perf-1.0.0`  
**Owner:** AG-12 (Measurement Engineer) / AG-05 (Android Platform Engineer) / AG-14 (QA)  
**Sources:** `SignalDoc/11_MEASUREMENT_METHODOLOGY.md`, `SignalDoc/04_NETWORK_DOMAIN_SPEC.md`, `docs/contracts/RULES_CATALOG_V1.md`, `docs/phase0/G0_FEASIBILITY_PLAN.md`  
**Implementation Module:** `:mobile:measurement` + `:shared:measurement-contracts`  
**Status:** PROTOTYPE_BASELINE_DONE 2026-12-22 (`SBA-0005` repeatability analyzer + local HTTP `K=10`/`K=5` evidence in `docs/phase0/evidence/SBA-0005_jvm_http_prototype.json`; `SBA-0006` hard byte-cap enforcement, `QUICK_HEALTH` profile, `BudgetComplianceAnalyzer`, and `Sba0006BudgetVerificationTest` in `:mobile:measurement`; physical device `REP-01..REP-04` & battery/`TrafficStats` benchmarks pending G0 device access)

> **Core Measurement Principle (M-Lab NDT):** Application-level throughput and latency are properties of the full end-to-end test path (device, OS, access link, core/peering, and test server), never a pure measurement of the radio link or operator alone.

---

## 1. Purpose & Scope

This plan defines the exact formulas, sampling protocols, bias controls, repeatability validation steps (`SBA-0005`), and battery/data budget targets (`SBA-0006`) required before Gate G0 exit and MVP active measurement release.

Every active measurement produces a canonical `PerformanceMeasurement` payload carrying:
- `testMethodVersion` (`perf-1.0.0`)
- `endpointId`, `endpointRegion`, `protocol`
- `startedAt`, `completedAt` (UTC ISO-8601)
- `bytesDownloaded`, `bytesUploaded` (exact observed bytes, even when cancelled/partial)
- `status` (`COMPLETED`, `PARTIAL`, `CANCELLED`, `FAILED`, `TIMEOUT`)
- `qualityFlags` (`VALID`, `PARTIAL`, `CANCELLED`, `TIMEOUT`, `ENDPOINT_UNHEALTHY`, `NETWORK_CHANGED`, `TRANSPORT_CHANGED`, `LOW_SAMPLE_COUNT`, `STALE_RADIO`)

---

## 2. Throughput Methodology (Application-Level Goodput)

### 2.1 Goodput Formula
SignalBoost AI reports **application-level goodput** in bits per second (`downloadBps`, `uploadBps`), never raw link-layer or theoretical radio rate:

```text
goodput_bps = floor((delivered_application_payload_bytes * 8) / active_measurement_duration_seconds)
```

Where:
- `delivered_application_payload_bytes` counts only verified application payload bytes received (download) or accepted (upload) **after** the warm-up window ends.
- `active_measurement_duration_seconds` is measured with a monotonic clock (`System.nanoTime()`), never wall-clock time, to avoid NTP/clock-jump distortion.

### 2.2 Warm-Up, Bounds & Stream Disclosure
| Parameter | Prototype Baseline (`perf-1.0.0`) | Rationale |
|---|---|---|
| Warm-up discard period | `1,000 ms` (or initial slow-start chunk excluded from steady-state goodput) | Reduces TCP slow-start and TLS handshake skew while still counting total bytes toward data usage disclosure. |
| Active steady-state window | `5,000 ms` target (`8,000 ms` hard timeout per direction) | Short enough to avoid saturating metered mobile links or heating the handset. |
| Stream concurrency | `1` stream (single HTTPS stream baseline); recorded explicitly in metadata | Single-stream and multi-stream tests measure different congestion behavior and must never be compared as equivalent. |
| Protocol | `HTTPS` (TLS 1.2+/1.3 over TCP) | Standard encrypted transport compatible with mobile carriers and firewalls without privileged sockets. |
| Sample interval | `250 ms` progress buckets | Supports responsive UI progress updates and cancellation checkpoints. |

### 2.3 Diagnostic Rule Coupling
- `R-THR-001` (`LOW_THROUGHPUT`) triggers only when `!CANCELLED` and `!TRANSPORT_CHANGED` and (`downloadBps < 5_000_000` or `uploadBps < 1_000_000`).
- If the active transport changes mid-transfer (e.g., Wi-Fi -> Cellular handover), the run is marked `PARTIAL` with `TRANSPORT_CHANGED` and excluded from definitive root-cause claims (`GOLD-010`).

---

## 3. Latency (RTT Distribution Sampling)

### 3.1 Sampling Design
- **Probe transport:** Lightweight `HTTPS` HEAD/echo requests over a warmed connection (or documented TCP connect probe where applicable), recording exact `protocol` and `endpointRegion`.
- **Sample count:** Target `N = 10` sequential samples per run.
  - Minimum `N >= 5` valid samples required for `R-LAT-001` (`HIGH_RTT`, threshold `medianRttMs >= 150 ms`).
  - Minimum `N >= 10` valid samples required for `R-JIT-001` (`HIGH_JITTER`).
  - Fewer than required valid samples MUST add `LOW_SAMPLE_COUNT` to `qualityFlags`.
- **Inter-probe spacing:** `150 ms` between probe completions to avoid self-queuing burst artifacts.
- **Per-probe timeout:** `2,500 ms` (timed-out probes are counted explicitly and do not fabricate a `0 ms` or sentinel RTT).

### 3.2 Reported Distribution Statistics
A single ping is never treated as a latency profile. The measurement engine records:
- **Median (`p50`)** — primary `latencyMs` field used by deterministic rules (robust against single-packet GC/radio paging spikes).
- **Spread metrics** — `min`, `p90`/`p95`, `max`, `sampleCount`, `timeoutCount`.
- Raw per-probe RTT samples are retained in local session diagnostics when feasible for Pro Mode inspection.

---

## 4. Jitter (`CONSECUTIVE_ABS_DIFF_MEAN`)

### 4.1 Explicit Formula
Every non-null `jitterMs` value MUST record `jitterMethod = "CONSECUTIVE_ABS_DIFF_MEAN"` and follow:

```text
Given an ordered sequence of N valid RTT samples [rtt_1, rtt_2, ..., rtt_N] (N >= 2):

jitter_ms = (1 / (N - 1)) * SUM_{i=2..N} |rtt_i - rtt_{i-1}|
```

### 4.2 Guardrails
- Requires `N >= 10` valid sequential RTT samples for `R-JIT-001` (`jitterMs >= 30 ms`).
- If `N < 2`, `jitterMs` MUST be `null` (never `0.0`).
- If `2 <= N < 10`, `jitterMs` may be computed for informational display but MUST carry `LOW_SAMPLE_COUNT` and MUST NOT trigger `HIGH_JITTER`.
- Standard deviation of RTT samples is **never** labeled as standardized RFC-3550 jitter without explicitly naming the method.

---

## 5. Packet Loss Caveats

- Standard Android/iOS unprivileged `HTTPS`/`TCP` probes cannot directly observe end-to-end IP packet loss; TCP retransmissions manifest as latency spikes or throughput dips rather than direct packet loss ratios.
- Therefore, in `perf-1.0.0` (HTTPS-only baseline), `packetLossRatio` MUST remain `null` and `packetLossMethod` MUST remain `null` (never reported as `0.0`).
- Only when an explicit packet-based probe (UDP echo or ICMP with known packet count `M` and timeout) is executed may `packetLossRatio = lost / M` be populated alongside explicit `packetLossMethod` (e.g., `UDP_ECHO_20PKT_2000MS`) and statistical-uncertainty caveats for small `M`.

---

## 6. DNS Timing Methodology & Caveats

### 6.1 Probe Method
- Measure resolution duration (`dnsDurationMs`) using a controlled, non-user-identifying probe domain (e.g., `<nonce>.probe.signalboost.example` or configured canary host).
- **Strict Privacy Invariant:** Never inspect, log, or capture the user's personal browsing or unrelated OS DNS history.
- Record `dnsResolverPath` (`SYSTEM_DEFAULT`, `PRIVATE_DNS_DOT`, `CUSTOM_DOH`, or `UNKNOWN`), query type (`A`/`AAAA`), transport, response status/timeout, and cache freshness expectation (`COLD`, `WARM`, `UNKNOWN`).

### 6.2 Known Technical Caveats
1. **OS / Router Cache Skew (Warm vs Cold):** Standard `InetAddress.getAllByName()` may return cached entries in `< 2 ms` on repeat queries. A unique random nonce subdomain on a SignalBoost-controlled authoritative zone is required to force a true cold lookup through the configured recursive resolver.
2. **Private DNS (DoT) & VPN Overhead:** Android Private DNS (DNS-over-TLS) or active VPNs route lookups outside the ISP/carrier recursive resolver and incur initial TLS handshake latency; `dnsResolverPath` and active VPN transport flags MUST be surfaced so `R-DNS-001` (`dnsDurationMs >= 250 ms`) recommends `CHECK_PRIVATE_DNS_OR_VPN` rather than blaming the ISP unconditionally.
3. **Timeout vs Unreachable Network:** DNS timing MUST be paired with an IP-reachable check; DNS failure when `internetValidated == false` is an access-network outage (`R-ACC-001`), whereas DNS delay/timeout when direct endpoint RTT succeeds indicates `DNS_RESOLUTION_DELAY` (`R-DNS-001`).

---

## 7. Endpoint Selection, Health & Bias Control

### 7.1 Controlled Multi-Endpoint Strategy
- Maintain geographically distributed controlled endpoints configured via `/api/v1/app-config` (`activeMeasurementEndpoints[]` with `endpointId`, `region`, `protocol`, `baseUrl`, `healthy`).
- **Pre-test Health Check:** Probe `/health` (short timeout `<= 1,500 ms`) before starting payload transfer. If unhealthy, tag `ENDPOINT_UNHEALTHY`, fall back to a healthy secondary endpoint, and log endpoint failover metadata.
- **Two-Endpoint Bias Isolation:** Do not rely on a single "closest" server for root-cause claims. When local radio metrics look healthy but throughput or RTT is poor (Pattern B, `GOLD-002`), recommend `RETEST_SECOND_ENDPOINT` targeting an endpoint in a distinct peering/region path to separate local access bottlenecks from peering/endpoint anomalies (`R-END-001` vs `R-PATH-001`).

### 7.2 Retest Comparability Contract
`RetestComparisonEngine` enforces method comparability between baseline and retest sessions:
- `COMPARABLE`: Same `transport`, same `endpointId`, same `testMethodVersion`, and neither run has `CANCELLED` / `TRANSPORT_CHANGED` / `ENDPOINT_UNHEALTHY`.
- `PARTIALLY_COMPARABLE`: Same `transport` and valid runs, but `endpointId` or `testMethodVersion` differs (explicitly annotated in UI).
- `NOT_COMPARABLE`: `transport` changed (e.g., Cellular -> Wi-Fi) or either run was `CANCELLED` / `FAILED` / `TRANSPORT_CHANGED`.

---

## 8. Cancellation & Network Transition Handling

- **Cooperative Cancellation (`FR-PERF-008`, `NFR-PERF-002`):** Every phase (DNS, RTT, Download, Upload) checks coroutine cancellation and closes underlying sockets immediately on user cancel. Target cancellation-to-idle latency: **`< 500 ms`**.
- **Partial Accounting:** Cancelled or timed-out runs still record exact `bytesDownloaded` and `bytesUploaded` consumed prior to abort, mark `status = CANCELLED` (or `TIMEOUT`), and append the corresponding `QualityFlag`.
- **Mid-Test Transition Detection:** Android `ConnectivityManager.NetworkCallback` monitors active network/transport changes throughout the measurement window. Any default-network or transport switch appends `NETWORK_CHANGED` / `TRANSPORT_CHANGED` and downgrades the run to `PARTIAL`.

---

## 9. Repeatability Validation Protocol (`SBA-0005`)

Before exiting Gate G0, run the controlled repeatability suite across at least **2 physical Android devices**, **2 operators/Wi-Fi paths**, and **2 endpoints**:

1. **Fix Device & OS:** Record exact model, Android API/build, battery level (`> 40%`, not in Battery Saver), and thermal state.
2. **Fix Access Path:** Lock SIM/carrier/APN (or fixed Wi-Fi SSID and 2.4/5 GHz band); disable Wi-Fi auto-switch during cellular tests.
3. **Fix Position & Orientation:** Place handset stationary in one orientation on a non-metallic surface.
4. **Fix Method & Endpoint:** Use `perf-1.0.0` against the same `endpointId`.
5. **Capture Context:** Record UTC timestamp, off-peak vs peak window, and pre/post RF snapshot (`RSRP`, `RSRQ`, `SINR` or `WIFI_RSSI`).
6. **Execute `K = 10` Runs:** Space runs `45 s` apart to avoid self-induced bufferbloat and modem thermal throttling.
7. **Analyze Stability:** Compute **median**, **IQR (`p75 - p25`)**, **min/max**, and **relative spread (`IQR / median`)** for download goodput, upload goodput, median RTT, jitter, and DNS duration.
8. **Cross-Endpoint Bias Check:** Repeat `K = 5` runs on a second endpoint (`endpoint_B`) in the same session window and document delta.

### 9.1 Repeatability Evidence Recording Template

| Run Batch ID | Device / OS | Access Path (Carrier / Wi-Fi) | Endpoint ID & Region | Method Version | Runs (`K`) | Download Median (Mbps) / IQR | Upload Median (Mbps) / IQR | RTT Median (ms) / IQR | Jitter Median (ms) | DNS Median (ms) | Anomalies / Flags | Date (UTC) |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| `REP-JVM-01` | Windows JVM (JDK 21.0.9) | Local HTTP loopback (12 ms RTT sim) | `ep-local-primary` (`uz-central-sim`) | `perf-1.0.0` | 10 | 2048.0 / 0.0 | 97.75 / 28.58 | 13.74 / 0.25 | 0.71 | 0.022 | `VALID: 10` (0 errors) | 2026-12-22 |
| `REP-JVM-02` | Windows JVM (JDK 21.0.9) | Local HTTP loopback (45 ms RTT sim) | `ep-local-secondary` (`eu-central-sim`) | `perf-1.0.0` | 5 | 2048.0 / 0.0 | 146.29 / 77.58 | 46.58 / 0.16 | 0.66 | 0.017 | `VALID: 5` (bias `+32.85 ms` RTT) | 2026-12-22 |
| `REP-01` | *TBD (Pixel)* | *TBD (LTE/5G)* | *primary* | `perf-1.0.0` | 10 | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | — |
| `REP-02` | *TBD (Pixel)* | *TBD (LTE/5G)* | *secondary* | `perf-1.0.0` | 5 | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | — |
| `REP-03` | *TBD (Samsung)* | *TBD (Wi-Fi 5GHz)* | *primary* | `perf-1.0.0` | 10 | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | — |
| `REP-04` | *TBD (Xiaomi)* | *TBD (Dual SIM)* | *primary* | `perf-1.0.0` | 10 | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | *TBD* | — |
| `REP-SYN-01` | *synthetic unit fixture* | *n/a (analyzer math)* | `ep-uz-tashkent-01` | `perf-1.0.0` | 10 | 20.00 / 3.00 | *see fixture* | 40.0 / 3.0 | *see fixture* | *see fixture* | none | 2026-12-21 |

Synthetic analyzer fixture (not a device run): `docs/phase0/evidence/SBA-0005_repeatability_analyzer_fixture.json`.

---

## 10. Battery, Thermal & Data Consumption Budget Targets (`SBA-0006`)

### 10.1 Engineering Budget Targets (Pre-G0 Validation)
| Profile / Metric | Target Budget | Hard Guardrail / Enforcement |
|---|---|---|
| **Quick Health Check** (radio + DNS + RTT/jitter, no throughput) | `<= 0.25 MB` total, `<= 5 s` duration | Always safe on metered cellular plans. |
| **Standard Full Diagnosis** (radio + DNS + RTT/jitter + bounded DL/UL goodput) | `<= 15 MB` typical on moderate links; **`<= 40 MB` hard byte cap** on fast 5G/Wi-Fi; `<= 20 s` total active time | Pre-test disclosure UI (`FR-PERF-007`) displays estimated MB range before launch; byte-cap stops transfer early once steady-state goodput stabilizes. |
| **Active Battery Impact** (5 consecutive full diagnostic runs) | `<= 1.0%` battery delta on 4,000–5,000 mAh device | Measured via `adb shell dumpsys batterystats --reset` before batch and `dumpsys batterystats` after batch. |
| **Idle / Background Battery Drain (`NFR-BAT-001`)** | **`0.0%` app-attributed background drain** | Zero background polling services; zero `WorkManager` periodic radio scans; zero `ACCESS_BACKGROUND_LOCATION`. |
| **Thermal & UI Responsiveness (`NFR-PERF-001`)** | Zero ANRs, `< 5%` janky frames during active transfer, no thermal-throttling warning across 5 runs | All network/measurement work isolated on `Dispatchers.IO`; UI updates throttled to `<= 4 Hz`. |

### 10.2 `SBA-0006` Benchmark Execution Checklist
- [x] Software: enforce `hardByteCapBytes` (default 40 MB) in `PerformanceMeasurementEngine`; expose `MeasurementBudgetTargets` + `BudgetComplianceAnalyzer` (`:mobile:measurement`)
- [x] Software: `MeasurementConfig.QUICK_HEALTH` profile (no throughput; `<= 0.25 MB` disclosed payload budget, `<= 5 s`)
- [ ] Reset `batterystats` and record starting battery %, temperature, and `TrafficStats` UID counters.
- [x] Verify user-cancelled run stops socket within `< 500 ms` and stops byte growth (automated JVM HTTP verification in `Sba0006BudgetVerificationTest`; physical-device repeat pending `SBA-0002`).
- [x] Verify displayed pre-test MB range matches actual `bytesDownloaded + bytesUploaded` within disclosed bounds and stays within Quick (`<= 0.25 MB`) / Standard (`<= 15 MB`) budgets (`Sba0006BudgetVerificationTest`).
- [ ] Run 5 standard full diagnostics + 1 user-cancelled run on physical Android hardware (`dumpsys batterystats`).
- [ ] Record 30-minute background idle check confirming zero background radio/network wakeups.
- [ ] Log results into `docs/phase0/OEM_DEVICE_MATRIX.md` and present to Product & Architecture Owners for Gate G0 sign-off.
