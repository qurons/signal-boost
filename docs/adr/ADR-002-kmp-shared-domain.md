# ADR-002: Kotlin Multiplatform (KMP) Shared Domain with Native Platform Adapters

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Architecture Owner
- **Date:** 2026-12-18

## Context
SignalBoost AI launches on Android first and plans an iOS release later with capability-aware parity (explicitly not promising Android RF parity on iOS). Diagnostic rules, canonical measurement schemas, scoring, consent state machine, and API contracts must behave identically across platforms.

## Decision
Use **Kotlin Multiplatform (KMP)** for `shared/` domain, rules, measurement contracts, networking, history abstractions, consent state machine, and selective Compose Multiplatform UI. Isolate all OS telephony, connectivity, permissions, secure storage, and lifecycle APIs behind native adapters (`androidApp/`, `iosApp/`) using dependency inversion interfaces over broad `expect/actual`.

## Alternatives Considered
1. **Separate native Android + Swift codebases:** Rejected due to duplicated rule engine and diagnostic drift risk.
2. **Flutter / React Native:** Rejected due to weaker native Android telephony ergonomics and higher impedance with Kotlin/JVM backend contracts.

## Consequences
- Zero Android framework types allowed in `shared/`.
- Toolchain version matrix (Kotlin, Gradle, AGP, Compose Multiplatform, Xcode) must be strictly pinned in `gradle/libs.versions.toml`.

## Risks & Mitigation
- *Risk:* Toolchain upgrade friction. *Mitigation:* Pin exact tested versions; no dynamic versions (`+`, `LATEST`); upgrade only via dedicated CI-verified PR.

## Migration
Existing Android-first spikes (`spikes/android-capability-probe`) structure canonical DTOs in pure Kotlin so they migrate cleanly into `mobile/shared/measurement-contracts`.
