# Khayali Network Inspector (KNI)

**Application ID:** `com.khayali.kni`  
**Current implementation branch:** `feature/kni-phase4-vpn-capture`  
**Current build target:** `0.4.7-local-ca-manager` (versionCode 11; GitHub Actions run #208 passed 83 tests and verified the APK signature; CA installation and TLS interception still require physical-device validation and separate implementation)  
**Minimum Android:** API 26; validated build target: Android SDK 34  
**Primary device target:** Samsung Galaxy S21 FE / Android 13 / API 33

KNI is a real Android networking application, not a mock UI. Features are considered implemented only when the code path exists and the available tests demonstrate the behavior. A successful CI build does not by itself prove behavior on a physical device or prove VPNIFY routing.

## Current status

- Phase 1A Proxy Engine: implemented and built.
- Phase 1A HTTP/HTTPS phone smoke test: user-confirmed on Android 13.
- Phase 2 Host Override Engine: implemented and built.
- Phase 2 database ZIP backup/restore and Room v1→v2 migration: implemented.
- Phase 3 DNS Engine: implemented and built; 48 JUnit tests passed.
- Room v1→v2→v3→v4→v5→v6 migrations and database restore path: implemented in source; v4→v5 adds nullable TLS ClientHello metadata and v5→v6 adds nullable WebSocket capture JSON without deleting older traffic rows; real import of the user's Phase 1A database still requires a physical-device migration test.
- VPNIFY egress path: Network Diagnostics now tests the public exit IP through both KNI HTTP and SOCKS5 listeners using a manual ipwho.is request; actual VPNIFY U.S. egress still requires a physical-device run while VPNIFY routes KNI.
- Phase 4A VPN Capture TUN-to-SOCKS5 bridge and Phase 4B native raw-IP PCAP writer/export are implemented. Version 0.4.7 passed exact-commit CI run #208 with 83/83 tests, Room migration checks, CA certificate tests, APK signature verification and artifact upload. Physical-device VPN Capture, CA installation and VPNIFY egress verification remain pending.
- Database traffic search, Favorite-preserving retention, Favorite/Remark, Copy/Delete, HTTP/1.1 Compose and supported Repeat/Repeat+ are implemented. Raw IPv4/IPv6 PCAP capture is wired at the native TUN boundary with bounded file export. TLS ClientHello metadata and bounded cleartext ws:// frames/messages are stored in Room v6. Version 0.4.7 adds local CA creation, AES-GCM private-key storage via Android Keystore and public .cer export. TLS MITM/decryption, server-certificate capture, HTTP/2, WSS decoding, DoQ/QUIC, per-flow UID attribution and advanced rule actions remain incomplete.

## Phase 1A — Proxy Mode

The local proxy binds only to `127.0.0.1:8080`.

Implemented:
- HTTP/1.0 and HTTP/1.1 request forwarding.
- Content-Length and chunked body streaming.
- HTTPS CONNECT as an opaque TCP byte tunnel; the ClientHello metadata is extracted where visible, but TLS content is not intercepted or decrypted.
- Cleartext `ws://` HTTP Upgrade is parsed for RFC 6455 frames/messages after a confirmed 101; WSS inside CONNECT remains encrypted and is not decoded.
- Room v6 stores traffic, Host Override/DNS configuration, TLS ClientHello metadata and bounded WebSocket frame/message JSON.
- Foreground proxy service and native Android UI.
- HTTP `Expect: 100-continue` handling that waits for upstream permission and forwards early final responses without uploading the request body.
- Strict HTTP CRLF and Transfer-Encoding validation.

The user's Android 13 phone test confirmed:
- HTTP request through KNI returned `HTTP/1.1 200 OK` and a chunked HTML response.
- HTTPS CONNECT returned `200 Connection Established`.
- curl completed TLS 1.3 and verified the example.com certificate.
- ALPN negotiated `h2` inside the encrypted tunnel. This is the client's HTTP/2 session; KNI passed the encrypted bytes and did not parse HTTP/2.

Proxy Mode only receives traffic explicitly configured to use KNI or applications that honor a relevant proxy configuration. It is not device-wide capture. KNI does not change VPNIFY, Android Private DNS, Wi-Fi DNS, or Android's global proxy configuration.

## Local CA Manager — 0.4.7

Version 0.4.7 adds a local X.509 root CA manager.

- Generates an RSA-2048 self-signed root certificate with CA constraints and certificate-signing usage.
- Stores the root PKCS#8 private key only as AES-256-GCM ciphertext in app-private noBackupFilesDir; the AES key is held by Android Keystore.
- Exports only the public certificate as a .cer file and displays its SHA-256 fingerprint and validity.
- Issues test server certificates with DNS or IP Subject Alternative Names; the root private key is never exported.
- Regeneration is explicit and changes the root fingerprint, so devices trusting the previous root must install the replacement.

**Important boundary:** CA management is not TLS interception. Version 0.4.7 does not terminate HTTPS CONNECT, decrypt HTTPS, collect server certificates or decode WSS. CA installation is manual through Android security settings; installing a user CA does not make every Android app trust it. Apps can opt out of user-added CAs or use certificate pinning/custom trust managers/native TLS.
## Phase 2 — Host Override Engine

Resolution order in the implemented Proxy outbound path:

1. Exact global Host Override, with exact-port rule preferred over all-ports rule.
2. Matching global wildcard Host Override, with the most specific suffix preferred.
3. Android/JVM system DNS.

A matching rule supplies a preferred numeric IPv4/IPv6 address and an ordered backup list. If failover is enabled, the existing outbound connection manager tries each numeric address within its connection deadline. If failover is disabled, only the preferred IP is attempted.

Implemented rule controls:
- Exact hostname and leading-label wildcard (for example, `*.example.com`).
- Optional TCP port.
- Preferred IP plus ordered backup IPs.
- Failover on/off.
- Enable/disable.
- Favorite.
- Remark.
- Optional expiry.
- Multiple rules and listing/editing in the UI.
- Suggest a Host Override from a captured unresolved-host failure.
- Room v1→v2 non-destructive migration.

The original hostname remains the request identity. The socket connects to the selected numeric IP while HTTP Host, CONNECT authority and the client's TLS SNI/certificate hostname remain the original hostname. The Phase 2 integration tests demonstrate real loopback TCP failover and exact/wildcard resolution decisions. Full TLS SNI and public endpoint behavior should still be checked on the phone using the smoke test below.

**Not implemented yet:** per-app Host Override (the explicit proxy path has no reliable source-app identity), automatic IP discovery, and individual CSV/JSON import/export for mappings. The complete Room database can be exported/imported as a ZIP.


## Phase 3 — DNS Engine

The DNS Engine is wired into the real Proxy outbound path, not just a standalone lookup screen.

Actual path:

ProxyServer → DefaultOutboundConnectionManager → ResolutionPipeline → numeric IP or Host Override → DnsResolverEngine → selected DNS profile → numeric IP candidate → outbound socket.

Supported DNS transports:
- Android System DNS.
- DNS over UDP.
- DNS over TCP.
- DNS over TLS (DoT).
- DNS over HTTPS using RFC 8484 and application/dns-message POST.

Profile controls include primary/backup order, enable/disable, timeout, retry, failover, strict mode, TLS hostname/SNI, numeric bootstrap IPs and DNSSEC DO request. Query history, response metadata, TTL cache, cache expiry and flush are included.

The KHAYALI CLOUDFARE GATEWAY DoT profile is seeded disabled and uses 5sxvnrkmg5.cloudflare-gateway.com on port 853. The master prompt's DoH URL is truncated after https://5sxvnrkmg5.cl…; code seeds a derived /dns-query candidate, marks it unverified and leaves it disabled. Do not treat it as the confirmed Gateway URL.

DoQ and DNSCrypt are not implemented and are not exposed as active choices. DNSSEC DO/AD metadata is available, but cryptographic DNSSEC chain validation is not implemented. DNS Profiles apply only to KNI-controlled lookups, including Proxy outbound requests. They do not change Android Private DNS, Wi-Fi DNS, VPNIFY DNS or every application's private DNS behavior.

## Database backup and restore

The Phase 3 UI exposes **EXPORT BACKUP** and **IMPORT BACKUP**.

- Export checkpoints the SQLite WAL, closes Room, and packages `kni.db` plus a remaining WAL file.
- Import validates the archive entries and SQLite database header.
- Import accepts Phase 1A Room v1, Phase 2 Room v2 and Phase 3 Room v3 databases; the current schema migrates through Room v6.
- Opening a v1 database runs explicit Room v1→v2→v3→v4→v5→v6 migrations.
- Before replacement, the existing local database files are copied to a rollback directory. If opening or migrating the imported database fails, the previous files are restored.
- The app requires the proxy to be stopped before starting export/import.

The app-side backup/restore code passed the Android build and all current unit tests, but a real v1 database import has not yet been exercised on the physical phone. For the first transition from Phase 1A, also use the included phone-side backup script at `tools/backup-phase1a-db.sh` before uninstalling the old build.

## Critical installation/signing note

The Phase 1A APK previously delivered and the current Phase 4A Debug APK have different/ephemeral signing certificates:

The delivered Phase 1A APK and hosted CI Debug APKs may have different signing certificates. Hosted Debug certificates are ephemeral and can change between runs. Android rejects an in-place update when signatures differ. Do not uninstall Phase 1A until the database backup ZIP has been created and checked.

The CI runner's default debug signing key is not a stable release key. For the phone-only transition, create a persistent private keystore locally, re-sign the current 0.4.7 Debug APK with it, perform the one-time backup/uninstall/install/import sequence, and keep the keystore private. Re-sign future CI APKs with the same keystore before installing them as updates. Do not commit or upload the private keystore or its password to this public repository.

The signing helper is `tools/sign-apk-with-keystore.sh`.

## CI build and verification

Historical Phase 3 build details are retained below. Current CI runs are listed in the [Build Debug APK workflow](https://github.com/KHAYALI-MOD/kni/actions/workflows/build-debug.yml).
[Build Debug APK — GitHub Actions](https://github.com/KHAYALI-MOD/kni/actions/workflows/build-debug.yml)

- JDK 17
- Gradle 8.5
- Android SDK platform 34 / Build Tools 34.0.0
- Android Gradle Plugin 8.2.2
- Application ID: `com.khayali.kni`
- VersionCode: `3`
- Version: `0.3.0-phase3-dns-engine`
- JUnit: 48 tests, 0 failures, 0 errors, 0 skipped.

Each hosted CI Debug APK is signed with the runner's ephemeral debug certificate, so its APK SHA-256 and certificate fingerprint can change between workflow runs. Use the SHA-256 shown in the exact workflow run for the downloaded artifact, then re-sign with the persistent local key described above.

See `docs/VERIFICATION.md` and `docs/DEVICE-SMOKE-TEST.md` for the exact evidence and remaining device checks.

## Phase 4A — Optional VPN Capture / L4 flow bridge

**Status: The current 0.4.3 source (versionCode 7) passed GitHub Actions run #48: 62 tests, 0 failures, 0 errors, 0 skipped; APK v2 signature verification and artifact upload also passed. Physical-device validation and stable release signing remain pending.**

Planned execution path:

`Android VpnService TUN → HevSocks5Tunnel 2.20.0 → local SOCKS5 TCP/UDP relay → KNI ResolutionPipeline → protected and underlay-bound outbound sockets`.

The Phase 4A implementation adds:

- Separate, user-started `VpnCaptureService` with Android's VPN consent flow and foreground notification.
- IPv4 and IPv6 default TUN routes.
- HevSocks5Tunnel userspace TUN-to-SOCKS5 engine, pinned to upstream tag `2.20.0`.
- SOCKS5 CONNECT and UDP ASSOCIATE relay.
- KNI DNS and Host Override path for SOCKS destinations when the destination hostname is available.
- Explicit binding of KNI-owned DNS and upstream sockets to a non-VPN underlay to avoid DNS recursion and TUN loops.
- Selected-app capture or all-app capture excluding KNI itself.
- TCP/UDP flow metadata, byte counters, bounded raw payload previews and Room traffic records.

**Boundaries:** VPN Capture records TCP/UDP L4 flows through HEV and also exports bounded raw IPv4/IPv6 PCAP at the native TUN boundary. It still lacks reliable originating UID attribution, TLS decryption, HTTP/2 parsing and QUIC/WSS decoding. Cleartext ws:// frame parsing belongs to the separate explicit Proxy Mode path.

Starting this mode establishes a new Android VPN and normally replaces the currently active VPN, including VPNIFY. The VPN Capture relay protects and binds its own upstream sockets to a non-VPN physical network to prevent a TUN loop; therefore captured traffic exits through that physical network and does **not** pass through VPNIFY during this mode. The start screen requires explicit acknowledgement of this direct-underlay behavior. KNI does not edit VPNIFY settings or promise simultaneous operation. Stopping KNI does not guarantee Android will reconnect the previous VPN.

Proxy Mode remains a separate explicit-proxy path and is the mode intended for continued operation with VPNIFY: its default outbound sockets are not protected or forced onto a physical underlay, so Android's normal VPNIFY routing can apply when KNI is included by VPNIFY's app-routing rules.

## Remaining roadmap

1. Phase 4B — raw packet PCAP export, packet-level DNS capture, app/flow attribution, session management and additional TUN diagnostics beyond Phase 4A.
3. Phase 5 — TLS metadata, supported MITM cases and HTTP/2 parsing. TLS interception is not implied by CONNECT tunneling.
4. Phase 6 — WebSocket frame/message parser.
5. Phase 7 — Rewrite, Block/Allow, white/black lists, Replay and the full rules engine. Compose and supported Repeat/Repeat+ are implemented in 0.4.3.
6. Phase 8 — QUIC/HTTP/3, DoQ and protocol dissector plugins.
7. Phase 9 — Network Diagnostics, performance/resource measurements and release signing.

## Security and privacy

- No KNI CA private key is created by the current phases.
- HevSocks5Tunnel 2.20.0 and its pinned submodule notices are bundled and documented in `THIRD_PARTY_NOTICES.md`.
- Traffic and database records are local by default.
- No secrets, signing keys, tokens or keystores belong in Git.
- Listener binds to loopback, not `0.0.0.0`.
- Do not infer all-device capture from an explicit-proxy test.


## Source of truth and continuation

- Original specification: [MASTER_ENGINEERING_PROMPT.txt](MASTER_ENGINEERING_PROMPT.txt).
- Project state and handoff notes: [docs/PROJECT-CONTINUITY.md](docs/PROJECT-CONTINUITY.md).
- Requirement-by-requirement status: [docs/MASTER-ACCEPTANCE-MATRIX.md](docs/MASTER-ACCEPTANCE-MATRIX.md).

- Traffic DAO search and retention SQL are exercised against SQLite in CI by `tools/test-traffic-dao-sql.py`.


## HTTP Compose / Repeat — 0.4.3 source change

- Compose sends a new HTTP/1.1 request through KNI's DefaultOutboundConnectionManager; exact/wildcard Host Overrides and active KNI DNS profiles are applied before the socket is opened.
- HTTPS connects to the resolved numeric IP, then uses the original hostname for SNI and HTTPS certificate hostname verification. This is ordinary client TLS, not MITM.
- Repeat and Repeat+ are exposed only for stored HTTP/1.0 or HTTP/1.1 requests with supported text-like bodies. CONNECT, WebSocket upgrades, chunked request bodies and known binary content types are excluded.
- Repeat+ seeds the composer from the stored request preview. If the preview was truncated, the screen warns that only the visible preview will be sent.
- The request engine currently supports HTTP/1.1 only, UTF-8 body text up to 1 MiB, and response preview capture up to the existing 10 KiB bound. Redirect following, multipart/binary compose, HTTP/2 and WebSocket frames are not implemented by this step.
- CI run #48 passed the local HTTP loopback integration tests (including request bytes, Host, response parsing, traffic storage and failure recording). Actual S21 FE routing, DNS and HTTPS certificate tests remain device checks.


## Latest verified artifact — 0.4.3

- Source commit: `b0318b386c12323f1bea0572067bec63ce5d6a09` on `feature/kni-phase4-vpn-capture`.
- GitHub Actions: [Run #48](https://github.com/KHAYALI-MOD/kni/actions/runs/47000558956), all build, unit-test, JUnit gate, SQLite SQL contract, APK signature and upload steps succeeded.
- JUnit: **62 tests, 0 failures, 0 errors, 0 skipped**.
- APK: `com.khayali.kni`, versionCode `7`, versionName `0.4.3-http-compose-repeat`, 4,351,818 bytes.
- APK SHA-256: `aadbafa95f1daad41cc87a3007578989f112dbecb22f5a0fedee4e4aa6ada9b6`.
- CI APK signer certificate SHA-256: `fd14c19d14c90cf4faa96ea2377ee7626c45243fc7eb66ee8a1c4e049671ad1d` (ephemeral hosted Debug key; not a stable release identity).
- Downloaded artifact ZIP SHA-256: `ce12786bc1a872422269888921fc9a6cd970a9fa1f9687677837b4cf172e91fe`.
- The APK is a CI-verified **Debug** package, not a final release-signed build. Re-sign it locally with the user's persistent private keystore before treating it as a stable update. Do not uninstall an existing KNI build before verifying a database backup and signature compatibility.


## On-device capture confirmation — 2026-12-04

On the target Android 13 phone, the user confirmed that the Requests screen contains stored `GET example.com:80` and `CONNECT example.com:443` entries with HTTP status 200, connected IPv4/IPv6 addresses and elapsed times after the Termux explicit-proxy tests. This confirms the tested records are visible in KNI. VPNIFY egress, TLS decryption and automatic capture of apps that bypass the proxy remain separate, unverified or unimplemented requirements.


## 0.4.8 Shizuku Global HTTP Proxy

The optional Shizuku System Proxy Routing page is included in the CI-verified 0.4.8 build. Exact merge-commit CI run #227 passed 84/84 JUnit tests, native PCAP, localization, Room/DAO checks, APK signature verification and artifact upload. This remains an Android global **HTTP proxy** integration for applications that honor the system proxy; it is not a transparent VPN and does not capture arbitrary direct sockets or UDP/QUIC. Actual Shizuku apply/restore and VPNIFY routing are pending target-device validation.


## 0.4.9 Redacted HAR export

Traffic Details is being extended with one-record HAR 1.2 export. The export redacts common credential headers and sensitive query values and omits request/response body previews by default. CONNECT is clearly marked as an opaque tunnel. The exact-source CI build and Android 13 document-picker test are still pending; bulk session export is not included.

## 0.4.9 Redacted HAR export — CI verified

Version 0.4.9 adds single-record HAR 1.2 export from Traffic Details with credential/query redaction, body-preview omission by default, and explicit opaque CONNECT metadata. Exact-commit GitHub Actions run #232 passed **89/89 tests** and all build, SQLite, native PCAP, APK signature and artifact-upload gates. Android 13 document-picker validation remains outstanding. The APK is a hosted Debug build with an ephemeral signer; use the persistent local keystore before upgrading an installed build.

## Latest 0.4.9 binary — HAR redaction hardening

The latest binary is from Actions run [#235](https://github.com/KHAYALI-MOD/kni/actions/runs/47407561504), source commit `657d1416b408aef42a9d2c110d4d44984934065f`. It passed 89/89 tests and all build, SQLite, native PCAP, APK v2 signature and artifact gates. HAR redaction includes compound API-key headers, signatures/access keys, query tokens and URL userinfo; request/response previews remain omitted by default. The APK is a hosted Debug build, not a stable release-signed update. Android 13 document-picker and Shizuku/device routing checks remain outstanding.
