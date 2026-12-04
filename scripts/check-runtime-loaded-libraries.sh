#!/usr/bin/env bash
#
# Fails when a native library names a GPU or media library that KiteFFmpeg loads only at run time.
#
#   scripts/check-runtime-loaded-libraries.sh LIBRARY...
#
# FFmpeg opens the NVIDIA libraries itself, the loader of native/vaapi-shim opens libva, and
# FFmpeg's Media Foundation and AMF encoders open their DLLs with LoadLibrary. So a machine
# without a GPU driver, or a Windows N machine without Media Foundation, still loads the library.
# A load-time dependency on one of them would stop the library from loading there.
#
# The script reads the dynamic section of an ELF file (NEEDED) or the import table of a PE file
# (DLL Name) with objdump. Set OBJDUMP to choose the tool; llvm-objdump and GNU objdump both work.
set -euo pipefail

[ $# -gt 0 ] || { echo "usage: $0 LIBRARY..." >&2; exit 2; }

objdump="${OBJDUMP:-}"
if [ -z "$objdump" ]; then
    objdump=$(command -v llvm-objdump || command -v objdump || true)
fi
[ -n "$objdump" ] || { echo "check-runtime-loaded-libraries.sh: no objdump found; set OBJDUMP" >&2; exit 2; }

# The names in lower case. Each one is loaded at run time, never at load time.
forbidden='^(libva\.so.*|libva-drm\.so.*|libcuda\.so.*|libnvcuvid\.so.*|libnvidia-encode\.so.*|mfplat\.dll|mfreadwrite\.dll|nvcuda\.dll|nvcuvid\.dll|nvencodeapi64\.dll|amfrt64\.dll)$'

status=0
for library in "$@"; do
    [ -f "$library" ] || { echo "check-runtime-loaded-libraries.sh: no file at $library" >&2; exit 2; }
    headers=$("$objdump" -p "$library")
    # ELF names a dependency on a NEEDED line, PE on a "DLL Name:" line.
    dependencies=$(awk '$1 == "NEEDED" { print $2 } /DLL Name:/ { print $3 }' <<<"$headers" | tr -d '\r')
    if [ -z "$dependencies" ]; then
        echo "check-runtime-loaded-libraries.sh: $library names no dependency, so objdump did not read it" >&2
        exit 2
    fi
    found=$(tr 'A-Z' 'a-z' <<<"$dependencies" | { grep -E "$forbidden" || true; })
    if [ -n "$found" ]; then
        echo "::error::$library loads $(paste -sd' ' - <<<"$found") at load time; KiteFFmpeg must open it at run time" >&2
        status=1
    else
        echo "$library: $(paste -sd' ' - <<<"$dependencies")"
    fi
done
exit "$status"
