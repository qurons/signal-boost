# ADR-008: Kotlin/JVM on Java 21 LTS with Spring Boot for Backend

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Architecture Owner
- **Date:** 2026-12-18

## Context
`SignalDoc/07_BACKEND_TAD.md` permits Java 21 LTS or an approved Kotlin/JVM baseline with Spring Boot. The mobile application uses Kotlin Multiplatform (KMP).

## Decision
Use **Kotlin on JVM 21 LTS** with **Spring Boot** for the backend modular monolith.

## Alternatives Considered
1. **Java 21 LTS:** Solid baseline, but introduces language split between mobile KMP domain/rule engine and backend services.

## Consequences
- Shared canonical idioms, null-safety, sealed classes, and potential direct reuse of deterministic rule test vectors across mobile and backend.
- All dependency versions are pinned in Gradle version catalogs; no dynamic versions allowed.

## Risks & Mitigation
- *Risk:* Kotlin/Spring Boot/Gradle 9 plugin compatibility. *Mitigation:* Pin tested Spring Boot + Kotlin + JDK 21 toolchain versions and verify via automated test suite on every commit.
