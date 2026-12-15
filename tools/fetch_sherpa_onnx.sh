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
curl -fSL --retry 3 --retry-delay 2 -o "$TMP_FILE" "$URL"

ACTUAL_SHA256="$(sha256sum "$TMP_FILE" | awk '{print $1}')"
if [[ "$ACTUAL_SHA256" != "$EXPECTED_SHA256" ]]; then
    rm -f "$TMP_FILE"
    echo "ERROR: SHA-256 mismatch for ${ASSET}: got ${ACTUAL_SHA256}, expected ${EXPECTED_SHA256}" >&2
    exit 1
fi

if unzip -l "$TMP_FILE" | grep -q 'libonnxruntime\.so'; then
    rm -f "$TMP_FILE"
    echo "ERROR: ${ASSET} unexpectedly contains libonnxruntime.so (would conflict with AutoMix)" >&2
    exit 1
fi

mv "$TMP_FILE" "$OUT_FILE"
echo "Verified ${ASSET} (${ACTUAL_SHA256}):"
unzip -l "$OUT_FILE" | grep -E '(\.so$|classes\.jar$)'
