# KNI — MASTER_ENGINEERING_PROMPT Acceptance Matrix

Status snapshot: 2026-12-04  
Repository: `KHAYALI-MOD/kni`  
Implementation branch: `feature/kni-phase4-vpn-capture`  
Target device: Samsung Galaxy S21 FE (SM-G990U), Android 13 / API 33

This document maps the original `MASTER_ENGINEERING_PROMPT.txt` to observable source, test and device evidence. A source implementation is not automatically a device-verified feature. A successful Debug CI run is not a release sign-off.

## Overall gates

| Gate | Status | Evidence / remaining proof |
|---|---|---|
| Existing source builds | 0.4.7 CI verified | VersionCode 11 / 0.4.7 exact source commit passed run #208; Android build, 83 tests, migrations, CA tests, APK signature and artifact upload passed |

| Unit tests | 83 passed on run #208 | 0 failures, 0 errors, 0 skipped; includes six CA manager/crypto tests plus WebSocket parser and Proxy integration coverage |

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
| TLS | ClientHello metadata is parsed from CONNECT bytes; 0.4.7 adds X.509 local CA generation, AES-GCM private-key storage via Android Keystore, public .cer export and DNS/IP SAN leaf issuance. No TLS MITM, content decryption or server-certificate capture yet |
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
- Supported HTTPS MITM/decryption, server-certificate extraction, HTTP/2 frame/HPACK parsing and WSS decoding. Local CA management and test leaf issuance are implemented in 0.4.7; Android Keystore and user-CA installation need physical-device validation.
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


## 0.4.7 Local CA Manager — CI verified, device validation pending

| Requirement | Current source implementation | Evidence / remaining proof |
|---|---|---|
| Root CA generation | RSA-2048 self-signed X.509 root, CA constraints, keyCertSign/cRLSign, SKI/AKI, bounded validity | Root self-signature, constraints and SHA-256 fingerprint tests passed in run #208 |
| Private key protection | PKCS#8 private key encrypted with AES-256-GCM; AES key stored in Android Keystore; encrypted material under noBackupFilesDir | JVM crypto roundtrip/tamper test passed; actual Android Keystore generation and restart persistence still need S21 FE test |
| Public certificate export | Exports DER .cer only; displays fingerprint, serial and validity | Source compiles and CI passes; actual document-picker export/install on S21 FE pending |
| Server leaf identities | Issues test server certificates for DNS or IP SAN with serverAuth EKU, signed by local root | DNS SAN and IP SAN chain-verification tests passed in run #208 |
| Regeneration | Explicit confirmation; deletes old private material and creates new root | Source implemented; physical UI/CA reinstall test pending |
| Android trust | UI guides manual installation via Settings; explains user-CA opt-out and pinning | Device test pending; installation does not imply every app trusts user CAs |
| HTTPS interception | Not implemented in 0.4.7 | TLS MITM, CONNECT termination, HTTP/2 handling, server certificate presentation and WSS parsing remain separate work |

### 0.4.7 scope exclusions

- CA Manager alone does not decrypt HTTPS or WSS; CONNECT remains an opaque TLS tunnel.
- The root private key is never exported. The .cer export contains the public certificate only.
- Actual Android Keystore behavior, S21 FE user-CA installation, target-app trust and persistence across reboot are not yet physically verified.
- The hosted CI artifact is a Debug APK signed with an ephemeral key, not a stable release-signed build.

## 0.4.7 exact-commit CI evidence

