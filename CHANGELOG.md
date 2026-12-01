# Changelog

## 0.2.0-phase2-host-override

- Added Phase 2 Room v2 Host Override metadata with an explicit, non-destructive Room 1→2 migration.
- Retained the Phase 1A `ipAddress` column as the preferred IP so old rule rows migrate without losing their mapping.
- Added ordered backup IPs and outbound TCP failover through the existing numeric-IP connection manager.
- Added exact-before-wildcard resolution priority and leading-label wildcard matching.
- Added optional expiry, enabled/disabled state, favorite, remark and edit controls.
- Added unresolved-host suggestions that prefill the Host Override editor.
- Added database ZIP export/import through Android's document picker.
- Added WAL checkpointing before export, SQLite/ZIP validation, a 100 MiB import limit and rollback of the previous local database when import/open/migration fails.
- Added phone-side Phase 1A database backup and persistent local APK re-signing helper scripts.
- Updated the Phase 2 CI workflow to verify at least 26 JUnit tests and upload both the Debug APK and HTML test report.

### Verification

- Android Gradle build: passed on GitHub Actions.
- JUnit: 26 tests, 0 failures, 0 errors, 0 skipped.
- Phase 2 APK: `com.khayali.kni`, versionCode 2, versionName `0.2.0-phase2-host-override`.
- Physical phone Phase 1A test: HTTP 200/chunked and opaque HTTPS CONNECT/TLS 1.3 confirmed by user.
- Phase 2 device installation, actual Room v1→v2 restore, and VPNIFY egress still require the phone migration test.

### Known limitations

- Exact/wildcard global Host Overrides are implemented; app-specific mappings are not, because explicit proxy requests do not carry a trustworthy source-app identity.
- DNS Profiles (UDP/TCP/DoT/DoH/DoQ), custom DNS cache/history and Cloudflare Gateway profile are not yet implemented. Unmatched names use Android/JVM system DNS.
- TLS MITM, HTTP/2 parsing, WebSocket frame parsing, VpnService capture, QUIC/HTTP/3, per-app UID attribution, PCAP/HAR export and advanced rules remain future phases.
- The CI debug certificate is ephemeral and may change for every workflow run. A hosted Phase 2 APK cannot update the previously delivered Phase 1A APK directly because the verified certificates differ. Use the documented backup and local persistent re-sign path.

## 0.1.0-phase1a

- Native Android application ID: `com.khayali.kni`.
- Local loopback HTTP proxy on `127.0.0.1:8080`.
- HTTP/1.0 and HTTP/1.1 forwarding, bounded 10 KiB body previews, CONNECT byte tunnel and WebSocket Upgrade pass-through.
- Exact global Hostname → numeric IP overrides, optional port-specific.
- Shared outbound resolution/connection path for HTTP and CONNECT.
- Room storage for traffic summaries and Host Override rules, capped at 2,000 traffic records.
- Bounded active proxy clients (32) and bounded chunk-trailer parsing.
- Fixed HTTP Expect: 100-continue flow and tightened CRLF/Transfer-Encoding checks.
- Basic Android foreground service and native UI.
