# Phase 0 (Gate G0) — Technical Feasibility Plan & Evidence Log

**Source:** `SignalDoc/00_MASTER_CONTROL.md` (Section 10 — G0), `SignalDoc/21_IMPLEMENTATION_BACKLOG.md` (`EPIC-00`)  
**Status:** IN_PROGRESS  
**Updated:** 2026-12-22

> **Gate Rule:** No full MVP feature implementation may proceed to G3 until G0 evidence is reviewed and accepted by the Product Owner and Architecture Owner.

## 1. Local Environment Audit (Captured 2026-12-18)

| Component | Detected Value | Readiness |
|---|---|---|
| OS | Windows (PowerShell 5.1) | Ready |
| JDKs Installed | `jdk-17`, `jdk-21` (LTS), `jdk-25` (default `JAVA_HOME`) | Ready (pin `jdk-21` for builds) |
| Android SDK | `C:\Users\admin\AppData\Local\Android\Sdk` (`android-36`, `36.1`, `37.0`; build-tools `35.0.0`, `36.0.0`, `36.1.0`) | Ready |
| Android Emulator | `Medium_Phone_API_36.1` | Ready (emulator baseline) |
| Physical Android Devices (`adb`) | None attached yet | **Action needed for `SBA-0002`** |
| Cached Gradle / AGP / Kotlin | Gradle `9.1.0`/`9.5.0`/`9.7.0`; AGP `9.2.0`; Kotlin `2.3.10`/`2.4.10`; Compose `1.11.1` | Ready |
| Docker | CLI installed; daemon stopped | Start Docker for PostgreSQL integration tests |

## 2. EPIC-00 Work Items & Status

| Task ID | Title | Owner | Deliverable Path | Status |
|---|---|---|---|---|
| `SBA-0001` | Android Capability Probe Spike App | AG-05 | `spikes/android-capability-probe/` | PASS (6/6 fake-gateway unit tests + `app-debug.apk` compiled on AGP 9.2.0 / Kotlin 2.3.10 / JDK 21) |
| `SBA-0002` | Device / OEM Matrix Validation | AG-05 / AG-14 | `docs/phase0/OEM_DEVICE_MATRIX.md` | EMULATOR BASELINE DONE 2026-12-19 (DEV-00 P0–P2 PASS, evidence in `docs/phase0/evidence/`); physical OEM devices pending |
| `SBA-0003` | Android Permission Behavior Review | AG-05 / AG-13 | `docs/phase0/PERMISSION_BEHAVIOR_REVIEW.md` | REVIEW_COMPLETE 2026-12-19 (physical-device confirmation pending `SBA-0002`) |
| `SBA-0004` | iOS Public API Capability Spike | AG-07 | `docs/phase0/IOS_CAPABILITY_SPIKE.md` | DRAFTED (code spike needs macOS/Xcode) |
| `SBA-0005` | Speed/Latency/DNS Methodology Prototype | AG-12 | `docs/phase0/MEASUREMENT_PROTOTYPE_PLAN.md` | PROTOTYPE_BASELINE_DONE 2026-12-22 (`RepeatabilityAnalyzer` + `PrototypeRepeatabilityAnalyzer` + local HTTP `K=10`/`K=5` evidence in `docs/phase0/evidence/SBA-0005_jvm_http_prototype.json`; physical OEM runs `REP-01..REP-04` pending `SBA-0002`) |
| `SBA-0006` | Battery & Data Consumption Benchmark | AG-05 / AG-12 | `docs/phase0/OEM_DEVICE_MATRIX.md` + `:mobile:measurement` | SOFTWARE_SCAFFOLDING & DATA_AND_CANCEL_VERIFIED 2026-12-22 (40 MB hard byte cap + `BudgetComplianceAnalyzer` + `Sba0006BudgetVerificationTest`; physical batterystats/`TrafficStats` runs pending `SBA-0002`) |
| `SBA-0007` | Competitor Hands-On Audit | Product / AG-01 | `SignalDoc/02_COMPETITIVE_INTELLIGENCE.md` protocol | BACKLOG (human product research) |

## 3. G0 Exit Criteria Checklist

- [x] Baseline ADRs drafted (`docs/adr/ADR-001` .. `ADR-007`)
- [x] Risk Register initialized (`docs/RISK_REGISTER.md`)
- [x] Traceability Matrix initialized (`docs/TRACEABILITY_MATRIX.md`)
- [x] `SBA-0001` Android Capability Probe compiles (`app-debug.apk`), passes 6/6 fake-gateway unit tests, and produces canonical JSON report
- [x] `SBA-0002` Emulator baseline tested (DEV-00, P0–P2 permission states, 2026-12-19)
- [ ] `SBA-0002` Physical OEM devices tested (minimum: Pixel, Samsung, Xiaomi/Redmi, Dual-SIM, LTE & 5G)
- [x] `SBA-0005` Measurement methodology code prototype + repeatability analyzer (JVM HTTP baseline `REP-JVM-01`/`REP-JVM-02` 2026-12-22)
- [ ] `SBA-0005` Physical repeatability & endpoint bias measured (`REP-01`…`REP-04` on ≥2 devices / ≥2 paths / ≥2 endpoints)
- [x] `SBA-0006` Software budget scaffolding & JVM verification (40 MB hard byte cap, `BudgetComplianceAnalyzer`, `QUICK_HEALTH` profile, `< 500 ms` cancel test)
- [ ] `SBA-0006` Physical battery and MB-per-diagnosis budget verified on device
- [ ] Human Product Owner & Architecture Owner sign off Gate G0
