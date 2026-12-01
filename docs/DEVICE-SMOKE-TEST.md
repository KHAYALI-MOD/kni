# KNI Phase 1A — device smoke test

Run these tests after the Debug APK is built by GitHub Actions and installed on Android 13.

## 1. Start the listener

1. Open KNI.
2. Press **START PROXY**.
3. Confirm the status says `RUNNING · 127.0.0.1:8080`.
4. Do not change VPNIFY, Private DNS, Wi-Fi DNS, or Android System Proxy for these tests.

## 2. HTTP forwarding from Termux

```bash
curl -v --max-time 25 \
  -x http://127.0.0.1:8080 \
  http://example.com/
```

Expected: an HTTP response is returned, and a new row appears under Captured Traffic.

## 3. HTTPS CONNECT tunnel

```bash
curl -v --max-time 25 \
  -x http://127.0.0.1:8080 \
  https://example.com/
```

Expected: CONNECT succeeds and TLS validation remains the curl client's responsibility. KNI records the CONNECT hostname, connected IP, and byte counts after the tunnel closes. KNI does not display decrypted HTTPS content in Phase 1A.

## 4. Verify Host Override uses the mapped IP

First ask the current system resolver for an address:

```bash
HOST=example.com
IP=$(dig +short A "$HOST" | sed -n '1p')
printf 'Hostname: %s\nIP: %s\n' "$HOST" "$IP"
```

Add that hostname and IP in KNI's Hostname → IP Override form, with port `443`. Then run:

```bash
curl -v --max-time 25 \
  -x http://127.0.0.1:8080 \
  https://example.com/
```

Expected in KNI's Traffic Details:

- Hostname: `example.com`
- Connected IP: the IP entered in the mapping
- Resolution: `MANUAL_EXACT`

This is the acceptance check for the actual connection path. A mapping shown in the UI without `MANUAL_EXACT` and the expected Connected IP does not pass.

## 5. Check a failed mapping

Change the test mapping to a deliberately unreachable numeric address that you control for testing, or temporarily use an incorrect address. Retry the request. Expected: the proxy records a connection error; the mapped address remains visible as the selected resolution source. Restore the valid address afterward.

## 6. Stop

Press **STOP** in KNI. Confirm the status changes to `STOPPED` and a new local proxy connection is refused.

## 7. VPNIFY route verification

Do not use `ip route get` alone as proof of the app's path. Use a controlled endpoint that reports the source address it observed, request it through KNI, and compare it with the expected VPNIFY egress. Also verify in VPNIFY's app-routing settings that KNI is not excluded. This project does not alter VPNIFY settings.
