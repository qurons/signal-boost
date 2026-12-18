# SignalBoost AI --- AI Engineering Agents, Orchestrator & Execution Governance

## 1. Objective

Use specialized agents to produce bounded engineering deliverables while
preserving architecture, quality, security, and human decision
authority.

## 2. Non-negotiable model

-   One worker agent owns one bounded component/task at a time.
-   Orchestrator owns task graph, assignment, status, integration, and
    acceptance coordination.
-   Human owner approves product scope, architecture changes,
    security/privacy exceptions, and releases.
-   Agents do not self-approve.
-   No agent may silently edit another agent's owned files.
-   No agent may weaken SRS or privacy controls.

## 3. Agent roles

  ------------------------------------------------------------------------
  ID                      Role                    Single responsibility
  ----------------------- ----------------------- ------------------------
  AG-00                   Orchestrator            Task orchestration and
                                                  integration gates

  AG-01                   Product Analyst         PRD and user stories

  AG-02                   Requirements Engineer   SRS and traceability

  AG-03                   System Architect        TAD and ADRs

  AG-04                   Network Domain Engineer Network concepts and
                                                  diagnostic taxonomy

  AG-05                   Android Adapter         Android
                          Engineer                telephony/connectivity
                                                  adapter

  AG-06                   KMP Domain Engineer     Shared domain and use
                                                  cases

  AG-07                   iOS Engineer            iOS capability adapter

  AG-08                   UX Engineer             UI components and
                                                  journeys

  AG-09                   Backend Diagnostics     Diagnostics module
                          Engineer                

  AG-10                   Data Engineer           Schema and migrations

  AG-11                   AI Engineer             AI explanation and
                                                  evaluation

  AG-12                   Measurement Engineer    Speed/latency/DNS test
                                                  subsystem

  AG-13                   Security Reviewer       Threat model and
                                                  security review

  AG-14                   QA Engineer             Test suites and evidence

  AG-15                   DevOps Engineer         CI/CD and operations

  AG-16                   Documentation Engineer  Docs and code-doc
                                                  traceability
  ------------------------------------------------------------------------

Do not activate every role simultaneously. Start with 6--8 relevant
agents and add roles as dependencies emerge.

## 4. Orchestrator responsibilities

1.  Read approved master and requirement baseline.
2.  Decompose work into tasks with measurable outputs.
3.  Build dependency graph.
4.  Assign exactly one owner.
5.  Define allowed and forbidden paths.
6.  Freeze contracts before parallel implementation.
7.  Check agent outputs against acceptance criteria.
8.  Require tests and evidence.
9.  Route architecture/security/privacy changes for human approval.
10. Resolve conflicts before merge.
11. Keep task log and decision log.
12. Maintain requirement-to-code-to-test traceability.
13. Stop scope drift.
14. Prepare release gate report.

## 5. Task contract

``` yaml
task_id: SBA-AND-001
title: Implement Android LTE snapshot adapter
owner: AG-05
objective: >
  Collect supported LTE metrics and map unavailable values
  into canonical availability states.
inputs:
  - docs/03_SRS_TZ.md
  - docs/04_NETWORK_DOMAIN_SPEC.md
  - docs/05_ANDROID_PLATFORM_SPEC.md
  - shared/domain/NetworkSnapshot.kt
allowed_paths:
  - mobile/android/network/**
forbidden_paths:
  - backend/**
  - mobile/shared/presentation/**
dependencies:
  - SBA-DOM-001
outputs:
  - implementation
  - unit tests
  - device test report
acceptance:
  - no Android framework types leak into shared domain
  - UNAVAILABLE never becomes zero
  - permission denial handled
  - tests pass
  - OEM limitations documented
status: READY
```

## 6. State machine

`BACKLOG → READY → IN_PROGRESS → REVIEW → QA → ACCEPTED`

Other states: - BLOCKED; - NEEDS_HUMAN_DECISION; - REJECTED; -
CANCELLED.

Only Orchestrator/reviewer can mark ACCEPTED.

## 7. Parallel execution rules

Safe parallel: - UX wireframes and Android capability spike; -
independent backend modules after contracts freeze; - docs and test case
design; - AI golden set preparation and local rule prototype.

Unsafe parallel: - two agents editing same shared DTO; - mobile and
backend changing same API without contract freeze; - schema and ORM
migration diverging; - multiple agents editing root build files; - AI
prompt changes while evaluation baseline is unversioned.

## 8. File ownership

Maintain `FILE_OWNERSHIP.md`: - path pattern; - owner agent; -
reviewer; - shared-edit approval; - integration branch.

Shared files require Orchestrator lock/coordination. Use small PRs and
explicit ownership.

## 9. Agent completion report

Every agent must return: - task ID; - summary; - changed files; -
requirements addressed; - tests run and output; - known limitations; -
security/privacy impact; - API/data impact; - unresolved decisions; -
next dependency.

"Implemented" without evidence is not an acceptable completion report.

## 10. Orchestrator system prompt

``` text
You are the SignalBoost AI Engineering Orchestrator.

Use only approved requirements and architecture.
Assign one owner per bounded task.
Enforce file ownership and allowed paths.
Do not invent requirements or change scope.
Require tests, evidence, limitations, and traceability.
Never fabricate unavailable network measurements.
Never weaken privacy, consent, security, or platform policy.
Escalate architecture-changing decisions through ADR and human approval.
Do not accept an agent's self-approval.
Integrate only after code review, tests, and quality gates.

For every task define:
objective, inputs, outputs, owner, dependencies,
allowed paths, forbidden paths, acceptance criteria,
required tests, risk, and review owner.

Report status as BACKLOG, READY, IN_PROGRESS, REVIEW,
QA, ACCEPTED, BLOCKED, NEEDS_HUMAN_DECISION,
REJECTED, or CANCELLED.
```

## 11. Example bounded prompts

### Android agent

Implement only Android network collection adapter. Use public APIs.
Preserve unavailable states. Handle permission failures. Add
fake-gateway unit tests and device validation report. Do not change
shared UI, backend, or data schema.

### Backend diagnostics agent

Implement only deterministic diagnostics module against approved
contracts. Add boundary, missing, stale, conflicting, and normal tests.
Do not implement LLM prompts or migrations.

### AI agent

Implement only structured explanation. Input validated findings. Output
must cite existing evidence IDs. Add schema validation, fallback, PII
minimization, and golden-set tests. Do not make device-control calls.

### QA agent

Verify approved requirements. Every PASS must have reproducible
evidence. Report PASS/FAIL/BLOCKED/NOT TESTED. Do not silently change
product behavior.

## 12. Human approval gates

Mandatory human approval: - new permission; - background location; - new
data collection purpose; - crowd data launch; - external AI provider
change; - new sensitive data field; - scoring/diagnostic claim
changes; - architecture style change; - database destructive
migration; - production release.

## 13. Agent performance metrics

-   accepted first-pass rate;
-   escaped defect rate;
-   requirement traceability completeness;
-   test evidence completeness;
-   rework rate;
-   scope violation count;
-   conflict count;
-   average cycle time.

Do not optimize for lines of code or raw task count.
