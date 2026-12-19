# Phase 0 (`SBA-0003`) — Android Permission Behavior Review

**Owner:** AG-05 (Android Platform) / AG-13 (Security & Privacy)
**Sources:** `SignalDoc/05_ANDROID_PLATFORM_SPEC.md` (Sections 4, 10, 11), `SignalDoc/14_SECURITY_PRIVACY.md`, `docs/adr/ADR-005-crowd-upload-opt-in.md`, `spikes/android-capability-probe/`, `mobile/androidApp/`
**Status:** REVIEW_COMPLETE (analysis against documented Android behavior; physical-device confirmation runs pending `SBA-0002`)
**Updated:** 2026-12-19

> **Scope rule:** This review covers only the permissions the MVP declares. Any future permission addition (e.g. `POST_NOTIFICATIONS` for a foreground test service) requires its own review pass and a traceability update.

---

## 1. Declared Permission Inventory

| Permission | Protection Level | MVP Purpose | Declared |
|---|---|---|---|
| `INTERNET` | Normal (install-time) | Active measurement traffic, backend API | Yes |
| `ACCESS_NETWORK_STATE` | Normal (install-time) | Transport classification, validated-internet / captive-portal state via `ConnectivityManager` | Yes |
| `READ_PHONE_STATE` | Dangerous (runtime) | Telephony display info and network-type reads where the API gates them | Yes |
| `ACCESS_FINE_LOCATION` | Dangerous (runtime) | `getAllCellInfo()` / `CellInfo` + `CellSignalStrengthLte`/`Nr` snapshots on API 29+ | Yes |
| `ACCESS_BACKGROUND_LOCATION` | — | **Explicitly NOT requested** (CI manifest guard enforces absence) | No |
| `ACCESS_COARSE_LOCATION` | — | Not needed: fine location covers cell-info use case; no separate coarse feature in MVP | No |
| `POST_NOTIFICATIONS` | — | Not needed: no foreground service in MVP; live monitor is UI-bound with a hard time cap | No |

The normal permissions are granted at install time and cannot be revoked by the user; they are not part of runtime flows.

## 2. Documented Runtime Behavior by API Level

Behavior below reflects official Android platform documentation (`SignalDoc/05_ANDROID_PLATFORM_SPEC.md` Section 12 references) across the MVP support window (`minSdk 26` … `targetSdk 36`).

| Behavior | API 26–28 | API 29 (Android 10) | API 30 (Android 11) | API 31+ (Android 12–16) |
|---|---|---|---|---|
| Cell info (`getAllCellInfo`) permission requirement | `ACCESS_COARSE_LOCATION` | `ACCESS_FINE_LOCATION` | `ACCESS_FINE_LOCATION` | `ACCESS_FINE_LOCATION` |
| Runtime prompt model | Runtime dangerous-permission dialog; repeated prompts allowed | Same | Second denial acts as "Don't ask again" (system stops showing the dialog) | Same as API 30 |
| Unused-app permission auto-reset (hibernation) | N/A | N/A | Auto-revoke runtime permissions of unused apps (targetSdk 30+) | Same; app must re-request gracefully |
| `shouldShowRequestPermissionRationale` semantics | true after first denial, false before first ask and after permanent denial | Same | Same, plus false after implicit "don't ask again" | Same |
| Denied-permission API result | `SecurityException` or empty/null data depending on method | Same | Same | Same |

Consequences accepted by design:

1. **Permanent denial is indistinguishable from "never asked"** via `shouldShowRequestPermissionRationale` alone; the app therefore treats "denied" as a stable capability state (`PERMISSION_REQUIRED`) instead of re-prompting aggressively.
2. **Auto-reset (hibernation) means permissions can silently return to denied** between sessions; capability state must be re-probed at session start, never cached as permanently granted.
3. **No background location** means no cell-info collection while the app is not in the foreground; the MVP's user-triggered model makes this a non-issue.

## 3. Implemented App Behavior (Code Evidence)

| Scenario (matches `OEM_DEVICE_MATRIX.md` Section 2) | Implementation | Evidence |
|---|---|---|
| Permission education before system prompt (`FR-CAP-001`) | In-app disclosure card precedes `ActivityCompat.requestPermissions` | `mobile/androidApp/.../MainActivity.kt` (permission education flow, request at line ~1278) |
| Minimum necessary set (`FR-CAP-002`) | Manifest declares exactly the 4 permissions in Section 1; zero `ACCESS_BACKGROUND_LOCATION` enforced in CI | `mobile/androidApp/src/main/AndroidManifest.xml`, `.github/workflows/ci.yml` |
| P0: both denied | Connectivity/transport diagnostics continue; cellular metrics report `PERMISSION_REQUIRED` (never fabricated as `0`) | `MainActivity.kt:1089–1090` (state display), `MainActivity.kt:1745` (`PERMISSION_REQUIRED` rendering), `GOLD-008`/`GOLD-009` golden cases |
| P1: phone granted, location denied | Telephony display info available; cell-info metrics stay `PERMISSION_REQUIRED` | Same as above; per-permission checks (`hasReadPhoneStatePermission`, `hasFineLocationPermission`, `MainActivity.kt:1278–1279`) |
| P2: both granted | Full public `CellInfo` snapshot with availability metadata | `spikes/android-capability-probe/` capability engine (6/6 fake-gateway tests) |
| P3: revoked mid-session | `SecurityException` handled; state degrades to `PERMISSION_REQUIRED` without crash (`FR-CAP-003`) | Platform spec Section 5 rules; `SBA-0001` denied/revoked tests |
| Result handling | `onRequestPermissionsResult` updates capability state and re-renders | `MainActivity.kt:185–190` |

## 4. Findings & Gaps

| # | Finding | Severity | Action |
|---|---|---|---|
| F-1 | Runtime behavior P0–P3 is verified against fake gateways and unit tests only; physical OEM behavior (dialog phrasing, hibernation timing, OEM permission managers like MIUI) is unverified | Medium | Run the Section-2 matrix on physical devices (`SBA-0002`); record per-device deviations in `OEM_DEVICE_MATRIX.md` |
| F-2 | Hibernation auto-reset is handled by design (state re-probed per session) but has no automated regression test simulating revocation between process deaths | Low | Add instrumentation coverage in the `SBA-0002` device pass; unit-level revocation is already covered by the P3 scenario |
| F-3 | If a foreground test service is introduced post-MVP (e.g. long drive-test mode), `POST_NOTIFICATIONS` (API 33+) and FGS declarations enter scope | Info | Re-open this review and update the store-policy checklist before implementation |

## 5. Store-Policy Alignment Check (Spec Section 11)

- [x] Every declared dangerous permission is tied to a core diagnostic feature (cell-info collection).
- [x] In-app disclosure precedes the system prompt.
- [x] No background location.
- [x] Data Safety form scope matches actual behavior (no personal DNS/browsing inspection; see `MEASUREMENT_PROTOTYPE_PLAN.md` Section 6.1 privacy invariant).
- [ ] Play Console declaration re-check at submission time (release task, Gate G4/G5).

## 6. Verdict

`SBA-0003` analysis is **complete at documentation level**: the MVP permission set is minimal, documented per API level, and the implemented denial/revocation behavior matches the spec. The gate-blocking remainder is **physical-device confirmation**, tracked under `SBA-0002` rows DEV-01…DEV-05 and scenarios P0–P3 in `OEM_DEVICE_MATRIX.md`.
