# SignalBoost AI --- Research Register, Technical Sources & Evidence Log

**Research snapshot date:** 2026-12-18\
**Purpose:** Track external evidence used in the architecture. Official
documentation is preferred. Re-check before implementation and each
store release.

## 1. Android platform APIs

### CellSignalStrengthLte

Official reference:
https://developer.android.com/reference/android/telephony/CellSignalStrengthLte

Relevant findings: - Android documents RSRP, RSRQ, RSSI, RSSNR, CQI, CQI
table index, and Timing Advance methods. - Several values can return
`CellInfo.UNAVAILABLE`. - API introduction levels differ by method. -
The app must preserve unavailable states and must not substitute zero.

### CellSignalStrengthNr

https://developer.android.com/reference/android/telephony/CellSignalStrengthNr

Review exact methods and API levels for the target SDK. Do not infer NR
metric availability from class existence alone.

### Connectivity

https://developer.android.com/develop/connectivity/network-ops/reading-network-state

Android describes ConnectivityManager, Network, NetworkCapabilities, and
LinkProperties for connectivity state and link properties. Use these for
transport/path context; do not assume cellular is the active default
route.

### Google Play sensitive permissions

https://support.google.com/googleplay/android-developer/answer/16558241

The policy requires minimum necessary permission scope and restricts
access to location data beyond the feature's need. Background location
needs compelling core-function justification. MVP therefore excludes
background location.

## 2. Apple platform

### Core Telephony

https://developer.apple.com/documentation/CoreTelephony

Public documentation focuses on cellular service provider information
and current cellular calls. Do not promise Android-style detailed
general-purpose RF metrics on iOS without a verified public API.

### App Privacy

https://developer.apple.com/app-store/app-privacy-details/

App privacy declarations must reflect collected data and its use. Data
processed only on-device and never sent to a server is treated
differently from server-collected data under Apple's disclosure
guidance. Re-check current policy and SDK behavior.

## 3. Kotlin Multiplatform

-   https://kotlinlang.org/multiplatform/
-   https://kotlinlang.org/docs/multiplatform/kmp-overview.html
-   https://kotlinlang.org/docs/multiplatform/compose-multiplatform.html
-   https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html

KMP supports selective code sharing. Compose Multiplatform has stable
mobile targets according to current JetBrains documentation. Version
compatibility across Kotlin, Gradle, AGP, Compose, and Xcode must be
pinned and tested.

## 4. Measurement methodology

### Measurement Lab

-   https://www.measurementlab.net/kb/welcome-to-mlab/
-   https://www.measurementlab.net/tests/ndt/
-   https://github.com/m-lab/ndt-server/blob/main/spec/ndt7-protocol.md

NDT measures application-level throughput and related performance.
Results depend on device, connection, path, and server. Use this to
guide method transparency, not to claim the test isolates the radio
link.

### RIPE Atlas

-   https://atlas.ripe.net/docs/getting-started/user-defined-measurements/
-   https://atlas.ripe.net/docs/apis/rest-api-manual/measurements/creating-measurements/definitions

Measurement types include ping, traceroute, DNS, TLS/SSL, NTP, and HTTP
in supported contexts. This illustrates the value of separate
measurement types and explicit protocol parameters.

### 3GPP

-   https://www.3gpp.org/ftp/Specs/archive/38_series/38.215/

Review current NR physical layer measurement definitions and preserve
terminology.

## 5. Privacy and regulation

-   GDPR principles:
    https://commission.europa.eu/law/law-topic/data-protection/information-business-and-organisations/principles-gdpr_en
-   GDPR legal text: https://eur-lex.europa.eu/eli/reg/2016/679/oj/eng/
-   EDPB small business guide:
    https://www.edpb.europa.eu/sme/learn-the-basics/data-protection-basics_en

Principles include lawfulness/transparency, purpose limitation, data
minimization, accuracy, storage limitation, security, and
accountability. Applicability and lawful basis require
jurisdiction-specific legal review.

## 6. AI risk and observability

-   NIST AI RMF Generative AI Profile:
    https://www.nist.gov/publications/artificial-intelligence-risk-management-framework-generative-artificial-intelligence
-   OWASP LLM Top 10:
    https://owasp.org/www-project-top-10-for-large-language-model-applications/
-   OpenTelemetry mobile conventions:
    https://opentelemetry.io/docs/specs/semconv/mobile/
-   OpenTelemetry semantic conventions:
    https://opentelemetry.io/docs/specs/semconv/

Use these to inform AI risk controls, observability conventions, and
trace/log/metric consistency.

## 7. Competitor evidence

-   Opensignal apps: https://www.opensignal.com/apps
-   Network Cell Info Lite:
    https://play.google.com/store/apps/details?id=com.wilysis.cellinfolite
-   CellMapper:
    https://play.google.com/store/apps/details?id=cellmapper.net.cellmapper
-   nPerf: https://www.nperf.com/en/nperf-applications
-   Network Signal Guru: https://www.qtrun.com/eng/nsg/

Public descriptions show that speed tests, maps, signal meters, history,
and crowdsourced data already exist. SignalBoost must differentiate
through evidence-linked diagnosis and verified recommendations. Re-test
competitor apps directly for a full competitive audit.

## 8. Evidence quality labels

-   OFFICIAL: official platform/vendor/standards documentation.
-   PRIMARY: product owner's official feature page/listing.
-   SECONDARY: independent analysis.
-   HYPOTHESIS: strategic interpretation requiring validation.
-   UNKNOWN: insufficient evidence.

Every research update records date, URL, finding, confidence, product
implication, and owner.
