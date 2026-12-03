#!/usr/bin/env bash
# Packs the unstripped JNI libraries into one debug-symbols zip (#192).
#
#   scripts/jni-symbols-zip.sh <output.zip>
#
# The published JNI libraries carry no symbol tables. Each link task keeps an unstripped copy
# under build/tasks/<task>/link/symbols/<platform>/, and this script puts those copies into the
# zip as <platform>/<library>. Read a crash address against the copy of the same platform.
#
# The script fails unless all eight libraries are there: five desktop platforms and three Android
# ABIs. Two runs on the same libraries give the same zip, so the publish run can attest it.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
output="${1:?usage: scripts/jni-symbols-zip.sh <output.zip>}"
expected=(
    macos-arm64/libkitecodec_jni.dylib
    macos-x64/libkitecodec_jni.dylib
    linux-x64/libkitecodec_jni.so
    linux-arm64/libkitecodec_jni.so
    windows-x64/kitecodec_jni.dll
    arm64-v8a/libkitecodec_jni.so
    armeabi-v7a/libkitecodec_jni.so
    x86_64/libkitecodec_jni.so
)

stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT

for name in "${expected[@]}"; do
    found="$(find "$ROOT/build/tasks" -path "*/link/symbols/$name" -type f | head -1)"
    if [ -z "$found" ]; then
        echo "jni-symbols-zip.sh: no unstripped $name under build/tasks; link it first" >&2
        exit 1
    fi
    mkdir -p "$stage/$(dirname "$name")"
    cp "$found" "$stage/$name"
done

# A fixed time and order, and no extra fields, give the same bytes on every run.
find "$stage" -exec touch -t 198001010000 {} +
mkdir -p "$(dirname "$output")"
output="$(cd "$(dirname "$output")" && pwd)/$(basename "$output")"
rm -f "$output"
(cd "$stage" && printf '%s\n' "${expected[@]}" | LC_ALL=C sort | TZ=UTC zip -X -D -q -9 "$output" -@)
echo "jni-symbols-zip.sh: wrote $output ($(wc -c < "$output" | tr -d ' ') bytes, ${#expected[@]} libraries)"
