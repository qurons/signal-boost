# Phase 0 (`SBA-0002` / `SBA-0003` / `SBA-0006`) — Android OEM & Device Validation Matrix

**Source:** `SignalDoc/05_ANDROID_PLATFORM_SPEC.md` (Section 8), `SignalDoc/15_QA_TEST_STRATEGY.md` (Section 4)  
**Rule:** Record exact model, chipset family, Android API/build, carrier/SIM, permissions, unavailable/stale rates, and test date. Never generalize support across an entire OEM from one device.

## 1. Required Device Classes & Test Matrix

| Row ID | Device Class | Exact Model | Chipset Family | Android Version / API / Build | SIM / Carrier Config | RAT Observed | Permissions Granted | LTE Metrics Exposed (RSRP/RSRQ/RSSI/RSSNR/CQI/TA) | NR Metrics Exposed (SS-RSRP/SS-RSRQ/SS-SINR) | Unavailable / Stale Frequency | Battery / Data Note | Status | Test Date |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| DEV-00 | Emulator Baseline | `sdk_gphone64_x86_64` (`Medium_Phone_API_36.1`) | x86_64 Emulator | Android 16 / API 36 | Emulated SIM (subId 1, `READY`) | NR (simulated; standby under Wi-Fi default route) | P0 none / P1 `READ_PHONE_STATE` / P2 +`ACCESS_FINE_LOCATION` | No serving LTE cell in granted run | `NR_SS_RSRP` −68 dBm `AVAILABLE`; `NR_SS_RSRQ`/`NR_SS_SINR` `TEMPORARILY_UNAVAILABLE` (sentinel → `null`, never `0`) | UNAVAILABLE sentinel mapped correctly in 100% of unavailable fields across 3 runs | N/A (emulator) | TESTED (emulator baseline) | 2026-12-19 |
| DEV-01 | Google Pixel | *TBD* | Tensor / Qualcomm | *TBD* | Single/eSIM | LTE / 5G | TBD | TBD | TBD | TBD | TBD | NOT_TESTED | — |
| DEV-02 | Samsung Galaxy | *TBD* | Exynos / Snapdragon | *TBD* | Dual SIM | LTE / 5G | TBD | TBD | TBD | TBD | TBD | NOT_TESTED | — |
| DEV-03 | Xiaomi / Redmi | *TBD* | MediaTek / Snapdragon | *TBD* | Dual SIM | LTE / 5G | TBD | TBD | TBD | TBD | TBD | NOT_TESTED | — |
| DEV-04 | OnePlus / Other Major OEM | *TBD* | Snapdragon / Dimensity | *TBD* | Single/Dual | LTE / 5G | TBD | TBD | TBD | TBD | TBD | NOT_TESTED | — |
| DEV-05 | Budget Android | *TBD* | Entry-level SoC | API 29–33 | Single/Dual | LTE-only | TBD | TBD | N/A | TBD | TBD | NOT_TESTED | — |

## 2. Permission Matrix Scenarios (`SBA-0003`)

Run `SBA-0001` Capability Probe under all 4 permission states on every device above:

| State | `READ_PHONE_STATE` | `ACCESS_FINE_LOCATION` | Expected App Behavior | Crash / SecurityException? |
|---|---|---|---|---|
| P0 | Denied | Denied | Connectivity (`Transport`, `VALIDATED`, `CAPTIVE_PORTAL`, `LinkProperties`) works; restricted cellular metrics report `PERMISSION_REQUIRED` (never `0`) | Must be NO |
| P1 | Granted | Denied | Basic telephony/network type where API allows; cell-info metrics requiring fine location report `PERMISSION_REQUIRED` | Must be NO |
| P2 | Granted | Granted | Full public `CellInfo` + `CellSignalStrengthLte`/`Nr` snapshot; unavailable fields report `TEMPORARILY_UNAVAILABLE` or `DEVICE_UNSUPPORTED` | Must be NO |
| P3 | Revoked mid-session | Revoked mid-session | Graceful recovery to `PERMISSION_REQUIRED` without crash | Must be NO |

### 2.1 DEV-00 Emulator Results (2026-12-19, headless `Medium_Phone_API_36.1`)

| State | Result | Evidence |
|---|---|---|
| P0 | PASS — connectivity `WIFI`/`VALIDATED`, cell metrics & subscriptions `PERMISSION_REQUIRED`, no crash | `docs/phase0/evidence/DEV-00_emulator_P0_denied.json` |
| P1 | PASS — subscription list visible (subId 1, `READY`, RAT `NR`), cell-info metrics `PERMISSION_REQUIRED`, no crash | `docs/phase0/evidence/DEV-00_emulator_P1_phone_only.json` |
| P2 | PASS — full NR snapshot (`SS_RSRP` −68 dBm `AVAILABLE`), `SS_RSRQ`/`SS_SINR` sentinel → `TEMPORARILY_UNAVAILABLE` + `null` (never `0`), no crash | `docs/phase0/evidence/DEV-00_emulator_P2_granted.json` |
| P3 | Covered by `SBA-0001` fake-gateway unit tests (6/6); physical mid-session revocation check pending DEV-01+ | `spikes/android-capability-probe/contracts/src/test/` |

Observed note (recorded in probe output): "Active default route is Wi-Fi; cellular metrics reflect standby/registered modem state only."

## 3. Edge Conditions to Record per Device

- [ ] No SIM inserted
- [x] Airplane mode ON — DEV-00 PASS 2026-12-19: `transport=NONE`, `internetValidated=false`, `isAirplaneModeOn=true`, `PARTIAL` flag, no crash (`docs/phase0/evidence/DEV-00_emulator_E1_airplane.json`)
- [ ] Wi-Fi only (cellular off)
- [x] Cellular only (Wi-Fi off) — DEV-00 PASS 2026-12-19: `transport=CELLULAR`, validated internet, serving NR cell (`SS_RSRP` −83 dBm), no crash (`docs/phase0/evidence/DEV-00_emulator_E2_cellular_only.json`)
- [x] Wi-Fi + Cellular simultaneously (verify active default route vs cellular radio snapshot) — DEV-00 PASS 2026-12-19: Wi-Fi default route, standby NR snapshot retained with explicit note (`docs/phase0/evidence/DEV-00_emulator_P2_granted.json`)
- [ ] Captive portal Wi-Fi
- [ ] Dual SIM active data switch
