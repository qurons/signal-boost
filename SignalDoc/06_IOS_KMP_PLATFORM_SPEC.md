# SignalBoost AI --- iOS & Kotlin Multiplatform Platform Specification

## 1. Strategic decision

Use KMP to share domain logic, canonical models, validation, scoring,
rule engine, API clients, local business workflows, and selected UI.
Keep platform-specific network and permission behavior native.

KMP is not a promise that iOS exposes Android's cellular RF telemetry.
iOS product capability must be defined from public APIs and App Store
policy.

## 2. KMP boundaries

### Shared

-   domain entities and value objects;
-   diagnostics rules and scoring;
-   canonical measurement contracts;
-   validation and mapping;
-   repository interfaces;
-   networking client;
-   local history abstractions;
-   consent state machine;
-   AI request/response schema;
-   localization resources where suitable;
-   UI state and view models if architecture/library compatibility is
    verified.

### Android-specific

-   TelephonyManager;
-   TelephonyCallback;
-   Android permissions;
-   ConnectivityManager;
-   Keystore;
-   Android lifecycle and foreground service.

### iOS-specific

-   CoreTelephony limited carrier/service context;
-   Network framework path monitoring;
-   URLSession-based application tests;
-   Keychain;
-   SwiftUI/Compose interoperability;
-   iOS permission and background execution behavior.

## 3. UI strategy

Recommended baseline: - Shared Compose Multiplatform for common screens
and design system where it provides adequate native UX. - Native SwiftUI
escape hatches for platform-specific settings, map experience,
permission education, and system integrations. - Do not force 100% UI
sharing if it degrades platform conventions.

## 4. iOS capability boundary

Apple Core Telephony public documentation focuses on
carrier/service-provider information and current cellular call
information. Do not assume public general-purpose access to
Android-style detailed live RSRP/RSRQ/PCI/band data.

iOS MVP should focus on: - network path status; - Wi-Fi/cellular
transport classification where available; - app-level
throughput/latency/DNS tests; - history; - AI explanation of available
evidence; - limited carrier context if API provides it.

Every unavailable radio metric must display as unsupported/restricted,
not as zero.

## 5. KMP module structure

``` text
shared/
  core/
  domain/
  diagnostics/
  measurement-contracts/
  data/
  networking/
  history/
  consent/
  ai-contracts/
  presentation/
androidApp/
  platform-network/
  platform-permissions/
  secure-storage/
iosApp/
  PlatformNetwork/
  PlatformPermissions/
  SecureStorage/
  SwiftUIHost/
```

## 6. expect/actual and interface guidance

Prefer dependency inversion and interfaces over broad `expect/actual`
use. Use `expect/actual` only for narrow platform primitives where it
improves clarity.

Example:

``` kotlin
interface PlatformNetworkCapabilitiesProvider {
    suspend fun readCapabilities(): DeviceNetworkCapabilities
}

interface SecureTokenStore {
    suspend fun read(): String?
    suspend fun write(token: String)
    suspend fun clear()
}
```

Provide separate implementations in Android and iOS source sets.

## 7. iOS network measurement

-   Use URLSession or a controlled native networking implementation.
-   Record endpoint, protocol, request size, test duration, and
    timestamp.
-   Avoid claiming raw radio metrics.
-   Explain that app-level throughput includes device, access network,
    path, server, and protocol effects.
-   Respect Low Data Mode and user cancellation.
-   Avoid background measurement unless explicitly justified and
    supported.

## 8. Build and compatibility governance

At project start, pin a tested compatibility matrix: - Kotlin; - KMP
Gradle plugin; - Compose Multiplatform; - Compose compiler plugin; -
Gradle; - Android Gradle Plugin; - JDK; - Xcode; - iOS deployment
target; - all KMP libraries.

Do not use dynamic dependency versions. Record matrix in
`gradle/libs.versions.toml` and a compatibility document. Upgrade only
through a planned dependency update PR with CI/device verification.

## 9. iOS test plan

-   supported iOS version matrix;
-   real-device network path tests;
-   Wi-Fi/cellular transition;
-   Low Data Mode;
-   VPN and Private Relay interactions where relevant;
-   permission and privacy behavior;
-   app lifecycle interruption;
-   URLSession cancellation;
-   Keychain lifecycle;
-   Swift/Objective-C interop build;
-   TestFlight release verification.

## 10. Official references

-   Apple Core Telephony:
    https://developer.apple.com/documentation/CoreTelephony
-   Kotlin Multiplatform: https://kotlinlang.org/multiplatform/
-   KMP overview:
    https://kotlinlang.org/docs/multiplatform/kmp-overview.html
-   Compose Multiplatform:
    https://kotlinlang.org/docs/multiplatform/compose-multiplatform.html
-   Compatibility:
    https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html
