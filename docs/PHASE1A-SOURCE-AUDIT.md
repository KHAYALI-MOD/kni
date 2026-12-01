# KNI Phase 1A — Source Audit

Audit date: 2026-12-01  
Audited input: `KNI-Phase1A-source.zip`  
Archive SHA-256: `751a7af39a902d30581a4fbfbda8266101657c84c2ced8da421616d58a92bb02`

## Scope and inventory

The uploaded source archive contained 36 regular files, including the Android app module, Kotlin sources, Room entities/DAOs, manifest, unit/integration tests, documentation, and an initial debug build workflow. The complete source tree has been imported into `feature/kni-phase1a`.

## Implemented in source

- Loopback-only HTTP proxy bound to `127.0.0.1:8080`.
- HTTP/1.0 and HTTP/1.1 request handling.
- HTTPS CONNECT byte tunnel; the proxy does not terminate TLS.
- HTTP/1.1 request/response forwarding and bounded body previews.
- WebSocket Upgrade pass-through (not WebSocket frame parsing).
- Room persistence for traffic records and exact Host Override records.
- Host Override lookup before system DNS in the outbound resolution path.
- Outbound sockets connect to a parsed numeric IP, avoiding a second hostname lookup.
- Hostname remains available as the original request authority; CONNECT tunnels relay the client's TLS bytes unchanged.
- Explicit Android foreground service and native UI.

## Verified source-level execution path

```text
ProxyServer.handleClient
  -> handleHttp / handleConnect
  -> DefaultOutboundConnectionManager.openSocket(host, port)
  -> ResolutionPipeline.resolve(host, port)
  -> HostOverrideEngine.find(host, port)
     -> matching enabled exact rule, if present
     -> otherwise InetAddress.getAllByName (system resolver)
  -> IpValidator.parseNumeric(candidate)
  -> Socket.connect(InetSocketAddress(numericAddress, port))
  -> traffic record stores original hostname, connected IP, and resolution source
```

The integration tests use loopback upstream servers and establish that HTTP and CONNECT requests can select the mapped numeric IP while retaining the original hostname/authority. This does not prove VPNIFY routing on a physical device.

## Protocol hardening completed

### P1 — HTTP Expect: 100-continue

The original eager local `100 Continue` behavior has been removed. KNI now forwards the `Expect` header to upstream, waits for the upstream interim/final response, forwards an upstream `100 Continue`, and only then sends the request body. An early final response such as `417 Expectation Failed` is forwarded without sending the request body upstream.

Regression coverage: loopback integration tests for upstream `100 Continue` followed by a request body, and early `417` rejection with zero body bytes sent. Upstream timeout and client-disconnect cases are not separately covered by a dedicated integration test yet.

### P1 — Transfer-Encoding validation

`Http1Codec.validateBodyFraming()` now rejects empty/malformed transfer-coding list elements and duplicate `chunked` codings. It continues to reject simultaneous Content-Length and Transfer-Encoding and requires chunked to be the final supported framing coding.

Regression coverage: a test validates both a malformed list containing an empty element and duplicate `chunked`.

### P2 — HTTP line ending strictness

`Http1Codec.readLine()` now requires CRLF. LF-only lines and non-empty lines terminated by EOF are rejected.

Regression coverage: tests for LF-only input and unterminated EOF.

## Remaining scope limits

### P2 — Host Override scope

The current schema stores one IP per rule. Matching is exact hostname with an optional TCP port. There is no multiple-IP/preferred-IP model, wildcard matching, per-app scope, expiry, or configurable strict/fallback policy yet.

### P2 — DNS scope

When no manual mapping matches, the resolver uses the Android/JVM system resolver. Custom UDP/TCP DNS, DoT, DoH, DNS profiles, cache, and failover are not implemented.

### P2 — Lifecycle and device validation

The foreground proxy service and loopback binding exist in source and the Android APK builds successfully. Foreground-service behavior, notification permission behavior, long-session stability, browser/app proxy compatibility, and actual VPNIFY routing have not been verified on the target Android 13 device.

## Test inventory

There are 18 methods annotated with `@Test` across four test files (2 HostnameNormalizer, 4 IpValidator, 8 Http1Codec, and 4 ProxyHostOverrideIntegration tests). GitHub Actions ran the complete Gradle test task and verified the JUnit XML totals: 18 tests, 0 failures, 0 errors, 0 skipped.

## Build result

GitHub Actions run: [Build Debug APK #2](https://github.com/KHAYALI-MOD/kni/actions/runs/46718717644)

- JDK 17
- Gradle 8.5
- Android SDK platform 34 / Build Tools 34.0.0
- Android Gradle Plugin 8.2.2
- `:app:assembleDebug`: passed
- `:app:testDebugUnitTest`: passed
- Debug APK artifact: `kni-debug-apk`
- Application ID: `com.khayali.kni`
- Version: `0.1.0-phase1a`
- APK size: 2,264,415 bytes
- APK SHA-256: `5b53b291dc35bc6519e6b850b18db04348a4bd9523d5debaab765054f60f5960`

## Acceptance gates

1. Import the complete source tree into this feature branch — complete.
2. Run the Android Gradle build and all 18 unit/integration tests — complete.
3. Harden HTTP framing and Expect handling with regression tests — complete for the cases listed above.
4. Install and smoke-test the APK on Android 13 — pending physical-device verification.
5. Verify proxy upstream routing while VPNIFY remains connected — pending physical-device verification.
6. Verify Host Override with a real reachable test server, including original Host/SNI preservation — pending physical-device verification.
