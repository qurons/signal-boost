# SignalBoost AI --- Quality Assurance & Test Strategy

## 1. Quality objectives

Verify correctness, device compatibility, measurement validity, privacy,
security, performance, accessibility, and AI explanation quality.

## 2. Test pyramid

1.  Unit tests.
2.  Component tests.
3.  Repository/integration tests.
4.  API contract tests.
5.  Real-device tests.
6.  End-to-end user journey tests.
7.  Performance/load tests.
8.  Security/privacy tests.
9.  AI golden-set evaluation.

## 3. Test layers

### Domain

-   metric normalization;
-   availability mapping;
-   rule thresholds;
-   confidence;
-   score calculation;
-   missing/stale data;
-   conflicting evidence.

### Platform

-   permission states;
-   telephony callback;
-   connectivity transitions;
-   dual SIM;
-   API level differences;
-   OEM differences;
-   no SIM/airplane mode.

### Performance tests

-   endpoint health;
-   throughput stability;
-   latency sample quality;
-   jitter formula;
-   packet loss method;
-   DNS failure;
-   test cancellation;
-   data usage;
-   network transition during test.

### Backend

-   auth and authorization;
-   idempotency;
-   pagination;
-   validation;
-   database migration;
-   provider timeout;
-   rate limit;
-   deletion workflow.

### AI

-   schema validity;
-   evidence reference validity;
-   unsupported claim detection;
-   abstention;
-   prompt injection;
-   PII redaction;
-   fallback;
-   provider outage.

## 4. Device matrix

Select actual available devices across: - Pixel; - Samsung; -
Xiaomi/Redmi; - OnePlus/other OEM; - budget Android; - dual SIM; - LTE
and 5G; - different Android API levels.

A device matrix row must record exact model/build and test date. Do not
claim a whole OEM family is supported from one device.

## 5. Core scenarios

-   first launch;
-   no permission;
-   permission denied permanently;
-   permission revoked;
-   no SIM;
-   dual SIM;
-   Wi-Fi only;
-   cellular only;
-   captive portal;
-   airplane mode;
-   weak signal;
-   strong signal / low throughput;
-   5G NSA/SA where available;
-   handover during test;
-   DNS failure;
-   endpoint failure;
-   AI timeout;
-   malformed AI output;
-   offline mode;
-   low battery;
-   app backgrounded;
-   user cancellation;
-   user deletes data;
-   crowd consent disabled.

## 6. Golden dataset

Each case: - case ID; - platform/device profile; - raw inputs; -
availability and quality flags; - expected rule findings; - expected
confidence; - allowed claims; - forbidden claims; - recommended
action; - expected fallback.

Golden cases are reviewed by a network domain expert. Synthetic data
tests logic but cannot establish real-world diagnostic accuracy.

## 7. Test evidence

Every test report includes: - commit/build ID; - environment; -
device/API; - test data; - steps; - expected result; - actual result; -
logs/screenshots where safe; - PASS/FAIL/BLOCKED/NOT TESTED; - defect
IDs.

## 8. Release gates

-   no open critical/high security defect;
-   all P0 acceptance criteria pass;
-   no unsupported metric fabrication;
-   AI factuality threshold met;
-   permission/consent tests pass;
-   deletion test passes;
-   crash/performance reviewed;
-   rollback validated.

## 9. QA status vocabulary

-   PASS: reproducible evidence exists.
-   FAIL: requirement not met.
-   BLOCKED: cannot test due external dependency.
-   NOT TESTED: no evidence.
-   WAIVED: explicit human approval with risk and expiry; cannot waive
    privacy/legal/security mandatory requirements.
