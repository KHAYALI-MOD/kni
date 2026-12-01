# Changelog

## 0.1.0-phase1a (initial source baseline)

- Native Android application ID: `com.khayali.kni`.
- Local loopback HTTP proxy on `127.0.0.1:8080`.
- HTTP/1.1 request forwarding and response streaming with bounded 10 KiB body previews.
- HTTPS CONNECT byte tunnel (no TLS decryption).
- WebSocket HTTP Upgrade pass-through (no frame decoding).
- Exact global Hostname → numeric IP overrides, optional port-specific.
- Shared outbound resolution/connection path for HTTP and CONNECT.
- Room storage for traffic summaries and Host Override rules, capped at 2,000 traffic records.
- Bounded active proxy clients (32) and bounded chunk-trailer parsing.
- Added JVM integration tests for HTTP forwarding and opaque CONNECT tunneling through a manual Host Override.
- Tightened HTTP version checks, authority validation, and hostname normalization.
- Updated GitHub Actions to current major action releases checked on 2026-11-30.
- Basic Android foreground service and native UI.
- GitHub Actions workflow provisions Gradle 8.5 directly; wrapper files are not required for this workflow.

## Known limitations

- Not yet built or run on a real Android device. The current build runner available to the authoring session has no Android SDK/Gradle and outbound package downloads are unavailable.
- HTTP client connections are closed after one request; persistent keep-alive and pipelining are not implemented.
- Host Override is exact/global only; no wildcard or per-app mapping yet.
- System DNS fallback is used when no manual mapping exists; custom DNS profiles are not implemented.
- No TLS MITM, HTTP/2 parsing, HTTP/3/QUIC, UDP capture, VpnService mode, or per-app UID attribution.
- Proxy only receives traffic explicitly routed to it by the client or an applicable proxy setting.
