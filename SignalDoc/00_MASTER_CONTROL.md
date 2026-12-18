# SignalBoost AI --- Master Project Charter, Theory & Control System

**Version:** 2.0.0\
**Date:** 2026-12-18\
**Status:** Research-backed baseline; implementation is gated by Phase 0
evidence\
**Product:** SignalBoost AI\
**Market:** Global\
**Initial platform:** Android\
**Future platform:** iOS through Kotlin Multiplatform (KMP), with
capability-aware feature parity\
**Business model:** Freemium → Premium → B2B/Insights (subject to
privacy and legal review)

------------------------------------------------------------------------

## 1. Purpose of this master document

This is the controlling document for the complete SignalBoost AI
documentation set. It defines product theory, architectural principles,
decision authority, document ownership, implementation gates,
traceability, and change control. It is not a substitute for the
detailed domain documents; it governs them.

**Single source of truth hierarchy:**

1.  Approved product decisions and signed ADRs.
2.  This Master Project Charter.
3.  Approved PRD and SRS.
4.  Approved TAD, domain specifications, API and data contracts.
5.  Component-level SDDs and implementation tickets.
6.  Code and tests.
7.  Operational runbooks and release records.

If two documents conflict, stop implementation of the conflicting part.
The Orchestrator opens a decision request; the Product Owner and
Architecture Owner resolve it through an ADR. Agents must not silently
choose one version.

## 2. Product theory

### 2.1 The problem

Users experience poor mobile connectivity but cannot distinguish: - weak
received radio power; - poor radio quality/interference; - cell load or
scheduling limitations; - backhaul/core-network constraints; - transport
path latency or loss; - DNS resolution problems; - remote server
limitations; - Wi-Fi local-network problems; - device, OS, app, or
subscription limitations.

A speed test alone cannot isolate all these causes. A signal meter alone
cannot establish actual application performance. SignalBoost AI combines
multiple evidence domains and communicates what is known, what is
probable, and what remains unknown.

### 2.2 Product definition

SignalBoost AI is a **mobile connectivity diagnostics and
network-experience intelligence assistant**. It collects permitted
device/network observations, measures end-to-end performance, applies
deterministic diagnostic rules, explains evidence in accessible
language, and guides users through safe, reversible troubleshooting and
retesting.

It does not physically amplify RF signal, increase handset transmit
power, create coverage, control cell scheduling, or access
operator-internal network telemetry without an authorized integration.

### 2.3 Product promise

"Understand why your connection is underperforming, see the evidence,
and know the next useful step."

### 2.4 Core differentiator

The primary differentiator is not the number of raw metrics. It is the
closed diagnostic loop:

**Observe → Measure → Diagnose → Explain → Recommend → User action →
Retest → Verify outcome.**

Every diagnosis must carry: - evidence references; - data freshness and
quality; - confidence and uncertainty; - alternative explanations; -
explicit unknowns; - safe recommended action; - a way to retest.

## 3. Strategic product pillars

1.  **Evidence-first diagnosis:** deterministic rules establish
    findings; AI explains them.
2.  **Layer separation:** radio, IP transport, DNS, application
    experience, and device state are distinct domains.
3.  **Actionability:** every finding leads to a practical next step or
    an explicit "no action / insufficient data".
4.  **Outcome verification:** before/after comparisons test whether a
    recommendation helped.
5.  **Capability-aware platforms:** platform APIs define available
    features; marketing does not promise inaccessible metrics.
6.  **Privacy by design:** local-first collection, explicit opt-in,
    minimization, retention controls, deletion.
7.  **Trustworthy crowd intelligence:** aggregate only after minimum
    sample, quality, and privacy thresholds.
8.  **Operational simplicity:** modular monolith first; split services
    only when evidence justifies it.

## 4. Target users and jobs-to-be-done

  -----------------------------------------------------------------------
  Segment                 Job                     Experience
  ----------------------- ----------------------- -----------------------
  Everyday user           "Tell me why my         Simple Mode
                          internet feels bad and  
                          what to try."           

  Power user              "Show me radio and      Professional Mode
                          performance evidence    
                          over time."             

  Field tester            "Compare repeated       Advanced tools
                          measurements and export 
                          evidence."              

  Organization            "Understand             Future B2B
                          connectivity quality    
                          across a managed        
                          fleet."                 
  -----------------------------------------------------------------------

