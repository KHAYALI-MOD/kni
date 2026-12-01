# KNI Phase 2 — Device Smoke Test and Upgrade

Target: Samsung Galaxy S21 FE / Android 13 / API 33.

## A. Preserve the Phase 1A database before switching APK signature

The delivered Phase 1A and Phase 2 APKs have different signing certificates, so Android will reject Phase 2 as a direct update. Do not uninstall the old app before backing up its database.

1. Keep VPNIFY connected; this script does not change its settings.
2. Stop KNI if it is running.
3. In Termux, run `termux-setup-storage` once if shared Downloads access has not been granted.
4. Download `tools/backup-phase1a-db.sh` from this repository and run:

```bash
bash ~/storage/downloads/backup-phase1a-db.sh
```

The script uses Shizuku `rish` and Android `run-as` to copy the debuggable Phase 1A app's `databases/kni.db` and optional WAL/SHM files, validates the SQLite header and creates a ZIP in Downloads. It does not require Root. It has not been executed on the user's device yet.

If `rish` fails or times out, do not turn off VPNIFY to work around it. Run the same Shizuku-authorized shell commands through an available MT Manager/Shizuku terminal, or use an already-paired Termux ADB shell.

Check that the generated ZIP exists and has non-zero size before uninstalling anything. Keep a second copy outside the app.

## B. Create a persistent local signing key and re-sign Phase 2

The delivered Phase1A APK certificate fingerprint was:

`1071ed2a6f6739e434aacbfb24ba6460a4497d5f501a56abb1dcdfffae02baa2`

The Phase2 CI APK certificate fingerprint is:

`86a0116851322d1556ab0da239a83e9911ec784a1ca6c8ee81c53410375508af`

Because these do not match, one uninstall is needed for the initial transition. For subsequent updates, use one persistent private key.

In Termux, create a private PKCS#12 keystore once:

```bash
mkdir -p "$HOME/KNI-signing"
keytool -genkeypair -v \
  -keystore "$HOME/KNI-signing/kni-upload.p12" \
  -storetype PKCS12 \
  -alias kni \
  -keyalg RSA -keysize 3072 -validity 10000
```

Keep the keystore and password private and backed up safely. Do not send them in chat or commit them to Git.

Download the latest `kni-debug-apk` artifact from the successful Phase 2 workflow. Extract the inner `app-debug.apk`, then run the checked-in signing helper:

```bash
bash tools/sign-apk-with-keystore.sh \
  app-debug.apk \
  KNI-Phase2-signed.apk \
  "$HOME/KNI-signing/kni-upload.p12" \
  kni
```

The helper prompts for the keystore password, verifies the APK signature and prints the final SHA-256. It requires Termux `apksigner`.

After verifying the database ZIP and signed APK:
1. Uninstall the old Phase 1A app once.
2. Install `KNI-Phase2-signed.apk` using Android's package installer.
3. Open KNI.
4. Press IMPORT BACKUP and choose the Phase 1A ZIP.
5. Confirm the old traffic rows and Host Override rule appear.
6. Re-sign all future CI APKs with the same keystore before installing them as updates. Never use a different key.

## C. Verify Phase 2 Host Override

1. Open KNI and add an exact rule for `example.com`.
2. Set preferred IP to `127.0.0.2` and backup IP to a reachable IPv4 address obtained from the current resolver:

```bash
dig +short A example.com | head -n 1
```

3. Set port `443`, enable failover, and save.
4. Run:

```bash
curl -v --max-time 30 \
  -x http://127.0.0.1:8080 \
  https://example.com/
```

Expected:
- KNI Traffic Details shows Original Hostname `example.com`.
- Resolution Source is `MANUAL_EXACT`.
- Connected IP is the backup address, not `127.0.0.2`.
- TLS certificate validation succeeds in curl. That is evidence that the hostname identity/SNI is still used while the TCP destination IP is the selected backup.

Restore the preferred IP to a reachable address when finished.

## D. Verify wildcard and expiry

- Add `*.example.com` with a test IP and port.
- Use a reachable subdomain under that suffix and verify `MANUAL_WILDCARD`.
- Confirm `example.com` apex is not matched by the wildcard rule.
- Set a short expiry and confirm the rule is ignored after expiration.
- Disable a rule and confirm resolution falls through to the next configured resolver.
- Set failover off and confirm only the preferred IP is attempted.

## E. Re-test the phone's known Proxy baseline

```bash
curl -v --max-time 25 \
  -x http://127.0.0.1:8080 \
  http://example.com/

curl -v --max-time 25 \
  -x http://127.0.0.1:8080 \
  https://example.com/
```

The Phase 1A phone run already returned HTTP 200 with chunked HTML and HTTPS CONNECT 200 with TLS 1.3, certificate validation and ALPN h2. Re-run after Phase 2 installation to verify no regression.

## F. VPNIFY egress validation

A successful local proxy request does not alone prove KNI's upstream sockets pass through VPNIFY.

- Keep VPNIFY connected.
- Verify in VPNIFY app-routing that `com.khayali.kni` is included and not excluded.
- Compare a controlled external egress endpoint accessed directly and through KNI.
- Do not use `ip route get` alone as proof.
- Do not change VPNIFY, Android Private DNS, Wi-Fi DNS or global proxy settings as part of this test.

## G. Database backup in Phase 2

In the Phase 2 UI:
- Stop the proxy.
- Press EXPORT BACKUP and save the ZIP.
- For restore, keep proxy stopped, press IMPORT BACKUP and confirm.
- After import, verify both traffic history and Host Override rules.
