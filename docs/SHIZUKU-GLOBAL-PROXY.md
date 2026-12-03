# Optional Shizuku System HTTP Proxy (KNI 0.4.8)

## Scope

KNI can optionally set Android's global HTTP proxy to `127.0.0.1:8080` through a Shizuku UserService. The UserService is allow-listed to five Settings.Global keys related to HTTP proxy state. Its AIDL methods use explicit transaction IDs 1–3 and preserve Shizuku's reserved destroy transaction 16777114. KNI does not execute caller-provided shell commands.

This is a **global HTTP proxy**, not a per-app VPN. Applications that honor Android's global HTTP proxy may send HTTP and HTTPS CONNECT requests to KNI. Apps that ignore the global proxy, use native sockets, or send raw UDP/QUIC are not transparently redirected. SOCKS5 TCP and UDP ASSOCIATE are explicit per-client features on `127.0.0.1:1080`.

## Apply and restore

1. Start Shizuku and grant KNI the Shizuku permission.
2. Start KNI Proxy Mode. The HTTP listener must be active on `127.0.0.1:8080`.
3. Open Settings → System Proxy Routing.
4. Review hostname exclusions and confirm Apply. KNI snapshots the existing `http_proxy`, `global_http_proxy_host`, `global_http_proxy_port`, `global_http_proxy_exclusion_list`, and `global_proxy_pac_url` values before modification.
5. KNI reads the values back. If apply fails, it attempts to restore the snapshot.
6. Restore Previous Proxy restores and verifies the saved values. If an external app changed proxy settings after KNI applied them, KNI asks before overwriting that newer value.
7. The Requests screen's Stop action routes through restore-before-stop whenever a snapshot exists. If Shizuku is unavailable, KNI does not stop the listener while the system proxy may still point to it.

## VPNIFY routing

KNI does not start, stop, reconfigure, or bypass VPNIFY. For KNI outbound proxy sockets to use VPNIFY's U.S. route, VPNIFY must include the KNI app in its routed-app selection. Confirm the public egress IP on-device while VPNIFY is active.

## Recovery boundary

The restore-before-stop flow covers the in-app Stop action. Android force-stop, process termination, or reboot can occur without this UI flow. If KNI stopped unexpectedly while a global-proxy snapshot exists, reopen KNI → Settings → System Proxy Routing and restore the saved settings before using other network applications. The screen reports a pending snapshot even if the KNI listener has stopped.

## Not claimed by this integration

- Transparent per-package capture or originating UID attribution.
- Arbitrary TCP/UDP/QUIC redirection.
- HTTP/2 dissection inside an opaque TLS CONNECT tunnel.
- HTTPS or WSS decryption.
- Simultaneous KNI VpnService and VPNIFY operation.
- Verified U.S. egress until measured on the target device.
