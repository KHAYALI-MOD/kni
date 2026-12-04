# KNI — Project Continuity / Handoff

Snapshot: 2026-12-04  
Repository: `KHAYALI-MOD/kni`  
Working branch: `feature/kni-phase4-vpn-capture`  
Target package: `com.khayali.kni`

## Source-of-truth documents

- `/MASTER_ENGINEERING_PROMPT.txt` in the repository is the original 1,807-line specification copied verbatim from the user's project Library. Do not replace it with a summary.
- `docs/MASTER-ACCEPTANCE-MATRIX.md` maps the requirements to implementation and evidence.
- `docs/VERIFICATION.md` contains CI evidence and the remaining device checks.
- `docs/DEVICE-SMOKE-TEST.md` contains the Android 13 / S21 FE installation and smoke-test procedure.
- This document records cross-conversation technical decisions. Update it whenever branch, build, schema or architecture decisions change.

## User environment and hard constraints

- Samsung Galaxy S21 FE 5G, SM-G990U, Android 13 / API 33, Snapdragon 888, non-rooted.
- Phone-only development/install/test path; no PC or Android Studio dependency.
- Termux, MT Manager, Shizuku / wireless debugging and Android platform tools are available.
- Do not assume local Android SDK/NDK/Gradle are installed on the phone. GitHub Actions currently performs the canonical Android/NDK build.
- Preserve the database before reinstalling an APK signed with a different certificate.
- Never put a private signing keystore or passwords in Git or chat.

## Network architecture invariants

### Proxy Mode — primary mode

- Local HTTP proxy currently listens at `127.0.0.1:8080`.
- Supports HTTP/1.0 and HTTP/1.1; HTTPS CONNECT remains an opaque TLS tunnel apart from visible ClientHello metadata. Cleartext ws:// is parsed after a confirmed WebSocket 101 Upgrade.
- Outbound sockets use Android's normal network routing. They are not protected or bound to a physical underlay by KNI in Proxy Mode.
- VPNIFY should remain active; whether KNI is included by VPNIFY app routing must be checked on the device with a controlled egress endpoint.
- Do not add `VpnService.protect()` or physical-network binding to Proxy Mode. That would defeat the VPNIFY-preserving design.
- Proxy Mode is explicit-proxy capture, not all-device capture. Apps that ignore proxy settings may bypass it.

### VPN Capture Mode — optional, separate mode

- Uses Android `VpnService`, TUN and the pinned HEV TUN-to-SOCKS5 engine.
- Android normally permits one active VPN per user/profile. Starting KNI VPN Capture replaces the active VPN, including VPNIFY.
- Its own upstream sockets are protected and bound to a non-VPN physical underlay to avoid a TUN loop. Captured traffic therefore does not traverse VPNIFY in this mode.
- Keep it opt-in, show the acknowledgement, and do not claim simultaneous VPNIFY operation.
- Current capture records TCP/UDP L4 flow metadata and raw IPv4/IPv6 packets at the native TUN boundary; bounded PCAP export is implemented. Reliable per-flow originating UID attribution and packet-level DNS history remain incomplete.

### System settings

- Never change Android Private DNS, Wi-Fi DNS, global proxy, VPNIFY or Shizuku settings automatically.
- Do not infer that KNI's internal DNS resolver configures Android-wide DNS.
- Cloudflare Gateway DoT hostname/port in the project: `5sxvnrkmg5.cloudflare-gateway.com:853`. The DoH URL in the original prompt is truncated; do not guess the endpoint.

## Implemented code paths

