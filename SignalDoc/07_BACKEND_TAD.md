# SignalBoost AI --- Backend Technical Architecture Document (TAD)

## 1. Architecture decision

MVP uses a **modular monolith**. Modules have explicit boundaries and
contracts. Avoid premature microservices. Extract a module only when
independent scaling, security boundary, deployment cadence, or team
ownership justifies the operational cost.

## 2. Backend context

Responsibilities: - identity/session integration; - device/capability
registry; - diagnostic session ingestion; - rule catalog and server-side
evaluation; - AI explanation orchestration; - speed-test coordination
and endpoint registry; - history and report export; - consent and
deletion workflows; - operational telemetry; - later crowd-data
pipeline.

## 3. Logical modules

  -----------------------------------------------------------------------
  Module                  Owns                    Does not own
  ----------------------- ----------------------- -----------------------
  identity                auth subject, sessions  raw network metrics

  device                  platform/app/device     account billing
                          capability              

  diagnostics             session and finding     LLM prompt internals
                          lifecycle               

  rules                   versioned rule          UI
                          definitions             

  performance             test server registry    cell metrics
                          and result validation   

  ai                      provider adapter,       truth source
                          prompts, schemas        measurements

  history                 user-visible session    crowd public map
                          queries                 

  consent                 purpose-specific        ad tracking
                          consent and withdrawal  

  reporting               export jobs and         diagnostic rule
                          templates               decisions

  crowd                   opt-in aggregate        raw personal route
                          pipeline (later)        history

  admin                   controlled operations   client auth secrets
                          and audit               
  -----------------------------------------------------------------------

## 4. Logical architecture

``` mermaid
flowchart LR
  App --> API[REST API]
  API --> AppSvc[Application Layer]
  AppSvc --> Domain[Domain Layer]
  AppSvc --> Ports[Ports / Interfaces]
  Ports --> PG[(PostgreSQL)]
  Ports --> Cache[(Redis - optional)]
  Ports --> LLM[LLM Provider Adapter]
  Ports --> TestInfra[Measurement Infrastructure]
  AppSvc --> Events[Outbox Events]
  Events --> Queue[Queue - later]
```

## 5. Layering

-   API: HTTP controllers, validation, DTO mapping.
-   Application: use-case orchestration, transactions.
-   Domain: entities, value objects, invariants.
-   Infrastructure: persistence, provider adapters, queues.
-   Shared: security, errors, observability, configuration.

Controllers must remain thin. Domain logic must not depend on Spring MVC
or database entities.

## 6. Recommended stack

-   Java 21 LTS or approved Kotlin/JVM baseline.
-   Spring Boot version pinned after compatibility review.
-   PostgreSQL.
-   PostGIS for later geospatial aggregation.
-   Redis only for measured caching/rate-limit need.
-   OpenAPI.
-   OIDC provider with Authorization Code + PKCE on mobile.
-   OpenTelemetry instrumentation.
-   Docker images, immutable tags, SBOM.
-   Managed secrets and managed database where feasible.

The exact Spring Boot and library versions must be revalidated against
the current release matrix at implementation start. Do not use `LATEST`,
`RELEASE`, `+`, or unpinned dependencies.

## 7. Deployment topology

MVP: - public API service; - PostgreSQL; - optional Redis; - AI provider
egress; - measurement endpoints/CDN; - object storage only when
report/export requires it; - monitoring/log collector.

Separate staging and production. No production PII copied into
development.

## 8. Resilience

-   timeouts on all external calls;
-   bounded retries only for idempotent operations;
-   exponential backoff with jitter;
-   circuit breaker for AI provider;
-   deterministic fallback;
-   bulkhead limits for speed tests;
-   request size limits;
-   rate limits by account/device/IP risk model;
-   idempotency keys for session submissions;
-   graceful partial results.

## 9. Eventing

Start with transactional outbox if asynchronous processing becomes
necessary. Queue selection must follow workload, not fashion. Candidate
workloads: - report generation; - crowd-data aggregation; - AI
explanation jobs; - deletion propagation; - analytics aggregation.

Do not introduce Kafka solely because it is familiar. For MVP, a
database-backed job/outbox may be simpler.

## 10. Security boundaries

-   mobile app is untrusted client;
-   validate all measurement input;
-   device metadata is not proof of device integrity;
-   admin routes require RBAC and audit;
-   AI provider receives minimized validated context;
-   object storage uses short-lived signed URLs;
-   no secrets in app binary.

## 11. Scaling triggers

Consider extraction only when: - module has independent resource
profile; - deployment needs diverge; - database contention is
measurable; - team ownership is independent; - failure isolation is
needed; - operational team can support distributed tracing and incident
response.

## 12. Architecture quality attributes

-   availability: graceful degradation, local diagnosis;
-   performance: p95 API targets defined after baseline;
-   security: least privilege;
-   privacy: minimization and deletion;
-   maintainability: module boundaries;
-   testability: ports/adapters;
-   portability: containerized runtime;
-   observability: correlated logs/metrics/traces.

## 13. Key ADRs

-   Modular monolith.
-   KMP shared domain.
-   Rule-first AI.
-   Local-first diagnosis.
-   Crowd upload opt-in.
-   PostgreSQL primary store.
-   Queue deferred until justified.
