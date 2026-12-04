# KNI — Build & Verification Record

Historical Phase 3 evidence follows. Latest source/build evidence is recorded at the end.

Verification date: 2026-12-04

## Android build and CI result

GitHub Actions run: [Build Debug APK — Phase 3](https://github.com/KHAYALI-MOD/kni/actions/runs/46982839425)

Toolchain:
- JDK 17
- Gradle 8.5
- Android SDK platform 34 / Build Tools 34.0.0
- Android Gradle Plugin 8.2.2
- Kotlin 1.9.22 / KSP 1.9.22-1.0.17

Passed:
- :app:assembleDebug
- :app:testDebugUnitTest
- JUnit XML count/failure gate
- APK existence and SHA-256 calculation
- JUnit HTML report upload
- Debug APK upload

JUnit result: **48 tests, 0 failures, 0 errors, 0 skipped**.

Distribution package:
- Application ID: com.khayali.kni
- VersionCode: 3
- VersionName: 0.3.0-phase3-dns-engine
- APK size: 2,916,186 bytes
- APK SHA-256: 03d0df0883d99bc80c38f1f194e7817ccb9a3c42c7850ba754d03143d7e9a93e
- Build/signing type: GitHub Actions Debug APK; the hosted debug certificate is ephemeral.

## Test inventory

48 test methods across nine test classes:

- 5 DnsProfileEngine tests: built-in profile seeding, primary/backup selection, DoT/DoH validation, strict DoH bootstrap validation, duplicate/delete restrictions.
- 6 DnsResolverEngine tests: successful query/cache, primary-to-backup failover, strict mode, retries, failover disabled, cache invalidation after primary change.
- 9 DnsWireCodec tests: query encoding, transaction IDs, response parsing, common DNS RDATA types, IDN and malformed wire input handling.
- 2 DnsWireTransport tests: real loopback UDP and TCP DNS messages. UDP coverage includes rejection of a forged response from an unexpected source port.
- 6 HostOverrideEngine tests: ordered preferred/backup IPs, exact over wildcard priority, wildcard apex boundary, expiry/disabled rules, favorite/enable persistence, and real loopback TCP failover from a refusing preferred IP to a working backup IP.
- 4 HostnameNormalizer tests.
- 4 IpValidator tests.
- 8 Http1Codec tests, including CRLF and Transfer-Encoding hardening.
- 4 ProxyHostOverrideIntegration tests, including HTTP Host preservation, opaque CONNECT tunneling, upstream 100 Continue and early 417 rejection without request-body forwarding.

These are Android Gradle/JUnit tests executed on GitHub's hosted runner. They do not replace testing Room migration/backup against the user's actual database or running the app on the target phone.

## User-confirmed Phase 1A phone test

The user ran both commands on the Android 13 device from Termux with curl using the explicit local proxy at 127.0.0.1:8080.

HTTP result:
- http://example.com/ returned HTTP/1.1 200 OK.
- Transfer-Encoding: chunked was received and the HTML body arrived.

HTTPS result:
- KNI returned HTTP/1.1 200 Connection Established.
- curl completed TLS 1.3 and validated the example.com certificate.
- ALPN negotiated h2 inside the encrypted tunnel.

Interpretation:
- This confirms explicit local proxy use, HTTP response forwarding/chunked streaming, CONNECT tunneling and opaque TLS byte relay on the phone.
- h2 was negotiated by curl inside the TLS tunnel. KNI did not decrypt TLS or parse HTTP/2 frames.
- The test does not prove all Android apps route through KNI or prove KNI's upstream sockets traverse VPNIFY.

## Phase 2 — Host Override Engine

Implemented in source and built:
- Exact global mapping before wildcard and DNS.
- Leading-label wildcard *.example.com, excluding the apex example.com.
- Preferred numeric IPv4/IPv6 plus ordered backup addresses.
- Failover enabled/disabled; the connection manager attempts candidates within its connection deadline.
- Optional port, expiry, enable/disable, favorite and remark.
- Unresolved-host suggestions from captured traffic.
- Room v1→v2 migration.
- ZIP database export/import with WAL checkpointing, SQLite validation, bounded import size and rollback on validation/open/migration failure.

Loopback integration tests prove outbound HTTP and CONNECT use the selected mapped IP while retaining the original hostname/authority. A loopback TCP test proves fallback from a refusing preferred IP to a working backup IP.

## Phase 3 — DNS Engine

Implemented in source and built:
- Room v3 DNS Profiles, DNS History and DNS Cache.
- Explicit Room v1→v2→v3 migrations; import supports Phase 1A v1, Phase 2 v2 and Phase 3 v3 databases.
- Android System DNS on API 29+; A/AAAA fallback through Android/JVM resolver for older supported versions.
- UDP and TCP DNS transports.
- DoT over TLS with SNI and certificate/hostname verification.
- DoH RFC 8484 over HTTPS using application/dns-message POST.
- Numeric bootstrap IPs, timeout/retry/failover, strict mode and primary/backup profile order.
- TTL cache, expiration/flush, bounded query history, response code and cache-hit metadata.
- DNS Engine integrated into the actual Proxy outbound ResolutionPipeline after numeric-IP and Host Override checks.
- UDP DNS sockets are connected to their configured peer, rejecting unexpected-source datagrams.

Cloudflare Gateway:
- DoT hostname: 5sxvnrkmg5.cloudflare-gateway.com
- Port: 853
- Built-in DoT profile disabled by default.
- The master prompt's DoH URL is truncated after https://5sxvnrkmg5.cl… . Code seeds a derived candidate ending in /dns-query, labels it unverified and keeps it disabled. It is not the confirmed Gateway endpoint.

DNS limitations:
- DoQ is not implemented and not exposed as an active option.
- DNSCrypt is not implemented.
- DNSSEC DO may be requested and AD reported informationally; cryptographic chain validation is not implemented.
- DNS Profiles resolve names for KNI-controlled operations, including Proxy outbound requests. They do not configure Android Private DNS or all app-specific resolvers.
- Loopback transport integration tests cover UDP/TCP; DoT/DoH still need physical-device tests against real configured endpoints.

## Not yet verified on the physical phone

- Install Phase 3 and import the Phase 1A Room v1 database backup.
- Confirm old traffic records and Host Override rules remain after migration to Room v3.
- Test exact/wildcard Host Override, preferred/backup IP, and TLS certificate hostname verification in the live app.
- Test System DNS, UDP/TCP and DoT profiles from the DNS Configuration Center.
- Confirm DNS history, TTL cache hits, expiry and flush in the live Room database.
- Verify the real Cloudflare Gateway DoT endpoint through KNI while VPNIFY stays connected.
- Verify KNI outbound sockets use the intended VPNIFY egress with a controlled external endpoint and VPNIFY app-routing configuration.
- Test CPU, battery, memory and long-session stability.

## Signing and upgrade compatibility

GitHub-hosted Debug APKs are signed with an ephemeral runner debug certificate, which can change between runs. The previously delivered Phase 1A APK and this Phase 3 APK are not guaranteed to share a signing certificate; Android rejects an in-place update when the signatures differ.

Do not uninstall the installed Phase 1A build until its database ZIP backup has been created and checked. The phone-side helper is tools/backup-phase1a-db.sh; it uses Shizuku rish and Android run-as for the debuggable app and does not require Root.

One-time transition:
1. Stop KNI and create the Phase 1A database ZIP backup.
2. Create a persistent private PKCS#12 keystore locally on the phone.
3. Re-sign the Phase 3 APK using tools/sign-apk-with-keystore.sh.
4. Uninstall the old Phase 1A APK once.
5. Install the re-signed Phase 3 APK.
6. Use IMPORT BACKUP and allow Room to migrate v1→v2→v3.
7. Re-sign all future CI APKs with that same local key before installing them.

Never commit or upload the private keystore or passwords.


## Phase 4A implementation status

The Phase 4A implementation on baseline commit `e5cb9eeb54b285371464fbb5e260965c99aaf029` completed native build and CI run #43 successfully. The follow-up source changes in the current commit add Room v4 traffic metadata and must pass their own CI run before they are considered verified.

- Native engine pinned: HevSocks5Tunnel 2.20.0, commit `75dbc1e9ace6c70d3d1b94df7c283efe1de7effc`.
- New tests: SOCKS5 IPv4/domain/IPv6 and UDP frame tests, TCP loopback relay, UDP loopback relay.
- Expected minimum CI test count: 59.
- Runtime model: TUN-to-SOCKS5 L4 flow capture with TCP/UDP counters and bounded previews; upstream sockets bind to the non-VPN physical network to avoid TUN loops.
- Not implemented in this milestone: raw packet PCAP export, per-flow originating UID attribution, TLS decryption, HTTP/2 parsing and QUIC/WebSocket decoding.
- Device test is pending. VPN Capture is opt-in and normally replaces the active VPN, including VPNIFY. Captured traffic exits through the non-VPN physical underlay and does not use VPNIFY during this mode; the UI requires explicit acknowledgement. Use Proxy Mode when VPNIFY egress is required. Do not infer simultaneous VPN operation.

The Phase 4A baseline now supersedes the Phase 3 build evidence. Run #43 passed all 59 JUnit tests and uploaded the Debug APK and report. The Room v4 Follow-up commit is not yet covered by that earlier run; use the GitHub Actions result for the exact current commit.

## Remaining roadmap

- Phase 4B: packet-level PCAP export, per-flow UID attribution and packet metadata beyond the Phase 4A L4 bridge.
- Phase 5: TLS metadata, supported MITM cases and actual HTTP/2 parser.
- Phase 6: WebSocket frame/message parser.
- Phase 7: Compose, Repeat/Repeat+, Rewrite, Block/Allow and rule engine.
- Phase 8: QUIC/HTTP/3, DoQ and protocol dissector plugins.
- Phase 9: Network Diagnostics, performance/resource measurements, persistent signing and release hardening.


## Phase 4A CI baseline — 2026-12-02

- GitHub Actions run: [#43 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/46991980527)
- Baseline commit: `e5cb9eeb54b285371464fbb5e260965c99aaf029`
- Result: `BUILD SUCCESSFUL`; `assembleDebug`, `testDebugUnitTest`, JUnit gate, APK verification and both artifact uploads succeeded.
- JUnit: **59 tests, 0 failures, 0 errors, 0 skipped**.
- Application ID: `com.khayali.kni`; versionCode `4`; versionName `0.4.0-phase4a-vpn-capture`.
- APK binary SHA-256: `06d4294ceb5d6946906da136b10e83758f5fa033b1208957707f8f074e33a51f` (the artifact ZIP digest is a different value).
- Uploaded artifacts: [Debug APK](https://api.github.com/repos/KHAYALI-MOD/kni/actions/artifacts/15663569794/zip) and [JUnit report](https://api.github.com/repos/KHAYALI-MOD/kni/actions/artifacts/15665530895/zip).
- The APK is a hosted **Debug** build with ephemeral debug signing, not a stable release-signed package.

## Follow-up database/UI change in current branch

- Room schema is advanced from v3 to v4 with a non-destructive `traffic.favorite` and `traffic.remark` migration.
- Traffic UI adds Favorite/Unfavorite, local Remark save/clear, and a favorites-only view.
- The current commit must pass its own GitHub Actions run; run #43 predates these follow-up changes.
- A physical S21 FE Android 13 migration and UI smoke test remains required.


## Follow-up verification — run #45 (2026-12-02)

- GitHub Actions: [Run #45 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/46996944169)
- Source commit: `6bc8b2a7d2de144f19bc5d892ef54e14bd110041`.
- Result: **success**. `:app:assembleDebug`, `:app:testDebugUnitTest`, the JUnit count gate, APK validation and both artifact uploads passed.
- JUnit HTML report: **59 tests, 0 failures, 0 ignored**, duration 0.423 seconds.
- APK: `com.khayali.kni`, versionCode `4`, versionName `0.4.0-phase4a-vpn-capture`, 4,318,960 bytes.
- Downloaded APK SHA-256 independently calculated from the binary: `273612a8a386588ec8742b96e02ce10736f467a778950347a270c929270f203a`.
- Artifact IDs: Debug APK `15668215842`; test report `15668745858`.
- This run verifies the Room v4 migration source, Traffic Favorite/Remark DAO changes and the corrected test fake. It does not prove physical-device database migration or VPNIFY routing.

## Current 0.4.1 follow-up

The source tip adds local traffic Copy and Delete actions and bumps versionCode to 5. These changes post-date run #45 and are **not verified until the workflow run for the current commit succeeds**. Do not use the run #45 APK as the 0.4.1 package.


## 0.4.1 CI verification — run #46 (2026-12-02)

- GitHub Actions: [Run #46 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/46997853882).
- Commit: `4d817bc2f853f147f7370190ebc18988aaa7be81`.
- Result: **success** — separate Assemble Debug APK, Run unit tests, JUnit gate, APK signature verification, SHA-256 and both artifact uploads succeeded.
- JUnit: **59 tests, 0 failures, 0 errors, 0 skipped**, 0.290 seconds.
- APK version: versionCode `5`, versionName `0.4.1-phase4a-traffic-actions`.
- APK binary size: `4,323,056` bytes.
- Independently downloaded APK SHA-256: `bfe5406ed1d9484fbf45f3cdaa8f9084bd28918404942b251140d6b7494e3976`.
- `apksigner verify`: passed; APK Signature Scheme v2 verified; one signer.
- Debug signer certificate SHA-256: `a13198f05288b7e4ba4d5fc14ae9f6f06fdd8916d7161960d671b8e8b501a0d4`.
- Artifact IDs: Debug APK `15667742467`; test report `15668797087`.
- This is still a hosted Debug APK signed by an ephemeral Android Debug certificate, not a stable user-release signature.

## Current 0.4.2 follow-up

The source adds database-backed traffic search, Favorite-preserving history retention, and a Python SQLite contract test that executes the exact SQL in `TrafficDao.kt`. These changes post-date run #46 and require their own CI run before distribution.


## 0.4.3 HTTP Compose / Repeat — verified in CI run #48

The source adds `HttpRequestEngine`, `RequestComposerActivity`, and Repeat/Repeat+ actions. It uses `DefaultOutboundConnectionManager`, so Host Override and active KNI DNS resolution apply. HTTPS layers standard TLS over the resolved numeric-IP socket while preserving the original hostname for SNI and HTTPS endpoint identification. This is ordinary client TLS, not MITM.

Loopback tests verify method/path, Host, user headers, content length, body bytes, response status/body, saved `TrafficEntity`, and outbound-failure recording. The exact source commit passed GitHub Actions run #48. Device HTTPS/DNS/VPNIFY tests remain required.


## 0.4.3 exact-commit build verification — 2026-12-03

- GitHub Actions: [Run #48 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47000558956).
- Source branch/commit: `feature/kni-phase4-vpn-capture` / `b0318b386c12323f1bea0572067bec63ce5d6a09`.
- Result: **success**. `:app:assembleDebug`, `:app:testDebugUnitTest`, JUnit minimum-count/failure gate, SQLite Traffic DAO contract test, APK verification and both artifact uploads completed successfully.
- JUnit: **62 tests, 0 failures, 0 errors, 0 skipped**; duration 0.429 seconds in the downloaded HTML report.
- Application ID: `com.khayali.kni`; versionCode `7`; versionName `0.4.3-http-compose-repeat`.
- APK size: **4,351,818 bytes**.
- Independently calculated APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6`.
- CI APK certificate SHA-256: `fd14c19d14c90cf4faa96ea2377ee7626c45243fc7eb66ee8a1c4e049671ad1d` (hosted Debug signer; ephemeral and not a stable release identity).
- APK signature: `apksigner verify` passed; APK Signature Scheme v2 verified.
- GitHub APK artifact ID `15669821452`; test report artifact ID `15669372281`.
- Downloaded APK artifact ZIP SHA-256: `ce12786bc1a872422269888921fc9a6cd970a9fa1f9687677837b4cf172e91fe`.
- Independently checked the downloaded archive with `unzip -t`; no archive errors. The artifact contains `app-debug.apk` and native HEV `.so` libraries for the configured ABIs.

### Remaining device/release gates

- Install/launch and Android 13 foreground-service lifecycle on Samsung S21 FE.
- Create and verify Phase 1A DB backup before any uninstall or signature-changing upgrade; exercise Room v1→v4 import/rollback on the actual device.
- Re-sign with the user's persistent private keystore before a stable update; never put this key/password in Git or chat.
- Verify Proxy Mode external egress still follows VPNIFY for the app-routing configuration, with controlled endpoints.
- Test live Host Override IP/SNI/certificate identity and DNS UDP/TCP/DoT/DoH profiles.
- Validate VPN Capture separately and explicitly; it takes Android's VPN slot and routes captured traffic through the non-VPN physical underlay.
- Measure CPU, RAM, battery, throughput, latency and long-session stability on the target phone.

The APK linked with this record is a CI-verified **Debug** build, not a feature-complete or stable release-signed package. Raw PCAP/PCAPNG, reliable originating-app attribution, TLS metadata/MITM, HTTP/2, WebSocket parsing, QUIC/HTTP/3, DoQ, Replay/Rewrite/Block/Allow, Deep Link Inspector, diagnostics and release hardening remain open against the master acceptance matrix.

## 0.4.6 WebSocket Frame Inspection — exact-commit CI verification (2026-12-04)

- GitHub Actions: [Run #203 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47227634821).
- Branch/commit: `feature/kni-phase4-vpn-capture` / `07747dfc95031076ee187c46336b5779c6b4dc0f`.
- Result: **success**. `:app:assembleDebug`, `:app:testDebugUnitTest`, JUnit count/failure gate, SQLite Room migration contract, localization parity, native PCAP test, APK v2 signature verification and APK/report artifact uploads passed.
- JUnit: **77 tests, 0 failures, 0 errors, 0 skipped**.
- WebSocket unit coverage: masked client Text, unmasked server Text, fragmented continuation reassembly, Ping/Pong/Close, extended length/Binary, incomplete capture and RSV1 handling. Loopback integration test verifies real HTTP 101 Upgrade, both traffic directions and stored message JSON.
- Room: v4→v5 TLS metadata migration and v5→v6 WebSocket JSON migration passed SQLite execution; existing traffic rows were preserved and new nullable fields were not populated with invented values.
- Application ID: `com.khayali.kni`; versionCode `10`; versionName `0.4.6-websocket-frame-inspection`.
- APK size: **4,953,053 bytes**.
- APK binary SHA-256 independently calculated after artifact download: `5a4c7707f4e4b252831ad5c800c7822fe7ef7d841aabd0e8fe3be8eb07dad503`.
- APK v2 signature: verified by `apksigner` in CI; one signer.
- Hosted Debug certificate SHA-256: `43a7a6ff2fec4b893a6371cbe44d147bc923d5580a1988455b055f180f7bc3c1`; this is ephemeral, not a persistent release signing key.
- Artifact IDs: Debug APK `15783693726`; JUnit report `15785761398`.
- Debug APK artifact ZIP SHA-256: `97491568f0f8853f8e53e6251f2a1be48ebbe99beae3630beec472071a856134`; `unzip -t` passed and archive contains `app-debug.apk`.
- Source boundaries: cleartext ws:// only after confirmed HTTP 101; WSS in opaque CONNECT remains encrypted. The parser is bounded (128 frames, 64 messages, 4 KiB/message preview) and saves the record at connection close; live incremental message updates are not implemented.
- Physical-device tests still required: Android 13 install/upgrade and DB restore, VPNIFY U.S. egress, long-lived ws:// / WSS, VPN Capture PCAP, app lifecycle and CPU/RAM/battery/throughput.


## 0.4.7 Local CA Manager — exact-commit CI verification (2026-12-04)

- GitHub Actions: [Run #208 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47230861255).
- Branch/commit: feature/kni-phase4-vpn-capture / ce2b2e0ff7ce9e9be481dfad88f7f988ad73e5b3.
- Result: success. assembleDebug, testDebugUnitTest, JUnit count/failure gate, Traffic DAO/Room migration SQLite checks, localization parity, native PCAP writer, APK v2 signature verification and both artifact uploads passed.
- JUnit: 83 tests, 0 failures, 0 errors, 0 skipped.
- Added CA tests verify root X.509 constraints/self-signature/fingerprint, load/reload stability, DNS SAN leaf issuance, IP SAN leaf issuance, malformed stored CA rejection, AES-GCM private-key envelope roundtrip and tamper rejection.
- Room v4→v5 and v5→v6 SQLite migration checks passed and preserved old traffic rows.
- Application ID: com.khayali.kni; versionCode 11; versionName 0.4.7-local-ca-manager.
- APK size: 8,242,175 bytes.
- APK binary SHA-256 independently calculated from the extracted artifact: e63fa33fa642e729d9e184eeb10d0e15a95f2a8c0bcb935d919f4dbd54b495af.
- APK v2 signature: verified by apksigner in CI; one Debug signer.
- Hosted Debug signer certificate SHA-256: c7ac4215953327d7cd962121caaca273582ff7ea9457324152b7cffcc0735500; ephemeral, not a persistent user release key.
- Artifact IDs: Debug APK 15785463701; JUnit report 15786491929.
- Debug APK artifact ZIP SHA-256: b23fc9981c3c60eb7a1ee2b9ef963d30a6ddb3944d0a38a7423b53add4baa879; unzip -t passed and archive contains app-debug.apk.
- CA Manager storage: root PKCS#8 private key encrypted with AES-256-GCM. AES key provider uses Android Keystore. JVM tests use a deterministic fake AES key provider; actual Android Keystore key generation, file persistence across process/device restart and certificate install must be validated on the S21 FE.
- Exported certificate contains public root certificate only. Screen provides the manual Android security settings path. CA management does not imply every Android app trusts a user CA.
- TLS MITM, HTTPS content decryption, server-certificate capture and WSS decoding are not implemented in 0.4.7.
- Remaining phone tests: back up current DB; re-sign with persistent private keystore; install and launch on Android 13; create/reload CA; export .cer; manually install; compare system/user trust fingerprint; test with a client configured to trust user CAs; confirm pinning/custom trust limitations; verify VPNIFY U.S. egress separately.



## 0.4.8 Shizuku Global HTTP Proxy — exact merge-commit CI verification (2026-12-04)

- GitHub Actions run: [#227 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47404290299).
- Merge commit: `984e7b186b2b7749e5b2f3bd6292a82b9afed9c7`; this joins the current Phase 4B/TLS-fix base and the Shizuku integration branch.
- Result: **success**. Localization parity, native PCAP writer test, Android assembleDebug, testDebugUnitTest, JUnit minimum-count gate, Traffic DAO SQLite semantics, apksigner verification and APK/report uploads all passed.
- JUnit: **84 tests, 0 failures, 0 errors, 0 skipped**.
- Package: `com.khayali.kni`; versionCode `12`; versionName `0.4.8-shizuku-system-proxy`.
- APK binary: **8,317,714 bytes**; SHA-256 independently calculated from downloaded artifact: `21824628ac025d0d9e1f997e0f910f0bf12c3bbaa2523c623a0852b1184f5337`.
- APK Signature Scheme v2: verified by CI `apksigner`; one signer. Debug certificate SHA-256: `f2a07f003b97dd3a018de821ecc8758655730041bdc10121ea2d8fd90ba7fd36` (hosted Debug signer; not the user's persistent signing key).
- Artifact IDs: APK `15879511728`; test report `15878916936`. Both ZIP archives passed `unzip -t`.
- Shizuku scope: optional Android global HTTP proxy only. It requires explicit Shizuku permission and user confirmation, saves the five proxy-related Settings.Global values before modification, verifies apply/restore and provides restore-before-stop. It does not redirect arbitrary native sockets, UDP/QUIC or apps that ignore the Android global proxy.
- **Not yet device-verified:** Shizuku binder/service on Android 13, real global-proxy apply/readback/restore, behavior after force-stop/reboot, and VPNIFY egress when KNI is in VPNIFY's routed-app list. PR #3 remains Draft pending the physical-device check.
- Install compatibility: this hosted Debug APK uses the CI ephemeral signer. Do not install over the 0.4.7 app until its in-app database ZIP is exported and verified, and the APK is re-signed with the user's persistent local keystore. Do not uninstall before the backup is safe.


## 0.4.9 Redacted HAR export — implementation checkpoint

- Added `HarExporter` to produce a single-entry HAR 1.2 document from a selected stored traffic record.
- Sensitive authentication/cookie/API-key and token/password/secret/session-like headers and query values are redacted. Unparseable URLs are replaced rather than emitted raw.
- Request/response body previews are omitted by default. CONNECT is identified as an opaque tunnel and its bytes are not represented as an HTTP response body.
- Added five focused exporter tests and raised the CI JUnit floor from 84 to 89.
- Version target: versionCode 13 / `0.4.9-redacted-har-export`.
- Current source checkpoint commit: `239355e53a2aecbebc96892933ad4118a2fd2475`; the CI run for the final combined commit must pass before labeling the feature verified.
- Device verification remains necessary for Android's document picker and opening the exported .har file in a HAR-compatible viewer.

## 0.4.9 Redacted HAR export — exact-commit CI verification (2026-12-04)

- GitHub Actions run: [#232 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47406342073).
- Exact tested source commit: `7dd204baca4a1ad09b8ed2e69364b6dd4f77af91`.
- Result: **success**. Localization parity, native PCAP writer, Android assembleDebug, unit tests, JUnit floor, Traffic DAO SQLite contract, APK signature verification, test-report upload and APK upload all passed.
- JUnit: **89 tests, 0 failures, 0 errors, 0 skipped**. The five `HarExporterTest` cases all passed.
- Package: `com.khayali.kni`; versionCode `13`; versionName `0.4.9-redacted-har-export`; minSdk 26; targetSdk 33.
- APK size: **8,326,481 bytes**. Independently calculated APK binary SHA-256: `5581760d01c344e22ca0f5c5348bcec2af926587361dd54a42553afc20fa1e0d`.
- CI `apksigner`: APK Signature Scheme v2 verified; one signer. Hosted Debug certificate SHA-256: `d750d31fcbbfc35b264fc1d6b4a55dff567799e7bdc1e4a3af8d005328b2207f` (ephemeral, not a persistent user release key).
- Artifact IDs: Debug APK `15879682917`; JUnit report `15879938680`. APK ZIP digest: `f908b524d5db751cec02986d78ed5af32ed667bc1e50c6e992b4b8fef65b7da5`; report ZIP digest: `9a236cf46d94ca3bf4ccae4cfd828b9ad0fbae334b6deb55638af3286217df17`. Both ZIPs passed `unzip -t`.
- HAR tests cover HAR 1.2 metadata, authorization/cookie/API-key and sensitive query redaction, omission of body previews, opaque CONNECT semantics, and Unicode/JSON escaping.
- Scope: one selected traffic record per export. Bulk/session HAR, body inclusion and Android 13 document-picker validation remain outstanding.
- Shizuku global HTTP proxy code from 0.4.8 remains in this build. Shizuku apply/restore and force-stop/reboot recovery still need target-device validation; PR #3 remains Draft.
- This is a hosted **Debug** APK, not a stable release-signed build. Re-sign with the same persistent private local keystore before upgrade. Export and verify the installed app's database backup before any uninstall.

## 0.4.9 HAR redaction hardening — latest exact-commit verification (run #235, 2026-12-04)

- GitHub Actions: [#235 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47407561504).
- Exact source commit: `657d1416b408aef42a9d2c110d4d44984934065f`.
- Result: **success** — localization parity, native PCAP, assembleDebug, unit tests, 89-test gate, SQLite DAO check, APK verification and both artifact uploads passed.
- JUnit: **89 tests, 0 failures, 0 errors, 0 skipped**. `HarExporterTest`: **5 tests, 0 failures, 0 ignored**.
- This commit expands HAR redaction to include compound API-key headers such as `X-Goog-Api-Key`, plus `api-key`, `access_key`, `private_key` and `signature` query/header-name patterns; the test now includes an actual `X-Goog-Api-Key: google-key` input header, URL userinfo, signature and access-key query values.
- APK: package `com.khayali.kni`; versionCode `13`; versionName `0.4.9-redacted-har-export`; size **8,326,481 bytes**.
- Independently calculated APK binary SHA-256: `6c4b30cbaedb991feb0c827180a8a4ef10d005f5f22a244877de1094531e8812`.
- CI `apksigner`: APK Signature Scheme v2 verified. Hosted Debug signer certificate SHA-256: `80e903670eabbed9bb980cf40cd8900a26f45a2acd313c4a47a5630ea6d60481` (ephemeral).
- Artifact IDs: APK `15879014580`; JUnit report `15880314423`. APK ZIP digest `d908808f718d9bfa17a4a5379eac9c6a490db49e0c34522c49c8ccc6b676e087`; report ZIP digest `0bba8ac6c538ca5e72841fc96e87b966092386394bc52eb145b0faaf38ac6bc4`. Both archives passed `unzip -t`.
- This is the latest 0.4.9 artifact and supersedes the earlier run #232 binary. Android 13 document-picker export and actual HAR viewer compatibility still need target-device validation.
- Hosted Debug signing is not stable release signing. Do not install as an in-place update over 0.4.7 without using the persistent local signing keystore; export and verify the current database backup before any uninstall.
