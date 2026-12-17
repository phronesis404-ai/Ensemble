#!/usr/bin/env bash
# Fetches the static-linked sherpa-onnx Android AAR (libonnxruntime.a linked inside
# libsherpa-onnx-jni.so — zero libonnxruntime.so conflict with AutoMix's onnxruntime-android).
set -euo pipefail

VERSION="1.13.8"
ASSET="sherpa-onnx-static-link-onnxruntime-${VERSION}.aar"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v${VERSION}/${ASSET}"
EXPECTED_SHA256="b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471"

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_DIR="${REPO_ROOT}/base/app/libs"
OUT_FILE="${OUT_DIR}/${ASSET}"

fail() {
    echo "ERROR: $*" >&2
    if [[ -n "${GITHUB_ACTIONS:-}" ]]; then
        echo "::error title=fetch_sherpa_onnx::$*"
    fi
    exit 1
}

mkdir -p "$OUT_DIR"

if [[ -f "$OUT_FILE" ]]; then
    ACTUAL_SHA256="$(sha256sum "$OUT_FILE" | awk '{print $1}')"
    if [[ "$ACTUAL_SHA256" == "$EXPECTED_SHA256" ]]; then
        echo "sherpa-onnx AAR already present and SHA-256 verified: $OUT_FILE"
        exit 0
    fi
    echo "Existing AAR checksum mismatch ($ACTUAL_SHA256 != $EXPECTED_SHA256); re-downloading..."
    rm -f "$OUT_FILE"
fi

echo "Downloading ${ASSET} from ${URL}..."
TMP_FILE="${OUT_FILE}.part"
rm -f "$TMP_FILE"
curl -fSL --retry 3 --retry-delay 2 -o "$TMP_FILE" "$URL" || fail "curl download failed for ${URL}"

ACTUAL_SHA256="$(sha256sum "$TMP_FILE" | awk '{print $1}')"
if [[ "$ACTUAL_SHA256" != "$EXPECTED_SHA256" ]]; then
    rm -f "$TMP_FILE"
    fail "SHA-256 mismatch for ${ASSET}: got ${ACTUAL_SHA256}, expected ${EXPECTED_SHA256}"
fi

# Inspect zip entries via Python (avoids SIGPIPE under pipefail and emits exact contents to annotations).
python3 - "$TMP_FILE" <<'PY' || fail "AAR inspection failed"
import os, sys, zipfile
path = sys.argv[1]
gh = bool(os.environ.get("GITHUB_ACTIONS"))
with zipfile.ZipFile(path) as zf:
    names = zf.namelist()
    libs = [n for n in names if n.endswith(".so") or n.endswith("classes.jar")]
    ort_shipped = [
        n for n in names
        if n.endswith("libonnxruntime.so") and not n.startswith("jni/x86/")
    ]
    msg = f"libs={libs}"
    print(msg)
    if gh:
        print(f"::notice title=sherpa_aar_libs::{msg}")
    if ort_shipped:
        emsg = f"UNEXPECTED shipped-ABI libonnxruntime.so entries: {ort_shipped}"
        print(emsg, file=sys.stderr)
        if gh:
            print(f"::error title=sherpa_aar_ort::{emsg}")
        sys.exit(2)
    if not any(n.endswith("libsherpa-onnx-jni.so") for n in names):
        emsg = f"MISSING libsherpa-onnx-jni.so! entries={names[:40]}"
        print(emsg, file=sys.stderr)
        if gh:
            print(f"::error title=sherpa_aar_missing::{emsg}")
        sys.exit(3)
PY

mv "$TMP_FILE" "$OUT_FILE"
echo "Verified ${ASSET} (${ACTUAL_SHA256}) -> ${OUT_FILE}"
