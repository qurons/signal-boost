# SignalBoost AI --- Product Strategy & PRD

**Version:** 2.0.0 \| **Status:** Proposed baseline \| **Owner:**
Product

## 1. Executive product thesis

SignalBoost AI helps people understand the quality of their mobile and
Wi-Fi connectivity, distinguish likely causes of poor experience, and
take useful actions. The product competes on interpretation and outcome
verification, not merely raw signal display.

### Positioning statement

For smartphone users who experience unreliable connectivity, SignalBoost
AI is a connectivity diagnostic assistant that combines radio
observations, end-to-end performance tests, and explainable diagnostics
to show what is known, what is uncertain, and what to try next.

### Product category

Mobile Network Diagnostics & Network Experience Intelligence.

### What it is not

-   a physical signal booster;
-   an operator network management tool;
-   a guaranteed cell tower locator;
-   an RF engineering scanner with privileged modem access;
-   a universal speed guarantee.

## 2. User problems and jobs

  -----------------------------------------------------------------------
  Problem                 User question           Product response
  ----------------------- ----------------------- -----------------------
  Slow internet           Why is it slow?         Layered diagnostic

  Weak coverage           Is radio power low?     Supported radio
                                                  metrics + availability

  Strong signal, slow     Why is speed poor       Radio/performance
  data                    despite bars?           decomposition

  Video/game lag          Is latency/jitter the   Interactive performance
                          issue?                  profile

  Intermittent connection Is it unstable?         Time series and retest

  Wi-Fi trouble           Is local Wi-Fi weak or  Wi-Fi link vs WAN tests
                          upstream internet slow? 

  Choosing location       Where have I had better Personal history first;
                          service?                crowd insight later

  Technical investigation What are the raw        Professional Mode
                          values?                 
  -----------------------------------------------------------------------

## 3. Differentiation strategy

### D1. Evidence Graph

Each user-facing conclusion links to specific measurements, timestamps,
quality flags, and rule IDs. A claim cannot be shown without evidence or
an explicit uncertainty label.

### D2. Multi-layer diagnosis

Separate: - cellular radio; - Wi-Fi access link; - IP reachability; -
DNS; - latency and jitter; - throughput; - endpoint/server behavior; -
application-specific experience.

### D3. Closed-loop recommendation

A recommendation is not considered successful until a comparable retest
is completed or user feedback is recorded.

### D4. Personal baseline

Build an on-device baseline of the user's own locations/times without
uploading exact location by default. Compare current result to the
user's own historical median and variability.

### D5. Device capability transparency

Show what this phone can measure, what is blocked by OS/OEM, and why. Do
not hide missing metrics.

### D6. Privacy-preserving crowd intelligence

Long-term moat: high-quality, consented, aggregated real-world network
measurements with sample-quality labels.

## 4. Product principles

-   Helpful before technical.
-   Evidence before AI prose.
-   Honest uncertainty over false certainty.
-   No deceptive "boost" claims.
-   Minimal permissions.
-   User control over measurement and upload.
-   Avoid expensive or battery-heavy background work.
-   Every score must be explainable and versioned.
-   The product should degrade gracefully on unsupported devices.

## 5. Personas and experience modes

### Simple Mode

Audience: everyday user. - Plain language. - One main status. - Three
most relevant findings maximum. - No raw RF terminology unless
expanded. - Short, safe action steps. - "Why we think this" expandable
evidence.

### Professional Mode

Audience: technical user. - Raw supported metrics and units. -
Serving/neighbor cell metadata where public API provides it. - Network
generation and capability profile. - Time-series charts. - Measurement
quality and stale flags. - CSV/JSON export. - Rule IDs and diagnostic
details.

Both modes use the same underlying report and data model.

## 6. Feature roadmap

### MVP P0

-   onboarding and permission education;
-   capability scan;
-   current connection summary;
-   quick diagnostic;
-   download/upload/latency;
-   deterministic rule engine;
-   AI explanation with schema validation;
-   Simple and Professional Mode;
-   local history;
-   offline fallback.

### MVP P1

