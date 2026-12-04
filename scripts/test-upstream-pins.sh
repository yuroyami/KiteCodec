#!/usr/bin/env bash
# Tests scripts/check-upstream-pins.sh without the network. Each upstream answers from a file of
# tags, and the pins come from a copy of the build recipes with one pin set back.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
repo="$(cd "$here/.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

fail() { echo "FAIL: $*" >&2; exit 1; }

# A copy of the three recipes that hold the pins.
src="$work/root/build-plugins/native-build/src"
mkdir -p "$src"
for f in BuildFFmpegTask.kt BuildDav1dTask.kt BuildAssChainTask.kt; do
    cp "$repo/build-plugins/native-build/src/$f" "$src/$f"
done

# Tags that each upstream answers: its pin as the newest release, plus noise that is not a release.
tags="$work/tags"
mkdir -p "$tags"
ffmpeg=$(sed -n 's/.*const val DEFAULT_SOURCE_REF = "\(n[^"]*\)".*/\1/p' "$src/BuildFFmpegTask.kt")
dav1d=$(sed -n 's/.*const val DEFAULT_SOURCE_REF = "\([0-9][^"]*\)".*/\1/p' "$src/BuildDav1dTask.kt")
[ -n "$ffmpeg" ] && [ -n "$dav1d" ] || fail "the recipes hold no FFmpeg or dav1d pin"
printf '%s\n' n4.4 "$ffmpeg" n10.0-dev n9.0.2 > "$tags/ffmpeg"
printf '%s\n' 1.0.0 "$dav1d" 1.4.3 > "$tags/dav1d"
printf '%s\n' v1.0.17 v1.0.18 > "$tags/fribidi"
printf '%s\n' VER-2-14-3 VER-2-15-0 VER-2-15-0-rc1 > "$tags/freetype"
printf '%s\n' 14.0.0 15.2.0 > "$tags/harfbuzz"
printf '%s\n' 0.17.4 0.17.5 > "$tags/libass"

check() { bash "$repo/scripts/check-upstream-pins.sh" --root "$work/root" --tags-from "$tags"; }

# Every pin is the newest release: the check passes and reports nothing behind.
out=$(check) || fail "a check with every pin current exited $?: $out"
grep -q "behind" <<<"$out" && fail "a current pin was reported behind: $out"
for name in FFmpeg dav1d fribidi freetype harfbuzz libass; do
    grep -q "^| $name |" <<<"$out" || fail "the report has no row for $name: $out"
done

# dav1d set back on purpose: the check exits 2 and names that pin, and only that pin.
sed -i.bak "s/const val DEFAULT_SOURCE_REF = \"$dav1d\"/const val DEFAULT_SOURCE_REF = \"1.4.3\"/" "$src/BuildDav1dTask.kt"
set +e
out=$(check)
code=$?
set -e
[ "$code" = 2 ] || fail "a check with dav1d set back exited $code, not 2: $out"
grep -q "^| dav1d | 1.4.3 | $dav1d | behind |" <<<"$out" || fail "dav1d is not reported behind: $out"
[ "$(grep -c "| behind |" <<<"$out")" = 1 ] || fail "more than dav1d was reported behind: $out"

# A pin that the recipes no longer hold is an error, not a pass.
sed -i.bak 's/"libass", "https:\/\/github.com\/libass\/libass.git"/"libass-gone", "x"/' "$src/BuildAssChainTask.kt"
set +e
out=$(check 2>&1)
code=$?
set -e
[ "$code" = 1 ] || fail "a check with a missing pin exited $code, not 1: $out"

echo "test-upstream-pins: all cases passed"
