# KNI — MASTER_ENGINEERING_PROMPT Acceptance Matrix

Status snapshot: 2026-12-04  
Repository: `KHAYALI-MOD/kni`  
Implementation branch: `feature/kni-phase4-vpn-capture`  
Target device: Samsung Galaxy S21 FE (SM-G990U), Android 13 / API 33

This document maps the original `MASTER_ENGINEERING_PROMPT.txt` to observable source, test and device evidence. A source implementation is not automatically a device-verified feature. A successful Debug CI run is not a release sign-off.

## Overall gates

| Gate | Status | Evidence / remaining proof |
|---|---|---|
| Existing source builds | 0.4.6 CI verified | VersionCode 10 / 0.4.6 exact source commit passed run #203; Android build, 77 tests, migrations, APK signature and artifact upload passed |

| Unit tests | 77 passed on run #203 | 0 failures, 0 errors, 0 skipped; six WebSocket parser tests and one end-to-end Proxy Upgrade test are included |

| S21 FE Android 13 install | Pending | Install, launch, foreground services and lifecycle smoke test |
| Phase 1A Room v1 import through current schema | Pending device test | Migration chain is now v1→v2→v3→v4→v5→v6; SQLite tests cover additive v4→v5 TLS and v5→v6 WebSocket columns; verify actual old backup on phone |
| Proxy path through VPNIFY | Previously confirmed on Phase 1A only | Re-run current build with controlled external IP endpoint; do not infer from Internet access |
| VPN Capture path | Source + CI verified; device pending | Test selected app TCP/UDP, stop/revoke/network changes; VPN Capture takes VPN slot and uses non-VPN underlay |
| Stable release signing | Pending | Requires user's persistent private keystore; never commit it |
| Final release package | Not ready | Current artifact is Debug, not a release-signed APK |

## Implemented in source (with stated boundaries)

| Requirement group | Current status |
|---|---|
| Android app / Proxy service | Loopback HTTP proxy on 127.0.0.1:8080; bounded concurrent clients; HTTP/1.0 and HTTP/1.1 |
| HTTPS CONNECT | Opaque TCP tunnel; visible ClientHello metadata is parsed/stored (offered versions, visible SNI, ALPN and cipher IDs); TLS content remains encrypted |
| Host Override | Exact and leading-label wildcard rules, optional port, preferred/backup IPs, failover, enable/disable, favorite, remark, expiry; integrated into the outbound resolution path |
| DNS | System DNS, UDP, TCP, DoT and RFC 8484 DoH code paths; profiles, timeout/retry/failover, cache and history |
| Database | Room traffic/Host/DNS storage, ZIP backup/restore, explicit v1→v6 migrations; v4→v5 TLS metadata and v5→v6 WebSocket JSON are nullable additive columns |
| Phase 4A/4B VPN Capture | Optional Android VpnService + TUN-to-SOCKS5 native bridge; native TUN boundary captures raw IPv4/IPv6 PCAP in both directions with bounded export; TCP/UDP L4 records remain separate |
| Local traffic actions | Favorite/Unfavorite, Remark, DB search, favorites-only, Copy/Delete, HTTP/1.1 Compose and supported Repeat/Repeat+ implemented; 0.4.5 exact source CI-verified in run #169 |

## Partially implemented or awaiting device proof

| Requirement | Gap / exact limit |
|---|---|
| VPNIFY-preserving Proxy mode | Network Diagnostics probes both HTTP and SOCKS5 egress; architecture leaves Proxy sockets on Android normal route; actual U.S. IP still needs on-device test with VPNIFY routing KNI |
| HTTP/2 | HTTPS CONNECT passes encrypted TLS bytes; KNI does not decode HTTP/2 frames |
| WebSocket | Cleartext ws:// is parsed after confirmed 101 Upgrade; bounded frames/messages and directions are stored; WSS remains encrypted within TLS CONNECT |
| TLS | ClientHello metadata is parsed from CONNECT bytes and shown in Traffic Details; no CA, MITM, content decryption or server-certificate extraction |
| DNS over HTTPS Gateway | Prompt's endpoint is truncated; derived candidate is disabled and unverified |
| Cloudflare Gateway DoT | Profile is seeded disabled; real endpoint test from current APK/device is pending |
| Per-app capture | VPN builder supports selected package allow-list, but records do not yet carry reliable originating UID/app attribution |
| DNS via VPN TUN | Mapping DNS address is configured for the tunnel engine; full per-app DNS history/Host Override attribution through the TUN is not complete |
| Sessions / restore | ZIP database backup/restore exists; real Phase 1A→current schema restore has not yet been verified on the phone |
| Performance | Bounded client/flow/traffic limits exist; battery, CPU, memory, packet-loss and throughput benchmarks are not recorded |

## Not implemented in the current branch

