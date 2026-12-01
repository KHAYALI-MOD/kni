#!/data/data/com.termux/files/usr/bin/bash
set -Eeuo pipefail

PACKAGE="com.khayali.kni"
DB_NAME="kni.db"
DOWNLOADS="$HOME/storage/downloads"
OUT_DIR="$DOWNLOADS/KNI-Phase1A-DB"

for tool in rish python3; do
    command -v "$tool" >/dev/null 2>&1 || {
        echo "Missing command: $tool" >&2
        exit 1
    }
done

if [[ ! -d "$DOWNLOADS" ]]; then
    echo "Termux shared storage is not configured."
    echo "Run: termux-setup-storage"
    exit 1
fi

mkdir -p "$OUT_DIR"
TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "[1/4] Stopping KNI to prevent database writes..."
rish -c "am force-stop $PACKAGE"

echo "[2/4] Exporting SQLite database through run-as..."
rish -c "run-as $PACKAGE cat databases/$DB_NAME" > "$TMP_DIR/$DB_NAME"

echo "[3/4] Copying optional SQLite WAL/SHM files..."
for suffix in wal shm; do
    file="$DB_NAME-$suffix"
    if rish -c "run-as $PACKAGE cat databases/$file" > "$TMP_DIR/$file" 2>/dev/null; then
        [[ -s "$TMP_DIR/$file" ]] || rm -f "$TMP_DIR/$file"
    else
        rm -f "$TMP_DIR/$file"
    fi
done

echo "[4/4] Validating and creating backup ZIP..."
python3 - "$TMP_DIR" "$OUT_DIR" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
from datetime import datetime

source = Path(sys.argv[1])
destination = Path(sys.argv[2])
db = source / "kni.db"

if not db.is_file():
    raise SystemExit("ERROR: kni.db was not exported. Check run-as/Shizuku output.")
with db.open("rb") as stream:
    if stream.read(16) != b"SQLite format 3\x00":
        raise SystemExit("ERROR: exported file is not a valid SQLite database.")

stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
out = destination / f"KNI-Phase1A-DB-{stamp}.zip"

with ZipFile(out, "w", ZIP_DEFLATED) as archive:
    for name in ("kni.db", "kni.db-wal", "kni.db-shm"):
        file = source / name
        if file.is_file() and file.stat().st_size:
            archive.write(file, arcname=name)

with ZipFile(out) as archive:
    if "kni.db" not in archive.namelist():
        raise SystemExit("ERROR: backup archive does not contain kni.db.")
    bad = archive.testzip()
    if bad:
        raise SystemExit(f"ERROR: corrupt ZIP entry: {bad}")

print(f"Backup created: {out}")
print(f"ZIP size: {out.stat().st_size} bytes")
print("Database header and ZIP CRC checks passed.")
PY

echo
echo "Backup complete. Keep this ZIP outside the app before uninstalling Phase 1A."
echo "VPNIFY and Android DNS/proxy settings were not modified."
