#!/usr/bin/env bash
# Descarga PDFium (bblanchon/pdfium-binaries) para cada ABI de Android.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CPP="$ROOT/app/src/main/cpp/pdfium"
JNI="$ROOT/app/src/main/jniLibs"
VERSION="${PDFIUM_VERSION:-latest}"
if [ "$VERSION" = "latest" ]; then BASE="https://github.com/bblanchon/pdfium-binaries/releases/latest/download";
else BASE="https://github.com/bblanchon/pdfium-binaries/releases/download/$VERSION"; fi
for pair in "arm64-v8a:arm64" "armeabi-v7a:arm"; do
  abi="${pair%%:*}"; arch="${pair##*:}"
  mkdir -p "$CPP/$abi" "$JNI/$abi"
  curl -fsSL --retry 3 "$BASE/pdfium-android-$arch.tgz" | tar -xz -C "$CPP/$abi"
  cp "$CPP/$abi/lib/libpdfium.so" "$JNI/$abi/"
  echo "PDFium $abi: $(cat "$CPP/$abi/VERSION" 2>/dev/null | tr '\n' ' ')"
done
