# Phase 0 (`SBA-0002` / `SBA-0003` / `SBA-0006`) — Android OEM & Device Validation Matrix

**Source:** `SignalDoc/05_ANDROID_PLATFORM_SPEC.md` (Section 8), `SignalDoc/15_QA_TEST_STRATEGY.md` (Section 4)  
**Rule:** Record exact model, chipset family, Android API/build, carrier/SIM, permissions, unavailable/stale rates, and test date. Never generalize support across an entire OEM from one device.

## 1. Required Device Classes & Test Matrix

| Row ID | Device Class | Exact Model | Chipset Family | Android Version / API / Build | SIM / Carrier Config | RAT Observed | Permissions Granted | LTE Metrics Exposed (RSRP/RSRQ/RSSI/RSSNR/CQI/TA) | NR Metrics Exposed (SS-RSRP/SS-RSRQ/SS-SINR) | Unavailable / Stale Frequency | Battery / Data Note | Status | Test Date |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| DEV-00 | Emulator Baseline | `Medium_Phone_API_36.1` | x86_64 Emulator | Android 16 / API 36 | Emulated SIM | LTE (simulated) | TBD | TBD (synthetic) | TBD | N/A (emulator) | N/A | NOT_TESTED | — |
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

## 3. Edge Conditions to Record per Device

- [ ] No SIM inserted
- [ ] Airplane mode ON
- [ ] Wi-Fi only (cellular off)
- [ ] Cellular only (Wi-Fi off)
- [ ] Wi-Fi + Cellular simultaneously (verify active default route vs cellular radio snapshot)
- [ ] Captive portal Wi-Fi
- [ ] Dual SIM active data switch
