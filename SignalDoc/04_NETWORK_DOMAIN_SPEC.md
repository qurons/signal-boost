# SignalBoost AI --- Network Domain & Radio Engineering Specification

## 1. Purpose

Define the network concepts, measurement layers, canonical terminology,
data-quality rules, and diagnostic boundaries used throughout the
product. This document prevents mixing radio measurements with
end-to-end internet experience.

## 2. Network layers

### Layer A --- Radio access

Cellular: - RAT: GSM, UMTS/WCDMA, LTE, NR. - LTE metrics: RSRP, RSRQ,
RSSI, RSSNR; CQI and Timing Advance where available. - NR metrics:
SS-RSRP, SS-RSRQ, SS-SINR and related values only where public platform
APIs expose them. - Cell identity, PCI, band, bandwidth, aggregation
details only when exposed and verified.

Wi-Fi: - RSSI in dBm where available. - Frequency/band/channel and link
speed where exposed. - Link rate is not the same as internet
throughput. - Wi-Fi RSSI does not describe WAN/backhaul quality.

### Layer B --- IP connectivity

-   Active network.
-   Internet validation.
-   Captive portal state.
-   DNS resolver configuration.
-   IP family IPv4/IPv6.
-   Default route and link properties where platform permits.

### Layer C --- Transport and endpoint

-   TCP connect/handshake duration.
-   TLS handshake duration.
-   HTTP response timing.
-   Throughput.
-   RTT.
-   Jitter.
-   Packet loss with explicit measurement protocol.

### Layer D --- Application experience

-   Web page load profile.
-   Video start/buffering profile.
-   Interactive latency profile.
-   User-selected service category. Do not infer third-party app
    behavior without a permitted, documented test.

## 3. Radio metrics glossary

  -------------------------------------------------------------------------------------------
  Metric            Meaning                             Unit              Important
                                                                          limitation
  ----------------- ----------------------------------- ----------------- -------------------
  RSRP              LTE reference signal received power dBm               Not total
                                                                          throughput

  RSRQ              LTE reference signal received       dB                Depends on radio
                    quality                                               conditions and load

  RSSI              Received signal strength indication dBm               Includes broader
                                                                          received power

  RSSNR             Android LTE reference signal SNR    dB                Android API may
                    metric                                                return unavailable

  SINR              Signal-to-interference-plus-noise   dB                Must preserve exact
                    ratio                                                 source/definition

  SS-RSRP           NR SS block reference signal        dBm               Availability varies
                    received power                                        

  SS-RSRQ           NR SS block reference signal        dB                Availability varies
                    received quality                                      

  SS-SINR           NR SS block                         dB                Availability varies
                    signal-to-interference-plus-noise                     
                    ratio                                                 

  CQI               Channel quality indicator           index             Not a direct user
                                                                          speed value

  PCI               Physical cell identity              integer           Not globally unique

  Cell ID           Network cell identifier             encoded value     Privacy and
                                                                          operator-specific
                                                                          encoding

  Timing Advance    LTE timing adjustment               API-defined unit  Not a reliable
                                                                          direct distance
                                                                          estimate
  -------------------------------------------------------------------------------------------

Never label Android `getRssnr()` as universally equivalent to every
vendor's SINR implementation. Preserve source metric name and API.

## 4. Signal bars vs radio quality vs user experience

Signal bars are a coarse OS abstraction. They are not a direct measure
of: - available bandwidth; - cell congestion; - backhaul capacity; -
latency; - DNS health; - remote server capacity.

A strong RSRP with poor throughput is possible. A weak RSRP with
reasonable throughput is also possible. Diagnosis must use
contemporaneous observations.

## 5. Network generation and 5G

-   5G icon does not necessarily imply all user traffic is carried over
    a standalone 5G core.
-   NSA and SA architecture differ.
-   LTE anchor and NR secondary cell may coexist in NSA.
-   Carrier aggregation and dual connectivity information may be
    inaccessible to ordinary apps.
-   Do not infer 5G SA/NSA from marketing icon alone unless API evidence
    supports it.
-   Band/frequency calculations must be sourced from actual channel/band
    data and correct regional mapping.

## 6. Canonical measurement envelope

Every metric record contains: - metric code; - raw value; - normalized
value (optional); - unit; - source API / test method; - observed
timestamp; - collection timestamp; - availability status; - freshness
status; - quality flags; - platform and API version; - measurement
method version.

Suggested availability: `AVAILABLE`, `PERMISSION_REQUIRED`,
`OS_RESTRICTED`, `DEVICE_UNSUPPORTED`, `TEMPORARILY_UNAVAILABLE`,
`NOT_APPLICABLE`.

Suggested quality: `VALID`, `STALE`, `OUT_OF_RANGE`, `NOISY`, `DERIVED`,
`ESTIMATED`, `DEVICE_REPORTED`.

## 7. Diagnostic hypothesis taxonomy

-   RADIO_POWER_LIMITATION
-   RADIO_QUALITY_LIMITATION
-   WIFI_LINK_LIMITATION
-   ACCESS_NETWORK_UNAVAILABLE
-   DNS_RESOLUTION_DELAY
-   HIGH_RTT
-   HIGH_JITTER
-   OBSERVED_PACKET_LOSS
-   LOW_THROUGHPUT
-   ENDPOINT_LIMITATION_POSSIBLE
-   TRANSPORT_PATH_LIMITATION_POSSIBLE
-   DEVICE_OR_OS_LIMITATION
-   INSUFFICIENT_EVIDENCE

The word "possible" is intentional. End-user measurements rarely
identify the exact network element causing the issue.

## 8. Confidence model

Confidence is not an LLM intuition. It is a calibrated assessment based
on: - measurement completeness; - freshness; - repeatability; -
consistency across independent tests; - device/API reliability; -
specificity of the rule; - alternative hypotheses.

Use low/medium/high initially; numeric probabilities only after
calibration against labelled data. Do not imply a 0.83 confidence means
an 83% real-world probability unless calibration proves it.

## 9. Scoring rules

-   Keep component scores separate.
-   Version scoring formulas.
-   Do not impute missing values as worst possible.
-   Apply a minimum data completeness threshold.
-   Show sample count and timestamp.
-   Avoid cross-device comparison until device/API bias is studied.
-   Avoid operator ranking without statistically adequate,
    representative samples.

## 10. 3GPP and Android terminology

Android LTE public API documents RSRP/RSRQ/RSSI/RSSNR and can return
`UNAVAILABLE`. NR public APIs should be reviewed per Android SDK
version. 3GPP NR physical measurement definitions are distinct and
should not be collapsed into generic "signal strength".

References: - Android LTE API:
https://developer.android.com/reference/android/telephony/CellSignalStrengthLte -
Android NR API:
https://developer.android.com/reference/android/telephony/CellSignalStrengthNr -
Android connectivity state:
https://developer.android.com/develop/connectivity/network-ops/reading-network-state -
3GPP TS 38.215 measurement definitions:
https://www.3gpp.org/ftp/Specs/archive/38_series/38.215/
