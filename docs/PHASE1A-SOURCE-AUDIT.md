# KNI Phase 1A — Source Audit

Audit date: 2026-11-30
Audited input: `KNI-Phase1A-source.zip`
Archive SHA-256: `751a7af39a902d30581a4fbfbda8266101657c84c2ced8da421616d58a92bb02`

## Scope and inventory

The archive contains 36 regular files, including the Android app module, Kotlin sources, Room entities/DAOs, manifest, unit/integration tests, documentation, and the debug build workflow. The source tree contains 1,936 Kotlin/XML lines.

The archive is not yet imported into this branch as source files. The branch currently has its initial README and .gitignore plus the source-import workflow added by this audit. Do not treat this document as proof that the Android project has been built or run.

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

This proves the source is designed to use a matching manual IP for the outbound TCP socket. It does not prove routing through VPNIFY on a physical device.

## Findings requiring work before Phase 1A acceptance

### P1 — HTTP Expect: 100-continue behavior

In `ProxyServer.handleHttp()`, KNI sends a local `100 Continue` immediately after writing request headers upstream, and removes the Expect header before forwarding. This is an eager-proxy strategy; it does not wait for an upstream interim response and can cause a request body to be sent even if the upstream server rejects the request early. Add integration tests for upstream 100, immediate 4xx/5xx, timeout, and client disconnect before changing this flow.

### P1 — Transfer-Encoding validation

`Http1Codec.validateBodyFraming()` checks for Content-Length plus Transfer-Encoding and requires the final transfer coding to be `chunked`, but it does not reject duplicate `chunked` codings or fully validate the transfer-coding list. Add tests for duplicate and malformed coding lists, empty list elements, and conflicting framing before tightening the parser.

### P2 — HTTP line ending strictness

`Http1Codec.readLine()` accepts LF-only lines and accepts EOF after a non-empty unterminated line. HTTP/1.x framing requires CRLF. Add tests and then enforce strict CRLF handling to avoid parser disagreement with upstream servers.

### P2 — Host Override scope

The current schema stores one IP per rule. Matching is exact hostname with an optional TCP port. There is no multiple-IP/preferred-IP model, wildcard matching, per-app scope, expiry, or configurable strict/fallback policy yet.

### P2 — DNS scope

When no manual mapping matches, the resolver uses the Android/JVM system resolver. Custom UDP/TCP DNS, DoT, DoH, DNS profiles, cache, and failover are not implemented.

### P2 — Lifecycle and device validation

The foreground proxy service and loopback binding exist in source. Android 13 runtime behavior, notification permission behavior, long-session stability, and actual VPNIFY routing have not been verified on the target device.

## Test inventory discrepancy

There are 13 methods annotated with `@Test` in the source tree. `docs/VERIFICATION.md` states that 11 JUnit methods were invoked and passed. These statements are not necessarily contradictory: 13 tests are present, while only 11 are claimed as executed. Preserve that distinction until test logs identify the exact executed set.

## Build status

No Android Gradle Plugin build or APK packaging result is available from this audit environment. Java 21 and kotlinc are present, but Gradle and Android SDK command-line tools are not. No APK build success is claimed.

## Acceptance gates

1. Import the complete source tree into this feature branch.
2. Run the Android Gradle build and all 13 unit tests in CI.
3. Fix HTTP framing and Expect handling based on regression tests.
4. Run a device smoke test on Android 13.
5. Verify proxy upstream routing while VPNIFY remains connected.
6. Verify Host Override with a real reachable test server, including original Host/SNI preservation.
