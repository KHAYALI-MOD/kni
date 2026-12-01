# KNI Phase 2 — Verification Record

Verification date: 2026-12-01

## Android build and CI result

Validated Phase 2 workflow runs and downloadable artifacts: [Build Debug APK — GitHub Actions](https://github.com/KHAYALI-MOD/kni/actions/workflows/build-debug.yml)

The latest full-source/documentation commit was built successfully on GitHub Actions; the run history is available from the workflow link above.

Toolchain:
- JDK 17
- Gradle 8.5
- Android SDK platform 34 / Build Tools 34.0.0
- Android Gradle Plugin 8.2.2
- Kotlin 1.9.22 / KSP 1.9.22-1.0.17

Passed:
- `:app:assembleDebug`
- `:app:testDebugUnitTest`
- JUnit XML count/failure gate
- APK existence and SHA-256 calculation
- JUnit report upload
- Debug APK upload

JUnit result: **26 tests, 0 failures, 0 errors, 0 skipped**.

Distribution package:
- Application ID: `com.khayali.kni`
- VersionCode: `2`
- VersionName: `0.2.0-phase2-host-override`
- Build/signing type: GitHub Actions Debug APK.
- APK size and SHA-256 are specific to the individual workflow artifact. Read them from the same Actions run as the APK; hosted runner debug signing is ephemeral.

## Test inventory

26 test methods across five test classes:

- 4 HostnameNormalizer tests: exact normalization, malformed input rejection, wildcard normalization and wildcard boundary behavior.
- 4 IpValidator tests: IPv4/IPv6, embedded IPv4, malformed addresses and scope-ID rejection.
- 8 Http1Codec tests: authority parsing, bracketed IPv6, duplicate-header retention, chunked wire framing, CRLF strictness, unterminated line rejection and malformed/duplicate Transfer-Encoding rejection.
- 4 ProxyHostOverrideIntegration tests: manual IP used by HTTP and CONNECT, original Host/authority retained, upstream 100 Continue handling and early 417 without forwarding the request body.
- 6 HostOverrideEngine tests: ordered distinct backup IPs, exact over wildcard priority, wildcard non-apex matching, expired/disabled rule exclusion, favorite/enable persistence, and real loopback TCP fallback from a refusing preferred IP to a working backup IP.

These are Android Gradle/JUnit test results on GitHub's hosted runner. They do not replace testing Room migration/backup against the user's actual database or running the app on the target phone.

## User-confirmed Phase 1A phone test

The user ran these two commands on the Android 13 device using Termux and `curl -x http://127.0.0.1:8080`:

- HTTP `http://example.com/`: KNI accepted the loopback proxy connection and returned `HTTP/1.1 200 OK`; the response used `Transfer-Encoding: chunked` and the HTML body was received.
- HTTPS `https://example.com/`: KNI returned `HTTP/1.1 200 Connection Established`; curl completed a TLS 1.3 handshake, validated the example.com certificate, and negotiated ALPN `h2`.

Interpretation:
- The phone confirmed the explicit local proxy path, HTTP response forwarding/chunked stream, CONNECT tunneling and opaque TLS byte relay.
- `h2` was negotiated by curl inside the encrypted TLS tunnel. KNI did not decrypt TLS or parse HTTP/2 frames.
- This was a manual curl proxy test. It does not prove all apps route through KNI, nor prove KNI's upstream socket passed through VPNIFY.

## Phase 2 Host Override implementation

Implemented in source and compiled:
- Exact global mapping before wildcard and system DNS.
- Leading-label wildcard `*.example.com`, excluding the apex `example.com`.
- Preferred numeric IPv4/IPv6 plus ordered backup addresses.
- Failover enabled/disabled; outbound connection manager tries candidates against its connection deadline.
- Optional port, expiration, enable/disable, favorite and remark.
- Host Override suggestion from captured unresolved-host errors.
- Room v1→v2 migration preserving existing Phase 1A Host Override rows.
- ZIP export/import for the SQLite database; export checkpoints WAL and closes Room; import validates archive and SQLite header, and restores the previous DB files if open/migration validation fails.

The 26-test JUnit suite includes a real loopback socket test that fails on the preferred IP and succeeds on the backup IP.

Not yet verified on the physical phone:
- A Phase 1A Room v1 backup imported into Phase 2 and its records visible.
- Wildcard and expiry behavior via the live Android UI/Room database.
- Real TLS SNI/certificate behavior with a manual mapping and backup IP against a reachable public host.
- Backup ZIP restore under an actual interrupted/failed import.

## Signing and upgrade compatibility

The delivered Phase 1A and current Phase 2 APKs were independently inspected:

The delivered Phase 1A and Phase 2 CI APKs were verified to have different signing certificates. Hosted runner debug signing is ephemeral; each workflow run may produce a different certificate. Android will reject Phase 2 as an in-place update over that Phase 1A install. Do not uninstall Phase 1A until its database backup ZIP has been created and verified.

The CI debug signing key is not configured as a persistent release key. The transition procedure is:
1. Stop KNI and create a Phase 1A DB backup using `tools/backup-phase1a-db.sh`.
2. Create a persistent private keystore locally on the phone.
3. Re-sign the Phase 2 APK using `tools/sign-apk-with-keystore.sh`.
4. Uninstall Phase 1A once, then install the re-signed Phase 2 APK.
5. In KNI use IMPORT BACKUP and select the ZIP. Room should apply the v1→v2 migration.
6. Re-sign future CI APKs with the same private keystore before installing updates.

Never commit or upload the private keystore or passwords to this public repository. The database export/import code is built, but the above physical migration remains a pending device acceptance test.

## Remaining roadmap

- Phase 3 DNS Engine: internal/Proxy resolver profiles, UDP/TCP DNS, DoT, DoH RFC 8484, TLS hostname validation, bootstrap IP, timeout/retry/failover, TTL cache/history, resolver diagnostics and Cloudflare Gateway profile. The exact DoH endpoint in the master prompt is truncated; the complete URL must be supplied from an authoritative configuration and must not be guessed.
- Phase 4 optional VpnService/TUN capture. Android allows one active VPN per user/profile in normal operation; this may replace VPNIFY. It must remain opt-in.
- Phase 5 TLS metadata, supported MITM and HTTP/2 parsing.
- Phase 6 WebSocket frame parser.
- Phase 7 Compose/Repeat/Repeat+, Rewrite, Block/Allow and Rule Engine.
- Phase 8 QUIC/HTTP/3, DoQ and protocol dissectors.
- Phase 9 performance measurements, signing and release hardening.
