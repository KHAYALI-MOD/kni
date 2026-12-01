#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

if [[ $# -ne 4 ]]; then
    echo "Usage:"
    echo "  $0 <input.apk> <output.apk> <keystore.p12> <alias>"
    exit 2
fi

INPUT="$1"
OUTPUT="$2"
KEYSTORE="$3"
ALIAS="$4"

for tool in apksigner sha256sum; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "Missing command: $tool" >&2
        exit 1
    }
done

[[ -s "$INPUT" ]] || { echo "Input APK missing or empty: $INPUT" >&2; exit 1; }
[[ -s "$KEYSTORE" ]] || { echo "Keystore missing or empty: $KEYSTORE" >&2; exit 1; }
[[ "$INPUT" != "$OUTPUT" ]] || { echo "Input and output paths must be different." >&2; exit 1; }

mkdir -p "$(dirname "$OUTPUT")"
rm -f "$OUTPUT"

echo "Signing APK with the supplied persistent keystore."
echo "apksigner will prompt for the keystore/key password."
apksigner sign --ks "$KEYSTORE" --ks-key-alias "$ALIAS" --out "$OUTPUT" "$INPUT"

echo
echo "Verifying APK signature..."
apksigner verify --verbose --print-certs "$OUTPUT"

echo
echo "Signed APK:"
ls -lh "$OUTPUT"
echo "SHA-256:"
sha256sum "$OUTPUT"
echo
echo "Keep the keystore and password private. Reuse this same key for every future KNI update."
