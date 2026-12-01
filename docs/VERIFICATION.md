# KNI Phase 1A — Verification Record

Verification date: 2026-11-30

## Passed in the available authoring environment

The networking/proxy Kotlin sources were compiled with `kotlinc-jvm 1.9.0` on JRE 21.0.12.1, using temporary API-compatible stubs for Room annotations/DAO contracts and JUnit. The temporary stubs and test runner were not added to the project.

The manual JVM verification invoked 11 JUnit test methods and they passed. The imported test source contains 13 `@Test` methods in total; the remaining 2 methods have not yet been independently confirmed by a real Gradle test task. The new GitHub Actions build workflow runs the complete `:app:testDebugUnitTest` task, so its result—not the earlier stub-based run—will be the acceptance result for all 13 tests:

- IPv4 validity and malformed-input rejection.
- IPv6 validity, embedded IPv4, malformed input, and scope-ID rejection.
- Hostname normalization, URL rejection, and IP rejection.
- HTTP authority parsing, including bracketed IPv6.
- HTTP header parsing with duplicate-header retention.
- Chunked-body forwarding without changing wire framing.
- HTTP proxy integration against a real loopback upstream: a `kni-test.invalid → 127.0.0.1` mapping was used for the outbound TCP connection, the original `Host` header was preserved, the response returned, and a traffic record was written.
- HTTPS CONNECT tunnel integration against a real loopback TCP upstream: the manual mapping selected `127.0.0.1`, opaque bytes were relayed in both directions, and the original CONNECT hostname plus selected IP were recorded.

Static checks also passed for XML well-formedness, manifest class references, required resource files, package namespace/application ID consistency, and the presence of the pinned build-workflow steps.

## Not yet verified

- Android Gradle Plugin build or APK packaging.
- Room KSP code generation and integration with the Android runtime.
- Foreground-service behavior on a physical Android 13 device.
- Actual routing of KNI's outbound sockets through VPNIFY on the user's device.
- Browser/application proxy compatibility on the user's device.
- Device CPU, battery, memory, and long-session behavior.

The authoring environment has Java and Kotlin but no Android SDK, `sdkmanager`, or Gradle installation. Package downloads could not resolve external hosts in this session, so an Android APK build was not run. No APK is claimed or included.

## Phase 1A feature boundary

Implemented in source: loopback HTTP/1.0/1.1 proxy, Content-Length and chunked framing, CONNECT byte tunnel, WebSocket Upgrade pass-through, exact global Hostname-to-IP overrides (optional port), system DNS fallback, Room data model/DAOs, basic native UI, and foreground proxy service.

Not implemented in this phase: TLS MITM/decryption, HTTP/2 parsing, WebSocket frame parsing, HTTP/3/QUIC, UDP capture, DNS profiles (DoH/DoT/DoQ), wildcard/per-app Host Overrides, per-app UID attribution, VPNService capture, PCAP/HAR export, and automatic System Proxy changes.

The proxy binds only to `127.0.0.1:8080`. It does not change VPNIFY, Android Private DNS, Wi-Fi DNS, or System Proxy settings.