## 5. Product capability map

### MVP

-   Connectivity state and transport classification.
-   Android capability discovery.
-   Supported cellular metrics with explicit unavailable states.
-   Wi-Fi signal/link diagnostics within public API limits.
-   Controlled download/upload/latency tests.
-   DNS timing and endpoint reachability.
-   Deterministic diagnostic rules.
-   AI explanation over validated findings, with schema validation and
    fallback.
-   Simple and Professional experiences.
-   Local history.
-   Recommendation and retest loop.
-   Consent and permission education.
-   Crash/error observability.

### Later releases

-   richer time-series and reports;
-   multi-endpoint diagnosis;
-   route/path diagnostics where technically and policy-appropriate;
-   privacy-preserving crowdsourced network-experience map;
-   multi-operator comparison only where data is reliable and lawful;
-   organization dashboard and APIs;
-   iOS experience based on actual public capabilities.

### Explicit non-goals

-   RF power boosting;
-   hidden modem control;
-   rooting/jailbreaking requirements;
-   unauthorized carrier-network access;
-   guaranteed diagnosis of operator congestion;
-   background location tracking as a default;
-   claims of Android/iOS metric parity.

## 6. System context

``` mermaid
flowchart TB
  User --> MobileApp
  MobileApp --> PlatformAdapters
  PlatformAdapters --> CanonicalMeasurements
  CanonicalMeasurements --> LocalRules
  LocalRules --> LocalReport
  MobileApp --> BackendAPI
  BackendAPI --> Identity
  BackendAPI --> Diagnostics
  BackendAPI --> Performance
  BackendAPI --> AIExplanation
  BackendAPI --> History
  BackendAPI --> Consent
  Diagnostics --> RuleCatalog
  AIExplanation --> ModelProvider
  History --> PostgreSQL
  Consent --> PostgreSQL
  Telemetry --> Aggregation
  Aggregation --> PrivacyGate
  PrivacyGate --> CrowdInsights
  Admin --> BackendAPI
```

## 7. Architecture principles

-   Clean Architecture on mobile.
-   KMP for shared domain, rules, data contracts, and selected UI.
-   Native platform adapters for telephony, permissions, secure storage,
    maps, and OS integration.
-   Modular monolith backend for MVP.
-   PostgreSQL as primary relational store; PostGIS only when geo
    aggregation is implemented.
-   API-first contracts with OpenAPI.
-   Local diagnosis must work without cloud.
-   LLM is not the source of truth.
-   No direct cross-module database writes.
-   Version all rules, scoring formulas, schemas, prompts, and
    measurement methods.
-   Every measurement has source, timestamp, unit, availability, and
    quality.
-   Prefer reversible changes and backward-compatible migrations.

## 8. Governance and decision rights

  -----------------------------------------------------------------------
  Role                                Authority
  ----------------------------------- -----------------------------------
  Product Owner                       Scope, value, roadmap, acceptance

  Architecture Owner                  TAD, architecture boundaries, ADR
                                      recommendation

  Security/Privacy Owner              Security and data-processing
                                      approval

  Tech Lead                           Implementation standards and
                                      technical review

  QA Lead                             Verification evidence and quality
                                      status

  Orchestrator                        Task decomposition, assignment,
                                      integration gates

  Worker Agent                        One bounded deliverable only

  Release Approver                    Production release approval
  -----------------------------------------------------------------------

An AI agent cannot approve its own work, change product scope, waive
privacy requirements, or make a final legal/security decision.

