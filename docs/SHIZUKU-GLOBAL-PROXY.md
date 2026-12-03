# Optional Shizuku System HTTP Proxy (KNI 0.4.7)

## Scope

KNI can optionally set Android's global HTTP proxy to `127.0.0.1:8080` through a Shizuku UserService. The UserService is allow-listed to five Settings.Global keys related to HTTP proxy state. KNI does not run arbitrary shell text received from the UI.

This is a **global HTTP proxy**, not a per-app VPN. Android applications that honor the system proxy may send HTTP and HTTPS CONNECT requests to KNI. Applications that ignore the global proxy, use native sockets, or send raw UDP/QUIC traffic are not transparently redirected. SOCKS5 TCP and UDP ASSOCIATE remain explicit per-client features on `127.0.0.1:1080`.

## Apply and restore

1. Start Shizuku and grant the KNI Shizuku permission.
2. Start KNI Proxy Mode. The HTTP listener must be active on `127.0.0.1:8080`.
3. Open Settings → System Proxy Routing.
4. Review the exclusions and confirm Apply. KNI snapshots the previous values for `http_proxy`, `global_http_proxy_host`, `global_http_proxy_port`, `global_http_proxy_exclusion_list`, and `global_proxy_pac_url` before changing them.
5. KNI reads back the settings to verify the applied values. If applying fails, it attempts to roll back to the snapshot.
6. Restore Previous Proxy restores the saved snapshot. If another app changed the proxy after KNI applied it, KNI requires an additional explicit confirmation before overwriting that later change.
7. Pressing Stop in the Requests screen opens the restore-before-stop flow whenever a saved proxy snapshot exists. If Shizuku is unavailable, KNI does not stop the local listener while the saved global proxy may still point to it.

## VPNIFY routing

KNI does not start, stop, reconfigure, or bypass VPNIFY. For KNI's outbound proxy connections to use VPNIFY's U.S. route, the KNI application itself must be included in VPNIFY's routed-app selection. This must be verified on the device by checking the public egress IP with VPNIFY connected.

## Recovery boundary

The restore-before-stop flow covers the normal in-app Stop action. Android force-stop, process termination, or device reboot can occur without that UI flow. If KNI was stopped unexpectedly while the global proxy snapshot still exists, reopen KNI → Settings → System Proxy Routing and restore the saved settings before using network applications. The screen shows when a backup exists while the proxy listener is stopped.

## Not claimed by this integration

- Per-package transparent capture.
- Arbitrary TCP/UDP/QUIC redirection.
- HTTP/2 dissection inside an opaque TLS CONNECT tunnel.
- HTTPS or WSS decryption.
- VPNIFY + KNI VpnService simultaneous operation.
- Successful U.S. egress until it is measured on the target device.
