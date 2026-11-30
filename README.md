# Khayali Network Inspector (KNI)

**Application ID:** `com.khayali.kni`  
**Initial target:** Android 13 / API 33  
**Initial capture mode:** explicit Local HTTP Proxy on `127.0.0.1:8080`

## Phase 1A implementation scope

- Android-native Kotlin application.
- Local proxy listener bound to loopback only (`127.0.0.1:8080`).
- HTTP/1.0 and HTTP/1.1 forwarding for one request per client connection.
- Request/response framing for `Content-Length` and `Transfer-Encoding: chunked`.
- HTTPS `CONNECT` as a byte-for-byte tunnel; no TLS decryption.
- HTTP WebSocket Upgrade (`101`) pass-through; no frame parsing yet.
- Exact manual Hostname → IP mapping, optionally scoped to a port.
- Host Override is resolved before the outbound socket is opened in both ordinary HTTP and CONNECT paths.
- Original hostname/Host header/CONNECT authority is retained while the socket connects to the mapped numeric IP.
- Room persistence for traffic summaries and Host Override rules.
- Basic native UI and foreground proxy service.
- JVM integration tests exercise a real local HTTP proxy against a loopback upstream and prove both HTTP and CONNECT use the manually mapped IP while retaining the hostname/authority.

## Explicit limits in this phase

- Proxy Mode only sees clients explicitly configured to use this proxy or applications that honor a relevant proxy setting. It is not device-wide capture.
- The app does not modify VPNIFY, Android Private DNS, Wi-Fi DNS, or System Proxy settings.
- Whether KNI's outbound sockets traverse VPNIFY depends on VPNIFY's app-routing/exclusion configuration. Verify this on-device; do not infer it from `127.0.0.1`.
- No TLS MITM, certificate installation, pinning bypass, HTTP/2 parsing, HTTP/3/QUIC parsing, UDP capture, per-app UID attribution, or VPNService capture is implemented.
- HTTP client connections are closed after each response; keep-alive/pipelining is not yet implemented.
- System DNS is used when there is no Host Override. DNS Profiles (UDP/TCP/DoT/DoH) are a later phase.
- Host Override is exact/global only in Phase 1A. Per-app and wildcard rules are not implemented.
- Body previews are capped at 10 KiB per direction; the network stream is forwarded without holding the full body in memory.
- The initial database retention cap is 2,000 traffic records. A future schema upgrade must ship an explicit Room migration; destructive migration is intentionally not enabled.

## Verification status

See [`docs/VERIFICATION.md`](docs/VERIFICATION.md) for the checks executed, their scope, and the Android build/device checks that remain pending. See [`docs/PHASE1A-SOURCE-AUDIT.md`](docs/PHASE1A-SOURCE-AUDIT.md) for source-level findings and outstanding protocol hardening.

## Build with GitHub Actions

1. Push the project source tree to a branch and open a pull request.
2. The **Build Debug APK** workflow provisions JDK 17, Android SDK platform 34 / Build Tools 34.0.0, and Gradle 8.5.
3. Download the `kni-debug-apk` artifact from a successful workflow run.

The workflow deliberately uses the Gradle Actions `gradle-version` input and runs `gradle ...` directly, so a missing `gradlew` or `gradle-wrapper.jar` cannot block the first build.

## Local build

A local build requires JDK 17, Android SDK platform 34, Build Tools 34.0.0, and Gradle 8.5:

```bash
gradle :app:assembleDebug :app:testDebugUnitTest
```

## Install and smoke test

1. Install `app-debug.apk`.
2. Open KNI and press **START PROXY**.
3. Configure a test client to use HTTP proxy host `127.0.0.1`, port `8080`.
4. Test an ordinary HTTP URL first.
5. Test an HTTPS URL; the proxy should record the CONNECT authority and connected IP but will not decrypt the TLS payload.
6. Add a Host Override such as `test.example → 192.0.2.20` only when you have an IP for a host you control or a known valid endpoint. Retry the request and inspect `Connected IP` and `Resolution Source`.

Do not change VPNIFY or DNS settings for these initial tests. A successful proxy request does not alone prove the VPN route. Use a controlled egress endpoint to confirm the address observed by the server and verify whether VPNIFY includes the KNI package.

## Security and repository hygiene

- No CA private key is created in Phase 1A.
- Do not commit tokens, signing keystores, passwords, or private CA material.
- The listener binds to `127.0.0.1`, not `0.0.0.0`.
- The proxy is an explicit local diagnostic proxy. Do not expose it to LAN interfaces.
