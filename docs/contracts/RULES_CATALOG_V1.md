# SignalBoost AI — Deterministic Diagnostic Rules Catalog (`rules-1.0.0`)

**Version:** `rules-1.0.0` | **Scoring Version:** `score-1.0.0` | **Effective:** 2026-12-18  
**Sources:** `SignalDoc/04_NETWORK_DOMAIN_SPEC.md`, `SignalDoc/10_AI_DIAGNOSTICS_SPEC.md`, `SignalDoc/11_MEASUREMENT_METHODOLOGY.md`

> **Core Invariant:** Deterministic rules are the sole source of diagnostic truth. Same input + same `rulesetVersion` MUST produce identical findings. Missing or `UNAVAILABLE` metrics are never substituted with `0`.

## 1. Initial Threshold Baseline (Pre-Calibration — Subject to G0/Beta Tuning)

| Rule ID | Rule Family | Hypothesis Category | Preconditions | Initial Trigger Condition | Base Severity | Allowed Action Codes |
|---|---|---|---|---|---|---|
| `R-ACC-001` | `IP_REACHABILITY` | `ACCESS_NETWORK_UNAVAILABLE` | `transport == NONE` OR `internetValidated == false` (not captive) | No active validated internet path | `HIGH` | `CHECK_AIRPLANE_AND_SIM`, `TOGGLE_MOBILE_DATA`, `RETEST_SAME_NETWORK` |
| `R-ACC-002` | `IP_REACHABILITY` | `ACCESS_NETWORK_UNAVAILABLE` | `captivePortalDetected == true` | Captive portal blocks general internet | `HIGH` | `COMPLETE_CAPTIVE_PORTAL_LOGIN`, `RETEST_SAME_NETWORK` |
| `R-RAD-001` | `RADIO_POWER` | `RADIO_POWER_LIMITATION` | `transport == CELLULAR`, fresh `LTE_RSRP` or `NR_SS_RSRP` (`AVAILABLE`, not `STALE_RADIO`) | `RSRP <= -110 dBm` | `HIGH` (`<= -115`), `MEDIUM` (`-115..-110`) | `MOVE_NEAR_WINDOW_OR_OUTDOORS`, `SWITCH_TO_WIFI_IF_AVAILABLE`, `RETEST_SAME_NETWORK` |
| `R-RAD-002` | `RADIO_QUALITY` | `RADIO_QUALITY_LIMITATION` | `transport == CELLULAR`, fresh `LTE_RSRQ`/`LTE_RSSNR`/`NR_SS_RSRQ`/`NR_SS_SINR` | `RSRQ <= -15 dB` OR `RSSNR/SS_SINR <= 0 dB` | `MEDIUM` | `MOVE_NEAR_WINDOW_OR_OUTDOORS`, `RETEST_SAME_NETWORK` |
| `R-WIFI-001` | `WIFI_LINK` | `WIFI_LINK_LIMITATION` | `transport == WIFI`, fresh `WIFI_RSSI` (`AVAILABLE`) | `WIFI_RSSI <= -75 dBm` | `HIGH` (`<= -82`), `MEDIUM` (`-82..-75`) | `MOVE_CLOSER_TO_ROUTER`, `TRY_5GHZ_OR_24GHZ_BAND`, `COMPARE_WITH_CELLULAR`, `RETEST_SAME_NETWORK` |
| `R-DNS-001` | `DNS` | `DNS_RESOLUTION_DELAY` | Valid DNS test (`status == COMPLETED` or `TIMEOUT`) | `dnsDurationMs >= 250 ms` OR DNS timeout while IP reachable | `MEDIUM` / `HIGH` | `RETEST_SAME_NETWORK`, `CHECK_PRIVATE_DNS_OR_VPN`, `COMPARE_WITH_CELLULAR` |
| `R-LAT-001` | `LATENCY` | `HIGH_RTT` | Valid RTT probe (`sampleCount >= 5`) | `medianRttMs >= 150 ms` | `MEDIUM` (`150..299`), `HIGH` (`>= 300`) | `RETEST_SECOND_ENDPOINT`, `CHECK_PRIVATE_DNS_OR_VPN`, `RETEST_SAME_NETWORK` |
| `R-JIT-001` | `JITTER` | `HIGH_JITTER` | Valid RTT sequence (`sampleCount >= 10`, consecutive delta method) | `jitterMs >= 30 ms` | `MEDIUM` | `MOVE_CLOSER_TO_ROUTER`, `RETEST_SECOND_ENDPOINT`, `RETEST_SAME_NETWORK` |
| `R-LOSS-001` | `PACKET_LOSS` | `OBSERVED_PACKET_LOSS` | Explicit packet-based probe with documented protocol & count | `packetLossRatio >= 0.02` (2%+) | `MEDIUM` (`2..5%`), `HIGH` (`> 5%`) | `RETEST_SECOND_ENDPOINT`, `COMPARE_WITH_CELLULAR`, `RETEST_SAME_NETWORK` |
| `R-THR-001` | `THROUGHPUT` | `LOW_THROUGHPUT` | Valid goodput test (`!CANCELLED`, `!TRANSPORT_CHANGED`) | `downloadBps < 5_000_000` (5 Mbps) OR `uploadBps < 1_000_000` (1 Mbps) | `MEDIUM` / `HIGH` | `RETEST_SECOND_ENDPOINT`, `RETEST_SAME_NETWORK`, `COMPARE_WITH_CELLULAR` |
| `R-PATH-001` | `ENDPOINT` | `TRANSPORT_PATH_LIMITATION_POSSIBLE` | Strong fresh radio (`RSRP >= -95 dBm` & `RSRQ >= -10 dB`, or `WIFI_RSSI >= -60 dBm`) AND `LOW_THROUGHPUT` | Good access radio but poor end-to-end throughput (Pattern B — conflicting evidence) | `MEDIUM` | `RETEST_SECOND_ENDPOINT`, `CHECK_PRIVATE_DNS_OR_VPN`, `RETEST_SAME_NETWORK` |
| `R-END-001` | `ENDPOINT` | `ENDPOINT_LIMITATION_POSSIBLE` | Measurement `ENDPOINT_UNHEALTHY` or healthy secondary endpoint contrasts degraded primary | Single-endpoint anomaly detected | `LOW` / `MEDIUM` | `RETEST_SECOND_ENDPOINT`, `RETEST_SAME_NETWORK` |
| `R-CAP-001` | `DEVICE_CAPABILITY` | `DEVICE_OR_OS_LIMITATION` | All radio metrics `PERMISSION_REQUIRED` / `OS_RESTRICTED` / `DEVICE_UNSUPPORTED` | Radio layer not observable on this device/OS/permission state (Pattern E) | `INFO` | `REVIEW_OPTIONAL_PERMISSIONS`, `RETEST_SAME_NETWORK` |
| `R-INS-001` | `INSUFFICIENT_DATA` | `INSUFFICIENT_EVIDENCE` | No valid performance measurement AND no fresh radio metrics (or all tests `CANCELLED`/`STALE`) | Cannot establish any root cause honestly | `INFO` | `RETEST_SAME_NETWORK`, `REVIEW_OPTIONAL_PERMISSIONS` |

