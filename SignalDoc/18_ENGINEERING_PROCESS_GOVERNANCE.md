# SignalBoost AI --- Engineering Process, SDLC & Governance

## 1. Lifecycle

Discover → Research → Define → Design → Contract → Implement → Verify →
Release → Operate → Learn.

## 2. Work item types

-   Epic: user/business outcome.
-   Feature: coherent capability.
-   Story: user-visible behavior.
-   Task: bounded engineering work.
-   Spike: time-boxed uncertainty reduction.
-   Defect: mismatch from expected behavior.
-   ADR: architectural decision.
-   Risk: uncertainty with impact and mitigation.

## 3. Workflow

Backlog → Ready → In Progress → Code Review → QA → Accepted → Released.

Blocked work must state blocker, owner, next action, and review date.

## 4. Branching

-   `main`: releasable.
-   `develop`: optional integration branch.
-   `feature/SBA-123-name`.
-   `fix/SBA-456-name`.
-   `release/x.y.z`.
-   `hotfix/SBA-789-name`.

Protect main. Require PR/MR, CI, review, and signed commits where policy
requires.

## 5. Commit convention

`type(scope): short description`

Types: feat, fix, docs, test, refactor, perf, build, ci, security.

## 6. PR template

``` markdown
## Summary
## Requirement IDs
## Scope and non-scope
## Architecture impact
## API / database impact
## Privacy and security impact
## Tests and evidence
## Known limitations
## Rollback
## Reviewer checklist
```

## 7. Definition of Ready

-   problem and user value understood;
-   requirement ID;
-   acceptance criteria;
-   dependencies known;
-   API/data contracts available;
-   test approach defined;
-   security/privacy impact considered;
-   owner assigned.

## 8. Definition of Done

-   code reviewed;
-   tests pass;
-   error states handled;
-   logs do not expose PII;
-   API/schema docs updated;
-   requirement traceability updated;
-   accessibility/localization considered;
-   limitations recorded;
-   CI green;
-   reviewer acceptance.

## 9. ADR process

ADR includes: - context; - decision; - alternatives; - consequences; -
risks; - migration; - status; - author; - approver; - date.

Architecture decisions cannot be buried only in chat or code comments.

## 10. Versioning

Use semantic versioning for public API/library where suitable. Rules,
score formulas, AI prompts, test methodology, and canonical schemas each
have independent version identifiers.

## 11. Release management

-   release candidate;
-   regression suite;
-   security/privacy review;
-   staging smoke tests;
-   manual approval;
-   staged rollout;
-   monitor;
-   rollback if thresholds exceeded.

## 12. Change management

Any requirement or contract change must update: - PRD/SRS; - TAD/ADR; -
API schema; - data dictionary; - test cases; - agent tasks; - release
notes.

## 13. Risk register cadence

Review weekly during active development and before each release. Risks
need owner, likelihood, impact, mitigation, trigger, and status.

## 14. Meeting cadence

-   Weekly product/engineering planning.
-   Architecture review for ADRs.
-   Short integration sync as needed.
-   QA/release readiness review.
-   Post-release retrospective.

Keep meetings decision-oriented; store decisions in docs.
