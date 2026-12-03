# KNI — MASTER_ENGINEERING_PROMPT Acceptance Matrix

Status snapshot: 2026-12-03  
Repository: `KHAYALI-MOD/kni`  
Implementation branch: `feature/kni-phase4-vpn-capture`  
Target device: Samsung Galaxy S21 FE (SM-G990U), Android 13 / API 33

This document maps the original `MASTER_ENGINEERING_PROMPT.txt` to observable source, test and device evidence. A source implementation is not automatically a device-verified feature. A successful Debug CI run is not a release sign-off.

## Overall gates

| Gate | Status | Evidence / remaining proof |
|---|---|---|
| Existing source builds | CI verified through run #45 | Run #45 built Room v4/Favorite/Remark source; current 0.4.1 Copy/Delete and versionCode 5 changes await their own run |
| Unit tests | 59 passed on run #45 | 0 failures, 0 errors, 0 ignored; rerun for the current 0.4.1 commit |
| S21 FE Android 13 install | Pending | Install, launch, foreground services and lifecycle smoke test |
| Phase 1A Room v1 import through current schema | Pending device test | Migration chain is now v1→v2→v3→v4; verify actual old backup on phone |
| Proxy path through VPNIFY | Previously confirmed on Phase 1A only | Re-run current build with controlled external IP endpoint; do not infer from Internet access |
| VPN Capture path | Code + CI baseline only | Test selected app TCP/UDP, stop/revoke/network changes; VPN Capture takes VPN slot and uses non-VPN underlay |
| Stable release signing | Pending | Requires user's persistent private keystore; never commit it |
| Final release package | Not ready | Current artifact is Debug, not a release-signed APK |

## Implemented in source (with stated boundaries)

| Requirement group | Current status |
|---|---|
| Android app / Proxy service | Loopback HTTP proxy on 127.0.0.1:8080; bounded concurrent clients; HTTP/1.0 and HTTP/1.1 |
| HTTPS CONNECT | Opaque TCP tunnel; TLS payload is not decrypted or parsed |
| Host Override | Exact and leading-label wildcard rules, optional port, preferred/backup IPs, failover, enable/disable, favorite, remark, expiry; integrated into the outbound resolution path |
| DNS | System DNS, UDP, TCP, DoT and RFC 8484 DoH code paths; profiles, timeout/retry/failover, cache and history |
| Database | Room traffic/Host/DNS storage, ZIP backup/restore, explicit v1→v4 migrations; Favorite records are retained when normal history is trimmed |
| Phase 4A VPN Capture | Optional Android VpnService + TUN-to-SOCKS5 native bridge; TCP/UDP L4 flow records, byte counters and bounded previews |
| Local traffic actions | Favorite/Unfavorite, Remark, DB search, favorites-only, Copy/Delete and 0.4.3 HTTP Compose/Repeat/Repeat+ source implemented; 0.4.3 awaits CI and device smoke test |

## Partially implemented or awaiting device proof

| Requirement | Gap / exact limit |
|---|---|
| VPNIFY-preserving Proxy mode | Architecture leaves Proxy outbound sockets on Android's normal VPN route, but the Phase 4A build still needs an on-device controlled egress test |
| HTTP/2 | HTTPS CONNECT passes encrypted TLS bytes; KNI does not decode HTTP/2 frames |
| WebSocket | HTTP Upgrade pass-through only; no frame/message parser |
| TLS | No KNI CA private key or MITM engine; no TLS metadata extraction/Certificate tab |
| DNS over HTTPS Gateway | Prompt's endpoint is truncated; derived candidate is disabled and unverified |
| Cloudflare Gateway DoT | Profile is seeded disabled; real endpoint test from current APK/device is pending |
| Per-app capture | VPN builder supports selected package allow-list, but records do not yet carry reliable originating UID/app attribution |
| DNS via VPN TUN | Mapping DNS address is configured for the tunnel engine; full per-app DNS history/Host Override attribution through the TUN is not complete |
| Sessions / restore | ZIP database backup/restore exists; real Phase 1A→current schema restore has not yet been verified on the phone |
| Performance | Bounded client/flow/traffic limits exist; battery, CPU, memory, packet-loss and throughput benchmarks are not recorded |

## Not implemented in the current branch

- Raw packet PCAP/PCAPNG export and packet-level DNS history.
- Per-flow originating UID/application attribution and connection-to-app correlation.
- TCP packet-level sequence tracking, retransmission/fragmentation analysis and user-visible stream reassembly.
- TLS handshake metadata extraction, local CA management and supported HTTPS MITM.
- HTTP/2 frame parsing; HTTP/3/QUIC parser and QUIC decryption.
- WebSocket frame/message parsing, fragment reassembly, ping/pong and WSS message inspection.
- DoQ and DNSCrypt transports.
- Repeat, Repeat+, Compose, Replay, Request Editor, HAR export.
- Rewrite, Block/Allow, White/Black Lists and full rule engine.
- Intent & Deep Link Inspector.
- Network Diagnostics dashboard and measured CPU/RAM/battery/latency/throughput metrics.
- Encrypted database/key-management UX, localized Arabic/English UI, and final release signing.

## Acceptance rules

1. Do not mark a row complete from a UI label, mock value, source comment or successful compile alone.
2. Attach unit/integration test evidence to engine behavior.
3. Attach physical-device steps and logs to Android lifecycle, routing, VPNIFY and database-migration claims.
4. Keep Proxy Mode and VPN Capture separate. VPN Capture normally replaces the active VPN and its upstream sockets use the non-VPN physical underlay; it must not be represented as VPNIFY-preserving.
5. Do not present the current Phase 4A Debug APK as a final release build.
6. Update this matrix when a feature's code, test evidence or device verification actually changes.


## 0.4.3 HTTP Compose / Repeat status

| Requirement | Current source status | Evidence still required |
|---|---|---|
| Compose HTTP request | Real HTTP/1.1 request engine and UI; UTF-8 body capped at 1 MiB | CI loopback tests and device endpoint test |
| Host Override / DNS | Uses KNI DefaultOutboundConnectionManager.resolve() then opens the resolved target | Device test showing connected IP and original Host |
| HTTPS identity | TLS layered over numeric-IP socket; original hostname used for SNI and HTTPS endpoint verification | Device test against a valid TLS endpoint and controlled Host Override |
| Repeat | New outbound request from an untruncated supported HTTP/1.x row | Device test verifying server receives a second request |
| Repeat+ | Opens editor seeded with saved headers/body preview; warns on truncated preview | Device test editing a header/body |
| Unsupported request forms | CONNECT, WebSocket Upgrade, chunked request bodies and recognized binary content types excluded | Keep UI explicit; do not claim those are replayable |
