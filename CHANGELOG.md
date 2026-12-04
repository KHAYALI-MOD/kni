## 0.4.7-local-ca-manager — CI verified (run #208)

- Added a local X.509 root CA manager in Config → TLS & CERTIFICATES → Local CA Manager.
- Generates an RSA-2048 self-signed root CA with CA basic constraints, pathLen=0, keyCertSign/cRLSign usage, SKI/AKI and a 10-year validity window.
- Protects the root PKCS#8 private key with AES-256-GCM. The AES key is held by Android Keystore; only the encrypted key envelope is stored in app-private noBackupFilesDir.
- Exports the public root certificate as a DER .cer file, displays SHA-256 fingerprint/serial/validity and requires explicit confirmation before regenerating the root.
- Issues test server identities with DNS dNSName or IP iPAddress SANs and serverAuth EKU.
- Added six tests for root certificate constraints/self-signature, reload stability, DNS SAN, IP SAN, damaged stored material and AES-GCM tamper rejection.
- Added Arabic/English resource coverage and documented Android manual CA installation and trust limitations.
- Bouncy Castle Java multi-release/license metadata is excluded from APK resources; cryptographic classes remain packaged.
- Bumps versionCode to 11 / versionName 0.4.7-local-ca-manager.
- GitHub Actions run #208 passed exact commit ce2b2e0ff7ce9e9be481dfad88f7f988ad73e5b3: Android Debug APK assembly, 83 JUnit tests (0 failures/errors/skips), localization parity, native PCAP writer, Room migration SQLite checks, APK v2 signature verification and artifact uploads all succeeded.
- APK SHA-256: e63fa33fa642e729d9e184eeb10d0e15a95f2a8c0bcb935d919f4dbd54b495af (8,242,175 bytes).
- APK artifact ZIP SHA-256: b23fc9981c3c60eb7a1ee2b9ef963d30a6ddb3944d0a38a7423b53add4baa879.
- Hosted Debug signer certificate SHA-256: c7ac4215953327d7cd962121caaca273582ff7ea9457324152b7cffcc0735500; ephemeral, not the user's persistent release key.
- Artifacts: Debug APK 15785463701; JUnit report 15786491929.
- Run: https://github.com/KHAYALI-MOD/kni/actions/runs/47230861255

### CA / TLS boundaries

- This version manages and exports a root CA; it does not enable TLS MITM, HTTPS decryption, server-certificate capture or HTTP/2 parsing.
- Android user-CA installation is manual through system security settings. Installing a user CA does not guarantee every app trusts it; apps can opt out of user-added CAs or apply pinning/custom trust.
- Physical-device Android Keystore, certificate export/install, and trust validation remain pending on the S21 FE.
- Stable release signing remains pending; the hosted Debug certificate is ephemeral.
## 0.4.3-http-compose-repeat — CI verified (run #48)

