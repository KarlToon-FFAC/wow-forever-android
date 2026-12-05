#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cc="${1:?usage: build-d3d11-smoke.sh aarch64-w64-mingw32-clang output.exe}"
out="${2:?output.exe required}"
mkdir -p "$(dirname "$out")"
"$cc" -std=c11 -O2 -Wall -Wextra -Werror "$root/tools/gpu-d3d11-smoke/probe.c" -ld3d11 -ldxguid -luser32 -o "$out"
python3 - "$out" <<'PY'
import pathlib, struct, sys
data=pathlib.Path(sys.argv[1]).read_bytes()
assert data[:2] == b'MZ'
off=struct.unpack_from('<I',data,0x3c)[0]
assert data[off:off+4] == b'PE\0\0'
assert struct.unpack_from('<H',data,off+4)[0] == 0xaa64, 'not Windows ARM64 PE'
print('D3D11 smoke Windows ARM64 PE: PASS (build only)')
PY
sha256sum "$out"