1. Phase 1A — local loopback proxy, HTTP/1.0/1.1 framing, CONNECT tunnel, bounded traffic previews and Room storage.
2. Phase 2 — Host Override engine in the outbound resolution path, exact and leading-label wildcard matching, preferred/backup IP failover, expiry and rule controls.
3. Phase 3 — DNS profiles, UDP/TCP DNS, DoT/DoH transports, resolver cache/history and integration with outbound resolution. These are KNI-controlled resolution paths, not Android-wide DNS.
4. Phase 4A — optional Android VPN capture using HEV TUN-to-SOCKS5; TCP/UDP L4 flows and bounded previews.
5. Phase 4B — native PCAP writer records raw IPv4/IPv6 packets at the HEV TUN boundary and exports bounded PCAP files via SAF.
6. Phase 4C — TLS ClientHello metadata (offered TLS versions, visible SNI, ALPN and cipher-suite IDs) is extracted from CONNECT streams.
7. Phase 4D — cleartext RFC6455 WebSocket frames/messages are parsed only after a successful HTTP/1.1 Upgrade and stored with direction/control metadata.
8. Room schema — v1→v2→v3→v4→v5→v6. Room v4 adds Favorite/Remark, v5 TLS metadata and v6 WebSocket JSON through additive migrations.
9. Traffic UI — Favorite/Unfavorite, Remark, search, Copy/Delete, HTTP/1.1 Compose/Repeat and the WebSocket Detail tab.
10. Phase 4E / 0.4.7 — Local X.509 root CA manager, encrypted private-key storage using AES-GCM with an Android Keystore AES key, public .cer export, fingerprint display and test DNS/IP SAN leaf certificate issuance. TLS interception is not enabled.

## CI evidence and current source state

- Phase 4A baseline run #43: success, 59 tests, 0 failures/errors/skips; Debug APK and report uploaded.
- Run #44 failed in the combined Gradle build/test step after Room v4 interface additions. Source review found the test-only `FakeTrafficDao` still implemented the old `TrafficDao` contract; it was updated in commit `6bc8b2a7d2de144f19bc5d892ef54e14bd110041`.
- Run #45 on commit `6bc8b2a7d2de144f19bc5d892ef54e14bd110041`: **success**, 59 tests / 0 failures / 0 ignored. It produced versionCode 4 / versionName `0.4.0-phase4a-vpn-capture`; APK SHA-256 `273612a8a386588ec8742b96e02ce10736f467a778950347a270c929270f203a`.
- The next source commit carries versionCode 5 / versionName `0.4.1-phase4a-traffic-actions`. Its own GitHub Actions run must pass before its APK is distributed.
- The CI APK is a Debug build, signed with the runner's ephemeral debug key. It is not a stable release-signed APK and may not update an installation signed by another certificate.
- Run #46 verified versionCode 5 / 0.4.1, 59 tests, APK v2 signature and artifact upload. SHA-256: `bfe5406ed1d9484fbf45f3cdaa8f9084bd28918404942b251140d6b7494e3976`.
- Run #47 verified versionCode 6 / `0.4.2-traffic-search-retention` successfully.
- Current source commit `b0318b386c12323f1bea0572067bec63ce5d6a09` adds HTTP/1.1 Compose and supported Repeat/Repeat+, versionCode 7 / `0.4.3-http-compose-repeat`; exact-commit CI run #48 passed 62/62 tests and all build/signature/artifact gates. APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6`.
- The 0.4.5 APK was a hosted Debug build signed with ephemeral certificate SHA-256 `31a8f10066318ee3a744a152586810e3ba52403bca9495c57d8c23521862905a`; stable release signing remains pending.
- Current version 0.4.6 / versionCode 10 commit `07747dfc95031076ee187c46336b5779c6b4dc0f` passed GitHub Actions run #203 with 77 tests and all build/signature/artifact gates. APK SHA-256: `5a4c7707f4e4b252831ad5c800c7822fe7ef7d841aabd0e8fe3be8eb07dad503`; hosted Debug certificate SHA-256: `43a7a6ff2fec4b893a6371cbe44d147bc923d5580a1988455b055f180f7bc3c1` (ephemeral).

## Remaining requirements — do not mark complete without evidence

