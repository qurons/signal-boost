# ADR-007: Defer External Message Broker; Use Transactional Outbox When Needed

- **Status:** ACCEPTED
- **Author:** AG-03 (System Architect)
- **Approver:** Human Architecture Owner
- **Date:** 2026-12-18

## Context
Future workloads (report export jobs, crowd aggregation, deletion propagation, async AI explanation jobs) will benefit from asynchronous execution, but running Kafka/RabbitMQ in MVP adds infrastructure cost and failure modes.

## Decision
Defer any external message broker in MVP. Start with synchronous bounded execution for core session APIs and introduce a **PostgreSQL transactional outbox / job table** only when async processing (such as `POST /api/v1/exports` or deletion propagation) is implemented.

## Alternatives Considered
1. **Deploy Kafka in MVP:** Rejected (`SignalDoc/07_BACKEND_TAD.md` Section 9 explicitly warns against introducing Kafka solely out of familiarity).

## Consequences
- Minimal MVP infrastructure footprint (API service + PostgreSQL).
- Clean outbox event abstraction in Application Layer enables swapping in a broker later without rewriting domain logic.

## Risks & Mitigation
- *Risk:* Long-running AI calls tie up HTTP threads. *Mitigation:* Strict short timeouts, circuit breaker, deterministic fallback, and Java 21 virtual threads / bounded thread pools.

## Migration
Add an `outbox_event` table when async jobs are needed; attach a queue consumer later only when throughput justifies it.