- Added a real HTTP/1.1 request engine for manual Compose and Repeat/Repeat+.
- New requests resolve through KNI's outbound resolution path so Host Override and DNS profile selection apply.
- HTTPS connects to the resolved IP while preserving the original hostname for SNI and standard HTTPS certificate hostname verification.
- Added Request Composer UI with method, URL, headers and UTF-8 body.
- Added Repeat/Repeat+ actions for supported stored HTTP/1.x requests; truncated body previews are clearly flagged.
- Excludes CONNECT tunnels, WebSocket upgrades, chunked request bodies and known binary content types from automatic Repeat.
- Added loopback integration tests for request bytes, preserved Host header, response parsing, traffic storage and outbound failure recording.
- Bumps versionCode to 7 / versionName 0.4.3-http-compose-repeat.
- GitHub Actions run #48 passed for this exact commit: 62 JUnit tests, 0 failures/errors/skips; Android Debug APK assembly, SQLite DAO contract test, APK v2 signature verification and artifact uploads all succeeded.
- APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6` (4,351,818 bytes).
- Hosted Debug signer certificate SHA-256: `fd14c19d14c90cf4faa96ea2377ee7626c45243fc7eb66ee8a1c4e049671ad1d`; this is ephemeral, not the user's stable release key.
- Physical-device HTTPS/DNS/VPNIFY, database migration, lifecycle and performance validation remain pending.

## 0.4.2-traffic-search-retention — CI verified (run #47)

- Added database-backed traffic search over hostname, URL, IP, method and protocol.
- Search can be combined with favorites-only filtering.
- Updated history retention so normal trimming preserves every Favorite and trims only the newest bounded non-favorite rows.
- Corrected copied metadata line breaks.
- Added a CI SQLite contract test that extracts and executes the exact search/retention SQL from `TrafficDao.kt`.
- Bumps app version to versionCode 6 / versionName `0.4.2-traffic-search-retention`.
- GitHub Actions run #47 completed successfully for the 0.4.2 source; build, unit tests, JUnit gate, SQLite DAO contract, APK verification and artifact uploads passed.

## 0.4.1-phase4a-traffic-actions — CI verified (run #46)

Phase 4A source and native build were verified in GitHub Actions run #43 (59 tests passed). Physical-device validation remains pending.

- Added a separate, manually started Android `VpnService` and foreground service lifecycle.
- Added the HevSocks5Tunnel 2.20.0 native TUN-to-SOCKS5 engine, pinned by submodule commit.
- Added bounded SOCKS5 CONNECT and UDP ASSOCIATE relay with TCP/UDP flow counters and limited raw payload previews.
- Routed captured SOCKS destinations through the existing KNI ResolutionPipeline and Host Override/DNS profiles.
- Added explicit physical-underlay binding for KNI-owned DNS and outbound sockets to prevent resolver recursion and TUN loops.
- Added an app-selection screen and explicit Android VPN consent flow.
- Added protocol codec, TCP loopback and UDP loopback tests; CI requires at least 59 tests.
- Room v3→v4 adds non-destructive traffic Favorite and Remark columns.
- Traffic list now supports Favorite/Unfavorite, Remark save/clear, favorites-only filtering, Copy URL/Host/IP/headers/body preview/metadata, and local Delete.
- Local Delete only removes the stored KNI history row; it does not affect an active or remote connection.
- Bumps app version to versionCode 5 / versionName 0.4.1-phase4a-traffic-actions.
- GitHub Actions run #46 verified this Copy/Delete source and its APK; details are retained in `docs/VERIFICATION.md`.

### Phase 4A boundaries

- This is L4 flow capture, not raw packet PCAP.
- Originating UID attribution, TLS decryption, HTTP/2/WebSocket/QUIC parsing and PCAP export remain unimplemented.
- Starting VPN Capture replaces the active Android VPN in normal configurations; captured traffic exits through the non-VPN physical underlay instead of VPNIFY. The UI requires explicit acknowledgement. VPNIFY settings are not changed and concurrent operation is not claimed.
- Do not install or test this build until the native CI build succeeds. Physical-device validation is still required.

## 0.3.0-phase3-dns-engine

- Added Room v3 DNS Profiles, DNS History and DNS Cache tables with an explicit non-destructive Room v2→v3 migration.
- Wired the DNS Resolver Engine into ResolutionPipeline so Proxy outbound connections use the selected KNI DNS profile after numeric-IP and Host Override checks.
- Added System DNS, UDP, TCP, DoT and RFC 8484 DoH transports.
- Added DoT TLS hostname/SNI and certificate validation, and DoH HTTPS endpoint/content-type validation.
- Added numeric bootstrap IP lists, timeout/retry/failover, strict mode and primary/backup profile ordering.
- Added A/AAAA address resolution, DNS response-code metadata, TTL cache, expiry, flush and bounded query history.
- Added DNS Configuration Center profile editor, profile tests, active lookups, cache/history views and primary/backup selection.
- Added disabled-by-default KHAYALI CLOUDFARE GATEWAY DoT profile using 5sxvnrkmg5.cloudflare-gateway.com:853.
- Added a derived DoH candidate ending in /dns-query; it remains disabled because the master prompt's DoH endpoint is truncated.
- Fixed DNS built-in profile seeding so System DNS does not override an already selected custom primary.
- Connected UDP DNS sockets to the configured resolver peer and added forged-source rejection coverage.
- Updated CI to require all 48 JUnit tests and upload the Debug APK plus HTML test report.

### Verification

- Android Gradle build: passed on GitHub Actions.
- JUnit: 48 tests, 0 failures, 0 errors, 0 skipped.
- APK: com.khayali.kni, versionCode 3, versionName 0.3.0-phase3-dns-engine.
- User-confirmed Phase 1A phone test: HTTP 200/chunked and opaque HTTPS CONNECT/TLS 1.3 with certificate verification and ALPN h2 inside the tunnel.
- Phase 3 phone install, v1→v3 database restore, real Gateway DoT test and VPNIFY egress remain pending device validation.

### Known limitations

- DoQ and DNSCrypt are not implemented or exposed as usable transport choices.
- DNSSEC DO can be requested and AD observed, but cryptographic DNSSEC chain validation is not implemented.
- Per-app Host Override is not available in explicit Proxy Mode without trustworthy source-app identity.
- DNS Profiles apply to KNI-controlled lookups; they do not change Android Private DNS or DNS for every app.
- The exact DoH URL in the master prompt is truncated; the derived Gateway DoH candidate remains disabled until the endpoint is verified.
- TLS MITM, HTTP/2 parsing, WebSocket frame parsing, VpnService capture, QUIC/HTTP/3, per-app UID attribution, PCAP/HAR export, advanced traffic actions and Network Diagnostics remain future work.
- Hosted CI Debug signing is ephemeral; use the documented persistent local re-sign path for phone updates.

## 0.4.6-websocket-frame-inspection — CI verified (run #203)

- Added a bounded RFC 6455 WebSocket frame parser to the HTTP Upgrade relay path; it is activated only after the request and upstream response both confirm `Upgrade: websocket` and HTTP 101.
- Captures client-to-server and server-to-client frames separately, including FIN, opcode, mask, RSV1, payload length, and bounded payload previews.
- Unmasks client frames, reassembles fragmented Text/Binary messages, and records Ping/Pong/Close control frames.
- Stores parsed frame/message summaries in Room v6 through a non-destructive v5→v6 nullable `webSocketDataJson` migration.
- Traffic Detail exposes a WebSocket tab only for records that have parsed WebSocket data; it displays message direction, frame metadata, binary Base64/HEX and capture warnings.
- Bounded capture: at most 128 frames, 64 messages and 4 KiB per message preview; full underlying byte counters are preserved separately. Incomplete captures are labelled.
- permessage-deflate / RSV1 payloads are not inflated and are shown as opaque Base64/HEX, never misrepresented as readable text.
- WSS inside HTTPS CONNECT remains encrypted; this parser does not decode WSS without a separate TLS interception path and client trust in KNI CA.
- Added six parser tests and a loopback ProxyServer HTTP Upgrade end-to-end test; CI JUnit minimum raised to 76.
- Added SQLite verification for Room v5→v6 migration and preservation of existing traffic rows.
- Bumps app version to versionCode 10 / versionName `0.4.6-websocket-frame-inspection`.
- GitHub Actions run #203 passed for exact source commit `07747dfc95031076ee187c46336b5779c6b4dc0f`: Android Debug APK assembly, 77 JUnit tests (0 failures/errors/skips), localization parity, native PCAP writer, Room v4→v5 and v5→v6 SQLite migrations, APK signature verification and artifact uploads all succeeded.
- APK SHA-256: `5a4c7707f4e4b252831ad5c800c7822fe7ef7d841aabd0e8fe3be8eb07dad503` (4,953,053 bytes).
- Hosted Debug signer certificate SHA-256: `43a7a6ff2fec4b893a6371cbe44d147bc923d5580a1988455b055f180f7bc3c1`; it is ephemeral and is not the user's persistent release key.
- Debug APK artifact ID: `15783693726`; JUnit report artifact ID: `15785761398`.
- GitHub Actions record: https://github.com/KHAYALI-MOD/kni/actions/runs/47227634821


### Boundaries

- This milestone parses cleartext `ws://` only after a successful WebSocket Upgrade.
- It does not decrypt WSS, perform TLS MITM, bypass pinning, or implement compression decompression.
- HTTP/2 and QUIC/HTTP/3 remain separate protocol work.
- Device-level VPNIFY egress, performance and long-session tests remain pending.

