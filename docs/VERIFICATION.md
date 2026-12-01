# KNI Phase 1A — Verification Record

Verification date: 2026-12-01

## Android build and CI result

GitHub Actions run: [Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/46718717644)

The Android project was built with JDK 17, Gradle 8.5, Android SDK platform 34, Build Tools 34.0.0, and Android Gradle Plugin 8.2.2.

Passed tasks:

- `:app:assembleDebug`
- `:app:testDebugUnitTest`
- JUnit XML report verification
- APK existence and SHA-256 calculation
- Upload of the Debug APK artifact
- Upload of the HTML JUnit test report

The complete Gradle test task executed 18 tests: 0 failures, 0 errors, and 0 skipped. The test report artifact is `kni-unit-test-report`; the APK artifact is `kni-debug-apk`.

## Test coverage

The 18 test methods are distributed as follows:

- 2 HostnameNormalizer tests: hostname normalization and rejection of malformed/URL/IP inputs.
- 4 IpValidator tests: IPv4/IPv6 parsing, embedded IPv4, malformed addresses, and scope-ID rejection.
- 8 Http1Codec tests: HTTP authority parsing, bracketed IPv6, duplicate-header retention, chunked-body wire framing, CRLF enforcement, unterminated-line rejection, and malformed/duplicate Transfer-Encoding rejection.
- 4 ProxyHostOverrideIntegration tests: HTTP Host Override selects the mapped loopback IP and preserves Host; CONNECT selects the mapped loopback IP and relays opaque bytes; Expect: 100-continue waits for upstream permission before forwarding the body; and an early 417 response is forwarded without sending the request body.

The initial source-only JVM check used temporary stubs and ran 11 tests. That preliminary result is superseded by this real Gradle/Android SDK run, which ran all 18 tests in the project.

## APK artifact

- Application ID: `com.khayali.kni`
- Version: `0.1.0-phase1a`
- APK size: 2,264,415 bytes
- SHA-256: `5b53b291dc35bc6519e6b850b18db04348a4bd9523d5debaab765054f60f5960`
- Signing/build type: Gradle Debug APK

## Not yet verified on a physical device

- Installation and launch on Android 13.
- Foreground-service behavior and notification permission behavior.
- Actual browser/application proxy compatibility.
- Actual routing of KNI's outbound sockets through VPNIFY on the target device.
- Host Override behavior against a real reachable public/private service with the expected SNI and response.
- CPU, battery, memory, and long-session stability.

The source and APK are built, but the physical-device smoke test and VPNIFY egress verification remain pending. Follow `docs/DEVICE-SMOKE-TEST.md` for the exact acceptance sequence.

## Phase 1A feature boundary

Implemented: loopback HTTP/1.0/1.1 proxy, Content-Length and chunked framing, CONNECT byte tunnel, WebSocket Upgrade pass-through, exact global Hostname-to-IP overrides (optional port), system DNS fallback, Room data model/DAOs, basic native UI, and foreground proxy service.

Not implemented in this phase: TLS MITM/decryption, HTTP/2 parsing, WebSocket frame parsing, HTTP/3/QUIC, UDP capture, DNS profiles (DoH/DoT/DoQ), wildcard/per-app Host Overrides, per-app UID attribution, VPNService capture, PCAP/HAR export, and automatic System Proxy changes.

The proxy binds only to `127.0.0.1:8080`. It does not change VPNIFY, Android Private DNS, Wi-Fi DNS, or System Proxy settings.
