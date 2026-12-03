#!/usr/bin/env bash
set -euo pipefail
ROOT="$(pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
CC_BIN="${CC:-cc}"
"$CC_BIN" -std=c11 -O2 -Wall -Wextra -Werror -D_POSIX_C_SOURCE=200809L -pthread \
  -I"$ROOT/app/src/main/jni/kni-pcap" \
  "$ROOT/app/src/main/jni/kni-pcap/kni-pcap.c" \
  "$ROOT/tools/tests/test-kni-pcap.c" \
  -o "$TMP/test-kni-pcap"
"$TMP/test-kni-pcap"