- Remaining Phase 4B: packet-level DNS history, reliable per-flow UID/app attribution, packet/session lifecycle and deeper TUN diagnostics. Bounded raw IPv4/IPv6 PCAP export is implemented.
- Remaining Phase 5: supported HTTPS MITM/decryption, server-certificate extraction and HTTP/2 frame/HPACK parsing. TLS ClientHello metadata and local CA generation/export are implemented; Android Keystore and CA installation need physical validation.
- Remaining Phase 6: WSS frames after TLS interception and permessage-deflate decompression. Cleartext ws:// frame/message parsing, masking, directions, fragments and control frames are implemented in 0.4.6.
- Phase 7: Compose and supported Repeat/Repeat+ are implemented. Replay Tasks exist; Request Rewrite, Block/Allow, white/black lists, Breakpoints and a complete rule engine remain incomplete.
- Phase 8: QUIC/HTTP/3, DoQ and deeper protocol dissectors.
- Phase 9: measured CPU/RAM/battery/latency/throughput, retention/session improvements, stable release signing and release hardening.
- Device proof: S21 FE install, Room v1→v6 restore from actual Phase 1A backup, Proxy egress through VPNIFY, controlled Host Override IP/SNI validation, DNS/DoT test, foreground-service lifecycle, real ws:// / wss:// sessions and separate VPN Capture TCP/UDP/PCAP test.

## Native PCAP extension point — implemented

HEV reads raw IP packets from the TUN descriptor before passing them into the userspace network stack. KNI's native PCAP writer is integrated at the HEV TUN ingress/egress boundaries for raw IPv4/IPv6 packets, writes bounded timestamped records, enforces a file-size cap and exports the capture through Android's document picker. The SOCKS5 relay remains a separate reconstructed L4 stream/datagram path.

Remaining packet work: packet-level DNS history, reliable originating UID/app mapping, session indexing and performance/long-capture measurements.

## Next execution order

1. Back up the existing KNI Room database on the S21 FE before replacing an installed APK with a different signing certificate.
2. Re-sign the 0.4.6 Debug APK with the user's persistent local keystore before phone installation; never publish that key.
3. Install on Android 13 and test foreground-service start/stop, proxy lifecycle and Room v1→v6 import/rollback against the actual Phase 1A backup.
4. Verify HTTP and SOCKS5 Proxy Mode public egress while VPNIFY is active and routes KNI; record country/IP from controlled endpoints. Do not change system VPN/DNS/proxy settings.
5. Test real cleartext ws:// sessions, large/fragmented messages, capture bounds and long-lived connection behaviour. WSS remains opaque until CA/MITM is implemented.
6. Validate VPN Capture separately: selected app TCP/UDP, raw PCAP file open in a packet analyzer, stop/revoke/network-change lifecycle and resource usage. It replaces the active VPN and uses the physical underlay.
7. Validate 0.4.7 CA Manager on the S21 FE: generate/reload through Android Keystore, export the public .cer, install it manually, compare the SHA-256 fingerprint and verify a test client that explicitly trusts user CAs.
8. Implement opt-in TLS interception only after CA device validation: default OFF, per-host bypass, normal upstream certificate/hostname verification, no h2 advertisement until HTTP/2/HPACK exists, and explicit handling for pinning/custom trust managers. Then parse WSS through the decrypted path.
9. Continue HTTP/2/HPACK, Replay/Rewrite/Block/Allow, QUIC/HTTP/3 and remaining Toolbox/Config rule engines.

Never label a feature complete because a screen or button exists. Require source path + tests + device evidence appropriate to the feature.

Never label a feature complete because a screen or button exists. Require source path + tests + device evidence appropriate to the feature.

## Favorite-preserving retention and database search

The Room DAO deletes only non-favorite traffic rows outside the newest configured window. Favorite rows are retained regardless of age. The UI search query is executed in SQLite and searches hostname, URL, connected IP, method and protocol; it can be combined with favorites-only filtering. CI extracts and runs the exact query strings from `TrafficDao.kt` against an in-memory SQLite database to test these semantics.


## 0.4.3 HTTP Compose / Repeat architecture

