#!/usr/bin/env python3
"""Apply the KNI raw-PCAP integration to the pinned HEV submodule."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
HEV = ROOT / "app/src/main/jni/hev-socks5-tunnel"
EXPECTED_HEV_COMMIT = "75dbc1e9ace6c70d3d1b94df7c283efe1de7effc"

CAPTURE_HELPER = r'''
static void
kni_pcap_capture_pbuf (struct pbuf *packet)
{
    uint32_t length;
    uint8_t *copy;
    u16_t copied;

    if (!kni_pcap_is_running ())
        return;

    length = packet->tot_len;
    if (!length || length > 65535U) {
        kni_pcap_note_drop ();
        return;
    }

    copy = malloc (length);
    if (!copy) {
        kni_pcap_note_drop ();
        return;
    }

    copied = pbuf_copy_partial (packet, copy, (u16_t)length, 0);
    if (copied != length) {
        free (copy);
        kni_pcap_note_drop ();
        return;
    }

    (void)kni_pcap_submit_owned (copy, length);
}
'''

NATIVE_CONFIGURE_METHOD = r'''
static jboolean
native_configure_pcap (JNIEnv *env, jobject thiz,
                       jstring path, jlong max_bytes)
{
    const char *native_path = NULL;
    int result;

    (void)thiz;
    if (max_bytes < 0)
        return JNI_FALSE;

    if (path) {
        native_path = (*env)->GetStringUTFChars (env, path, NULL);
        if (!native_path)
            return JNI_FALSE;
    }

    result = kni_pcap_configure (native_path, (uint64_t)max_bytes);
    if (path && native_path)
        (*env)->ReleaseStringUTFChars (env, path, native_path);

    return result == 0 ? JNI_TRUE : JNI_FALSE;
}
'''

def replace_once(path: Path, old: str, new: str, label: str) -> None:
    content = path.read_text(encoding="utf-8")
    if new in content and old not in content:
        print(f"[already patched] {label}")
        return
    count = content.count(old)
    if count != 1:
        raise RuntimeError(
            f"{label}: expected one exact source anchor, found {count}; "
            "refusing to patch an unexpected HEV source layout"
        )
    path.write_text(content.replace(old, new, 1), encoding="utf-8", newline="\n")
    print(f"[patched] {label}")

def main() -> int:
    if not HEV.is_dir():
        raise RuntimeError(f"HEV submodule not found: {HEV}")

    result = subprocess.run(
        ["git", "-C", str(HEV), "rev-parse", "HEAD"],
        check=True, capture_output=True, text=True,
    )
    actual_commit = result.stdout.strip()
    if actual_commit != EXPECTED_HEV_COMMIT:
        raise RuntimeError(
            f"HEV revision mismatch: expected {EXPECTED_HEV_COMMIT}, "
            f"found {actual_commit}"
        )

    mk = HEV / "Android.mk"
    replace_once(
        mk,
        "HEV_SOCKS5_TUNNEL_SRC := $(patsubst $(SRCDIR)/%,src/%,$(SRCFILES))\n",
        "HEV_SOCKS5_TUNNEL_SRC := $(patsubst $(SRCDIR)/%,src/%,$(SRCFILES))\n"
        "HEV_SOCKS5_TUNNEL_SRC += ../kni-pcap/kni-pcap.c\n",
        "add KNI PCAP C source to HEV targets",
    )
    replace_once(
        mk,
        "    $(LOCAL_PATH)/third-part/hev-task-system/include\n",
        "    $(LOCAL_PATH)/third-part/hev-task-system/include \\\n"
        "    $(LOCAL_PATH)/../kni-pcap\n",
        "add KNI PCAP header include path",
    )

    tunnel = HEV / "src/hev-socks5-tunnel.c"
    replace_once(
        tunnel,
        "#include <signal.h>\n#include <string.h>\n",
        "#include <signal.h>\n#include <stdlib.h>\n#include <string.h>\n",
        "include stdlib for packet-copy ownership",
    )
    replace_once(
        tunnel,
        '#include "hev-socks5-session-udp.h"\n',
        '#include "hev-socks5-session-udp.h"\n#include "kni-pcap.h"\n',
        "include KNI PCAP API",
    )
    replace_once(
        tunnel,
        "static int\n"
        "task_io_yielder (HevTaskYieldType type, void *data)\n"
        "{\n"
        "    hev_task_yield (type);\n"
        "\n"
        "    return READ_ONCE (run) ? 0 : -1;\n"
        "}\n",
        "static int\n"
        "task_io_yielder (HevTaskYieldType type, void *data)\n"
        "{\n"
        "    hev_task_yield (type);\n"
        "\n"
        "    return READ_ONCE (run) ? 0 : -1;\n"
        "}\n"
        + CAPTURE_HELPER + "\n",
        "add bounded pbuf capture helper",
    )
    replace_once(
        tunnel,
        "    ssize_t s;\n\n    s = hev_tunnel_write (tun_fd, p);\n",
        "    ssize_t s;\n\n"
        "    kni_pcap_capture_pbuf (p);\n"
        "    s = hev_tunnel_write (tun_fd, p);\n",
        "capture packets written back to TUN",
    )
    replace_once(
        tunnel,
        "        buf = hev_tunnel_read (tun_fd, mtu, task_io_yielder, NULL);\n"
        "        if (!buf)\n"
        "            continue;\n"
        "\n"
        "        stat_tx_packets++;\n",
        "        buf = hev_tunnel_read (tun_fd, mtu, task_io_yielder, NULL);\n"
        "        if (!buf)\n"
        "            continue;\n"
        "\n"
        "        kni_pcap_capture_pbuf (buf);\n"
        "        stat_tx_packets++;\n",
        "capture packets read from TUN",
    )
    replace_once(
        tunnel,
        "    hev_task_mutex_init (&mutex);\n\n"
        "    atomic_fetch_or (&tsync, SYNC_SEND);\n",
        "    hev_task_mutex_init (&mutex);\n\n"
        "    res = kni_pcap_start ();\n"
        "    if (res < 0) {\n"
        "        LOG_E (\"PCAP writer start\");\n"
        "        goto exit;\n"
        "    }\n\n"
        "    atomic_fetch_or (&tsync, SYNC_SEND);\n",
        "start PCAP writer with HEV lifecycle",
    )
    replace_once(
        tunnel,
        '    LOG_D ("socks5 tunnel fini");\n\nretry:\n',
        '    LOG_D ("socks5 tunnel fini");\n\n'
        "    kni_pcap_stop ();\n"
        "retry:\n",
        "drain and close PCAP on HEV shutdown",
    )

    jni = HEV / "src/hev-jni.c"
    replace_once(
        jni,
        '#include "hev-jni.h"\n',
        '#include "hev-jni.h"\n#include "kni-pcap.h"\n',
        "include PCAP API in JNI",
    )
    replace_once(
        jni,
        "static jlongArray native_get_stats (JNIEnv *env, jobject thiz);\n",
        "static jlongArray native_get_stats (JNIEnv *env, jobject thiz);\n"
        "static jboolean native_configure_pcap (JNIEnv *env, jobject thiz,\n"
        "                                      jstring path, jlong max_bytes);\n",
        "declare PCAP JNI method",
    )
    replace_once(
        jni,
        '    { "TProxyGetStats", "()[J",\n'
        "      (void *)native_get_stats },\n",
        '    { "TProxyGetStats", "()[J",\n'
        "      (void *)native_get_stats },\n"
        '    { "TProxyConfigurePcap", "(Ljava/lang/String;J)Z",\n'
        "      (void *)native_configure_pcap },\n",
        "register PCAP JNI method",
    )
    replace_once(
        jni,
        "    return res;\n}\n\n#endif /* ANDROID */\n",
        "    return res;\n}\n\n"
        + NATIVE_CONFIGURE_METHOD + "\n"
        "#endif /* ANDROID */\n",
        "implement PCAP JNI configuration",
    )

    print("KNI native PCAP integration applied successfully.")
    return 0

if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
