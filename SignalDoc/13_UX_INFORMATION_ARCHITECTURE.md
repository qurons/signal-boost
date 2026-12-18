# SignalBoost AI --- UX, Information Architecture & Design System

## 1. UX goals

-   First useful result with minimal friction.
-   Explain permissions before requesting them.
-   Distinguish measurement from interpretation.
-   Show uncertainty without confusing users.
-   Make professional details discoverable but not overwhelming.
-   Avoid misleading "signal booster" imagery or claims.

## 2. Navigation

MVP bottom navigation: 1. Home 2. Diagnose 3. History 4. Settings

Professional Mode adds contextual tabs: - Live; - Radio; -
Performance; - Details.

## 3. Screen inventory

  -----------------------------------------------------------------------
  Screen                  Purpose                 Main action
  ----------------------- ----------------------- -----------------------
  Welcome                 Explain product promise Continue
                          and limits              

  Capability intro        Explain device-specific Check phone
                          availability            

  Permission education    Explain specific        Continue to system
                          permission              prompt

  Home                    Current network summary Diagnose now

  Diagnostic progress     Show steps and cancel   Cancel

  Result                  Explain finding and     View recommendation
                          evidence                

  Recommendation          Steps and expected      I did this
                          outcome                 

  Retest                  Repeat comparable test  Start retest

  Comparison              Show measured delta and Save
                          limitations             

  Live monitor            Foreground real-time    Stop monitoring
                          metrics                 

  History                 Browse past sessions    Open session

  Professional detail     Raw metrics and charts  Export

  Privacy                 Consent and data        Update choice
                          controls                

  Settings                Mode, language,         Save
                          account, support        
  -----------------------------------------------------------------------

## 4. Result information hierarchy

1.  Plain-language status.
2.  What was measured.
3.  What the evidence suggests.
4.  Confidence and why.
5.  What cannot be known.
6.  One primary next step.
7.  Retest CTA.
8.  Expandable technical detail.

Avoid presenting a numerical score without context.

## 5. Permission UX

Before system prompt: - explain what feature needs the permission; -
explain what data is read; - explain whether data leaves the device; -
provide "Not now"; - show alternate functions available without
permission.

Never imply that permission is required if it is only optional for an
advanced feature.

## 6. Simple Mode

Use terms such as: - "Signal strength" - "Connection response time" -
"Connection stability" - "We need more information"

Technical terms can appear in an expandable "Details" section.

## 7. Professional Mode

Show: - metric name; - value/unit; - availability; - freshness; -
source; - chart range; - network technology; - session ID; - method
version; - diagnostic rule references.

## 8. Visual design principles

-   high contrast and accessible typography;
-   consistent status colors, never color alone;
-   clear units and sign conventions;
-   charts with zero/negative axis handling appropriate to metric;
-   no deceptive animation during test;
-   explicit "test in progress" and "cancel";
-   avoid red/green-only diagnosis;
-   support dynamic font sizes and screen readers.

## 9. UX writing rules

Use: - "The results are consistent with..." - "This test cannot
confirm..." - "The metric was unavailable on this device." - "Try this
and run another test."

Avoid: - "Your operator is definitely throttling you." - "We boosted
your signal." - "Your tower is exactly X meters away" unless a validated
and permitted source supports it. - "5G is always faster."

## 10. Localization

Initial language decision must be explicit. Recommended content model: -
English as canonical source; - Uzbek and Russian as early additional
languages if target market requires; - string IDs, pluralization,
locale-aware number/date/unit; - translation review by a fluent human; -
do not machine-translate sensitive consent text without review.

## 11. Usability testing

Tasks: - complete first diagnosis; - understand difference between
signal and internet speed; - explain what confidence means; - find why a
metric is unavailable; - change consent; - delete history; - run a
comparable retest.

Measure task success, time, comprehension, and user confidence.