- app/src/main/java/com/khayali/kni/http/HttpRequestEngine.kt validates and executes explicitly composed HTTP/1.1 requests.
- The application property KniApplication.httpRequestEngine wires it to DefaultOutboundConnectionManager; request resolution therefore uses the same Host Override and DNS pipeline as Proxy Mode.
- HTTP connects to the resolved numeric IP. HTTPS layers a standard SSLSocket over that socket, sets endpoint identification to HTTPS and sends SNI for the original hostname. It does not install a CA or perform MITM.
- RequestComposerActivity supplies method, URL, headers and a UTF-8 body (up to 1 MiB).
- Repeat/Repeat+ only appear for supported HTTP/1.0/1.1 records. CONNECT, WebSocket Upgrade, chunked uploads and known binary content types are excluded. A truncated saved body disables direct Repeat; Repeat+ displays a truncation warning and allows editing the captured preview.
- Response body storage remains bounded by the existing 10 KiB CaptureBuffer; response parsing handles HTTP/1.0 and HTTP/1.1 framing only.
- CI loopback tests assert actual request wire bytes and saved traffic data. Device HTTPS certificate validation, controlled Host Override/SNI and VPNIFY egress are still required before marking those acceptance checks device-verified.

## 0.4.7 Local CA Manager — CI verified

- Current branch commit: ce2b2e0ff7ce9e9be481dfad88f7f988ad73e5b3.
- Version: 0.4.7-local-ca-manager, versionCode 11.
- GitHub Actions run #208: 83 tests, 0 failures/errors/skips; build, localization, PCAP, Room migration, certificate tests, APK signature and artifact gates passed.
- APK SHA-256: e63fa33fa642e729d9e184eeb10d0e15a95f2a8c0bcb935d919f4dbd54b495af.
- Root key protection: RSA-2048 PKCS#8 is encrypted with AES-256-GCM. The AES key is held by Android Keystore; only encrypted key bytes and the public certificate are stored in KNI app-private noBackupFilesDir. Public export is DER .cer only.
- Certificate tests cover root constraints/self-signature, persistence/fingerprint reload, DNS/IP SAN leaf issuance, broken-material rejection and GCM tamper detection.
- Boundary: TLS MITM/HTTPS decryption/WSS decoding are not included in this version. Android Keystore runtime and actual user-CA installation remain S21 FE device checks.

## Physical-device checkpoint — Proxy baseline on 0.4.7 (2026-12-04)

- User installed and launched the 0.4.7 Debug APK on the Samsung Android 13 device; the main screen showed Proxy status RUNNING with HTTP `127.0.0.1:8080` and SOCKS5 `127.0.0.1:1080`.
- On-device Termux curl through HTTP proxy: `http://example.com/` returned HTTP/1.1 200 OK and the chunked HTML body.
- On-device Termux curl through HTTP proxy: `https://example.com/` received KNI's HTTP/1.1 200 CONNECT response, completed TLS 1.3 certificate verification (OpenSSL result 0), negotiated h2 inside the tunnel and received HTTP/2 200.
- These results confirm the explicit proxy and opaque CONNECT tunnel for the tested curl flows. They do not prove HTTP/2 parsing, TLS interception, traffic-row persistence, all-app capture or VPNIFY egress.
- Matching device evidence was recorded in `docs/DEVICE-SMOKE-TEST.md` by commit `cd8bc3fb6909d5648f557f9369817eb0328892c6`.
- Next device gate: inspect the Requests tab and verify both entries persisted. Then test egress comparison without changing VPNIFY or Android network settings. Continue Host Override and DNS checks only after the capture rows are confirmed.


## 0.4.8 Shizuku integration — CI verified (2026-12-04)

