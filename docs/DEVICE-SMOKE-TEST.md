# KNI — Device Smoke Test and Upgrade

Target: Samsung Galaxy S21 FE / Android 13 / API 33.

## A. Preserve the Phase 1A database before changing APK signature

The Phase 1A and Phase 4A CI APKs are not guaranteed to share a signing certificate. Hosted CI debug certificates are ephemeral. Android rejects an in-place update when the signing certificates differ.

Do not uninstall the installed Phase 1A app until its local database ZIP backup has been created and checked.

1. Keep VPNIFY connected; this procedure does not change its settings.
2. Stop KNI if it is running.
3. In Termux, run termux-setup-storage once if shared Downloads access is not configured.
4. Download tools/backup-phase1a-db.sh from the KNI repository and save it under Downloads.
5. Run:

~~~bash
bash ~/storage/downloads/backup-phase1a-db.sh
~~~

The script uses Shizuku rish and Android run-as to copy the debuggable Phase 1A app's databases/kni.db and optional WAL/SHM files, validates the SQLite header and creates a ZIP in Downloads. It does not require Root. It has not yet been executed on the phone.

Check that the ZIP exists, is non-zero in size and stays outside the app before uninstalling anything. Keep a second copy.

If rish fails or times out, do not disable VPNIFY to work around it. Use another already-authorized Shizuku terminal or paired ADB shell.

## B. Create a persistent local signing key

Create the private keystore once in Termux:

~~~bash
mkdir -p "$HOME/KNI-signing"
keytool -genkeypair -v   -keystore "$HOME/KNI-signing/kni-upload.p12"   -storetype PKCS12   -alias kni   -keyalg RSA -keysize 3072 -validity 10000
~~~

Keep the keystore and password private and safely backed up. Do not send them in chat or commit them to Git.

Download the Phase 4A Debug APK from the Build Debug APK artifact or the APK link supplied with this report. Download tools/sign-apk-with-keystore.sh from the same branch. Run:

~~~bash
bash tools/sign-apk-with-keystore.sh   ~/storage/downloads/KNI-Phase3-debug.apk   ~/storage/downloads/KNI-Phase3-signed.apk   "$HOME/KNI-signing/kni-upload.p12"   kni
~~~

The helper prompts for the keystore password, verifies the APK signature and prints the SHA-256. It requires Termux apksigner.

## C. One-time migration from Phase 1A to Phase 4A

Only after verifying the database ZIP and re-signed APK:

1. Uninstall the existing Phase 1A APK once.
2. Install KNI-Phase3-signed.apk.
3. Open KNI.
4. Press IMPORT BACKUP and select the Phase 1A ZIP.
5. Confirm that old traffic rows and Host Override mappings appear.
6. Room should run the explicit v1→v2→v3→v4 migrations.
7. Open a traffic record, mark it Favorite, add a Remark, restart the app, and verify both values persist. Toggle favorites-only and verify the list is filtered.
8. Use COPY to copy URL, Hostname, Connected IP, request/response headers, body previews and metadata; paste each into a local text field to verify the clipboard content.
9. Use DELETE on a test record and verify only its local history row disappears. Confirm an unrelated active connection is unaffected.

For every future update, re-sign the CI APK with this same keystore before installing it. Do not use a different key.

## D. Re-run the known Proxy baseline

~~~bash
curl -v --max-time 25   -x http://127.0.0.1:8080   http://example.com/

curl -v --max-time 25   -x http://127.0.0.1:8080   https://example.com/
~~~

Expected:
- HTTP returns 200 and a response body; chunked response framing is forwarded.
- HTTPS CONNECT returns 200 Connection Established.
- curl completes TLS validation and can negotiate h2 inside the opaque tunnel.
- KNI does not decrypt TLS or parse HTTP/2 frames in Phase 4A.

The user's earlier Phase 1A phone test already passed these two baseline requests.

## E. Verify Host Override precedence and backup failover

1. In KNI, add an exact rule for example.com.
2. Set Preferred IP to 127.0.0.2.
3. Obtain a current reachable IPv4 address for the test hostname:

~~~bash
dig +short A example.com | head -n 1
~~~

4. Set that reachable address as the Backup IP, port 443, and enable failover.
5. Run:

~~~bash
curl -v --max-time 30   -x http://127.0.0.1:8080   https://example.com/
~~~

Expected in Traffic Details:
- Original Hostname: example.com.
- Resolution Source: MANUAL_EXACT.
- Connected IP: the reachable backup, not 127.0.0.2.
- TLS certificate verification still succeeds for example.com.

This verifies selected IP and hostname identity/SNI. Restore a reachable preferred IP after the test.

Also test a wildcard such as *.example.com; it must match subdomains but not the apex example.com. Check expiry and disable/failover settings.

## F. Verify DNS Configuration Center

Do not change Android Private DNS, Wi-Fi DNS or VPNIFY configuration.

1. Open DNS Configuration Center from the KNI main screen.
2. Confirm System DNS is enabled as the initial primary.
3. Add a temporary UDP profile using a resolver IP and port 53, then test the profile.
4. Add a temporary TCP profile using a resolver IP and port 53, then test it.
5. Add a DoT profile:
   - Server hostname: 5sxvnrkmg5.cloudflare-gateway.com
   - Port: 853
   - TLS hostname: 5sxvnrkmg5.cloudflare-gateway.com
   - Strict mode: off only if using Android System DNS for bootstrap; otherwise supply numeric bootstrap IPs.
6. Test the DoT profile before selecting it as primary.
7. Query example.com using A, then AAAA.
8. Confirm profile name, transport, response code, answer, TTL and elapsed time in the result/history.
9. Query the same name again and confirm a cache hit when the answer is cacheable.
10. Use FLUSH CACHE and confirm the next query is not a cache hit.
11. Keep the built-in Cloudflare Gateway DoT profile disabled until you are ready to test it.
12. Do not activate the seeded DoH Gateway candidate yet. The master prompt's DoH URL is truncated after https://5sxvnrkmg5.cl…; obtain the exact DoH URL from the Cloudflare Gateway configuration first.

DNS Profiles apply to KNI-controlled Proxy outbound resolution. They do not configure DNS for every Android application.

## G. Verify VPNIFY egress

Keep VPNIFY connected throughout. Check that com.khayali.kni is included by VPNIFY app-routing and not excluded.

Compare a direct request with a request routed through KNI:

~~~bash
curl -4 https://api.ipify.org
curl -4 -x http://127.0.0.1:8080 https://api.ipify.org
~~~

Compare the observed egress addresses with the intended VPNIFY route. Do not use ip route get alone as proof. Do not alter VPNIFY, Private DNS, Wi-Fi DNS or global proxy settings for this test.

## H. Stop and preserve

Press STOP in KNI and confirm the listener on 127.0.0.1:8080 is closed. Keep the database backup ZIP and persistent signing keystore safe.

## I. Phase 4A VPN Capture — separate, opt-in validation

Run this only with the Phase 4A APK after its native CI build has passed, and only when you are ready for KNI to take the Android VPN slot and send captured traffic through the non-VPN physical network.

1. Keep the Phase 1A/3 database backup and persistent signing key safe.
2. Do not start this mode while relying on VPNIFY for protected egress. Android normally replaces the active VPN when KNI establishes its TUN. KNI protects and binds its own upstream sockets to the non-VPN physical network to avoid a TUN loop; captured traffic therefore exits directly over that underlay, not through VPNIFY. The KNI screen requires an explicit acknowledgement of this behavior. KNI does not change VPNIFY settings, and Android may not automatically reconnect it after KNI stops. Use Proxy Mode for the test that must traverse VPNIFY.
3. Open **VPN CAPTURE MODE**. First choose one non-critical test application rather than all apps.
4. Press **START VPN CAPTURE**, review the warning, and approve Android's VPN consent dialog.
5. Confirm the foreground notification and KNI status say RUNNING.
6. Generate one TCP request and one UDP request from the selected app. Confirm the KNI traffic list shows records marked `VPN/TCP` and `VPN/UDP`, with byte counts and connected IP values where available.
7. Confirm that stopping KNI VPN Capture closes the TUN and relay. Reconnect the previous VPN manually if Android does not restore it.

Phase 4A stores L4 flow records and bounded byte previews. It does not export raw packet PCAP, identify a UID for every flow, decrypt TLS or parse HTTP/2/QUIC/WebSocket payloads. A successful unit test is not a substitute for this device test.


