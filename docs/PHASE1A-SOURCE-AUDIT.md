# KNI Source Audit — Phase 1A findings superseded by Phase 2

Audit date: 2026-12-01  
Source archive SHA-256: `751a7af39a902d30581a4fbfbda8266101657c84c2ced8da421616d58a92bb02`

## Phase 1A implementation and verification

The Phase 1A source tree was imported into `feature/kni-phase1a`. Its code implemented a loopback HTTP proxy on `127.0.0.1:8080`, HTTP/1.x forwarding, CONNECT byte tunneling, WebSocket Upgrade pass-through, Room records and exact Host Overrides.

Protocol findings from the initial audit were subsequently addressed:
- Upstream `Expect: 100-continue` is preserved; request body forwarding waits for upstream 100 and an early final response does not cause body upload.
- Empty/malformed Transfer-Encoding elements and duplicate `chunked` are rejected.
- HTTP lines require CRLF and reject EOF-terminated partial lines.

Phase 1A CI ran 18 tests successfully. The user then confirmed on an Android 13 phone that HTTP returned 200 with a chunked body, and HTTPS CONNECT returned 200 while curl completed TLS 1.3, verified the certificate and negotiated ALPN h2 inside the opaque tunnel. KNI itself did not parse HTTP/2.

## Phase 2 Host Override additions

The Phase 2 branch `feature/kni-phase2-host-override` extends the v1 schema to Room v2:

- Adds ordered backup IPs, favorite, expiry and failover state.
- Retains the Phase 1A `ipAddress` column as the preferred IP.
- Uses a non-destructive Room `MIGRATION_1_2`.
- Exact match has priority over wildcard, then system DNS.
- Wildcard supports only a leading `*.` label and does not match the apex.
- Optional port, expiry, enable/disable, favorite, remark and editor UI.
- The existing outbound socket manager tries preferred then backup numeric IPs when failover is on.
- Unresolved-host traffic details can prefill the Host Override editor.

The 26-test Phase 2 CI run includes an actual loopback TCP fallback test from a refusing preferred IP to a listening backup IP. It does not by itself prove a public-host TLS/SNI scenario on the phone.

## Database transfer

Phase 2 adds an Android document-picker ZIP export/import path:
- Export checkpoints SQLite WAL and closes Room before copying database files.
- Import limits ZIP entries to the KNI DB files, validates the SQLite header and limits total uncompressed bytes to 100 MiB.
- Import replaces the local DB only after a rollback copy is made.
- Room v1 opens through the explicit v1→v2 migration.
- If database open/migration validation fails, old files are restored.

A phone-side helper `tools/backup-phase1a-db.sh` is provided for the first transition because Phase 1A did not have the export UI. Real import of the user's actual v1 DB remains a device acceptance test.

## Remaining Phase 2 limitations

- App-specific Host Override is not implemented; Proxy Mode does not reliably identify the source application.
- DNS Profiles (UDP/TCP/DoT/DoH/DoQ), custom DNS cache/history and Cloudflare Gateway profile are not yet implemented.
- VPNService/TUN Capture, TLS MITM, HTTP/2 parser, WebSocket frame parser, QUIC/HTTP/3 and advanced Rewrite/Block rules remain later phases.
- The Android 13 HTTP/CONNECT phone smoke test is proven for Phase 1A; Phase 2 migration and feature UI still require a physical-device test.
- VPNIFY upstream egress is not yet verified with a controlled external endpoint.

## CI and artifact

Phase 2 CI run:
[Build Debug APK — GitHub Actions](https://github.com/KHAYALI-MOD/kni/actions/runs/46728446251)

- Build: passed.
- Unit/integration tests: 26 / 26, 0 failures, 0 errors, 0 skipped.
- Application ID: `com.khayali.kni`.
- VersionCode: 2.
- VersionName: `0.2.0-phase2-host-override`.
- APK artifact is available from the linked GitHub Actions run; size and SHA-256 are specific to the individual run and should be taken from its artifact metadata.

## Upgrade signing caveat

The delivered Phase 1A APK and Phase 2 CI APK have different signing certificates. Hosted CI Debug certificates are ephemeral and may change per run. Android will not permit an in-place update. Back up the Phase 1A DB before one-time uninstall. Use a persistent local keystore for Phase 2 and future builds; never commit the private keystore or password.