## 9. Documentation catalogue

  ---------------------------------------------------------------------------------------------
  ID                File                                   Owner              Approval gate
  ----------------- -------------------------------------- ------------------ -----------------
  DOC-00            00_MASTER_CONTROL.md                   Product +          Baseline
                                                           Architecture       

  DOC-01            01_PRODUCT_STRATEGY_PRD.md             Product            Product review

  DOC-02            02_COMPETITIVE_INTELLIGENCE.md         Product Research   Evidence review

  DOC-03            03_SRS_TZ.md                           Product + QA       Requirements
                                                                              sign-off

  DOC-04            04_NETWORK_DOMAIN_SPEC.md              Network Architect  Domain review

  DOC-05            05_ANDROID_PLATFORM_SPEC.md            Android Lead       Device spike

  DOC-06            06_IOS_KMP_PLATFORM_SPEC.md            KMP/iOS Lead       Platform spike

  DOC-07            07_BACKEND_TAD.md                      Backend Architect  Architecture
                                                                              review

  DOC-08            08_SDD_DATA_MODEL.md                   Data/Backend Lead  Schema review

  DOC-09            09_API_CONTRACT.md                     API Owner          Contract freeze

  DOC-10            10_AI_DIAGNOSTICS_SPEC.md              AI Lead            Evaluation gate

  DOC-11            11_MEASUREMENT_METHODOLOGY.md          Network            Methodology
                                                           Measurement Lead   review

  DOC-12            12_CROWD_GEO_INTELLIGENCE.md           Data/Privacy Lead  Privacy gate

  DOC-13            13_UX_INFORMATION_ARCHITECTURE.md      UX Lead            Usability gate

  DOC-14            14_SECURITY_PRIVACY.md                 Security/Privacy   Security gate
                                                           Owner              

  DOC-15            15_QA_TEST_STRATEGY.md                 QA Lead            Test plan
                                                                              approval

  DOC-16            16_DEVOPS_OBSERVABILITY.md             DevOps Lead        Ops readiness

  DOC-17            17_AGENT_ORCHESTRATION.md              Orchestrator Owner Agent governance

  DOC-18            18_ENGINEERING_PROCESS_GOVERNANCE.md   Tech Lead          Process approval

  DOC-19            19_BUSINESS_GTM_MONETIZATION.md        Product/Business   Business review

  DOC-20            20_RESEARCH_REGISTER.md                Research Owner     Source audit
  ---------------------------------------------------------------------------------------------

## 10. Delivery gates

### G0 --- Evidence and feasibility

Must prove: - public Android APIs and permission behavior on
representative devices; - what data is unavailable or stale; -
measurement repeatability and endpoint bias; - iOS feature boundaries; -
privacy feasibility; - data usage and battery impact.

No full feature build before G0 evidence is reviewed.

### G1 --- Requirements baseline

-   PRD and SRS approved.
-   Requirement IDs assigned.
-   User journeys and acceptance criteria agreed.
-   Explicit non-goals approved.

### G2 --- Architecture and contracts

-   TAD and ADRs approved.
-   Canonical measurement schema frozen.
-   API and DB contracts reviewed.
-   Threat model and data map approved.

### G3 --- MVP implementation

-   P0 requirements implemented.
-   Automated tests and device tests pass.
-   No critical/high security issues.
-   AI factuality and fallback tests pass.

### G4 --- Beta readiness

-   permission flows tested;
-   privacy disclosures match behavior;
-   crash/performance/battery reviewed;
-   support and incident runbooks ready;
-   store policy review complete.

### G5 --- Production release

-   staged rollout;
-   monitoring/alerts active;
-   rollback tested;
-   release approver sign-off;
-   support escalation ready.

## 11. Quality and product success

North-star: **Useful Diagnosis Rate** --- proportion of completed
sessions where users confirm usefulness or complete a relevant retest
and obtain a comparable result.

Supporting metrics: - first diagnosis completion; - time to first useful
result; - recommendation engagement; - retest completion; - helpfulness
feedback; - diagnostic abstention rate; - false-claim rate; - device
measurement availability; - crash-free sessions; - AI fallback rate; -
D7 retention; - premium conversion.

Targets must be set after baseline collection. Do not present internal
hypotheses as industry benchmarks.

## 12. Change control

Every material change requires: 1. change request ID; 2. reason and
user/business value; 3. affected requirements; 4. affected
architecture/API/data/security docs; 5. backward compatibility analysis;
6. test plan; 7. owner and approver; 8. version bump and changelog.

Changes to permissions, location, identity, data retention, crowd
uploads, scoring, diagnostic claims, and AI model behavior require
explicit review.

## 13. Definition of project readiness

The project is not "ready to code" merely because a design document
exists. It is ready for a specific implementation phase only when its
upstream gate is satisfied and the required evidence is attached.

**Guiding rule:** Measure honestly. Diagnose transparently. Recommend
safely. Prove the result.