## 2. Confidence Band Calculation Rules

- **HIGH:** Multiple independent, fresh, `VALID` indicators across the relevant layer(s) agree, with no `STALE_RADIO`, `TRANSPORT_CHANGED`, or conflicting hypotheses.
- **MEDIUM:** At least one fresh `VALID` indicator triggers a narrow rule, while alternative path/endpoint explanations remain possible.
- **LOW:** Partial data, `STALE_RADIO`, `LOW_SAMPLE_COUNT`, `NETWORK_CHANGED`, missing radio layer (`OS_RESTRICTED`/`PERMISSION_REQUIRED`), or conflicting evidence (e.g., Pattern B).

> Never output uncalibrated numeric probabilities (e.g. "83% chance").

## 3. Approved Action Code Allowlist (`actions-1.0.0`)

LLM output MUST only select `actionCode` values from this allowlist (enforced programmatically):
- `RETEST_SAME_NETWORK`
- `RETEST_SECOND_ENDPOINT`
- `MOVE_NEAR_WINDOW_OR_OUTDOORS`
- `MOVE_CLOSER_TO_ROUTER`
- `TRY_5GHZ_OR_24GHZ_BAND`
- `SWITCH_TO_WIFI_IF_AVAILABLE`
- `COMPARE_WITH_CELLULAR`
- `CHECK_AIRPLANE_AND_SIM`
- `TOGGLE_MOBILE_DATA`
- `COMPLETE_CAPTIVE_PORTAL_LOGIN`
- `CHECK_PRIVATE_DNS_OR_VPN`
- `REVIEW_OPTIONAL_PERMISSIONS`

## 4. Deterministic Fallback Explanation Templates (`fallback-1.0.0`)

Used whenever offline, AI feature flag disabled, provider timeout/error, JSON schema failure, or unsupported claim detected:
- `INSUFFICIENT_EVIDENCE`: *"We could not collect enough reliable data to identify a likely cause. Please run another test when ready."*
- `HIGH_RTT` / `LOW_THROUGHPUT` without radio evidence: *"Radio metrics were unavailable on this device or permission state; this result is based on end-to-end internet performance only and cannot isolate which network component caused the slowdown."*
- `TRANSPORT_PATH_LIMITATION_POSSIBLE` (Pattern B): *"Local signal metrics appear adequate, yet end-to-end speed was low. Signal strength alone does not explain the slowdown; the path, test server, or network load may be contributing."*
- `RADIO_POWER_LIMITATION` / `RADIO_QUALITY_LIMITATION`: *"Measured cellular radio metrics were weak or noisy during this test, which is consistent with coverage or interference limitations. Moving to a different spot and retesting can verify whether this helps."*
- `WIFI_LINK_LIMITATION`: *"Your local Wi-Fi signal was weak during this test. Moving closer to the router or testing cellular separately can help isolate the issue."*
- `ACCESS_NETWORK_UNAVAILABLE` (Captive Portal): *"A network sign-in (captive portal) appears to be blocking internet access. Complete sign-in in your browser and retest."*
