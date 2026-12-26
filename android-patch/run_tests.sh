#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_SDK="${ANDROID_HOME:-/opt/android-sdk}"
ANDROID_JAR="${ANDROID_SDK}/platforms/android-36/android.jar"
if [ ! -f "$ANDROID_JAR" ]; then
  ANDROID_JAR="${ANDROID_SDK}/platforms/android-37.0/android.jar"
fi

TMP_DIR="$(mktemp -d -t antiblock-test-XXXXXX)"
trap 'rm -rf "$TMP_DIR"' EXIT
mkdir -p "$TMP_DIR/stubs" "$TMP_DIR/test-deps" "$TMP_DIR/classes" "$TMP_DIR/test" "$TMP_DIR/native"

echo "[tests] Building host libciadpi.so..."
"$SCRIPT_DIR/native/build_ciadpi.sh" "$TMP_DIR/native" --host-only

echo "[tests] Compiling stubs, test-deps, src, and tests..."
find "$SCRIPT_DIR/stubs" -name '*.java' > "$TMP_DIR/stubs.list"
javac --release 17 -cp "$ANDROID_JAR" -d "$TMP_DIR/stubs" @"$TMP_DIR/stubs.list"

find "$SCRIPT_DIR/test-deps" -name '*.java' > "$TMP_DIR/test-deps.list"
javac --release 17 -d "$TMP_DIR/test-deps" @"$TMP_DIR/test-deps.list"

find "$SCRIPT_DIR/src" -name '*.java' > "$TMP_DIR/src.list"
javac --release 17 -cp "$ANDROID_JAR:$TMP_DIR/stubs" -d "$TMP_DIR/classes" @"$TMP_DIR/src.list"

find "$SCRIPT_DIR/test" -name '*.java' > "$TMP_DIR/test.list"
javac --release 17 -cp "$ANDROID_JAR:$TMP_DIR/classes:$TMP_DIR/stubs:$TMP_DIR/test-deps" -d "$TMP_DIR/test" @"$TMP_DIR/test.list"

echo "[tests] Running AntiBlockSelfTest..."
java -Djava.library.path="$TMP_DIR/native/host" \
  -cp "$TMP_DIR/test:$TMP_DIR/classes:$TMP_DIR/stubs:$TMP_DIR/test-deps" \
  com.liskovsoft.sharedutils.okhttp.AntiBlockSelfTest

echo "[tests] Validating TUBR branding drawable XMLs..."
python3 - "$SCRIPT_DIR/tubr-branding" <<'PY'
import glob, os, sys, xml.etree.ElementTree as ET
root = sys.argv[1]
xmls = sorted(glob.glob(os.path.join(root, "drawable*", "*.xml")))
assert len(xmls) >= 16, f"Expected >= 16 branding XMLs, found {len(xmls)}: {xmls}"
for p in xmls:
    ET.parse(p)
print(f"[OK] Parsed {len(xmls)} branding drawable XMLs cleanly.")
PY

echo "[tests] Validating TUBR multi-language locale JSON packs..."
python3 - "$SCRIPT_DIR/locales" <<'PY'
import glob, json, os, re, sys
root = sys.argv[1]
files = sorted(glob.glob(os.path.join(root, "*.json")))
expected = {
    "ar.json", "de.json", "es.json", "fr.json", "hi.json", "it.json", "ja.json",
    "ko.json", "pl.json", "pt.json", "ru.json", "tr.json", "uk.json", "zh-rCN.json",
}
found = {os.path.basename(f) for f in files}
assert found == expected, f"Locale pack mismatch! missing={expected - found}, extra={found - expected}"
newtube_re = re.compile(r"new\s*tube", re.I)
for p in files:
    data = json.load(open(p, encoding="utf-8"))
    assert isinstance(data, dict) and len(data) >= 100, f"Invalid/small locale pack: {p} ({len(data)})"
    for k, v in data.items():
        assert isinstance(k, str) and isinstance(v, str) and v.strip(), f"Bad entry in {p}: {k}={v!r}"
        assert not newtube_re.search(v), f"Leftover NewTube in {p}:{k}: {v!r}"
print(f"[OK] Validated all {len(files)} locale JSON packs cleanly.")
PY

echo "[tests] Validating TUBR Settings i18n JSON packs..."
python3 - "$SCRIPT_DIR/settings-i18n" <<'PY'
import glob, json, os, re, sys
root = sys.argv[1]
files = sorted(glob.glob(os.path.join(root, "*.json")))
expected = {
    "ar.json", "de.json", "es.json", "fr.json", "hi.json", "it.json", "ja.json",
    "ko.json", "pl.json", "pt.json", "ru.json", "tr.json", "uk.json", "zh.json",
}
found = {os.path.basename(f) for f in files}
assert found == expected, f"Settings i18n pack mismatch! missing={expected - found}, extra={found - expected}"
newtube_re = re.compile(r"new\s*tube", re.I)
spec_re = re.compile(r"%(?:\d+\$)?[-+# 0,(]*\d*(?:\.\d+)?[a-zA-Z%]")
ref_keys = None
ref_specs = {}
for p in files:
    data = json.load(open(p, encoding="utf-8"))
    assert isinstance(data, dict) and len(data) >= 200, f"Invalid/small settings i18n pack: {p} ({len(data)})"
    if ref_keys is None:
        ref_keys = set(data.keys())
        for k, v in data.items():
            if k.startswith("__FMT_"):
                ref_specs[k] = sorted(spec_re.findall(v))
    else:
        assert set(data.keys()) == ref_keys, f"Key mismatch in {p}: missing={ref_keys - set(data.keys())}, extra={set(data.keys()) - ref_keys}"
    for k, v in data.items():
        assert isinstance(k, str) and isinstance(v, str) and v.strip(), f"Bad entry in {p}: {k}={v!r}"
        assert not newtube_re.search(v), f"Leftover NewTube in {p}:{k}: {v!r}"
        if k in ref_specs:
            got = sorted(spec_re.findall(v))
            assert got == ref_specs[k], f"Format spec mismatch in {p}:{k}: expected={ref_specs[k]}, got={got}"
print(f"[OK] Validated all {len(files)} Settings i18n JSON packs ({len(ref_keys)} keys each).")
PY



