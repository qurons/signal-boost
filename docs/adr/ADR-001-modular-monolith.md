# ADR-001: Modular Monolith Backend for MVP

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Architecture Owner
- **Date:** 2026-12-18

## Context
SignalBoost AI MVP requires 10 logical backend capabilities (`identity`, `device`, `diagnostics`, `rules`, `performance`, `ai`, `history`, `consent`, `reporting`, `admin`) plus a future `crowd` pipeline. Early-stage product scope and traffic patterns are still evolving.

## Decision
Build the MVP backend as a **Modular Monolith** (Spring Boot on JVM) with strict package/module boundaries, ports/adapters, and no cross-module direct database writes.

## Alternatives Considered
1. **Microservices from day 1:** Rejected due to premature distributed-systems overhead (service mesh, distributed tracing complexity, multi-repo deployment, cross-service schema coupling) before scaling bottlenecks exist.
2. **Unstructured monolith (shared tables everywhere):** Rejected because it prevents future extraction of high-volume modules (`crowd`, `performance`, `ai`).

## Consequences
- Faster MVP delivery, single deployment pipeline, ACID transactions within a module.
- Requires disciplined architectural tests (e.g. ArchUnit / package boundary checks) so modules communicate only via internal application interfaces.

## Risks & Mitigation
- *Risk:* Module boundaries erode over time. *Mitigation:* Enforce package visibility and automated architecture boundary tests in CI.

## Migration / Extraction Path
Extract a module to a separate service only when scaling triggers in `SignalDoc/07_BACKEND_TAD.md` Section 11 are met (independent resource profile, measurable DB contention, failure isolation need).