- Packet-level DNS history, PCAPNG export and reliable originating UID/app attribution. Bounded raw PCAP export is implemented and native PCAP writer tests pass.
- Per-flow originating UID/application attribution and connection-to-app correlation.
- TCP packet-level sequence tracking, retransmission/fragmentation analysis and user-visible stream reassembly.
- Local CA management, supported HTTPS MITM, certificate extraction and decryption.
- HTTP/2 frame parsing; HTTP/3/QUIC parser and QUIC decryption.
- WSS frame inspection after TLS decryption; compression/RSV1 decompression is not implemented.
- DoQ and DNSCrypt transports.
- Replay/HAR export. HTTP/1.1 Compose and supported Repeat/Repeat+ are implemented; replay task runner uses the same bounded engine.
- Rewrite, Block/Allow, White/Black Lists and full rule engine.
- Intent & Deep Link Inspector.
- Measured CPU/RAM/battery/latency/throughput benchmarks; Network Diagnostics and manually triggered HTTP/SOCKS5 public egress probes are implemented.
- Encrypted database/key-management UX, physical Arabic/RTL layout validation, and final release signing.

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
| Compose HTTP request | Real HTTP/1.1 request engine and UI; UTF-8 body capped at 1 MiB; loopback CI tests passed in run #48 | S21 FE test against controlled HTTP endpoint |

| Host Override / DNS | Uses KNI DefaultOutboundConnectionManager.resolve() then opens the resolved target; loopback path covered by CI | Device test showing connected IP and original Host |

| HTTPS identity | TLS layered over numeric-IP socket; original hostname used for SNI and HTTPS endpoint verification | Device test against a valid TLS endpoint and controlled Host Override |

| Repeat | New outbound request from an untruncated supported HTTP/1.x row; code and loopback tests included in run #48 | Device test verifying server receives a second request |

| Repeat+ | Opens editor seeded with saved headers/body preview; warns on truncated preview | Device test editing a header/body |

| Unsupported request forms | CONNECT, WebSocket Upgrade, chunked request bodies and recognized binary content types excluded | Keep UI explicit; do not claim those are replayable |


## 0.4.3 exact-commit CI evidence

- Commit: `b0318b386c12323f1bea0572067bec63ce5d6a09`.
- Run: [#48 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47000558956), completed successfully.
- Tests: 62 executed, 0 failures, 0 errors, 0 skipped; SQLite Traffic DAO contract test passed.
- APK: versionCode 7 / `0.4.3-http-compose-repeat`, 4,351,818 bytes; v2 APK signature verified.
- APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6`.
- This does not close physical-device, stable signing or unimplemented-feature gates above.

## 0.4.6 WebSocket frame inspection — CI verified (run #203)

| Requirement | Current source implementation | Evidence required |
|---|---|---|
| WebSocket activation | Parses only when client request and upstream response both contain Upgrade: websocket and upstream returns HTTP 101 | Loopback Proxy integration test passed in run #203 |
| Frame directions | Captures client-to-server and server-to-client byte streams separately | Loopback ProxyServer test sends one masked client Text frame and receives one unmasked server Text frame |
| RFC 6455 framing | FIN, opcode, masking, extended 16/64-bit lengths, RSV1, Text/Binary/Continuation, Ping/Pong/Close | Unit tests for masks, 126-byte extended length, fragmentation, control frames and partial captures |
| Message assembly | Reassembles Text/Binary continuation fragments; limits to 4 KiB/message preview and 64 messages/128 frames | CI tests and physical-device stress test |
| Compression | RSV1 is detected; payload stays Base64/HEX and is not falsely displayed as decoded text | Decompression remains future work |
| Storage | Room v5→v6 adds nullable webSocketDataJson; old rows are preserved | SQLite migration check passed in run #203; actual Phase 1A backup migration on the phone remains pending |
| WSS | Remains opaque inside HTTPS CONNECT; no frame parsing until TLS interception is separately implemented | CA/MITM design and trust/pinning tests remain open |

### 0.4.6 scope exclusions

- The parser only sees cleartext ws:// frames that pass through KNI's explicit HTTP proxy after a successful Upgrade.
- It does not capture apps that bypass the configured proxy.
- It does not decrypt WSS, perform TLS MITM, bypass pinning or inflate permessage-deflate payloads.
- This does not provide all-device UDP/QUIC/HTTP3 interception or replace the separate VPN Capture mode.
- Run #203 passed the build, 77 JUnit tests, Room v5→v6 SQLite migration, localization parity, signature verification and APK artifact upload. Physical device validation remains required.

## 0.4.6 exact-commit CI evidence

- Commit: `07747dfc95031076ee187c46336b5779c6b4dc0f`.
- Run: [#203 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47227634821), completed successfully.
- Tests: 77 executed, 0 failures, 0 errors, 0 skipped.
- Room migrations: v4→v5 TLS metadata and v5→v6 WebSocket JSON SQLite checks passed; existing traffic rows were preserved.
- Native PCAP writer and Arabic/English resource parity checks passed.
- APK: versionCode 10 / `0.4.6-websocket-frame-inspection`, 4,953,053 bytes; APK v2 signature verified.
- APK SHA-256: `5a4c7707f4e4b252831ad5c800c7822fe7ef7d841aabd0e8fe3be8eb07dad503`.
- Hosted Debug certificate SHA-256: `43a7a6ff2fec4b893a6371cbe44d147bc923d5580a1988455b055f180f7bc3c1` (ephemeral).
- Artifacts: Debug APK `15783693726`; test report `15785761398`.
- CI does not prove physical VPNIFY egress, Room import from the user's actual Phase 1A backup, foreground-service lifecycle, real-device ws:///wss:// behaviour or performance.

