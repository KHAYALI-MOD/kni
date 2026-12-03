# KNI — Project Continuity / Handoff

Snapshot: 2026-12-03  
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
- Supports HTTP/1.0 and HTTP/1.1; HTTPS CONNECT is an opaque TCP tunnel.
- Outbound sockets use Android's normal network routing. They are not protected or bound to a physical underlay by KNI in Proxy Mode.
- VPNIFY should remain active; whether KNI is included by VPNIFY app routing must be checked on the device with a controlled egress endpoint.
- Do not add `VpnService.protect()` or physical-network binding to Proxy Mode. That would defeat the VPNIFY-preserving design.
- Proxy Mode is explicit-proxy capture, not all-device capture. Apps that ignore proxy settings may bypass it.

### VPN Capture Mode — optional, separate mode

- Uses Android `VpnService`, TUN and the pinned HEV TUN-to-SOCKS5 engine.
- Android normally permits one active VPN per user/profile. Starting KNI VPN Capture replaces the active VPN, including VPNIFY.
- Its own upstream sockets are protected and bound to a non-VPN physical underlay to avoid a TUN loop. Captured traffic therefore does not traverse VPNIFY in this mode.
- Keep it opt-in, show the acknowledgement, and do not claim simultaneous VPNIFY operation.
- Current capture records TCP/UDP L4 flow metadata, byte counters and bounded payload previews. This is not raw packet PCAP and does not provide originating UID attribution.

### System settings

- Never change Android Private DNS, Wi-Fi DNS, global proxy, VPNIFY or Shizuku settings automatically.
- Do not infer that KNI's internal DNS resolver configures Android-wide DNS.
- Cloudflare Gateway DoT hostname/port in the project: `5sxvnrkmg5.cloudflare-gateway.com:853`. The DoH URL in the original prompt is truncated; do not guess the endpoint.

## Implemented code paths

1. Phase 1A — local loopback proxy, HTTP/1.0/1.1 framing, CONNECT tunnel, bounded traffic previews and Room storage.
2. Phase 2 — Host Override engine in the outbound resolution path, exact and leading-label wildcard matching, preferred/backup IP failover, expiry and rule controls.
3. Phase 3 — DNS profiles, UDP/TCP DNS, DoT/DoH transports, resolver cache/history and integration with outbound resolution. These are KNI-controlled resolution paths, not Android-wide DNS.
4. Phase 4A — optional Android VPN capture using HEV TUN-to-SOCKS5; TCP/UDP L4 flows and bounded previews.
5. Room schema — v1→v2→v3→v4. Room v4 adds traffic Favorite/Remark columns non-destructively.
6. Traffic UI — Favorite/Unfavorite, Remark save/clear, favorites-only filtering, Copy/Delete, database-backed search and Favorite-preserving retention. Version 0.4.3 adds HTTP/1.1 Compose and supported Repeat/Repeat+ through the real KNI resolution path.

## CI evidence and current source state

- Phase 4A baseline run #43: success, 59 tests, 0 failures/errors/skips; Debug APK and report uploaded.
- Run #44 failed in the combined Gradle build/test step after Room v4 interface additions. Source review found the test-only `FakeTrafficDao` still implemented the old `TrafficDao` contract; it was updated in commit `6bc8b2a7d2de144f19bc5d892ef54e14bd110041`.
- Run #45 on commit `6bc8b2a7d2de144f19bc5d892ef54e14bd110041`: **success**, 59 tests / 0 failures / 0 ignored. It produced versionCode 4 / versionName `0.4.0-phase4a-vpn-capture`; APK SHA-256 `273612a8a386588ec8742b96e02ce10736f467a778950347a270c929270f203a`.
- The next source commit carries versionCode 5 / versionName `0.4.1-phase4a-traffic-actions`. Its own GitHub Actions run must pass before its APK is distributed.
- The CI APK is a Debug build, signed with the runner's ephemeral debug key. It is not a stable release-signed APK and may not update an installation signed by another certificate.
- Run #46 verified versionCode 5 / 0.4.1, 59 tests, APK v2 signature and artifact upload. SHA-256: `bfe5406ed1d9484fbf45f3cdaa8f9084bd28918404942b251140d6b7494e3976`.
- Run #47 verified versionCode 6 / `0.4.2-traffic-search-retention` successfully.
- Current source commit `b0318b386c12323f1bea0572067bec63ce5d6a09` adds HTTP/1.1 Compose and supported Repeat/Repeat+, versionCode 7 / `0.4.3-http-compose-repeat`; exact-commit CI run #48 passed 62/62 tests and all build/signature/artifact gates. APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6`.
- The current APK is a hosted Debug build signed with ephemeral certificate SHA-256 `fd14c19d14c90cf4faa96ea2377ee7626c45243fc7eb66ee8a1c4e049671ad1d`; stable release signing is still pending.

## Remaining requirements — do not mark complete without evidence

- Phase 4B: raw packet PCAP/PCAPNG, packet-level DNS capture, packet/session lifecycle and reliable per-flow UID/app attribution.
- Phase 5: TLS ClientHello/handshake metadata, CA management and supported MITM, HTTP/2 parser.
- Phase 6: WebSocket frame/message parser, direction, fragmentation and WSS handling when decryption is available.
- Phase 7: Compose and supported Repeat/Repeat+ are implemented in 0.4.3 through `HttpRequestEngine`; Replay, Rewrite, Block/Allow, white/black lists and the full rules engine remain unimplemented.
- Phase 8: QUIC/HTTP/3, DoQ and protocol dissectors.
- Phase 9: Network Diagnostics, measured CPU/RAM/battery/latency/throughput, retention/session management and stable release signing.
- Device proof: S21 FE install, Room v1→v4 restore, current Proxy egress through VPNIFY, controlled Host Override IP/SNI validation, DNS/DoT test, foreground-service lifecycle and separate VPN Capture TCP/UDP test.

## Correct PCAP extension point

HEV reads packets from the TUN descriptor inside its native tunnel loop before passing them into the userspace network stack. A true PCAP implementation must hook that raw-packet path and write bounded packet records with timestamps/link/IP metadata. The downstream SOCKS5 relay sees reconstructed TCP streams / UDP datagrams, not the original IP packets. Adding a UI export button or serializing relay previews as PCAP would be misleading.

The KNI repository currently pins HEV as a Git submodule at commit `75dbc1e9ace6c70d3d1b94df7c283efe1de7effc`. A native raw-packet hook requires an updated maintained HEV fork/submodule or a properly vendored native source integration; do not fake PCAP from L4 flow previews.

## Next execution order

1. Complete the 0.4.3 Android 13 physical-device smoke test after creating and checking the pre-upgrade database backup and signing the APK with the user's persistent local keystore.
2. Verify Proxy Mode egress through VPNIFY with a controlled external endpoint; do not change VPNIFY, Private DNS, Wi-Fi DNS or global proxy settings.
3. Exercise the Room v1→v4 import/rollback path against the actual Phase 1A backup on the S21 FE.
4. Verify DNS UDP/TCP/DoT/DoH profiles and exact/wildcard Host Override using controlled reachable endpoints.
5. Validate VPN Capture separately with a non-critical selected test app, knowing it replaces the active VPN and uses the physical underlay.
6. Implement Phase 4B raw PCAP at the HEV raw TUN packet loop, then add packet-level tests and PCAPNG reader validation.
7. Implement TLS ClientHello metadata and parser fixtures before certificate authority/MITM and HTTP/2 work; follow with WebSocket parsing, Replay/Rewrite/Block/Allow, QUIC/HTTP/3, diagnostics and performance measurements.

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
