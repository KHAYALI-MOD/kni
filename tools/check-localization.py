#!/usr/bin/env python3
"""Validate KNI Android localization resources and generated R.string references."""

from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RESOURCE_ROOT = ROOT / "app/src/main/res"
KNI_LOCALE = ROOT / "app/src/main/java/com/khayali/kni/ui/KniLocale.kt"
QUALIFIERS = ("values", "values-en", "values-ar")

def load_strings(qualifier: str) -> dict[str, str]:
    directory = RESOURCE_ROOT / qualifier
    if not directory.is_dir():
        raise RuntimeError(f"Missing resource directory: {directory}")
    values: dict[str, str] = {}
    for xml_file in sorted(directory.glob("*.xml")):
        try:
            root = ET.parse(xml_file).getroot()
        except ET.ParseError as error:
            raise RuntimeError(f"Invalid XML in {xml_file}: {error}") from error
        for item in root.findall("string"):
            name = item.attrib.get("name")
            if not name:
                raise RuntimeError(f"Unnamed <string> in {xml_file}")
            if name in values:
                raise RuntimeError(f"Duplicate string resource {name} in {qualifier}")
            values[name] = "".join(item.itertext())
    return values

def main() -> int:
    resources = {name: load_strings(name) for name in QUALIFIERS}
    base = set(resources["values"])
    english = set(resources["values-en"])
    arabic = set(resources["values-ar"])

    if base != english:
        raise RuntimeError(
            f"values and values-en differ: missing default={sorted(english-base)}, "
            f"missing en={sorted(base-english)}"
        )
    if english != arabic:
        raise RuntimeError(
            f"English/Arabic keys differ: missing ar={sorted(english-arabic)}, "
            f"missing en={sorted(arabic-english)}"
        )

    locale_source = KNI_LOCALE.read_text(encoding="utf-8")
    refs = set(re.findall(r"R\.string\.([A-Za-z0-9_]+)", locale_source))
    missing = sorted(refs - base)
    if missing:
        raise RuntimeError(f"KniText references missing Android resources: {missing}")

    for required in (
        "notification_channel_proxy", "notification_title", "notification_text",
        "language", "language_english", "language_arabic",
    ):
        if required not in base:
            raise RuntimeError(f"Required resource is missing: {required}")

    print(
        "Localization PASS: "
        f"{len(base)} default strings, {len(english)} English strings, "
        f"{len(arabic)} Arabic strings, {len(refs)} KniText references."
    )
    print("Arabic and English resource keys are complete and identical.")
    return 0

if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as error:
        print(f"LOCALIZATION ERROR: {error}", file=sys.stderr)
        raise SystemExit(1)
