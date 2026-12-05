#!/usr/bin/env bash
set -euo pipefail
dest="${1:?output folder}"
mkdir -p "$dest"
archive="$dest/wrapper-gamenative-20260724.tzst"
tmp="$archive.part"
trap 'rm -f "$tmp"' EXIT
curl -fL --retry 3 --max-time 180 -o "$tmp" https://downloads.gamenative.app/graphics_driver/wrapper-gamenative-20260724.tzst
printf '%s  %s\n' 1a546621cf285b50a6de47aeb0ada4a298d41ac24fc5ca2cdc46673859056d37 "$tmp" | sha256sum -c -
mv "$tmp" "$archive"
# Inspect only. Never extract executable content into the launcher or host runtime.
tar --zstd -tvf "$archive" >"$dest/archive-list.txt"
tar --zstd -tf "$archive" >"$dest/archive-paths.txt"
python3 - "$dest/archive-paths.txt" <<'PY'
import pathlib,sys
paths=pathlib.Path(sys.argv[1]).read_text().splitlines()
for name in paths:
    p=pathlib.PurePosixPath(name)
    assert not p.is_absolute() and '..' not in p.parts, name
assert any(pathlib.PurePosixPath(p).name=='libvulkan_wrapper.so' for p in paths), 'wrapper library missing'
assert any(pathlib.PurePosixPath(p).name=='wrapper_icd.aarch64.json' for p in paths), 'wrapper ICD missing'
print('Pinned wrapper archive SHA256 and expected filenames verified (no extraction or execution)')
PY
(cd "$dest"; sha256sum wrapper-gamenative-20260724.tzst > SHA256SUMS.txt)
