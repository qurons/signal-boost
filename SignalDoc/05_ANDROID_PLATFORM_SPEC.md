# SignalBoost AI --- Android Platform Engineering Specification

## 1. Scope

Define Android-specific collection, permissions, compatibility,
lifecycle, battery, and testing. All Android APIs are isolated behind
platform adapters; shared domain code must not import Android framework
types.

## 2. Platform components

-   `TelephonyManager`: telephony service and cell info.
-   `TelephonyCallback`: event-driven changes where supported.
-   `CellInfo` and subclasses: serving/neighbor information when
    returned.
-   `CellSignalStrengthLte`: LTE signal metrics.
-   `CellSignalStrengthNr`: NR signal metrics.
-   `ConnectivityManager`: active network and capability changes.
-   `NetworkCapabilities`: transport and capabilities.
-   `LinkProperties`: DNS servers, routes, link information.
-   `LocationManager` only if a feature has a justified, approved
    location need.
-   Android Keystore for cryptographic material.
-   WorkManager only for appropriate deferrable work; not for live
    continuous monitoring.

## 3. Collection design

### 3.1 Capability probe

On first use and after relevant OS/app changes: 1. detect SDK level; 2.
detect required API classes/methods; 3. check permission state; 4. query
platform adapter; 5. map to capability statuses; 6. store capability
profile version; 7. expose human-readable limitation.

### 3.2 Collection modes

-   One-shot snapshot: user-triggered.
-   Foreground live monitor: user explicitly starts; bounded duration
    and visible UI.
-   Background: disabled in MVP unless a later user-facing core feature
    justifies it and policy review approves it.

### 3.3 Event-driven over polling

Prefer callbacks for network/cell changes. If polling is needed: -
define minimum interval; - cap duration; - stop when screen/session
ends; - use battery tests; - avoid high-frequency polling as a default.

## 4. Permissions matrix

  ------------------------------------------------------------------------------
  Permission                     Potential purpose       MVP policy
  ------------------------------ ----------------------- -----------------------
  `ACCESS_NETWORK_STATE`         Determine network state Request as needed

  `INTERNET`                     Run network tests/API   Required

  `READ_PHONE_STATE`             Some telephony/cell     Request only if needed
                                 info access             and policy-reviewed

  `ACCESS_FINE_LOCATION`         Certain cell            Request only with clear
                                 information access on   feature rationale
                                 some Android versions   

  `ACCESS_COARSE_LOCATION`       Coarse location feature Only if feature needs
                                                         it

  `ACCESS_BACKGROUND_LOCATION`   Background location     Not requested in MVP

  Notification permission        User-visible            Only if relevant to
                                 long-running test       supported OS behavior
                                 status                  
  ------------------------------------------------------------------------------

Exact runtime requirements vary by API level and method. Validate
manifest and runtime behavior against current Android documentation and
Play policy before release.

## 5. Telephony implementation rules

-   Use application context where possible.
-   Handle `SecurityException`.
-   Handle empty/null cell info.
-   Handle `CellInfo.UNAVAILABLE`.
-   Never map `UNAVAILABLE` to zero.
-   Preserve registered/serving status where exposed.
-   Record age/timestamp if supplied.
-   Avoid assuming first cell in list is always serving.
-   Avoid treating PCI as globally unique.
-   Treat operator display name as user-facing metadata, not a
    guaranteed stable identifier.
-   Support subscription-aware APIs carefully; dual SIM behavior must be
    tested.
-   Keep OEM-specific quirks in adapter capability profiles, not domain
    rules.

## 6. Connectivity implementation

Use `ConnectivityManager` and callbacks to observe: - active
transport; - validated internet; - captive portal; - network
capabilities; - link properties; - DNS resolver addresses where
available; - transitions and disconnections.

Do not assume a cellular network is the default route while Wi-Fi is
active. Bind a test socket to a selected network only if product
behavior and platform API allow it, and clearly label the tested
transport.

## 7. Android canonical adapter interface

``` kotlin
interface AndroidNetworkDataSource {
    suspend fun getCapabilities(): DeviceNetworkCapabilities
    suspend fun captureCellularSnapshot(subscriptionId: Int?): CellularSnapshot
    fun observeConnectivity(): Flow<ConnectivitySnapshot>
}
```

Platform output is mapped into shared DTOs. No Android framework object
crosses into shared domain or persisted JSON.

## 8. OEM validation

Minimum test classes: - Google Pixel; - Samsung Galaxy; -
Xiaomi/Redmi; - OnePlus or another major OEM; - lower-cost Android
device; - dual-SIM device; - LTE-only and 5G-capable device.

For each test record: - exact model and chipset family; - Android
build/API; - carrier/SIM configuration; - RAT; - permissions; - values
exposed; - stale/unavailable frequency; - app behavior; - battery
impact; - test date.

Do not claim universal support based on one phone.

## 9. Android lifecycle and battery

-   Live monitoring stops on user stop, screen/session lifecycle, or
    configured time cap.
-   No hidden continuous service.
-   Long-running user-initiated tasks must comply with current
    foreground-service rules and declarations.
-   Test cancel must cancel network calls and collection.
-   Avoid wake locks unless justified.
-   Battery tests include idle, active monitor, speed test, and repeated
    diagnosis.
-   Respect Doze and background restrictions.

## 10. Testing

-   Unit tests with fake telephony gateway.
-   Permission tests: granted, denied, revoked.
-   API-level compatibility tests.
-   Instrumentation tests on real hardware.
-   Dual SIM and network switching tests.
-   No SIM, airplane mode, captive portal, Wi-Fi-only, cellular-only.
-   OEM regression suite.

## 11. Store policy checklist

-   Every sensitive permission tied to a core feature.
-   In-app disclosure before system prompt.
-   Privacy policy accurately reflects collection.
-   Data Safety form matches actual behavior and SDKs.
-   No background location in MVP.
-   Recheck policy at submission time.

## 12. Official references

-   CellSignalStrengthLte:
    https://developer.android.com/reference/android/telephony/CellSignalStrengthLte
-   CellSignalStrengthNr:
    https://developer.android.com/reference/android/telephony/CellSignalStrengthNr
-   TelephonyManager:
    https://developer.android.com/reference/android/telephony/TelephonyManager
-   Connectivity state:
    https://developer.android.com/develop/connectivity/network-ops/reading-network-state
-   Play sensitive permissions:
    https://support.google.com/googleplay/android-developer/answer/16558241