## 0.4.5-tls-clienthello-metadata — CI verified (run #169)

- Added a bounded TLS ClientHello parser to the HTTPS CONNECT relay path.
- Extracts only data actually visible in the client ClientHello: offered TLS versions, SNI when present and visible, ALPN protocols, and offered cipher-suite identifiers.
- Handles a ClientHello handshake fragmented across TLS records in the captured stream preview.
- Stores TLS metadata in new nullable Room v5 columns using a non-destructive Room v4→v5 migration.
- Traffic Details now separates TLS metadata from TLS content decryption and labels CONNECT tunnel previews as opaque encrypted bytes instead of HTTP request/response bodies.
- Added parser tests and a loopback CONNECT integration test proving SNI/ALPN/version metadata is derived from bytes relayed through ProxyServer and saved with the traffic record.
- Added a SQLite migration test proving existing v4 traffic rows survive and receive null TLS metadata until new observations are made.
- Adds 4 parser tests and 1 end-to-end TLS metadata persistence test. CI JUnit minimum raised from 62 to 66.
- Bumps app version to versionCode 9 / versionName 0.4.5-tls-clienthello-metadata.
- GitHub Actions run #169 passed for exact commit `26a73137eeff4d563e1538109a90a1d8c7d3b828`: Android Debug APK assembly, 70 JUnit tests (0 failures/errors/skips), localization integrity, native PCAP writer, Room v4→v5 SQLite migration, APK signature verification and artifact uploads all succeeded.
- APK SHA-256: `ff8206efd8c7c7fe4b13f5215cb4242e32bc9225713c22751d5a42fbbfdd29b2` (4,913,653 bytes).
- Hosted Debug signer certificate SHA-256: `31a8f10066318ee3a744a152586810e3ba52403bca9495c57d8c23521862905a`; it is ephemeral and is not the user's persistent release key.
- Build record: https://github.com/KHAYALI-MOD/kni/actions/runs/47225123779