-   DNS diagnostics;
-   jitter and carefully defined packet-loss measurement;
-   before/after comparison;
-   personal baseline;
-   shareable report;
-   user feedback.

### V1.1

-   richer Wi-Fi diagnostics;
-   multiple test endpoints;
-   diagnostic history trends;
-   scheduled user-triggered test reminders (not continuous tracking);
-   additional localization;
-   premium features.

### V2

-   privacy-preserving crowd map;
-   aggregated operator/network experience comparison;
-   personal signal history map;
-   network quality by time-of-day;
-   opt-in field test mode.

### V3 / B2B

-   fleet dashboard;
-   organization accounts;
-   bulk report and API;
-   managed test campaigns;
-   aggregated regional analytics.

## 7. Prioritization

Use RICE or weighted scoring, but apply hard gates: - legal/policy
feasibility; - platform API feasibility; - privacy impact; - evidence
quality; - battery/data usage.

Priority = user value × confidence × reach ÷ effort, adjusted by risk.
High-risk or unsupported features cannot be prioritized solely by
estimated engagement.

## 8. Core user journeys

### J1 Quick Diagnose

Open → explain current connection → capability-aware collection → test →
findings → explanation → action → retest → save.

### J2 "Signal is good but internet is slow"

Collect radio and performance in the same time window → compare →
identify that radio alone does not explain low throughput → test
alternate endpoints/DNS → present possible causes and unknowns.

### J3 Wi-Fi vs cellular

User explicitly chooses test path → verify active transport → run
separate tests → do not silently switch network mid-test → compare same
endpoint/method.

### J4 Personal baseline

Capture repeated opt-in samples → aggregate locally by user-selected
place label or coarse context → compare against personal distribution →
avoid public exposure.

### J5 Professional investigation

Select metrics → view freshness/availability → start bounded capture →
export data with privacy warning.

## 9. Product score design

Do not use one unexplained "signal score". Show distinct dimensions: -
Radio Quality. - Internet Performance. - Stability. -
DNS/Reachability. - Confidence/Data Completeness.

An overall experience indicator may be added only if: - weights are
empirically calibrated; - version is visible in report metadata; -
missing data is not treated as zero; - confidence is displayed; - user
can inspect component scores.

## 10. Monetization hypotheses

### Free

-   quick diagnostics;
-   limited speed tests;
-   basic history;
-   basic Simple Mode;
-   transparent permission/capability information.

### Premium

-   advanced history and trends;
-   deeper Professional Mode views;
-   extended report/export;
-   personal baseline analytics;
-   more comparisons;
-   premium AI explanations where cloud inference cost justifies it.

### B2B

-   fleet analytics;
-   managed test campaigns;
-   team reports;
-   aggregated API.

No paywall should suppress critical limitations, privacy controls, or
safety information. Subscription value must be validated through
interviews and experiments.

## 11. Success metrics

North-star: Useful Diagnosis Rate.

Funnel: - install → onboarding complete; - first measurement started; -
first diagnosis completed; - recommendation viewed; - retest
completed; - helpfulness feedback; - return within 7 days.

Quality: - measurement success by OEM/API; - diagnosis evidence
coverage; - unsupported claim rate; - AI schema-valid rate; - fallback
rate; - false-positive/false-negative review; - crash-free sessions; -
energy and data consumption.

## 12. Product experiments

1.  Simple Mode result comprehension test.
2.  Evidence expandable vs always visible.
3.  One-step recommendation vs multi-step checklist.
4.  AI explanation vs rule-only explanation.
5.  Before/after retest completion.
6.  Personal baseline usefulness.
7.  Consent explanation comprehension.

Each experiment needs hypothesis, target cohort, primary metric,
guardrail metrics, sample rationale, duration, and stop criteria.

## 13. Product risks

-   Users interpret signal bars as internet quality.
-   AI overstates operator congestion.
-   Inconsistent device metrics erode trust.
-   Speed-test servers bias results.
-   Crowd map creates privacy risk.
-   Users expect the app to physically boost signal.
-   Feature parity expectation on iOS.

Mitigation: clear positioning, evidence, capability matrix, method
disclosure, consent, and careful store copy.
