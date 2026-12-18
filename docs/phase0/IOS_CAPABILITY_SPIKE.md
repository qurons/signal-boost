# Phase 0 (`SBA-0004`) — iOS Public API Capability Boundary Analysis

**Source:** `SignalDoc/06_IOS_KMP_PLATFORM_SPEC.md`, `SignalDoc/20_RESEARCH_REGISTER.md` (Section 2)  
**Status:** Documentation baseline complete; on-device Xcode/Swift spike pending macOS hardware & V2 schedule.

## 1. Public iOS API Capability Matrix

| Capability / Metric | iOS Public API | Availability Status on iOS | Notes & Product Implications |
|---|---|---|---|
| Active transport (`WIFI`, `CELLULAR`, `OTHER`, `NONE`) | `Network.framework` (`NWPathMonitor`) | `AVAILABLE` | Real-time path updates (`usesInterfaceType`, `isExpensive`, `isConstrained` / Low Data Mode) |
| Internet reachability / path status | `NWPathMonitor` (`NWPath.Status`) | `AVAILABLE` | Distinguishes `.satisfied`, `.unsatisfied`, `.requiresConnection` |
| Current Radio Access Technology (RAT) | `CoreTelephony` (`CTTelephonyNetworkInfo.serviceCurrentRadioAccessTechnology`) | `AVAILABLE` (coarse) | Reports radio tech constants (e.g. LTE, NRNSA, NR) per data service identifier; carrier metadata APIs deprecated/restricted in recent iOS releases |
| LTE `RSRP`, `RSRQ`, `RSSI`, `RSSNR`, `CQI`, `TA` | *No general public API* | `OS_RESTRICTED` | **Must NOT be promised, mocked, or set to `0`.** Private APIs are forbidden (App Store rejection). |
| NR `SS-RSRP`, `SS-RSRQ`, `SS-SINR` | *No general public API* | `OS_RESTRICTED` | Same as above; explicitly surfaced as platform restriction in Capability Screen |
| Serving / Neighbor Cell ID, PCI, Band | *No general public API* | `OS_RESTRICTED` | Never claim tower/cell mapping on iOS |
| Wi-Fi SSID / BSSID | `NEHotspotNetwork.fetchCurrent` | `PERMISSION_REQUIRED` | Requires special entitlement (`Access Wi-Fi Information`) + location permission; optional only |
| Wi-Fi RSSI / Link Speed | *No general public API* | `OS_RESTRICTED` | Focus on end-to-end Wi-Fi vs cellular path testing instead |
| Download / Upload Goodput | `URLSession` / `NWConnection` | `AVAILABLE` | App-level throughput; must respect `isConstrained` (Low Data Mode) and user cancellation |
| RTT / Jitter / HTTP & TLS Timing | `URLSessionTaskMetrics` / `NWConnection` | `AVAILABLE` | Rich per-phase timing (DNS, TCP connect, TLS handshake, HTTP TTFB) |
| Secure Token Storage | iOS Keychain (`Security.framework`) | `AVAILABLE` | Maps to KMP `SecureTokenStore` interface |

## 2. iOS Product Scope Rule (Non-Negotiable)
- iOS shares 100% of `shared/` domain, deterministic rule engine, measurement contracts, consent state machine, and history logic.
- When radio metrics have `availability = OS_RESTRICTED`, the deterministic rule engine follows **Pattern E** (`SignalDoc/10_AI_DIAGNOSTICS_SPEC.md`): abstain from radio-layer claims, diagnose using end-to-end IP/DNS/RTT/Throughput evidence, and mark confidence accordingly.
- Marketing and App Store copy must never imply Android/iOS RF metric parity.