## Traffic search and retention — 0.4.2

1. Search for a known Hostname, URL fragment, connected IP, HTTP method and protocol. Confirm results are drawn from the database, not just currently visible rows.
2. Enable favorites-only, search for a known favorite and a known non-favorite; only the favorite should remain.
3. Favorite several older records, then generate more than the normal retention window of new traffic records.
4. Confirm the Favorite records remain available while older non-favorite history is trimmed.
5. Clear the search field and turn off favorites-only; confirm the normal recent history appears.


## HTTP Compose and Repeat — 0.4.3

1. Keep VPNIFY connected and verify it remains active before starting KNI Proxy Mode.
2. Open COMPOSE HTTP REQUEST and send a GET to a controlled HTTP test endpoint. Confirm the new Traffic row has the expected status, connected IP and resolution source.
3. Send a POST with a text body and a custom header. Confirm the receiving endpoint observes the exact method, path, Host, header, Content-Length and UTF-8 body.
4. Add an active Host Override for the test hostname, targeting a controlled reachable test IP. Repeat the request and confirm the saved Traffic row reports the selected IP and manual mapping source while the HTTP Host remains the original hostname.
5. Send a request to a controlled HTTPS endpoint with a valid certificate. Confirm TLS validation succeeds for the hostname despite the numeric override IP; do not enable or expect MITM.
6. Use REPEAT on an untruncated text request. Confirm it creates a new traffic record and reaches the endpoint again.
7. Use REPEAT+ and edit a header/body before sending. Confirm the edited values reach the endpoint.
8. Confirm CONNECT, WebSocket Upgrade, chunked-body and binary request rows do not offer automatic Repeat actions.
9. Compare the egress address for KNI Compose requests with VPNIFY's expected egress. Do not modify VPNIFY, Private DNS, Wi-Fi DNS or global proxy settings.

## Confirmed on-device Proxy baseline — 0.4.7 (2026-12-04)

The user installed and launched the 0.4.7 Debug APK on the target Android 13 phone. On 2026-12-04, Termux `curl` tests through the running KNI HTTP proxy at `127.0.0.1:8080` produced:

- `http://example.com/`: HTTP/1.1 `200 OK`; chunked transfer encoding was received and the HTML response body arrived.
- `https://example.com/`: KNI returned `200 Connection Established`; curl completed TLS 1.3; OpenSSL certificate verification result was `0`; ALPN selected `h2`; the HTTP/2 request returned `200` with the response body.
- Interpretation: on-device explicit HTTP proxy forwarding, chunked HTTP response streaming, HTTPS CONNECT and opaque TLS tunneling are confirmed for these curl requests.
- Boundary: HTTP/2 was negotiated by curl inside the encrypted tunnel; this does not demonstrate KNI HTTP/2 parsing or TLS decryption.
- Still pending from this test sequence: visual confirmation that both requests appear as persisted rows in KNI Requests, and a controlled egress comparison proving that KNI's outbound sockets follow the intended VPNIFY route.


## 0.4.7 on-device Requests persistence — user-confirmed (2026-12-04)

After the HTTP and HTTPS curl tests, the user copied the KNI Requests screen text. It contained saved entries for:

- `CONNECT example.com:443` with connected IPv4 `104.20.23.154`, status `200`, duration `1857 ms`.
- `CONNECT example.com:443` with connected IPv6 `2606:4700:10::ac42:93f3`, status `200`, duration `7543 ms`.
- A further `CONNECT example.com:443` entry for the IPv6 address with status `200`, duration `7543 ms`.
- `GET example.com:80` with connected IPv4 `104.20.23.154`, status `200`, duration `1629 ms`.
- A `GET example.com:80` entry with an IPv6 connected-address value as copied by the user, status `200`, duration `2707 ms`.

Interpretation: the current 0.4.7 build has stored visible HTTP GET and HTTPS CONNECT traffic rows on the target phone, with status, connected-address and duration fields. The copied screen also exposes per-row Favorite, Remark, Delete and Copy actions; GET rows expose Repeat and Repeat+. The presence of these controls does not alone verify each action's behavior.

This device test does not verify VPNIFY egress, traffic from apps that bypass the explicit proxy, TLS decryption, HTTP/2 parsing, or global HTTP proxy integration.