- Commit: ce2b2e0ff7ce9e9be481dfad88f7f988ad73e5b3.
- Run: [#208 — Build Debug APK](https://github.com/KHAYALI-MOD/kni/actions/runs/47230861255), completed successfully.
- Tests: 83 executed, 0 failures, 0 errors, 0 skipped.
- Native PCAP writer, localization parity, Room v4→v5 and v5→v6 migration checks, certificate generation/leaf SAN, AES-GCM tamper rejection, signature verification and artifact uploads passed.
- APK: versionCode 11 / 0.4.7-local-ca-manager, 8,242,175 bytes; APK v2 signature verified.
- APK SHA-256: e63fa33fa642e729d9e184eeb10d0e15a95f2a8c0bcb935d919f4dbd54b495af.
- Hosted Debug signer certificate SHA-256: c7ac4215953327d7cd962121caaca273582ff7ea9457324152b7cffcc0735500 (ephemeral).
- Artifacts: APK 15785463701, JUnit report 15786491929.
- This does not prove S21 FE Android Keystore operations, CA import into Android trust store, trust by selected apps, TLS interception, VPNIFY egress or performance.



## 0.4.7 physical-device Requests evidence — 2026-12-04

- **Passed on target device:** The user copied the Requests screen after the HTTP/HTTPS curl baseline. It displayed HTTP `GET example.com:80` and HTTPS `CONNECT example.com:443` rows with status 200, connected IPv4/IPv6 values and recorded durations.
- **What this closes:** visible on-device capture and persistence of the tested explicit-proxy HTTP/1.x request and opaque HTTPS CONNECT rows.
- **What remains open:** per-row actions need individual validation; real outbound VPNIFY egress remains unproven; app-wide or transparent capture is not claimed; HTTP/2 remains opaque inside CONNECT; TLS MITM is not implemented.


## 0.4.9 Redacted HAR export — implementation added, CI/device checks pending

| Requirement | Source implementation | Verification status |
|---|---|---|
| HAR 1.2 selected-record export | Traffic Details exports one selected record through Android document picker as a HAR 1.2 JSON document | Exact-source CI run pending; Android 13 document-picker test pending |
| Credential redaction | Authorization, proxy authorization, cookies, API keys and common token/password/secret/session-like header names are redacted | Five focused unit tests added; run pending |
| Query redaction | Sensitive query values are redacted in both HAR URL and queryString | Unit test added; run pending |
| Body privacy | Request/response body previews are not included by default | Unit test added; run pending |
| CONNECT correctness | CONNECT is marked as an opaque CONNECT tunnel; no encrypted tunnel bytes are represented as decrypted HTTP body | Unit test added; run pending |
| Scope | One selected transaction per export. No bulk/session HAR export or body opt-in in this milestone | Explicit limitation |

## 0.4.9 Redacted HAR export — CI verified, device validation pending

| Requirement | Implementation | Evidence / remaining proof |
|---|---|---|
| HAR 1.2 export | One selected stored traffic record exported through Android document picker | Run #232 passed; five exporter tests passed; Android 13 document-picker test pending |
| Privacy redaction | Removes URL userinfo and redacts sensitive auth/cookie/API-key headers and selected sensitive query values; unparseable URLs are not emitted raw | Unit tests verify credentials and query tokens do not appear |
| Body handling | Request and response previews are omitted by default | Unit test verifies preview text is absent |
| CONNECT semantics | Emits opaque CONNECT metadata and `tlsDecrypted=false`; does not represent encrypted tunnel bytes as an HTTP response body | Unit test verifies CONNECT representation |
| Export scope | Single-record HAR only; no bulk/session archive or body opt-in | Explicit limitation |

### 0.4.9 HAR redaction hardening — exact CI run #235

| Requirement | Implementation / test | Status |
|---|---|---|
| Compound API-key header names | Redacts `X-Goog-Api-Key` and names containing `api-key`; unit test supplies a real sample header/value | CI passed |
| Signed URL/query values | Redacts query names including `signature`, `access_key`, `private_key`, token and session markers | CI passed |
| URL embedded credentials | Removes URL userinfo; test verifies `user:pass@` is not emitted | CI passed |
| Existing HAR structure/privacy | 1.2 format, default body omission, opaque CONNECT representation and escaping | Five HAR tests passed |
| Exact APK build | Run #235, commit `657d1416b408aef42a9d2c110d4d44984934065f`, 89 tests passed | CI verified |
| Android document-picker export/open | Select destination and open resulting `.har` on Android 13 | Device proof pending |

