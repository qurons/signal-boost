# SignalBoost AI --- Network Measurement Methodology

## 1. Purpose

Make measurements repeatable, interpretable, transparent, and
comparable. A speed-test result is a property of the full test path and
method, not a pure measurement of the radio link or operator alone.

## 2. Measurement principles

-   Define exactly what each test measures.
-   Record endpoint and protocol.
-   Record test version and duration.
-   Show data consumption.
-   Avoid tests that saturate a connection longer than necessary.
-   Separate active tests from passive observations.
-   Preserve raw samples where feasible.
-   Mark incomplete and interrupted tests.
-   Avoid comparing unlike methods.
-   Use multiple endpoints for root-cause hypotheses.
-   Do not equate app-level throughput with theoretical access-link
    capacity.

## 3. Throughput

Report application-level goodput:
`goodput_bps = successfully delivered application payload bits / measurement interval`.

Record: - bytes sent/received; - active duration; - warm-up period; -
sample interval; - endpoint; - protocol; - concurrency/stream count; -
network type; - test version.

Single-stream and multi-stream tests measure different behavior. Do not
compare them as if equivalent. A controlled test can use short bounded
transfers; user-facing method must disclose that server and path affect
results.

## 4. Latency

Measure RTT to defined endpoint. Record: - protocol (ICMP/TCP/HTTPS/QUIC
where applicable); - packet/request count; - timeout; - endpoint
region; - sample distribution.

Report median and percentile distribution where sample count permits. A
single ping is not a robust latency profile.

## 5. Jitter

Define jitter formula before implementation. Example: - collect a
sequence of RTT samples; - calculate absolute difference between
consecutive RTT samples; - report median or mean absolute variation; -
preserve sample count and interval.

Do not label arbitrary RTT standard deviation as standardized network
jitter without naming the method.

## 6. Packet loss

Packet loss requires an explicit packet-based probe with known count and
timeout. TCP retransmission behavior is not identical to end-to-end
packet loss. Report protocol and test limitations. A small sample has
high statistical uncertainty.

## 7. DNS

Record: - query name category (avoid user personal browsing history); -
resolver selected; - query type; - cold/warm cache status if known; -
start/end duration; - response code; - timeout; - transport.

Never capture unrelated DNS history from the user's device.

## 8. Endpoint strategy

Use: - geographically distributed controlled endpoints; - health
checks; - endpoint selection metadata; - fallback endpoint; - regional
load monitoring.

Avoid selecting only the closest endpoint if the goal is diagnosis. A
second endpoint can help detect endpoint-specific behavior. The app
should explain that routing and peering can differ.

## 9. Wi-Fi diagnostics

Separate: - local Wi-Fi signal/link; - router-to-internet access; -
internet endpoint result.

A high Wi-Fi RSSI does not prove good internet. A low Wi-Fi link rate
does not necessarily mean WAN speed is equally low. Where supported,
collect frequency/channel/link properties, but avoid unsupported channel
scanning or invasive behavior.

## 10. Cellular diagnostics

Collect radio metrics only through documented APIs and permissions.
Capture radio and throughput in a close time window, but recognize that
the modem may change cell/RAT during test. Record network transition
events and invalidate or mark mixed tests.

## 11. Repeatability protocol

For product validation: 1. fixed device and OS; 2. fixed SIM/operator;
3. fixed test location and orientation; 4. same test endpoint; 5. same
method version; 6. record time and network load context if available; 7.
repeat multiple times; 8. report median and spread; 9. repeat on
multiple devices/operators.

For user retest, provide a "comparable test" indicator and explain
differences if transport/endpoint/method changed.

## 12. Measurement quality flags

-   VALID
-   PARTIAL
-   CANCELLED
-   TIMEOUT
-   ENDPOINT_UNHEALTHY
-   NETWORK_CHANGED
-   TRANSPORT_CHANGED
-   LOW_SAMPLE_COUNT
-   STALE_RADIO
-   DEVICE_REPORTED
-   DERIVED

## 13. Data usage and battery

Before test, show approximate data usage range. Allow cancel. Limit
duration and payload. Do not run automatic repeated tests in background.
Monitor battery and thermal behavior on representative devices.

## 14. Reference methodologies

-   M-Lab NDT overview:
    https://www.measurementlab.net/kb/welcome-to-mlab/
-   NDT7 protocol:
    https://github.com/m-lab/ndt-server/blob/main/spec/ndt7-protocol.md
-   RIPE Atlas measurement types:
    https://atlas.ripe.net/docs/getting-started/user-defined-measurements/
-   RIPE Atlas definitions:
    https://atlas.ripe.net/docs/apis/rest-api-manual/measurements/creating-measurements/definitions

M-Lab notes that application-level throughput depends on device,
connection, path, and server. This is a critical principle for
SignalBoost AI's user-facing claims.