- PR #3 branch `feature/kni-0.4.8-proxy-shizuku` was synchronized with the latest base through merge commit `984e7b186b2b7749e5b2f3bd6292a82b9afed9c7`; no changed-file overlaps existed between Shizuku integration and the later TLS/doc updates.
- Exact merge commit passed Actions run #227: 84/84 tests, localization check, native PCAP test, Android assembleDebug, Room/DAO SQLite check, APK signature and artifact upload.
- 0.4.8 package: `com.khayali.kni`, versionCode 12, versionName `0.4.8-shizuku-system-proxy`.
- APK SHA-256: `21824628ac025d0d9e1f997e0f910f0bf12c3bbaa2523c623a0852b1184f5337`; APK size 8,317,714 bytes.
- CI signer certificate SHA-256: `f2a07f003b97dd3a018de821ecc8758655730041bdc10121ea2d8fd90ba7fd36` (ephemeral hosted Debug key).
- The Shizuku system HTTP proxy is opt-in and still awaits Android 13 device testing. Keep PR #3 Draft until apply/restore and failure recovery are tested on the S21 FE.
- This feature does not provide all-app capture or UDP/QUIC redirection. VPNIFY routing still depends on the user's VPNIFY app-routing selection.

## 0.4.9 current release candidate — CI verified (2026-12-04)

- Branch: `feature/kni-0.4.8-proxy-shizuku`; exact CI-tested source commit: `7dd204baca4a1ad09b8ed2e69364b6dd4f77af91`.
- GitHub Actions run #232 passed localization, native PCAP, assembleDebug, tests, JUnit gate, SQLite DAO contract, APK v2 signature and artifact uploads.
- JUnit: **89/89**, no failures/errors/skips; all five HAR exporter tests passed.
- Package: `com.khayali.kni`, versionCode 13, versionName `0.4.9-redacted-har-export`, minSdk 26/targetSdk 33.
- APK size 8,326,481 bytes; SHA-256 `5581760d01c344e22ca0f5c5348bcec2af926587361dd54a42553afc20fa1e0d`.
- Hosted Debug signer certificate SHA-256 `d750d31fcbbfc35b264fc1d6b4a55dff567799e7bdc1e4a3af8d005328b2207f` is ephemeral; use the same persistent local keystore for installation continuity.
- 0.4.9 adds privacy-redacted single-record HAR 1.2 export. Credentials, cookies, API-key and token/password/secret/session-like values are redacted; bodies are omitted by default; CONNECT is marked opaque.
- Shizuku global HTTP proxy remains opt-in and only covers apps honoring Android's global HTTP proxy. It is not transparent all-protocol capture.
- Device follow-up remains: HAR document-picker export/opening, Shizuku apply/restore/recovery, VPNIFY egress via Network Diagnostics, Host Override failover/SNI, DNS UDP/TCP/DoT/DoH, CA Keystore/trust, and separate VPN Capture/PCAP.
- Do not uninstall 0.4.7 until its data backup ZIP is exported and verified. Re-sign 0.4.9 with the same persistent local key before installing/upgrading.

## Latest 0.4.9 binary — run #235 (2026-12-04)

- Exact branch head tested: `657d1416b408aef42a9d2c110d4d44984934065f` on `feature/kni-0.4.8-proxy-shizuku`.
- Actions run #235 completed successfully: **89/89 tests**, including five HAR exporter tests; localization, PCAP, Android build, SQLite checks, APK v2 signature verification, and artifact uploads passed.
- Package `com.khayali.kni`, versionCode 13, `0.4.9-redacted-har-export`, minSdk 26 / targetSdk 33.
- Latest APK size **8,326,481 bytes**; SHA-256 `6c4b30cbaedb991feb0c827180a8a4ef10d005f5f22a244877de1094531e8812`.
- Debug signer SHA-256 `80e903670eabbed9bb980cf40cd8900a26f45a2acd313c4a47a5630ea6d60481`; hosted and ephemeral, not a persistent release key.
- HAR redaction additionally covers compound `X-Goog-Api-Key` style headers, api-key/access-key/private-key/signature names; tests include actual values for these cases and URL userinfo removal.
- Device validation remains open for HAR document picker, Shizuku apply/restore/recovery, VPNIFY egress, live Host Override failover/SNI, DNS transports, CA trust/Keystore, and separate VPN Capture/PCAP.
- Keep the DB backup and stable local keystore safe. Re-sign with the same local key before upgrading the installed 0.4.7 application.