### Boundaries

- This is TLS ClientHello metadata inspection only. It does not decrypt HTTPS, capture the server certificate, or bypass certificate pinning.
- ECH can hide SNI; not every TLS flow will expose SNI or ALPN in the captured preview.
- HTTP/2 remains opaque inside CONNECT, and WSS frames remain encrypted unless a supported TLS interception path is separately implemented.
- VPNIFY egress still requires a physical-device test through both KNI proxy listeners while VPNIFY is connected.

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


## 0.4.8-shizuku-system-proxy — 2026-12-04

- Added optional Shizuku UserService integration for Android global HTTP proxy apply/restore.
- Added strict Settings.Global key allow-list, bounded settings command execution, snapshot-before-change, readback verification, rollback on apply failure, restore conflict confirmation and restore-before-stop.
- Kept the integration opt-in; Proxy Mode still follows Android normal routing and requires VPNIFY to include KNI if that route is desired.
- CI: run #227 passed 84/84 tests and verified the Debug APK signature and artifact.
- Device validation remains pending. Hosted Debug signer is ephemeral; re-sign with the same persistent local keystore before upgrading an existing installation.

## 0.4.9 HAR redaction hardening — CI run #235 (2026-12-04)

- Extended sensitive-name detection to compound API-key headers, access/private key names and signatures.
- Added an actual `X-Goog-Api-Key` sample header and asserts that its value is absent from exported HAR.
- Added URL userinfo, signature and access-key query values to the redaction test.
- Exact-commit Actions run #235 passed **89/89** tests, APK v2 signature verification and artifact uploads.
- Latest APK SHA-256: `6c4b30cbaedb991feb0c827180a8a4ef10d005f5f22a244877de1094531e8812`.
- Android 13 document-picker validation remains pending; the hosted Debug signer is ephemeral.
